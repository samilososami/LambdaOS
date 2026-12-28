/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;

/** BadBLE: the phone registers as a Bluetooth HID keyboard and types a
 *  DuckyScript payload into an already paired, explicitly selected host.
 *  Public Android API only; no root and no background injection. */
final class BadBle implements BluetoothProfile.ServiceListener {
    interface Listener {
        void onBadBleStatus(String status);
        void onBadBleLog(String line);
        void onBadBleFinished(String outcome);
    }

    private static final byte[] KEYBOARD_DESCRIPTOR = {
            0x05,0x01, 0x09,0x06, (byte)0xA1,0x01, 0x05,0x07,
            0x19,(byte)0xE0, 0x29,(byte)0xE7, 0x15,0x00, 0x25,0x01,
            0x75,0x01, (byte)0x95,0x08, (byte)0x81,0x02,
            (byte)0x95,0x01, 0x75,0x08, (byte)0x81,0x01,
            (byte)0x95,0x06, 0x75,0x08, 0x15,0x00, 0x25,0x65,
            0x05,0x07, 0x19,0x00, 0x29,0x65, (byte)0x81,0x00,
            (byte)0xC0
    };
    private static final int MAX_SCRIPT_CHARS=8192,MAX_LINES=600,MAX_RUN_MS=120000,DEFAULT_KEY_DELAY_MS=18;
    private final Context context;
    private final Listener listener;
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice target;
    private volatile boolean stop;
    private volatile boolean registered;
    private volatile boolean connected;
    private final Set<String> connectedDevices=Collections.synchronizedSet(new HashSet<>());
    private Thread runner;
    private volatile boolean runStarted;
    private volatile int keyDelayMs=DEFAULT_KEY_DELAY_MS;
    private static final long STARTUP_SETTLE_MS=900;

    BadBle(Context context,Listener listener){
        this.context=context;this.listener=listener;
        BluetoothManager manager=context.getSystemService(BluetoothManager.class);
        adapter=manager==null?null:manager.getAdapter();
    }

    boolean start(){
        if(adapter==null){listener.onBadBleStatus("Sin adaptador Bluetooth.");return false;}
        if(!adapter.isEnabled()){listener.onBadBleStatus("Activa Bluetooth para usar BadBLE.");return false;}
        if(hid!=null)return true;
        boolean ok=adapter.getProfileProxy(context,this,BluetoothProfile.HID_DEVICE);
        if(!ok)listener.onBadBleStatus("El perfil HID no está disponible.");
        return ok;
    }

    @Override public void onServiceConnected(int profile,BluetoothProfile proxy){
        if(profile!=BluetoothProfile.HID_DEVICE)return;
        hid=(BluetoothHidDevice)proxy;
        BluetoothHidDeviceAppSdpSettings sdp=new BluetoothHidDeviceAppSdpSettings(
                "LambdaOS BadBLE","Bluetooth keyboard for authorized testing","LambdaOS",(byte)0x40,KEYBOARD_DESCRIPTOR);
        Executor executor=context.getMainExecutor();
        boolean ok=hid.registerApp(sdp,null,null,executor,new BluetoothHidDevice.Callback(){
            @Override public void onAppStatusChanged(BluetoothDevice pluggedDevice,boolean isRegistered){
                registered=isRegistered;
                listener.onBadBleStatus(isRegistered?"Teclado HID activo. Empareja el host y elige un dispositivo.":"Teclado HID desactivado.");
            }
            @Override public void onConnectionStateChanged(BluetoothDevice device,int state){
                Log.i("LambdaBadBle","state="+state+" device="+device.getAddress());
                if(target!=null&&device.getAddress().equals(target.getAddress())){
                    if(state==BluetoothProfile.STATE_CONNECTED){connected=true;connectedDevices.add(device.getAddress().toUpperCase(Locale.ROOT));listener.onBadBleStatus("Host conectado. Ejecutando…");startRunner();}
                    else if(state==BluetoothProfile.STATE_DISCONNECTED){connected=false;connectedDevices.remove(device.getAddress().toUpperCase(Locale.ROOT));listener.onBadBleStatus("Host desconectado.");}
                }
            }
        });
        if(!ok)listener.onBadBleStatus("No se pudo registrar el teclado HID.");
    }

