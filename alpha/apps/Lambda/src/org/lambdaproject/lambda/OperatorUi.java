/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.os.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Native UI is an IPC client, not the owner of scans or their lifetime. */
final class OperatorUi {
    private final MainActivity a;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private String id,exportJson,pendingTool;
    private JSONObject pendingArgs;
    private TextView progress;
    private boolean viewingJob,resumed=true,destroyed;
    private BroadcastReceiver usbReceiver;
    private boolean submitting;
    private int generation;
    OperatorUi(MainActivity a){this.a=a;id=a.getPreferences(0).getString("last_core_job",null);}
    private String t(String es,String en){return a.tr(es,en);}
    private JSONObject obj(){return new JSONObject();}
    private JSONObject params(String k,Object v){try{return new JSONObject().put(k,v);}catch(Exception e){throw new IllegalStateException(e);}}
    private interface Result{void accept(JSONObject r)throws Exception;}
    private void call(String method,JSONObject req,Result result){
        int version=generation;
        io.execute(()->{JSONObject response;
            try{Bundle b=a.getContentResolver().call(CoreProvider.URI,method,req.toString(),null);response=new JSONObject(b.getString("json"));}
            catch(Exception e){response=CoreEngine.error(e);}
            JSONObject value=response;main.post(()->{if(method.equals("submit"))submitting=false;if(destroyed||version!=generation)return;try{result.accept(value);}catch(Exception e){a.notice(e.getMessage());}});
        });
    }
    void beforeRender(){generation++;viewingJob=false;main.removeCallbacks(poll);}
    void pause(){resumed=false;main.removeCallbacks(poll);}
    void resume(){resumed=true;if(viewingJob)main.post(poll);}
    void destroy(){destroyed=true;main.removeCallbacksAndMessages(null);if(usbReceiver!=null){a.unregisterReceiver(usbReceiver);usbReceiver=null;}io.shutdownNow();}
    private final Runnable poll=()->refreshJob(false);
    private String[] required(){return new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.POST_NOTIFICATIONS};}
    void permissions(){ArrayList<String> missing=new ArrayList<>();for(String p:required())if(a.checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)missing.add(p);
        if(missing.isEmpty())a.notice(t("Permisos concedidos.","Permissions granted."));else a.requestPermissions(missing.toArray(new String[0]),82);}
    void backgroundPermission(){
        if(a.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED){a.notice(t("Acceso en segundo plano concedido.","Background access granted."));return;}
        new AlertDialog.Builder(a).setTitle(t("Auditorías en segundo plano","Background audits"))
            .setMessage(t("Android exige Ubicación → Permitir siempre para leer resultados Wi-Fi fuera de la app. Core solo escanea cuando se lo pides; no inicia seguimiento de ubicación.","Android requires Location → Allow all the time to read Wi-Fi results outside the app. Core scans only when requested; it does not start location tracking."))
            .setNegativeButton(t("Ahora no","Not now"),null).setPositiveButton(t("Abrir permisos","Open permissions"),(d,w)->a.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+a.getPackageName())))).show();
    }
    void permissionsResult(int code){if(code!=82)return;if(pendingTool!=null){String tool=pendingTool;JSONObject args=pendingArgs;pendingTool=null;run(tool,args,false);}else a.render();}
    private boolean authorized(String tool){
        if(tool.startsWith("wifi."))return a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
        if(tool.startsWith("bluetooth."))return a.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED&&a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED&&(!tool.equals("bluetooth.spam")||a.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED);
        return true;
    }
    private void run(String tool,JSONObject args){run(tool,args,true);}
    private void run(String tool,JSONObject args,boolean ask){
        if(submitting)return;
        if(!authorized(tool)){if(ask){pendingTool=tool;pendingArgs=args;permissions();}else a.notice(t("Faltan permisos. Actívalos en Ajustes → Lambda.","Permissions missing. Enable them in Settings → Lambda."));return;}
        JSONObject req=params("tool",tool);try{req.put("args",args).put("request_id",UUID.randomUUID().toString());}catch(Exception e){throw new IllegalStateException(e);}
        submitting=true;
        call("submit",req,r->{submitting=false;if(!r.optBoolean("ok")){a.notice(r.optString("detail"));return;}id=r.getJSONObject("job").getString("id");a.getPreferences(0).edit().putString("last_core_job",id).apply();a.navigate("job");});
    }
    void category(int category){
        String[] titles={"Wi-Fi","Bluetooth","USB"};
        String[] desc={t("Redes, señal y configuración de seguridad.","Networks, signal and security configuration."),t("Dispositivos cercanos y servicios anunciados.","Nearby devices and advertised services."),t("Accesorios, interfaces y superficie USB.","Accessories, interfaces and USB exposure.")};
        if(category==0){a.handshake.category();return;}
        a.heading(titles[category],desc[category]);
        if(category==1){
            LinearLayout filters=new LinearLayout(a);
            TextView todo=a.text(t("Todo","All"),14,true,a.background);todo.setGravity(Gravity.CENTER);todo.setSelected(true);a.card(todo,a.foreground,26);
            filters.addView(todo,new LinearLayout.LayoutParams(0,a.dp(48),1));
            a.content.addView(filters);a.space(a.content,24);
            action(t("Escaneo rápido","Quick scan"),t("Escanear BLE y Classic, elegir un dispositivo autorizado y ejecutar todas las comprobaciones no destructivas","Scan BLE and Classic, pick an authorized device and run all non-destructive checks"),1,true,()->run("bluetooth.scan_all",params("seconds",8)));
            action("Bluetooth Classic",t("Descubre equipos visibles y audita sus servicios SDP","Discover visible devices and audit their SDP services"),1,false,()->run("bluetooth.classic_scan",params("seconds",15)));
            action("BadBLE",t("Teclado HID por Bluetooth para un host autorizado (DuckyScript)","Bluetooth HID keyboard for an authorized host (DuckyScript)"),1,false,()->a.badble.landing());
            action(t("Bluetooth spam","Bluetooth spam"),t("Anuncios BLE de prueba · perfiles y duración","Test BLE advertisements · profiles and duration"),1,false,()->a.blespam.landingSpam());
            action("Bluetooth Flood",t("Anuncia un nombre elegido como tantas identidades BLE falsas como permita el controlador","Broadcasts a chosen name under as many fake BLE identities as the controller allows"),1,false,()->a.blespam.landingFlood());
            return;
        }
        TextView tag=a.text(t("AUDITORÍA LOCAL", "LOCAL AUDIT"),11,true,a.secondary);tag.setLetterSpacing(.13f);a.content.addView(tag);a.space(a.content,16);
        action(t("Inspeccionar USB","Inspect USB"),t("VID/PID · interfaces · endpoints","VID/PID · interfaces · endpoints"),2,true,()->run("usb.inventory",obj()));
        action(t("Auditar superficie USB","Audit USB exposure"),t("HID · almacenamiento · dispositivos compuestos","HID · storage · composite devices"),4,false,()->run("usb.audit",obj()));
        action(t("Observar conexiones","Watch connections"),t("Conexiones y desconexiones · 15 segundos","Attach and detach events · 15 seconds"),2,false,()->run("usb.watch",params("seconds",15)));
        action(t("Capacidades del sistema","System capabilities"),t("Kernel · interfaces · hardware detectado","Kernel · interfaces · detected hardware"),6,false,()->run("system.capabilities",obj()));
        a.space(a.content,12);a.content.addView(a.text(t("Conecta el accesorio mediante un adaptador USB-C OTG. El cable del PC no aparece como un periférico.","Connect an accessory through USB-C OTG. The PC cable is not a host-mode peripheral."),14,false,a.secondary));
        a.space(a.content,16);
        a.content.addView(a.text(t("Las tareas siguen activas al salir de esta pantalla. Puedes detenerlas desde Sesiones.","Tasks continue when you leave this screen. Stop them from Sessions."),13,false,a.secondary));
    }
    private void action(String title,String subtitle,int glyph,boolean primary,Runnable run){
        LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(a.dp(16),a.dp(17),a.dp(16),a.dp(17));
        int ink=primary?a.background:a.foreground;row.addView(new Glyph(a,glyph,ink),new LinearLayout.LayoutParams(a.dp(34),a.dp(34)));
        LinearLayout text=a.column();text.setPadding(a.dp(16),0,a.dp(4),0);text.addView(a.text(title,17,true,ink));a.space(text,6);text.addView(a.text(subtitle,12,false,primary?(a.dark?0xff505254:0xffD5D5D5):a.secondary));
        row.addView(text,new LinearLayout.LayoutParams(0,-2,1));a.card(row,primary?a.foreground:a.surface,16);
        a.content.addView(row,new LinearLayout.LayoutParams(-1,-2));a.touch(row,title,run);a.space(a.content,10);
    }
    void job(){viewingJob=true;if(id==null){a.heading(t("Sesión","Session"),t("Selecciona una tarea.","Select a task."));return;}a.heading(t("Preparando resultados","Preparing results"),t("Lambda Core conserva esta tarea.","Lambda Core retains this task."));refreshJob(true);}
    private void refreshJob(boolean first){
        if(!viewingJob||!resumed||id==null)return;
        call("get",params("id",id),r->{if(!r.optBoolean("ok")){a.notice(r.optString("detail"));return;}
            JSONObject job=r.getJSONObject("job");boolean active=Arrays.asList("running","queued").contains(job.optString("state"));
            if(first||!active||progress==null)drawJob(job);else progress.setText(t("En curso", "Running")+" · "+Math.max(0,(System.currentTimeMillis()-job.optLong("started_ms",job.optLong("created_ms")))/1000)+" s");
            if(active&&viewingJob&&resumed)main.postDelayed(poll,700);
        });
    }
    private String label(String tool){switch(tool){
        case "wps.oneshot":return "OneShot · WPS";
        case "benchmark.wpa":return "Cracking speed test · WPA/PMKID";
        case "crack.wpa":return "Cracking · WPA";
        case "wifi.connect_verified":return t("Conexión Wi-Fi","Wi-Fi connection");
        case "radio.enhancer":return "WiFi enhancer";case "radio.scan":return t("Exploración en modo monitor","Monitor survey");case "radio.capture":return "Handshake capture";case "radio.deauth":return "Deauth";case "radio.release":return t("Restauración de antena","Adapter restoration");
        case "wifi.scan":return t("Redes cercanas","Nearby networks");case "wifi.cached":return t("Redes en caché","Cached networks");case "wifi.audit":return t("Seguridad Wi-Fi","Wi-Fi security");case "wifi.channels":return t("Mapa de canales","Channel map");case "wifi.link":return t("Mi conexión","My connection");case "wifi.signal":return t("Señal Wi-Fi","Wi-Fi signal");
        case "bluetooth.scan_all":return t("Escaneo rápido","Quick scan");case "bluetooth.ble_scan":return t("Bluetooth LE","Bluetooth LE");case "bluetooth.classic_scan":return "Bluetooth Classic";case "bluetooth.audit":return t("Exposición Bluetooth","Bluetooth exposure");case "bluetooth.audit_target":return t("Escaneo rápido","Quick scan");case "bluetooth.sdp":return "SDP BlueZ";case "bluetooth.write_probe":return "Write probe";case "bluetooth.badble":return "BadBLE";case "bluetooth.status":return t("Adaptador Bluetooth","Bluetooth adapter");case "bluetooth.bonded":return t("Dispositivos vinculados","Paired devices");case "bluetooth.gatt":return "Servicios GATT";case "bluetooth.spam":return "Bluetooth spam";case "bluetooth.flood":return "Bluetooth Flood";
        case "usb.inventory":return t("Dispositivos USB","USB devices");case "usb.audit":return t("Superficie USB","USB exposure");case "usb.watch":return t("Conexiones USB","USB connections");case "usb.descriptors":return t("Descriptores USB","USB descriptors");default:return t("Capacidades del sistema","System capabilities");}}
    private String state(String s){switch(s){case "completed":return t("Completada","Completed");case "partial":return t("Resultado parcial","Partial result");case "queued":return t("En cola","Queued");case "running":return t("En curso","Running");case "cancelled":return t("Cancelada","Cancelled");case "interrupted":return t("Interrumpida","Interrupted");case "permission_denied":return t("Permiso pendiente","Permission required");default:return t("No completada","Not completed");}}
    private void drawJob(JSONObject job)throws Exception {
        a.content.removeAllViews();progress=null;String tool=job.getString("tool"),status=job.getString("state");
        a.heading(label(tool),state(status)+"  ·  "+new SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(new Date(job.getLong("created_ms"))));
        if(Arrays.asList("queued","running").contains(status)){
            ProgressBar bar=new ProgressBar(a);bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(a.foreground));
            LinearLayout center=a.column();center.setGravity(Gravity.CENTER);center.setPadding(0,a.dp(48),0,a.dp(48));center.addView(bar,new LinearLayout.LayoutParams(a.dp(42),a.dp(42)));a.space(center,24);
            progress=a.text(state(status),18,true,a.foreground);progress.setGravity(Gravity.CENTER);center.addView(progress);a.space(center,12);
            TextView hint=a.text(t("Puedes salir. El servicio sigue trabajando.","You can leave. The service keeps working."),13,false,a.secondary);hint.setGravity(Gravity.CENTER);center.addView(hint);a.content.addView(center);
            a.button(t("Detener tarea","Stop task"),()->call("cancel",params("id",id),r->refreshJob(true)));return;
        }
        if(job.has("error")){a.fact(t("Detalle","Detail"),job.getString("error"));
            if(job.getString("error").startsWith("location_access_not_allowed"))a.button(t("Permitir Wi-Fi en segundo plano","Allow background Wi-Fi"),this::backgroundPermission);
            else a.button(t("Revisar permisos","Review permissions"),this::permissions);
        }
        JSONObject result=job.optJSONObject("result");if(result!=null){boolean audit=tool.equals("bluetooth.audit_target");
            if(!tool.equals("bluetooth.audit_target"))a.fact(t("Resumen","Summary"),summary(tool,result));
            if(status.equals("partial"))a.fact(t("Aviso","Notice"),tool.equals("benchmark.wpa")?result.optString("stop_reason"):t("No se ha confirmado un escaneo nuevo. Se muestran datos de caché con su antigüedad.","A new scan was not confirmed. Cached observations include their age."));
            if(tool.equals("benchmark.wpa")){
                JSONArray rows=result.optJSONArray("rows");
                if(rows!=null)for(int n=0;n<rows.length();n++){JSONObject row=rows.getJSONObject(n);String test=row.optString("test");
                    if(!test.endsWith("_4800")&&!test.equals("wpa_engine"))continue;
                    double speed=row.optDouble(test.equals("wpa_engine")?"engine_keys_per_second":"effective_keys_per_second",0);
                    a.fact(test, String.format(Locale.getDefault(),"%.2f s · %.0f ",row.optLong("wall_ms")/1000.0,speed)+t("contraseñas/s","passwords/s"));
                }
            }
            if(result.has("networks"))networks(result.getJSONArray("networks"),job.getString("id"));
            if(result.has("channels"))channels(result.getJSONArray("channels"));
            if(result.has("samples"))signal(result);
            if(result.has("devices"))devices(result.getJSONArray("devices"),tool,job.getString("id"));
            if(result.has("findings")&&!audit)findings(result.getJSONArray("findings"));
            if(result.has("checks")&&!audit)checks(result.getJSONArray("checks"));
            if(result.has("vulnerabilities")&&!audit)vulnerabilities(result.getJSONArray("vulnerabilities"),job,result.optString("source").equals("classic_scan")||result.optString("source").equals("scan_all"));
            if(audit)auditReport(job,result);
            if(tool.equals("wifi.link")){a.fact("SSID",result.optString("ssid"));a.fact(t("Señal / velocidad de enlace","Signal / link speed"),result.optInt("rssi_dbm")+" dBm · "+result.optInt("link_speed_mbps")+" Mbps");a.fact("DNS / IP / rutas",result.optJSONArray("links").toString(2));}
            if(tool.equals("bluetooth.status"))for(String k:new String[]{"enabled","le_2m_phy","le_coded_phy","extended_advertising","offloaded_filtering","bonded_count"})a.fact(k.replace('_',' '),String.valueOf(result.opt(k)));
            if(tool.equals("system.capabilities")){a.fact("Kernel",result.optString("kernel"));a.fact(t("Interfaces","Interfaces"),result.optJSONArray("interfaces").toString(2));a.fact(t("Monitor / inyección","Monitor / injection"),t("No verificados. Se necesita validar firmware y adaptador.","Not verified. Firmware and adapter validation is required."));}
            if(tool.equals("bluetooth.sdp"))a.fact("SDP · BlueZ/BT500",result.getJSONArray("services").toString(2));
            else if(result.has("services")&&!audit)a.fact("GATT",result.getJSONArray("services").toString(2));
            if(result.has("events"))a.fact(t("Eventos","Events"),result.getJSONArray("events").toString(2));
            if(result.has("descriptors_hex"))a.fact(t("Descriptores (hex)","Descriptors (hex)"),result.getString("descriptors_hex"));
            if(result.has("scope"))a.fact(t("Alcance de la prueba","Test scope"),scope(tool,result));
        }
        a.space(a.content,12);a.fact(t("Tiempo de ejecución","Execution time"),String.format(Locale.getDefault(),"%.2f s",job.optLong("duration_ms")/1000.0));
        a.button(t("Exportar informe JSON","Export JSON report"),()->{exportJson=job.toString();Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"lambda-"+job.optString("id")+".json");a.startActivityForResult(i,83);});
        a.button(t("Ver datos completos","View raw data"),()->{TextView raw=a.text(job.toString(),12,false,a.foreground);raw.setTextIsSelectable(true);raw.setPadding(a.dp(20),a.dp(16),a.dp(20),a.dp(16));ScrollView scroll=new ScrollView(a);scroll.addView(raw);new AlertDialog.Builder(a).setTitle("Core API v1").setView(scroll).setPositiveButton(t("Cerrar","Close"),null).show();});
    }
    /** Only writable characteristics discovered by the audit are offered, one 0x00 byte each. */
    private void auditReport(JSONObject job,JSONObject result)throws Exception {
        String name=result.optString("name",result.optString("address"));String address=result.optString("address");
        a.fact(t("Objetivo","Target"),name+" · "+address);
        JSONArray vulns=result.optJSONArray("vulnerabilities");
        int count=vulns==null?0:vulns.length();
        a.fact(t("Posibles vulnerabilidades","Possible vulnerabilities"),count==0?t("Ninguna con estas comprobaciones","None with these checks"):Integer.toString(count));
        if(count==0)a.content.addView(a.text(t("No equivale a que sea seguro: solo no se han encontrado superficies con estas reglas.","This is not proof of safety: no surfaces matched these rules."),13,false,a.secondary));
        if(vulns!=null)vulnerabilities(vulns,job,"scan_all".equals(result.optString("source"))||"classic_scan".equals(result.optString("source")));
        writeProbeButtons(job,result);
        a.button(t("Detalles técnicos","Technical details"),()->{
            try{JSONObject d=new JSONObject().put("checks",result.optJSONArray("checks")).put("findings",result.optJSONArray("findings")).put("services",result.optJSONArray("services")).put("address",address);
                TextView raw=a.text(d.toString(2),12,false,a.foreground);raw.setTextIsSelectable(true);raw.setPadding(a.dp(20),a.dp(16),a.dp(20),a.dp(16));ScrollView scroll=new ScrollView(a);scroll.addView(raw);
                new AlertDialog.Builder(a).setTitle(t("Detalles técnicos","Technical details")).setView(scroll).setPositiveButton(t("Cerrar","Close"),null).show();
            }catch(Exception e){a.notice(e.getMessage());}
        });
    }
    private void checks(JSONArray items)throws Exception {
        for(int i=0;i<items.length();i++){JSONObject c=items.getJSONObject(i);
            a.fact(t("Check · ","Check · ")+c.optString("check"),c.optString("status")+" · "+c.optString("detail"));
        }
    }
    private String severityLabel(String s){
        if("high".equals(s))return t("Riesgo alto","High risk");
        if("medium".equals(s))return t("Riesgo medio","Medium risk");
        if("low".equals(s))return t("Riesgo bajo","Low risk");
        if("review".equals(s))return t("Revisar","Review");
        return t("Información","Information");
    }
    private void vulnerabilities(JSONArray items,JSONObject job,boolean classic)throws Exception {
        if(items.length()==0)return;
        JSONObject args=job.optJSONObject("args");String snapshot=args==null?"":args.optString("snapshot_id"),address=args==null?"":args.optString("address");
        for(int i=0;i<items.length();i++){JSONObject v=items.getJSONObject(i);
            a.fact(v.optString("name"),severityLabel(v.optString("severity"))+" · "+v.optString("what")+" · "+v.optInt("count")+" evidencia(s)");
            JSONArray actions=v.optJSONArray("actions");
            if(classic&&actions!=null)for(int j=0;j<actions.length();j++)if(actions.optString(j).equals("sdp_bluez")&&!snapshot.isEmpty()&&!address.isEmpty())
                a.button(t("SDP BlueZ · ","SDP BlueZ · ")+v.optString("name"),()->{try{JSONObject p=params("snapshot_id",snapshot).put("address",address).put("authorized",true);run("bluetooth.sdp",p);}catch(Exception e){a.notice(e.getMessage());}});
        }
    }
    private void writeProbeButtons(JSONObject job,JSONObject result)throws Exception {
        JSONObject args=job.optJSONObject("args");JSONArray services=result.optJSONArray("services");
        if(args==null||services==null)return;
        String snapshot=args.optString("snapshot_id"),address=args.optString("address");if(snapshot.isEmpty()||address.isEmpty())return;
        int added=0;
        for(int i=0;i<services.length()&&added<4;i++){
            JSONObject service=services.getJSONObject(i);JSONArray chars=service.optJSONArray("characteristics");if(chars==null)continue;
            for(int j=0;j<chars.length()&&added<4;j++){
                JSONObject ch=chars.getJSONObject(j);int props=ch.optInt("properties");
                if((props&0x08)==0&&(props&0x04)==0)continue;
                String uuid=ch.optString("uuid");added++;
                a.button(t("Write probe · ","Write probe · ")+uuid,()->new AlertDialog.Builder(a).setTitle(t("Probar escritura","Test write"))
                    .setMessage(t("Se enviará un único byte 0x00 a esta characteristic. Puede cambiar el estado del dispositivo; solo para un objetivo propio o autorizado. No se reintenta ni se hace fuzzing.\n\n","One 0x00 byte will be sent to this characteristic. It may change device state; owned or authorized target only. No retries or fuzzing.\n\n")+uuid)
                    .setNegativeButton(t("Cancelar","Cancel"),null)
                    .setPositiveButton(t("Escribir 0x00","Write 0x00"),(v,w)->{try{JSONObject p=params("snapshot_id",snapshot).put("address",address).put("characteristic_uuid",uuid).put("authorized",true);run("bluetooth.write_probe",p);}catch(Exception e){a.notice(e.getMessage());}}).show());
            }
        }
    }
    private void networks(JSONArray nets,String snapshot)throws Exception {
        a.button(t("Auditar este escaneo","Audit this scan"),()->run("wifi.audit",params("snapshot_id",snapshot)));
        a.button(t("Ver sus canales","View its channels"),()->run("wifi.channels",params("snapshot_id",snapshot)));
        for(int i=0;i<nets.length();i++){JSONObject n=nets.getJSONObject(i);String ssid=n.optString("ssid");
            LinearLayout row=a.column();row.setPadding(a.dp(16),a.dp(15),a.dp(16),a.dp(15));a.card(row,a.surface,12);
            row.addView(a.text(ssid.isEmpty()?t("SSID oculto","Hidden SSID"):ssid,17,true,a.foreground));a.space(row,7);
            row.addView(a.text(n.optString("security")+"  ·  "+n.optString("band")+"  ·  ch "+n.optInt("channel"),13,false,a.secondary));a.space(row,6);
            row.addView(a.text(n.optInt("rssi_dbm")+" dBm  ·  "+n.optString("bssid"),12,false,a.secondary));
            a.space(row,9);row.addView(new Meter(a,n.optInt("rssi_dbm"),-100,-30,a.foreground,a.divider),new LinearLayout.LayoutParams(-1,a.dp(3)));
            a.content.addView(row);a.space(a.content,8);a.touch(row,ssid,()->new AlertDialog.Builder(a).setTitle(n.optString("ssid")).setMessage(n.toString()).setPositiveButton(t("Cerrar","Close"),null).show());
        }if(nets.length()==0)a.fact(t("Sin resultados","No results"),t("No se observaron redes en esta muestra.","No networks were observed in this sample."));
    }
    private void channels(JSONArray rows)throws Exception {int largest=1;for(int i=0;i<rows.length();i++)largest=Math.max(largest,rows.getJSONObject(i).getInt("count"));
        for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);a.fact(r.getString("band")+"  /  "+t("Canal ","Channel ")+r.getInt("channel"),r.getInt("count")+" BSSID · "+r.getInt("strongest_dbm")+" dBm");a.content.addView(new Meter(a,r.getInt("count"),0,largest,a.foreground,a.divider),new LinearLayout.LayoutParams(-1,a.dp(8)));a.space(a.content,20);}}
    private void signal(JSONObject r)throws Exception {a.fact(t("Rango de señal","Signal range"),r.getInt("min_dbm")+" → "+r.getInt("max_dbm")+" dBm");JSONArray samples=r.getJSONArray("samples");
        LinearLayout chart=new LinearLayout(a);chart.setGravity(Gravity.BOTTOM);for(int i=0;i<samples.length();i++){int dbm=samples.getJSONObject(i).getInt("rssi_dbm");View v=new View(a);v.setBackgroundColor(a.foreground);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,a.dp(Math.max(4,dbm+110)),1);p.setMargins(a.dp(2),0,a.dp(2),0);chart.addView(v,p);}a.content.addView(chart,new LinearLayout.LayoutParams(-1,a.dp(110)));a.space(a.content,24);}
    private void devices(JSONArray items,String tool,String snapshot)throws Exception {
        boolean usb=tool.startsWith("usb.");
        if(!usb&&!tool.equals("bluetooth.audit")&&!tool.equals("bluetooth.scan_all"))a.button(t("Analizar esta muestra","Analyze this sample"),()->run("bluetooth.audit",params("snapshot_id",snapshot)));
        if(items.length()==0)a.fact(t("Sin dispositivos","No devices"),usb?t("Conecta un accesorio OTG y vuelve a inspeccionar.","Attach an OTG accessory and inspect again."):t("No se han observado dispositivos en esta muestra.","No devices were observed in this sample."));
        for(int i=0;i<items.length();i++){
            JSONObject d=items.getJSONObject(i);String name=d.optString("name");if(name.isEmpty()||name.equals("null"))name=usb?"USB":t("Sin nombre","Unnamed");
            String sub=usb?d.optString("vid_pid")+" · "+d.getJSONArray("interfaces").length()+t(" interfaces"," interfaces"):d.optString("address")+(d.has("rssi_dbm")?" · "+d.optInt("rssi_dbm")+" dBm":"");
            final String title=name, detail=d.toString(2);
            action(name,sub,usb?2:1,false,()->{
                AlertDialog.Builder dialog=new AlertDialog.Builder(a).setTitle(title).setMessage(detail).setNegativeButton(t("Cerrar","Close"),null);
                if(tool.equals("bluetooth.classic_scan")||(tool.equals("bluetooth.scan_all")&&d.optBoolean("classic")))
                    dialog.setPositiveButton(t("SDP BlueZ","BlueZ SDP"),(v,w)->new AlertDialog.Builder(a).setTitle(t("SDP con BlueZ","SDP via BlueZ"))
                        .setMessage(t("Consulta SDP read-only a través del BT500/hci0 con sdptool. No empareja, no abre RFCOMM ni escribe.\n\n","Read-only SDP query through BT500/hci0 with sdptool. No pairing, RFCOMM or writes.\n\n")+d.optString("address"))
                        .setNegativeButton(t("Cancelar","Cancel"),null)
                        .setPositiveButton(t("Consultar","Query"),(x,y)->{JSONObject p=params("snapshot_id",snapshot);try{p.put("address",d.getString("address")).put("authorized",true);run("bluetooth.sdp",p);}catch(Exception e){a.notice(e.getMessage());}}).show());
                if(tool.equals("bluetooth.ble_scan")||tool.equals("bluetooth.classic_scan")||tool.equals("bluetooth.scan_all"))
                    dialog.setNeutralButton(t("Escaneo rápido","Quick scan"),(v,w)->new AlertDialog.Builder(a).setTitle(t("Escaneo rápido","Quick scan"))
                        .setMessage(t("Solo para un dispositivo propio o con autorización. Se conectará si es conectable, enumerará GATT y leerá las características legibles; en Classic consultará SDP. No se escriben valores. Android puede reintentar una lectura protegida y abrir un emparejamiento: cancela el aviso si aparece.\n\n","Owned or authorized device only. It will connect if connectable, enumerate GATT and read readable characteristics; on Classic it queries SDP. No values are written. Android may retry a protected read and start pairing: cancel the prompt if it appears.\n\n")+d.optString("address"))
                        .setNegativeButton(t("Cancelar","Cancel"),null)
                        .setPositiveButton(t("Probar","Test"),(x,y)->{JSONObject p=params("snapshot_id",snapshot);try{p.put("address",d.getString("address")).put("authorized",true);run("bluetooth.audit_target",p);}catch(Exception e){a.notice(e.getMessage());}}).show());
                if((tool.equals("bluetooth.ble_scan")||(tool.equals("bluetooth.scan_all")&&d.optBoolean("ble")))&&d.optBoolean("connectable"))dialog.setPositiveButton(t("Inspeccionar GATT","Inspect GATT"),(v,w)->new AlertDialog.Builder(a).setTitle(t("Conectar al dispositivo","Connect to device"))
                    .setMessage(t("Solo para un dispositivo propio o autorizado. Se enumerarán los servicios; no se leerán ni escribirán valores.","Use an owned or authorized device. Services will be enumerated; no values will be read or written."))
                    .setNegativeButton(t("Cancelar","Cancel"),null).setPositiveButton(t("Conectar","Connect"),(x,y)->{JSONObject p=params("snapshot_id",snapshot);try{p.put("address",d.getString("address"));run("bluetooth.gatt",p);}catch(Exception e){a.notice(e.getMessage());}}).show());
                if(usb)dialog.setPositiveButton(t("Descriptores","Descriptors"),(v,w)->usbDescriptors(d,snapshot));dialog.show();
            });
        }
    }
    private void usbDescriptors(JSONObject d,String snapshot){try{
        UsbManager u=a.getSystemService(UsbManager.class);UsbDevice device=u.getDeviceList().get(d.getString("device"));if(device==null){a.notice(t("El accesorio se ha desconectado.","Accessory disconnected."));return;}
        JSONObject p=params("snapshot_id",snapshot).put("device",d.getString("device"));
        if(u.hasPermission(device)){run("usb.descriptors",p);return;}
        String action="org.lambdaproject.lambda.USB_PERMISSION";
        if(usbReceiver!=null){a.notice(t("Hay una solicitud USB pendiente.","A USB permission request is pending."));return;}
        usbReceiver=new BroadcastReceiver(){public void onReceive(Context c,Intent intent){a.unregisterReceiver(this);usbReceiver=null;if(u.hasPermission(device))run("usb.descriptors",p);else a.notice(t("Acceso USB no concedido.","USB access not granted."));}};
        a.registerReceiver(usbReceiver,new IntentFilter(action),Context.RECEIVER_NOT_EXPORTED);
        u.requestPermission(device,PendingIntent.getBroadcast(a,88,new Intent(action).setPackage(a.getPackageName()),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
    }catch(Exception e){a.notice(e.getMessage());}}
    private void findings(JSONArray items)throws Exception {
        if(items.length()==0)a.fact(t("Observaciones","Observations"),t("Sin observaciones con estas reglas. No equivale a ausencia de vulnerabilidades.","No findings under these rules. This is not proof of no vulnerabilities."));
        for(int i=0;i<items.length();i++){JSONObject f=items.getJSONObject(i);a.fact(findingTitle(f),f.optString("subject")+"\n"+findingDetail(f));a.separator(a.content);a.space(a.content,16);}
    }
    private String summary(String tool,JSONObject r){
        if(tool.equals("benchmark.wpa"))return r.optString("engine")+" · "+t("Datos sintéticos · ","Synthetic inputs · ")+(r.optBoolean("known_answers_passed")?t("respuestas conocidas verificadas","known answers verified"):t("validación incompleta","validation incomplete"));
        if(a.english)return r.optString("summary");
        switch(tool){
            case "wifi.scan":case "wifi.cached":return r.optJSONArray("networks").length()+" puntos de acceso · "+(r.optBoolean("fresh")?"escaneo nuevo":"datos en caché");
            case "wifi.audit":return r.optInt("bssid_count")+" puntos de acceso · "+r.optInt("open_count")+" abiertos · "+r.optInt("legacy_count")+" con seguridad antigua · "+r.optInt("wps_count")+" WPS";
            case "wifi.channels":return r.optJSONArray("channels").length()+" canales primarios observados";
            case "wifi.link":return r.optJSONArray("links").length()==0?"Sin conexión Wi-Fi activa":"Configuración actual de la conexión";
            case "wifi.signal":return r.optJSONArray("samples").length()+" muestras · "+Math.round(r.optDouble("average_dbm"))+" dBm de media";
            case "bluetooth.status":return r.optBoolean("enabled")?"Bluetooth activado":"Bluetooth desactivado";
            case "bluetooth.scan_all":return r.optJSONArray("devices").length()+" dispositivos · BLE + Classic";
            case "bluetooth.ble_scan":case "bluetooth.classic_scan":case "bluetooth.bonded":return r.optJSONArray("devices").length()+" dispositivos";
            case "bluetooth.gatt":return r.optJSONArray("services").length()+" servicios GATT";
            case "bluetooth.audit":return r.optJSONArray("findings").length()+" observaciones sobre el descubrimiento";
            case "bluetooth.audit_target":return r.optJSONArray("vulnerabilities").length()+" superficies · "+r.optJSONArray("findings").length()+" observaciones · "+r.optJSONArray("services").length()+" servicios GATT";
            case "bluetooth.sdp":return r.optJSONArray("services").length()+" servicios SDP · BlueZ/BT500";
            case "bluetooth.write_probe":return "Write status "+r.optInt("write_status")+" · 1 byte 0x00";
            case "bluetooth.badble":return r.optString("summary","BadBLE");
            case "usb.inventory":case "usb.audit":return r.optJSONArray("devices").length()+" accesorios USB conectados";
            case "usb.watch":return r.optJSONArray("events").length()+" cambios de conexión observados";
            case "usb.descriptors":return r.optInt("bytes")+" bytes de descriptores";
            default:return "Capacidades nativas · Android "+android.os.Build.VERSION.RELEASE;
        }
    }
    private String scope(String tool,JSONObject r){if(a.english)return r.optString("scope");switch(tool){
        case "wifi.audit":return "Análisis de lo que anuncian los puntos de acceso. No realiza autenticación, inyección ni pruebas de contraseñas.";
        case "wifi.channels":return "Cantidad de puntos de acceso por canal primario. No mide ocupación del aire ni interferencias; los anchos de canal pueden solaparse.";
        case "wifi.signal":return "RSSI de la conexión actual informado por Android. No mide velocidad de descarga ni pérdida de paquetes.";
        case "bluetooth.scan_all":return "Escaneo BLE seguido de descubrimiento Classic; no se empareja ni se accede a GATT. Android no permite ambos escaneos a la vez.";
        case "bluetooth.ble_scan":return "Anuncios BLE y respuestas de escaneo. Sin emparejar ni acceder a valores GATT.";
        case "bluetooth.classic_scan":return "Descubrimiento activo de dispositivos visibles. Sin emparejar ni enumerar servicios.";
        case "bluetooth.bonded":return "Vínculos y UUID guardados en el teléfono. No abre conexiones remotas.";
        case "bluetooth.audit":return "Nombres, direcciones y anuncios no demuestran vulnerabilidades ni identidades. Las direcciones BLE pueden rotar.";
        case "bluetooth.audit_target":return "Auditoría sin escrituras ni suscripciones: anuncios, SDP y lecturas GATT. Android puede reintentar una lectura protegida y emparejar; la auditoría deja de leer tras el primer fallo de autenticación. Una lectura permitida sin vínculo previo es una exposición, no prueba de explotación.";
        case "bluetooth.sdp":return "Consulta SDP read-only a través del adaptador externo (BT500) y sdptool. No empareja, no abre RFCOMM/OBEX ni escribe en el dispositivo.";
        case "bluetooth.write_probe":return "Un único byte 0x00 a una characteristic escribible, sin reintentos ni fuzzing. Aceptar la escritura demuestra exposición, no que el dispositivo ejecute una acción.";
        case "bluetooth.badble":return "Teclado HID hacia un host ya emparejado, mediante la API pública de Android. El job requiere primer plano y se gestiona desde la notificación de Core.";
        case "bluetooth.gatt":return "Conexión y enumeración de servicios. Sin leer, escribir ni suscribirse a características. Sus propiedades no demuestran el nivel de autenticación.";
        case "usb.inventory":case "usb.audit":return "Periféricos conectados al S10 mediante OTG. El PC que proporciona ADB no aparece en este inventario.";
        case "usb.descriptors":return "Descriptores estándar almacenados. No reclama interfaces ni envía transferencias de control, datos o HID.";
        default:return "Se utilizan APIs Android con permisos concedidos. La configuración del kernel no demuestra por sí sola el funcionamiento de un adaptador.";
    }}
    private String findingTitle(JSONObject f){if(a.english)return f.optString("code");switch(f.optString("code")){
        case "open_network":return "Red abierta";case "legacy_security":return "Seguridad antigua";case "tkip_advertised":return "TKIP anunciado";case "wps_advertised":return "WPS anunciado";case "mixed_security_ssid":return "Distintos cifrados para el mismo SSID";
        case "advertised_name":return "Nombre visible";case "connectable_advertisement":return "Conexión anunciada";case "hid_interface":return "Interfaz HID";case "mass_storage":return "Almacenamiento USB";case "composite_device":return "Dispositivo compuesto";case "adb_setting":return "Depuración USB";
        case "target_summary":return "Objetivo";case "fast_pair_model":return "Modelo Fast Pair";case "apple_continuity":return "Continuity de Apple";case "not_connectable":return "No conectable";case "gatt_read_without_auth":return "Lectura GATT sin vínculo";case "gatt_read_protected":return "Lectura protegida";case "gatt_writable_characteristic":return "Característica escribible";case "gatt_read_timeout":return "Lectura sin respuesta";case "classic_profile_exposed":return "Perfil Classic anunciado";case "hfp_profile_exposed":return "Perfil HFP anunciado";case "hid_profile_exposed":return "Perfil HID Classic anunciado";case "opp_profile_exposed":return "Perfil OPP anunciado";case "pbap_profile_exposed":return "Perfil PBAP anunciado";case "map_profile_exposed":return "Perfil MAP anunciado";case "pairing_possible":return "Emparejamiento posible";case "pairing_state_changed":return "Vínculo modificado";case "sdp_unavailable":return "SDP sin respuesta";case "firmware_update_service":return "Servicio de actualización";default:return f.optString("code");}}
    private String findingDetail(JSONObject f){if(a.english)return f.optString("detail");switch(f.optString("code")){
        case "open_network":return "No anuncia cifrado del enlace. No se ha realizado ninguna captura de tráfico.";
        case "legacy_security":return "Anuncia WEP o WPA antiguo, posiblemente junto a WPA2. Revisa la configuración del punto de acceso.";
        case "tkip_advertised":return "Anuncia TKIP. En tu punto de acceso, utiliza AES/CCMP si es compatible.";
        case "wps_advertised":return "Anuncia WPS. No se ha intentado ningún PIN ni comprobado una vulnerabilidad.";
        case "mixed_security_ssid":return "Puede ser una configuración legítima. No demuestra la presencia de un punto de acceso falso.";
        case "advertised_name":return "El nombre es observable durante el descubrimiento. No garantiza la identidad del dispositivo.";
        case "connectable_advertisement":return "Anuncia que admite conexión. No se han probado sus permisos ni autenticación.";
        case "hid_interface":return "Puede proporcionar entrada HID. Su presencia no demuestra actividad maliciosa.";
        case "mass_storage":return "Interfaz de almacenamiento detectada. No se ha abierto ni modificado su sistema de archivos.";
        case "composite_device":return "Presenta distintas clases de interfaces. Comprueba que correspondan al accesorio esperado.";
        case "adb_setting":return "Estado leído de Android. Consulta los datos completos para el valor; no enumera hosts autorizados.";
        case "target_summary":return "Dirección, estado de vínculo y origen del descubrimiento. No identifica de forma garantizada al dispositivo.";
        case "fast_pair_model":return "El ID de modelo identifica una familia de accesorios; no demuestra una vulnerabilidad por sí solo.";
        case "apple_continuity":return "Datos de fabricante Apple observables en el anuncio. No se ha interactuado con Continuity.";
        case "not_connectable":return "El anuncio no admite conexión; solo se revisaron datos pasivos.";
        case "gatt_read_without_auth":return "La lectura respondió sin crear un vínculo. Comprueba si ese acceso está previsto; no se ha escrito nada.";
        case "gatt_read_protected":return "El dispositivo rechazó la lectura por autenticación, cifrado o autorización. Es la respuesta esperada en un servicio protegido.";
        case "gatt_writable_characteristic":return "La característica anuncia escritura. No se ha intentado escribir; verifica si el dispositivo la expone sin autenticación.";
        case "gatt_read_timeout":return "La lectura no respondió a tiempo; puede requerir emparejamiento o el dispositivo puede haber dejado de responder.";
        case "classic_profile_exposed":return "El perfil aparece en SDP. Su presencia no demuestra autenticación débil; no se ha accedido a RFCOMM, OBEX ni AT.";
        case "pairing_possible":return "Android pudo reintentar una lectura protegida con autenticación. Revisa el estado de vínculo antes de interpretar el resultado como observación sin emparejar.";
        case "pairing_state_changed":return "El estado de vínculo cambió durante la auditoría. El dispositivo ya no es un objetivo sin emparejar; revisa y elimina el vínculo si no lo esperabas.";
        case "sdp_unavailable":return "El dispositivo no respondió a la consulta SDP en 20 s. Puede no aceptar conexiones SDP o estar fuera de alcance; no se ha accedido a ningún perfil.";
        case "firmware_update_service":return "Anuncia un servicio de actualización de firmware (TI OAD o Nordic DFU). Es una superficie sensible si sus características escribibles no exigen autenticación; no se ha intentado escribir ni actualizar.";
        default:return f.optString("detail");}}
    void sessions(){a.heading(t("Sesiones","Sessions"),t("Trabajos persistentes. Datos solo en este dispositivo.","Persistent jobs. Data stays on this device."));
        call("list",obj(),r->{JSONArray jobs=r.optJSONArray("jobs");if(jobs==null){a.notice(r.optString("detail"));return;}if(jobs.length()==0)a.fact(t("Todo preparado","Ready"),t("Inicia una tarea desde Wi-Fi, Bluetooth o USB.","Start a task from Wi-Fi, Bluetooth or USB."));
            for(int i=0;i<jobs.length();i++){JSONObject j=jobs.getJSONObject(i);String date=new SimpleDateFormat("HH:mm · dd MMM",Locale.getDefault()).format(new Date(j.getLong("created_ms")));
                action(label(j.getString("tool")),state(j.getString("state"))+" · "+date,8,false,()->{id=j.optString("id");a.getPreferences(0).edit().putString("last_core_job",id).apply();if(j.optString("tool").equals("wps.oneshot")){a.wps.openJob(id);}else if(j.optString("tool").equals("crack.wpa")){a.cracking.openJob(id);}else if(j.optString("tool").startsWith("radio.")&&!j.optString("tool").equals("radio.release")){a.handshake.openJob(id,j.optString("tool"));}else a.navigate("job");});}});
    }
    boolean onActivityResult(int request,int result,Intent data){if(request!=83)return false;if(result!=Activity.RESULT_OK||data==null||data.getData()==null||exportJson==null)return true;
        try(OutputStream out=a.getContentResolver().openOutputStream(data.getData())){if(out==null)throw new java.io.IOException();out.write(exportJson.getBytes(StandardCharsets.UTF_8));a.notice(t("Informe exportado.","Report exported."));}catch(Exception e){a.notice(t("No se pudo exportar.","Export failed."));}return true;}
    private static final class Meter extends View {
        private final float value;private final int fg,bg;private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Meter(Context c,float n,float min,float max,int fg,int bg){super(c);value=Math.max(0,Math.min(1,(n-min)/(max-min)));this.fg=fg;this.bg=bg;}
        @Override protected void onDraw(Canvas c){p.setColor(bg);c.drawRoundRect(0,0,getWidth(),getHeight(),getHeight()/2f,getHeight()/2f,p);p.setColor(fg);c.drawRoundRect(0,0,getWidth()*value,getHeight(),getHeight()/2f,getHeight()/2f,p);}
    }
}
