package com.muse.reflex;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Muse Reflex UI: ARC-style structure (status banner on top, section
 *  cards, bottom nav Server / Settings / About) with a restrained,
 *  product-grade dark theme: one accent, flat surfaces with hairline
 *  borders, uniform line icons, consistent 4dp spacing scale. */
public class MainActivity extends Activity {
    // palette — single accent, neutrals do the work
    static final int BG = 0xFF101216, CARD = 0xFF171A21, CARD2 = 0xFF1F232D;
    static final int BORDER = 0xFF262B36;
    static final int TEXT = 0xFFF2F4F7, MUTED = 0xFF9AA3B2, ACCENT = 0xFF6E8CF5;
    static final int ICON_TINT = 0xFF93A7D4, ICON_BG = 0xFF1D2436;
    static final int BLUE = 1, AMBER = 2, TEAL = 3,
            PURPLE = 4, CYAN = 5, PINK = 6,
            GREEN = 0xFF3FB27F, ORANGE = 7, INDIGO = 8,
            RED = 0xFFE5534B;

    private TextView status, tokenView, connInfo, authBanner, serviceStatus, bannerStatus;
    private LinearLayout serverPage, settingsPage, aboutPage, browserPage;
    private Button navServer, navSettings, navAbout, navBrowser;
    private Switch studySwitch, browserSwitch, thirdSwitch, cameraSwitch;
    private final Switch[] extraSwitch = new Switch[3];
    private TextView studyStatus, browserStatus, thirdStatus, cameraStatus;
    private final TextView[] extraStatus = new TextView[3];
    private TextView browserAccounts, browserHistoryView;
    private boolean panelSwitchSync = false;
    private boolean tokenShown = false;
    // Fast Mode live status views, refreshed once a second while open.
    private final java.util.Map<String, TextView> fastStatus =
            new java.util.HashMap<>();
    private final java.util.Map<String, Switch> fastSwitches =
            new java.util.HashMap<>();
    private final android.os.Handler fastTicker =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean fastTickerRunning = false;
    private final Runnable fastTick = new Runnable() {
        @Override public void run() {
            refreshFastStatus();
            if (browserPage != null
                    && browserPage.getVisibility() == View.VISIBLE
                    && studySwitch != null) {
                syncSwitch(studySwitch, ServerService.studyPanelOn);
                syncSwitch(thirdSwitch, ServerService.thirdPanelOn);
                syncSwitch(browserSwitch, ServerService.browserPanelOn);
                syncSwitch(cameraSwitch, ServerService.cameraPanelOn);
                for (int i=0;i<3;i++) syncSwitch(extraSwitch[i],
                        ServerService.extraPanelOn[i]);
            }
            fastTicker.postDelayed(this, 1000);
        }
    };

