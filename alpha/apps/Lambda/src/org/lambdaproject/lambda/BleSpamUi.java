/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Bluetooth spam: bounded BLE advertising for owned or authorized lab
 *  devices. Core owns the job; leaving this screen never stops it. */
final class BleSpamUi {
    private final MainActivity a;private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Runnable poll=()->pollJob();
    private boolean showing,resumed=true,dead,busy;
    private int generation;
    private String screen="config",jobId,error="",mode="spam",fastpairModel="";
    private String featureName(){return "flood".equals(mode)?"Bluetooth Flood":t("Bluetooth spam","Bluetooth spam");}
    private final LinkedHashSet<String> selected=new LinkedHashSet<>(Arrays.asList("apple_device","apple_action","windows_swift","android_fastpair"));
    private final LinkedHashMap<String,TextView> chips=new LinkedHashMap<>();
    private final LinkedHashMap<String,TextView> fastpairChips=new LinkedHashMap<>();
    private EditText durationField,intervalField,nameField,companyField,payloadField,floodNameField;
    private Switch burstSwitch;
    private LinearLayout nameRow,randomRow,modeRow,customRow,fastpairRow,eventsList;
    private TextView modeFixed,modeRandom,time,sent,profileLine,status;
    private int duration=120,interval=250;
    private boolean burst;
    private String nameMode="fixed",deviceName="LambdaOS",companyText="",payload="",floodName="LambdaFlood";
    private JSONObject result;
    BleSpamUi(MainActivity a){this.a=a;jobId=a.getPreferences(0).getString("blespam_job",null);if(jobId!=null)screen="running";}
    private String t(String es,String en){return a.tr(es,en);}
    private JSONObject o(){return new JSONObject();}private JSONObject p(String k,Object v){try{return o().put(k,v);}catch(Exception e){throw new IllegalStateException(e);}}
    private interface Reply{void done(JSONObject r)throws Exception;}
    private void rpc(String method,JSONObject args,Reply reply){int gen=generation;io.execute(()->{JSONObject r;try{Bundle b=a.getContentResolver().call(CoreProvider.URI,method,args.toString(),null);r=new JSONObject(b.getString("json"));}catch(Exception e){r=CoreEngine.error(e);}JSONObject response=r;main.post(()->{if(method.equals("submit"))busy=false;if(dead||gen!=generation)return;try{reply.done(response);}catch(Exception e){a.notice(e.getMessage());}});});}
    void save(Bundle state){state.putString("blespam_screen",screen);state.putString("blespam_error",error);state.putString("blespam_mode",mode);}
    void restore(Bundle state){mode=state.getString("blespam_mode",mode);error=state.getString("blespam_error","");screen=jobId!=null?"running":(error.isEmpty()?"config":"error");}
    void beforeRender(){
        if(durationField!=null)duration=number(durationField.getText().toString(),duration);
        if(intervalField!=null)interval=number(intervalField.getText().toString(),interval);
        if(nameField!=null)deviceName=nameField.getText().toString();
        if(companyField!=null)companyText=companyField.getText().toString();
        if(payloadField!=null)payload=payloadField.getText().toString();
        if(floodNameField!=null)floodName=floodNameField.getText().toString();
        if(burstSwitch!=null)burst=burstSwitch.isChecked();
        showing=false;generation++;main.removeCallbacksAndMessages(null);
        chips.clear();fastpairChips.clear();durationField=intervalField=nameField=companyField=payloadField=floodNameField=null;
        burstSwitch=null;nameRow=randomRow=modeRow=customRow=fastpairRow=eventsList=null;
        modeFixed=modeRandom=null;time=sent=profileLine=status=null;
    }
    void pause(){resumed=false;main.removeCallbacksAndMessages(null);}
    void resume(){resumed=true;main.removeCallbacksAndMessages(null);if(showing)schedule();}
    void destroy(){dead=true;main.removeCallbacksAndMessages(null);io.shutdownNow();}
    private void schedule(){if(!showing||!resumed)return;main.removeCallbacks(poll);if(screen.equals("running"))main.postDelayed(poll,850);}
    boolean back(){if(!a.isBleSpam())return false;a.showBluetoothCategory();return true;}

