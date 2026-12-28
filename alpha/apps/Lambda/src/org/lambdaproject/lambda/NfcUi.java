/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.NfcManager;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.Ndef;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.nfc.tech.NfcF;
import android.nfc.tech.NfcV;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/** NFC tab: card detection and read-only metadata. No sector authentication or writes. */
final class NfcUi {
    private final MainActivity a;
    private final NfcAdapter adapter;
    private final MifareDictionary dictionary;
    private final MifareDump dump;
    private final EmvReader emv;
    private final MifareWriter writer;
    private final NfcAdapter.ReaderCallback callback = this::onTag;
    private volatile String screen = "landing";
    private String error = "";
    private Tag tag;
    private boolean readerEnabled;
    private byte[] dictWrong;
    private boolean dictArmed;
    private String dictPaused = "";
    private String dictProgressText = "";
    private TextView dictStatus;
    private TextView dictProgress;
    private TextView[][] dictRows;
    private static final int GREEN = 0xff7BC08A;
    private static final int RED = 0xffD98787;
    private boolean dumpArmed;
    private String dumpPaused = "";
    private String dumpProgressText = "";
    private TextView dumpStatus;
    private TextView dumpProgress;
    private String emvText = "";
    private String emvError = "";
    private boolean writeArmed;
    private String writeResult = "";

