/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Cross-process marker for the one active BadBLE HID connection.
 *  MainActivity and CoreService run in different processes; statics are not shared. */
final class BadBleState {
    private static final String FILE="badble_connection";

    private BadBleState(){}

    private static File file(Context c){return new File(c.getFilesDir(),FILE);}

    static synchronized void set(Context c,String owner,String address){
        try(FileOutputStream out=new FileOutputStream(file(c))){
            out.write((owner+"|"+address).getBytes(StandardCharsets.UTF_8));
        }catch(Exception ignored){}
    }

    static synchronized void clear(Context c,String owner){
        try{
            String value=address(c);
            File f=file(c);
            if(value!=null&&f.exists()){
                String content=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);
                if(content.startsWith(owner+"|"))f.delete();
            }
        }catch(Exception ignored){}
    }

    static synchronized String address(Context c){
        try{File f=file(c);if(!f.exists())return null;String value=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8).trim();
            int split=value.indexOf('|');return split>=0?value.substring(split+1):value;
        }catch(Exception ignored){return null;}
    }
}
