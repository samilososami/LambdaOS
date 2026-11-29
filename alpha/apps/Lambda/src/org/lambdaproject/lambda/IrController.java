package org.lambdaproject.lambda;

import android.content.Context;
import android.hardware.ConsumerIrManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.util.HashMap;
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

    IrController(Context context){this.context=context;refresh();}

    void refresh(){
        consumerIr=context.getSystemService(ConsumerIrManager.class);
        internal=consumerIr!=null&&consumerIr.hasIrEmitter();
        internalLabel=internal?"Infrarrojo interno disponible":"Sin infrarrojo interno";
        UsbManager manager=context.getSystemService(UsbManager.class);
        externalCount=0;externalName="";externalDetail="";
        if(manager!=null){
            Map<String,UsbDevice> devices=manager.getDeviceList();
            for(UsbDevice device:devices.values()){
                externalCount++;
                if(externalName.isEmpty())externalName=(device.getManufacturerName()==null?"":device.getManufacturerName()+" ")+(device.getProductName()==null?device.getDeviceName():device.getProductName());
                String vid=String.format(Locale.ROOT,"%04x:%04x",device.getVendorId(),device.getProductId());
                if(externalDetail.isEmpty())externalDetail=vid;
            }
        }
        if(externalCount==0)externalLabel="Sin infrarrojo externo conectado";
        else if(looksLikeIr(externalName))externalLabel="Adaptador IR externo detectado";
        else externalLabel=externalCount+" USB conectado"+(externalCount==1?"":"s")+" · IR pendiente";
        if(externalCount>0)externalDetail=(externalName.isEmpty()?"USB":externalName)+(externalDetail.isEmpty()?"":" · "+externalDetail);
    }

    private boolean looksLikeIr(String text){String n=text.toLowerCase(Locale.ROOT);return n.contains("infrared")||n.contains(" ir ")||n.contains("ir toy")||n.contains("ir remote")||n.contains("ir blaster");}
    boolean hasInternal(){return internal;}
    boolean hasExternal(){return externalCount>0;}
    String internalLabel(){return internalLabel;}
    String externalLabel(){return externalLabel;}
    String externalDetail(){return externalDetail;}
    boolean canTransmit(){return internal;}
    String transmit(int frequency,int[] pattern){
        if(!internal||consumerIr==null)return "No hay emisor IR interno; conecta un adaptador externo compatible.";
        if(pattern==null||pattern.length==0||pattern.length%2!=0)return "Patrón IR inválido.";
        try{consumerIr.transmit(frequency,pattern);return null;}
        catch(Exception error){return "IR: "+(error.getMessage()==null?error.getClass().getSimpleName():error.getMessage());}
    }
}