    @Override public void onServiceDisconnected(int profile){
        if(profile==BluetoothProfile.HID_DEVICE){hid=null;registered=false;listener.onBadBleStatus("Perfil HID desconectado.");}
    }

    boolean isRegistered(){return registered;}
    boolean isConnected(){return connected;}
    boolean isConnected(BluetoothDevice d){return d!=null&&connectedDevices.contains(d.getAddress().toUpperCase(Locale.ROOT));}
    int connectionState(BluetoothDevice d){try{return hid==null?BluetoothProfile.STATE_DISCONNECTED:hid.getConnectionState(d);}catch(Exception e){return BluetoothProfile.STATE_DISCONNECTED;}}
    void setKeyDelay(int ms){keyDelayMs=Math.max(5,Math.min(200,ms));}
    BluetoothAdapter adapter(){return adapter;}

    void connect(BluetoothDevice device,String script){
        if(hid==null||!registered){listener.onBadBleStatus("Activa el teclado HID primero.");return;}
        if(device==null){listener.onBadBleStatus("Elige un host emparejado.");return;}
        String error=validate(script);if(error!=null){listener.onBadBleStatus(error);return;}
        target=device;pendingScript=script;stop=false;runStarted=false;
        int state=hid.getConnectionState(device);
        if(state==BluetoothProfile.STATE_CONNECTED){connected=true;connectedDevices.add(device.getAddress().toUpperCase(Locale.ROOT));startRunner();return;}
        if(!hid.connect(device)){listener.onBadBleStatus("No se pudo conectar. Empareja el host desde Bluetooth.");return;}
        listener.onBadBleStatus("Conectando con "+safeName(device)+"…");
    }

    private void startRunner(){
        if(runStarted||(runner!=null&&runner.isAlive()))return;
        runStarted=true;
        runner=new Thread(()->execute(pendingScript),"BadBLE");runner.start();
    }
    private volatile String pendingScript="";

    void setPendingScript(String script){pendingScript=script;}
    void connectHost(BluetoothDevice device){
        if(hid==null||!registered){listener.onBadBleStatus("Activa el teclado HID primero.");return;}
        if(device==null){listener.onBadBleStatus("Elige un host emparejado.");return;}
        target=device;
        try{if(hid.getConnectionState(device)==BluetoothProfile.STATE_CONNECTED){connected=true;connectedDevices.add(device.getAddress().toUpperCase(Locale.ROOT));listener.onBadBleStatus("Host ya conectado.");return;}if(!hid.connect(device))listener.onBadBleStatus("No se pudo iniciar la conexión.");else listener.onBadBleStatus("Conectando con "+safeName(device)+"…");}
        catch(Exception e){listener.onBadBleStatus("Error al conectar: "+e.getClass().getSimpleName());}
    }
    void disconnectHost(BluetoothDevice device){try{if(hid!=null&&device!=null){hid.disconnect(device);connectedDevices.remove(device.getAddress().toUpperCase(Locale.ROOT));connected=false;listener.onBadBleStatus("Desconectando "+safeName(device)+"…");}}catch(Exception ignored){}}
    void cancel(){stop=true;listener.onBadBleStatus("Deteniendo BadBLE…");}

    private String validate(String script){
        if(script==null||script.trim().isEmpty())return "El payload está vacío.";
        if(script.length()>MAX_SCRIPT_CHARS)return "Payload demasiado largo (máximo 8 KiB).";
        int lines=script.split("\\n",-1).length;if(lines>MAX_LINES)return "Demasiadas líneas (máximo 600).";
        return null;
    }