    /** Flat tinted chip with a uniform-weight line icon (one icon set). */
    static class IconView extends View {
        final int color; final String kind;
        IconView(Context c, int color, String kind) {
            super(c); this.color = color; this.kind = kind;
        }
        @Override protected void onMeasure(int w, int h) {
            int s = (int) (40 * getResources().getDisplayMetrics().density);
            setMeasuredDimension(s, s);
        }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), u = w / 64f;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ICON_BG);
            bg.setCornerRadius(10 * u);
            bg.setBounds(0, 0, (int) w, (int) h);
            bg.draw(cv);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(ICON_TINT); p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.4f * u); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
            f.setColor(ICON_TINT); f.setStyle(Paint.Style.FILL);
            float cx = w / 2, cy = h / 2;
            switch (kind) {
                case "gear": // General
                    cv.drawCircle(cx, cy, 7 * u, p);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        cv.drawLine(cx + (float) Math.cos(a) * 10 * u,
                                cy + (float) Math.sin(a) * 10 * u,
                                cx + (float) Math.cos(a) * 14 * u,
                                cy + (float) Math.sin(a) * 14 * u, p);
                    }
                    cv.drawCircle(cx, cy, 2.6f * u, f); break;
                case "key": // Access
                    cv.drawCircle(cx - 7 * u, cy - 4 * u, 7 * u, p);
                    cv.drawLine(cx - 2 * u, cy + 1 * u, cx + 12 * u, cy + 12 * u, p);
                    cv.drawLine(cx + 7 * u, cy + 7 * u, cx + 12 * u, cy + 3 * u, p);
                    cv.drawLine(cx + 11 * u, cy + 11 * u, cx + 15 * u, cy + 7 * u, p); break;
                case "shield": // Security
                    android.graphics.Path sp = new android.graphics.Path();
                    sp.moveTo(cx, cy - 15 * u);
                    sp.lineTo(cx + 12 * u, cy - 10 * u);
                    sp.lineTo(cx + 12 * u, cy + 2 * u);
                    sp.quadTo(cx + 12 * u, cy + 12 * u, cx, cy + 16 * u);
                    sp.quadTo(cx - 12 * u, cy + 12 * u, cx - 12 * u, cy + 2 * u);
                    sp.lineTo(cx - 12 * u, cy - 10 * u);
                    sp.close(); cv.drawPath(sp, p);
                    cv.drawLine(cx - 5 * u, cy, cx - 1 * u, cy + 5 * u, p);
                    cv.drawLine(cx - 1 * u, cy + 5 * u, cx + 6 * u, cy - 5 * u, p); break;
                case "eye": // Privacy
                    android.graphics.Path ep = new android.graphics.Path();
                    ep.moveTo(cx - 16 * u, cy);
                    ep.quadTo(cx, cy - 15 * u, cx + 16 * u, cy);
                    ep.quadTo(cx, cy + 15 * u, cx - 16 * u, cy);
                    cv.drawPath(ep, p);
                    cv.drawCircle(cx, cy, 5.5f * u, f); break;
                case "cloud": // Tunnel
                    cv.drawArc(new RectF(cx - 15 * u, cy - 6 * u, cx - 1 * u, cy + 10 * u),
                            90, 180, false, p);
                    cv.drawArc(new RectF(cx - 9 * u, cy - 13 * u, cx + 7 * u, cy + 3 * u),
                            180, 180, false, p);
                    cv.drawArc(new RectF(cx + 1 * u, cy - 6 * u, cx + 15 * u, cy + 10 * u),
                            270, 180, false, p);
                    cv.drawLine(cx - 8 * u, cy + 10 * u, cx + 8 * u, cy + 10 * u, p); break;
                case "wrench": // MCP Tools
                    cv.drawArc(new RectF(cx - 13 * u, cy - 15 * u, cx + 3 * u, cy + 1 * u),
                            40, 280, false, p);
                    cv.drawLine(cx - 2 * u, cy - 2 * u, cx + 13 * u, cy + 13 * u, p);
                    p.setStrokeWidth(6 * u);
                    cv.drawLine(cx + 8 * u, cy + 8 * u, cx + 14 * u, cy + 14 * u, p); break;
                case "terminal": // Shell
                    cv.drawRoundRect(new RectF(cx - 16 * u, cy - 12 * u,
                            cx + 16 * u, cy + 12 * u), 5 * u, 5 * u, p);
                    cv.drawLine(cx - 10 * u, cy - 5 * u, cx - 4 * u, cy, p);
                    cv.drawLine(cx - 4 * u, cy, cx - 10 * u, cy + 5 * u, p);
                    cv.drawLine(cx, cy + 6 * u, cx + 9 * u, cy + 6 * u, p); break;
                case "lock": // Permissions
                    cv.drawRoundRect(new RectF(cx - 11 * u, cy - 2 * u,
                            cx + 11 * u, cy + 14 * u), 4 * u, 4 * u, p);
                    cv.drawArc(new RectF(cx - 7 * u, cy - 14 * u, cx + 7 * u, cy + 2 * u),
                            180, 180, false, p);
                    cv.drawCircle(cx, cy + 6 * u, 3 * u, f); break;
                case "folder": // Storage
                    android.graphics.Path fp = new android.graphics.Path();
                    fp.moveTo(cx - 15 * u, cy - 10 * u);
                    fp.lineTo(cx - 4 * u, cy - 10 * u);
                    fp.lineTo(cx - 1 * u, cy - 5 * u);
                    fp.lineTo(cx + 15 * u, cy - 5 * u);
                    fp.lineTo(cx + 15 * u, cy + 12 * u);
                    fp.lineTo(cx - 15 * u, cy + 12 * u);
                    fp.close(); cv.drawPath(fp, p); break;
                case "server":
                    cv.drawRoundRect(new RectF(cx - 15 * u, cy - 14 * u,
                            cx + 15 * u, cy - 2 * u), 4 * u, 4 * u, p);
                    cv.drawRoundRect(new RectF(cx - 15 * u, cy + 2 * u,
                            cx + 15 * u, cy + 14 * u), 4 * u, 4 * u, p);
                    cv.drawCircle(cx - 9 * u, cy - 8 * u, 2.4f * u, f);
                    cv.drawCircle(cx - 9 * u, cy + 8 * u, 2.4f * u, f); break;
                case "bolt": // Instant commands
                    android.graphics.Path bp = new android.graphics.Path();
                    bp.moveTo(cx + 3 * u, cy - 16 * u);
                    bp.lineTo(cx - 9 * u, cy + 2 * u);
                    bp.lineTo(cx - 1 * u, cy + 2 * u);
                    bp.lineTo(cx - 3 * u, cy + 16 * u);
                    bp.lineTo(cx + 9 * u, cy - 2 * u);
                    bp.lineTo(cx + 1 * u, cy - 2 * u);
                    bp.close(); cv.drawPath(bp, p); break;
                case "list": // Line-by-line commands
                    for (int i = -1; i <= 1; i++) {
                        cv.drawCircle(cx - 12 * u, cy + i * 10 * u, 2.4f * u, f);
                        cv.drawLine(cx - 5 * u, cy + i * 10 * u,
                                cx + 14 * u, cy + i * 10 * u, p);
                    } break;
                case "check": // Fast check
                    cv.drawCircle(cx, cy, 14 * u, p);
                    cv.drawLine(cx - 6 * u, cy, cx - 1 * u, cy + 6 * u, p);
                    cv.drawLine(cx - 1 * u, cy + 6 * u, cx + 7 * u, cy - 6 * u, p);
                    break;
                case "octagon": // Stop all
                    android.graphics.Path op = new android.graphics.Path();
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI / 8 + i * Math.PI / 4;
                        float x = cx + (float) Math.cos(a) * 15 * u;
                        float y = cy + (float) Math.sin(a) * 15 * u;
                        if (i == 0) op.moveTo(x, y); else op.lineTo(x, y);
                    }
                    op.close(); cv.drawPath(op, p);
                    cv.drawLine(cx - 7 * u, cy, cx + 7 * u, cy, p); break;
                case "play": // Dry run
                    android.graphics.Path pp = new android.graphics.Path();
                    pp.moveTo(cx - 8 * u, cy - 13 * u);
                    pp.lineTo(cx + 13 * u, cy);
                    pp.lineTo(cx - 8 * u, cy + 13 * u);
                    pp.close(); cv.drawPath(pp, p); break;
                case "planner": // Planner mode: route through steps
                    cv.drawCircle(cx - 12 * u, cy + 12 * u, 4 * u, p);
                    cv.drawCircle(cx + 12 * u, cy - 12 * u, 4 * u, p);
                    cv.drawCircle(cx - 2 * u, cy - 2 * u, 3 * u, f);
                    android.graphics.Path rp = new android.graphics.Path();
                    rp.moveTo(cx - 9 * u, cy + 9 * u);
                    rp.quadTo(cx + 6 * u, cy + 8 * u, cx - 2 * u, cy - 2 * u);
                    rp.quadTo(cx - 8 * u, cy - 10 * u, cx + 8 * u, cy - 11 * u);
                    cv.drawPath(rp, p); break;
                case "session": // Continuous session: linked arrows
                    cv.drawArc(new RectF(cx - 14 * u, cy - 14 * u,
                            cx + 14 * u, cy + 14 * u), -40, 250, false, p);
                    android.graphics.Path ah = new android.graphics.Path();
                    ah.moveTo(cx + 13 * u, cy - 9 * u);
                    ah.lineTo(cx + 6 * u, cy - 12 * u);
                    ah.lineTo(cx + 11 * u, cy - 3 * u);
                    ah.close(); cv.drawPath(ah, f);
                    cv.drawCircle(cx, cy, 3 * u, f); break;
                case "clock": // Fast wait
                    cv.drawCircle(cx, cy, 14 * u, p);
                    cv.drawLine(cx, cy, cx, cy - 9 * u, p);
                    cv.drawLine(cx, cy, cx + 7 * u, cy + 4 * u, p);
                    cv.drawCircle(cx, cy, 2.2f * u, f); break;
                case "micoff": // Early start unavailable
                    cv.drawRoundRect(new RectF(cx - 5 * u, cy - 15 * u,
                            cx + 5 * u, cy + 3 * u), 5 * u, 5 * u, p);
                    cv.drawArc(new RectF(cx - 11 * u, cy - 8 * u,
                            cx + 11 * u, cy + 10 * u), 0, 180, false, p);
                    cv.drawLine(cx, cy + 10 * u, cx, cy + 15 * u, p);
                    cv.drawLine(cx - 13 * u, cy - 13 * u, cx + 13 * u, cy + 13 * u, p);
                    break;
                case "globe": // Browser
                    cv.drawCircle(cx, cy, 15 * u, p);
                    cv.drawLine(cx - 15 * u, cy, cx + 15 * u, cy, p);
                    cv.drawArc(new RectF(cx - 7 * u, cy - 15 * u,
                            cx + 7 * u, cy + 15 * u), 90, 180, false, p);
                    cv.drawArc(new RectF(cx - 7 * u, cy - 15 * u,
                            cx + 7 * u, cy + 15 * u), 270, 180, false, p);
                    break;
                case "panel": // Panels: two rounded windows
                    cv.drawRoundRect(new RectF(cx - 16 * u, cy - 12 * u,
                            cx - 2 * u, cy + 12 * u), 4 * u, 4 * u, p);
                    cv.drawRoundRect(new RectF(cx + 2 * u, cy - 12 * u,
                            cx + 16 * u, cy + 12 * u), 4 * u, 4 * u, p);
                    break;
                default: // info
                    cv.drawCircle(cx, cy, 14 * u, p);
                    cv.drawCircle(cx, cy - 6 * u, 2.6f * u, f);
                    cv.drawLine(cx, cy - 1 * u, cx, cy + 8 * u, p); break;
            }
        }
    }


    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radiusDp));
        return g;
    }
    private GradientDrawable bordered(int color, int radiusDp) {
        GradientDrawable g = rounded(color, radiusDp);
        g.setStroke(Math.max(1, dp(1)), BORDER);
        return g;
    }
    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(android.graphics.Typeface.create(
                size >= 16 ? "sans-serif-medium" : "sans-serif",
                android.graphics.Typeface.NORMAL));
        t.setLineSpacing(0, 1.25f);
        return t;
    }
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(bordered(CARD, 14));
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        c.setLayoutParams(lp);
        return c;
    }
    private LinearLayout sectionHeader(int color, String icon, String title,
                                       String subtitle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new IconView(this, color, icon));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, 0, 0);
        col.addView(text(title, 16, TEXT));
        TextView sub = text(subtitle, 13, MUTED);
        sub.setPadding(0, dp(2), 0, 0);
        col.addView(sub);
        row.addView(col);
        return row;
    }
    private Button button(String label, int color) {
        Button b = new Button(this);
        boolean primary = color == ACCENT;
        b.setText(label);
        b.setTextColor(primary ? Color.WHITE : TEXT);
        b.setBackground(primary ? rounded(ACCENT, 10) : bordered(CARD2, 10));
        b.setStateListAnimator(null);
        b.setTextSize(14.5f);
        b.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        lp.setMargins(0, dp(8), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }
    private Switch toggleSwitch(String label, String prefKey, boolean dflt) {
        Switch s = new Switch(this);
        s.setText(label); s.setTextSize(14.5f); s.setTextColor(TEXT);
        tintSwitch(s);
        s.setBackground(bordered(CARD2, 14));
        s.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(6), 0, dp(6));
        s.setLayoutParams(tlp);
        s.setChecked(ServerService.prefBool(this, prefKey, dflt));
        s.setOnCheckedChangeListener((v, checked) -> {
            ServerService.setPrefBool(this, prefKey, checked);
            onResume();
        });
        return s;
    }
    // Big pill toggle (Speedtest dark-mode shape):
    // ON = green track, OFF = red track, white round thumb.
    private void tintSwitch(Switch s) {
        android.graphics.drawable.StateListDrawable track =
                new android.graphics.drawable.StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked},
                pillTrack(0xFF22C55E));   // enabled = green
        track.addState(new int[]{},
                pillTrack(0xFFEF4444));   // disabled = red
        s.setTrackDrawable(track);
        s.setThumbDrawable(pillThumb());
        s.setSwitchMinWidth(dp(78));
        s.setThumbTextPadding(dp(26));
        s.setShowText(false);
    }
    private GradientDrawable pillTrack(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(23));
        g.setColor(color);
        g.setSize(dp(78), dp(46));
        return g;
    }
    private GradientDrawable pillThumb() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Color.WHITE);
        g.setStroke(dp(1), 0xFFB8C0CE);
        g.setSize(dp(38), dp(38));
        return g;
    }
    // Each row boxed line-by-line so its switch is obvious.
    private void styleSwitchRow(LinearLayout row) {
        row.setBackground(bordered(CARD2, 14));
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        row.setLayoutParams(lp);
    }
    private EditText field(String hint, String prefKey, String dflt, boolean numeric) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setHintTextColor(MUTED); e.setTextColor(TEXT);
        e.setBackground(bordered(CARD2, 10));
        e.setTextSize(14.5f);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(getSharedPreferences("reflex", MODE_PRIVATE)
                .getString(prefKey, dflt));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        e.setLayoutParams(lp);
        e.setOnFocusChangeListener((v, has) -> {
            if (!has) ServerService.setPrefStr(this, prefKey, e.getText().toString().trim());
        });
        return e;
    }
    private void restartServer() {
        // Stopping the FGS kills the MediaProjection grant; only
        // hard-restart when no grant is alive to preserve.
        if (!LiveStream.granted)
            stopService(new Intent(this, ServerService.class));
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            startForegroundService(new Intent(this, ServerService.class));
            onResume();
        }, 700);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        maybeAutoGrant(intent);
    }

    /** Auto-recover grant: system dialog directly, one tap. */
    private void maybeAutoGrant(android.content.Intent intent) {
        if (intent == null || !intent.getBooleanExtra("auto_grant", false)) return;
        if (LiveStream.granted) return;
        if (!ServerService.prefBool(this, "live_stream", true)) return;
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            if (!LiveStream.granted && !isFinishing())
                startActivityForResult(LiveStream.captureIntent(this), 1083);
        }, 400);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();
        ServerService.deviceToken(this);
        startForegroundService(new Intent(this, ServerService.class));
        maybeAutoGrant(getIntent());
        new android.os.Handler(getMainLooper()).postDelayed(this::onResume, 900);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ARC-style top status banner (always visible)
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(bordered(CARD, 14));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMargins(dp(20), dp(20), dp(20), dp(4)); banner.setLayoutParams(blp);
        banner.setPadding(dp(18), dp(16), dp(18), dp(16));
        banner.addView(new IconView(this, ACCENT, "server"));
        LinearLayout hcol = new LinearLayout(this);
        hcol.setOrientation(LinearLayout.VERTICAL);
        hcol.setPadding(dp(14), 0, 0, 0);
        hcol.addView(text("Muse Reflex", 20, TEXT));
        TextView sub = text("Android remote control  ·  v" + ServerService.VERSION, 13, MUTED);
        sub.setPadding(0, dp(2), 0, 0);
        hcol.addView(sub);
        banner.addView(hcol, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bannerStatus = text("● Running", 13, GREEN);
        bannerStatus.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        bannerStatus.setBackground(bordered(CARD2, 999));
        bannerStatus.setPadding(dp(12), dp(6), dp(12), dp(6));
        banner.addView(bannerStatus);
        root.addView(banner);

        FrameLayout pages = new FrameLayout(this);
        pages.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        serverPage = page(pages);
        browserPage = page(pages);
        settingsPage = page(pages);
        aboutPage = page(pages);
        root.addView(pages);

        buildServerPage();
        buildBrowserPage();
        buildSettingsPage();
        buildAboutPage();

        // bottom nav
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(BG);
        nav.setPadding(dp(16), dp(8), dp(16), dp(16));
        navServer = navButton("Server", serverPage);
        navBrowser = navButton("Browser", browserPage);
        navSettings = navButton("Settings", settingsPage);
        navAbout = navButton("About", aboutPage);
        nav.addView(navServer); nav.addView(navBrowser);
        nav.addView(navSettings); nav.addView(navAbout);
        root.addView(nav);
        showPage(serverPage);
        setContentView(root);
    }

    private LinearLayout page(FrameLayout parent) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(col);
        parent.addView(scroll);
        return col;
    }
    private Button navButton(String label, LinearLayout target) {
        Button btn = new Button(this);
        btn.setText(label); btn.setAllCaps(false); btn.setTextSize(14.5f);
        btn.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        btn.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> showPage(target));
        return btn;
    }
    private void showPage(LinearLayout target) {
        serverPage.setVisibility(target == serverPage ? View.VISIBLE : View.GONE);
        browserPage.setVisibility(target == browserPage ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(target == settingsPage ? View.VISIBLE : View.GONE);
        aboutPage.setVisibility(target == aboutPage ? View.VISIBLE : View.GONE);
        ((ScrollView) serverPage.getParent()).setVisibility(
                target == serverPage ? View.VISIBLE : View.GONE);
        ((ScrollView) browserPage.getParent()).setVisibility(
                target == browserPage ? View.VISIBLE : View.GONE);
        ((ScrollView) settingsPage.getParent()).setVisibility(
                target == settingsPage ? View.VISIBLE : View.GONE);
        ((ScrollView) aboutPage.getParent()).setVisibility(
                target == aboutPage ? View.VISIBLE : View.GONE);
        styleNav(navServer, target == serverPage);
        styleNav(navBrowser, target == browserPage);
        styleNav(navSettings, target == settingsPage);
        styleNav(navAbout, target == aboutPage);
        if (target == browserPage) refreshBrowserPage();
        target.setAlpha(0f); target.setTranslationY(dp(8));
        target.animate().alpha(1f).translationY(0).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
        onResume();
    }
    private void styleNav(Button b, boolean active) {
        if (b == null) return;
        b.setBackground(active ? bordered(CARD2, 10) : rounded(BG, 10));
        b.setTextColor(active ? TEXT : MUTED);
    }

    /** One Fast Mode feature row: icon, name, live status line, toggle. */
    private View featureRow(String icon, String title, String desc,
                            String prefKey, boolean dflt) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        styleSwitchRow(row);
        row.addView(new IconView(this, ACCENT, icon));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        col.addView(text(title, 15.5f, TEXT));
        TextView d = text(desc, 12.5f, MUTED);
        d.setPadding(0, dp(1), 0, 0);
        col.addView(d);
        TextView st = text("", 13, MUTED);
        st.setPadding(0, dp(3), 0, 0);
        st.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        col.addView(st);
        fastStatus.put(prefKey, st);
        row.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        tintSwitch(sw);
        sw.setChecked(ServerService.prefBool(this, prefKey, dflt));
        sw.setOnCheckedChangeListener((v, checked) -> onFastToggle(prefKey, checked));
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        fastSwitches.put(prefKey, sw);
        row.addView(sw);
        return row;
    }

    /** Feature that honestly cannot work here: shown with its reason,
     *  no fake toggle. Status line is keyed like the others. */
    private View unavailableRow(String icon, String title, String desc,
                                String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        row.setAlpha(0.72f);
        row.addView(new IconView(this, ACCENT, icon));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        col.addView(text(title, 15.5f, TEXT));
        TextView d = text(desc, 12.5f, MUTED);
        d.setPadding(0, dp(1), 0, 0);
        col.addView(d);
        TextView st = text("", 13, MUTED);
        st.setPadding(0, dp(3), 0, 0);
        st.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        col.addView(st);
        fastStatus.put(key, st);
        row.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView badge = text("Unavailable", 12, MUTED);
        badge.setBackground(bordered(CARD2, 999));
        badge.setPadding(dp(10), dp(5), dp(10), dp(5));
        row.addView(badge);
        return row;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(BORDER);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private static String ago(long at) {
        if (at == 0) return "never";
        long s = Math.max(0, (System.currentTimeMillis() - at) / 1000);
        if (s < 2) return "just now";
        if (s < 60) return s + "s ago";
        if (s < 3600) return (s / 60) + "m ago";
        return (s / 3600) + "h ago";
    }

    private void onFastToggle(String key, boolean checked) {
        ServerService.setPrefBool(this, key, checked);
        if (key.equals("cursor_overlay") && !checked) CursorOverlay.hide();
        if (key.equals("live_stream") && !checked) LiveStream.pause(); // keep grant, no re-grant on re-enable
        if (key.startsWith("hidden_") || key.equals("screen_settle"))
            ServerService.hiddenPrefChanged(this);
        refreshFastStatus();
    }

    private void setFast(String key, boolean on, boolean active, String msg) {
        TextView st = fastStatus.get(key);
        if (st == null) return;
        st.setText(msg);
        st.setTextColor(!on ? MUTED : active ? GREEN : 0xFFC8D2E0);
        Switch sw = fastSwitches.get(key);
        if (sw != null && sw.isChecked() != on) {
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(on);
            sw.setOnCheckedChangeListener((v, checked) -> onFastToggle(key, checked));
        }
    }

    /** Live running/idle status for every Fast Mode feature. */
    private void refreshFastStatus() {
        if (fastStatus.isEmpty()) return;
        boolean streaming = ServerService.prefBool(this, "fast_streaming", true);
        int sActive = ServerService.streamActive.get();
        setFast("fast_streaming", streaming, sActive > 0, !streaming
                ? "○ Off — streaming disabled"
                : sActive > 0
                ? "● Streaming now — " + ServerService.streamFramesSent.get()
                        + " frames sent, last frame "
                        + ago(ServerService.streamLastFrameAt)
                : "○ Idle, ready — " + ServerService.streamFramesSent.get()
                        + " frames sent, last frame "
                        + ago(ServerService.streamLastFrameAt));
        boolean lines = ServerService.prefBool(this, "fast_lines", true);
        int lActive = ServerService.linesActive.get();
        setFast("fast_lines", lines, lActive > 0, !lines
                ? "○ Off — streamed plan disabled"
                : lActive > 0
                ? "● Streaming plan now — " + ServerService.linesExecuted.get()
                        + " plan lines executed"
                : "○ Idle, ready — " + ServerService.linesExecuted.get()
                        + " plan lines, loop rescues " + ServerService.selfRescueCount.get() + ", last " + ago(ServerService.linesLastAt));
        boolean instant = ServerService.prefBool(this, "fast_instant", true);
        setFast("fast_instant", instant,
                System.currentTimeMillis() - ServerService.instantLastAt < 3000,
                !instant ? "○ Off — instant commands disabled"
                : "○ Ready — " + ServerService.instantCount.get()
                        + " run, last " + ago(ServerService.instantLastAt));
        boolean ftn = ServerService.prefBool(this, "fast_text_nodes", true);
        setFast("fast_text_nodes", ftn, ftn, !ftn
                ? "○ Off — screenshot reading instead"
                : "● On — " + ReflexAccessibilityService.nodeReadCount
                        + " reads, last " + ReflexAccessibilityService.lastNodeReadMs
                        + " ms");
        boolean policy = ServerService.prefBool(this, "fast_policy", true);
        long dispatch = ServerService.lastRouteMs;
        setFast("fast_policy", policy, policy, (policy ? "On" : "Off")
                + " · " + ServerService.fastBlocks.get() + " blocked"
                + (dispatch < 0 ? "" : " · last local dispatch " + dispatch + " ms"));
        boolean trouter = ServerService.prefBool(this, "tablet_router", true);
        setFast("tablet_router", trouter, trouter, !trouter
                ? "○ Off — Muse decides every command"
                : "● On — tablet decides: "
                        + ServerService.tabletSimpleCount.get() + " simple, "
                        + ServerService.tabletMediumCount.get() + " medium, "
                        + ServerService.tabletHardCount.get() + " hard"
                        + (ServerService.tabletRouterLastDecision.isEmpty()
                            ? "" : ", last " + ServerService.tabletRouterLastDecision
                                + " (" + ServerService.tabletRouterLastReason
                                + ", " + ServerService.tabletRouterLastDecisionMs
                                + " ms) " + ago(ServerService.tabletRouterLastAt)));
        boolean router = ServerService.prefBool(this, "instant_router", true);
        setFast("instant_router", router, router, !router
                ? "○ Off — simple commands wait for the planner"
                : "● On — " + ServerService.routerCount.get()
                        + " routed, last " + ago(ServerService.routerLastAt));
        boolean targets = ServerService.prefBool(this, "numbered_targets", true);
        setFast("numbered_targets", targets, targets, !targets
                ? "○ Off — coordinates and long labels instead"
                : "● On — " + ServerService.targetsCount.get()
                        + " lists, last " + ago(ServerService.targetsLastAt));
        boolean steps = ServerService.prefBool(this, "step_stream", true);
        setFast("step_stream", steps, steps, !steps
                ? "○ Off — steps wait for the whole plan"
                : "● On — " + ServerService.stepStreamCount.get()
                        + " streams, last " + ago(ServerService.stepStreamLastAt));
        boolean early = ServerService.prefBool(this, "early_scan", true);
        setFast("early_scan", early, early, !early
                ? "○ Off — screen read starts after the command"
                : "● On — " + ServerService.earlyScanCount.get()
                        + " scans, last " + ago(ServerService.earlyScanLastAt));
        boolean budget = ServerService.prefBool(this, "scan_budget", true);
        setFast("scan_budget", budget, budget, !budget
                ? "○ Off — full tree scan, no cap"
                : "● On — cap " + ReflexAccessibilityService.scanCapNodes
                        + " nodes, " + ReflexAccessibilityService.scanDeadlineMs
                        + " ms deadline, pruned "
                        + ReflexAccessibilityService.lastScanPruned);
        boolean future = ServerService.prefBool(this, "future_tap", true);
        setFast("future_tap", future, future, !future
                ? "○ Off — controls must already be on screen"
                : "● On — " + ServerService.futureTapCount.get()
                        + " waited taps, last " + ago(ServerService.futureTapLastAt));
        boolean sites = ServerService.prefBool(this, "site_search", true);
        setFast("site_search", sites, sites, !sites
                ? "○ Off — search typed into boxes instead"
                : "● On — " + ServerService.siteSearchCount.get()
                        + " direct searches, last " + ago(ServerService.siteSearchLastAt));
        boolean small = ServerService.prefBool(this, "small_prompt", true);
        setFast("small_prompt", small, small, small
                ? "● On — compact target list, 700px screenshots"
                : "○ Off — full lists and screenshots");
        boolean warm = ServerService.prefBool(this, "a11y_prewarm", true);
        setFast("a11y_prewarm", warm, warm, !warm
                ? "○ Off — first read pays the cold cost"
                : "● On — warmed in " + ReflexAccessibilityService.a11yWarmMs + " ms");
        boolean adapt = ServerService.prefBool(this, "adaptive_settle", true);
        setFast("adaptive_settle", adapt, adapt, !adapt
                ? "○ Off — fixed 200 ms quiet window"
                : "● On — quiet window now " + ServerService.settleQuietMs + " ms");
        boolean hidden = ServerService.prefBool(this, "hidden_display", true);
        setFast("hidden_display", hidden, HiddenDisplay.count() > 0, !hidden
                ? "○ Off — background hidden work disabled"
                : HiddenDisplay.statusText());
        boolean prewarm = ServerService.prefBool(this, "hidden_prewarm_v2", false);
        setFast("hidden_prewarm", prewarm,
                prewarm && HiddenDisplay.get(0) != null, !prewarm
                        ? "○ Off — hidden screen starts on demand"
                        : HiddenDisplay.get(0) != null
                        ? "● Warm and ready — slot 0 display "
                                + HiddenDisplay.get(0).displayId
                        : "○ Warming up…");
        boolean settle = ServerService.prefBool(this, "screen_settle", true);
        setFast("screen_settle", settle, settle, !settle
                ? "○ Off — fixed waits instead of settle signal"
                : "● On — " + ServerService.settleCount
                        + " settles, last " + ServerService.settleLastMs + " ms");
        boolean cursor = ServerService.prefBool(this, "cursor_overlay", true);
        setFast("cursor_overlay", cursor, cursor, !cursor
                ? "○ Off — clicks happen without a visible cursor"
                : "● On — flame arrow, hand on buttons/links, "
                        + CursorOverlay.showCount + " shown");
        boolean cleanup = ServerService.prefBool(this, "hidden_cleanup", true);
        setFast("hidden_cleanup", cleanup, cleanup, cleanup
                ? "● On — expired hidden work releases itself"
                : "○ Off — hidden sessions stay until closed");
        TextView earlySt = fastStatus.get("early_start");
        if (earlySt != null) {
            earlySt.setText("○ Not available — voice reaches Muse through "
                    + "the Muse app, so Reflex never sees partial speech. "
                    + "Instant commands and line-by-line still start at once.");
            earlySt.setTextColor(MUTED);
        }
        boolean ppaste = ServerService.prefBool(this, "panel_paste", true);
        setFast("panel_paste", ppaste, ppaste, !ppaste
                ? "○ Off — panel paste disabled"
                : "● On — " + ServerService.panelPasteCount.get()
                        + " pastes, last cell " + ServerService.panelPasteLastCell
                        + " " + ago(ServerService.panelPasteLastAt));
        boolean plan2 = ServerService.prefBool(this, "plan2", true);
        setFast("plan2", plan2, plan2, !plan2
                ? "○ Off — plan executor disabled"
                : "● On — " + ServerService.plan2Count.get()
                        + " plans, last " + ServerService.plan2LastResult
                        + " " + ago(ServerService.plan2LastAt));
        boolean gchunk = ServerService.prefBool(this, "guarded_chunk", true);
        setFast("guarded_chunk", gchunk, gchunk, !gchunk
                ? "○ Off — steps run without local precondition checks"
                : "● On — " + ServerService.chunkCount.get()
                        + " chunks, " + ServerService.chunkStepsCount.get()
                        + " checked steps, " + ServerService.chunkAbortCount.get()
                        + " clean aborts");
        boolean ocrt = ServerService.prefBool(this, "ocr_targets", true);
        setFast("ocr_targets", ocrt, ocrt, !ocrt
                ? "○ Off — canvas text needs a screenshot decision"
                : "● On — " + ServerService.ocrTargetsCount.get()
                        + " OCR target lists served");
        boolean lstop = ServerService.prefBool(this, "logo_stop", true);
        setFast("logo_stop", lstop, ServerService.execActive() > 0, !lstop
                ? "○ Off — logo tap will not stop tasks"
                : ServerService.execActive() > 0
                ? "● Task running — tap the logo to stop now ("
                        + ServerService.logoStopCount.get() + " logo stops)"
                : "○ On — tap logo during a task to stop, "
                        + ServerService.logoStopCount.get() + " logo stops, last "
                        + ago(ServerService.logoStopLastAt));
        boolean lstream = ServerService.prefBool(this, "live_stream", true);
        setFast("live_stream", lstream,
                LiveStream.active() && !LiveStream.paused, !lstream
                ? "○ Off — live streaming disabled"
                : LiveStream.paused
                ? "○ Paused (idle 60s, saving battery) — grant kept, "
                        + "resumes instantly on use, "
                        + LiveStream.pauseCount.get() + " pauses, "
                        + LiveStream.resumeCount.get() + " resumes"
                : LiveStream.active()
                ? "● Streaming live — " + LiveStream.framesCaptured.get()
                        + " frames, " + String.format("%.1f", LiveStream.fps())
                        + " fps, last frame " + ago(LiveStream.lastFrameAt)
                        + ", auto-pause after 60s idle ("
                        + LiveStream.pauseCount.get() + " pauses, "
                        + LiveStream.resumeCount.get() + " resumes)"
                : "○ On, not granted yet — dialog pops up automatically on next task, tap Start now (or Grant below) ("
                        + LiveStream.framesCaptured.get() + " frames)");
        boolean rmem = ServerService.prefBool(this, "route_memory", true);
        setFast("route_memory", rmem, rmem, !rmem
                ? "○ Off — routes not saved or replayed"
                : "● On — " + ServerService.routeSaveCount.get() + " saved, "
                        + ServerService.routeReplayCount.get() + " replayed, "
                        + ServerService.routeMissCount.get() + " misses");
        boolean medr = ServerService.prefBool(this, "medium_router", true);
        setFast("medium_router", medr, medr, !medr
                ? "○ Off — medium steps go to Muse one by one"
                : "● On — " + ServerService.tabletMediumCount.get()
                        + " medium tasks, "
                        + ServerService.tabletMediumActions.get()
                        + " on-tablet actions"
                        + (ServerService.tabletMediumLastRule.isEmpty() ? ""
                            : ", last " + ServerService.tabletMediumLastRule));
        boolean rescue = ServerService.prefBool(this, "loop_rescue", true);
        setFast("loop_rescue", rescue, rescue, !rescue
                ? "○ Off — taps not name-verified"
                : "● On — " + ServerService.selfRescueCount.get()
                        + " rescues, last " + ServerService.selfRescueLast);
        boolean preopen = ServerService.prefBool(this, "preopen_ready", true);
        setFast("preopen_ready", preopen, preopen, !preopen
                ? "○ Off — targets opened only when needed"
                : "● On — " + ServerService.preopenCount.get()
                        + " pre-opened, last " + ServerService.preopenLast
                        + " " + ago(ServerService.preopenLastAt));
        boolean tstream = ServerService.prefBool(this, "task_stream", true);
        setFast("task_stream", tstream, ServerService.taskStreamRunning,
                !tstream ? "○ Off — no continuous task frames"
                : ServerService.taskStreamRunning
                ? "● Streaming now — " + ServerService.taskStreamFrames.get()
                        + " frames, last " + ago(ServerService.streamLastFrameAt)
                : "○ Idle, ready — " + ServerService.taskStreamFrames.get()
                        + " frames, last " + ago(ServerService.streamLastFrameAt));
        boolean safety = ServerService.prefBool(this, "safety_gate", true);
        setFast("safety_gate", safety, safety, safety
                ? "● On — risky actions need confirmation ("
                        + ServerService.riskyBlocked.get() + " blocked)"
                : "○ Off — risky actions run without confirmation");
        boolean pause = ServerService.prefBool(this, "pause_on_touch", true);
        long touch = ReflexAccessibilityService.lastUserTouchAt;
        setFast("pause_on_touch", pause, pause, pause
                ? "● On — pauses when you touch the screen, last touch "
                        + ago(touch)
                : "○ Off — your touch will not pause commands");
        boolean dry = ServerService.prefBool(this, "dry_run_default", false);
        setFast("dry_run_default", dry, dry, dry
                ? "● On — commands only report, nothing is executed"
                : "○ Off — commands execute normally");
        TextView stopSt = fastStatus.get("stop_all");
        if (stopSt != null) {
            stopSt.setText("Last stop: " + ago(ServerService.lastStopAt));
            stopSt.setTextColor(MUTED);
        }
    }

    /** One panel on/off row with live status. */
    private View panelRow(String title, String desc, int which) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        styleSwitchRow(row);
        row.addView(new IconView(this, ACCENT, "panel"));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        col.addView(text(title, 15.5f, TEXT));
        TextView d = text(desc, 12.5f, MUTED);
        d.setPadding(0, dp(1), 0, 0);
        col.addView(d);
        TextView st = text("", 13, MUTED);
        st.setPadding(0, dp(3), 0, 0);
        st.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        col.addView(st);
        row.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        tintSwitch(sw);
        sw.setOnCheckedChangeListener((v, checked) -> {
            if (panelSwitchSync) return;
            ServerService svc = ServerService.instance;
            if (svc == null) {
                startForegroundService(new Intent(this, ServerService.class));
                new android.os.Handler(getMainLooper()).postDelayed(() -> {
                    ServerService s2 = ServerService.instance;
                    if (s2 != null) applyPanelToggle(s2, which, checked);
                }, 600);
            } else applyPanelToggle(svc, which, checked);
            new android.os.Handler(getMainLooper())
                    .postDelayed(this::refreshBrowserPage, 500);
        });
        row.addView(sw);
        if (which == 0) { studySwitch = sw; studyStatus = st; }
        else if (which == 1) { thirdSwitch = sw; thirdStatus = st; }
        else if (which == 3) { cameraSwitch = sw; cameraStatus = st; }
        else if (which >= 4 && which <= 6) {
            extraSwitch[which-4] = sw; extraStatus[which-4] = st; }
        else { browserSwitch = sw; browserStatus = st; }
        return row;
    }
    private void applyPanelToggle(ServerService svc, int which, boolean on) {
        if (which == 0) svc.setStudyPanelOn(on);
        else if (which == 1) svc.setThirdPanelOn(on);
        else if (which >= 4 && which <= 6) svc.setExtraPanelOn(which-4, on);
        else if (which == 3) {
            if (on && checkSelfPermission(android.Manifest.permission.CAMERA)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 77);
            }
            svc.setCameraPanelOn(on);
        }
        else svc.setBrowserPanelOn(on);
    }
    private void syncSwitch(Switch sw, boolean on) {
        if (sw != null && sw.isChecked() != on) {
            panelSwitchSync = true; sw.setChecked(on); panelSwitchSync = false;
        }
    }
    private void refreshBrowserPage() {
        if (studySwitch == null) return;
        syncSwitch(studySwitch, ServerService.studyPanelOn);
        syncSwitch(thirdSwitch, ServerService.thirdPanelOn);
        syncSwitch(browserSwitch, ServerService.browserPanelOn);
        syncSwitch(cameraSwitch, ServerService.cameraPanelOn);
        for (int i=0;i<3;i++) {
            syncSwitch(extraSwitch[i], ServerService.extraPanelOn[i]);
            if (extraStatus[i] != null) {
                extraStatus[i].setText(ServerService.extraPanelOn[i]
                        ? "\u25cf On \u2014 Panel " + (i+4) + " showing"
                        : "\u25cb Off \u2014 battery saved");
                extraStatus[i].setTextColor(ServerService.extraPanelOn[i]
                        ? GREEN : MUTED);
            }
        }
        if (cameraStatus != null) {
            boolean camPerm = checkSelfPermission(android.Manifest.permission.CAMERA)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            cameraStatus.setText(ServerService.cameraPanelOn
                    ? "● On — front camera live, zoom "
                      + String.format(java.util.Locale.ENGLISH, "%.1fx", ServerService.cameraZoomUi)
                      + " (pinch on panel to zoom)"
                    : (camPerm ? "○ Off" : "○ Off — camera permission not granted yet"));
            cameraStatus.setTextColor(ServerService.cameraPanelOn ? GREEN : MUTED);
        }
        studyStatus.setText(ServerService.studyPanelOn
                ? "● On — left panel showing" : "○ Off");
        studyStatus.setTextColor(ServerService.studyPanelOn ? GREEN : MUTED);
        thirdStatus.setText(ServerService.thirdPanelOn
                ? "● On — middle panel showing" : "○ Off");
        thirdStatus.setTextColor(ServerService.thirdPanelOn ? GREEN : MUTED);
        String b = ServerService.browserPanelOn
                ? "● On — right browser panel"
                        + (ServerService.browserPlayingUi ? ", playing" : "")
                        + (ServerService.browserLastTitle.isEmpty() ? ""
                                : "\n" + ServerService.browserLastTitle)
                        + (ServerService.browserLastUrl.isEmpty() ? ""
                                : "\n" + ServerService.browserLastUrl)
                : "○ Off";
        browserStatus.setText(b);
        browserStatus.setTextColor(ServerService.browserPanelOn ? GREEN : MUTED);
        // Password logins only (Gecko logins.json), never cookie hosts
        java.util.List<String> sites = ServerService.browserSessionSites(this);
        if (sites.isEmpty()) {
            browserAccounts.setText("○ No password logins yet. Only sites "
                    + "where you entered your password in the browser panel "
                    + "and saved the login will appear here.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (String h : sites) sb.append("● ").append(h).append("\n");
            sb.append("\nOnly sites where you entered your password and "
                    + "saved the login. Passwords are never shown.");
            browserAccounts.setText(sb.toString().trim());
        }
        // History
        java.util.List<String[]> hist = ServerService.browserHistory(this);
        if (hist.isEmpty()) {
            browserHistoryView.setText("○ No history yet. Pages opened in "
                    + "the browser panel will appear here.");
        } else {
            StringBuilder sb = new StringBuilder();
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                    "dd MMM, h:mm a", java.util.Locale.ENGLISH);
            for (String[] e : hist) {
                long at = 0;
                try { at = Long.parseLong(e[0]); } catch (Exception ignored) {}
                if (!e[2].isEmpty()) sb.append(e[2]).append("\n");
                sb.append(e[1]).append("\n");
                if (at > 0) sb.append(fmt.format(new java.util.Date(at)))
                        .append("\n");
                sb.append("\n");
            }
            browserHistoryView.setText(sb.toString().trim());
        }
    }
    private void buildBrowserPage() {
        LinearLayout panels = card();
        panels.addView(sectionHeader(ACCENT, "panel", "Panels",
                "Panels together — extra panels stay off to save battery"));
        panels.addView(panelRow("Study Panel",
                "Left panel — question, PDF, image, video", 0));
        panels.addView(divider());
        panels.addView(panelRow("Panel 3 (middle)",
                "Middle panel — like Study Panel: text, image, video", 1));
        panels.addView(divider());
        panels.addView(panelRow("Browser Panel",
                "Right panel — YouTube, Facebook and other sites with sound", 2));
        panels.addView(divider());
        panels.addView(panelRow("Panel 4",
                "Extra panel \u2014 website/text, only on when needed", 4));
        panels.addView(divider());
        panels.addView(panelRow("Panel 5",
                "Extra panel \u2014 website/text, only on when needed", 5));
        panels.addView(divider());
        panels.addView(panelRow("Panel 6",
                "Extra panel \u2014 website/text, only on when needed", 6));
        panels.addView(divider());
        panels.addView(panelRow("Front Camera Panel",
                "Live front camera — show by hand, pinch to zoom, drag to pan", 3));
        browserPage.addView(panels);


        LinearLayout adCard = card();
        adCard.addView(sectionHeader(ACCENT, "shield", "Ad Blocking",
                "Brave-style: blocks YouTube video ads and website ads in all panels"));
        LinearLayout adRow = new LinearLayout(this);
        adRow.setOrientation(LinearLayout.HORIZONTAL);
        adRow.setGravity(Gravity.CENTER_VERTICAL);
        styleSwitchRow(adRow);
        LinearLayout adCol = new LinearLayout(this);
        adCol.setOrientation(LinearLayout.VERTICAL);
        adCol.setPadding(0, 0, dp(8), 0);
        adCol.addView(text("Ad Blocking", 15.5f, TEXT));
        TextView adDesc = text("ON = ads blocked in panels and YouTube. OFF = ads shown.",
                12.5f, MUTED);
        adDesc.setPadding(0, dp(1), 0, 0);
        adCol.addView(adDesc);
        final TextView adStatus = text("", 13, MUTED);
        adStatus.setPadding(0, dp(3), 0, 0);
        adStatus.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        adCol.addView(adStatus);
        adRow.addView(adCol, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch adSw = new Switch(this);
        tintSwitch(adSw);
        boolean adOn = ServerService.prefBool(this, "ad_blocking", true);
        adSw.setChecked(adOn);
        adStatus.setText(adOn ? "\u25cf ON \u2014 blocking ads" : "\u25cb OFF \u2014 ads shown");
        adSw.setOnCheckedChangeListener((v, checked) -> {
            ServerService.setPrefBool(this, "ad_blocking", checked);
            ServerService svc = ServerService.instance;
            if (svc != null) svc.setAdBlocking(checked);
            adStatus.setText(checked ? "\u25cf ON \u2014 blocking ads"
                    : "\u25cb OFF \u2014 ads shown");
        });
        adRow.addView(adSw);
        adCard.addView(adRow);
        browserPage.addView(adCard);

        LinearLayout acc = card();
        acc.addView(sectionHeader(TEAL, "key", "Logged-in Accounts",
                "Only sites where you entered your password in the panel"));
        browserAccounts = text("", 14.5f, TEXT);
        browserAccounts.setPadding(0, dp(12), 0, dp(4));
        browserAccounts.setTextIsSelectable(true);
        acc.addView(browserAccounts);
        Button refreshAcc = button("Refresh accounts + history", CARD2);
        refreshAcc.setOnClickListener(v -> refreshBrowserPage());
        acc.addView(refreshAcc);
        browserPage.addView(acc);

        LinearLayout hist = card();
        hist.addView(sectionHeader(CYAN, "globe", "Browser History",
                "Pages opened in the browser panel, newest first"));
        browserHistoryView = text("", 14, TEXT);
        browserHistoryView.setPadding(0, dp(12), 0, dp(4));
        browserHistoryView.setTextIsSelectable(true);
        hist.addView(browserHistoryView);
        Button clearBtn = button("Clear history", CARD2);
        clearBtn.setOnClickListener(v -> {
            ServerService.clearBrowserHistory(this);
            refreshBrowserPage();
        });
        hist.addView(clearBtn);
        browserPage.addView(hist);
        refreshBrowserPage();
    }

    private void buildServerPage() {
        authBanner = text("", 14, 0xFFF0B8B3);
        GradientDrawable warn = rounded(0xFF2A1718, 12);
        warn.setStroke(Math.max(1, dp(1)), 0xFF5A2B2B);
        authBanner.setBackground(warn);
        authBanner.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, 0, 0, dp(12));
        authBanner.setLayoutParams(alp);
        serverPage.addView(authBanner);

        // Fast Mode / Streaming — every speed feature, visible with a
        // live running/idle status and a working on/off toggle.
        LinearLayout fast = card();
        fast.addView(sectionHeader(ACCENT, "bolt", "Fast Mode / Streaming",
                "Live status, tap to turn on or off"));
        fast.addView(featureRow("list", "1. Streamed Plan",
                "Plan lines run on the tablet as each line arrives — no per-step wait",
                "fast_lines", true));
        fast.addView(divider());
        fast.addView(featureRow("clock", "2. Future Tap by Name",
                "click 0 \"Send\" — tablet polls and taps the moment it appears",
                "future_tap", true));
        fast.addView(divider());
        fast.addView(featureRow("list", "3. Numbered Targets",
                "Screen as numbered names, text nodes first — almost no screenshots",
                "numbered_targets", true));
        fast.addView(divider());
        fast.addView(featureRow("bolt", "4. Tablet Router",
                "Simple commands run here at once; only hard work goes to Muse",
                "tablet_router", true));
        fast.addView(divider());
        fast.addView(featureRow("bolt", "Fast Policy",
                "Require explicit visual screenshots and reject long waits in legacy plans. Turn off for older clients.",
                "fast_policy", true));
        fast.addView(divider());
        fast.addView(featureRow("eye", "5. Early Scan",
                "Screen scanned as the command starts, reused while fresh",
                "early_scan", true));
        fast.addView(divider());
        fast.addView(featureRow("bolt", "6. Warm Start",
                "Accessibility tree warmed at connect — first command starts fast",
                "a11y_prewarm", true));
        fast.addView(divider());
        fast.addView(featureRow("shield", "7. In-loop Rescue",
                "Tap name verified first — mismatch stops the line and switches route",
                "loop_rescue", true));
        fast.addView(divider());
        fast.addView(featureRow("bolt", "8. Plan2 Executor",
                "Whole plan runs on-tablet in one go — fallbacks, self-stop on mismatch",
                "plan2", true));
        fast.addView(divider());
        fast.addView(featureRow("shield", "9. Guarded Chunk",
                "3-8 actions in one go — tablet checks each step's screen before acting, stops clean on mismatch",
                "guarded_chunk", true));
        fast.addView(divider());
        fast.addView(featureRow("eye", "10. OCR Pseudo-Targets",
                "Canvas text read on-tablet and merged into numbered targets — tap by name, no screenshot",
                "ocr_targets", true));
        fast.addView(divider());
        fast.addView(featureRow("shield", "11. Logo Stop Button",
                "Tap the overlay logo while a task runs — everything stops immediately",
                "logo_stop", true));
        fast.addView(divider());
        fast.addView(featureRow("eye", "12. Live Screen Streaming",
                "Continuous screen frames for Muse at max 18 FPS (battery + speed balance) — auto-pauses after 60s idle, resumes instantly; tap Grant below once",
                "live_stream", true));
        Button grantBtn = button("Grant screen capture", CARD2);
        grantBtn.setOnClickListener(v -> startActivityForResult(
                LiveStream.captureIntent(this), 1083));
        fast.addView(grantBtn);
        fast.addView(divider());
        fast.addView(featureRow("list", "13. Route Memory Replay",
                "Successful tasks saved with screen checks — replayed verified, no re-deciding",
                "route_memory", true));
        fast.addView(divider());
        fast.addView(featureRow("bolt", "14. Medium Router",
                "Multi-step work on-tablet: search+tap first, open URL, panel+URL, volume %, alarm — no cloud decision per step",
                "medium_router", true));
        fast.addView(divider());
        fast.addView(featureRow("bolt", "15. Stroke Engine",
                "Continuous curved handwriting strokes played on-tablet in one batch — Muse sends a whole line, tablet writes it",
                "stroke_engine", true));
        fast.addView(divider());
        fast.addView(featureRow("eye", "Cursor ON/OFF",
                "Flame arrow; hand on clickable — hides after 1 min idle",
                "cursor_overlay", true));
        Button stopBtn = button("Stop all commands now", CARD2);
        stopBtn.setOnClickListener(v -> {
            ServerService.stopAll();
            refreshFastStatus();
        });
        fast.addView(stopBtn);
        TextView stopSt = text("", 13, MUTED);
        stopSt.setPadding(0, dp(8), 0, 0);
        fastStatus.put("stop_all", stopSt);
        fast.addView(stopSt);
        serverPage.addView(fast);

        LinearLayout svc = card();
        svc.addView(sectionHeader(BLUE, "server", "Services Status",
                "MCP server + HTTP endpoints"));
        serviceStatus = text("", 14.5f, TEXT);
        serviceStatus.setPadding(0, dp(12), 0, dp(4));
        svc.addView(serviceStatus);
        Button toggleBtn = button("Start / stop server", ACCENT);
        toggleBtn.setOnClickListener(v -> {
            if (ServerService.running) stopService(new Intent(this, ServerService.class));
            else startForegroundService(new Intent(this, ServerService.class));
            new android.os.Handler(getMainLooper()).postDelayed(this::onResume, 700);
        });
        svc.addView(toggleBtn);
        serverPage.addView(svc);

        LinearLayout conn = card();
        conn.addView(sectionHeader(AMBER, "key", "Connection Info",
                "Give MCP URL + token to your Muse"));
        connInfo = text("", 14.5f, TEXT);
        connInfo.setPadding(0, dp(12), 0, dp(4));
        connInfo.setTextIsSelectable(true);
        conn.addView(connInfo);
        tokenView = text("", 13.5f, MUTED);
        tokenView.setTextIsSelectable(true);
        conn.addView(tokenView);
        Button showBtn = button("Show / hide token", CARD2);
        showBtn.setOnClickListener(v -> { tokenShown = !tokenShown; onResume(); });
        conn.addView(showBtn);
        Button copyBtn = button("Copy token", AMBER);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("reflex-token",
                    ServerService.deviceToken(this)));
        });
        conn.addView(copyBtn);
        Button copyUrl = button("Copy MCP URL", CYAN);
        copyUrl.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("reflex-mcp", mcpUrl()));
        });
        conn.addView(copyUrl);
        serverPage.addView(conn);

        LinearLayout st = card();
        st.addView(sectionHeader(TEAL, "shield", "Status",
                "Accessibility, Shizuku, storage, privacy"));
        status = text("", 14.5f, TEXT);
        status.setPadding(0, dp(12), 0, 0);
        st.addView(status);
        serverPage.addView(st);
    }

    private String mcpUrl() {
        String pub = getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("public_url", "");
        if (pub != null && !pub.trim().isEmpty()) return pub.trim();
        List<String> ips = localIps();
        String ip = ips.isEmpty() ? "<tailscale-ip>" : ips.get(0).split(" ")[0];
        // prefer Tailscale 100.x address when present
        for (String s : ips) if (s.startsWith("100.")) { ip = s.split(" ")[0]; break; }
        return "http://" + ip + ":" + ServerService.PORT + "/mcp";
    }

    private void buildSettingsPage() {
        // Brain — selectable Muse / Codex (10.97). Muse is the only
        // active brain for now; Codex stays "Not connected" until its
        // own MCP client calls health + screen_text on this device.
        // Selecting Codex never switches control silently.
        LinearLayout brain = card();
        brain.addView(sectionHeader(ACCENT, "server", "Brain",
                "Which AI controls this tablet through Reflex"));
        String selBrain = ServerService.brainSelected(this);
        boolean codexConn = ServerService.codexConnectedNow(this);
        boolean codexVer = ServerService.codexVerified(this);
        boolean agConn = ServerService.brainConnectedNow(this, "antigravity");
        boolean agVer = ServerService.brainVerified(this, "antigravity");
        String actBrain = ServerService.brainActive(this);
        brain.addView(text("\nSelected brain: "
                + ("codex".equals(selBrain) ? "Codex"
                    : "antigravity".equals(selBrain) ? "Antigravity" : "Muse")
                + "\nActive brain: "
                + ("codex".equals(actBrain) ? "Codex"
                    : "antigravity".equals(actBrain) ? "Antigravity" : "Muse")
                + ((!"muse".equals(selBrain)
                        && !ServerService.brainConnectedNow(this, selBrain))
                    ? " (selected brain not connected \u2014 "
                      + "nothing was switched)" : ""),
                14.5f, TEXT));
        Switch museSw = new Switch(this);
        museSw.setText("Muse \u2014 Connected (Muse AI + Reflex, working now)");
        museSw.setTextSize(14.5f); museSw.setTextColor(TEXT);
        tintSwitch(museSw); museSw.setPadding(0, dp(10), 0, dp(10));
        museSw.setChecked("muse".equals(selBrain));
        museSw.setOnCheckedChangeListener((v, checked) -> {
            if (checked) {
                ServerService.setPrefStr(this, "brain_mode", "muse");
                recreate();
            }
        });
        brain.addView(museSw);
        Switch codexSw = new Switch(this);
        codexSw.setText("Codex \u2014 " + (codexConn
                ? "Connected (verified: MCP health + screen_text)"
                : codexVer
                    ? "Not connected now (verified earlier; run the "
                      + "read-only test again to reconnect)"
                    : "Not connected"));
        codexSw.setTextSize(14.5f); codexSw.setTextColor(TEXT);
        tintSwitch(codexSw); codexSw.setPadding(0, dp(10), 0, dp(10));
        codexSw.setChecked("codex".equals(selBrain));
        codexSw.setOnCheckedChangeListener((v, checked) -> {
            if (!checked) return;
            if (ServerService.codexConnectedNow(this)) {
                ServerService.setPrefStr(this, "brain_mode", "codex");
                recreate();
                return;
            }
            // Never switch silently: explain, let the user choose.
            codexSw.setChecked(false);
            new android.app.AlertDialog.Builder(this)
                .setTitle("Codex is not connected")
                .setMessage("No Codex MCP client has passed the read-only "
                    + "test (health + screen_text) on this tablet yet, so "
                    + "Codex cannot control it.\n\nYou can save Codex as "
                    + "your selected brain for later \u2014 Muse will stay "
                    + "the active brain until Codex is really connected, "
                    + "then Codex becomes active.")
                .setPositiveButton("Select Codex anyway", (d, w) -> {
                    ServerService.setPrefStr(this, "brain_mode", "codex");
                    recreate();
                })
                .setNegativeButton("Keep Muse", null)
                .show();
        });
        brain.addView(codexSw);
        Switch agSw = new Switch(this);
        agSw.setText("Antigravity \u2014 " + (agConn
                ? "Connected (verified: MCP health + screen_text)"
                : agVer
                    ? "Not connected now (verified earlier; run the "
                      + "read-only test again to reconnect)"
                    : "Not connected"));
        agSw.setTextSize(14.5f); agSw.setTextColor(TEXT);
        tintSwitch(agSw); agSw.setPadding(0, dp(10), 0, dp(10));
        agSw.setChecked("antigravity".equals(selBrain));
        agSw.setOnCheckedChangeListener((v, checked) -> {
            if (!checked) return;
            if (ServerService.brainConnectedNow(this, "antigravity")) {
                ServerService.setPrefStr(this, "brain_mode", "antigravity");
                recreate();
                return;
            }
            agSw.setChecked(false);
            new android.app.AlertDialog.Builder(this)
                .setTitle("Antigravity is not connected")
                .setMessage("No Antigravity MCP client has passed the "
                    + "read-only test (health + screen_text) on this "
                    + "tablet yet, so Antigravity cannot control it."
                    + "\n\nYou can save Antigravity as your selected "
                    + "brain for later \u2014 Muse will stay the active "
                    + "brain until Antigravity is really connected, "
                    + "then Antigravity becomes active.")
                .setPositiveButton("Select Antigravity anyway", (d, w) -> {
                    ServerService.setPrefStr(this, "brain_mode",
                            "antigravity");
                    recreate();
                })
                .setNegativeButton("Keep Muse", null)
                .show();
        });
        brain.addView(agSw);
        brain.addView(text("All brains use the same Reflex interface: "
                + "same port " + ServerService.PORT + ", same token auth, "
                + "same permissions, Stop button and handwriting/drawing "
                + "batches. Codex and Antigravity connect as MCP clients to /mcp "
                + "(Streamable HTTP, POST only, bearer token). It is only "
                + "shown Connected after that Codex client itself calls "
                + "the health and screen_text tools successfully.",
                14.5f, MUTED));
        settingsPage.addView(brain);

        // General — blue
        LinearLayout gen = card();
        gen.addView(sectionHeader(BLUE, "gear", "General",
                "Port, binding, device, auto-start"));
        gen.addView(text("\nPort: " + ServerService.PORT + "  •  MCP: /mcp", 14.5f, TEXT));
        gen.addView(text("Binding address (restart applies):", 14.5f, MUTED));
        String bindMode = getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("bind_mode", "network");
        for (String[] opt : new String[][]{
                {"network", "Network (0.0.0.0) — Tailscale + LAN"},
                {"localhost", "Localhost only (127.0.0.1)"},
                {"specific", "Specific IP only"}}) {
            Switch s = new Switch(this);
            s.setText(opt[1]); s.setTextSize(14.5f); s.setTextColor(TEXT);
            tintSwitch(s);
            s.setPadding(0, dp(8), 0, dp(8));
            s.setChecked(opt[0].equals(bindMode));
            s.setOnCheckedChangeListener((v, checked) -> {
                if (checked) {
                    ServerService.setPrefStr(this, "bind_mode", opt[0]);
                    restartServer();
                    recreate();
                }
            });
            gen.addView(s);
        }
        gen.addView(field("Specific IP (e.g. 100.x.x.x)", "bind_ip", "", false));
        gen.addView(field("Device slug (optional name)", "device_slug", "", false));
        gen.addView(toggleSwitch("Auto-start server on boot", "auto_start", true));
        gen.addView(toggleSwitch("Hide from recents (stored; applies on relaunch)",
                "hide_recents", false));
        gen.addView(toggleSwitch("Show tool-call indicator", "tool_indicator", true));
        gen.addView(toggleSwitch(
                "Silent-mode subtitle bubble (response pops beside logo)",
                "subtitle_bubble", true));
        gen.addView(text("Voice reply mode:", 14.5f, MUTED));
        String voiceMode = getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("voice_mode", "subtitle");
        for (String[] opt : new String[][]{
                {"subtitle", "Subtitle mode only — no listening, tap subtitle to reply"},
                {"silent", "Silent / Iron Man mode — no spoken reply"},
                {"full", "Full mode — talk and explain"}}) {
            Switch ms = new Switch(this);
            ms.setText(opt[1]); ms.setTextSize(14.5f); ms.setTextColor(TEXT);
            tintSwitch(ms);
            ms.setPadding(0, dp(8), 0, dp(8));
            ms.setChecked(opt[0].equals(voiceMode));
            ms.setOnCheckedChangeListener((v, checked) -> {
                if (checked) {
                    ServerService.setPrefStr(this, "voice_mode", opt[0]);
                    if (opt[0].equals("subtitle"))
                        ServerService.setPrefBool(this, "subtitle_bubble", true);
                    recreate();
                }
            });
            gen.addView(ms);
        }
        gen.addView(text("POST /subtitle {\"text\":\"...\"} shows the response "
                + "in the logo section at the top (same size) instead of "
                + "speaking it. POST /mode {\"mode\":\"subtitle\"} selects "
                + "the mode.", 14.5f, MUTED));
        // Reflex Listen on/off: mic speech (Bengali + English) -> text
        // queue for Muse; reply comes back as subtitle. No call voice.
        Switch listenSw = new Switch(this);
        listenSw.setText("Listen — mic always on, no ring (Bengali + English)");
        listenSw.setTextSize(14.5f); listenSw.setTextColor(TEXT);
        tintSwitch(listenSw);
        listenSw.setPadding(0, dp(10), 0, dp(10));
        listenSw.setChecked(ServerService.prefBool(this, "listen_enabled", false));
        listenSw.setOnCheckedChangeListener((v, checked) -> {
            ServerService.setPrefBool(this, "listen_enabled", checked);
            if (checked) {
                ServerService.setPrefStr(this, "voice_mode", "subtitle");
                ServerService.setPrefBool(this, "subtitle_bubble", true);
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{
                            android.Manifest.permission.RECORD_AUDIO}, 42);
                } else if (ServerService.instance != null) {
                    ServerService.instance.startListen();
                }
            } else if (ServerService.instance != null) {
                try {
                    org.json.JSONObject off = new org.json.JSONObject();
                    off.put("enabled", false);
                    ServerService.instance.listenControl(off);
                } catch (Throwable ignored) {}
            }
            onResume();
        });
        gen.addView(listenSw);
        gen.addView(text("Listen language:", 14.5f, MUTED));
        String listenLang = getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("listen_lang", "bn-IN+en-IN");
        for (String[] opt : new String[][]{
                {"bn-IN+en-IN", "Bengali + English (both)"},
                {"bn-IN", "Bengali only"},
                {"en-IN", "English only"}}) {
            Switch ls = new Switch(this);
            ls.setText(opt[1]); ls.setTextSize(14.5f); ls.setTextColor(TEXT);
            tintSwitch(ls);
            ls.setPadding(0, dp(8), 0, dp(8));
            ls.setChecked(opt[0].equals(listenLang));
            ls.setOnCheckedChangeListener((v, checked) -> {
                if (checked) {
                    ServerService.setPrefStr(this, "listen_lang", opt[0]);
                    if (ServerService.instance != null
                            && ServerService.prefBool(this, "listen_enabled", false))
                        ServerService.instance.startListen();
                    recreate();
                }
            });
            gen.addView(ls);
        }
        gen.addView(text("When Listen is ON, the mic stays always on "
                + "with no ring/ting sound, and songs are not "
                + "interrupted: Reflex listens locally for your voice "
                + "and only then starts recognition, so a playing song "
                + "is not paused in silence. Reflex hears Bengali and "
                + "English and sends the text to Muse. The subtitle "
                + "shows Muse's reply only — what you say is never "
                + "shown there. Android shows a green mic dot while "
                + "listening. POST /listen {\"enabled\":true} / "
                + "GET /voice/next.",
                14.5f, MUTED));
        EditText banner = field("Indicator banner seconds (default 3)",
                "banner_wait_s_str", "3", true);
        banner.setOnFocusChangeListener((v, has) -> {
            if (!has) {
                int secs = 3;
                try { secs = Integer.parseInt(banner.getText().toString().trim()); }
                catch (Exception ignored) {}
                ServerService.setPrefInt(this, "banner_wait_s",
                        Math.max(1, Math.min(30, secs)));
            }
        });
        gen.addView(banner);
        Button overlayBtn = button("Allow overlay indicator (display over apps)", BLUE);
        overlayBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {}
        });
        gen.addView(overlayBtn);
        settingsPage.addView(gen);

        // Access — amber
        LinearLayout acc = card();
        acc.addView(sectionHeader(AMBER, "key", "Access",
                "Bearer token, OAuth, public URL"));
        acc.addView(toggleSwitch("Bearer token authentication", "auth_enabled", true));
        acc.addView(text("OAuth needs a public tunnel/identity provider — not included. "
                + "Tailscale (private network) + bearer token is the access layer; "
                + "never expose this port publicly, especially with auth off.",
                14.5f, MUTED));
        Button regen = button("Regenerate device token", AMBER);
        regen.setOnClickListener(v -> {
            ServerService.regenerateDeviceToken(this);
            tokenShown = true;
            onResume();
        });
        acc.addView(regen);
        acc.addView(field("Public URL override (optional, display only)",
                "public_url", "", false));
        settingsPage.addView(acc);

        // Security — teal
        LinearLayout sec = card();
        sec.addView(sectionHeader(TEAL, "shield", "Security", "HTTPS, certificate"));
        sec.addView(text("\nHTTPS is not faked here: traffic rides your Tailscale "
                + "network, which is already WireGuard-encrypted end to end. "
                + "Keep the server off public networks and keep token auth on.",
                14.5f, MUTED));
        settingsPage.addView(sec);

        // Privacy — purple
        LinearLayout priv = card();
        priv.addView(sectionHeader(PURPLE, "eye", "Privacy Mode",
                "Hide personal data from AI providers"));
        priv.addView(toggleSwitch("Enable Privacy Mode", "privacy_mode", false));
        priv.addView(text("Categories (applied to screen/OCR text; screenshots "
                + "refused while on):", 14.5f, MUTED));
        priv.addView(toggleSwitch("Emails", "privacy_emails", true));
        priv.addView(toggleSwitch("Phone numbers", "privacy_phones", true));
        priv.addView(toggleSwitch("Addresses", "privacy_addresses", true));
        priv.addView(toggleSwitch("Names (heuristic, may over-mask)",
                "privacy_names", false));
        priv.addView(toggleSwitch("National IDs (Aadhaar/PAN/SSN)",
                "privacy_ids", true));
        priv.addView(toggleSwitch("Passwords / OTP / PIN values",
                "privacy_passwords", true));
        priv.addView(toggleSwitch("Payment cards / IBAN", "privacy_cards", true));
        String style = getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("privacy_style", "redact");
        for (String[] opt : new String[][]{
                {"redact", "Redaction: fully redact  [email redacted]"},
                {"pseudonym", "Redaction: pseudonymize  [email-3f2a]"}}) {
            Switch s = new Switch(this);
            s.setText(opt[1]); s.setTextSize(14.5f); s.setTextColor(TEXT);
            tintSwitch(s);
            s.setPadding(0, dp(8), 0, dp(8));
            s.setChecked(opt[0].equals(style));
            s.setOnCheckedChangeListener((v, checked) -> {
                if (checked) {
                    ServerService.setPrefStr(this, "privacy_style", opt[0]);
                    recreate();
                }
            });
            priv.addView(s);
        }
        settingsPage.addView(priv);

        // Tunnel — cyan
        LinearLayout tun = card();
        tun.addView(sectionHeader(CYAN, "cloud", "Tunnel",
                "Free E2E, Cloudflare, ngrok"));
        tun.addView(text("\nNo public tunnel is enabled or bundled — by design. "
                + "Providers like Free E2E / Cloudflare / ngrok would expose full "
                + "device control to the internet. Use Tailscale instead: same "
                + "account on phone + Muse machine, then MCP URL "
                + "http://100.x.x.x:8765/mcp with your token. If you ever add a "
                + "tunnel yourself, token authentication must stay ON.",
                14.5f, MUTED));
        settingsPage.addView(tun);

        // MCP Tools — pink
        LinearLayout tools = card();
        tools.addView(sectionHeader(PINK, "wrench", "MCP Tools",
                "Enable or disable tool groups"));
        tools.addView(toggleSwitch("Shell tool", "tool_shell", true));
        tools.addView(toggleSwitch("Elevated shell (Shizuku)", "tool_elevated", true));
        tools.addView(toggleSwitch("Files tool", "tool_files", true));
        tools.addView(toggleSwitch("Clipboard tool", "tool_clipboard", true));
        tools.addView(text("Screen/OCR/plan/tap/key tools are always available "
                + "while accessibility is on.", 14.5f, MUTED));
        settingsPage.addView(tools);

        // Shell — green
        LinearLayout shell = card();
        shell.addView(sectionHeader(GREEN, "terminal", "Shell",
                "Shell commands, elevation, limits"));
        shell.addView(toggleSwitch("Allow elevated commands (Shizuku)",
                "tool_elevated", true));
        shell.addView(toggleSwitch("Auto-allow elevation requests (stored; "
                + "Shizuku grant itself is in Shizuku app)",
                "shell_auto_allow", false));
        shell.addView(text("Blocklist — one whole-command pattern per line, "
                + "* = wildcard. Example: rm -rf *", 14.5f, MUTED));
        EditText block = field("Blocklist patterns", "shell_blocklist", "", false);
        block.setSingleLine(false); block.setMinLines(3);
        shell.addView(block);
        EditText maxRun = field("Max running shell commands (default 4)",
                "shell_max_running_str", "4", true);
        maxRun.setOnFocusChangeListener((v, has) -> {
            if (!has) {
                int n = 4;
                try { n = Integer.parseInt(maxRun.getText().toString().trim()); }
                catch (Exception ignored) {}
                ServerService.setPrefInt(this, "shell_max_running",
                        Math.max(1, Math.min(16, n)));
            }
        });
        shell.addView(maxRun);
        EditText keep = field("Finished commands kept (default 20)",
                "shell_keep_finished_str", "20", true);
        keep.setOnFocusChangeListener((v, has) -> {
            if (!has) {
                int n = 20;
                try { n = Integer.parseInt(keep.getText().toString().trim()); }
                catch (Exception ignored) {}
                ServerService.setPrefInt(this, "shell_keep_finished",
                        Math.max(0, Math.min(200, n)));
            }
        });
        shell.addView(keep);
        settingsPage.addView(shell);

        // Permissions — orange
        LinearLayout perm = card();
        perm.addView(sectionHeader(ORANGE, "lock", "Permissions",
                "Accessibility, display overlay, notifications, storage, Shizuku"));
        Button a11yBtn = button("Open accessibility settings", ORANGE);
        a11yBtn.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        perm.addView(a11yBtn);
        // the user 2026-12-26: display overlay permission beside accessibility.
        Button overlayPermBtn = button(
                "Display overlay permission (display over apps)", BLUE);
        overlayPermBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {}
        });
        perm.addView(overlayPermBtn);
        perm.addView(text("Overlay indicator: "
                + (Settings.canDrawOverlays(this) ? "● allowed" : "○ not allowed"),
                14.5f, MUTED));
        Button shizukuBtn = button("Request Shizuku permission (elevated shell)", GREEN);
        shizukuBtn.setOnClickListener(v -> {
            try {
                if (rikka.shizuku.Shizuku.pingBinder()
                        && rikka.shizuku.Shizuku.checkSelfPermission()
                                != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    rikka.shizuku.Shizuku.requestPermission(1001);
            } catch (Throwable ignored) {}
            onResume();
        });
        perm.addView(shizukuBtn);
        Button storageBtn = button("Grant storage access (files)", INDIGO);
        storageBtn.setOnClickListener(v -> {
            requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE}, 1002);
            try {
                startActivity(new Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {}
        });
        perm.addView(storageBtn);
        Button notifBtn = button("Grant notification permission", PINK);
        notifBtn.setOnClickListener(v -> {
            if (android.os.Build.VERSION.SDK_INT >= 33)
                requestPermissions(new String[]{
                        android.Manifest.permission.POST_NOTIFICATIONS}, 1003);
            new android.os.Handler(getMainLooper()).postDelayed(this::onResume, 600);
        });
        perm.addView(notifBtn);
        perm.addView(text("Optional and NOT requested by this app: camera, "
                + "microphone, contacts, calls, location. Grant only in Android "
                + "Settings if you ever need them; Reflex does not use them.",
                14.5f, MUTED));
        settingsPage.addView(perm);

        // Storage — indigo
        LinearLayout stor = card();
        stor.addView(sectionHeader(INDIGO, "folder", "Storage",
                "Built-in locations, write/delete"));
        stor.addView(text("\nBuilt-in locations: /sdcard (Download, Pictures, …), "
                + "/data/local/tmp, app folders. Reading needs all-files access "
                + "for shared storage.", 14.5f, MUTED));
        stor.addView(toggleSwitch("Allow file write", "storage_write", false));
        stor.addView(toggleSwitch("Allow file delete", "storage_delete", false));
        settingsPage.addView(stor);
    }

    private void buildAboutPage() {
        LinearLayout about = card();
        about.addView(sectionHeader(ACCENT, "info", "About Muse Reflex",
                "Version " + ServerService.VERSION));
        about.addView(text("\nMuse is the brain; this app is only fast local "
                + "hands/eyes — tap, swipe, type, screen text, OCR, screenshot, "
                + "shell, files, clipboard, over MCP or HTTP on your private "
                + "Tailscale network. No model inside, no ads.\n\n"
                + "Anyone with your token who can reach this device can control "
                + "it. Share the token only with your own Muse, keep auth on, "
                + "and stop the server / disable accessibility when not in use.\n\n"
                + "Replaces ARC's Tunnel/OAuth/HTTPS with Tailscale + token. "
                + "Shizuku is optional, only for elevated shell.",
                15.5f, TEXT));
        aboutPage.addView(about);
    }

    static List<String> localIps() {
        List<String> ips = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress())
                        ips.add(a.getHostAddress() + " (" + ni.getDisplayName() + ")");
                }
            }
        } catch (Throwable ignored) {}
        return ips;
    }

    @Override protected void onPause() {
        super.onPause();
        fastTicker.removeCallbacks(fastTick);
        fastTickerRunning = false;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode,
                                              android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1083) {
            if (resultCode == RESULT_OK && data != null) {
                // MediaProjection needs the service in foreground with
                // mediaProjection type before createVirtualDisplay.
                try { startForegroundService(new Intent(this, ServerService.class)); }
                catch (Throwable ignored) {}
                if (ServerService.instance != null)
                    ServerService.instance.enableProjectionType();
                LiveStream.start(this, resultCode, data);
            }
            refreshFastStatus();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (!fastTickerRunning) {
            fastTickerRunning = true;
            fastTicker.post(fastTick);
        }
        refreshFastStatus();
        if (status == null) return;
        boolean a11y = ReflexAccessibilityService.instance != null;
        String shizuku;
        try {
            boolean binder = rikka.shizuku.Shizuku.pingBinder();
            shizuku = !binder ? "not running"
                    : (rikka.shizuku.Shizuku.checkSelfPermission()
                            == android.content.pm.PackageManager.PERMISSION_GRANTED
                            ? "granted (uid " + rikka.shizuku.Shizuku.getUid() + ")"
                            : "running, permission NOT granted");
        } catch (Throwable e) { shizuku = "error " + e; }
        boolean notif = android.os.Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean storage = android.os.Environment.isExternalStorageManager();
        boolean auth = ServerService.prefBool(this, "auth_enabled", true);
        boolean privacy = ServerService.prefBool(this, "privacy_mode", false);

        authBanner.setVisibility(auth ? View.GONE : View.VISIBLE);
        authBanner.setText("Warning: server has no authentication — anyone who can reach "
                + "this device can control it. Turn token auth on in Settings → Access.");

        String dot = ServerService.running ? "● " : "○ ";
        serviceStatus.setText(dot + "MCP Server: "
                + (ServerService.running ? "Running" : "Stopped")
                + "\n" + dot + "HTTP endpoints: "
                + (ServerService.running ? "Running" : "Stopped")
                + "\n○ Event Channel: not used (MCP is request/response)");
        serviceStatus.setTextColor(ServerService.running ? TEXT : MUTED);

        StringBuilder ip = new StringBuilder();
        for (String s : localIps())
            ip.append("\n  ").append(s).append(":").append(ServerService.PORT);
        if (ip.length() == 0) ip.append(" (no network)");
        connInfo.setText("IP:" + ip
                + "\nPort: " + ServerService.PORT
                + "\nMCP URL: " + mcpUrl()
                + "\nAuth: " + (auth ? "bearer token ON" : "OFF — warning above"));
        String tok = ServerService.deviceToken(this);
        tokenView.setText("Token: " + (tokenShown ? tok
                : tok.substring(0, Math.min(4, tok.length())) + "••••••••••••••••"));

        status.setText("Accessibility: " + (a11y ? "● enabled" : "○ NOT enabled")
                + "\nShizuku: " + shizuku
                + "\nStorage (all files): " + (storage ? "● granted" : "○ NOT granted")
                + "\nNotifications: " + (notif ? "● granted" : "○ NOT granted")
                + "\nOverlay indicator: "
                + (Settings.canDrawOverlays(this) ? "● allowed" : "○ not allowed")
                + "\nPrivacy Mode: " + (privacy ? "● ON" : "○ off"));
        if (bannerStatus != null) {
            bannerStatus.setText(ServerService.running ? "● Running" : "○ Stopped");
            bannerStatus.setTextColor(ServerService.running ? GREEN : MUTED);
        }
    }
}