    /** Attach the Core notification or a restored page to its exact job. */
    void openLive(String id){
        if(id==null||id.isEmpty())id=a.getPreferences(0).getString("blespam_job",null);
        if(id==null||id.isEmpty()){jobId=null;screen="config";}
        else{jobId=id;screen="running";a.getPreferences(0).edit().putString("blespam_job",id).apply();}
        error="";showing=true;
    }
    void landing(){landingSpam();}
    void landingSpam(){mode="spam";openLanding();}
    void landingFlood(){mode="flood";openLanding();}
    private void openLanding(){
        showing=true;
        String saved=a.getPreferences(0).getString("blespam_job",null);
        if(saved==null||saved.isEmpty()){jobId=null;screen="config";a.navigate("blespam");return;}
        jobId=saved;
        rpc("get",p("id",saved),r->{
            JSONObject job=r.optJSONObject("job");String state=job==null?"":job.optString("state");
            if(job!=null&&Arrays.asList("queued","running").contains(state)){jobId=job.optString("id",saved);screen="running";a.navigate("blespam");return;}
            clearJob();screen="config";a.navigate("blespam");
        });
    }
    void render(){showing=true;switch(screen){case "running":running();break;case "result":result();break;case "error":failed();break;default:config();}schedule();}

    private TextView chip(String text,boolean on,Runnable action){
        TextView v=a.text(text,12,false,on?a.background:a.foreground);
        v.setGravity(Gravity.CENTER);v.setMaxLines(2);v.setMinHeight(a.dp(48));
        v.setPadding(a.dp(6),a.dp(8),a.dp(6),a.dp(8));
        paintChip(v,on);a.touch(v,text,action);return v;
    }
    private void paintChip(TextView v,boolean on){
        v.setTextColor(on?a.background:a.foreground);
        v.setTypeface(Typeface.create(on?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        a.card(v,on?a.foreground:a.surface,14);
    }
    private void primary(String text,Runnable click){TextView v=chip(text,true,click);v.setTextSize(16);v.setMinHeight(a.dp(56));a.content.addView(v,new LinearLayout.LayoutParams(-1,a.dp(56)));a.space(a.content,12);}
    private void secondary(String text,Runnable click){TextView v=a.text(text,14,true,a.secondary);v.setGravity(Gravity.CENTER);a.content.addView(v,new LinearLayout.LayoutParams(-1,a.dp(48)));a.touch(v,text,click);}
    private void label(String s){a.content.addView(a.text(s,12,true,a.secondary));a.space(a.content,6);}
    private EditText capped(EditText e,int max){e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});return e;}
    private EditText field(String value,String hint,int inputType){
        EditText e=new EditText(a);
        e.setText(value);e.setHint(hint);e.setSingleLine(true);e.setInputType(inputType);
        e.setTextColor(a.foreground);e.setHintTextColor(a.secondary);e.setTextSize(16);
        e.setPadding(a.dp(14),a.dp(14),a.dp(14),a.dp(14));a.card(e,a.surface,10);
        return e;
    }
    private void group(String title,String... ids){
        a.content.addView(a.text(title,12,true,a.secondary));a.space(a.content,7);
        for(int start=0;start<ids.length;start+=2){
            LinearLayout row=new LinearLayout(a);
            for(int i=start;i<Math.min(start+2,ids.length);i++){
                final String id=ids[i];TextView v=chip(profileLabel(id),selected.contains(id),()->toggle(id));
                chips.put(id,v);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
                if(i>start)lp.leftMargin=a.dp(8);row.addView(v,lp);
            }
            if(Math.min(start+2,ids.length)-start==1)row.addView(new View(a),new LinearLayout.LayoutParams(0,1,1));
            a.content.addView(row,new LinearLayout.LayoutParams(-1,-2));a.space(a.content,8);
        }
        a.space(a.content,6);
    }
    /** Fixed 6-hex registered/debug Fast Pair model IDs; empty means random. */
    private void fastpairModels(){
        fastpairRow=a.column();
        fastpairRow.addView(a.text(t("Modelo Fast Pair","Fast Pair model"),12,true,a.secondary));a.space(fastpairRow,7);
        String[] ids={"","DCE9EA","7C6CDB","E2106F","77FF67","AA187F","F38C02","B37A62","005EF9","000008","000047","0001F0","00000A","13B39D","AA1FE1","D99CA1"};
        String[] names={t("Aleatorio","Random"),"Rickroll","Obama","FBI","Free Robux","Free VBucks","Boykisser","Tesla","Ryanair","Foocorp Foophones","Arduino 101","Bisto CSR8670","Anti-Spoof Test","Talking Sasquach","ClownMaster","Flipper Zero"};
        for(int start=0;start<ids.length;start+=2){
            LinearLayout row=new LinearLayout(a);
            for(int i=start;i<Math.min(start+2,ids.length);i++){
                final String model=ids[i];TextView v=chip(names[i]+(model.isEmpty()?"":" "+model),fastpairModel.equals(model),()->setFastpairModel(model));
                fastpairChips.put(model,v);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
                if(i>start)lp.leftMargin=a.dp(8);row.addView(v,lp);
            }
            if(Math.min(start+2,ids.length)-start==1)row.addView(new View(a),new LinearLayout.LayoutParams(0,1,1));
            fastpairRow.addView(row,new LinearLayout.LayoutParams(-1,-2));a.space(fastpairRow,8);
        }
        fastpairRow.addView(a.text(t("Aleatorio incluye también los modelos raros. Android limita los popups de Fast Pair: tras descartar uno puede tardar minutos, y solo muestra el nombre si Google reconoce ese ID.","Random also includes the odd models. Android throttles Fast Pair popups: after dismissing one it may take minutes, and it only shows a name Google recognises for that ID."),12,false,a.secondary));
        a.content.addView(fastpairRow);a.space(a.content,8);
    }
    private void setFastpairModel(String model){
        fastpairModel=model;
        for(String id:fastpairChips.keySet())paintChip(fastpairChips.get(id),id.equals(model));
    }
    private void toggle(String id){
        if(selected.contains(id))selected.remove(id);
        else if(selected.size()>=8){a.notice(t("Máximo 8 perfiles por sesión.","At most 8 profiles per session."));return;}
        else selected.add(id);
        TextView v=chips.get(id);if(v!=null)paintChip(v,selected.contains(id));
        refreshConditional();
    }
    private boolean swift(){return selected.contains("windows_swift")||selected.contains("windows_swift_headphones");}
    private void setNameMode(String mode){
        nameMode=mode;
        if(modeFixed!=null)paintChip(modeFixed,mode.equals("fixed"));
        if(modeRandom!=null)paintChip(modeRandom,mode.equals("random"));
        refreshConditional();
    }
    private void refreshConditional(){
        boolean nameUser=swift();
        boolean random=swift()&&nameMode.equals("random");
        if(nameRow!=null)nameRow.setVisibility(nameUser&&!random?View.VISIBLE:View.GONE);
        if(randomRow!=null)randomRow.setVisibility(nameUser&&random?View.VISIBLE:View.GONE);
        if(modeRow!=null)modeRow.setVisibility(swift()?View.VISIBLE:View.GONE);
        if(customRow!=null)customRow.setVisibility(selected.contains("custom")?View.VISIBLE:View.GONE);
        if(fastpairRow!=null)fastpairRow.setVisibility(selected.contains("android_fastpair")?View.VISIBLE:View.GONE);
    }

