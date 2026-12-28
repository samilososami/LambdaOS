/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;

/** Long-lived HID connection held outside Core's single-thread executor.
 *  The Core job that starts it completes immediately; stop is a notification
 *  action or bluetooth.badble_disconnect. */
final class BadBleSession {
    private static BadBle engine;
    private static BluetoothDevice target;
    private static Context appContext;
    private static final int NOTIFICATION_ID=42;
    static final String DISCONNECT_ACTION="org.lambdaproject.lambda.BADBLE_DISCONNECT_UI";

    private BadBleSession(){}

    static synchronized void start(Context context,String address,String name)throws Exception {
        stop();
        BluetoothManager manager=context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null)throw new IllegalStateException("bluetooth_unavailable");
        if(!adapter.isEnabled())throw new IllegalStateException("bluetooth_off");
        BluetoothDevice device=adapter.getRemoteDevice(address);
        if(device.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IllegalStateException("host_not_paired");
        appContext=context.getApplicationContext();
        final BadBle local=new BadBle(appContext,new BadBle.Listener(){
            @Override public void onBadBleStatus(String status){}
            @Override public void onBadBleLog(String line){}
            @Override public void onBadBleFinished(String outcome){}
        });
        engine=local;target=device;
        if(!local.start())throw new IllegalStateException("hid_start_failed");
        new Thread(()->{
            try{
                for(int i=0;i<100&&!local.isRegistered();i++)Thread.sleep(100);
                if(local.isRegistered())local.connectHost(device);
                for(int i=0;i<100&&!local.isConnected(device);i++)Thread.sleep(100);
                if(local.isConnected(device)){BadBleState.set(appContext,"core",address);postNotification(address);}
            }catch(Exception ignored){}
        },"BadBleSession").start();
    }

    static synchronized void stop(){
        if(engine!=null){try{engine.close();}catch(Exception ignored){}}
        engine=null;target=null;
        if(appContext!=null)try{BadBleState.clear(appContext,"core");}catch(Exception ignored){}
        if(appContext!=null)try{appContext.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);}catch(Exception ignored){}
    }

    static synchronized boolean isActive(){return engine!=null;}
    static synchronized boolean isConnected(String address){return engine!=null&&target!=null&&address!=null&&target.getAddress().equalsIgnoreCase(address)&&engine.isConnected(target);}
    static synchronized String targetAddress(){return target==null?null:target.getAddress();}

    private static void postNotification(String address){
        try{
            Intent stop=new Intent(appContext,CoreService.class).setAction("badble_disconnect");
            PendingIntent pending=PendingIntent.getService(appContext,42,stop,
                    PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder builder=new Notification.Builder(appContext,"lambda-core")
                    .setSmallIcon(R.drawable.ic_core).setContentTitle("Lambda Core")
                    .setContentText("BadBLE conectado · "+address)
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(appContext,R.drawable.ic_core),"Desconectar",pending).build());
            appContext.getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,builder.build());
        }catch(Exception ignored){}
    }
}
