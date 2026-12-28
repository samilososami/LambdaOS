/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private LinearLayout root;
    LinearLayout content;
    private OperatorUi operator;
    HandshakeUi handshake;
    ApUi ap;
    WpsUi wps;
    private BenchmarkUi benchmark;
    CrackUi cracking;
    VerifiedWifiUi verifiedWifi;
    EnhancerUi enhancer;
    BleSpamUi blespam;
    BadBleUi badble;
    IrUi ir;
    private String page = "home";
    private String jobBack = "category";
    private int category = 0;
    int background, surface, foreground, secondary, divider;
    boolean dark, english;
    private JSONObject snapshot;
    private boolean collecting;
    private final int[] accents = {0xff4F9BA9, 0xff578FCE, 0xffA096BE, 0xffB58D6A, 0xffA2AAAF, 0xffA2AAAF};

    String tr(String es, String en) { return english ? en : es; }
    int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private String[] categories() { return new String[]{"Wi-Fi", "Bluetooth", "USB", "Infrared", tr("Red", "Network"), "Radio", tr("Sistema", "System"), "LEX", "CAN"}; }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("appearance", MODE_PRIVATE);
        if (!prefs.contains("pairing_name")) prefs.edit().putString("pairing_name", "LambdaOperator").apply();
        operator = new OperatorUi(this);
        handshake = new HandshakeUi(this);
        ap = new ApUi(this);
        wps = new WpsUi(this);
        benchmark = new BenchmarkUi(this);
        cracking = new CrackUi(this);
        verifiedWifi = new VerifiedWifiUi(this);
        enhancer = new EnhancerUi(this);
        blespam = new BleSpamUi(this);
        badble = new BadBleUi(this);
        ir = new IrUi(this);
        getSharedPreferences("core", MODE_PRIVATE).edit().putBoolean("enabled", true).apply();
        CoreService.ensure(this);
        // Setup is the source of first-run defaults, never overwrite later app choices.
        if (!prefs.getBoolean("setup_defaults_imported", false)) {
            String layout = Settings.Secure.getString(getContentResolver(), "lambda_layout");
            String theme = Settings.Secure.getString(getContentResolver(), "lambda_theme");
            if (layout != null || theme != null) {
                SharedPreferences.Editor defaults = prefs.edit();
                if (!prefs.contains("icons")) defaults.putBoolean("icons", !"text".equals(layout));
                if (!prefs.contains("theme_mode") && theme != null) defaults.putString("theme_mode", theme);
                if (!prefs.contains("haptics")) defaults.putBoolean("haptics", Settings.System.getInt(getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0);
                defaults.putBoolean("setup_defaults_imported", true).apply();
            }
        }
        if (state != null) {
            handshake.restore(state);
            ap.restore(state);
            enhancer.restore(state);
            blespam.restore(state);
            page = state.getString("page", "home");
            category = state.getInt("category", 0);
            jobBack = state.getString("jobBack", "category");
            if(page.equals("wps")) { wps.id=getPreferences(0).getString("wps_last_job",null);wps.screen=wps.id==null?"intro":"working"; }
        }
        // Core notification deep link: live AP/enhancer tab or the sessions list.
        applyOpenIntent(getIntent());
        render();
    }

    private void applyOpenIntent(Intent intent) {
        if(intent==null)return;
        String open=intent.getStringExtra("open");
        String job=intent.getStringExtra("job");
        if("ap".equals(open)){category=0;page="category";handshake.openAp();if(job!=null&&!job.isEmpty())ap.openLive(job);}
        else if("enhancer".equals(open)){category=0;page="enhancer";enhancer.openLive(job);}
        else if("blespam".equals(open)){category=1;page="blespam";blespam.openLive(job);}
        else if("lex".equals(open)){category=7;page="category";startActivity(new android.content.Intent(this,LexActivity.class));}
        else if("lex_tab".equals(open)){category=7;page="category";}
        else if("sessions".equals(open)){page="sessions";jobBack="sessions";}
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);setIntent(intent);applyOpenIntent(intent);render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", page);
        state.putInt("category", category);
        state.putString("jobBack", jobBack);
        handshake.save(state);
        ap.save(state);
        enhancer.save(state);
        blespam.save(state);
    }

    @Override protected void onDestroy() {
        if(badble!=null)badble.close();
        if(ir!=null)ir.close();
        operator.destroy();
        handshake.destroy();
        ap.destroy();
        enhancer.destroy();
        blespam.destroy();
        wps.destroy();
        benchmark.destroy();
        cracking.destroy();
        verifiedWifi.destroy();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void feedback(View view) {
        if (prefs.getBoolean("haptics", true)) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
    }

    void navigate(String destination) {
        if(destination.equals("job")&&!page.equals("job"))jobBack=page;
        page = destination;
        render();
        content.setAlpha(0f);content.setTranslationY(dp(5));
        content.animate().alpha(1f).translationY(0).setDuration(150).start();
    }

    TextView text(String value, float size, boolean bold, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    void space(LinearLayout parent, int height) {
        parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height)));
    }

    void separator(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(divider);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    void touch(View view, String label, Runnable run) {
        view.setClickable(true);
        view.setFocusable(true);
        view.setContentDescription(label);
        view.setOnClickListener(clicked -> { feedback(clicked); run.run(); });
    }

    void card(View view, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(radius));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x22FFFFFF : 0x18000000), shape, mask));
    }

    void render() {
        if(operator!=null)operator.beforeRender();
        if(handshake!=null)handshake.beforeRender();
        if(ap!=null)ap.beforeRender();
        if(enhancer!=null)enhancer.beforeRender();
        if(blespam!=null)blespam.beforeRender();
        if(wps!=null)wps.beforeRender();
        if(benchmark!=null)benchmark.beforeRender();
        if(cracking!=null)cracking.beforeRender();
        if(verifiedWifi!=null)verifiedWifi.detach();
        english = prefs.getBoolean("english", Locale.getDefault().getLanguage().equals("en"));
        String mode = prefs.getString("theme_mode", Settings.Secure.getString(getContentResolver(), "lambda_theme"));
        dark = mode == null ? prefs.getBoolean("dark", true) : mode.equals("auto")
                ? (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
                : !mode.equals("light");
        background = dark ? 0xff101112 : 0xffF4F4F2;
        surface = dark ? 0xff1D1F20 : 0xffE6E6E3;
        foreground = dark ? 0xffEEEEEC : 0xff18191A;
        secondary = dark ? 0xffA4A7A9 : 0xff626568;
        divider = dark ? 0xff303234 : 0xffD3D5D3;
        root = column();
        root.setBackgroundColor(background);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        header();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        content = column();
        content.setPadding(dp(20), dp(12), dp(20), dp(20));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -1));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        switch (page) {
            case "settings": settings(); break;
            case "developer":case "temperature":case "cracking_tests":case "benchmark":benchmark.render(page);break;
            case "category": if(category<3)operator.category(category);else if(category==3)ir.render();else category(); break;
            case "handshake": handshake.render(); break;
            case "ap": ap.render(); break;
            case "wps": wps.render(); break;
            case "enhancer": enhancer.render(); break;
            case "blespam": blespam.render(); break;
            case "badble": badble.render(); break;
            case "ir": ir.render(); break;
            case "enhancerSettings": enhancerSettings(); break;
            case "bluetoothSettings": bluetoothSettings(); break;
            case "cracking": cracking.render(); break;
            case "job": operator.job(); break;
            case "sessions": operator.sessions(); break;
            case "files": files(); break;
            default: home(); break;
        }
        footer();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        }
        root.requestApplyInsets();
    }

    private void header() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(10), dp(12), dp(12));
        if(!page.equals("home")){
            Glyph back=new Glyph(this,10,foreground);
            bar.addView(back,new LinearLayout.LayoutParams(dp(34),dp(48)));
            touch(back,tr("Volver","Back"),()->{if(!wps.back()&&!handshake.back()&&!ap.back()&&!enhancer.back()&&!blespam.back()&&!badble.back()&&!ir.back()&&!benchmark.back()&&!cracking.back())navigate(page.equals("ir")?"category":page.equals("enhancerSettings")?"settings":page.equals("job")?jobBack:"home");});
        }
        TextView title = text("Lambda", 28, true, foreground);
        bar.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
        title.setGravity(Gravity.CENTER_VERTICAL);
        touch(title, tr("Inicio", "Home"), () -> navigate("home"));
        Glyph gear = new Glyph(this, page.equals("settings") ? 10 : 6, foreground);
        bar.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        card(gear, background, 24);
        touch(gear, page.equals("settings") ? tr("Volver", "Back") : tr("Ajustes", "Settings"),
            () -> navigate(page.equals("settings") ? "home" : "settings"));
        root.addView(bar);
    }

    private void home() {
        TextView core = text(tr("OPERATOR  /  CORE ACTIVO", "OPERATOR  /  CORE ACTIVE"),11,true,secondary);
        core.setLetterSpacing(.12f);content.addView(core);space(content,16);
        String[] names = categories();
        if (prefs.getBoolean("icons", true)) {
            int rows = (names.length + 1) / 2;
            for (int row = 0; row < rows; row++) {
                LinearLayout pair = new LinearLayout(this);
                for (int col = 0; col < 2; col++) {
                    final int index = row * 2 + col;
                    if (index >= names.length) {
                        pair.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1));
                        continue;
                    }
                    LinearLayout tile = column();
                    tile.setGravity(Gravity.CENTER);
                    tile.setPadding(dp(8), dp(12), dp(8), dp(14));
                    tile.setMinimumHeight(dp(128));
                    card(tile, surface, 16);
                    tile.addView(new Glyph(this, index == 7 ? 11 : index == 3 ? 12 : index == 8 ? 3 : index, foreground),
                        new LinearLayout.LayoutParams(dp(64), dp(64)));
                    space(tile, 8);
                    TextView label = text(names[index], 19, true, foreground);
                    label.setGravity(Gravity.CENTER);
                    label.setMaxLines(1);
                    label.setAutoSizeTextTypeUniformWithConfiguration(14, 19, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                    tile.addView(label, new LinearLayout.LayoutParams(-1, dp(26)));
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
                    if (col == 0) params.rightMargin = dp(12);
                    pair.addView(tile, params);
                    touch(tile, names[index], () -> { category = index; navigate("category"); });
                }
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, 0, 1);
                if (row < rows - 1) rowParams.bottomMargin = dp(8);
                content.addView(pair, rowParams);
            }
        } else {
            for (int i = 0; i < names.length; i++) {
                final int index = i;
                TextView row = text(names[i], 38, true, foreground);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinHeight(dp(86));
                card(row, background, 0);
                content.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
                touch(row, names[i], () -> { category = index; navigate("category"); });
                if (i < names.length - 1) separator(content);
            }
        }
    }

    private void footer() {
        separator(root);
        LinearLayout nav = new LinearLayout(this);
        nav.setPadding(dp(16), dp(8), dp(16), dp(8));
        String[] routes = {"home", "sessions", "files"};
        String[] labels = {tr("Herramientas", "Tools"), tr("Sesiones", "Sessions"), tr("Archivos", "Files")};
        for (int i = 0; i < routes.length; i++) {
            final String route = routes[i];
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            boolean active = page.equals(route) || (i == 0 && (page.equals("category") || page.equals("wps") || page.equals("handshake") || page.equals("ap") || page.equals("enhancer") || page.equals("blespam") || page.equals("job")&&!jobBack.equals("sessions"))) || (i==1&&page.equals("job")&&jobBack.equals("sessions"));
            int tint = active ? foreground : secondary;
            item.addView(new Glyph(this, 7 + i, tint), new LinearLayout.LayoutParams(dp(28), dp(28)));
            space(item, 4);
            item.addView(text(labels[i], 11, active, tint));
            nav.addView(item, new LinearLayout.LayoutParams(0, dp(54), 1));
            card(item, background, 12);
            touch(item, labels[i], () -> navigate(route));
        }
        root.addView(nav);
    }

    void heading(String title, String subtitle) {
        content.addView(text(title, 31, true, foreground));
        space(content, 12);
        TextView body = text(subtitle, 15, false, secondary);
        body.setLineSpacing(dp(3), 1);
        content.addView(body);
        space(content, 24);
    }

    void button(String label, Runnable run) {
        TextView button = text(label, 17, true, foreground);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPadding(dp(20), dp(16), dp(20), dp(16));
        button.setMinHeight(dp(56));
        card(button, surface, 12);
        content.addView(button, new LinearLayout.LayoutParams(-1, -2));
        touch(button, label, run);
        space(content, 12);
    }

    void fact(String label, String value) {
        content.addView(text(label, 13, false, secondary));
        space(content, 6);
        TextView body = text(value, 16, false, foreground);
        body.setTextIsSelectable(true);
        content.addView(body);
        space(content, 20);
    }

    private void system() {
        heading(tr("Sistema", "System"), tr("Refrigeración y estado térmico del dispositivo.", "Device cooling and thermal state."));
        double temp = CoolingJob.socTempC();
        fact(tr("Temperatura SoC", "SoC temperature"), temp > 0 ? String.format(Locale.ROOT, "%.1f °C", temp) : tr("No disponible", "Unavailable"));
        button("Smart Ultra Cooling", () -> cooling("smart"));
        button("Ultra Cooling", () -> cooling("ultra"));
        content.addView(text(tr("Pantalla completa. Termina al alcanzar 38 °C o al pulsar Parar. Ultra puede desactivar Wi-Fi/Bluetooth y forzar Doze.",
            "Fullscreen. Ends at 38 °C or via Stop. Ultra may disable Wi-Fi/Bluetooth and force Doze."), 13, false, secondary));
    }

    private void cooling(String mode) {
        worker.execute(() -> {
            boolean apRunning = false;
            try {
                Bundle b = getContentResolver().call(CoreProvider.URI, "list", new JSONObject().put("include_hidden", true).toString(), null);
                JSONArray jobs = new JSONObject(b.getString("json")).optJSONArray("jobs");
                for (int i = 0; jobs != null && i < jobs.length(); i++) {
                    JSONObject job = jobs.optJSONObject(i);
                    if (job != null && "radio.ap".equals(job.optString("tool"))
                        && ("running".equals(job.optString("state")) || "queued".equals(job.optString("state")))) { apRunning = true; break; }
                }
            } catch (Exception ignored) {}
            boolean flag = apRunning;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!flag) { startCooling(mode); return; }
                new AlertDialog.Builder(this)
                    .setTitle(tr("AP activo", "AP running"))
                    .setMessage(tr("El worker está ocupado con el AP. Detén el AP antes de iniciar la refrigeración.",
                        "The worker is busy with the AP. Stop the AP before starting cooling."))
                    .setPositiveButton(tr("Entendido", "OK"), null)
                    .show();
            });
        });
    }

    private void startCooling(String mode) {
        startActivity(new android.content.Intent(this, CoolingActivity.class).putExtra("mode", mode).putExtra("target_c", 38));
    }

    private void lex() {
        heading("LEX", tr("Escritorio Kali XFCE en el móvil.", "Kali XFCE desktop on the phone."));
        button(tr("Abrir escritorio", "Open desktop"), () -> startActivity(new android.content.Intent(this, LexActivity.class)));
        button(tr("Detener escritorio", "Stop desktop"), this::stopLex);
        button(tr("Monitor USB-C", "USB-C monitor"), () -> startActivity(new android.content.Intent(this, LexMonitorActivity.class)));
        button(tr("Pantalla inalámbrica", "Wireless display"), () -> startActivity(new android.content.Intent(this, LexWirelessActivity.class)));
        content.addView(text(tr("Se abre en horizontal y tarda unos segundos. Toca y arrastra para el ratón; al tocar el escritorio aparece el teclado de Android. Volver cierra el visor y deja el escritorio activo.",
            "Opens in landscape and takes a few seconds. Tap and drag for the pointer; tapping the desktop brings up the Android keyboard. Back closes the viewer and leaves the desktop running."), 13, false, secondary));
        content.addView(text(tr("Web por ADB: en el PC ejecuta node alpha/web/lex-dashboard/server.mjs y abre http://127.0.0.1:7788.",
            "Web over ADB: on the PC run node alpha/web/lex-dashboard/server.mjs and open http://127.0.0.1:7788."), 13, false, secondary));
    }

    private void stopLex() {
        worker.execute(() -> {
            String message;
            try {
                JSONObject request = new JSONObject().put("tool", "system.desktop")
                    .put("args", new JSONObject().put("action", "stop"))
                    .put("request_id", java.util.UUID.randomUUID().toString());
                Bundle b = getContentResolver().call(CoreProvider.URI, "submit", request.toString(), null);
                JSONObject r = new JSONObject(b.getString("json"));
                message = r.optBoolean("ok") ? tr("Deteniendo escritorio", "Stopping desktop")
                    : r.optString("detail", r.optString("error", "Error"));
            } catch (Exception e) {
                message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            String text = message;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void category() {
        if (category == 6) { system(); return; }
        if (category == 7) { lex(); return; }
        heading(categories()[category], tr("Información y acceso a herramientas", "Information and tool access"));
        if (snapshot == null) {
            content.addView(text(tr("Leyendo el dispositivo…", "Reading the device…"), 16, false, secondary));
            collect(false);
            return;
        }
        JSONObject features = snapshot.optJSONObject("features");
        if (category == 0) {
            fact(tr("Hardware Wi-Fi", "Wi-Fi hardware"), supported(features.optBoolean("wifi")));
            int state = snapshot.optInt("wifiState", -1);
            fact(tr("Estado", "State"), state == 3 ? tr("Activado", "Enabled") : state == 1 ? tr("Desactivado", "Disabled") : tr("En transición o no disponible", "Transitioning or unavailable"));
            button(tr("Ajustes de Wi-Fi", "Wi-Fi settings"), () -> settingsIntent(Settings.ACTION_WIFI_SETTINGS));
        } else if (category == 1) {
            fact("Bluetooth", supported(features.optBoolean("bluetooth")));
            fact("Bluetooth LE", supported(features.optBoolean("bluetoothLE")));
            button(tr("Ajustes de Bluetooth", "Bluetooth settings"), () -> settingsIntent(Settings.ACTION_BLUETOOTH_SETTINGS));
        } else if (category == 2) {
            fact("USB host", supported(features.optBoolean("usbHost")));
            JSONArray devices = snapshot.optJSONArray("usbDevices");
            fact(tr("Dispositivos USB conectados", "Connected USB devices"), Integer.toString(devices.length()));
            for (int i = 0; i < devices.length(); i++) {
                JSONObject device = devices.optJSONObject(i);
                fact(device.optString("name", "USB"), String.format(Locale.ROOT, "%04x:%04x · %d interfaces",
                    device.optInt("vendorId"), device.optInt("productId"), device.optInt("interfaceCount")));
            }
        } else if (category == 4) {
            JSONArray networks = snapshot.optJSONArray("networks");
            fact(tr("Redes visibles para Android", "Networks visible to Android"), Integer.toString(networks.length()));
            for (int i = 0; i < networks.length(); i++) {
                JSONObject network = networks.optJSONObject(i);
                String label = network.optString("interface", tr("Interfaz", "Interface"));
                String kind = network.optBoolean("wifi") ? "Wi-Fi" : network.optBoolean("cellular") ? tr("Móvil", "Cellular") : "Ethernet / VPN";
                fact(label, kind);
            }
        } else {
            fact(tr("Adaptador", "Adapter"), tr("La detección específica se integrará con Lambda Core.", "Device-specific detection will be integrated with Lambda Core."));
        }
        button(tr("Abrir NetHunter", "Open NetHunter"), () -> openPackage("com.offsec.nethunter"));
        button(tr("Actualizar información", "Refresh information"), () -> collect(false));
        space(content, 8);
        content.addView(text(tr("El control guiado de herramientas se incorporará en las próximas alphas.",
            "Guided tool control will be added in the next alphas."), 13, false, secondary));
    }

    private String supported(boolean present) { return present ? tr("Detectado", "Detected") : tr("No anunciado por Android", "Not reported by Android"); }

    private void settingsIntent(String action) {
        try { startActivity(new Intent(action)); }
        catch (Exception unavailable) { notice(tr("Este ajuste no está disponible.", "This setting is unavailable.")); }
    }

    private void openPackage(String name) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(name);
        if (launch == null) {
            notice(tr("Esta aplicación no está instalada.", "This application is not installed."));
            return;
        }
        startActivity(launch);
    }

    private void sessions() {
        heading(tr("Sesiones", "Sessions"), tr("Diagnósticos locales del dispositivo.", "Local device diagnostics."));
        button(tr("Crear diagnóstico", "Create diagnostic"), () -> collect(true));
        button(tr("Abrir terminal NetHunter", "Open NetHunter terminal"), () -> openPackage("com.offsec.nhterm"));
        if (snapshot != null) {
            space(content, 12);
            fact(tr("Dispositivo", "Device"), snapshot.optString("model") + " · " + snapshot.optString("device"));
            fact("Android", snapshot.optString("android"));
            fact("Kernel", snapshot.optString("kernel"));
            fact(tr("Memoria disponible / total", "Available / total memory"), gib(snapshot.optLong("memoryAvailableBytes")) + " / " + gib(snapshot.optLong("memoryTotalBytes")));
            fact(tr("Almacenamiento disponible", "Available storage"), gib(snapshot.optLong("storageAvailableBytes")));
        }
    }

    private String gib(long bytes) { return String.format(Locale.getDefault(), "%.2f GiB", bytes / (1024d * 1024 * 1024)); }

    private void collect(boolean save) {
        if (collecting) return;
        collecting = true;
        worker.execute(() -> {
            try {
                JSONObject data = HardwareSnapshot.collect(getApplicationContext());
                if (save) {
                    String filename = "diagnostic-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date()) + ".json";
                    try (FileOutputStream out = openFileOutput(filename, MODE_PRIVATE)) {
                        out.write(data.toString(2).getBytes(StandardCharsets.UTF_8));
                    }
                }
                runOnUiThread(() -> {
                    collecting = false;
                    if (isFinishing() || isDestroyed()) return;
                    snapshot = data;
                    render();
                    if (save) notice(tr("Diagnóstico guardado en Archivos.", "Diagnostic saved in Files."));
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    collecting = false;
                    if (!isFinishing() && !isDestroyed()) notice(tr("No se pudo leer el diagnóstico: ", "Could not read diagnostic: ") + error.getClass().getSimpleName());
                });
            }
        });
    }

    private File[] diagnostics() {
        File[] files = getFilesDir().listFiles((folder, name) -> name.startsWith("diagnostic-") && name.endsWith(".json"));
        if (files == null) return new File[0];
        java.util.Arrays.sort(files, (left, right) -> right.getName().compareTo(left.getName()));
        return files;
    }

    private void files() {
        heading(tr("Archivos", "Files"), tr("Solo en este dispositivo. Tú decides qué exportar.", "Only on this device. You choose what to export."));
        button(tr("Informes de auditoría", "Audit reports"), () -> navigate("sessions"));
        File[] files = diagnostics();
        if (files.length == 0) {
            content.addView(text(tr("Aún no hay diagnósticos guardados.", "No saved diagnostics yet."), 16, false, secondary));
            space(content, 20);
            button(tr("Crear el primero", "Create the first one"), () -> collect(true));
            return;
        }
        for (File file : files) {
            button(file.getName().replace("diagnostic-", "").replace(".json", ""), () -> export(file));
        }
    }

    private void export(File file) {
        prefs.edit().putString("export", file.getName()).apply();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.setType("application/json");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_TITLE, file.getName());
        startActivityForResult(intent, 20);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(handshake.activityResult(request,result,data))return;
        if(ap.activityResult(request,result,data))return;
        if(cracking.activityResult(request,result,data))return;
        if(badble.activityResult(request,result,data))return;
        if(operator.onActivityResult(request,result,data))return;
        if (request != 20 || result != RESULT_OK || data == null || data.getData() == null) return;
        String filename = prefs.getString("export", "");
        if (!filename.matches("diagnostic-[0-9-]+\\.json")) return;
        try (java.io.FileInputStream input = openFileInput(filename);
             OutputStream output = getContentResolver().openOutputStream(data.getData())) {
            if (output == null) throw new java.io.IOException("No output stream");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            notice(tr("Exportado.", "Exported."));
        } catch (Exception failure) {
            notice(tr("No se pudo exportar.", "Could not export."));
        }
    }

    private void settings() {
        heading(tr("Ajustes", "Settings"), "LambdaOS · 0.1 alpha");
        toggle(tr("Iconos y etiquetas", "Icons and labels"), "icons", true);
        toggle(tr("Respuesta háptica", "Haptic feedback"), "haptics", true);
        toggle("English", "english", Locale.getDefault().getLanguage().equals("en"));
        space(content, 24);
        String appVersion="—";try{appVersion=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
        fact(tr("Versión de Lambda", "Lambda version"), appVersion+" · Core API v1");
        button(tr("Permisos de auditoría", "Audit permissions"), () -> operator.permissions());
        button(tr("Wi-Fi en segundo plano", "Background Wi-Fi"), () -> operator.backgroundPermission());
        button("Bluetooth", () -> navigate("bluetoothSettings"));
        button("LambdaEnhancer", () -> navigate("enhancerSettings"));
        button("Developer mode", () -> navigate("developer"));
        fact("Lamb AI Agent", tr("Pendiente de integración", "Integration pending"));
        content.addView(text("the system for hacking systems.", 14, false, secondary));
    }

    private void enhancerSettings() {
        heading("LambdaEnhancer", tr("Repite una red propia o autorizada con la antena interna; los clientes comparten la conexión de origen.",
            "Repeats an owned or authorized network with the internal antenna; clients share the upstream connection."));
        SharedPreferences settings = getPreferences(0);
        content.addView(text(tr("SSID del AP", "AP SSID"), 13, false, secondary));
        space(content, 6);
        EditText ssid = enhancerField(settings.getString("enhancer_ssid", "LambdaEnhanced"), tr("Nombre de la red", "Network name"));
        ssid.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        content.addView(ssid, new LinearLayout.LayoutParams(-1, -2));
        space(content, 14);
        content.addView(text(tr("Contraseña del AP", "AP password"), 13, false, secondary));
        space(content, 6);
        EditText pass = enhancerField(settings.getString("enhancer_passphrase", ""), tr("8-63 caracteres imprimibles", "8-63 printable characters"));
        pass.setFilters(new InputFilter[]{new InputFilter.LengthFilter(63)});
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setTransformationMethod(PasswordTransformationMethod.getInstance());
        pass.setSaveEnabled(false);
        pass.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(pass, new LinearLayout.LayoutParams(-1, -2));
        space(content, 12);
        Switch open = new Switch(this);
        open.setText(tr("Abierto", "Open"));
        open.setTextColor(foreground);
        open.setTextSize(16);
        open.setChecked(settings.getBoolean("enhancer_open", false));
        open.setPadding(0, dp(12), 0, dp(12));
        boolean openNow = open.isChecked();
        pass.setEnabled(!openNow);
        pass.setAlpha(openNow ? .45f : 1f);
        open.setOnCheckedChangeListener((view, checked) -> {
            feedback(view);
            pass.setEnabled(!checked);
            pass.setAlpha(checked ? .45f : 1f);
        });
        content.addView(open, new LinearLayout.LayoutParams(-1, -2));
        Switch reveal = new Switch(this);
        reveal.setText(tr("Mostrar contraseña", "Show password"));
        reveal.setTextColor(foreground);
        reveal.setTextSize(16);
        reveal.setPadding(0, dp(12), 0, dp(12));
        reveal.setOnCheckedChangeListener((view, checked) -> {
            feedback(view);
            pass.setTransformationMethod(checked ? null : PasswordTransformationMethod.getInstance());
        });
        content.addView(reveal, new LinearLayout.LayoutParams(-1, -2));
        separator(content);
        space(content, 16);
        button(tr("Guardar", "Save"), () -> {
            String name = ssid.getText().toString();
            String secret = pass.getText().toString();
            boolean isOpen = open.isChecked();
            SharedPreferences.Editor edit = settings.edit();
            if (name.isEmpty()) {
                // Deletion path: no keys means the built-in SSID and a generated key apply again.
                edit.remove("enhancer_ssid").remove("enhancer_passphrase").remove("enhancer_open").apply();
                notice(tr("Configuración borrada.", "Configuration cleared."));
                render();
                return;
            }
            byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 32 || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0 || name.indexOf('\0') >= 0) {
                notice(tr("El SSID debe tener entre 1 y 32 bytes UTF-8, sin saltos de línea ni NUL.",
                    "The SSID must be 1-32 UTF-8 bytes, without newlines or NUL."));
                return;
            }
            if (!isOpen && !secret.matches("[\\x20-\\x7e]{8,63}")) {
                notice(tr("La contraseña debe tener entre 8 y 63 caracteres imprimibles.",
                    "The password must have 8-63 printable characters."));
                return;
            }
            edit.putString("enhancer_ssid", name).putBoolean("enhancer_open", isOpen);
            if (isOpen) edit.remove("enhancer_passphrase");
            else edit.putString("enhancer_passphrase", secret);
            edit.apply();
            notice(tr("Guardado.", "Saved."));
            render();
        });
    }

    private void bluetoothSettings() {
        heading("Bluetooth", tr("Nombre que otros dispositivos ven al emparejar. Por defecto LambdaOperator.",
            "Name other devices see when pairing. LambdaOperator by default."));
        String saved = prefs.getString("pairing_name", "LambdaOperator");
        String current = "";
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter != null) current = adapter.getName();
        } catch (SecurityException ignored) {}
        fact(tr("Nombre visible actual", "Current visible name"), current == null || current.isEmpty() ? "—" : current);
        space(content, 16);
        EditText field = enhancerField(saved, "LambdaOperator");
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        content.addView(field, new LinearLayout.LayoutParams(-1, -2));
        space(content, 12);
        button(tr("Guardar nombre", "Save name"), () -> {
            String name = field.getText().toString().trim();
            if (name.isEmpty() || name.length() > 32 || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0 || name.indexOf('\0') >= 0) {
                notice(tr("El nombre debe tener entre 1 y 32 caracteres, sin saltos de línea.",
                    "The name must be 1-32 characters, without line breaks."));
                return;
            }
            prefs.edit().putString("pairing_name", name).apply();
            worker.execute(() -> {
                String result = applyPairingName();
                runOnUiThread(() -> notice(result));
            });
        });
        button(tr("Restaurar LambdaOperator", "Restore LambdaOperator"), () -> {
            prefs.edit().putString("pairing_name", "LambdaOperator").apply();
            field.setText("LambdaOperator");
            worker.execute(() -> {
                String result = applyPairingName();
                runOnUiThread(() -> notice(result));
            });
        });
    }

    /** Applies the saved adapter name; it is also re-applied on resume because the
     *  controller forgets it when Bluetooth is turned off or the stack restarts. */
    private String applyPairingName() {
        String name = prefs.getString("pairing_name", "LambdaOperator");
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) return tr("No hay adaptador Bluetooth.", "No Bluetooth adapter.");
            if (!adapter.isEnabled()) return tr("Activa Bluetooth para aplicar el nombre.", "Turn Bluetooth on to apply the name.");
            if (name.equals(adapter.getName())) return tr("Nombre sin cambios.", "Name unchanged.");
            return adapter.setName(name) ? tr("Nombre actualizado.", "Name updated.") : tr("No se pudo cambiar el nombre.", "Could not change the name.");
        } catch (SecurityException e) {
            return tr("Falta el permiso de Bluetooth.", "Bluetooth permission is missing.");
        } catch (Exception e) {
            return tr("No se pudo cambiar el nombre: ", "Could not change the name: ") + e.getClass().getSimpleName();
        }
    }

    private EditText enhancerField(String value, String hint) {
        EditText field = new EditText(this);
        field.setText(value);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setTextColor(foreground);
        field.setHintTextColor(secondary);
        field.setTextSize(16);
        field.setPadding(dp(14), dp(14), dp(14), dp(14));
        card(field, surface, 10);
        return field;
    }

    private void toggle(String label, String key, boolean fallback) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setTextColor(foreground);
        control.setTextSize(17);
        control.setMinHeight(dp(62));
        control.setChecked(prefs.getBoolean(key, fallback));
        control.setPadding(0, dp(12), 0, dp(12));
        content.addView(control, new LinearLayout.LayoutParams(-1, -2));
        control.setOnCheckedChangeListener((button, checked) -> {
            feedback(button);
            prefs.edit().putBoolean(key, checked).apply();
            render();
        });
        separator(content);
    }

    void notice(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);operator.permissionsResult(r);}
    boolean isHandshake(){return page.equals("handshake");}
    boolean isAp(){return page.equals("ap");}
    boolean isWps(){return page.equals("wps");}
    boolean isEnhancer(){return page.equals("enhancer");}
    boolean isBleSpam(){return page.equals("blespam");}
    boolean isBadBle(){return page.equals("badble");}
    void showBluetoothCategory(){category=1;navigate("category");}
    @Override protected void onResume(){super.onResume();if(worker!=null&&!isBadBle())worker.execute(this::applyPairingName);if(operator!=null)operator.resume();if(handshake!=null)handshake.resume();if(ap!=null)ap.resume();if(enhancer!=null)enhancer.resume();if(blespam!=null)blespam.resume();if(badble!=null)badble.resume();if(wps!=null)wps.resume();if(benchmark!=null)benchmark.resume();if(cracking!=null)cracking.resume();if(verifiedWifi!=null)verifiedWifi.resume();}
    @Override protected void onPause(){if(operator!=null)operator.pause();if(handshake!=null)handshake.pause();if(ap!=null)ap.pause();if(enhancer!=null)enhancer.pause();if(blespam!=null)blespam.pause();if(wps!=null)wps.pause();if(benchmark!=null)benchmark.pause();if(cracking!=null)cracking.pause();if(verifiedWifi!=null)verifiedWifi.pause();super.onPause();}

    @Override public void onBackPressed() {
        if(wps.back())return;
        if(handshake.back())return;
        if(ap.back())return;
        if(enhancer.back())return;
        if(blespam.back())return;
        if(badble.back())return;
        if(ir.back())return;
        if(page.equals("badble")||page.equals("ir")){navigate("category");return;}
        if(page.equals("enhancerSettings")||page.equals("bluetoothSettings")){navigate("settings");return;}
        if(benchmark.back())return;
        if(cracking.back())return;
        if (page.equals("job")) navigate(jobBack);
        else if (!page.equals("home")) navigate("home");
        else super.onBackPressed();
    }
}
