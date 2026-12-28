/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Set;

/** Operator page for BadBLE. Requires the app in the foreground and a host
 *  already paired by the user; it never pairs silently. */
final class BadBleUi implements BadBle.Listener {
    private static final String[] COMMANDS={
            "STRING","DELAY","DEFAULT_DELAY","WAIT","ENTER","TAB","ESC","SPACE","BACKSPACE","DELETE",
            "HOME","END","PAGEUP","PAGEDOWN","UP","DOWN","LEFT","RIGHT",
            "F1","F2","F3","F4","F5","F6","F7","F8","F9","F10","F11","F12",
            "GUI","CTRL","ALT","SHIFT","REM"
    };
    private static volatile BadBleUi current;
    private final MainActivity a;
    private final BadBle engine;
    private final BroadcastReceiver hostReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(showing)a.runOnUiThread(()->{if(showing)a.render();});
        }
    };
    private final BroadcastReceiver disconnectReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            engine.disconnectHost(target);BadBleSession.stop();BadBleState.clear(a,"ui");uiOwned=false;target=null;
            if(showing)a.runOnUiThread(a::render);
        }
    };
    private boolean receiverRegistered,disconnectRegistered;
    private String status="Teclado HID inactivo.";
    private String log="";
    private String payloadText="STRING Hola desde LambdaOS\nENTER";
    private int keyDelay=18;
    private BluetoothDevice target;
    private boolean running,showing,uiOwned;
    private String badName="LambdaBLE",previousName=null;
    private TextView logView;
    private int suggestionStart=-1,suggestionEnd=-1;
    private String suggestionCommand="";

    BadBleUi(MainActivity activity){
        a=activity;current=this;
        engine=new BadBle(activity.getApplicationContext(),this);
        badName=a.getPreferences(0).getString("badble_name","LambdaBLE");
        keyDelay=a.getPreferences(0).getInt("badble_delay",18);
        IntentFilter filter=new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        try{a.registerReceiver(hostReceiver,filter,Context.RECEIVER_EXPORTED);receiverRegistered=true;}catch(Exception ignored){}
        try{a.registerReceiver(disconnectReceiver,new IntentFilter(BadBleSession.DISCONNECT_ACTION),Context.RECEIVER_NOT_EXPORTED);disconnectRegistered=true;}catch(Exception ignored){}
    }

    void landing(){a.navigate("badble");}
    void resume(){if(a.isBadBle()){showing=true;render();}}
    boolean back(){if(running){engine.cancel();return true;}engine.close();restoreName();showing=false;return false;}
    void close(){showing=false;if(uiOwned)BadBleState.clear(a,"ui");uiOwned=false;if(receiverRegistered){try{a.unregisterReceiver(hostReceiver);}catch(Exception ignored){}receiverRegistered=false;}if(disconnectRegistered){try{a.unregisterReceiver(disconnectReceiver);}catch(Exception ignored){}disconnectRegistered=false;}engine.close();restoreName();}
    private void applyName(){try{BluetoothAdapter ad=engine.adapter();if(ad==null)return;if(previousName==null)previousName=ad.getName();ad.setName(badName);}catch(Exception e){status=a.tr("No se pudo cambiar el nombre: ","Could not change the name: ")+e.getClass().getSimpleName();}}
    private void restoreName(){try{BluetoothAdapter ad=engine.adapter();if(ad!=null&&previousName!=null)ad.setName(previousName);}catch(Exception ignored){}finally{previousName=null;}}

    void render(){
        showing=true;logView=null;
        a.heading("BadBLE","Teclado HID por Bluetooth para un host propio o autorizado. El S10 debe estar en primer plano; no hay emparejamiento silencioso.");
        a.fact(a.tr("Estado","Status"),status);
        a.content.addView(a.text(a.tr("Nombre visible de BadBLE","BadBLE visible name"),13,false,a.secondary));
        EditText nameField=new EditText(a);nameField.setText(badName);nameField.setSingleLine(true);nameField.setTextColor(a.foreground);nameField.setHintTextColor(a.secondary);nameField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        a.content.addView(nameField,new LinearLayout.LayoutParams(-1,a.dp(52)));
        a.button(a.tr("Guardar nombre","Save name"),()->{String n=nameField.getText().toString().trim();if(n.isEmpty()||n.length()>32||n.indexOf('\n')>=0){a.notice(a.tr("Nombre inválido.","Invalid name."));return;}badName=n;a.getPreferences(0).edit().putString("badble_name",n).apply();applyName();status=a.tr("Nombre BadBLE actualizado: ","BadBLE name updated: ")+n;a.render();});
        a.button(a.tr("Activar teclado HID","Enable HID keyboard"),()->{BadBleSession.stop();applyName();engine.start();a.render();});
        if(!engine.isRegistered()){
            a.space(a.content,12);
            a.content.addView(a.text(a.tr("En el S23U/PC, olvida cualquier vínculo antiguo con LambdaOperator, busca "+badName+" y empareja. Luego vuelve aquí y elige el host.","On the S23U/PC, forget any old LambdaOperator bond, scan for "+badName+" and pair. Then come back and pick the host."),13,false,a.secondary));
            return;
        }
        a.button(a.tr("Hacer visible 120 s","Become discoverable for 120 s"),()->{Intent i=new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,120);a.startActivity(i);});
        a.button(a.tr("Actualizar hosts","Refresh hosts"),()->a.render());
        BluetoothAdapter adapter=engine.adapter();
        Set<BluetoothDevice> bonded=adapter==null?null:adapter.getBondedDevices();
        a.space(a.content,12);
        a.content.addView(a.text(a.tr("Hosts emparejados","Paired hosts"),13,false,a.secondary));
        if(bonded==null||bonded.isEmpty()){
            a.fact(a.tr("Sin hosts","No hosts"),a.tr("Empareja el S10 desde el otro móvil/PC.","Pair the S10 from the other phone/PC."));
        }else{
            for(BluetoothDevice d:bonded){
                String name=d.getName();if(name==null||name.isEmpty())name=d.getAddress();
                boolean online=engine.isConnected(d)||BadBleSession.isConnected(d.getAddress())||d.getAddress().equalsIgnoreCase(BadBleState.address(a));
                String label=(target!=null&&target.getAddress().equals(d.getAddress())?"✓ ":"")+name+" · "+(online?"conectado":"emparejado");
                a.button(label,()->{target=d;if(online){a.render();}else{uiOwned=true;engine.connectHost(d);a.render();}});
                if(online)a.button(a.tr("Desconectar · ","Disconnect · ")+name,()->{engine.disconnectHost(d);a.startService(new Intent(a,CoreService.class).setAction("badble_disconnect"));BadBleState.clear(a,"ui");uiOwned=false;target=null;a.render();});
            }
        }
        if(target!=null){
            a.fact(a.tr("Destino","Target"),safeName(target)+" · "+target.getAddress());
            a.space(a.content,12);
            a.content.addView(a.text(a.tr("Payload DuckyScript (solo host autorizado)","DuckyScript payload (authorized host only)"),13,false,a.secondary));
            EditText field=new EditText(a);
            field.setText(payloadText);field.setTextColor(a.foreground);field.setHintTextColor(a.secondary);
            field.setHint("STRING Hola\nENTER");field.setSingleLine(false);field.setMinLines(6);field.setGravity(Gravity.TOP|Gravity.START);
            field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8192)});
            a.content.addView(field,new LinearLayout.LayoutParams(-1,a.dp(220)));
            TextView suggestion=a.text("",12,false,a.secondary);suggestion.setPadding(a.dp(4),a.dp(2),a.dp(4),a.dp(2));a.content.addView(suggestion);
            field.addTextChangedListener(new TextWatcher(){
                @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                @Override public void onTextChanged(CharSequence s,int start,int before,int count){}
                @Override public void afterTextChanged(Editable s){payloadText=s.toString();updateSuggestion(field,suggestion);}
            });
            suggestion.setOnClickListener(v->insertSuggestion(field,suggestion));
            updateSuggestion(field,suggestion);
            a.content.addView(a.text(a.tr("ms entre teclas (5–200)","ms between keys (5–200)"),13,false,a.secondary));
            EditText delay=new EditText(a);delay.setText(Integer.toString(keyDelay));delay.setSingleLine(true);delay.setInputType(InputType.TYPE_CLASS_NUMBER);delay.setTextColor(a.foreground);delay.setHintTextColor(a.secondary);delay.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});
            a.content.addView(delay,new LinearLayout.LayoutParams(-1,a.dp(52)));
            a.button(a.tr("Importar .txt","Import .txt"),()->importPayload());
            a.button(a.tr("Ejecutar en este host","Run on this host"),()->confirm(field.getText().toString(),delay.getText().toString()));
            a.button(a.tr("Detener","Stop"),()->engine.cancel());
        }
        if(!log.isEmpty()){
            a.space(a.content,12);
            a.fact(a.tr("Actividad","Activity"),log);
            logView=a.text(log,13,false,a.secondary);a.content.addView(logView);
        }
        a.space(a.content,16);
        a.content.addView(a.text(a.tr("El host debe confiar en el S10; si no aparece, borra el vínculo antiguo, vuelve a activar el teclado HID y empareja de nuevo. Al salir de la página se desregistra el perfil.","The host must trust the S10; if it does not appear, forget the old bond, re-enable the HID keyboard and pair again. Leaving the page unregisters the profile."),13,false,a.secondary));
    }

    private void updateSuggestion(EditText field,TextView hint){
        int sel=field.getSelectionStart();if(sel<0)sel=field.getText().length();
        String text=field.getText().toString();int start=text.lastIndexOf('\n',sel-1)+1;int end=text.indexOf('\n',sel);if(end<0)end=text.length();
        String line=text.substring(start,end);String token=line.trim();
        int inLine=line.indexOf(token);String first=token.split("\\s+")[0].toUpperCase();
        suggestionStart=-1;suggestionEnd=-1;suggestionCommand="";
        if(first.isEmpty()){hint.setVisibility(View.GONE);return;}
        for(String cmd:COMMANDS){
            if(cmd.startsWith(first)&&!cmd.equals(first)){
                suggestionStart=start+inLine;suggestionEnd=suggestionStart+first.length();suggestionCommand=cmd;
                String suffix=cmd.substring(first.length());
                hint.setText(a.tr("Sugerencia: ","Suggestion: ")+suffix+a.tr("  (toca para completar)","  (tap to complete)"));
                hint.setVisibility(View.VISIBLE);return;
            }
        }
        hint.setVisibility(View.GONE);
    }
    private void insertSuggestion(EditText field,TextView hint){
        if(suggestionStart<0||suggestionCommand.isEmpty())return;
        Editable e=field.getText();e.replace(suggestionStart,suggestionEnd,suggestionCommand);field.setSelection(suggestionStart+suggestionCommand.length());payloadText=e.toString();hint.setVisibility(View.GONE);
    }

    private static final int REQUEST_IMPORT=91;
    private void importPayload(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain");
        a.startActivityForResult(i,REQUEST_IMPORT);
    }
    boolean activityResult(int request,int result,Intent data){
        if(request!=REQUEST_IMPORT)return false;
        if(result!=android.app.Activity.RESULT_OK||data==null||data.getData()==null)return true;
        try(java.io.InputStream in=a.getContentResolver().openInputStream(data.getData())){
            byte[] b=new byte[8193];int n=in.read(b);if(n<0)n=0;if(n>8192){a.notice(a.tr("El archivo supera 8 KiB.","The file exceeds 8 KiB."));return true;}
            payloadText=new String(b,0,n,java.nio.charset.StandardCharsets.UTF_8);a.render();a.notice(a.tr("Payload importado.","Payload imported."));
        }catch(Exception e){a.notice(a.tr("No se pudo importar: ","Could not import: ")+e.getMessage());}
        return true;
    }
    private void confirm(String script,String delayText){
        if(script==null||script.trim().isEmpty()){a.notice(a.tr("El payload está vacío.","Payload is empty."));return;}
        int delay;try{delay=Integer.parseInt(delayText.trim());}catch(Exception e){a.notice(a.tr("Delay inválido (5–200 ms).","Invalid delay (5–200 ms)."));return;}
        if(delay<5||delay>200){a.notice(a.tr("El delay debe estar entre 5 y 200 ms; para más usa WAIT.","Delay must be 5–200 ms; use WAIT for longer."));return;}
        new AlertDialog.Builder(a).setTitle("BadBLE")
            .setMessage(a.tr("Se enviarán las pulsaciones a ","Keystrokes will be sent to ")+safeName(target)+" ("+target.getAddress()+") cada "+delay+" ms.\n\n"+a.tr("Solo para un host propio o autorizado. Mantén esta pantalla abierta.","Owned or authorized host only. Keep this screen open."))
                .setNegativeButton(a.tr("Cancelar","Cancel"),null)
                .setPositiveButton(a.tr("Ejecutar","Run"),(v,w)->{payloadText=script;keyDelay=delay;a.getPreferences(0).edit().putInt("badble_delay",delay).apply();running=true;engine.setKeyDelay(delay);engine.connect(target,script);a.render();}).show();
    }

    private static String safeName(BluetoothDevice d){String n=d.getName();return n==null||n.isEmpty()?d.getAddress():n;}

    @Override public void onBadBleStatus(String s){status=s;if(engine.isConnected(target))BadBleState.set(a,"ui",target.getAddress());else if(uiOwned)BadBleState.clear(a,"ui");a.runOnUiThread(a::render);}
    @Override public void onBadBleLog(String line){
        log=line;running=true;
        if(logView!=null)a.runOnUiThread(()->logView.setText(log));
    }
    @Override public void onBadBleFinished(String outcome){
        running=false;status=outcome.equals("completed")?a.tr("Payload completado.","Payload completed."):a.tr("BadBLE detenido.","BadBLE stopped.");
        a.runOnUiThread(a::render);
    }
}
