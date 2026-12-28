/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026 Lambda Project.
 */
package org.lambdaproject.lambda;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.content.Intent;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Full-screen consent for a browser WebUSB CLI request.
 *  The request id must still be pending in Core; exported so the browser can
 *  start this screen through its already-authorized ADB shell. */
public final class WebCliAuthActivity extends Activity {
    private static final int BG = 0xff0b0b0c;
    private static final int INK = 0xfff4f4f2;
    private static final int MUTED = 0xff9b9b98;
    private static final int FAINT = 0xff6e6e6a;
    private static final int LINE = 0xff26262a;

    private String request;
    private boolean answered;

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        request = getIntent() == null ? null : getIntent().getStringExtra("request");
        if (request == null || request.isEmpty() || request.length() > 80 || !request.matches("[A-Za-z0-9-]+")
                || !pending()) {
            finish();
            return;
        }
        CoreService.cancelWebCliPrompt(this, request);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(build());
        hideSystemBars();
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT < 30) return;
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller == null) return;
        controller.hide(WindowInsets.Type.systemBars());
        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    private View build() {
        String client = safe(getIntent().getStringExtra("client"), 80, "Lambda CLI Web");
        String origin = safe(getIntent().getStringExtra("origin"), 200, "origen no indicado");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(BG);
        root.setPadding(dp(32), dp(48), dp(32), dp(40));

        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_core);
        root.addView(mark, new LinearLayout.LayoutParams(dp(54), dp(54)));
        root.addView(space(30));

        TextView eyebrow = text("LAMBDA CLI  ·  SOLICITUD DE ACCESO", 11, MUTED);
        eyebrow.setLetterSpacing(.16f);
        root.addView(eyebrow);
        root.addView(space(18));

        TextView title = text("El ordenador conectado solicita acceder a CLI web", 29, INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(-.03f);
        title.setLineSpacing(dp(2), 1f);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));
        root.addView(space(20));

        TextView body = text(
            "Cliente: " + client + "\nOrigen declarado (no verificado): " + origin
                + "\n\nPermite que esta sesión del navegador envíe comandos allowlisted a Lambda Core.",
            15, MUTED);
        body.setLineSpacing(dp(5), 1f);
        body.setGravity(Gravity.CENTER);
        root.addView(body, new LinearLayout.LayoutParams(-1, -2));
        root.addView(space(40));

        TextView allow = button("Permitir", true);
        allow.setOnClickListener(v -> answer("allowed"));
        root.addView(allow, new LinearLayout.LayoutParams(-1, dp(58)));
        root.addView(space(12));

        TextView deny = button("Denegar", false);
        deny.setOnClickListener(v -> answer("denied"));
        root.addView(deny, new LinearLayout.LayoutParams(-1, dp(58)));
        root.addView(space(24));

        TextView note = text("La autorización de depuración USB sigue siendo la frontera real. "
            + "Esta pantalla solo permite esta sesión de la CLI web.", 12, FAINT);
        note.setGravity(Gravity.CENTER);
        root.addView(note, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    private static String safe(String value, int max, String fallback) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) clean = fallback;
        return clean.length() > max ? clean.substring(0, max) : clean;
    }

    private TextView text(String value, float size, int colour) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(colour);
        view.setIncludeFontPadding(false);
        return view;
    }

    private View space(int height) {
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(1, dp(height)));
        return gap;
    }

    private TextView button(String label, boolean primary) {
        TextView view = text(label, 17, primary ? 0xff0b0b0c : INK);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setGravity(Gravity.CENTER);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(29));
        if (primary) shape.setColor(INK);
        else { shape.setColor(Color.TRANSPARENT); shape.setStroke(dp(1), LINE); }
        view.setBackground(shape);
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private boolean pending() {
        try {
            Bundle reply = getContentResolver().call(CoreProvider.URI, "web_cli_status",
                new JSONObject().put("request_id", request).toString(), null);
            JSONObject json = new JSONObject(reply.getString("json", "{}"));
            return json.optBoolean("ok") && "pending".equals(json.optString("state"));
        } catch (Exception error) {
            return false;
        }
    }

    private void answer(String verdict) {
        if (answered) return;
        answered = true;
        Intent action = new Intent(this, CoreService.class)
            .setAction("allowed".equals(verdict) ? "web_cli_allow" : "web_cli_deny")
            .putExtra("request", request);
        startService(action);
        CoreService.cancelWebCliPrompt(this, request);
        finish();
    }

    @Override public void onBackPressed() { answer("denied"); }
}