    private void execute(String script){
        long started=SystemClock.elapsedRealtime();int sent=0;String outcome="completed";
        try{
            sleep(STARTUP_SETTLE_MS);
            String[] lines=script.replace("\r","").split("\n",-1);int defaultDelay=0;
            for(String raw:lines){
                if(stop)throw new InterruptedException("stopped");
                if(SystemClock.elapsedRealtime()-started>MAX_RUN_MS)throw new IllegalStateException("timeout");
                String line=raw.trim();if(line.isEmpty()||line.startsWith("REM")||line.startsWith("#"))continue;
                String upper=line.toUpperCase(Locale.ROOT);
                if(upper.startsWith("DEFAULT_DELAY ")||upper.startsWith("DEFAULTDELAY ")){
                    defaultDelay=clampInt(line.substring(line.indexOf(' ')+1).trim(),0,2000,defaultDelay);continue;
                }
                if(upper.startsWith("DELAY ")||upper.startsWith("WAIT ")){
                    sleep(clampInt(line.substring(line.indexOf(' ')+1).trim(),0,5000,0));continue;
                }
                if(upper.startsWith("STRING ")){sent+=typeString(line.substring(7));continue;}
                if(upper.equals("STRING"))continue;
                sent+=sendCombo(line);
                if(defaultDelay>0)sleep(defaultDelay);
                if(sent%25==0)listener.onBadBleLog("Enviadas "+sent+" pulsaciones…");
            }
            listener.onBadBleLog("Payload completado · "+sent+" pulsaciones");
        }catch(InterruptedException e){outcome="stopped";listener.onBadBleLog("Detenido por el usuario.");}
        catch(Exception e){outcome="failed";listener.onBadBleLog("Error: "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage()));}
        finally{stop=true;listener.onBadBleFinished(outcome);}
    }

    private int typeString(String text)throws Exception{
        int n=0;
        for(int i=0;i<text.length();i++){
            if(stop)throw new InterruptedException("stopped");
            char c=text.charAt(i);int code;int mod=0;
            if(c=='\n'){code=40;}
            else if(c=='\t'){code=43;}
            else if(c==' '){code=44;}
            else if(c>='a'&&c<='z'){code=4+(c-'a');}
            else if(c>='A'&&c<='Z'){code=4+(c-'A');mod=0x02;}
            else if(c>='1'&&c<='9'){code=30+(c-'1');}
            else if(c=='0'){code=39;}
            else{int[] shifted=shifted(c);if(shifted==null){listener.onBadBleLog("Carácter no soportado: "+c);continue;}code=shifted[0];mod=shifted[1];}
            if(!sendKey(code,mod))throw new IllegalStateException("sendReport rechazado");
            sleep(keyDelayMs);n++;
        }
        return n;
    }

    private int sendCombo(String line)throws Exception{
        String[] tokens=line.trim().split("\\s+");int mod=0;
        for(int i=0;i<tokens.length-1;i++)mod|=modifier(tokens[i]);
        int key=keyCode(tokens[tokens.length-1]);
        if(key<0){listener.onBadBleLog("Comando no soportado: "+line);return 0;}
        if(!sendKey(key,mod))throw new IllegalStateException("sendReport rechazado");
        sleep(keyDelayMs);return 1;
    }

    private boolean sendKey(int code,int mod)throws Exception{
        if(hid==null||target==null)return false;
        byte[] down={(byte)mod,0,(byte)code,0,0,0,0,0};
        boolean ok=hid.sendReport(target,0,down);
        sleep(Math.max(12,keyDelayMs));
        hid.sendReport(target,0,new byte[8]);
        return ok;
    }

    private void sleep(long ms)throws InterruptedException{
        long end=SystemClock.elapsedRealtime()+ms;
        while(SystemClock.elapsedRealtime()<end){if(stop)throw new InterruptedException("stopped");Thread.sleep(Math.min(20,end-SystemClock.elapsedRealtime()));}
    }
    private static int clampInt(String s,int min,int max,int fallback){try{return Math.max(min,Math.min(max,Integer.parseInt(s.trim())));}catch(Exception e){return fallback;}}
    private static int modifier(String token){
        switch(token.toUpperCase(Locale.ROOT)){case "CTRL":case "CONTROL":case "LEFTCTRL":return 0x01;case "SHIFT":case "LEFTSHIFT":return 0x02;case "ALT":case "LEFTALT":return 0x04;case "GUI":case "META":case "WINDOWS":case "LEFTMETA":return 0x08;case "RIGHTCTRL":return 0x10;case "RIGHTSHIFT":return 0x20;case "RIGHTALT":return 0x40;case "RIGHTGUI":case "RIGHTMETA":return 0x80;default:return 0;}
    }
    private static int[] shifted(char c){
        switch(c){
            case '!':return new int[]{30,2};case '@':return new int[]{31,2};case '#':return new int[]{32,2};case '$':return new int[]{33,2};
            case '%':return new int[]{34,2};case '^':return new int[]{35,2};case '&':return new int[]{36,2};case '*':return new int[]{37,2};
            case '(':return new int[]{38,2};case ')':return new int[]{39,2};case '_':return new int[]{45,2};case '+':return new int[]{46,2};
            case '{':return new int[]{47,2};case '}':return new int[]{48,2};case '|':return new int[]{49,2};case ':':return new int[]{51,2};
            case '"':return new int[]{52,2};case '~':return new int[]{53,2};case '<':return new int[]{54,2};case '>':return new int[]{55,2};
            case '?':return new int[]{56,2};case '-':return new int[]{45,0};case '=':return new int[]{46,0};case '[':return new int[]{47,0};
            case ']':return new int[]{48,0};case '\\':return new int[]{49,0};case ';':return new int[]{51,0};case '\'':return new int[]{52,0};
            case '`':return new int[]{53,0};case ',':return new int[]{54,0};case '.':return new int[]{55,0};case '/':return new int[]{56,0};
            default:return null;
        }
    }
    private static int keyCode(String token){
        String t=token.toUpperCase(Locale.ROOT);
        switch(t){
            case "ENTER":case "RETURN":return 40;case "ESC":case "ESCAPE":return 41;case "BACKSPACE":return 42;case "TAB":return 43;
            case "SPACE":return 44;case "DELETE":case "DEL":return 76;case "HOME":return 74;case "END":return 77;
            case "PAGEUP":case "PAGE_UP":return 75;case "PAGEDOWN":case "PAGE_DOWN":return 78;
            case "UP":case "UPARROW":return 82;case "DOWN":case "DOWNARROW":return 81;case "LEFT":case "LEFTARROW":return 80;case "RIGHT":case "RIGHTARROW":return 79;
            case "CAPSLOCK":case "CAPS_LOCK":return 57;case "INSERT":return 73;
            case "F1":return 58;case "F2":return 59;case "F3":return 60;case "F4":return 61;case "F5":return 62;case "F6":return 63;
            case "F7":return 64;case "F8":return 65;case "F9":return 66;case "F10":return 67;case "F11":return 68;case "F12":return 69;
            default:
                if(t.length()==1){char c=t.charAt(0);if(c>='A'&&c<='Z')return 4+(c-'A');if(c>='0'&&c<='9')return c=='0'?39:30+(c-'1');}
                return -1;
        }
    }
    private static String safeName(BluetoothDevice d){String n=d.getName();return n==null||n.isEmpty()?d.getAddress():n;}

    void close(){
        stop=true;registered=false;connected=false;connectedDevices.clear();
        if(hid!=null){try{hid.unregisterApp();}catch(Exception ignored){}}
        if(adapter!=null&&hid!=null)try{adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE,hid);}catch(Exception ignored){}
        hid=null;
    }
}
