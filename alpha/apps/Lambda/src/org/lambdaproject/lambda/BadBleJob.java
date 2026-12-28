/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** Core bridge for BadBLE: the same HID engine as the Operator page, with a
 *  paired host and a foreground CoreService. Args are validated by CoreEngine. */
final class BadBleJob {
    private final CoreEngine core;
    private final CoreEngine.Job job;
    BadBleJob(CoreEngine core,CoreEngine.Job job){this.core=core;this.job=job;}

    JSONObject run()throws Exception {
        JSONObject a=job.args();
        String address=a.getString("address"),payload=a.getString("payload");
        int delay=a.optInt("delay_ms",18);
        String name=a.optString("name","LambdaBLE");
        BluetoothManager manager=core.context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null)throw new IllegalStateException("bluetooth_unavailable");
        if(!adapter.isEnabled())throw new IllegalStateException("bluetooth_off");
        BluetoothDevice target=adapter.getRemoteDevice(address);
        if(target.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IllegalStateException("host_not_paired");
        String previous=null;boolean renamed=false;
        try{previous=adapter.getName();if(name!=null&&!name.isEmpty()&&!name.equals(previous)){renamed=adapter.setName(name);}}catch(Exception ignored){}
        CountDownLatch finished=new CountDownLatch(1);AtomicReference<String> outcome=new AtomicReference<>("completed");
        BadBle engine=new BadBle(core.context,new BadBle.Listener(){
            @Override public void onBadBleStatus(String status){publish(status);}
            @Override public void onBadBleLog(String line){publish(line);}
            @Override public void onBadBleFinished(String result){outcome.set(result);finished.countDown();}
        });
        engine.setKeyDelay(delay);
        try{
            publish("Preparando teclado HID…");
            if(!engine.start())throw new IllegalStateException("hid_start_failed");
            long deadline=SystemClock.elapsedRealtime()+10000;
            while(!engine.isRegistered()){
                job.check();
                if(SystemClock.elapsedRealtime()>deadline)throw new IllegalStateException("hid_registration_timeout: foreground required");
                job.pause(100);
            }
            publish("Conectando con "+address);
            engine.connect(target,payload);
            long connectDeadline=SystemClock.elapsedRealtime()+15000;
            while(!engine.isConnected()&&finished.getCount()>0){
                job.check();
                if(SystemClock.elapsedRealtime()>connectDeadline)throw new IllegalStateException("host_connection_timeout");
                job.pause(150);
            }
            long runDeadline=SystemClock.elapsedRealtime()+130000;
            while(finished.getCount()>0){
                job.check();
                if(SystemClock.elapsedRealtime()>runDeadline){engine.cancel();throw new IllegalStateException("badble_timeout");}
                job.pause(200);
            }
            return new JSONObject().put("outcome",outcome.get()).put("address",address).put("name",name)
                .put("delay_ms",delay).put("characters",payload.length())
                .put("summary","BadBLE "+outcome.get()+" · "+payload.length()+" caracteres")
                .put("scope","HID keystrokes sent to a paired, user-selected host through the public BluetoothHidDevice API. No pairing was created by the job.");
        }finally{
            engine.close();
            if(renamed&&previous!=null)try{adapter.setName(previous);}catch(Exception ignored){}
        }
    }
    private void publish(String text){
        try{job.progress=new JSONObject().put("phase","badble").put("status",text).put("seconds",job.record.optLong("duration_ms",0)/1000);}catch(Exception ignored){}
    }
}
