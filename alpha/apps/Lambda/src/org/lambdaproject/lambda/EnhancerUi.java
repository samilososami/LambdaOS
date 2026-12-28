/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** LambdaEnhancer: repeat an owned/authorized upstream network with the
 *  internal AP while a USB adapter holds the client link. Core owns the job;
 *  leaving the screen never stops it. */
final class EnhancerUi {
    private final MainActivity a;private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private static final SecureRandom RANDOM=new SecureRandom();
    private boolean showing,resumed=true,dead,busy;
    private int generation;private long selectionExpires;
    private String screen="external",jobId,jobTool="radio.enhancer",adapter="",error="",upstreamPass="";
    private JSONArray networks=new JSONArray();private JSONObject target,receipt,result;
    private LinearLayout devices,stationList;private String deviceFingerprint="";
    private EditText passField;
    private TextView status,detail,time,clients,upstream,apInfo;
    EnhancerUi(MainActivity a){this.a=a;}
    private String t(String es,String en){return a.tr(es,en);}
    private JSONObject o(){return new JSONObject();}private JSONObject p(String k,Object v){try{return o().put(k,v);}catch(Exception e){throw new IllegalStateException(e);}}
    private interface Reply{void done(JSONObject r)throws Exception;}
    private void rpc(String method,JSONObject args,Reply reply){int gen=generation;io.execute(()->{JSONObject r;try{Bundle b=a.getContentResolver().call(CoreProvider.URI,method,args.toString(),null);r=new JSONObject(b.getString("json"));}catch(Exception e){r=CoreEngine.error(e);}JSONObject response=r;main.post(()->{if(method.equals("submit"))busy=false;if(dead||gen!=generation)return;try{reply.done(response);}catch(Exception e){a.notice(e.getMessage());}});});}
    void save(Bundle state){state.putString("enhancer_screen",screen);state.putString("enhancer_job_id",jobId);state.putString("enhancer_job_tool",jobTool);state.putString("enhancer_error",error);state.putString("enhancer_adapter",adapter);}
    void restore(Bundle state){
        jobId=state.getString("enhancer_job_id",jobId);jobTool=state.getString("enhancer_job_tool",jobTool);
        error=state.getString("enhancer_error","");adapter=state.getString("enhancer_adapter",adapter);
        // Survey results and typed secrets do not survive process death; the receipt screen is safe.
        if(jobId!=null&&"radio.enhancer".equals(jobTool))screen="running";
        else screen="error".equals(state.getString("enhancer_screen",""))?"error":"external";
    }
    void beforeRender(){showing=false;generation++;main.removeCallbacksAndMessages(null);devices=null;stationList=null;passField=null;status=detail=time=clients=upstream=apInfo=null;deviceFingerprint="";}
    void pause(){resumed=false;main.removeCallbacksAndMessages(null);}
    void resume(){resumed=true;main.removeCallbacksAndMessages(null);if(showing)schedule();}
    void destroy(){dead=true;main.removeCallbacksAndMessages(null);io.shutdownNow();}
    private void schedule(){if(!showing||!resumed)return;if(screen.equals("external"))main.postDelayed(this::pollAdapters,1000);if(screen.equals("scanning")||screen.equals("running"))main.postDelayed(this::pollJob,850);if(screen.equals("networks")&&selectionExpires>SystemClock.elapsedRealtime())main.postDelayed(()->{if(showing&&screen.equals("networks"))a.render();},selectionExpires-SystemClock.elapsedRealtime()+100);}
    private void go(String s){screen=s;a.navigate("enhancer");}
    boolean back(){
        if(!a.isEnhancer())return false;
        if(screen.equals("running")){a.handshake.showExplore();a.navigate("category");return true;}
        if(screen.equals("scanning")){if(jobId!=null)rpc("cancel",p("id",jobId),r->{});clearJob();screen="external";a.render();return true;}
        if(screen.equals("password")||screen.equals("start")||screen.equals("networks")){screen="external";a.render();return true;}
        if(screen.equals("result")||screen.equals("error")){clearJob();a.handshake.showExplore();a.navigate("category");return true;}
        a.handshake.showExplore();a.navigate("category");return true;
    }
    private TextView chip(String text,boolean selected,Runnable action){TextView v=a.text(text,14,true,selected?a.background:a.foreground);v.setGravity(Gravity.CENTER);v.setSelected(selected);a.card(v,selected?a.foreground:a.surface,26);a.touch(v,text,action);return v;}
    private void primary(String text,Runnable click){TextView v=chip(text,true,click);v.setSelected(false);v.setTextSize(16);v.setMinHeight(a.dp(56));a.content.addView(v,new LinearLayout.LayoutParams(-1,a.dp(56)));a.space(a.content,12);}
    private void secondary(String text,Runnable click){TextView v=a.text(text,14,true,a.secondary);v.setGravity(Gravity.CENTER);a.content.addView(v,new LinearLayout.LayoutParams(-1,a.dp(48)));a.touch(v,text,click);}
    private TextView center(String s,int size,boolean bold,int color){TextView v=a.text(s,size,bold,color);v.setGravity(Gravity.CENTER);v.setLineSpacing(a.dp(3),1);a.content.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;}
    private void label(String s){TextView v=a.text(s,12,true,a.secondary);a.content.addView(v);a.space(a.content,6);}
    private void illustration(int type,int height,boolean animate){a.content.addView(new RadioIllustration(a,type,a.foreground,animate),new LinearLayout.LayoutParams(-1,a.dp(height)));}
    private void row(String name,String sub,int icon,Runnable click){LinearLayout row=new LinearLayout(a);row.setPadding(a.dp(16),a.dp(18),a.dp(16),a.dp(18));row.setGravity(Gravity.CENTER_VERTICAL);a.card(row,a.surface,16);row.addView(new RadioIllustration(a,icon,a.foreground,false),new LinearLayout.LayoutParams(a.dp(44),a.dp(44)));LinearLayout words=a.column();words.setPadding(a.dp(14),0,a.dp(8),0);words.addView(a.text(name,17,true,a.foreground));if(!sub.isEmpty()){a.space(words,6);words.addView(a.text(sub,12,false,a.secondary));}row.addView(words,new LinearLayout.LayoutParams(0,-2,1));Glyph next=new Glyph(a,10,a.secondary);next.setRotation(180);row.addView(next,new LinearLayout.LayoutParams(a.dp(18),a.dp(24)));a.content.addView(row);a.space(a.content,10);a.touch(row,name,click);}
    private String clock(long ms){return new java.text.SimpleDateFormat("HH:mm:ss",Locale.US).format(new java.util.Date(ms));}
    private String secLabel(String s){return s.equalsIgnoreCase("open")?"OPEN":s.equalsIgnoreCase("wpa2")?"WPA2":s.equalsIgnoreCase("wpa3")?"WPA3":s.equalsIgnoreCase("mixed")?t("MIXTO","MIXED"):s.toUpperCase(Locale.ROOT);}
    private boolean upstreamOpen(){return target!=null&&"open".equalsIgnoreCase(target.optString("security"));}
    private String apSsid(){return a.getPreferences(0).getString("enhancer_ssid","LambdaEnhanced");}
    private boolean apOpen(){return a.getPreferences(0).getBoolean("enhancer_open",false);}
    private String apPassphrase(){
        String saved=a.getPreferences(0).getString("enhancer_passphrase",null);
        if(saved!=null&&!saved.isEmpty())return saved;
        // One generated AP key per install; the user can replace it in LambdaEnhancer settings.
        String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder generated=new StringBuilder(12);
        for(int i=0;i<12;i++)generated.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        a.getPreferences(0).edit().putString("enhancer_passphrase",generated.toString()).apply();
        return generated.toString();
    }
    void openLive(String id){
        if(id==null||id.isEmpty())id=a.getPreferences(0).getString("enhancer_job",null);
        if(id==null||id.isEmpty()){jobId=null;screen="external";}
        else{jobId=id;jobTool="radio.enhancer";screen="running";a.getPreferences(0).edit().putString("enhancer_job",id).apply();}
        error="";showing=true;
    }
    void landing(){
        String saved=a.getPreferences(0).getString("enhancer_job",null);
        if(saved==null||saved.isEmpty()){jobId=null;screen="external";go("external");return;}
        jobId=saved;
        rpc("get",p("id",saved),r->{
            JSONObject job=r.optJSONObject("job");String state=job==null?"":job.optString("state");
            if(job!=null&&(state.equals("queued")||state.equals("running"))){jobId=job.optString("id",saved);jobTool=job.optString("tool","radio.enhancer");screen="running";go("running");return;}
            clearJob();screen="external";go("external");
        });
    }
    void render(){showing=true;switch(screen){case "external":external();break;case "scanning":scanning();break;case "networks":networks();break;case "password":password();break;case "start":start();break;case "running":running();break;case "result":result();break;default:failed();}schedule();}
    private void external(){a.heading(t("Antena externa","External antenna"),t("Conecta tu adaptador USB. Será el enlace con la red de origen.","Connect your USB adapter. It will be the link to the source network."));illustration(RadioIllustration.PLUG,200,true);a.space(a.content,16);status=center(t("Esperando adaptador…","Waiting for adapter…"),21,true,a.foreground);a.space(a.content,10);detail=center(t("Se detectará automáticamente.","It will be detected automatically."),14,false,a.secondary);a.space(a.content,24);devices=a.column();a.content.addView(devices);}
    private void pollAdapters(){if(!showing||!resumed||!screen.equals("external"))return;rpc("radio_status",o(),r->{JSONArray items=r.optJSONArray("adapters");boolean ready=r.optBoolean("available");if(items==null)items=new JSONArray();String key=ready+items.toString();if(!key.equals(deviceFingerprint)){deviceFingerprint=key;devices.removeAllViews();int found=0;for(int i=0;i<items.length();i++){JSONObject d=items.getJSONObject(i);if(!d.optString("kind").equals("external"))continue;found++;TextView v=a.text(d.optString("name")+"\n"+d.optString("chipset")+" · "+d.optString("vid_pid")+(d.optBoolean("supported")?"":t("\nControlador no compatible","\nUnsupported driver")),15,true,a.foreground);v.setLineSpacing(a.dp(6),1);v.setPadding(a.dp(18),a.dp(18),a.dp(18),a.dp(18));a.card(v,a.surface,16);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=a.dp(10);devices.addView(v,lp);if(ready&&d.optBoolean("supported"))a.touch(v,d.optString("name"),()->selectAdapter(d.optString("id")));else v.setAlpha(.55f);}
            if(!ready){status.setText(t("Servicio de captura no disponible","Capture service unavailable"));detail.setText(t("La versión de pruebas necesita el servicio root de Lambda activo. No se ha activado ninguna antena.","This test version requires Lambda's root service. No adapter was activated."));}
            else{status.setText(found>0?t("Elige tu antena","Choose your adapter"):t("Esperando adaptador…","Waiting for adapter…"));detail.setText(found>0?t("Controlador e interfaz detectados.","Driver and interface detected."):t("Se detectará automáticamente.","It will be detected automatically."));}
        }if(showing&&screen.equals("external"))main.postDelayed(this::pollAdapters,1000);});}
    private void selectAdapter(String id){adapter=id;startScan();}
    private void startScan(){
        target=null;upstreamPass="";selectionExpires=0;networks=new JSONArray();
        if(busy)return;busy=true;
        try{rpc("submit",p("tool","radio.scan").put("args",p("adapter",adapter)).put("request_id",UUID.randomUUID().toString()),r->{
            busy=false;if(!r.optBoolean("ok")){fail(r.optString("detail"));return;}
            jobId=r.getJSONObject("job").getString("id");jobTool="radio.scan";go("scanning");
        });}catch(Exception e){busy=false;fail(e.getMessage());}
    }
    private void scanning(){a.heading(t("Elegir red de origen","Choose the source network"),t("Escaneo pasivo en modo monitor con la antena externa.","Passive monitor-mode survey with the external adapter."));illustration(RadioIllustration.SCAN,190,true);a.space(a.content,18);status=center(t("Buscando redes…","Finding networks…"),21,true,a.foreground);a.space(a.content,12);detail=center(t("El escaneo caduca a los 2 minutos; el servicio volverá a asociarse.","The survey expires after two minutes; the service will re-associate anyway."),14,false,a.secondary);}
    private void networks(){
        a.heading(t("Elige la red de origen","Choose the source network"),t("Solo una red propia o autorizada.","Only an owned or authorized network."));
        if(selectionExpires==0||SystemClock.elapsedRealtime()>=selectionExpires){center(t("El escaneo ha caducado","Survey expired"),21,true,a.foreground);a.space(a.content,12);center(t("La selección caduca a los 2 minutos. Busca de nuevo; el servicio volverá a asociarse de todos modos.","Selection expires after two minutes. Scan again; the service will re-associate anyway."),14,false,a.secondary);a.space(a.content,24);primary(t("Buscar de nuevo","Scan again"),this::startScan);return;}
        center(t("Resultados válidos 2 min · el servicio volverá a asociarse","Results valid for 2 min · the service will re-associate anyway"),12,false,a.secondary);a.space(a.content,16);
        for(int i=0;i<networks.length();i++){JSONObject n=networks.optJSONObject(i);if(n==null)continue;String name=n.optString("ssid");if(name.isEmpty())continue;int signal=n.optInt("rssi_dbm",-127);String sub=secLabel(n.optString("security"))+" · ch "+n.optInt("channel")+" · "+(signal<0&&signal>-127?signal+" dBm":t("Señal n/d","Signal n/a"))+"\n"+n.optString("bssid");final JSONObject chosen=n;final boolean open="open".equalsIgnoreCase(n.optString("security"));
            row(name,sub,RadioIllustration.SCAN,()->{target=chosen;if(open){upstreamPass="";go("start");}else go("password");});}
        if(networks.length()==0)center(t("No se observaron redes en esta pasada.","No networks observed in this pass."),17,false,a.secondary);
        a.space(a.content,16);primary(t("Buscar de nuevo","Scan again"),this::startScan);
    }
    private void password(){
        upstreamPass="";
        if(target==null){center(t("Selecciona una red primero.","Select a network first."),16,false,a.secondary);a.space(a.content,16);primary(t("Elegir antena","Choose adapter"),()->go("external"));return;}
        a.heading(t("Contraseña de origen","Source password"),target.optString("ssid"));
        label(t("Contraseña","Password"));
        passField=new EditText(a);
        passField.setTextColor(a.foreground);passField.setTextSize(16);passField.setHintTextColor(a.secondary);passField.setHint(t("8-63 caracteres imprimibles","8-63 printable characters"));
        passField.setSingleLine(true);passField.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passField.setTransformationMethod(PasswordTransformationMethod.getInstance());passField.setSaveEnabled(false);passField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        passField.setPadding(a.dp(14),a.dp(14),a.dp(14),a.dp(14));a.card(passField,a.surface,10);
        a.content.addView(passField,new LinearLayout.LayoutParams(-1,-2));a.space(a.content,10);
        Switch show=new Switch(a);
        show.setText(t("Mostrar contraseña","Show password"));show.setTextColor(a.foreground);show.setTextSize(15);
        show.setPadding(0,a.dp(8),0,a.dp(8));
        show.setOnCheckedChangeListener((v,checked)->passField.setTransformationMethod(checked?null:PasswordTransformationMethod.getInstance()));
        a.content.addView(show,new LinearLayout.LayoutParams(-1,-2));a.space(a.content,16);
        primary(t("Continuar","Continue"),()->{
            String pass=passField==null?"":passField.getText().toString();
            if(!pass.matches("[\\x20-\\x7e]{8,63}")){a.notice(t("La contraseña debe tener entre 8 y 63 caracteres imprimibles.","The password must have 8-63 printable characters."));return;}
            upstreamPass=pass;go("start");
        });
        secondary(t("Volver","Back"),()->go("networks"));
    }
    private void start(){
        if(target==null){center(t("Selecciona una red primero.","Select a network first."),16,false,a.secondary);a.space(a.content,16);primary(t("Elegir antena","Choose adapter"),()->go("external"));return;}
        a.heading("LambdaEnhancer",t("Revisa la configuración antes de iniciar.","Review the configuration before starting."));
        illustration(RadioIllustration.SCAN,140,false);a.space(a.content,16);
        a.fact(t("Red de origen","Source network"),target.optString("ssid")+" · "+secLabel(target.optString("security")));
        a.fact(t("Red local","Local network"),apSsid()+" · "+(apOpen()?"OPEN":"WPA2"));
        a.content.addView(a.text(t("Los clientes que se conecten al AP compartirán la conexión de origen a través del teléfono. Se restaurará la configuración al detener.","Clients connecting to the AP will share the source connection through the phone. Configuration is restored on stop."),14,false,a.secondary));
        a.space(a.content,18);
        primary(t("Iniciar repetidor","Start repeater"),this::confirmStart);
        secondary(t("Volver","Back"),()->go("networks"));
    }
    private void confirmStart(){
        final String source=target==null?"":target.optString("ssid");
        new AlertDialog.Builder(a).setTitle(t("Iniciar LambdaEnhancer","Start LambdaEnhancer"))
            .setMessage(source+" → "+apSsid()+t("\n\nLos clientes que se conecten compartirán la conexión de origen. Usa solo una red propia o autorizada.\n\n","\n\nClients who connect will share the source connection. Use only an owned or authorized network.\n\n"))
            .setNegativeButton(t("Cancelar","Cancel"),null)
            .setPositiveButton(t("Iniciar","Start"),(d,w)->submitEnhancer()).show();
    }
    private void submitEnhancer(){
        if(busy||target==null)return;
        try{
            boolean open=upstreamOpen();
            JSONObject args=p("adapter",adapter).put("upstream_ssid",target.optString("ssid")).put("upstream_security",open?"open":"wpa2");
            if(!open)args.put("upstream_passphrase",upstreamPass);
            boolean apOpen=apOpen();
            args.put("ap_ssid",apSsid()).put("ap_security",apOpen?"open":"wpa2");
            if(!apOpen)args.put("ap_passphrase",apPassphrase());
            args.put("authorized",true);
            busy=true;
            rpc("submit",p("tool","radio.enhancer").put("args",args).put("request_id",UUID.randomUUID().toString()),r->{
                busy=false;if(!r.optBoolean("ok")){fail(r.optString("detail"));return;}
                jobId=r.getJSONObject("job").getString("id");jobTool="radio.enhancer";
                a.getPreferences(0).edit().putString("enhancer_job",jobId).apply();
                go("running");
            });
        }catch(Exception e){busy=false;fail(e.getMessage());}
    }
    private void running(){
        a.heading("LambdaEnhancer",t("El repetidor está activo mientras el servicio lo confirme.","The repeater runs while the service confirms it."));
        illustration(RadioIllustration.SCAN,100,true);a.space(a.content,10);
        status=center(t("Consultando estado…","Checking status…"),19,true,a.foreground);a.space(a.content,6);
        detail=center("",12,false,a.secondary);a.space(a.content,12);
        LinearLayout metrics=new LinearLayout(a);time=a.text("00:00",24,true,a.foreground);clients=a.text("0",24,true,a.foreground);
        for(TextView v:new TextView[]{time,clients}){v.setGravity(Gravity.CENTER);metrics.addView(v,new LinearLayout.LayoutParams(0,a.dp(40),1));}
        a.content.addView(metrics);a.space(a.content,4);center(t("tiempo · clientes","time · clients"),10,false,a.secondary);a.space(a.content,16);
        label(t("Red de origen","Source network"));upstream=a.text("—",14,true,a.foreground);upstream.setLineSpacing(a.dp(4),1);a.content.addView(upstream);a.space(a.content,14);
        label(t("Punto de acceso","Access point"));apInfo=a.text("—",14,true,a.foreground);apInfo.setLineSpacing(a.dp(4),1);a.content.addView(apInfo);a.space(a.content,14);
        label(t("Clientes conectados","Connected clients"));stationList=a.column();a.content.addView(stationList);a.space(a.content,6);
        a.content.addView(a.text(t("El driver interno no expone RSSI ni tráfico por cliente.","The internal driver does not expose per-client RSSI or traffic."),12,false,a.secondary));a.space(a.content,10);
        a.content.addView(a.text(t("La sesión sigue visible en la notificación de Lambda Core.","The session remains visible in the Lambda Core notification."),12,false,a.secondary));a.space(a.content,16);
        primary(t("Detener y restaurar","Stop and restore"),this::confirmStop);
        secondary(t("Dejar en segundo plano","Leave in background"),()->{a.handshake.showExplore();a.navigate("category");});
    }
    private void confirmStop(){
        if(jobId==null)return;
        new AlertDialog.Builder(a).setTitle(t("Detener el repetidor","Stop the repeater"))
            .setMessage(t("Se cancelará la sesión y el servicio restaurará la antena y la configuración de red del teléfono.","The session will be cancelled and the service will restore the adapter and the phone's network configuration."))
            .setNegativeButton(t("Cancelar","Cancel"),null)
            .setPositiveButton(t("Detener","Stop"),(d,w)->{
                if(jobId==null)return;
                rpc("cancel",p("id",jobId),r->{if(status!=null)status.setText(t("Deteniendo y restaurando…","Stopping and restoring…"));});
            }).show();
    }
    private void pollJob(){
        if(!showing||!resumed||jobId==null)return;
        rpc("get",p("id",jobId),r->{
            if(!r.optBoolean("ok")){fail(r.optString("detail"));return;}
            JSONObject j=r.optJSONObject("job");if(j==null){fail("job_not_found");return;}
            receipt=j;String state=j.optString("state");
            if(state.equals("queued")||state.equals("running")){
                JSONObject progress=j.optJSONObject("progress");
                if(screen.equals("scanning")){if(status!=null){String phase=progress==null?"":progress.optString("phase");status.setText(phase.equals("scanning")?t("Buscando redes…","Finding networks…"):t("Preparando antena…","Preparing adapter…"));}}
                else updateRunning(j,progress);
                if(showing&&(screen.equals("scanning")||screen.equals("running")))main.postDelayed(this::pollJob,850);
                return;
            }
            JSONObject res=j.optJSONObject("result");if(res==null){fail(j.optString("error",state));return;}
            result=res;
            if(j.optString("tool").equals("radio.scan")){
                networks=res.optJSONArray("networks");if(networks==null)networks=new JSONArray();
                selectionExpires=res.optLong("expires_elapsed_ms",SystemClock.elapsedRealtime()+120000);
                jobId=null;jobTool=null;go("networks");
            }else go("result");
        });
    }
    private void updateRunning(JSONObject j,JSONObject progress){
        if(progress==null)progress=new JSONObject();
        JSONObject args=j.optJSONObject("args");if(args==null)args=new JSONObject();
        String source=progress.optString("upstream_ssid",args.optString("upstream_ssid",target==null?"":target.optString("ssid")));
        String ip=progress.optString("upstream_ip",progress.optString("ip",""));
        String internet=progress.has("internet_verified")?(progress.optBoolean("internet_verified")?t("sí","yes"):t("no","no")):t("comprobando","checking");
        if(upstream!=null)upstream.setText((source.isEmpty()?"—":source)+"\nIP "+(ip.isEmpty()?"—":ip)+" · Internet: "+internet);
        String apName=progress.optString("ap_ssid",args.optString("ap_ssid",apSsid()));
        int channel=progress.optInt("channel",0);
        String security=progress.optString("security",args.optString("ap_security",apOpen()?"open":"wpa2"));
        if(apInfo!=null)apInfo.setText(apName+"\nch "+(channel>0?Integer.toString(channel):"—")+" · "+secLabel(security));
        long seconds=progress.has("seconds")?progress.optLong("seconds"):(System.currentTimeMillis()-j.optLong("started_ms",System.currentTimeMillis()))/1000;
        if(time!=null)time.setText(String.format(Locale.US,"%02d:%02d",seconds/60,seconds%60));
        int count=progress.optInt("clients",0);
        if(clients!=null)clients.setText(Integer.toString(count));
        if(status!=null)status.setText(count>0?t("Cliente conectado","Client connected"):t("Esperando clientes…","Waiting for clients…"));
        if(detail!=null)detail.setText(j.optBoolean("cancel_requested")||progress.optBoolean("cancel_requested")?t("Deteniendo y restaurando…","Stopping and restoring…"):t("Estado informado por Lambda Core.","State reported by Lambda Core."));
        if(stationList!=null){
            stationList.removeAllViews();JSONArray stations=progress.optJSONArray("stations");if(stations==null)stations=new JSONArray();
            for(int i=0;i<stations.length();i++){JSONObject s=stations.optJSONObject(i);if(s!=null)stationRow(s);}
            if(stations.length()==0)stationList.addView(a.text(t("Nadie conectado aún","Nobody connected yet"),13,false,a.secondary));
        }
    }
    private void stationRow(JSONObject s){
        String name=s.optString("name","");String mac=s.optString("mac","");
        String title=!name.isEmpty()?name:!mac.isEmpty()?mac:"—";
        String ip=s.optString("ip","");String since=s.has("since")?clock(s.optLong("since")):"—";
        TextView v=a.text(title+"\n"+(ip.isEmpty()?"—":ip)+" · "+since,14,true,a.foreground);
        v.setLineSpacing(a.dp(4),1);v.setPadding(a.dp(14),a.dp(12),a.dp(14),a.dp(12));a.card(v,a.surface,12);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=a.dp(8);stationList.addView(v,lp);
    }
    private String outcomeLabel(String s){
        if(s.equals("completed"))return t("Completada","Completed");
        if(s.equals("cancelled"))return t("Cancelada","Cancelled");
        if(s.startsWith("restore"))return t("Restauración no confirmada","Restoration not confirmed");
        return s.isEmpty()?"—":s;
    }
    private void result(){
        String outcome=result==null?"":result.optString("outcome");boolean stopped=outcome.equals("cancelled");
        boolean restored=result!=null&&result.optBoolean("restored",false);
        a.heading(stopped?t("Sesión detenida","Session stopped"):t("LambdaEnhancer finalizado","LambdaEnhancer finished"),restored?t("La antena y la configuración de red se han restaurado.","The adapter and network configuration were restored."):t("La restauración no está confirmada; revisa el estado del teléfono.","Restoration is not confirmed; check the phone state."));
        illustration(RadioIllustration.CHECK,150,false);a.space(a.content,18);
        if(result!=null){
            a.fact(t("Resultado","Outcome"),outcomeLabel(outcome));
            a.fact(t("Restauración","Restoration"),restored?t("Confirmada","Confirmed"):t("No confirmada","Not confirmed"));
            int served=result.has("clients")?result.optInt("clients"):result.optInt("clients_served",0);
            a.fact(t("Clientes servidos","Clients served"),Integer.toString(served));
            String source=result.optString("upstream_ssid",target==null?"":target.optString("ssid"));
            a.fact(t("Red de origen","Source network"),source.isEmpty()?"—":source);
        }
        primary(t("Volver a intentarlo","Try again"),()->{clearJob();go("external");});
        secondary(t("Volver","Back"),()->{clearJob();a.handshake.showExplore();a.navigate("category");});
    }
    private void failed(){
        boolean stopped=error.equals("cancelled");
        a.heading(stopped?t("Tarea detenida","Task stopped"):t("No se pudo continuar","Unable to continue"),stopped?t("Puedes iniciar otra cuando quieras.","You can start another when ready."):t("Un fallo no se muestra como una sesión activa.","A failure is never shown as an active session."));
        a.space(a.content,20);a.fact(t("Detalle","Details"),friendly(error));
        primary(t("Elegir antena de nuevo","Choose adapter again"),()->go("external"));
        secondary(t("Volver","Back"),()->{a.handshake.showExplore();a.navigate("category");});
    }
    private void fail(String s){error=s==null||s.isEmpty()?"enhancer_error":s;clearJob();screen="error";a.navigate("enhancer");}
    private void clearJob(){jobId=null;jobTool=null;upstreamPass="";a.getPreferences(0).edit().remove("enhancer_job").apply();}
    private String friendly(String e){
        if(e==null)e="";
        if(e.contains("scan_session_expired"))return t("La selección ha caducado. Vuelve a escanear.","The selection expired. Scan again.");
        if(e.contains("network_not_in_scan"))return t("Esta red no pertenece al escaneo actual. Busca de nuevo.","This network is not in the current survey. Scan again.");
        if(e.contains("invalid_ssid")||e.contains("invalid_ap_ssid")||e.contains("invalid_upstream_ssid"))return t("El SSID debe tener entre 1 y 32 bytes UTF-8, sin saltos de línea ni NUL.","The SSID must be 1-32 UTF-8 bytes, without newlines or NUL.");
        if(e.contains("passphrase"))return t("La contraseña debe tener entre 8 y 63 caracteres imprimibles.","The password must have 8-63 printable characters.");
        if(e.contains("upstream")&&(e.contains("auth")||e.contains("assoc")||e.contains("connect")))return t("No se pudo asociar a la red de origen. Comprueba SSID y contraseña.","Could not associate with the source network. Check the SSID and password.");
        if(e.contains("ap_start_failed"))return t("Hostapd no pudo levantar el AP. Comprueba que el controlador interno soporta modo AP.","Hostapd could not start the AP. Check that the internal driver supports AP mode.");
        if(e.contains("ap_dhcp_failed"))return t("El servidor DHCP/DNS no arrancó. No hay AP utilizable.","The DHCP/DNS server did not start. No usable AP.");
        if(e.contains("invalid_security"))return t("Tipo de seguridad no soportado.","Unsupported security type.");
        if(e.contains("invalid_adapter"))return t("El adaptador seleccionado no sirve como enlace de origen.","The selected adapter cannot be the source link.");
        if(e.contains("adapter_disconnected")||e.contains("adapter_missing"))return t("La antena ya no está conectada o no tiene controlador compatible.","The adapter is disconnected or has no compatible driver.");
        if(e.contains("radio_worker_offline"))return t("El servicio root no está activo. En desarrollo se inicia por ADB y no sobrevive a un reinicio.","Root service is offline. In development it starts via ADB and does not survive a reboot.");
        if(e.contains("restore_failed"))return t("No se ha confirmado la restauración de la antena. Recupera el servicio antes de continuar.","Adapter restoration was not confirmed. Recover the service before continuing.");
        if(e.contains("wifi_task_in_progress"))return t("Hay otra tarea de Wi-Fi en curso. Deténla antes de iniciar otra.","Another Wi-Fi task is running. Stop it first.");
        if(e.contains("job_not_found"))return t("La sesión ya no existe en Lambda Core.","The session no longer exists in Lambda Core.");
        if(e.contains("cancelled"))return t("Tarea detenida. Se ha solicitado restaurar la antena.","Task stopped. Adapter restoration was requested.");
        return e;
    }
}
