/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.content.Context;
import android.nfc.Tag;
import android.nfc.tech.MifareClassic;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Read-only dump of a Mifare Classic card using the bundled dictionary. */
final class MifareDump {
    interface Listener {
        void onCard(String cardType, int sectors);
        void onProgress(int sector, int type, int keyIndex, int keyCount);
        void onPaused(String reason);
        void onDone();
        void onWrongCard();
        void onNotMifare();
    }

    private final List<byte[]> keys;
    private final Listener listener;
    private byte[] uid;
    private String cardType;
    private int sectors;
    private byte[][] data;
    private String[] sectorKey;
    private int nextSector, nextType, nextKey;
    private String paused = "";
    private volatile boolean running, cancelled, done;
    private Thread thread;

    MifareDump(Context context, Listener listener) {
        this.listener = listener;
        this.keys = loadKeys(context);
    }

    boolean hasSession() { return uid != null; }
    boolean isRunning() { return running; }
    boolean isDone() { return done; }
    String paused() { return paused; }
    byte[] uid() { return uid == null ? null : uid.clone(); }
    String cardType() { return cardType; }
    int sectors() { return sectors; }
    byte[][] data() { return data; }
    String sectorKey(int sector) { return sectorKey == null || sector >= sectorKey.length ? null : sectorKey[sector]; }

    void reset() {
        stop();
        uid = null;
        cardType = null;
        sectors = 0;
        data = null;
        sectorKey = null;
        nextSector = nextType = nextKey = 0;
        paused = "";
        done = false;
    }

    void stop() {
        cancelled = true;
        Thread worker = thread;
        if (worker != null) worker.interrupt();
    }

    void accept(Tag tag) {
        if (tag == null) return;
        if (uid != null && !Arrays.equals(uid, tag.getId())) {
            listener.onWrongCard();
            return;
        }
        if (done || running) return;
        MifareClassic mifare;
        try {
            mifare = MifareClassic.get(tag);
        } catch (Exception e) {
            listener.onNotMifare();
            return;
        }
        if (mifare == null) {
            listener.onNotMifare();
            return;
        }
        boolean fresh = uid == null;
        if (fresh) {
            int count;
            try {
                count = mifare.getSectorCount();
            } catch (Exception e) {
                listener.onNotMifare();
                return;
            }
            uid = tag.getId().clone();
            sectors = count;
            data = new byte[sectors * 4][];
            sectorKey = new String[sectors];
            cardType = describe(mifare);
            nextSector = nextType = nextKey = 0;
            done = false;
            listener.onCard(cardType, sectors);
        }
        cancelled = false;
        paused = "";
        running = true;
        thread = new Thread(() -> read(tag), "mifare-dump");
        thread.start();
    }

    private void read(Tag tag) {
        MifareClassic mifare = null;
        try {
            mifare = MifareClassic.get(tag);
            if (mifare == null) {
                listener.onNotMifare();
                return;
            }
            mifare.connect();
            for (int sector = nextSector; sector < sectors; sector++) {
                for (int type = sector == nextSector ? nextType : 0; type < 2; type++) {
                    if (sectorKey[sector] != null) continue;
                    int start = sector == nextSector && type == nextType ? nextKey : 0;
                    for (int keyIndex = start; keyIndex < keys.size(); keyIndex++) {
                        if (cancelled) return;
                        nextSector = sector;
                        nextType = type;
                        nextKey = keyIndex;
                        if (keyIndex == 0 || keyIndex % 5 == 0 || keyIndex == keys.size() - 1) {
                            listener.onProgress(sector, type, keyIndex, keys.size());
                        }
                        boolean ok;
                        try {
                            ok = type == 0
                                    ? mifare.authenticateSectorWithKeyA(sector, keys.get(keyIndex))
                                    : mifare.authenticateSectorWithKeyB(sector, keys.get(keyIndex));
                        } catch (Exception lost) {
                            paused = "tag_lost";
                            listener.onPaused(paused);
                            return;
                        }
                        if (!ok) continue;
                        sectorKey[sector] = hex(keys.get(keyIndex));
                        int first = sector * 4;
                        for (int block = first; block < first + 4 && block < data.length; block++) {
                            try {
                                data[block] = mifare.readBlock(block);
                            } catch (Exception ignored) {}
                        }
                        break;
                    }
                    nextKey = 0;
                }
                nextSector = sector + 1;
                nextType = 0;
                nextKey = 0;
            }
            done = true;
            running = false;
            listener.onDone();
        } catch (Exception e) {
            Log.w("MifareDump", "read failed", e);
            paused = "connect_failed";
            listener.onPaused(paused);
        } finally {
            if (mifare != null) {
                try { mifare.close(); } catch (Exception ignored) {}
            }
            running = false;
        }
    }

    private static String describe(MifareClassic mifare) {
        String size;
        switch (mifare.getSize()) {
            case MifareClassic.SIZE_MINI: size = "Mini"; break;
            case MifareClassic.SIZE_1K: size = "1K"; break;
            case MifareClassic.SIZE_2K: size = "2K"; break;
            case MifareClassic.SIZE_4K: size = "4K"; break;
            default: size = mifare.getSize() + " bytes"; break;
        }
        return "Mifare Classic " + size;
    }

    private static List<byte[]> loadKeys(Context context) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getResources().openRawResource(R.raw.mifare_keys), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (!line.matches("[0-9A-Fa-f]{12}")) continue;
                seen.add(line.toUpperCase(Locale.ROOT));
                if (seen.size() >= 101) break;
            }
        } catch (Exception ignored) {}
        ArrayList<byte[]> out = new ArrayList<>();
        for (String key : seen) {
            byte[] bytes = new byte[6];
            for (int i = 0; i < 6; i++) {
                bytes[i] = (byte) Integer.parseInt(key.substring(i * 2, i * 2 + 2), 16);
            }
            out.add(bytes);
        }
        return out;
    }

    static String hex(byte[] data) {
        if (data == null) return "?";
        StringBuilder b = new StringBuilder();
        for (byte value : data) {
            if (b.length() > 0) b.append(' ');
            b.append(String.format(Locale.ROOT, "%02X", value & 0xff));
        }
        return b.toString();
    }
}
