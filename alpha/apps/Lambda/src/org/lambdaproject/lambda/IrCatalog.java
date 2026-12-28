/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.content.Context;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Read-only IRDB subset packaged in res/raw/ir_codes.json (MIT). */
final class IrCatalog {
    private static JSONObject cached;
    static synchronized JSONObject load(Context context){
        if(cached!=null)return cached;
        try(InputStream in=context.getResources().openRawResource(R.raw.ir_codes);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int read;
            while((read=in.read(buffer))>=0&&out.size()<32_000_000)out.write(buffer,0,read);
            cached=new JSONObject(new String(out.toByteArray(),java.nio.charset.StandardCharsets.UTF_8));
        }catch(Exception error){cached=new JSONObject();}
        return cached;
    }
}
