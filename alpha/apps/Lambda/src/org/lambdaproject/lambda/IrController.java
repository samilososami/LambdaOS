/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.content.Context;
import android.hardware.ConsumerIrManager;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.util.Locale;
import java.util.Map;

/** Internal ConsumerIrManager transport plus USB accessory detection.
 *  USB IR protocol support is intentionally explicit: a serial endpoint alone
 *  does not identify how an adapter encodes IR frames. */
final class IrController {
    private final Context context;
    private ConsumerIrManager consumerIr;
    private boolean internal;
    private String internalLabel = "Sin infrarrojo interno";
    private String externalLabel = "Sin infrarrojo externo conectado";
    private String externalDetail = "";
    private String externalName = "";
    private int externalCount;
    private UsbDevice externalDevice;
    private UsbManager usbManager;

    IrController(Context context){this.context=context;refresh();}

    void refresh(){
        consumerIr=context.getSystemService(ConsumerIrManager.class);
        internal=consumerIr!=null&&consumerIr.hasIrEmitter();
        internalLabel=internal?"Infrarrojo interno disponible":"Sin infrarrojo interno";
        usbManager=context.getSystemService(UsbManager.class);
        UsbManager manager=usbManager;
        externalCount=0;externalName="";externalDetail="";externalDevice=null;
        if(manager!=null){
            Map<String,UsbDevice> devices=manager.getDeviceList();
            for(UsbDevice device:devices.values()){
                externalCount++;
                if(UsbIrTransport.isTiqiaa(device))externalDevice=device;
                if(externalName.isEmpty())externalName=(device.getManufacturerName()==null?"":device.getManufacturerName()+" ")+(device.getProductName()==null?device.getDeviceName():device.getProductName());
                String vid=String.format(Locale.ROOT,"%04x:%04x",device.getVendorId(),device.getProductId());
                if(externalDetail.isEmpty())externalDetail=vid;
            }
        }
        if(externalCount==0)externalLabel="Sin infrarrojo externo conectado";
        else if(externalDevice!=null)externalLabel="Adaptador IR externo detectado · Tiqiaa Tview";
        else if(looksLikeIr(externalName))externalLabel="Adaptador IR externo detectado";
        else externalLabel=externalCount+" USB conectado"+(externalCount==1?"":"s")+" · IR pendiente";
        if(externalCount>0)externalDetail=(externalDevice!=null?"Tiqiaa Tview · ":"") + (externalName.isEmpty()?"USB":externalName)+(externalDetail.isEmpty()?"":" · "+externalDetail);
        if(externalDevice!=null)externalDetail += usbManager!=null&&usbManager.hasPermission(externalDevice)?" · permiso USB concedido":" · permiso USB pendiente";
    }

    private boolean looksLikeIr(String text){String n=text.toLowerCase(Locale.ROOT);return n.contains("infrared")||n.contains(" ir ")||n.contains("ir toy")||n.contains("ir remote")||n.contains("ir blaster");}
    boolean hasInternal(){return internal;}
    boolean hasExternal(){return externalCount>0;}
    boolean hasSupportedExternal(){return externalDevice!=null;}
    boolean externalNeedsPermission(){return externalDevice!=null&&usbManager!=null&&!usbManager.hasPermission(externalDevice);}
    void requestUsbPermission(Activity activity){
        if(externalDevice==null||usbManager==null)return;
        Intent intent=new Intent(UsbIrTransport.ACTION_PERMISSION).setPackage(activity.getPackageName());
        PendingIntent pi=PendingIntent.getBroadcast(activity,0,intent,
            PendingIntent.FLAG_UPDATE_CURRENT|(android.os.Build.VERSION.SDK_INT>=31?PendingIntent.FLAG_MUTABLE:0));
        usbManager.requestPermission(externalDevice,pi);
    }
    String internalLabel(){return internalLabel;}
    String externalLabel(){return externalLabel;}
    String externalDetail(){return externalDetail;}
    boolean canTransmit(){return internal||externalDevice!=null;}
    String transmit(int frequency,int[] pattern){
        if(pattern==null||pattern.length==0||pattern.length%2!=0)return "Patrón IR inválido.";
        if(internal&&consumerIr!=null){
            try{consumerIr.transmit(frequency,pattern);return null;}
            catch(Exception error){return "IR interno: "+(error.getMessage()==null?error.getClass().getSimpleName():error.getMessage());}
        }
        if(externalDevice!=null)return UsbIrTransport.transmit(usbManager,externalDevice,frequency,pattern);
        return "No hay emisor IR interno; conecta un adaptador externo compatible.";
    }
}