    NfcUi(MainActivity activity) {
        a = activity;
        NfcManager manager = (NfcManager) a.getSystemService(Context.NFC_SERVICE);
        adapter = manager == null ? null : manager.getDefaultAdapter();
        dictionary = new MifareDictionary(a, new MifareDictionary.Listener() {
            @Override public void onCard(byte[] uid, String cardType, int sectors) {
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    dictWrong = null;
                    dictPaused = "";
                    dictArmed = true;
                    if ("dict".equals(screen)) a.render();
                });
            }
            @Override public void onProgress(int sector, int type, int keyIndex, int keyCount) {
                a.runOnUiThread(() -> {
                    dictProgressText = String.format(Locale.ROOT, "Sector %02d · %s · clave %d/%d",
                            sector, type == 0 ? "A" : "B", keyIndex + 1, keyCount);
                    if (dictProgress != null) dictProgress.setText(dictProgressText);
                    if (!dictPaused.isEmpty()) {
                        dictPaused = "";
                        if (dictStatus != null) dictStatus.setText(statusText());
                    }
                });
            }
            @Override public void onSlot(int sector, int type, int state, String key) {
                a.runOnUiThread(() -> updateDictSlot(sector, type));
            }
            @Override public void onPaused(String reason) {
                a.runOnUiThread(() -> {
                    if ("tag_lost".equals(reason)) {
                        dictPaused = a.tr("Tarjeta retirada. Progreso guardado; vuelve a acercar la misma tarjeta.",
                                "Card removed. Progress saved; present the same card again.");
                    } else if ("connect_failed".equals(reason)) {
                        dictPaused = a.tr("La tarjeta se detecta, pero este ROM no puede activar la interfaz MIFARE. Reintentar no cambiará el resultado hasta corregir el HAL/stack NFC.",
                                "The card is detected, but this ROM cannot activate the MIFARE interface. Retrying will not help until the NFC HAL/stack is fixed.");
                        dictArmed = false;
                        stopReader();
                    } else {
                        dictPaused = a.tr("Comprobación detenida.", "Check stopped.");
                    }
                    if ("dict".equals(screen)) a.render();
                });
            }
            @Override public void onDone() {
                a.runOnUiThread(() -> {
                    dictPaused = "";
                    dictProgressText = "";
                    dictArmed = false;
                    stopReader();
                    if ("dict".equals(screen)) a.render();
                });
            }
            @Override public void onWrongCard(byte[] expected, byte[] found) {
                a.runOnUiThread(() -> {
                    dictWrong = found;
                    if ("dict".equals(screen)) a.render();
                });
            }
            @Override public void onNotMifare() {
                a.runOnUiThread(() -> {
                    dictPaused = a.tr("Esta tarjeta no es Mifare Classic.", "This card is not Mifare Classic.");
                    dictArmed = false;
                    stopReader();
                    if ("dict".equals(screen)) a.render();
                });
            }
        });
        dump = new MifareDump(a, new MifareDump.Listener() {
            @Override public void onCard(String cardType, int sectors) {
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    dumpPaused = "";
                    dumpArmed = true;
                    if ("read".equals(screen)) a.render();
                });
            }
            @Override public void onProgress(int sector, int type, int keyIndex, int keyCount) {
                a.runOnUiThread(() -> {
                    dumpProgressText = String.format(Locale.ROOT,
                            "Sector %02d · %s · clave %d/%d", sector, type == 0 ? "A" : "B",
                            keyIndex + 1, keyCount);
                    if (dumpProgress != null) dumpProgress.setText(dumpProgressText);
                });
            }
            @Override public void onPaused(String reason) {
                a.runOnUiThread(() -> {
                    dumpPaused = "tag_lost".equals(reason)
                            ? a.tr("Tarjeta retirada. Vuelve a acercarla para continuar.",
                                    "Card removed. Present it again to continue.")
                            : a.tr("No se pudo activar la interfaz MIFARE de la tarjeta.",
                                    "Could not activate the card's MIFARE interface.");
                    dumpArmed = false;
                    stopReader();
                    if ("read".equals(screen)) a.render();
                });
            }
            @Override public void onDone() {
                a.runOnUiThread(() -> {
                    dumpPaused = "";
                    dumpProgressText = "";
                    dumpArmed = false;
                    stopReader();
                    if ("read".equals(screen)) a.render();
                });
            }
            @Override public void onWrongCard() {
                a.runOnUiThread(() -> {
                    dumpPaused = a.tr("Esa no es la tarjeta de la sesión actual.",
                            "That is not the card from the current session.");
                    dumpArmed = false;
                    stopReader();
                    if ("read".equals(screen)) a.render();
                });
            }
            @Override public void onNotMifare() {
                a.runOnUiThread(() -> {
                    dumpPaused = a.tr("Esta tarjeta no es Mifare Classic.",
                            "This card is not Mifare Classic.");
                    dumpArmed = false;
                    stopReader();
                    if ("read".equals(screen)) a.render();
                });
            }
        });
        emv = new EmvReader(new EmvReader.Listener() {
            @Override public void onResult(String text) {
                a.runOnUiThread(() -> {
                    emvText = text;
                    emvError = "";
                    stopReader();
                    if ("emv".equals(screen)) a.render();
                });
            }
            @Override public void onError(String text) {
                a.runOnUiThread(() -> {
                    emvText = "";
                    emvError = text;
                    stopReader();
                    if ("emv".equals(screen)) a.render();
                });
            }
        });
        writer = new MifareWriter(a, new MifareWriter.Listener() {
            @Override public void onResult(String text) {
                a.runOnUiThread(() -> {
                    writeResult = text;
                    writeArmed = false;
                    stopReader();
                    if ("write".equals(screen)) a.render();
                });
            }
            @Override public void onError(String text) {
                a.runOnUiThread(() -> {
                    writeResult = text;
                    writeArmed = false;
                    stopReader();
                    if ("write".equals(screen)) a.render();
                });
            }
        });
    }

    void render() {
        if ("scan".equals(screen) || ("dict".equals(screen) && dictArmed)
                || ("read".equals(screen) && dumpArmed) || "emv".equals(screen)
                || ("write".equals(screen) && writeArmed)) {
            ensureReader();
        }
        switch (screen) {
            case "scan": scan(); break;
            case "result": result(); break;
            case "dict": dictionaryPage(); break;
            case "read": readPage(); break;
            case "emv": emvPage(); break;
            case "recovery": recoveryPage(); break;
            case "write": writePage(); break;
            case "emulate": emulatePage(); break;
            case "sniff": sniffPage(); break;
            case "caps": capsPage(); break;
            default: landing(); break;
        }
    }

    void resume() {
        if (a.isNfcCategory() && ("scan".equals(screen)
                || ("dict".equals(screen) && dictArmed)
                || ("read".equals(screen) && dumpArmed) || "emv".equals(screen)
                || ("write".equals(screen) && writeArmed))) {
            ensureReader();
            a.render();
        }
    }

    void pause() {
        stopReader();
        dictionary.stop();
        dump.stop();
        emv.stop();
        writer.stop();
    }

    void close() {
        stopReader();
        dictionary.stop();
        dump.stop();
        emv.stop();
        writer.stop();
    }

    void leave() {
        dictionary.stop();
        dump.stop();
        emv.stop();
        writer.stop();
        stopReader();
        screen = "landing";
        dictWrong = null;
        dictPaused = "";
        dictArmed = false;
        dictRows = null;
        dictStatus = null;
        dictProgress = null;
        dumpArmed = false;
        dumpPaused = "";
        dumpProgressText = "";
        dumpStatus = null;
        dumpProgress = null;
        emvText = "";
        emvError = "";
        writeArmed = false;
        writeResult = "";
    }

    boolean back() {
        if ("landing".equals(screen)) return false;
        dictionary.stop();
        dump.stop();
        emv.stop();
        writer.stop();
        stopReader();
        screen = "landing";
        dictWrong = null;
        dictPaused = "";
        dictArmed = false;
        dictRows = null;
        dictStatus = null;
        dictProgress = null;
        dumpArmed = false;
        dumpPaused = "";
        dumpProgressText = "";
        dumpStatus = null;
        dumpProgress = null;
        emvText = "";
        emvError = "";
        writeArmed = false;
        writeResult = "";
        a.render();
        return true;
    }

    private void landing() {
        a.heading("NFC", a.tr("Lectura de tarjetas y metadatos del lector interno.",
                "Card reading and internal reader metadata."));
        actionTile(a.tr("Escanear tarjeta", "Scan card"),
                a.tr("UID, tipo, ATQA/SAK y tecnologías. Solo lectura.",
                        "UID, type, ATQA/SAK and technologies. Read-only."), this::openScan);
        a.space(a.content, 12);
        actionTile("Dictionary Check",
                a.tr("Prueba 101 claves A/B en cada sector de una Mifare Classic.",
                        "Tests 101 A/B keys against every sector of a Mifare Classic."),
                this::openDictionary);
        a.space(a.content, 12);
        actionTile(a.tr("Leer y volcar", "Read and dump"),
                a.tr("Autentica con el diccionario y vuelca los bloques legibles. No escribe.",
                        "Authenticates with the dictionary and dumps readable blocks. No writes."),
                this::openRead);
        a.space(a.content, 12);
        actionTile(a.tr("Recuperar claves", "Recover keys"),
                a.tr("Nested, hardnested y darkside: requisitos, estado y límites del S10.",
                        "Nested, hardnested and darkside: requirements, status and S10 limits."),
                this::openRecovery);
        a.space(a.content, 12);
        actionTile(a.tr("Escribir / clonar", "Write / clone"),
                a.tr("Tarjetas mágicas Gen2/CUID y escritura de bloques con confirmación.",
                        "Gen2/CUID magic cards and block writing with confirmation."),
                this::openWrite);
        a.space(a.content, 12);
        actionTile(a.tr("Emular tarjeta", "Emulate card"),
                a.tr("UID/ISO-DEP frente a Mifare Classic completa: qué puede hacer el S10.",
                        "UID/ISO-DEP versus full Mifare Classic: what the S10 can do."),
                this::openEmulate);
        a.space(a.content, 12);
        actionTile("EMV / ISO-DEP",
                a.tr("Lectura de metadatos PPSE/AID; nunca datos de pago.",
                        "PPSE/AID metadata read; never payment data."),
                this::openEmv);
        a.space(a.content, 12);
        actionTile(a.tr("Sniffing / relay", "Sniffing / relay"),
                a.tr("Estado de laboratorio y límites del controlador NFC interno.",
                        "Lab status and internal NFC controller limits."),
                this::openSniff);
        a.space(a.content, 12);
        actionTile(a.tr("Capacidades y límites", "Capabilities and limits"),
                a.tr("Matriz de lo que hace el S10, lo que exige lector externo y lo que es I+D.",
                        "Matrix of what the S10 does, what needs an external reader and what is R&D."),
                this::openCaps);
        a.space(a.content, 16);
        a.content.addView(a.text(a.tr(
                "Escanear tarjeta solo lee metadatos; Dictionary Check prueba claves A/B sin escribir.",
                "Scan card only reads metadata; Dictionary Check tests A/B keys without writing."), 13, false, a.secondary));
    }

    private void actionTile(String title, String subtitle, Runnable run) {
        LinearLayout row = a.column();
        row.setPadding(a.dp(16), a.dp(18), a.dp(16), a.dp(18));
        a.card(row, a.surface, 16);
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(new Glyph(a, 13, a.foreground),
                new LinearLayout.LayoutParams(a.dp(42), a.dp(42)));
        LinearLayout text = a.column();
        text.setPadding(a.dp(15), 0, 0, 0);
        text.addView(a.text(title, 18, true, a.foreground));
        a.space(text, 6);
        text.addView(a.text(subtitle, 13, false, a.secondary));
        top.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(top);
        a.content.addView(row, new LinearLayout.LayoutParams(-1, -2));
        a.touch(row, title, run);
    }

    private void openDictionary() {
        dictionary.reset();
        dictWrong = null;
        dictPaused = "";
        dictProgressText = "";
        dictArmed = true;
        screen = "dict";
        stopReader();
        a.render();
    }

    private void openScan() {
        screen = "scan";
        error = "";
        tag = null;
        stopReader();
        a.render();
    }

    private void openRead() {
        dump.reset();
        dumpPaused = "";
        dumpProgressText = "";
        dumpArmed = true;
        screen = "read";
        stopReader();
        a.render();
    }

    private void openRecovery() {
        screen = "recovery";
        stopReader();
        a.render();
    }

    private void openWrite() {
        writer.stop();
        writeArmed = false;
        writeResult = "";
        screen = "write";
        stopReader();
        a.render();
    }

    private void openEmulate() {
        screen = "emulate";
        stopReader();
        a.render();
    }

    private void openEmv() {
        emvText = "";
        emvError = "";
        emv.stop();
        screen = "emv";
        stopReader();
        a.render();
    }

    private void openSniff() {
        screen = "sniff";
        stopReader();
        a.render();
    }

    private void openCaps() {
        screen = "caps";
        stopReader();
        a.render();
    }

    private void scan() {
        a.heading(a.tr("Escanear tarjeta", "Scan card"),
                a.tr("Acerca una tarjeta a la parte trasera del S10.",
                        "Hold a card near the back of the S10."));
        LinearLayout center = a.column();
        center.setGravity(Gravity.CENTER);
        center.setPadding(0, a.dp(10), 0, a.dp(10));
        center.addView(new Glyph(a, 13, a.foreground),
                new LinearLayout.LayoutParams(a.dp(120), a.dp(120)));
        a.space(center, 20);
        TextView status = a.text(error.isEmpty()
                ? a.tr("Esperando tarjeta…", "Waiting for a card…")
                : error, 18, true, a.foreground);
        status.setGravity(Gravity.CENTER);
        center.addView(status);
        a.space(center, 8);
        TextView hint = a.text(a.tr("Mantén la tarjeta quieta hasta que se lea.",
                "Keep the card still until it is read."), 14, false, a.secondary);
        hint.setGravity(Gravity.CENTER);
        center.addView(hint);
        a.content.addView(center);
        if (!error.isEmpty()) a.button(a.tr("Abrir ajustes NFC", "Open NFC settings"), this::openSettings);
        a.button(a.tr("Cancelar", "Cancel"), () -> {
            screen = "landing";
            stopReader();
            a.render();
        });
    }

    private void readPage() {
        a.heading(a.tr("Leer y volcar", "Read and dump"), a.tr(
                "Autentica con el diccionario y lee los bloques accesibles. No escribe nada.",
                "Authenticates with the dictionary and reads accessible blocks. Nothing is written."));
        if (!dump.hasSession()) {
            LinearLayout center = a.column();
            center.setGravity(Gravity.CENTER);
            center.setPadding(0, a.dp(18), 0, a.dp(18));
            center.addView(new Glyph(a, 13, a.foreground),
                    new LinearLayout.LayoutParams(a.dp(110), a.dp(110)));
            a.space(center, 18);
            dumpStatus = a.text(dumpPaused.isEmpty()
                            ? a.tr("Acerca una tarjeta Mifare Classic…", "Present a Mifare Classic card…")
                            : dumpPaused,
                    18, true, a.foreground);
            dumpStatus.setGravity(Gravity.CENTER);
            center.addView(dumpStatus);
            a.space(center, 8);
            TextView hint = a.text(a.tr("Se probarán las claves A/B y se leerán los bloques accesibles.",
                    "A/B keys will be tested and accessible blocks read."), 14, false, a.secondary);
            hint.setGravity(Gravity.CENTER);
            center.addView(hint);
            a.content.addView(center);
            if (!dumpPaused.isEmpty()) {
                a.button(a.tr("Reintentar", "Retry"), () -> {
                    dumpPaused = "";
                    dumpArmed = true;
                    stopReader();
                    a.render();
                });
            }
            a.button(a.tr("Cancelar", "Cancel"), () -> back());
            return;
        }

        a.fact(a.tr("Tarjeta", "Card"), dump.cardType());
        byte[] uid = dump.uid();
        if (uid != null) a.fact("UID", MifareDump.hex(uid));
        a.fact(a.tr("Sectores", "Sectors"), Integer.toString(dump.sectors()));
        dumpStatus = a.text(dump.isDone()
                        ? a.tr("Volcado terminado.", "Dump complete.")
                        : a.tr("Leyendo bloques…", "Reading blocks…"),
                15, true, a.foreground);
        a.content.addView(dumpStatus);
        a.space(a.content, 6);
        dumpProgress = a.text(dumpProgressText, 13, false, a.secondary);
        a.content.addView(dumpProgress);
        a.space(a.content, 12);

        if (dump.isDone()) {
            StringBuilder b = new StringBuilder();
            byte[][] data = dump.data();
            for (int block = 0; data != null && block < data.length; block++) {
                if (data[block] == null) continue;
                b.append(String.format(Locale.ROOT, "%03d  %s\n", block, MifareDump.hex(data[block])));
            }
            if (b.length() == 0) b.append(a.tr("No se ha podido leer ningún bloque con el diccionario.",
                    "No block could be read with the dictionary."));
            TextView contents = a.text(b.toString().trim(), 12, false, a.foreground);
            contents.setTypeface(Typeface.MONOSPACE);
            contents.setTextIsSelectable(true);
            a.content.addView(contents);
            a.space(a.content, 10);
            for (int sector = 0; sector < dump.sectors(); sector++) {
                String key = dump.sectorKey(sector);
                if (key != null) a.fact(String.format(Locale.ROOT, "Sector %02d", sector), key);
            }
        } else {
            if (!dumpPaused.isEmpty()) a.fact(a.tr("Estado", "Status"), dumpPaused);
            a.button(a.tr("Cancelar lectura", "Cancel read"), () -> {
                dump.stop();
                dumpArmed = false;
                stopReader();
                a.render();
            });
        }
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void emvPage() {
        a.heading("EMV / ISO-DEP", a.tr(
                "Acerca una tarjeta EMV propia. Solo se leen metadatos PPSE/AID; no se almacenan datos de pago.",
                "Present your own EMV card. Only PPSE/AID metadata is read; no payment data is stored."));
        if (!emvError.isEmpty()) {
            a.fact(a.tr("Error", "Error"), emvError);
        } else if (!emvText.isEmpty()) {
            TextView result = a.text(emvText, 13, false, a.foreground);
            result.setTypeface(Typeface.MONOSPACE);
            result.setTextIsSelectable(true);
            a.content.addView(result);
        } else {
            LinearLayout center = a.column();
            center.setGravity(Gravity.CENTER);
            center.setPadding(0, a.dp(18), 0, a.dp(18));
            center.addView(new Glyph(a, 13, a.foreground),
                    new LinearLayout.LayoutParams(a.dp(110), a.dp(110)));
            a.space(center, 18);
            TextView waiting = a.text(a.tr("Esperando tarjeta ISO-DEP/EMV…",
                    "Waiting for an ISO-DEP/EMV card…"), 18, true, a.foreground);
            waiting.setGravity(Gravity.CENTER);
            center.addView(waiting);
            a.content.addView(center);
        }
        a.button(a.tr("Leer otra", "Read another"), this::openEmv);
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void recoveryPage() {
        a.heading(a.tr("Recuperar claves", "Recover keys"), a.tr(
                "El diccionario ya comprueba 101 claves A/B. Los ataques que necesitan nonces no están disponibles en el lector interno.",
                "The dictionary already checks 101 A/B keys. Nonce-based attacks are not available through the internal reader."));
        a.fact("Nested", a.tr("Requiere una clave conocida y acceso a nonces (libnfc/NFCBinder o lector externo).",
                "Needs a known key and nonce access (libnfc/NFCBinder or external reader)."));
        a.fact("Hardnested", a.tr("Requiere libnfc/native raw y una clave conocida; no implementado en este ROM.",
                "Needs libnfc/native raw and a known key; not implemented in this ROM."));
        a.fact("Darkside", a.tr("Requiere PRNG débil y mfcuk/libnfc; no fiable en este ROM.",
                "Needs a weak PRNG and mfcuk/libnfc; not reliable in this ROM."));
        a.space(a.content, 12);
        a.content.addView(a.text(a.tr(
                "Lo que sí funciona es Dictionary Check y, tras el parche, la lectura de bloques con claves conocidas. Para nested/hardnested/darkside usa un Proxmark3 o un lector externo y las operaciones tipadas de Core.",
                "What works is Dictionary Check and, after the patch, block reads with known keys. For nested/hardnested/darkside use a Proxmark3 or external reader and typed Core operations."),
                14, false, a.secondary));
        a.button("Dictionary Check", this::openDictionary);
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void writePage() {
        a.heading(a.tr("Escribir / clonar", "Write / clone"), a.tr(
                "Solo bloque 0 en una Gen2/CUID propia. No se escriben trailers ni otros bloques.",
                "Block 0 only on your own Gen2/CUID. No trailers or other blocks are written."));
        if (!writeResult.isEmpty()) {
            a.fact(a.tr("Resultado", "Result"), writeResult);
        }
        if (dump.isDone() && dump.data() != null && dump.data()[0] != null) {
            a.fact(a.tr("Origen", "Source"), dump.cardType() + " · " + MifareDump.hex(dump.uid())
                    + " · bloque 0 " + MifareDump.hex(dump.data()[0]));
            if (writeArmed) {
                a.fact(a.tr("Destino", "Target"), a.tr("Acerca ahora la tarjeta Gen2/CUID de destino…",
                        "Now present the target Gen2/CUID card…"));
                a.button(a.tr("Cancelar escritura", "Cancel write"), () -> {
                    writeArmed = false;
                    stopReader();
                    a.render();
                });
            } else {
                a.button(a.tr("Escribir bloque 0 en Gen2", "Write block 0 to Gen2"), () -> {
                    new AlertDialog.Builder(a)
                            .setTitle(a.tr("Confirmar escritura", "Confirm write"))
                            .setMessage(a.tr(
                                    "Se escribirá el bloque 0 (UID/BCC/SAK/ATQA) en una tarjeta propia. Si no es Gen2/CUID, puede fallar o quedar bloqueada. No se tocan trailers.",
                                    "Block 0 (UID/BCC/SAK/ATQA) will be written to your own card. If it is not Gen2/CUID it may fail or become locked. Trailers are not touched."))
                            .setPositiveButton(a.tr("Escribir", "Write"), (dialog, which) -> {
                                writeArmed = true;
                                dumpArmed = false;
                                stopReader();
                                a.render();
                            })
                            .setNegativeButton(a.tr("Cancelar", "Cancel"), null)
                            .show();
                });
            }
        } else {
            a.content.addView(a.text(a.tr(
                    "Primero lee y vuelca la tarjeta de origen; el bloque 0 leído será el que se escriba.",
                    "First read and dump the source card; the block 0 read there will be written."),
                    14, false, a.secondary));
            a.button(a.tr("Leer y volcar primero", "Read and dump first"), this::openRead);
        }
        a.space(a.content, 12);
        a.fact("Gen1a", a.tr("Backdoor 0x40/0x43: no disponible con la API Android; requiere Proxmark/NFCBinder.",
                "0x40/0x43 backdoor: not available through the Android API; needs Proxmark/NFCBinder."));
        a.fact("Gen2/CUID", a.tr("Este flujo escribe solo el bloque 0 con MifareClassic tras autenticar el sector 0.",
                "This flow writes only block 0 with MifareClassic after authenticating sector 0."));
        a.fact("Gen3/APDU", a.tr("Requiere comandos APDU 0x90F0/0x90FB; no disponible en el lector interno.",
                "Needs 0x90F0/0x90FB APDUs; not available through the internal reader."));
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void emulatePage() {
        a.heading(a.tr("Emular tarjeta", "Emulate card"), a.tr(
                "HCE de Android solo habla ISO-DEP/APDU; Mifare Classic completa no se puede emular desde la app.",
                "Android HCE only speaks ISO-DEP/APDU; full Mifare Classic cannot be emulated from the app."));
        a.fact("UID", a.tr("La emulación de UID sola engaña solo a lectores que confían en el UID.",
                "UID-only emulation only fools readers that trust the UID."));
        a.fact("Mifare Classic", a.tr("Requiere firmware custom del S3NRN82 (riesgo de brick) o Chameleon/Proxmark.",
                "Needs custom S3NRN82 firmware (brick risk) or Chameleon/Proxmark."));
        a.fact("ISO-DEP/EMV", a.tr("Android HCE podría servir para una tarjeta propia de laboratorio, no para clonar una Classic.",
                "Android HCE could serve a lab-owned ISO-DEP card, not to clone a Classic."));
        a.content.addView(a.text(a.tr(
                "La alternativa práctica para un lector que autentica es una tarjeta mágica Gen2 o un Chameleon Ultra.",
                "The practical alternative for an authenticating reader is a Gen2 magic card or a Chameleon Ultra."),
                14, false, a.secondary));
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void sniffPage() {
        a.heading(a.tr("Sniffing / relay", "Sniffing / relay"), a.tr(
                "El S3NRN82 no expone sniffing NFC utilizable desde Android. Esta ficha documenta el límite y la vía externa.",
                "The S3NRN82 does not expose usable NFC sniffing from Android. This card documents the limit and the external path."));
        a.fact(a.tr("Sniffing", "Sniffing"), a.tr("Requiere Proxmark3 o firmware/raw mode experimental; no en esta build.",
                "Needs Proxmark3 or experimental firmware/raw mode; not in this build."));
        a.fact("Relay", a.tr("Requiere dos radios y control de timing; no implementado y solo laboratorio autorizado.",
                "Needs two radios and timing control; not implemented and authorized lab only."));
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void capsPage() {
        a.heading(a.tr("Capacidades y límites", "Capabilities and limits"), a.tr(
                "Qué hace el lector interno, qué necesita un lector externo y qué es I+D de firmware.",
                "What the internal reader does, what needs an external reader and what is firmware R&D."));
        a.fact(a.tr("Interno", "Internal"), a.tr("Detección, NDEF, ISO-DEP, diccionario, lectura con claves y EMV informativo.",
                "Detection, NDEF, ISO-DEP, dictionary, keyed reads and informational EMV."));
        a.fact(a.tr("Externo", "External"), a.tr("Nested, hardnested, darkside, Gen1a/Gen3, sniffing y emulación fiable.",
                "Nested, hardnested, darkside, Gen1a/Gen3, sniffing and reliable emulation."));
        a.fact("I+D", a.tr("Firmware custom S3NRN82 para emulación completa; riesgo alto de brick.",
                "Custom S3NRN82 firmware for full emulation; high brick risk."));
        a.content.addView(a.text(a.tr(
                "La app no expone shell ni rutas libres. Las operaciones privilegiadas deben ir por Core/worker con consentimiento y recibo.",
                "The app exposes no shell or free paths. Privileged operations must go through Core/worker with consent and receipts."),
                14, false, a.secondary));
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private void result() {
        Tag t = tag;
        if (t == null) {
            screen = "landing";
            a.render();
            return;
        }
        NfcA nfcA = NfcA.get(t);
        byte[] atqa = null;
        short sak = -1;
        if (nfcA != null) {
            try {
                atqa = nfcA.getAtqa();
                sak = nfcA.getSak();
            } catch (Exception ignored) {}
        }
        String type = cardType(t, sak);
        a.heading(a.tr("Tarjeta detectada", "Card detected"), type);
        a.fact(a.tr("Tipo", "Type"), type);
        byte[] uid = t.getId();
        a.fact("UID", hex(uid) + "  (" + uid.length + " " + a.tr("bytes", "bytes") + ")");
        if (atqa != null) a.fact("ATQA", hex(atqa));
        if (sak >= 0) a.fact("SAK", String.format(Locale.ROOT, "%02X", sak & 0xff));
        a.fact(a.tr("Tecnologías", "Technologies"), techs(t));

        MifareClassic mifare = safeMifare(t);
        if (mifare != null) {
            String kind;
            switch (mifare.getType()) {
                case MifareClassic.TYPE_CLASSIC: kind = "Mifare Classic"; break;
                case MifareClassic.TYPE_PLUS: kind = "Mifare Plus"; break;
                case MifareClassic.TYPE_PRO: kind = "Mifare Pro"; break;
                default: kind = a.tr("Mifare Classic compatible", "Mifare Classic compatible"); break;
            }
            a.fact("Mifare", kind + " · " + mifare.getSize() + " bytes · "
                    + mifare.getSectorCount() + " " + a.tr("sectores", "sectors") + " · "
                    + mifare.getBlockCount() + " " + a.tr("bloques", "blocks"));
        }
        MifareUltralight ultralight = MifareUltralight.get(t);
        if (ultralight != null) a.fact("Mifare Ultralight", "Ultralight");

        Ndef ndef = Ndef.get(t);
        if (ndef != null) {
            a.fact("NDEF", ndef.getType() + " · " + ndef.getMaxSize() + " bytes · "
                    + (ndef.isWritable() ? a.tr("escribible", "writable") : a.tr("solo lectura", "read-only")));
            try {
                NdefMessage message = ndef.getCachedNdefMessage();
                if (message != null) {
                    NdefRecord[] records = message.getRecords();
                    a.fact(a.tr("Mensaje NDEF", "NDEF message"),
                            records.length + " " + a.tr("registro(s)", "record(s)"));
                }
            } catch (Exception ignored) {}
        }

        IsoDep isoDep = IsoDep.get(t);
        if (isoDep != null) {
            try {
                byte[] history = isoDep.getHistoricalBytes();
                if (history != null) a.fact("ISO-DEP", "Historical · " + hex(history));
                byte[] hi = isoDep.getHiLayerResponse();
                if (hi != null) a.fact("ISO-DEP", "HiLayer · " + hex(hi));
            } catch (Exception ignored) {}
        }
        NfcF nfcF = NfcF.get(t);
        if (nfcF != null) {
            try {
                a.fact("FeliCa", "Manufacturer · " + hex(nfcF.getManufacturer())
                        + " · System · " + hex(nfcF.getSystemCode()));
            } catch (Exception ignored) {}
        }
        NfcB nfcB = NfcB.get(t);
        if (nfcB != null) {
            try {
                a.fact("NFC-B", "Application · " + hex(nfcB.getApplicationData())
                        + " · Protocol · " + hex(nfcB.getProtocolInfo()));
            } catch (Exception ignored) {}
        }
        NfcV nfcV = NfcV.get(t);
        if (nfcV != null) {
            try {
                a.fact("ISO 15693", "DSFID · " + String.format(Locale.ROOT, "%02X", nfcV.getDsfId() & 0xff)
                        + " · Flags · " + String.format(Locale.ROOT, "%02X", nfcV.getResponseFlags() & 0xff));
            } catch (Exception ignored) {}
        }

        a.button(a.tr("Escanear otra", "Scan another"), this::openScan);
        a.button(a.tr("Ver datos completos", "View full data"), () -> showRaw(t));
        a.button(a.tr("Volver", "Back"), () -> {
            screen = "landing";
            stopReader();
            a.render();
        });
        a.space(a.content, 8);
        a.content.addView(a.text(a.tr(
                "Solo lectura. No se han probado claves ni escrito datos.",
                "Read-only. No keys were tested and no data was written."), 13, false, a.secondary));
    }

    private void dictionaryPage() {
        a.heading("Dictionary Check", a.tr(
                "Mantén la tarjeta detrás del S10. Se prueban las claves A y B de cada sector; no se escribe nada.",
                "Hold the card behind the S10. A and B keys are tested for every sector; nothing is written."));
        if (!error.isEmpty()) {
            a.fact("NFC", error);
            a.button(a.tr("Abrir ajustes NFC", "Open NFC settings"), this::openSettings);
            a.button(a.tr("Volver", "Back"), () -> back());
            return;
        }
        if (dictWrong != null) {
            byte[] expected = dictionary.uid();
            a.fact(a.tr("Otra tarjeta", "Wrong card"), hex(dictWrong));
            if (expected != null) a.fact(a.tr("Sesión actual", "Current session"), hex(expected));
            a.content.addView(a.text(a.tr(
                    "No es la tarjeta que se estaba comprobando. Vuelve a acercar la original o empieza de nuevo con esta.",
                    "This is not the card being checked. Present the original again or start over with this one."),
                    14, false, a.secondary));
            a.space(a.content, 12);
            a.button(a.tr("Empezar de nuevo con esta tarjeta", "Start over with this card"), () -> {
                dictionary.reset();
                dictWrong = null;
                dictPaused = "";
                dictProgressText = "";
                dictArmed = true;
                a.render();
            });
            a.button(a.tr("Volver", "Back"), () -> back());
            return;
        }
        if (!dictionary.hasSession()) {
            dictRows = null;
            dictProgress = null;
            LinearLayout center = a.column();
            center.setGravity(Gravity.CENTER);
            center.setPadding(0, a.dp(18), 0, a.dp(18));
            center.addView(new Glyph(a, 13, a.foreground),
                    new LinearLayout.LayoutParams(a.dp(110), a.dp(110)));
            a.space(center, 18);
            TextView waiting = a.text(dictPaused.isEmpty()
                            ? a.tr("Acerca una tarjeta Mifare Classic…",
                                    "Present a Mifare Classic card…")
                            : dictPaused,
                    18, true, a.foreground);
            waiting.setGravity(Gravity.CENTER);
            dictStatus = waiting;
            center.addView(waiting);
            a.space(center, 8);
            TextView hint = a.text(a.tr("Se probarán 101 claves A y B por sector.",
                    "101 A and B keys will be tested per sector."), 14, false, a.secondary);
            hint.setGravity(Gravity.CENTER);
            center.addView(hint);
            a.content.addView(center);
            if (!dictPaused.isEmpty()) {
                a.button(a.tr("Reintentar", "Retry"), () -> {
                    dictionary.retry();
                    dictPaused = "";
                    dictArmed = true;
                    stopReader();
                    a.render();
                });
            }
            a.button(a.tr("Cancelar", "Cancel"), () -> back());
            return;
        }

        a.fact(a.tr("Tarjeta", "Card"), dictionary.cardType() + a.tr(" detectada", " detected"));
        byte[] uid = dictionary.uid();
        if (uid != null) a.fact("UID", hex(uid));
        a.fact(a.tr("Sectores", "Sectors"), dictionary.sectors() + " · "
                + dictionary.keyCount() + " " + a.tr("claves", "keys"));

        dictStatus = a.text(statusText(), 15, true, a.foreground);
        dictStatus.setLineSpacing(a.dp(2), 1);
        a.content.addView(dictStatus);
        a.space(a.content, 6);
        dictProgress = a.text(dictProgressText, 13, false, a.secondary);
        a.content.addView(dictProgress);
        a.space(a.content, 14);

        dictRows = new TextView[dictionary.sectors()][2];
        for (int sector = 0; sector < dictionary.sectors(); sector++) {
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, a.dp(7), 0, a.dp(7));
            TextView name = a.text(String.format(Locale.ROOT, "Sector %02d", sector),
                    15, false, a.foreground);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView aKey = slotView(sector, 0);
            TextView bKey = slotView(sector, 1);
            row.addView(aKey);
            row.addView(bKey);
            a.content.addView(row);
            if (sector < dictionary.sectors() - 1) a.separator(a.content);
            dictRows[sector][0] = aKey;
            dictRows[sector][1] = bKey;
        }

        if (dictionary.isDone()) foundKeys();

        a.space(a.content, 14);
        if (!dictPaused.isEmpty() && !dictArmed) {
            a.button(a.tr("Reintentar", "Retry"), () -> {
                dictionary.retry();
                dictPaused = "";
                dictProgressText = "";
                dictArmed = true;
                stopReader();
                a.render();
            });
        }
        if (dictionary.isRunning() && dictPaused.isEmpty()) {
            a.button(a.tr("Cancelar comprobación", "Cancel check"), () -> {
                dictionary.stop();
                dictPaused = a.tr("Comprobación cancelada. Puedes volver a empezar.",
                        "Check cancelled. You can start again.");
                a.render();
            });
        } else if (dictionary.isDone()) {
            a.button(a.tr("Comprobar otra tarjeta", "Check another card"), this::openDictionary);
        }
        a.button(a.tr("Volver", "Back"), () -> back());
    }

    private String statusText() {
        if (!dictPaused.isEmpty()) return dictPaused;
        if (dictionary.isDone()) return a.tr("Comprobación terminada.", "Check complete.");
        if (dictionary.isRunning()) return a.tr("Comprobando claves…", "Checking keys…");
        return a.tr("Esperando la tarjeta…", "Waiting for the card…");
    }

    private TextView slotView(int sector, int type) {
        TextView view = a.text(slotText(sector, type), 16, true, slotColor(sector, type));
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(a.dp(74));
        view.setPadding(a.dp(6), 0, a.dp(6), 0);
        view.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        return view;
    }

    private void updateDictSlot(int sector, int type) {
        if (dictRows == null || sector >= dictRows.length) return;
        TextView view = dictRows[sector][type];
        if (view == null) return;
        view.setText(slotText(sector, type));
        view.setTextColor(slotColor(sector, type));
    }

    private String slotText(int sector, int type) {
        int state = dictionary.slotState(sector, type);
        String mark = state == 1 ? "✓" : state == 2 ? "✗" : "?";
        return (type == 0 ? "A  " : "B  ") + mark;
    }

    private int slotColor(int sector, int type) {
        int state = dictionary.slotState(sector, type);
        return state == 1 ? GREEN : state == 2 ? RED : a.secondary;
    }

    private void foundKeys() {
        a.space(a.content, 18);
        a.content.addView(a.text(a.tr("Claves encontradas", "Found keys"), 17, true, a.foreground));
        a.space(a.content, 8);
        StringBuilder b = new StringBuilder();
        for (int sector = 0; sector < dictionary.sectors(); sector++) {
            for (int type = 0; type < 2; type++) {
                if (dictionary.slotState(sector, type) == 1) {
                    b.append(String.format(Locale.ROOT, "Sector %02d · %s  %s\n",
                            sector, type == 0 ? "A" : "B", dictionary.slotKey(sector, type)));
                }
            }
        }
        if (b.length() == 0) {
            b.append(a.tr("Ninguna clave del diccionario ha funcionado.",
                    "No dictionary key worked."));
        }
        TextView keys = a.text(b.toString().trim(), 14, false, a.foreground);
        keys.setTextIsSelectable(true);
        keys.setTypeface(Typeface.MONOSPACE);
        keys.setLineSpacing(a.dp(2), 1);
        a.content.addView(keys);
    }

    private void showRaw(Tag t) {        StringBuilder b = new StringBuilder();
        b.append("UID: ").append(hex(t.getId())).append('\n');
        b.append("Tech: ").append(techs(t)).append('\n');
        NfcA nfcA = NfcA.get(t);
        if (nfcA != null) {
            try {
                b.append("ATQA: ").append(hex(nfcA.getAtqa())).append('\n');
                b.append("SAK: ").append(String.format(Locale.ROOT, "%02X", nfcA.getSak() & 0xff)).append('\n');
            } catch (Exception ignored) {}
        }
        b.append('\n').append(t.toString());
        TextView raw = a.text(b.toString(), 12, false, a.foreground);
        raw.setTextIsSelectable(true);
        raw.setPadding(a.dp(20), a.dp(16), a.dp(20), a.dp(16));
        ScrollView scroll = new ScrollView(a);
        scroll.addView(raw);
        new AlertDialog.Builder(a).setTitle(a.tr("Datos completos", "Full data"))
                .setView(scroll)
                .setPositiveButton(a.tr("Cerrar", "Close"), null)
                .show();
    }

    private void onTag(Tag discovered) {
        if (a.isFinishing()) return;
        if ("dict".equals(screen)) {
            if (!dictArmed) return;
            dictionary.accept(discovered);
            return;
        }
        if ("read".equals(screen)) {
            if (!dumpArmed) return;
            dump.accept(discovered);
            return;
        }
        if ("emv".equals(screen)) {
            emv.accept(discovered);
            return;
        }
        if ("write".equals(screen)) {
            if (!writeArmed) return;
            byte[][] source = dump.data();
            if (source == null || source[0] == null) {
                writeResult = a.tr("Primero hay que leer el bloque 0 de la tarjeta de origen.",
                        "Read block 0 of the source card first.");
                writeArmed = false;
                stopReader();
                a.render();
                return;
            }
            writer.write(discovered, source[0]);
            return;
        }
        a.runOnUiThread(() -> {
            if (!"scan".equals(screen)) return;
            stopReader();
            tag = discovered;
            screen = "result";
            a.render();
        });
    }

    private void ensureReader() {
        if (adapter == null) {
            error = a.tr("Este dispositivo no tiene NFC.", "This device has no NFC.");
            return;
        }
        if (!adapter.isEnabled()) {
            error = a.tr("NFC está desactivado.", "NFC is disabled.");
            readerEnabled = false;
            return;
        }
        if (readerEnabled) return;
        int flags = NfcAdapter.FLAG_READER_NFC_A
                | NfcAdapter.FLAG_READER_NFC_B
                | NfcAdapter.FLAG_READER_NFC_F
                | NfcAdapter.FLAG_READER_NFC_V
                | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
                | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS;
        try {
            adapter.enableReaderMode(a, callback, flags, (Bundle) null);
            readerEnabled = true;
            error = "";
        } catch (Exception e) {
            readerEnabled = false;
            error = a.tr("No se pudo activar el lector: ", "Could not enable the reader: ")
                    + e.getClass().getSimpleName();
        }
    }

    private void stopReader() {
        if (adapter != null && readerEnabled) {
            try {
                adapter.disableReaderMode(a);
            } catch (Exception ignored) {}
        }
        readerEnabled = false;
    }

    private void openSettings() {
        try {
            a.startActivity(new Intent(Settings.ACTION_NFC_SETTINGS));
        } catch (Exception e) {
            a.notice(a.tr("Este ajuste no está disponible.", "This setting is unavailable."));
        }
    }

    private String cardType(Tag t, short sak) {
        MifareClassic mifare = safeMifare(t);
        if (mifare != null) {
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
                default: return a.tr("Mifare Classic compatible", "Mifare Classic compatible") + " " + size;
            }
        }
        if (MifareUltralight.get(t) != null) return "Mifare Ultralight";
        if (IsoDep.get(t) != null) {
            return sak == 0x20
                    ? a.tr("ISO-DEP · probable DESFire", "ISO-DEP · probable DESFire")
                    : "ISO-DEP";
        }
        if (NfcF.get(t) != null) return "FeliCa";
        if (NfcV.get(t) != null) return "ISO 15693";
        if (NfcB.get(t) != null) return "ISO 14443-B";
        if (NfcA.get(t) != null) return "ISO 14443-A";
        return a.tr("Desconocida", "Unknown");
    }

    private MifareClassic safeMifare(Tag t) {
        try {
            return MifareClassic.get(t);
        } catch (Exception e) {
            return null;
        }
    }

    private String techs(Tag t) {
        StringBuilder b = new StringBuilder();
        for (String tech : t.getTechList()) {
            if (b.length() > 0) b.append(" · ");
            int dot = tech.lastIndexOf('.');
            b.append(dot >= 0 ? tech.substring(dot + 1) : tech);
        }
        return b.length() == 0 ? "—" : b.toString();
    }

    private String hex(byte[] data) {
        if (data == null) return "—";
        StringBuilder b = new StringBuilder();
        for (byte value : data) {
            if (b.length() > 0) b.append(' ');
            b.append(String.format(Locale.ROOT, "%02X", value & 0xff));
        }
        return b.toString();
    }
}
