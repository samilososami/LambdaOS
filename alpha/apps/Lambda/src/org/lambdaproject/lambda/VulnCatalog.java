/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.Map;

/** Maps deterministic audit findings to human-readable security surfaces.
 *  A surface is an observation with evidence and safe follow-up actions;
 *  it is not a claim that the device is exploitable. */
final class VulnCatalog {
    private VulnCatalog(){}
    static JSONArray fromFindings(JSONArray findings)throws Exception {
        Map<String,JSONObject> out=new LinkedHashMap<>();
        for(int i=0;i<findings.length();i++){
            JSONObject f=findings.getJSONObject(i);String code=f.optString("code");
            String id=null,name=null,severity=null,what=null;JSONArray actions=new JSONArray();
            switch(code){
                case "gatt_read_without_auth":
                    id="gatt_read_exposure";name="Datos GATT sin autenticación";severity="medium";
                    what="El dispositivo deja leer datos sin emparejar. No es un exploit por sí solo, pero cualquiera cerca puede consultar esas características.";break;
                case "gatt_writable_characteristic":
                    id="gatt_write_surface";name="Controles GATT sin autenticación";severity="medium";
                    what="Anuncia características escribibles sin autenticación. Si controlan una función, podrían modificarla; no se ha escrito nada.";actions.put("write_probe");break;
                case "firmware_update_service":
                    id="firmware_update_surface";name="Actualización de firmware expuesta";severity="high";
                    what="Anuncia un canal de actualización TI OAD/Nordic DFU. Si acepta escritura sin auth, podría permitir cambiar el firmware; no se ha probado.";break;
                case "classic_profile_exposed":
                    id="classic_profile_surface";name="Perfil Classic anunciado";severity="review";
                    what="Anuncia un perfil Bluetooth Classic. Su presencia no demuestra que el servicio sea accesible ni débil.";actions.put("sdp_bluez");break;
                case "hfp_profile_exposed":
                    id="hfp_surface";name="Perfil de manos libres (HFP)";severity="review";
                    what="Anuncia HFP. Bruce lo marcaría para probar HFP/CVE-2025-36911, pero aquí solo se detecta la superficie; no se ejecuta el exploit.";actions.put("sdp_bluez");break;
                case "hid_profile_exposed":
                    id="hid_surface";name="Teclado/ratón HID Classic";severity="review";
                    what="Anuncia HID Classic. La inyección de teclas requiere emparejamiento y una prueba activa que no se ha ejecutado.";actions.put("sdp_bluez");break;
                case "opp_profile_exposed":
                    id="opp_surface";name="Intercambio de archivos (OPP)";severity="review";
                    what="Anuncia OPP. Bluesnarfing/BlueBugging son ataques clásicos sobre servicios de intercambio; su presencia no prueba que sean accesibles.";actions.put("sdp_bluez");break;
                case "pbap_profile_exposed":
                    id="pbap_surface";name="Acceso a contactos (PBAP)";severity="review";
                    what="Anuncia PBAP. La extracción de contactos requiere una prueba activa y autorización; no se ha intentado.";actions.put("sdp_bluez");break;
                case "map_profile_exposed":
                    id="map_surface";name="Acceso a mensajes (MAP)";severity="review";
                    what="Anuncia MAP. La extracción de mensajes requiere una prueba activa y autorización; no se ha intentado.";actions.put("sdp_bluez");break;
                case "pairing_possible":
                    id="pairing_risk";name="Posible emparejamiento inducido";severity="low";
                    what="Android pudo reintentar una lectura protegida con autenticación. Revisa el estado de vínculo antes de interpretar el resultado.";break;
                case "gatt_read_protected":
                    id="protected_gatt";name="GATT protegido";severity="info";
                    what="Las lecturas fueron rechazadas por autenticación, cifrado o autorización. Es la respuesta esperada en un servicio protegido.";break;
                case "fast_pair_model":
                    id="fast_pair_identity";name="Fast Pair visible";severity="info";
                    what="El dispositivo anuncia Fast Pair. WhisperPair (CVE-2025-36911) afecta al accesorio que no comprueba el modo de emparejamiento; desde el móvil central no se puede confirmar.";break;
                default:continue;
            }
            JSONObject v=out.get(id);
            if(v==null){v=new JSONObject().put("id",id).put("name",name).put("severity",severity).put("what",what).put("count",0).put("evidence",new JSONArray()).put("actions",actions);out.put(id,v);}
            v.put("count",v.getInt("count")+1);
            if(f.optString("subject").length()>0)v.getJSONArray("evidence").put(f.optString("subject"));
            JSONArray existing=v.getJSONArray("actions");
            for(int j=0;j<actions.length();j++){String a=actions.getString(j);boolean has=false;for(int k=0;k<existing.length();k++)if(existing.getString(k).equals(a))has=true;if(!has)existing.put(a);}
        }
        return new JSONArray(out.values());
    }
}