    private void config(){
        chips.clear();fastpairChips.clear();
        if(mode.equals("flood")){floodConfig();return;}
        a.heading(t("Bluetooth spam","Bluetooth spam"),t("Anuncios BLE falsos durante un tiempo acotado, solo en dispositivos y entornos propios o autorizados.","Fake BLE advertisements for a bounded time, only on owned or authorized devices and environments."));
        group("Apple","apple_device","apple_action","apple_crash","apple_notyours");
        group("Windows","windows_swift","windows_swift_headphones");
        modeRow=a.column();
        modeRow.addView(a.text(t("Modo de nombre","Name mode"),12,true,a.secondary));a.space(modeRow,6);
        LinearLayout modes=new LinearLayout(a);
        modeFixed=chip(t("Fija","Fixed"),nameMode.equals("fixed"),()->setNameMode("fixed"));
        modes.addView(modeFixed,new LinearLayout.LayoutParams(0,-2,1));
        modeRandom=chip(t("Aleatoria","Random"),nameMode.equals("random"),()->setNameMode("random"));
        LinearLayout.LayoutParams randomParams=new LinearLayout.LayoutParams(0,-2,1);randomParams.leftMargin=a.dp(8);
        modes.addView(modeRandom,randomParams);
        modeRow.addView(modes,new LinearLayout.LayoutParams(-1,-2));
        a.content.addView(modeRow);a.space(a.content,8);
        group("Android","android_fastpair");
        fastpairModels();
        group("Samsung","samsung_buds","samsung_watch");
        group("Xiaomi","xiaomi");
        group("Yandex","yandex");
        group("Vzhuh","vzhuh");
        group(t("Personalizado","Custom"),"custom");
        a.space(a.content,2);

        timing();

        burstSwitch=new Switch(a);
        burstSwitch.setText(t("Modo ráfaga (inicia sin esperar el acuse del controlador)","Burst mode (start without waiting for the controller ack)"));
        burstSwitch.setTextColor(a.foreground);burstSwitch.setTextSize(16);
        burstSwitch.setChecked(burst);burstSwitch.setPadding(0,a.dp(12),0,a.dp(12));
        a.content.addView(burstSwitch,new LinearLayout.LayoutParams(-1,-2));
        a.content.addView(a.text(t("Los perfiles Apple rotan cada 200 ms por diseño; el resto respeta el intervalo. A 5 ms el controlador puede devolver «too many advertisers» en Samsung Buds/Fast Pair al solaparse el stop asíncrono; se reintenta con espera y no es fatal, pero 20 ms es el compromiso recomendado.","Apple profiles rotate every 200 ms by design; the rest honour the interval. At 5 ms the controller can return \"too many advertisers\" for Samsung Buds/Fast Pair when the asynchronous stop overlaps; it retries with a pause and is not fatal, but 20 ms is the recommended compromise."),12,false,a.secondary));
        a.space(a.content,14);

        nameRow=a.column();
        nameRow.addView(a.text(t("Nombre del dispositivo","Device name"),12,true,a.secondary));a.space(nameRow,6);
        nameField=capped(field(deviceName,"1-20",InputType.TYPE_CLASS_TEXT),20);
        nameRow.addView(nameField,new LinearLayout.LayoutParams(-1,-2));
        a.content.addView(nameRow);a.space(a.content,14);

        randomRow=a.column();
        randomRow.addView(a.text(t("Se usará un nombre aleatorio.","A random name is used."),12,false,a.secondary));
        a.content.addView(randomRow);a.space(a.content,14);

        customRow=a.column();
        customRow.addView(a.text(t("ID de empresa","Company ID"),12,true,a.secondary));a.space(customRow,6);
        companyField=capped(field(companyText,t("76 o 0x004C","76 or 0x004C"),InputType.TYPE_CLASS_TEXT),6);
        customRow.addView(companyField,new LinearLayout.LayoutParams(-1,-2));a.space(customRow,10);
        customRow.addView(a.text(t("Payload (hex)","Payload (hex)"),12,true,a.secondary));a.space(customRow,6);
        payloadField=capped(field(payload,t("Longitud par, máximo 54","Even length, max 54"),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS),54);
        customRow.addView(payloadField,new LinearLayout.LayoutParams(-1,-2));
        a.content.addView(customRow);
        refreshConditional();
        a.space(a.content,8);

        a.content.addView(a.text(t("Solo para dispositivos propios o con autorización explícita. Puedes detenerlo en cualquier momento; la sesión vive en Lambda Core y sigue visible en su notificación.","Owned or explicitly authorized devices only. You can stop it at any time; the session lives in Lambda Core and stays visible in its notification."),12,false,a.secondary));
        a.space(a.content,16);
        primary(t("Iniciar spam","Start spam"),this::begin);
    }
    private void floodConfig(){
        a.heading("Bluetooth Flood",t("Anuncia un nombre elegido como tantas identidades BLE falsas como permita el controlador; los teléfonos solo listan anunciantes conectables.","Broadcasts a chosen name under as many fake BLE identities as the controller allows; phones only list connectable advertisers."));
        label(t("Nombre del dispositivo","Device name"));
        floodNameField=capped(field(floodName,"1-20",InputType.TYPE_CLASS_TEXT),20);
        a.content.addView(floodNameField,new LinearLayout.LayoutParams(-1,-2));a.space(a.content,14);
        timing();
        a.content.addView(a.text(t("8 conjuntos simultáneos","8 simultaneous sets"),13,false,a.secondary));a.space(a.content,16);
        primary(t("Iniciar flood","Start flood"),this::beginFlood);
    }
    private void timing(){
        LinearLayout timing=new LinearLayout(a);
        LinearLayout durationColumn=a.column();
        durationColumn.addView(a.text(t("Duración (s)","Duration (s)"),12,true,a.secondary));a.space(durationColumn,6);
        durationField=capped(field(String.valueOf(duration),"10-1800",InputType.TYPE_CLASS_NUMBER),4);
        durationColumn.addView(durationField,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout intervalColumn=a.column();
        intervalColumn.addView(a.text(t("Intervalo (ms)","Interval (ms)"),12,true,a.secondary));a.space(intervalColumn,6);
        intervalField=capped(field(String.valueOf(interval),"5-2000",InputType.TYPE_CLASS_NUMBER),4);
        intervalColumn.addView(intervalField,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,-2,1);left.rightMargin=a.dp(10);
        timing.addView(durationColumn,left);
        timing.addView(intervalColumn,new LinearLayout.LayoutParams(0,-2,1));
        a.content.addView(timing);a.space(a.content,14);
    }
    private void begin(){
        if(busy)return;
        if(selected.isEmpty()){a.notice(t("Selecciona al menos un perfil.","Select at least one profile."));return;}
        if(selected.size()>8){a.notice(t("Máximo 8 perfiles por sesión.","At most 8 profiles per session."));return;}
        int seconds=number(durationField.getText().toString(),-1);
        if(seconds<10||seconds>1800){a.notice(t("La duración debe estar entre 10 y 1800 segundos.","Duration must be between 10 and 1800 seconds."));return;}
        int ms=number(intervalField.getText().toString(),-1);
        if(ms<5||ms>2000){a.notice(t("El intervalo debe estar entre 5 y 2000 ms.","Interval must be between 5 and 2000 ms."));return;}
        boolean nameUser=swift();
        boolean random=swift()&&nameMode.equals("random");
        String name="";
        if(nameUser&&!random){
            name=nameField.getText().toString();
            if(!name.matches("[\\x20-\\x7e]{1,20}")){a.notice(t("El nombre debe tener entre 1 y 20 caracteres imprimibles.","The name must be 1-20 printable characters."));return;}
        }
        int companyId=-1;String hex="";
        if(selected.contains("custom")){
            companyId=parseCompany(companyField.getText().toString().trim());
            if(companyId<0||companyId>65535){a.notice(t("El ID de empresa debe estar entre 0 y 65535 (decimal o hexadecimal 0x).","The company ID must be between 0 and 65535 (decimal or 0x hex)."));return;}
            hex=payloadField.getText().toString().trim().replace(" ","");
            if(hex.length()%2!=0||hex.length()>54||!hex.matches("[0-9a-fA-F]*")){a.notice(t("El payload debe ser hexadecimal, con longitud par y máximo 54 caracteres.","The payload must be hex, with even length and at most 54 characters."));return;}
            hex=hex.toLowerCase(Locale.US);
        }
        if(!advertiseGranted())return;
        final int chosenSeconds=seconds,chosenInterval=ms,chosenCompany=companyId;
        final String chosenName=name,chosenHex=hex,chosenMode=nameMode;
        final boolean chosenBurst=burst;
        StringBuilder list=new StringBuilder();
        for(String id:selected){if(list.length()>0)list.append(" · ");list.append(profileLabel(id));}
        StringBuilder extra=new StringBuilder();
        if(nameUser&&!random)extra.append("\n\n").append(t("Nombre: ","Name: ")).append(name);
        if(random)extra.append("\n").append(t("Nombre aleatorio para los perfiles que usan nombre.","Random name for name-based profiles."));
        if(selected.contains("android_fastpair")&&!fastpairModel.isEmpty())extra.append("\n").append(t("Modelo Fast Pair: ","Fast Pair model: ")).append(fastpairModel);
        if(chosenBurst)extra.append("\n").append(t("Modo ráfaga activado.","Burst mode on."));
        new AlertDialog.Builder(a).setTitle(t("Iniciar Bluetooth spam","Start Bluetooth spam"))
            .setMessage(t("Solo para dispositivos y entornos propios o con autorización explícita. Se emitirán anuncios BLE falsos durante ","Owned or explicitly authorized devices and environments only. Fake BLE advertisements will be broadcast for ")+chosenSeconds+t(" s con un intervalo de "," s with an interval of ")+chosenInterval+t(" ms.\n\nPerfiles: "," ms.\n\nProfiles: ")+list+extra)
            .setNegativeButton(t("Cancelar","Cancel"),null)
            .setPositiveButton(t("Iniciar","Start"),(d,w)->submit(chosenSeconds,chosenInterval,chosenName,chosenCompany,chosenHex,chosenBurst,chosenMode))
            .show();
    }
    private void beginFlood(){
        if(busy)return;
        int seconds=number(durationField.getText().toString(),-1);
        if(seconds<10||seconds>1800){a.notice(t("La duración debe estar entre 10 y 1800 segundos.","Duration must be between 10 and 1800 seconds."));return;}
        int ms=number(intervalField.getText().toString(),-1);
        if(ms<5||ms>2000){a.notice(t("El intervalo debe estar entre 5 y 2000 ms.","Interval must be between 5 and 2000 ms."));return;}
        String name=floodNameField.getText().toString();
        if(!name.matches("[\\x20-\\x7e]{1,20}")){a.notice(t("El nombre debe tener entre 1 y 20 caracteres imprimibles.","The name must be 1-20 printable characters."));return;}
        if(!advertiseGranted())return;
        final int chosenSeconds=seconds,chosenInterval=ms;final String chosenName=name;
        new AlertDialog.Builder(a).setTitle(t("Iniciar Bluetooth Flood","Start Bluetooth Flood"))
            .setMessage(name+t("\n\nSolo para entornos propios o con autorización explícita. Se anunciará ese nombre como 8 conjuntos BLE simultáneos durante ","\n\nOwned or explicitly authorized environments only. That name will be advertised as 8 simultaneous BLE sets for ")+chosenSeconds+t(" s, cada "," s, every ")+chosenInterval+t(" ms. El nombre del adaptador se cambia temporalmente y se restaura al detener."," ms. The adapter name is temporarily changed and restored when stopped."))
            .setNegativeButton(t("Cancelar","Cancel"),null)
            .setPositiveButton(t("Iniciar","Start"),(d,w)->submitFlood(chosenSeconds,chosenInterval,chosenName))
            .show();
    }
    private void submit(int seconds,int ms,String name,int companyId,String hex,boolean burst,String nameMode){
        if(busy)return;busy=true;
        try{
            JSONArray profiles=new JSONArray();for(String id:selected)profiles.put(id);
            JSONObject args=p("profiles",profiles).put("duration_seconds",seconds).put("interval_ms",ms).put("authorized",true).put("burst",burst);
            if(swift())args.put("name_mode",nameMode);
            if(!name.isEmpty())args.put("device_name",name);
            if(selected.contains("custom"))args.put("custom_company",companyId).put("custom_hex",hex);
            if(selected.contains("android_fastpair")&&fastpairModel.matches("[0-9A-F]{6}"))args.put("fastpair_model",fastpairModel);
            rpc("submit",p("tool","bluetooth.spam").put("args",args).put("request_id",UUID.randomUUID().toString()),r->{
                busy=false;
                if(!r.optBoolean("ok")){fail(r.optString("detail",r.optString("error","error")));return;}
                jobId=r.getJSONObject("job").getString("id");
                a.getPreferences(0).edit().putString("blespam_job",jobId).apply();
                result=null;error="";screen="running";a.navigate("blespam");
            });
        }catch(Exception e){busy=false;fail(e.getMessage());}
    }
    private void submitFlood(int seconds,int ms,String name){
        if(busy)return;busy=true;
        try{
            JSONArray profiles=new JSONArray().put("name_flood");
            JSONObject args=p("profiles",profiles).put("flood_sets",8).put("device_name",name)
                .put("duration_seconds",seconds).put("interval_ms",ms).put("authorized",true);
            rpc("submit",p("tool","bluetooth.spam").put("args",args).put("request_id",UUID.randomUUID().toString()),r->{
                busy=false;
                if(!r.optBoolean("ok")){fail(r.optString("detail",r.optString("error","error")));return;}
                jobId=r.getJSONObject("job").getString("id");
                a.getPreferences(0).edit().putString("blespam_job",jobId).apply();
                result=null;error="";screen="running";a.navigate("blespam");
            });
        }catch(Exception e){busy=false;fail(e.getMessage());}
    }
    private boolean advertiseGranted(){
        if(a.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED)return true;
        a.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_ADVERTISE},84);
        a.notice(t("Concede el permiso de anuncios Bluetooth y vuelve a intentarlo.","Grant the Bluetooth advertise permission and try again."));
        return false;
    }

    private void running(){
        a.heading(featureName(),t("La sesión la mantiene Lambda Core; puedes salir de esta pantalla.","Lambda Core keeps the session; you can leave this screen."));
        LinearLayout metrics=new LinearLayout(a);
        time=a.text("00:00",26,true,a.foreground);time.setGravity(Gravity.CENTER);
        sent=a.text("0",26,true,a.foreground);sent.setGravity(Gravity.CENTER);
        metrics.addView(time,new LinearLayout.LayoutParams(0,a.dp(42),1));
        metrics.addView(sent,new LinearLayout.LayoutParams(0,a.dp(42),1));
        a.content.addView(metrics);a.space(a.content,4);
        TextView caption=a.text(t("tiempo · anuncios enviados","time · advertisements sent"),10,false,a.secondary);caption.setGravity(Gravity.CENTER);a.content.addView(caption);
        a.space(a.content,16);
        status=a.text(t("Consultando estado…","Checking status…"),16,true,a.foreground);a.content.addView(status);a.space(a.content,10);
        profileLine=a.text("",13,false,a.secondary);profileLine.setLineSpacing(a.dp(4),1);a.content.addView(profileLine);a.space(a.content,18);
        label(t("Últimos eventos","Last events"));eventsList=a.column();a.content.addView(eventsList);a.space(a.content,10);
        a.content.addView(a.text(t("La sesión sigue visible en la notificación de Lambda Core, con una acción para detenerla.","The session remains visible in the Lambda Core notification, with a stop action."),12,false,a.secondary));
        a.space(a.content,16);
        primary(t("Detener","Stop"),this::confirmStop);
        secondary(t("Dejar en segundo plano","Leave in background"),()->a.showBluetoothCategory());
    }
    private void pollJob(){
        if(!showing||!resumed||jobId==null)return;
        rpc("get",p("id",jobId),r->{
            if(!r.optBoolean("ok")){fail(r.optString("detail","job_not_found"));return;}
            JSONObject job=r.optJSONObject("job");if(job==null){fail("job_not_found");return;}
            String state=job.optString("state");
            if(state.equals("queued")||state.equals("running")){
                updateRunning(job,job.optJSONObject("progress"));
                if(showing&&resumed&&screen.equals("running"))main.postDelayed(poll,850);
                return;
            }
            JSONObject res=job.optJSONObject("result");
            if(res==null){fail(state.equals("permission_denied")?"permission_denied":job.optString("error",state));return;}
            result=res;error="";screen="result";a.render();
        });
    }
    private void updateRunning(JSONObject job,JSONObject progress){
        if(progress==null)progress=new JSONObject();
        JSONObject args=job.optJSONObject("args");if(args==null)args=new JSONObject();
        long seconds=progress.has("seconds")?progress.optLong("seconds"):(System.currentTimeMillis()-job.optLong("started_ms",System.currentTimeMillis()))/1000;
        if(time!=null)time.setText(String.format(Locale.US,"%02d:%02d",seconds/60,seconds%60));
        if(sent!=null)sent.setText(Integer.toString(progress.optInt("sent",0)));
        String current=progress.optString("profile","");
        int intervalMs=progress.optInt("interval_ms",args.optInt("interval_ms",250));
        int sets=progress.optInt("sets",args.optInt("flood_sets",0));
        boolean burstOn=progress.has("burst")?progress.optBoolean("burst"):args.optBoolean("burst",false);
        if(profileLine!=null)profileLine.setText(t("Perfil actual: ","Current profile: ")+(current.isEmpty()?"—":profileLabel(current))+"\n"+t("Intervalo: ","Interval: ")+intervalMs+" ms · "+t("Errores: ","Errors: ")+progress.optInt("errors",0)+"\n"+t("Conjuntos: ","Sets: ")+sets+" · "+t("Ráfaga: ","Burst: ")+(burstOn?t("activada","on"):t("desactivada","off")));
        String phase=progress.optString("phase","");
        if(status!=null)status.setText(job.optBoolean("cancel_requested")||progress.optBoolean("cancel_requested")?t("Deteniendo…","Stopping…"):!phase.isEmpty()?phaseLabel(phase):job.optString("state").equals("queued")?t("En cola…","Queued…"):t("Sesión activa","Session running"));
        if(eventsList!=null)events(eventsList,progress.optJSONArray("events"));
    }
    private void events(LinearLayout list,JSONArray items){
        list.removeAllViews();if(items==null)items=new JSONArray();
        for(int i=Math.max(0,items.length()-6);i<items.length();i++){
            Object raw=items.opt(i);String line="";
            if(raw instanceof JSONObject){JSONObject e=(JSONObject)raw;String body=e.optString("text",e.optString("message",""));if(body.isEmpty())body=e.toString();line=e.has("t")?clock(e.optLong("t"))+"  "+body:body;}
            else if(raw!=null)line=String.valueOf(raw);
            TextView v=a.text(line,12,false,a.secondary);v.setPadding(a.dp(4),a.dp(3),a.dp(4),a.dp(3));list.addView(v);
        }
        if(items.length()==0)list.addView(a.text(t("Sin eventos aún","No events yet"),12,false,a.secondary));
    }
    private void confirmStop(){
        if(jobId==null)return;
        new AlertDialog.Builder(a).setTitle(t("Detener ","Stop ")+featureName())
            .setMessage(t("Se cancelará la sesión y el anunciante BLE se detendrá.","The session will be cancelled and the BLE advertiser will stop."))
            .setNegativeButton(t("Cancelar","Cancel"),null)
            .setPositiveButton(t("Detener","Stop"),(d,w)->rpc("cancel",p("id",jobId),r->{if(status!=null)status.setText(t("Deteniendo…","Stopping…"));}))
            .show();
    }
    private String phaseLabel(String phase){switch(phase){
        case "preparing":return t("Preparando el anunciante…","Preparing advertiser…");
        case "spam":return t("Anunciando…","Advertising…");
        case "restoring":return t("Deteniendo y restaurando…","Stopping and restoring…");
        default:return t("Sesión activa","Session running");}}
    private String outcomeLabel(String s){switch(s){
        case "completed":return t("Completada","Completed");
        case "stopped":return t("Detenida","Stopped");
        case "failed":return t("Fallida","Failed");
        default:return s.isEmpty()?"—":s;}}
    private void result(){
        String outcome=result==null?"":result.optString("outcome");
        a.heading(featureName()+t(" finalizado"," finished"),outcome.equals("completed")?t("La sesión terminó y el anunciante se detuvo.","The session ended and the advertiser stopped."):outcome.equals("stopped")?t("Sesión detenida.","Session stopped."):t("La sesión no terminó correctamente.","The session did not finish cleanly."));
        if(result!=null){
            a.fact(t("Resultado","Outcome"),outcomeLabel(outcome));
            a.fact(t("Anuncios enviados","Advertisements sent"),Integer.toString(result.optInt("sent",0)));
            a.fact(t("Duración","Duration"),result.optLong("seconds",0)+" s");
            a.fact(t("Errores","Errors"),Integer.toString(result.optInt("errors",0)));
            a.fact(t("Restauración","Restoration"),result.optBoolean("restored",false)?t("Confirmada","Confirmed"):t("No confirmada","Not confirmed"));
            JSONArray profiles=result.optJSONArray("profiles");
            if(profiles!=null)a.fact(t("Perfiles","Profiles"),Integer.toString(profiles.length()));
            if(result.has("sets"))a.fact(t("Conjuntos activos","Active sets"),Integer.toString(result.optInt("sets",0)));
            if(result.has("burst"))a.fact(t("Modo ráfaga","Burst mode"),result.optBoolean("burst",false)?t("Activado","On"):t("Desactivado","Off"));
            String failure=result.optString("error","");
            if(!failure.isEmpty())a.fact(t("Detalle","Details"),friendly(failure));
        }
        primary(t("Volver a intentarlo","Try again"),()->{clearJob();result=null;screen="config";a.navigate("blespam");});
        secondary(t("Volver","Back"),()->{clearJob();a.showBluetoothCategory();});
    }
    private void failed(){
        boolean stopped=error.equals("cancelled")||error.equals("stopped");
        a.heading(stopped?t("Sesión detenida","Session stopped"):t("No se pudo continuar","Unable to continue"),stopped?t("Puedes iniciar otra cuando quieras.","You can start another when ready."):t("El anunciante no está activo.","The advertiser is not active."));
        a.space(a.content,20);a.fact(t("Detalle","Details"),friendly(error));
        primary(t("Volver a intentarlo","Try again"),()->{error="";screen="config";a.render();});
        secondary(t("Volver","Back"),()->a.showBluetoothCategory());
    }
    private void fail(String s){error=s==null||s.isEmpty()?"bluetooth_error":s;result=null;clearJob();screen="error";a.navigate("blespam");}
    private void clearJob(){jobId=null;a.getPreferences(0).edit().remove("blespam_job").apply();}
    private String friendly(String e){
        if(e==null)e="";
        if(e.contains("bluetooth_off"))return t("Activa Bluetooth para continuar.","Turn Bluetooth on to continue.");
        if(e.contains("adapter_unavailable"))return t("No hay un adaptador Bluetooth disponible.","No Bluetooth adapter is available.");
        if(e.contains("advertiser_unavailable"))return t("El anunciante BLE no está disponible ahora mismo.","The BLE advertiser is unavailable right now.");
        if(e.contains("too_many_advertisers"))return t("El controlador rechazó un anuncio por saturación, típico a 5 ms con Samsung Buds/Fast Pair; se reintenta con espera. Usa 20 ms para evitarlo.","The controller rejected an advertisement due to saturation, typical at 5 ms with Samsung Buds/Fast Pair; it retries with a pause. Use 20 ms to avoid it.");
        if(e.contains("payload_too_large"))return t("El payload supera el límite de 31 bytes por anuncio.","The payload exceeds the 31-byte advertisement limit.");
        if(e.contains("permission_denied"))return t("Falta el permiso para anunciar por Bluetooth.","Permission to advertise over Bluetooth is missing.");
        if(e.contains("job_not_found"))return t("La sesión ya no existe en Lambda Core.","The session no longer exists in Lambda Core.");
        if(e.contains("cancelled"))return t("Sesión detenida.","Session stopped.");
        return e;
    }
    private String profileLabel(String id){switch(id){
        case "apple_device":return t("Aviso de dispositivo Apple","Apple device popup");
        case "apple_action":return t("Modal de acción Apple","Apple action modal");
        case "apple_crash":return t("Bloqueo de iOS","iOS crash");
        case "apple_notyours":return t("Aviso «no es tuyo»","Not-your-device popup");
        case "windows_swift":return "Swift Pair";
        case "windows_swift_headphones":return t("Swift Pair · auriculares","Swift Pair · headphones");
        case "android_fastpair":return "Fast Pair";
        case "samsung_buds":return "Samsung Buds";
        case "samsung_watch":return "Samsung Watch";
        case "xiaomi":return "Xiaomi";
        case "yandex":return "Yandex";
        case "vzhuh":return "Vzhuh";
        case "name_flood":return t("Flood de nombres","Name flood");
        case "custom":return t("Personalizado","Custom");
        default:return id;}}
    private int parseCompany(String raw){
        try{
            if(raw.startsWith("0x")||raw.startsWith("0X"))return Integer.parseInt(raw.substring(2),16);
            return Integer.parseInt(raw);
        }catch(Exception e){return -1;}
    }
    private int number(String value,int fallback){try{return Integer.parseInt(value.trim());}catch(Exception e){return fallback;}}
    private String clock(long ms){return new java.text.SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date(ms));}
}
