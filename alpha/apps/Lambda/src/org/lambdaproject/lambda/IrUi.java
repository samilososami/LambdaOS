/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** Infrared tab. The S10 has no internal emitter; internal support is kept for
 *  ports and USB adapters are detected without guessing an unknown protocol. */
final class IrUi {
    private final MainActivity a;
    private final IrController controller;
    private String screen = "landing";
    private String categoryId;
    private String brand;
    private JSONArray models = new JSONArray();
    private int modelIndex;
    private String status = "";
    private volatile boolean sending;
    private boolean receiverRegistered;
    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            controller.refresh();
            if (screen.equals("landing")) render();
        }
    };

    IrUi(MainActivity activity) {
        a = activity;
        controller = new IrController(activity.getApplicationContext());
        try {
            a.registerReceiver(usbReceiver, new IntentFilter(UsbIrTransport.ACTION_PERMISSION), Context.RECEIVER_EXPORTED);
            receiverRegistered = true;
        } catch (Exception ignored) {}
    }

    void close() {
        if (receiverRegistered) {
            try { a.unregisterReceiver(usbReceiver); } catch (Exception ignored) {}
            receiverRegistered = false;
        }
    }

    void landing() { screen = "landing"; a.navigate("ir"); }

    boolean back() {
        if (screen.equals("landing")) return false;
        if (screen.equals("remote") || screen.equals("trial") || screen.equals("models")) screen = "brands";
        else if (screen.equals("brands")) screen = "universal";
        else screen = "landing";
        render();
        return true;
    }

    void render() {
        if (screen.equals("landing")) controller.refresh();
        a.content.removeAllViews();
        switch (screen) {
            case "universal": universal(); break;
            case "brands": brands(); break;
            case "models": models(); break;
            case "trial": trial(); break;
            case "remote": remote(); break;
            case "copy": copyRemote(); break;
            case "tv": tvBgOne(); break;
            case "jammer": jammer(); break;
            default: landingPage(); break;
        }
    }

    private void landingPage() {
        a.heading("Infrared", a.tr("Consulta mandos y envía códigos a dispositivos propios o autorizados.",
                "Browse remotes and send codes to owned or authorized devices."));
        LinearLayout statusCard = new LinearLayout(a);
        statusCard.setOrientation(LinearLayout.HORIZONTAL);
        statusCard.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.setPadding(a.dp(16), a.dp(12), a.dp(10), a.dp(12));
        LinearLayout copy = a.column();
        copy.addView(a.text(controller.internalLabel(), 14, true, a.foreground));
        a.space(copy, 5);
        copy.addView(a.text(controller.externalLabel(), 13, false, a.secondary));
        if (!controller.externalDetail().isEmpty()) {
            a.space(copy, 3);
            copy.addView(a.text(controller.externalDetail(), 12, false, a.secondary));
        }
        statusCard.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView refresh = a.text("↻", 25, true, a.foreground);
        refresh.setGravity(Gravity.CENTER);
        refresh.setContentDescription(a.tr("Refrescar infrarrojos", "Refresh infrared"));
        refresh.setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4));
        a.card(refresh, a.surface, 20);
        a.touch(refresh, a.tr("Refrescar infrarrojos", "Refresh infrared"), () -> {
            controller.refresh();
            status = a.tr("Estado actualizado.", "Status refreshed.");
            render();
        });
        statusCard.addView(refresh, new LinearLayout.LayoutParams(a.dp(52), a.dp(52)));
        a.card(statusCard, a.surface, 14);
        a.content.addView(statusCard, new LinearLayout.LayoutParams(-1, -2));
        if (controller.externalNeedsPermission()) {
            a.button(a.tr("Permitir USB IR", "Allow USB IR"), () -> controller.requestUsbPermission(a));
        }
        a.space(a.content, 16);

        card("Universal remotes", a.tr("Elige dispositivo, marca y prueba el mando paso a paso.",
                "Pick a device, brand and test the remote step by step."), () -> {
            screen = "universal"; render();
        });
        card("TV-B-Gone", a.tr("No disponible: emisión indiscriminada.",
                "Unavailable: indiscriminate broadcast."), () -> {
            screen = "tv"; render();
        });
        card("Copy Remote", a.tr("Aprende un mando con un receptor IR externo.",
                "Learn a remote with an external IR receiver."), () -> {
            screen = "copy"; render();
        });
        card("IR Jammer", a.tr("No disponible en esta versión.",
                "Not available in this version."), () -> {
            screen = "jammer"; render();
        });
        if (!status.isEmpty()) {
            a.space(a.content, 10);
            a.fact(a.tr("Estado", "Status"), status);
        }
        a.space(a.content, 10);
        a.content.addView(a.text(a.tr(
                "El S10 no anuncia un emisor IR interno. La base de códigos es IRDB (MIT) y el pack AC de Flipper-IRDB (CC0); los botones son datos de referencia y deben probarse en el dispositivo.",
                "The S10 does not report an internal IR emitter. The code set is a subset of Flipper IRDB (MIT); buttons are reference data and must be tested on the device."),
                12, false, a.secondary));
    }

    private void card(String title, String subtitle, Runnable action) {
        LinearLayout row = a.column();
        row.setPadding(a.dp(16), a.dp(15), a.dp(16), a.dp(15));
        row.addView(a.text(title, 18, true, a.foreground));
        a.space(row, 6);
        row.addView(a.text(subtitle, 13, false, a.secondary));
        a.card(row, a.surface, 14);
        a.content.addView(row, new LinearLayout.LayoutParams(-1, -2));
        a.touch(row, title, action);
        a.space(a.content, 10);
    }

    private JSONArray categories() {
        return IrCatalog.load(a).optJSONArray("categories");
    }

    private JSONArray brands(String category) {
        JSONArray all = IrCatalog.load(a).optJSONArray("brands");
        JSONArray result = new JSONArray();
        if (all == null) return result;
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item != null && category.equals(item.optString("category"))) result.put(item);
        }
        return result;
    }

    private void universal() {
        a.heading("Universal remotes", a.tr("Primero elige el tipo de dispositivo.",
                "First choose the device type."));
        EditText search = searchField(a.tr("Buscar dispositivo…", "Search device…"));
        a.content.addView(search, new LinearLayout.LayoutParams(-1, a.dp(54)));
        a.space(a.content, 10);
        LinearLayout list = a.column();
        a.content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        Runnable fill = () -> {
            list.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            JSONArray cats = categories();
            if (cats == null) {
                list.addView(a.text(a.tr("No se pudo cargar el catálogo IR.", "Could not load the IR catalog."), 14, false, a.secondary));
                return;
            }
            for (int i = 0; i < cats.length(); i++) {
                JSONObject cat = cats.optJSONObject(i);
                if (cat == null) continue;
                String name = cat.optString("name");
                if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
                option(list, name, a.tr("Probar códigos por marca", "Test codes by brand"), () -> {
                    categoryId = cat.optString("id");
                    screen = "brands";
                    render();
                });
            }
            if (list.getChildCount() == 0) list.addView(a.text(a.tr("Sin resultados.", "No results."), 14, false, a.secondary));
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { fill.run(); }
        });
        fill.run();
        if (!controller.hasInternal()) {
            a.space(a.content, 12);
            a.content.addView(a.text(a.tr("Puedes consultar los códigos, pero no se emitirá nada hasta que haya un emisor interno o un adaptador USB compatible.",
                    "You can browse codes, but nothing will transmit until an internal emitter or compatible USB adapter is available."), 12, false, a.secondary));
        }
    }

    private void brands() {
        a.heading(a.tr("Marcas", "Brands"), categoryId == null ? "" : categoryId.toUpperCase(Locale.ROOT));
        EditText search = searchField(a.tr("Buscar marca…", "Search brand…"));
        a.content.addView(search, new LinearLayout.LayoutParams(-1, a.dp(54)));
        a.space(a.content, 10);
        LinearLayout list = a.column();
        a.content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        Runnable fill = () -> {
            list.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            JSONArray all = brands(categoryId);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("brand");
                if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
                option(list, name, item.optJSONArray("models") == null ? "" : item.optJSONArray("models").length() + a.tr(" modelos", " models"), () -> {
                    brand = name;
                    models = item.optJSONArray("models");
                    modelIndex = 0;
                    screen = "trial";
                    render();
                });
            }
            if (list.getChildCount() == 0) list.addView(a.text(a.tr("Sin marcas.", "No brands."), 14, false, a.secondary));
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { fill.run(); }
        });
        fill.run();
    }

    private JSONObject model() {
        if (models == null || models.length() == 0) return null;
        return models.optJSONObject(Math.max(0, Math.min(modelIndex, models.length() - 1)));
    }

    private void models() {
        a.heading(a.tr("Modelos", "Models"), brand == null ? "" : brand);
        if (models == null || models.length() == 0) {
            a.fact(a.tr("Sin códigos", "No codes"), a.tr("No hay modelos en esta marca.", "No models in this brand."));
            return;
        }
        for (int i = 0; i < models.length(); i++) {
            final int index = i;
            JSONObject m = models.optJSONObject(i);
            option(a.content, m.optString("name", "Remote " + (i + 1)),
                a.tr("Probar este conjunto", "Test this set"), () -> {
                    modelIndex = index;
                    screen = "trial";
                    render();
                });
        }
        a.button(a.tr("Volver a prueba", "Back to test"), () -> { screen = "trial"; render(); });
    }

    private void trial() {
        JSONObject m = model();
        if (m == null) { models(); return; }
        a.heading(a.tr("Probar mando", "Test remote"), brand + " · " + m.optString("name"));
        a.fact(a.tr("Emisor", "Emitter"), controller.hasInternal() ? controller.internalLabel() : controller.internalLabel() + " · " + controller.externalLabel());
        a.content.addView(a.text(a.tr("Apunta al dispositivo y pulsa la prueba. Si no responde, prueba el siguiente conjunto.",
                "Point at the device and press the test. If it does not respond, try the next set."), 14, false, a.secondary));
        a.space(a.content, 12);
        String trial = m.optString("trial", "Power");
        a.button("▶ " + trial, () -> transmit(m, trial));
        if (!status.isEmpty()) a.fact(a.tr("Último envío", "Last send"), status);
        a.button(a.tr("Funciona · abrir mando", "It works · open remote"), () -> { screen = "remote"; render(); });
        a.button(a.tr("No funciona · siguiente", "Does not work · next"), () -> {
            modelIndex++;
            if (modelIndex >= models.length()) {
                modelIndex = 0;
                status = a.tr("Se han probado los conjuntos de esta marca.", "All sets for this brand were tried.");
                screen = "brands";
                render();
            } else {
                render();
            }
        });
        a.button(a.tr("Ver modelos", "View models"), () -> { screen = "models"; render(); });
        if (!status.isEmpty()) a.fact(a.tr("Estado", "Status"), status);
    }

    private void remote() {
        JSONObject m = model();
        if (m == null) { trial(); return; }
        a.heading(a.tr("Mando", "Remote"), brand + " · " + m.optString("name"));
        JSONObject buttons = m.optJSONObject("buttons");
        if (buttons == null || buttons.length() == 0) {
            a.fact(a.tr("Sin botones", "No buttons"), "");
            return;
        }
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = buttons.keys(); it.hasNext(); ) names.add(it.next());
        names.sort(String.CASE_INSENSITIVE_ORDER);
        for (String name : names) {
            a.button(name, () -> transmit(m, name));
        }
        a.button(a.tr("Volver a prueba", "Back to test"), () -> { screen = "trial"; render(); });
        a.space(a.content, 10);
        a.content.addView(a.text(a.tr("Solo dispositivos propios o con autorización. Los códigos proceden de IRDB y no se han verificado en este aparato.",
                "Owned or authorized devices only. Codes come from IRDB and have not been verified on this unit."), 12, false, a.secondary));
    }

    private void transmit(JSONObject model, String name) {
        JSONObject signal = model.optJSONObject("buttons") == null ? null : model.optJSONObject("buttons").optJSONObject(name);
        if (signal == null) { status = a.tr("Señal no encontrada.", "Signal not found."); a.notice(status); return; }
        JSONArray array = signal.optJSONArray("pattern");
        if (array == null) { status = a.tr("Patrón inválido.", "Invalid pattern."); a.notice(status); return; }
        int[] pattern = new int[array.length()];
        for (int i = 0; i < array.length(); i++) pattern[i] = array.optInt(i);
        if (sending) { a.notice(a.tr("Espera al envío anterior…", "Wait for the previous send…")); return; }
        sending = true;
        status = a.tr("Enviando ", "Sending ") + name + "…";
        final int frequency = signal.optInt("frequency", 38000);
        new Thread(() -> {
            String error = controller.transmit(frequency, pattern);
            final String message = error != null ? error : a.tr("Enviado: ", "Sent: ") + name;
            a.runOnUiThread(() -> { sending = false; status = message; a.notice(message); });
        }, "IrTransmit").start();
    }

    private void copyRemote() {
        a.heading("Copy Remote", a.tr("Necesita un receptor IR externo; el S10 no puede recibir IR por sí solo.",
                "Requires an external IR receiver; the S10 cannot receive IR by itself."));
        a.fact(a.tr("Infrarrojo interno", "Internal infrared"), controller.internalLabel());
        a.fact(a.tr("Externo", "External"), controller.externalLabel());
        a.content.addView(a.text(a.tr("La captura y el aprendizaje se activarán cuando el adaptador conectado exponga un protocolo de recepción conocido. No se inventa un protocolo genérico.",
                "Capture and learning will be enabled when the connected adapter exposes a known receive protocol. No generic protocol is guessed."), 14, false, a.secondary));
        a.button(a.tr("Actualizar estado", "Refresh status"), () -> { controller.refresh(); render(); });
    }

    private void tvBgOne() {
        a.heading("TV-B-Gone", a.tr("Esta versión no emite secuencias indiscriminadas de apagado.",
                "This version does not emit indiscriminate power-off sequences."));
        a.fact(a.tr("Estado", "Status"), a.tr("No disponible por seguridad.", "Unavailable for safety."));
        a.content.addView(a.text(a.tr("La emisión de códigos de encendido/apagado a aparatos cercanos no se activa desde Operator. La base de mandos sí permite probar códigos de un dispositivo propio o autorizado desde Universal remotes.",
                "Broadcasting power codes to nearby devices is not enabled from Operator. The remote database still allows testing codes for an owned or authorized device from Universal remotes."), 14, false, a.secondary));
    }

    private void jammer() {
        a.heading("IR Jammer", a.tr("No implementado.", "Not implemented."));
        a.fact(a.tr("Estado", "Status"), a.tr("Bloqueado por seguridad.", "Blocked for safety."));
        a.content.addView(a.text(a.tr("La interferencia IR intencionada puede afectar a terceros y no forma parte de esta integración. Universal remotes solo emite códigos concretos a un dispositivo que estés probando.",
                "Intentional IR interference can affect third parties and is not part of this integration. Universal remotes only emits concrete codes to a device you are testing."), 14, false, a.secondary));
    }

    private void option(LinearLayout parent, String title, String subtitle, Runnable action) {
        TextView row = a.text(title + (subtitle.isEmpty() ? "" : "\n" + subtitle), 16, true, a.foreground);
        row.setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13));
        row.setLineSpacing(a.dp(4), 1);
        a.card(row, a.surface, 12);
        a.touch(row, title, action);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        a.space(parent, 8);
    }

    private EditText searchField(String hint) {
        EditText field = new EditText(a);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setHintTextColor(a.secondary);
        field.setTextColor(a.foreground);
        field.setPadding(a.dp(14), 0, a.dp(14), 0);
        return field;
    }
}
