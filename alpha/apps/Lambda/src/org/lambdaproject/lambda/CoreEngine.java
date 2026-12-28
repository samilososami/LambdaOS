/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.content.Context;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.PowerManager;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CancellationException;

/** One durable queue in :core, independent of the Activity. All tools are bounded. */
final class CoreEngine {
    private static CoreEngine instance;
    static synchronized CoreEngine get(Context c) { if(instance==null)instance=new CoreEngine(c.getApplicationContext()); return instance; }
    static final String[] TOOLS={"wifi.scan","wifi.cached","wifi.audit","wifi.channels","wifi.link","wifi.signal",
        "bluetooth.status","bluetooth.badble_status","bluetooth.badble_connect","bluetooth.badble_disconnect","bluetooth.ble_scan","bluetooth.classic_scan","bluetooth.scan_all","bluetooth.bonded","bluetooth.audit","bluetooth.gatt","bluetooth.audit_target","bluetooth.sdp","bluetooth.write_probe","bluetooth.badble","bluetooth.spam","bluetooth.flood",
        "usb.inventory","usb.audit","usb.watch","usb.descriptors","system.capabilities","radio.wifi_on","radio.scan","radio.capture","radio.deauth","radio.ap","radio.enhancer","radio.release","benchmark.wpa","crack.wpa","wifi.connect_verified","wps.oneshot","system.cooling","system.heater","system.desktop","system.adb_secure"};
    final Context context;
    private final SQLiteDatabase db;
    private JSONObject desktop;
    private int desktopMisses;
    // Web dashboard consent: host names approved once live in memory, "Permitir
    // siempre" persists; the real transport boundary is still USB debugging.
    private final java.util.Set<String> trustedHosts=new java.util.HashSet<>();
    private final java.util.Map<String,String> connectStates=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,Long> connectSince=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,String> webCliStates=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,Long> webCliSince=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,String> webCliTokens=new java.util.concurrent.ConcurrentHashMap<>();
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final ConcurrentHashMap<String,Job> running=new ConcurrentHashMap<>();
    private CoreEngine(Context c) {
        context=c;
        SQLiteOpenHelper helper=new SQLiteOpenHelper(c,"lambda-core.db",null,1){
            public void onCreate(SQLiteDatabase d){d.execSQL("CREATE TABLE jobs (id TEXT PRIMARY KEY, tool TEXT NOT NULL, state TEXT NOT NULL, record TEXT NOT NULL, created INTEGER NOT NULL)");}
            public void onUpgrade(SQLiteDatabase d,int a,int b){throw new IllegalStateException("Explicit migration required");}
        };
        db=helper.getWritableDatabase();
        try{
            String savedTrust=c.getSharedPreferences("core",Context.MODE_PRIVATE).getString("trusted_hosts","[]");
            JSONArray hosts=new JSONArray(savedTrust);
            for(int i=0;i<hosts.length();i++)trustedHosts.add(hosts.getString(i));
        }catch(Exception ignored){}
        // The LEX desktop outlives its start job; its state feeds the notification.
        try{
            String saved=c.getSharedPreferences("core",Context.MODE_PRIVATE).getString("desktop",null);
            if(saved!=null&&!saved.isEmpty()){
                JSONObject d=new JSONObject(saved);
                if(desktopReachable(d))desktop=d;
                else c.getSharedPreferences("core",Context.MODE_PRIVATE).edit().remove("desktop").apply();
            }
        }catch(Exception ignored){}
        // Never silently replay radio work after a process/boot interruption.
        try(Cursor rows=db.query("jobs",new String[]{"record"},"state IN ('queued','running')",null,null,null,null)) {
            while(rows.moveToNext()) {
                JSONObject r=new JSONObject(rows.getString(0));
                r.put("state","interrupted").put("error","core_restarted").put("finished_ms",System.currentTimeMillis()); save(r);
            }
        } catch(Exception e){throw new IllegalStateException(e);}
    }
    private static boolean portOpen(int port){
        try(java.net.Socket s=new java.net.Socket()){s.connect(new java.net.InetSocketAddress("127.0.0.1",port),250);return true;}
        catch(Exception e){return false;}
    }
    /** A single 250 ms connect can time out while Xvnc/websockify are busy
     *  accepting the viewer; retry before declaring the desktop dead. */
    private static boolean desktopReachable(JSONObject d){
        if(d==null)return false;
        int vnc=d.optInt("vnc_port",5901),web=d.optInt("web_port",6080);
        for(int attempt=0;attempt<3;attempt++){
            if(portOpen(vnc)&&portOpen(web))return true;
            try{Thread.sleep(120);}catch(Exception ignored){}
        }
        return false;
    }
    /** A start job may publish the desktop while the just-started sockets are
     *  still warming up; tolerate one missed check before clearing the state. */
    private boolean desktopCheck(){
        if(desktop==null){desktopMisses=0;return false;}
        if(desktopReachable(desktop)){desktopMisses=0;return true;}
        desktopMisses++;
        return desktopMisses<2;
    }
    private void saveDesktop(){
        android.content.SharedPreferences.Editor e=context.getSharedPreferences("core",Context.MODE_PRIVATE).edit();
        if(desktop==null)e.remove("desktop");else e.putString("desktop",desktop.toString());
        e.apply();
    }
    static JSONObject error(Exception e) {
        JSONObject r=new JSONObject();
        try {r.put("ok",false).put("error",e instanceof SecurityException?"permission_denied":e instanceof IllegalArgumentException?"invalid_request":"operation_failed")
            .put("detail",e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());}catch(Exception ignored){}
        return r;
    }
    static void keys(JSONObject r,String... allowed) {
        Iterator<String> keys=r.keys(); while(keys.hasNext()){String k=keys.next(); if(!Arrays.asList(allowed).contains(k))throw new IllegalArgumentException("unknown_field: "+k);}
    }
    static int duration(JSONObject r,int fallback) {
        if(!r.has("seconds"))return fallback;
        Object n=r.opt("seconds");
        if(!(n instanceof Integer) || (Integer)n<3 || (Integer)n>30)throw new IllegalArgumentException("seconds must be an integer in [3,30]");
        return (Integer)n;
    }
    static boolean bool(JSONObject r,String key,boolean fallback) {
        Object v=r.opt(key); if(v==null)return fallback; if(!(v instanceof Boolean))throw new IllegalArgumentException(key+" must be boolean");return (Boolean)v;
    }
    static String id(JSONObject r,String key) {
        Object v=r.opt(key);if(!(v instanceof String)||!((String)v).matches("[a-zA-Z0-9_-]{1,80}"))throw new IllegalArgumentException("invalid "+key);return (String)v;
    }
    synchronized JSONObject rpc(String method,JSONObject r,int uid)throws Exception {
        switch(method) {
            case "crack_dictionaries": keys(r);return new JSONObject().put("ok",true).put("dictionaries",CrackStore.list(context)).put("hybrid_available",new java.io.File(CrackBenchmark.BASE,"pmk-hybrid-worker").canExecute());            case "radio_status": keys(r);return RadioBridge.status();
            case "desktop_status": {
                keys(r);
                if(desktop!=null&&!desktopCheck()){desktop=null;desktopMisses=0;saveDesktop();CoreService.update();}
                return new JSONObject().put("ok",true).put("running",desktop!=null)
                    .put("desktop",desktop==null?JSONObject.NULL:new JSONObject(desktop.toString()));
            }
            case "radio_worker": return RadioBridge.worker(r,uid,this);
            case "connect": {
                keys(r,"host");
                String host=hostName(r.getString("host"));
                if(isTrusted(host))return new JSONObject().put("ok",true).put("state","trusted").put("host",host).put("trusted",true);
                String state=connectStates.get(host);
                long since=connectSince.getOrDefault(host,0L);
                long now=System.currentTimeMillis();
                if("pending".equals(state)&&now-since>120000){
                    // A prompt the user never saw expires so the next attempt alerts again.
                    connectStates.remove(host);connectSince.remove(host);state=null;
                }
                if(state==null||"pending".equals(state)){
                    connectStates.put(host,"pending");connectSince.put(host,now);
                    // The prompt is a notification; the service may be restarted
                    // by its own action, so no startForegroundService per poll.
                    CoreService.showConnectPrompt(context,host);
                    state="pending";
                }
                return new JSONObject().put("ok",true).put("state",state).put("host",host).put("trusted",false);
            }
            case "connect_status": {
                keys(r,"host");
                String host=hostName(r.getString("host"));
                String state=connectStates.get(host);
                boolean trusted=isTrusted(host);
                return new JSONObject().put("ok",true).put("host",host).put("trusted",trusted)
                    .put("state",trusted?"trusted":state==null?"none":state);
            }
            case "web_cli_request": {
                keys(r,"client","origin");
                String client=r.optString("client","Web CLI"),origin=r.optString("origin","");
                if(client.length()>80||origin.length()>200)throw new IllegalArgumentException("invalid_web_cli_identity");
                client=safeNotifyText(client,80);origin=safeNotifyText(origin,200);
                String request="web-"+java.util.UUID.randomUUID().toString();
                webCliStates.put(request,"pending");webCliSince.put(request,System.currentTimeMillis());
                webCliTokens.put(request,java.util.UUID.randomUUID().toString());
                CoreService.showWebCliPrompt(context,request,client,origin);
                return new JSONObject().put("ok",true).put("request_id",request).put("state","pending");
            }
            case "web_cli_status": {
                keys(r,"request_id");
                String request=id(r,"request_id");
                String state=webCliStates.get(request);
                long since=webCliSince.getOrDefault(request,0L);
                if(state==null)return new JSONObject().put("ok",false).put("error","unknown_request");
                if("pending".equals(state)&&System.currentTimeMillis()-since>120000){state="expired";webCliStates.put(request,state);}
                JSONObject out=new JSONObject().put("ok",true).put("request_id",request).put("state",state);
                if("allowed".equals(state)&&webCliTokens.containsKey(request))out.put("token",webCliTokens.get(request));
                return out;
            }
            case "connect_forget": {
                keys(r,"host");
                String host=hostName(r.getString("host"));
                boolean removed=forgetTrusted(host);
                connectStates.remove(host);connectSince.remove(host);
                CoreService.cancelConnectPrompt(context,host);
                return new JSONObject().put("ok",true).put("host",host).put("removed",removed);
            }
            case "capture_deauth": {
                keys(r,"id","request_id","authorized");
                String captureId=id(r,"id"),requestId=id(r,"request_id");
                if(!bool(r,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                Job job=running.get(captureId);
                if(job==null||!job.tool().equals("radio.capture"))throw new IllegalStateException("capture_not_active");
                JSONObject previous=job.record.optJSONObject("deauth_request");
                if(previous!=null){
                    if(!previous.getString("id").equals(requestId)||previous.getInt("caller_uid")!=uid)
                        throw new IllegalStateException("capture_deauth_already_requested");
                    return new JSONObject().put("ok",true).put("replayed",true).put("request",previous);
                }
                synchronized(RadioBridge.class){
                    RadioBridge.checkDeauth(job);
                    JSONObject audit=new JSONObject().put("id",requestId).put("capture_id",captureId).put("caller_uid",uid)
                        .put("bssid",job.args().getString("bssid")).put("requested_ms",System.currentTimeMillis()).put("cycles",1);
                    // Persist intent before the root worker can claim it.
                    job.record.put("deauth_request",audit);save(job.record);
                    RadioBridge.requestDeauth(job,audit);
                    return new JSONObject().put("ok",true).put("replayed",false).put("request",audit);
                }
            }
            case "ap_control": {
                keys(r,"id","request_id","action","mac","authorized");
                String apJobId=id(r,"id"),requestId=id(r,"request_id");
                String action=r.getString("action");
                if(!Arrays.asList("kick","ban","unban").contains(action))throw new IllegalArgumentException("invalid_action");
                String mac=r.getString("mac");
                if(!mac.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")||(Integer.parseInt(mac.substring(0,2),16)&1)!=0||mac.equals("00:00:00:00:00:00"))throw new IllegalArgumentException("invalid_mac");
                if(!bool(r,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                Job job=running.get(apJobId);
                if(job==null||!job.tool().equals("radio.ap"))throw new IllegalStateException("ap_not_active");
                synchronized(RadioBridge.class){
                    RadioBridge.checkApControl(job);
                    JSONObject request=new JSONObject().put("id",requestId).put("action",action).put("mac",mac.toLowerCase(Locale.US))
                        .put("caller_uid",uid).put("requested_ms",System.currentTimeMillis())
                        .put("expires_elapsed_ms",SystemClock.elapsedRealtime()+6000);
                    RadioBridge.requestApControl(job,request);
                    return new JSONObject().put("ok",true).put("replayed",false).put("request",request);
                }
            }
            case "catalog": keys(r); return catalog();
            case "status":
                keys(r);return new JSONObject().put("ok",true).put("schema_version",1).put("version","0.2.0-operator.117")
                    .put("pid",android.os.Process.myPid()).put("active",running.size()).put("tools",new JSONArray(Arrays.asList(TOOLS)))
                    .put("privilege","Android API + explicit allowlisted maintenance root worker; no arbitrary shell").put("storage","private SQLite; recent 200 jobs in list; receipts retained");
            case "badble_status": keys(r);return new JSONObject().put("ok",true).put("result",AuditTools.badbleStatusNow(context));
            case "list": {
                keys(r,"include_hidden"); boolean hidden=bool(r,"include_hidden",false); JSONArray list=new JSONArray();
                try(Cursor rows=db.query("jobs",new String[]{"record"},null,null,null,null,"created DESC","200")){
                    while(rows.moveToNext()) {JSONObject j=new JSONObject(rows.getString(0));if(!hidden&&j.optBoolean("hidden"))continue;
                        j.remove("result");list.put(j);}
                } return new JSONObject().put("ok",true).put("jobs",list);
            }
            case "get": keys(r,"id");return new JSONObject().put("ok",true).put("job",load(id(r,"id")));
            case "cancel": {keys(r,"id");String id=id(r,"id");JSONObject record=load(id);Job job=running.get(id);
                if(job!=null){job.cancelled=true;record=job.record;record.put("cancel_requested",true);save(record);}
                return new JSONObject().put("ok",true).put("job",record);}
            case "web_submit": return webSubmit(r,uid);
            case "submit": return submit(r,uid);
            default: throw new IllegalArgumentException("unknown_method");
        }
    }
    private JSONObject catalog()throws Exception {
        JSONArray entries=new JSONArray();
        for(String tool:TOOLS){
            JSONObject properties=new JSONObject();JSONArray required=new JSONArray();String effect="read_local_state";
            if(tool.equals("wifi.connect_verified")){properties.put("result_id",new JSONObject().put("type","string"));required.put("result_id");effect="enable_wifi_save_and_connect_verified_target";}
            if(tool.equals("radio.scan")){properties.put("adapter",new JSONObject().put("type","string"));required.put("adapter");effect="temporary_monitor_passive_survey";}
            if(tool.equals("radio.capture")||tool.equals("radio.deauth")){for(String k:new String[]{"session","bssid"}){properties.put(k,new JSONObject().put("type","string"));required.put(k);}properties.put("authorized",new JSONObject().put("type","boolean").put("description","Target-specific user consent recorded by Operator"));required.put("authorized");effect=tool.equals("radio.deauth")?"target_deauthentication_single_cycle_max_10s":"passive_target_eapol_capture_180s";}
            if(tool.equals("radio.ap")){
                for(String k:new String[]{"session","bssid"}){properties.put(k,new JSONObject().put("type","string"));}
                properties.put("snapshot_id",new JSONObject().put("type","string").put("description","A wifi.scan/wifi.cached snapshot containing the target; native scanner, no monitor mode"));
                properties.put("authorized",new JSONObject().put("type","boolean").put("description","Target-specific user consent recorded by Operator"));required.put("authorized");
                properties.put("mode",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("clone","manual"))).put("description","manual creates the AP from the given fields without a survey"));
                properties.put("ssid",new JSONObject().put("type","string"));
                properties.put("security",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("open","wpa2","wpa3","mixed"))));
                properties.put("passphrase",new JSONObject().put("type","string").put("description","Empty with security=open; 8-63 printable characters otherwise"));
                properties.put("channel",new JSONObject().put("type","integer").put("minimum",1).put("maximum",13).put("description","Absent = random channel"));
                properties.put("seconds",new JSONObject().put("type","integer").put("minimum",30).put("maximum",86400).put("description","Absent = until the user stops the AP"));
                properties.put("sniff",new JSONObject().put("type","boolean").put("description","Capture AP-side traffic to a bounded pcap"));
                properties.put("portal",new JSONObject().put("type","boolean").put("description","Captive portal: DNS answers with the AP address and an HTTP portal records form submissions"));
                properties.put("portal_template",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("google","router","simple"))).put("description","Captive portal HTML template"));
                properties.put("upstream",new JSONObject().put("type","boolean").put("description","NAT the current upstream route (STA or mobile data) to the AP"));
                effect="open_ap_local_dhcp_dns_optional_upstream_sniff_until_stopped";
            }
            if(tool.equals("radio.enhancer")){
                properties.put("adapter",new JSONObject().put("type","string").put("pattern","^[A-Za-z0-9_.:-]{1,180}$").put("description","Upstream Wi-Fi adapter; not internal or wlan0"));
                properties.put("upstream_ssid",new JSONObject().put("type","string").put("description","Upstream SSID, UTF-8 <=32 bytes"));
                properties.put("upstream_security",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("open","wpa2"))));
                properties.put("upstream_passphrase",new JSONObject().put("type","string").put("description","Required with wpa2; 8-63 printable characters; absent or empty with open"));
                properties.put("ap_ssid",new JSONObject().put("type","string").put("description","Default LambdaEnhanced; UTF-8 <=32 bytes"));
                properties.put("ap_security",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("open","wpa2"))));
                properties.put("ap_passphrase",new JSONObject().put("type","string").put("description","Required with wpa2; 8-63 printable characters; absent or empty with open"));
                properties.put("authorized",new JSONObject().put("type","boolean").put("description","User consent recorded by Operator"));
                required.put("adapter").put("upstream_ssid").put("authorized");
                effect="enhanced_ap_with_upstream_sta_until_stopped";
            }
            if(tool.equals("bluetooth.flood")){
                properties.put("device_name",new JSONObject().put("type","string").put("pattern","^[\\x20-\\x7e]{1,20}$").put("description","Name broadcast as fake BLE identities"));
                properties.put("duration_seconds",new JSONObject().put("type","integer").put("minimum",10).put("maximum",1800).put("description","Default 120"));
                properties.put("interval_ms",new JSONObject().put("type","integer").put("minimum",BleSpamJob.MIN_INTERVAL).put("maximum",2000).put("description","Default 250"));
                properties.put("authorized",new JSONObject().put("type","boolean"));
                required.put("device_name").put("authorized");effect="ble_name_flood_eight_advertising_sets_until_stopped";
            }
            if(tool.equals("bluetooth.spam")){
                properties.put("profiles",new JSONObject().put("type","array").put("minItems",1).put("maxItems",8)
                    .put("items",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList(BleSpamJob.PROFILES))))
                    .put("description","Advertising profiles rotated in order; name_flood keeps up to flood_sets extended anonymous sets alive"));
                properties.put("duration_seconds",new JSONObject().put("type","integer").put("minimum",10).put("maximum",1800).put("description","Default 120"));
                properties.put("interval_ms",new JSONObject().put("type","integer").put("minimum",BleSpamJob.MIN_INTERVAL).put("maximum",2000).put("description","Default 250; Apple profiles rotate every 200 ms; very low values restart faster but the controller may not air every start"));
                properties.put("device_name",new JSONObject().put("type","string").put("pattern","^[ -~]{1,20}$").put("description","Swift Pair and name_flood name; default LambdaOS. name_flood temporarily renames the Bluetooth adapter and restores it"));
                properties.put("name_mode",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("fixed","random"))).put("description","Swift Pair and name_flood; fixed uses device_name, random picks a short built-in name; default fixed"));
                properties.put("flood_sets",new JSONObject().put("type","integer").put("minimum",1).put("maximum",8).put("description","Concurrent extended sets for name_flood; default 4; rejected without name_flood"));
                properties.put("burst",new JSONObject().put("type","boolean").put("description","Fire-and-forget starts, counted optimistically; default false"));
                properties.put("custom_company",new JSONObject().put("type","integer").put("minimum",0).put("maximum",65535).put("description","Required with profiles=[custom]"));
                properties.put("custom_hex",new JSONObject().put("type","string").put("pattern","^([0-9a-fA-F]{2}){0,27}$").put("description","At most 27 bytes; required with custom"));
                properties.put("fastpair_model",new JSONObject().put("type","string").put("pattern","^[0-9A-Fa-f]{6}$")
                    .put("description","Optional 6-hex Fast Pair model id; default random"));
                properties.put("authorized",new JSONObject().put("type","boolean").put("description","User consent recorded by Operator"));
                required.put("profiles").put("authorized");
                effect="bounded_ble_advertising_lab_spam";
            }
            if(tool.equals("radio.release"))effect="restore_radio";
            if(tool.equals("wps.oneshot")){
                for(String k:new String[]{"snapshot_id","bssid","mode"}){properties.put(k,new JSONObject().put("type","string"));required.put(k);}
                properties.getJSONObject("mode").put("enum",new JSONArray(Arrays.asList("pixie","pin","pbc","bruteforce")));
                properties.put("max_attempts",new JSONObject().put("type","integer").put("enum",new JSONArray(Arrays.asList(10,50,100))));
                properties.put("start_prefix",new JSONObject().put("type","string").put("pattern","^[0-9]{4}$"));
                properties.put("pin",new JSONObject().put("type","string").put("pattern","^[0-9]{8}$"));
                properties.put("authorized",new JSONObject().put("type","boolean"));required.put("authorized");effect="target_wps_exchange_wifi_pause_120s_or_bounded_pin_batch_600s";
            }
            if(tool.equals("benchmark.wpa")){
                properties.put("engine",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("aircrack","hashcat"))));
                properties.put("threads",new JSONObject().put("type","integer").put("enum",new JSONArray(Arrays.asList(1,4,8))));
                required.put("engine").put("threads");effect="exclusive_offline_synthetic_benchmark";
            }
            if(tool.equals("crack.wpa")){
                properties.put("capture_id",new JSONObject().put("type","string"));properties.put("dictionary_id",new JSONObject().put("type","string"));
                properties.put("engine",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("auto","cpu","hybrid"))));
                properties.put("authorized",new JSONObject().put("type","boolean"));required.put("capture_id").put("dictionary_id").put("authorized");effect="offline_dictionary_check_exclusive_max_1h";
            }
            if(tool.equals("system.desktop")){
                properties.put("action",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("start","stop"))).put("description","Start or stop the local LEX XFCE desktop"));
                required.put("action");effect="local_xfce_desktop_start_stop";
            }
            switch(tool){
                case "wifi.audit":case "wifi.channels":case "bluetooth.audit":case "bluetooth.gatt":case "bluetooth.audit_target":case "bluetooth.sdp":case "usb.descriptors":
                    properties.put("snapshot_id",new JSONObject().put("type","string").put("pattern","^[a-zA-Z0-9_-]{1,80}$"));required.put("snapshot_id");break;
            }
            if(tool.equals("bluetooth.gatt")){properties.put("address",new JSONObject().put("type","string").put("description","Connectable BLE address in a snapshot less than 5 minutes old"));required.put("address");effect="connect_and_discover_services";}
            if(tool.equals("bluetooth.audit_target")){
                properties.put("address",new JSONObject().put("type","string").put("description","Device address from a BLE or Classic snapshot less than 5 minutes old"));
                properties.put("authorized",new JSONObject().put("type","boolean").put("description","User consent to connect and read readable characteristics; Android may trigger pairing on a protected read"));
                required.put("address").put("authorized");effect="connect_and_read_gatt_may_trigger_pairing";
            }
            if(tool.equals("bluetooth.sdp")){
                properties.put("address",new JSONObject().put("type","string").put("description","Classic device address from a snapshot less than 5 minutes old"));
                properties.put("authorized",new JSONObject().put("type","boolean").put("description","User consent for a read-only SDP query through the external BlueZ adapter"));
                required.put("address").put("authorized");effect="classic_sdp_query_via_bluez";
            }
            if(tool.equals("bluetooth.write_probe")){
                properties.put("address",new JSONObject().put("type","string").put("description","Connectable BLE address from a snapshot less than 5 minutes old"));
                properties.put("characteristic_uuid",new JSONObject().put("type","string").put("pattern","^[0-9a-fA-F-]{4,36}$").put("description","Writable characteristic UUID discovered by bluetooth.audit_target"));
                properties.put("authorized",new JSONObject().put("type","boolean").put("description","Explicit consent for one 0x00 write; no fuzzing or repeated writes"));
                required.put("address").put("characteristic_uuid").put("authorized");effect="single_zero_byte_gatt_write_probe";
            }
            if(tool.equals("bluetooth.badble")){
                properties.put("snapshot_id",new JSONObject().put("type","string").put("description","Optional scan snapshot; omitted for a directly selected paired host"));
                properties.put("address",new JSONObject().put("type","string").put("description","Paired host address; the job verifies BOND_BONDED"));
                properties.put("payload",new JSONObject().put("type","string").put("description","DuckyScript payload; maximum 8 KiB/600 lines"));
                properties.put("delay_ms",new JSONObject().put("type","integer").put("minimum",5).put("maximum",200).put("description","Delay between keys; default 18; use WAIT for longer pauses"));
                properties.put("name",new JSONObject().put("type","string").put("pattern","^[\\x20-\\x7e]{1,32}$").put("description","Optional visible adapter name during the job"));
                properties.put("authorized",new JSONObject().put("type","boolean"));
                required.put("address").put("payload").put("authorized");effect="paired_host_hid_duckyscript";
            }
            if(tool.equals("bluetooth.badble_status")){effect="paired_and_connected_hid_hosts";}
            if(tool.equals("bluetooth.badble_connect")){
                properties.put("snapshot_id",new JSONObject().put("type","string").put("description","Optional scan snapshot; omitted for a directly selected paired host"));
                properties.put("address",new JSONObject().put("type","string").put("description","Paired host address; the session verifies BOND_BONDED"));
                properties.put("name",new JSONObject().put("type","string").put("pattern","^[\\x20-\\x7e]{1,32}$"));
                properties.put("authorized",new JSONObject().put("type","boolean"));
                required.put("address").put("authorized");effect="connect_to_paired_hid_host";
            }
            if(tool.equals("bluetooth.badble_disconnect")){effect="stop_badble_hid_session";}
            if(tool.equals("usb.descriptors")){properties.put("device",new JSONObject().put("type","string").put("description","USB device name from the snapshot; Android USB permission required"));required.put("device");effect="open_usb_read_cached_descriptors";}
            if(Arrays.asList("wifi.signal","bluetooth.ble_scan","bluetooth.classic_scan","bluetooth.scan_all","usb.watch").contains(tool))properties.put("seconds",new JSONObject().put("type","integer").put("minimum",3).put("maximum",30));
            if(Arrays.asList("wifi.scan","bluetooth.ble_scan","bluetooth.classic_scan","bluetooth.scan_all").contains(tool))effect="radio_discovery";
            JSONObject schema=new JSONObject().put("type","object").put("properties",properties).put("required",required).put("additionalProperties",false);
            entries.put(new JSONObject().put("name",tool).put("version",1).put("effect",effect).put("arguments",schema));
        }
        return new JSONObject().put("ok",true).put("schema_version",1).put("tools",entries);
    }
    private JSONObject webSubmit(JSONObject r,int uid)throws Exception {
        keys(r,"approval_id","request_id","token","tool","args","hidden");
        String request=id(r,"approval_id"),token=r.getString("token");
        String state=webCliStates.get(request);
        long since=webCliSince.getOrDefault(request,0L);
        if(!"allowed".equals(state)||since==0L||System.currentTimeMillis()-since>1800000L)throw new IllegalStateException("web_cli_not_authorized");
        if(!token.equals(webCliTokens.get(request)))throw new IllegalStateException("web_cli_token_mismatch");
        JSONObject forwarded=new JSONObject().put("tool",r.getString("tool")).put("args",
            r.has("args")?r.getJSONObject("args"):new JSONObject()).put("request_id",id(r,"request_id"));
        if(r.has("hidden"))forwarded.put("hidden",r.optBoolean("hidden",false));
        return submit(forwarded,uid);
    }
    private static String safeNotifyText(String value,int max){
        String clean=value==null?"":value.replaceAll("[\\p{Cntrl}]"," ").replaceAll("\\s+"," ").trim();
        return clean.length()>max?clean.substring(0,max):clean;
    }
    private JSONObject submit(JSONObject r,int uid)throws Exception {
        keys(r,"tool","args","request_id","hidden");
        String tool=r.getString("tool");if(!Arrays.asList(TOOLS).contains(tool))throw new IllegalArgumentException("unknown_tool");
        JSONObject a=r.has("args")?r.getJSONObject("args"):new JSONObject();
        JSONObject enhancerInput=null;
        switch(tool){
            case "wps.oneshot":WpsJob.validate(a);break;
            case "system.cooling": keys(a,"mode","target_c");
                if(!Arrays.asList("smart","ultra").contains(a.optString("mode","smart")))throw new IllegalArgumentException("invalid cooling mode");
                if(a.has("target_c")&&(!(a.opt("target_c") instanceof Integer)||(Integer)a.opt("target_c")<35||(Integer)a.opt("target_c")>60))throw new IllegalArgumentException("target_c must be in [35,60]");
                break;
            case "system.heater": keys(a,"target_c","hold_seconds");
                if(a.has("target_c")&&(!(a.opt("target_c") instanceof Integer)||(Integer)a.opt("target_c")<40||(Integer)a.opt("target_c")>70))throw new IllegalArgumentException("target_c must be in [40,70]");
                if(a.has("hold_seconds")&&(!(a.opt("hold_seconds") instanceof Integer)||(Integer)a.opt("hold_seconds")<30||(Integer)a.opt("hold_seconds")>300))throw new IllegalArgumentException("hold_seconds must be in [30,300]");
                break;
            case "system.desktop":
                keys(a,"action");
                if(!Arrays.asList("start","stop").contains(a.optString("action","")))throw new IllegalArgumentException("invalid desktop action");
                break;
            case "system.adb_secure":
                keys(a,"secure");
                if(!(a.opt("secure") instanceof Boolean))throw new IllegalArgumentException("secure must be true or false");
                break;
            case "wifi.connect_verified":keys(a,"result_id");id(a,"result_id");break;
            case "crack.wpa":CrackJob.validate(a);break;
            case "benchmark.wpa":CrackBenchmark.validate(a);break;
            case "radio.scan":keys(a,"adapter");if(!(a.opt("adapter") instanceof String)||a.getString("adapter").length()>180)throw new IllegalArgumentException("invalid_adapter");break;
            case "radio.capture":case "radio.deauth":keys(a,"session","bssid","authorized");id(a,"session");String bssid=a.getString("bssid");if(!bssid.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")||(Integer.parseInt(bssid.substring(0,2),16)&1)!=0||bssid.equals("00:00:00:00:00:00")||!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");break;
            case "radio.ap": {
                String mode=a.optString("mode","clone");
                if(mode.equals("manual")){
                    keys(a,"mode","ssid","passphrase","security","channel","authorized","seconds","sniff","portal","portal_template","upstream","ntlm");
                    String ssid=a.optString("ssid","");
                    if(ssid.isEmpty()||ssid.indexOf('\n')>=0||ssid.indexOf('\0')>=0||ssid.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32)throw new IllegalArgumentException("invalid_ssid");
                    if(a.has("channel")&&(!(a.opt("channel") instanceof Integer)||(Integer)a.opt("channel")<1||(Integer)a.opt("channel")>13))throw new IllegalArgumentException("channel must be an integer in [1,13]");
                    String security=a.optString("security","open");
                    if(!Arrays.asList("open","wpa2","wpa3","mixed").contains(security))throw new IllegalArgumentException("invalid_security");
                    String pass=a.optString("passphrase","");
                    if(security.equals("open")){if(!pass.isEmpty())throw new IllegalArgumentException("open_network_has_no_passphrase");}
                    else if(!pass.matches("[\\x20-\\x7e]{8,63}"))throw new IllegalArgumentException("passphrase must be 8-63 printable characters");
                    if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                }else if(a.has("snapshot_id")){
                    // Native Android scanner: no monitor mode, the STA link stays up.
                    keys(a,"snapshot_id","bssid","authorized","seconds","sniff","portal","portal_template","upstream","ntlm");
                    String targetBssid=a.getString("bssid").toLowerCase(Locale.US);
                    if(!targetBssid.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")||(Integer.parseInt(targetBssid.substring(0,2),16)&1)!=0||targetBssid.equals("00:00:00:00:00:00")||!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                }else{
                    keys(a,"session","bssid","authorized","seconds","sniff","portal","portal_template","upstream","ntlm");id(a,"session");
                    String targetBssid=a.getString("bssid");
                    if(!targetBssid.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")||(Integer.parseInt(targetBssid.substring(0,2),16)&1)!=0||targetBssid.equals("00:00:00:00:00:00")||!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                }
                if(a.has("seconds")&&(!(a.opt("seconds") instanceof Integer)||(Integer)a.opt("seconds")<30||(Integer)a.opt("seconds")>86400))throw new IllegalArgumentException("seconds must be an integer in [30,86400] or absent");
                bool(a,"sniff",true);bool(a,"portal",true);bool(a,"upstream",true);bool(a,"ntlm",false);
                if(a.has("portal_template")&&(!(a.opt("portal_template") instanceof String)||!a.getString("portal_template").matches("[a-z0-9_-]{1,20}")))throw new IllegalArgumentException("invalid_portal_template");break;
            }
            case "radio.enhancer": {
                keys(a,"adapter","upstream_ssid","upstream_security","upstream_passphrase","ap_ssid","ap_security","ap_passphrase","authorized");
                String adapter=a.optString("adapter","");
                if(!(a.opt("adapter") instanceof String)||!adapter.matches("[A-Za-z0-9_.:-]+")||adapter.length()>180||adapter.equals("internal")||adapter.equals("wlan0"))throw new IllegalArgumentException("invalid_adapter");
                String upstreamSsid=enhancerSsid(a,"upstream_ssid"),upstreamSecurity=a.optString("upstream_security","wpa2");
                if(!Arrays.asList("open","wpa2").contains(upstreamSecurity))throw new IllegalArgumentException("invalid_upstream_security");
                String upstreamPass=enhancerPass(a,"upstream_passphrase",upstreamSecurity);
                String apSsid=a.has("ap_ssid")?enhancerSsid(a,"ap_ssid"):"LambdaEnhanced",apSecurity=a.optString("ap_security","wpa2");
                if(!Arrays.asList("open","wpa2").contains(apSecurity))throw new IllegalArgumentException("invalid_ap_security");
                String apPass=enhancerPass(a,"ap_passphrase",apSecurity);
                if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                enhancerInput=new JSONObject().put("adapter",adapter).put("upstream_ssid",upstreamSsid)
                    .put("upstream_security",upstreamSecurity).put("upstream_passphrase",upstreamPass)
                    .put("ap_ssid",apSsid).put("ap_security",apSecurity).put("ap_passphrase",apPass).put("authorized",true);
                break;
            }
            case "wifi.audit": case "wifi.channels": case "bluetooth.audit": keys(a,"snapshot_id");id(a,"snapshot_id");break;
            case "bluetooth.gatt": keys(a,"snapshot_id","address");id(a,"snapshot_id");if(!a.getString("address").matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))throw new IllegalArgumentException("invalid_address");break;
            case "bluetooth.audit_target": keys(a,"snapshot_id","address","authorized");id(a,"snapshot_id");
                if(!a.getString("address").matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))throw new IllegalArgumentException("invalid_address");
                if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");break;
            case "bluetooth.write_probe": keys(a,"snapshot_id","address","characteristic_uuid","authorized");id(a,"snapshot_id");
                if(!a.getString("address").matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))throw new IllegalArgumentException("invalid_address");
                if(!a.getString("characteristic_uuid").matches("(?i)[0-9a-f-]{4,36}"))throw new IllegalArgumentException("invalid_characteristic_uuid");
                if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");break;
            case "bluetooth.badble": {
                keys(a,"snapshot_id","address","payload","delay_ms","name","authorized");
                String address=a.getString("address");
                if(!address.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))throw new IllegalArgumentException("invalid_address");
                Object payload=a.opt("payload");if(!(payload instanceof String)||((String)payload).trim().isEmpty()||((String)payload).length()>8192||((String)payload).split("\n",-1).length>600)throw new IllegalArgumentException("invalid_payload");
                if(a.has("delay_ms")){Object d=a.opt("delay_ms");if(!(d instanceof Integer)||(Integer)d<5||(Integer)d>200)throw new IllegalArgumentException("invalid_delay_ms");}
                if(a.has("name")){Object n=a.opt("name");if(!(n instanceof String)||!((String)n).matches("[\\x20-\\x7e]{1,32}"))throw new IllegalArgumentException("invalid_name");}
                if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                if(a.has("snapshot_id")){id(a,"snapshot_id");
                    JSONObject snap=snapshot(a,"bluetooth.scan_all","bluetooth.classic_scan","bluetooth.ble_scan");
                    if(System.currentTimeMillis()-snap.getLong("created_ms")>300000)throw new IllegalArgumentException("snapshot_expired");
                    boolean found=false;JSONArray devices=snap.getJSONObject("result").getJSONArray("devices");
                    for(int i=0;i<devices.length();i++)if(address.equalsIgnoreCase(devices.getJSONObject(i).optString("address"))){found=true;break;}
                    if(!found)throw new IllegalArgumentException("target_not_in_snapshot");
                }
                break;
            }
            case "bluetooth.badble_status": keys(a);break;
            case "bluetooth.badble_connect": {
                keys(a,"snapshot_id","address","name","authorized");
                String address=a.getString("address");
                if(!address.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))throw new IllegalArgumentException("invalid_address");
                if(a.has("name")){Object n=a.opt("name");if(!(n instanceof String)||!((String)n).matches("[\\x20-\\x7e]{1,32}"))throw new IllegalArgumentException("invalid_name");}
                if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                if(a.has("snapshot_id")){id(a,"snapshot_id");
                    JSONObject snap=snapshot(a,"bluetooth.scan_all","bluetooth.classic_scan","bluetooth.ble_scan");
                    if(System.currentTimeMillis()-snap.getLong("created_ms")>300000)throw new IllegalArgumentException("snapshot_expired");
                    boolean found=false;JSONArray devices=snap.getJSONObject("result").getJSONArray("devices");
                    for(int i=0;i<devices.length();i++)if(address.equalsIgnoreCase(devices.getJSONObject(i).optString("address"))){found=true;break;}
                    if(!found)throw new IllegalArgumentException("target_not_in_snapshot");
                }
                break;
            }
            case "bluetooth.badble_disconnect": keys(a);break;
            case "bluetooth.sdp": {
                keys(a,"snapshot_id","address","authorized");id(a,"snapshot_id");
                String address=a.getString("address");
                if(!address.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))throw new IllegalArgumentException("invalid_address");
                if(!bool(a,"authorized",false))throw new IllegalArgumentException("target_authorization_required");
                JSONObject snap=snapshot(a,"bluetooth.classic_scan","bluetooth.scan_all");
                if(System.currentTimeMillis()-snap.getLong("created_ms")>300000)throw new IllegalArgumentException("snapshot_expired");
                boolean found=false;JSONArray devices=snap.getJSONObject("result").getJSONArray("devices");
                for(int i=0;i<devices.length();i++){JSONObject d=devices.getJSONObject(i);if(address.equalsIgnoreCase(d.optString("address"))&&(snap.getString("tool").equals("bluetooth.classic_scan")||d.optBoolean("classic"))){found=true;break;}}
                if(!found)throw new IllegalArgumentException("target_not_in_snapshot");
                break;
            }
            case "bluetooth.spam":BleSpamJob.validate(a);break;
            case "bluetooth.flood": {
                keys(a,"device_name","duration_seconds","interval_ms","authorized");
                Object name=a.opt("device_name");
                if(!(name instanceof String)||!((String)name).matches("[\\x20-\\x7e]{1,20}"))throw new IllegalArgumentException("invalid_device_name");
                JSONObject f=new JSONObject().put("profiles",new JSONArray(Arrays.asList("name_flood"))).put("flood_sets",8)
                    .put("device_name",name).put("authorized",true);
                if(a.has("duration_seconds"))f.put("duration_seconds",a.opt("duration_seconds"));
                if(a.has("interval_ms"))f.put("interval_ms",a.opt("interval_ms"));
                BleSpamJob.validate(f);
                a=f;
                break;
            }
            case "usb.descriptors": keys(a,"snapshot_id","device");id(a,"snapshot_id");if(!(a.opt("device") instanceof String)||a.getString("device").length()>160)throw new IllegalArgumentException("invalid_device");break;
            case "wifi.signal": case "bluetooth.ble_scan": case "bluetooth.classic_scan": case "bluetooth.scan_all": case "usb.watch":keys(a,"seconds");duration(a,12);break;
            default: keys(a);
        }
        String requestId=r.has("request_id")?id(r,"request_id"):UUID.randomUUID().toString();
        boolean hidden=bool(r,"hidden",false);
        // Redacted before canonical/save: same request_id ignores passphrase changes; the app sends a fresh UUID each start.
        if(tool.equals("radio.enhancer"))a.put("upstream_passphrase","***").put("ap_passphrase","***");
        JSONObject previous=optionalLoad(requestId);
        if(previous!=null) {
            if(!previous.getString("tool").equals(tool)||!canonical(previous.getJSONObject("args")).equals(canonical(a))
                ||previous.getInt("caller_uid")!=uid||previous.optBoolean("hidden")!=hidden)throw new IllegalArgumentException("request_id_conflict");
            return new JSONObject().put("ok",true).put("replayed",true).put("job",previous);
        }
        // Desktop start/stop use the single worker slot; do not queue them
        // behind an unbounded radio task where the UI would time out first.
        if(tool.equals("system.desktop"))
            for(Job live:running.values())
                if(!live.tool().equals("system.desktop"))throw new IllegalStateException("worker_busy: wait for "+live.tool());
        if(running.size()>=8)throw new IllegalArgumentException("queue_full");
        if(tool.equals("system.heater")&&!running.isEmpty())throw new IllegalStateException("heater_requires_idle_core");
        if(tool.equals("wps.oneshot")&&!running.isEmpty())throw new IllegalStateException("wps_requires_idle_core");
        for(Job live:running.values())if(live.tool().equals("wps.oneshot"))throw new IllegalStateException("wps_exclusive_lease");
        if(tool.equals("wifi.connect_verified")&&!running.isEmpty())throw new IllegalStateException("connection_requires_idle_core");
        for(Job live:running.values())if(live.tool().equals("wifi.connect_verified"))throw new IllegalStateException("connection_in_progress");
        if((tool.equals("benchmark.wpa")||tool.equals("crack.wpa"))&&!running.isEmpty())throw new IllegalStateException("benchmark_requires_idle_core");
        for(Job live:running.values())if(live.tool().equals("benchmark.wpa")||live.tool().equals("crack.wpa"))throw new IllegalStateException("benchmark_exclusive_lease");
        // One Wi-Fi task at a time: the radio tab shares a single radio and a
        // second job would silently queue behind an unbounded AP. Other
        // families (USB, Bluetooth) stay free for the future AP+HID combo.
        boolean wifiGroup=tool.startsWith("radio.")||tool.startsWith("wifi.");
        if(wifiGroup)for(Job live:running.values())if(live.tool().startsWith("radio.")||live.tool().startsWith("wifi."))throw new IllegalStateException("wifi_task_in_progress");
        if(context.getDatabasePath("lambda-core.db").length()>50L*1024*1024)throw new IllegalStateException("audit_storage_full: export reports before maintenance");
        CoreService.ensure(context);
        JSONObject record=new JSONObject().put("schema_version",1).put("id",requestId).put("tool",tool).put("args",a)
            .put("caller_uid",uid).put("hidden",hidden).put("state","queued").put("created_ms",System.currentTimeMillis());
        Job job=new Job(record);if(tool.equals("wps.oneshot"))job.workerInput=WpsJob.input(a,load(a.getString("snapshot_id")),System.currentTimeMillis());if(tool.equals("crack.wpa"))job.workerInput=crackInput(a);if(tool.equals("wifi.connect_verified"))job.workerInput=connectionInput(a);if(tool.equals("radio.ap")&&a.has("snapshot_id"))job.workerInput=apSnapshotInput(a);if(tool.equals("radio.enhancer"))job.workerInput=enhancerInput;save(record);running.put(requestId,job);executor.execute(()->execute(job));
        return new JSONObject().put("ok",true).put("replayed",false).put("job",new JSONObject(record.toString()));
    }
    static String canonical(JSONObject a)throws Exception {
        java.util.TreeMap<String,Object> sorted=new java.util.TreeMap<>();Iterator<String> it=a.keys();while(it.hasNext()){String k=it.next();sorted.put(k,a.get(k));}return new JSONObject(sorted).toString();
    }
    private JSONObject connectionInput(JSONObject a)throws Exception {
        // Only private, verified receipts supply credentials. The caller cannot
        // substitute a password, SSID or BSSID, nor connect a benchmark fixture.
        JSONObject receipt=load(a.getString("result_id")),capture=receipt;
        if(!receipt.optString("state").equals("completed"))throw new IllegalArgumentException("verified_result_required");
        JSONObject result=receipt.optJSONObject("result"),verified;
        if(receipt.optString("tool").equals("radio.capture"))verified=result==null?null:result.optJSONObject("quick_crack");
        else if(receipt.optString("tool").equals("crack.wpa")){
            verified=result;capture=load(receipt.getJSONObject("args").getString("capture_id"));
        }else throw new IllegalArgumentException("verified_result_required");
        JSONObject source=capture.optJSONObject("result");
        if(verified==null||!verified.optString("outcome").equals("found")||!verified.optBoolean("cryptographic_validation")
                ||verified.optBoolean("synthetic")||!capture.optString("tool").equals("radio.capture")
                ||!capture.getJSONObject("args").optBoolean("authorized")||source==null||source.optBoolean("synthetic")
                ||!source.optBoolean("restored")||!source.optBoolean("handshake_detected"))throw new IllegalArgumentException("verified_result_required");
        JSONObject target=source.getJSONObject("target"),checked=verified.getJSONObject("target");
        String ssid=target.getString("ssid"),bssid=target.getString("bssid"),password=verified.getString("password");
        if(!ssid.equals(checked.optString("ssid"))||!bssid.equalsIgnoreCase(checked.optString("bssid"))
                ||!bssid.equalsIgnoreCase(capture.getJSONObject("args").optString("bssid"))
                ||!bssid.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")
                ||ssid.isEmpty()||ssid.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32||ssid.indexOf('\0')>=0
                ||!password.matches("[\\x20-\\x7e]{8,63}"))throw new IllegalArgumentException("invalid_verified_target");
        return new JSONObject().put("ssid",ssid).put("bssid",bssid).put("password",password);
    }
    /** Native-scan clone input: only a completed wifi scan snapshot and a BSSID
     *  it actually contains can select the target; nothing caller-invented. */
    private JSONObject apSnapshotInput(JSONObject a)throws Exception {
        JSONObject snap=load(a.getString("snapshot_id"));
        if(!Arrays.asList("completed","partial").contains(snap.optString("state"))||!Arrays.asList("wifi.scan","wifi.cached").contains(snap.optString("tool")))throw new IllegalArgumentException("invalid_snapshot");
        JSONObject found=snap.optJSONObject("result");JSONArray nets=found==null?null:found.optJSONArray("networks");if(nets==null)nets=new JSONArray();
        String bssid=a.getString("bssid").toLowerCase(Locale.US);JSONObject chosen=null;
        for(int i=0;i<nets.length();i++){JSONObject n=nets.optJSONObject(i);if(n!=null&&n.optString("bssid").equalsIgnoreCase(bssid)){chosen=n;break;}}
        if(chosen==null)throw new IllegalArgumentException("network_not_in_snapshot");
        String ssid=chosen.optString("ssid");int ch=chosen.optInt("channel",0);
        if(ssid.isEmpty()||ssid.indexOf('\n')>=0||ssid.indexOf('\0')>=0||ssid.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32)throw new IllegalArgumentException("invalid_ssid");
        if(ch<1||ch>13)throw new IllegalArgumentException("target_not_2ghz");
        return new JSONObject().put("snapshot_clone",true).put("ssid",ssid).put("channel",ch).put("bssid",bssid)
            .put("sniff",a.optBoolean("sniff",true)).put("portal",a.optBoolean("portal",false))
            .put("upstream",a.optBoolean("upstream",true)).put("portal",a.optBoolean("portal",false)).put("portal_template",a.optString("portal_template","google")).put("seconds",a.has("seconds")?a.getInt("seconds"):0);
    }
    /** Enhancer SSIDs share the radio.ap rule: non-empty, no NUL/newline, UTF-8 <=32 bytes. */
    private static String enhancerSsid(JSONObject a,String key){
        Object v=a.opt(key);
        if(!(v instanceof String)||((String)v).isEmpty()||((String)v).indexOf('\n')>=0||((String)v).indexOf('\0')>=0||((String)v).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32)throw new IllegalArgumentException("invalid_"+key);
        return (String)v;
    }
    /** Empty with open; 8-63 printable characters with wpa2. */
    private static String enhancerPass(JSONObject a,String key,String security){
        String pass=a.optString(key,"");
        if(security.equals("open")){if(!pass.isEmpty())throw new IllegalArgumentException(key+"_forbidden");}
        else if(!(a.opt(key) instanceof String)||!pass.matches("[\\x20-\\x7e]{8,63}"))throw new IllegalArgumentException(key+" must be 8-63 printable characters");
        return pass;
    }
    private JSONObject crackInput(JSONObject a)throws Exception {        JSONObject receipt=load(a.getString("capture_id")),source=receipt.optJSONObject("result");
        if(source==null||!Arrays.asList("completed","partial","cancelled","interrupted","failed").contains(receipt.optString("state")))throw new IllegalArgumentException("capture_not_ready");
        if(receipt.optString("tool").equals("benchmark.wpa")&&source.optBoolean("synthetic")&&source.optBoolean("known_answers_passed")){
            // Closed, reproducible offline acceptance fixture; never caller-provided paths.
            java.io.File cap=new java.io.File(CrackBenchmark.FIX+"wpa.cap");
            if(!CrackStore.hash(cap).equals("67fc2df304b06b92f8d7455574ee5b9fd478ecf408d29dd7dc789a865ea55e57"))throw new IllegalStateException("fixture_hash_mismatch");
            source=new JSONObject().put("handshake_detected",true).put("restored",true).put("synthetic",true)
                .put("target",new JSONObject().put("ssid","LambdaBenchmark").put("bssid","02:11:22:33:44:55"))
                .put("pcap_base64",android.util.Base64.encodeToString(java.nio.file.Files.readAllBytes(cap.toPath()),android.util.Base64.NO_WRAP));
        }else if(!receipt.optString("tool").equals("radio.capture")||!receipt.getJSONObject("args").optBoolean("authorized"))throw new IllegalArgumentException("invalid_capture_reference");
        if(!source.optBoolean("handshake_detected")||!source.optBoolean("restored"))throw new IllegalArgumentException("capture_not_ready");
        JSONObject minimal=new JSONObject();for(String key:new String[]{"target","pcap_base64","handshake_detected","restored","synthetic"})if(source.has(key))minimal.put(key,source.get(key));
        return new JSONObject().put("source",minimal).put("dictionary",CrackStore.selected(context,a.getString("dictionary_id"))).put("engine",a.optString("engine","auto"));
    }
    synchronized JSONObject load(String id)throws Exception {Job live=running.get(id);if(live!=null){JSONObject copy=new JSONObject(live.record.toString());JSONObject progress=live.progress;if(progress!=null)copy.put("progress",progress);return copy;}JSONObject r=optionalLoad(id);if(r==null)throw new IllegalArgumentException("job_not_found");return r;}
    private JSONObject optionalLoad(String id)throws Exception {
        try(Cursor row=db.query("jobs",new String[]{"record"},"id=?",new String[]{id},null,null,null)) {return row.moveToFirst()?new JSONObject(row.getString(0)):null;}
    }
    private synchronized void save(JSONObject r)throws Exception {
        ContentValues v=new ContentValues();v.put("id",r.getString("id"));v.put("tool",r.getString("tool"));v.put("state",r.getString("state"));v.put("record",r.toString());v.put("created",r.getLong("created_ms"));
        db.insertWithOnConflict("jobs",null,v,SQLiteDatabase.CONFLICT_REPLACE);
    }
    synchronized void captureCheckpoint(Job job,JSONObject checkpoint)throws Exception {
        if(!job.tool().equals("radio.capture")||!job.args().optBoolean("authorized")||!checkpoint.optBoolean("restored")||!checkpoint.optBoolean("handshake_detected")
                ||checkpoint.optString("pcap_base64").length()>160000||checkpoint.optString("pcap_base64").isEmpty())throw new IllegalArgumentException("invalid_capture_checkpoint");
        if(!job.args().getString("bssid").equalsIgnoreCase(checkpoint.getJSONObject("target").getString("bssid")))throw new IllegalArgumentException("checkpoint_target_mismatch");
        job.record.put("result",new JSONObject(checkpoint.toString())).put("capture_checkpoint_ms",System.currentTimeMillis());save(job.record);
    }
    synchronized JSONObject snapshot(JSONObject args,String... tools)throws Exception {
        JSONObject r=load(id(args,"snapshot_id"));
        if(!Arrays.asList(tools).contains(r.getString("tool"))||!r.has("result")||!Arrays.asList("completed","partial").contains(r.getString("state")))throw new IllegalArgumentException("invalid_snapshot");
        return r;
    }
    private void execute(Job job) {
        PowerManager.WakeLock lock=context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Lambda:Audit");
        long start=SystemClock.elapsedRealtime();
        try {
            job.check();
            // radio.ap/radio.enhancer have no fixed duration: hold the CPU awake until they end.
            if(job.tool().equals("radio.ap")||job.tool().equals("radio.enhancer"))lock.acquire();
            else lock.acquire(job.tool().equals("crack.wpa")?3690000:job.tool().equals("wps.oneshot")?660000:job.tool().equals("bluetooth.spam")||job.tool().equals("bluetooth.flood")?1800000:job.tool().equals("bluetooth.audit_target")?180000:job.tool().equals("bluetooth.sdp")?120000:job.tool().equals("bluetooth.write_probe")?120000:job.tool().equals("bluetooth.badble")?180000:job.tool().equals("bluetooth.scan_all")?120000:job.tool().startsWith("system.")?3600000:job.tool().startsWith("radio.")||job.tool().equals("benchmark.wpa")?390000:65000);
            synchronized(this){job.record.put("state","running").put("started_ms",System.currentTimeMillis());save(job.record);}
            CoreService.update();
            boolean maintenance=job.tool().equals("wps.oneshot")||job.tool().startsWith("radio.")||job.tool().equals("system.cooling")||job.tool().equals("system.heater")||job.tool().equals("system.desktop")||job.tool().equals("system.adb_secure")||job.tool().equals("benchmark.wpa")||job.tool().equals("crack.wpa")||job.tool().equals("wifi.connect_verified")||job.tool().equals("bluetooth.spam")||job.tool().equals("bluetooth.flood")||job.tool().equals("bluetooth.sdp");
            JSONObject result=job.tool().equals("bluetooth.spam")||job.tool().equals("bluetooth.flood")?new BleSpamJob(this,job).run():job.tool().equals("bluetooth.badble")?new BadBleJob(this,job).run():maintenance?RadioBridge.run(job):new AuditTools(this,job).run();
            if(!maintenance)job.check();
            if(result.toString().length()>350000)throw new IllegalStateException("result_too_large");
            synchronized(this){job.record.put("result",result).put("state",job.cancelled?"cancelled":result.optBoolean("partial")?"partial":"completed");updateDesktopLocked(job);}
        } catch(CancellationException e) {try{ synchronized(this){job.record.put("state","cancelled");}}catch(Exception ignored){} }
        catch(Exception e) {try{ synchronized(this){String message=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();job.record.put("state",job.cancelled&&!message.contains("restore_failed")?"cancelled":e instanceof SecurityException?"permission_denied":"failed").put("error",message);}}catch(Exception ignored){} }
        finally {
            if(lock.isHeld())lock.release();
            synchronized(this){try {if(job.progress!=null)job.record.put("progress",job.progress);job.record.put("finished_ms",System.currentTimeMillis()).put("duration_ms",SystemClock.elapsedRealtime()-start);updateDesktopLocked(job);save(job.record);
            }catch(Exception e){android.util.Log.e("LambdaCore","Persist job failed",e);}}
            running.remove(job.id());CoreService.update();
        }
    }
    /** Called with this monitor held, next to the job state, so a get/status
     *  can never observe the job and the desktop state split. */
    private void updateDesktopLocked(Job job){
        if(!job.tool().equals("system.desktop"))return;
        JSONObject result=job.record.optJSONObject("result");
        if(result==null)return;
        boolean running=result.optBoolean("running")||result.optInt("running",0)==1;
        if(running)desktop=result;
        else if("stop".equals(job.args().optString("action")))desktop=null;
        saveDesktop();
    }
    /** Cheap port probe used by the notification when no viewer is polling. */
    synchronized boolean probeDesktop(){
        if(desktop!=null&&!desktopCheck()){desktop=null;desktopMisses=0;saveDesktop();return true;}
        return false;
    }
    /** Host label shown on the phone; also the allowlist key. Rejects control
     *  characters and shell punctuation before it reaches a notification. */
    static String hostName(String raw){
        String value=raw==null?"":raw.trim();
        if(value.isEmpty()||value.length()>64)throw new IllegalArgumentException("invalid_host");
        if(!value.matches("[\\p{L}0-9 ._()\\[\\]-]+"))throw new IllegalArgumentException("invalid_host");
        return value;
    }
    private boolean isTrusted(String host){synchronized(trustedHosts){return trustedHosts.contains(host);}}
    private boolean forgetTrusted(String host){synchronized(trustedHosts){boolean removed=trustedHosts.remove(host);saveTrustedLocked();return removed;}}
    /** Called by CoreService from a notification action. Runs on the service
     *  main thread: touches only concurrent maps and the trusted-set lock. */
    void decideWebCli(String request,String state){
        if(webCliStates.containsKey(request))webCliStates.put(request,state);
    }
    boolean isWebCliRequestPending(String request){
        return request!=null&&"pending".equals(webCliStates.get(request));
    }
    void decideConnect(String host,String state){
        if(!Arrays.asList("allowed","denied","trusted").contains(state))return;
        if("trusted".equals(state)){
            synchronized(trustedHosts){trustedHosts.add(host);saveTrustedLocked();}
            connectStates.put(host,"trusted");
        }else connectStates.put(host,state);
        connectSince.put(host,System.currentTimeMillis());
    }
    private void saveTrustedLocked(){
        JSONArray array=new JSONArray();
        for(String host:trustedHosts)array.put(host);
        context.getSharedPreferences("core",Context.MODE_PRIVATE).edit().putString("trusted_hosts",array.toString()).apply();
    }
    void cancelAll(){for(Job j:running.values())j.cancelled=true;}
    void cancelJob(String id){
        if("lex.desktop".equals(id)){
            // The desktop is not an occupying job; stopping is a normal typed job.
            try{rpc("submit",new JSONObject().put("tool","system.desktop")
                .put("args",new JSONObject().put("action","stop"))
                .put("request_id",UUID.randomUUID().toString()),android.os.Process.myUid());}catch(Exception ignored){}
            return;
        }
        Job job=running.get(id);if(job!=null){job.cancelled=true;synchronized(this){try{job.record.put("cancel_requested",true);save(job.record);}catch(Exception ignored){}}}
    }
    /** Most relevant live job for the resident notification (radio first). */
    synchronized JSONObject activeJob()throws Exception {
        Job chosen=null;
        for(Job j:running.values())if(chosen==null||(j.tool().startsWith("radio.")&&!chosen.tool().startsWith("radio.")))chosen=j;
        if(chosen==null){
            if(desktop!=null)return new JSONObject().put("id","lex.desktop").put("tool","system.desktop")
                .put("label","LEX").put("detail","escritorio").put("count",1);
            return null;
        }
        JSONObject args=chosen.args();if(args==null)args=new JSONObject();
        String tool=chosen.tool(),detail="";
        if(tool.equals("radio.ap"))detail=args.optString("ssid","");
        else if(tool.equals("radio.enhancer"))detail=args.optString("ap_ssid","LambdaEnhanced");
        else if(tool.equals("radio.capture")||tool.equals("radio.deauth"))detail=args.optString("bssid","");
        else if(tool.startsWith("radio.scan")||tool.equals("wifi.scan")||tool.equals("wifi.cached"))detail=args.optString("adapter","");
        else if(tool.equals("wps.oneshot"))detail=args.optString("ssid",args.optString("bssid",""));
        else if(tool.equals("bluetooth.scan_all"))detail=t("BLE + Classic","BLE + Classic");
        else if(tool.equals("bluetooth.badble_connect"))detail=args.optString("address","");
        else if(tool.equals("bluetooth.badble"))detail=args.optString("name","LambdaBLE")+" · "+args.optString("address","");
        else if(tool.equals("bluetooth.audit_target")||tool.equals("bluetooth.sdp")||tool.equals("bluetooth.write_probe"))detail=args.optString("address","");
        else if(tool.equals("bluetooth.flood"))detail=args.optString("device_name","LambdaFlood")+" · "+args.optInt("flood_sets",8)+t(" conjuntos"," sets");
        else if(tool.equals("bluetooth.spam")){
            JSONArray list=args.optJSONArray("profiles");
            boolean flood=list!=null&&list.toString().contains("name_flood");
            if(flood)detail=args.optString("device_name","LambdaFlood")+" · "+args.optInt("flood_sets",8)+t(" conjuntos"," sets");
            else{int profiles=list==null?0:list.length();detail=t(profiles==1?"1 perfil":profiles+" perfiles",profiles==1?"1 profile":profiles+" profiles");}
        }
        else if(tool.equals("system.cooling"))detail=args.optString("mode","smart")+" · "+args.optInt("target_c",42)+"°C";
        else if(tool.equals("system.heater"))detail="target "+args.optInt("target_c",65)+"°C";
        else if(tool.equals("system.desktop"))detail=args.optString("action","").equals("stop")?"deteniendo":"escritorio";
        String label=labelFor(tool);
        if(tool.equals("bluetooth.flood")||(tool.equals("bluetooth.spam")&&args.optJSONArray("profiles")!=null&&args.optJSONArray("profiles").toString().contains("name_flood")))label="Bluetooth Flood";
        return new JSONObject().put("id",chosen.id()).put("tool",tool).put("label",label).put("detail",detail).put("count",running.size());
    }
    private static String labelFor(String tool){
        if(tool.equals("radio.ap"))return "AP";
        if(tool.equals("radio.enhancer"))return "WiFi enhancer";
        if(tool.equals("radio.capture"))return "Captura";
        if(tool.equals("radio.deauth"))return "Deauth";
        if(tool.startsWith("radio.scan")||tool.equals("wifi.scan")||tool.equals("wifi.cached"))return "Escaneo";
        if(tool.equals("bluetooth.scan_all"))return "Bluetooth scan";
        if(tool.equals("bluetooth.audit_target"))return "Bluetooth quick scan";
        if(tool.equals("bluetooth.sdp"))return "Bluetooth SDP";
        if(tool.equals("bluetooth.write_probe"))return "Bluetooth write probe";
        if(tool.equals("bluetooth.badble_status"))return "Bluetooth BadBLE hosts";
        if(tool.equals("bluetooth.badble_connect"))return "Bluetooth BadBLE connect";
        if(tool.equals("bluetooth.badble_disconnect"))return "Bluetooth BadBLE disconnect";
        if(tool.equals("bluetooth.badble"))return "Bluetooth BadBLE";
        if(tool.equals("bluetooth.ble_scan"))return "Bluetooth LE";
        if(tool.equals("bluetooth.classic_scan"))return "Bluetooth Classic";
        if(tool.equals("wps.oneshot"))return "WPS";
        if(tool.equals("crack.wpa"))return "Cracking";
        if(tool.equals("benchmark.wpa"))return "Benchmark";
        if(tool.equals("system.cooling"))return "Cooling";
        if(tool.equals("system.heater"))return "Heater";
        if(tool.equals("system.desktop"))return "LEX";
        if(tool.equals("bluetooth.spam"))return "Bluetooth spam";
        if(tool.equals("bluetooth.flood"))return "Bluetooth Flood";
        return tool;
    }
    private String t(String es,String en){
        return context.getSharedPreferences("appearance",Context.MODE_PRIVATE).getBoolean("english",Locale.getDefault().getLanguage().equals("en"))?en:es;
    }
    static final class Job {
        final JSONObject record;volatile boolean cancelled;volatile JSONObject progress;
        JSONObject workerInput;
        Job(JSONObject r){record=r;}
        String id(){return record.optString("id");}String tool(){return record.optString("tool");}JSONObject args(){return record.optJSONObject("args");}
        void check(){if(cancelled)throw new CancellationException();}
        void pause(long ms)throws InterruptedException {long end=SystemClock.elapsedRealtime()+ms;while(SystemClock.elapsedRealtime()<end){check();Thread.sleep(Math.min(100,Math.max(1,end-SystemClock.elapsedRealtime())));}}
    }
}
