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

/** Read-only dictionary check of Mifare Classic sector keys (A and B). */
final class MifareDictionary {
    interface Listener {
        void onCard(byte[] uid, String cardType, int sectors);
        void onProgress(int sector, int type, int keyIndex, int keyCount);
        void onSlot(int sector, int type, int state, String key);
        void onPaused(String reason);
        void onDone();
        void onWrongCard(byte[] expected, byte[] found);
        void onNotMifare();
    }

    private final List<byte[]> keys;
    private final Listener listener;
    private byte[] uid;
    private String cardType;
    private int sectors;
    private int[][] state;
    private String[][] found;
    private int nextSector, nextType, nextKey;
    private volatile boolean running, cancelled, done;
    private volatile byte[] failedUid;
    private Thread thread;

    MifareDictionary(Context context, Listener listener) {
        this.listener = listener;
        this.keys = loadKeys(context);
    }

    int keyCount() { return keys.size(); }
    boolean hasSession() { return uid != null; }
    boolean isRunning() { return running; }
    boolean isDone() { return done; }
    byte[] uid() { return uid == null ? null : uid.clone(); }
    String cardType() { return cardType; }
    int sectors() { return sectors; }
    int slotState(int sector, int type) {
        return state == null || sector >= state.length ? 0 : state[sector][type];
    }
    String slotKey(int sector, int type) {
        return found == null || sector >= found.length ? null : found[sector][type];
    }

    void reset() {
        stop();
        uid = null;
        cardType = null;
        sectors = 0;
        state = null;
        found = null;
        nextSector = nextType = nextKey = 0;
        done = false;
        failedUid = null;
    }

    void retry() {
        failedUid = null;
        cancelled = false;
    }

    void stop() {
        cancelled = true;
        Thread worker = thread;
        if (worker != null) worker.interrupt();
    }

    void accept(Tag tag) {
        if (tag == null) return;
        if (uid != null && !Arrays.equals(uid, tag.getId())) {
            listener.onWrongCard(uid, tag.getId());
            return;
        }
        if (failedUid != null && Arrays.equals(failedUid, tag.getId())) return;
        if (done || running) return;
        MifareClassic mifare;
        try {
            mifare = MifareClassic.get(tag);
        } catch (Exception e) {
            Log.w("MifareDictionary", "MifareClassic.get failed", e);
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
                Log.w("MifareDictionary", "getSectorCount failed", e);
                listener.onNotMifare();
                return;
            }
            uid = tag.getId().clone();
            sectors = count;
            state = new int[sectors][2];
            found = new String[sectors][2];
            cardType = describe(mifare);
            nextSector = nextType = nextKey = 0;
            done = false;
        }
        cancelled = false;
        running = true;
        if (fresh) listener.onCard(uid, cardType, sectors);
        thread = new Thread(() -> scan(tag), "mifare-dict");
        thread.start();
    }

    private void scan(Tag tag) {
        MifareClassic mifare = null;
        try {
            mifare = MifareClassic.get(tag);
            if (mifare == null) {
                listener.onNotMifare();
                return;
            }
            try {
                mifare.connect();
            } catch (Exception e) {
                Log.w("MifareDictionary", "MifareClassic.connect failed", e);
                failedUid = uid;
                listener.onPaused("connect_failed");
                return;
            }
            for (int sector = nextSector; sector < sectors; sector++) {
                for (int type = sector == nextSector ? nextType : 0; type < 2; type++) {
                    if (state[sector][type] != 0) continue;
                    int start = sector == nextSector && type == nextType ? nextKey : 0;
                    boolean ok = false;
                    for (int keyIndex = start; keyIndex < keys.size(); keyIndex++) {
                        if (cancelled) return;
                        nextSector = sector;
                        nextType = type;
                        nextKey = keyIndex;
                        if (keyIndex == 0 || keyIndex % 5 == 0 || keyIndex == keys.size() - 1) {
                            listener.onProgress(sector, type, keyIndex, keys.size());
                        }
                        try {
                            ok = type == 0
                                    ? mifare.authenticateSectorWithKeyA(sector, keys.get(keyIndex))
                                    : mifare.authenticateSectorWithKeyB(sector, keys.get(keyIndex));
                        } catch (Exception lost) {
                            listener.onPaused("tag_lost");
                            return;
                        }
                        if (ok) {
                            state[sector][type] = 1;
                            found[sector][type] = hex(keys.get(keyIndex));
                            listener.onSlot(sector, type, 1, found[sector][type]);
                            break;
                        }
                    }
                    if (!ok) {
                        state[sector][type] = 2;
                        listener.onSlot(sector, type, 2, null);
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
            Log.w("MifareDictionary", "scan failed", e);
            listener.onPaused("tag_lost");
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
        switch (mifare.getType()) {
            case MifareClassic.TYPE_CLASSIC: return "Mifare Classic " + size;
            case MifareClassic.TYPE_PLUS: return "Mifare Plus " + size;
            case MifareClassic.TYPE_PRO: return "Mifare Pro " + size;
            default: return "Mifare Classic compatible " + size;
        }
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
        for (String hex : seen) {
            byte[] key = new byte[6];
            for (int i = 0; i < 6; i++) {
                key[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            out.add(key);
        }
        return out;
    }

    private static String hex(byte[] data) {
        StringBuilder b = new StringBuilder();
        for (byte value : data) {
            if (b.length() > 0) b.append(' ');
            b.append(String.format(Locale.ROOT, "%02X", value & 0xff));
        }
        return b.toString();
    }
}
