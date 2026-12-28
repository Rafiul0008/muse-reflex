package com.muse.reflex;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class ServerService extends Service {
    static final int PORT = 8765;
    static final String VERSION = "10.115";
    static volatile boolean running = false;
    static volatile ServerService instance = null;
    // Live panel state for the app UI toggles (updated on main thread).
    static volatile boolean studyPanelOn = false;
    static volatile boolean browserPanelOn = false;
    static volatile String browserPanelError = "";
    static volatile String browserLastUrl = "";
    static volatile String browserLastTitle = "";
    static volatile boolean browserPlayingUi = false;
    static volatile boolean thirdPanelOn = false;
    static final boolean[] extraPanelOn = new boolean[3]; // Panel 4/5/6, off by default (battery)
    static volatile String thirdLastUrl = "";

    // ---------- v8 settings (General / MCP Tools / Privacy Mode) ----------
    // Persisted toggles set from MainActivity, enforced in HTTP + MCP routes.
    static boolean prefBool(Context ctx, String key, boolean dflt) {
        return ctx.getSharedPreferences("reflex", MODE_PRIVATE).getBoolean(key, dflt);
    }
    static void setPrefBool(Context ctx, String key, boolean v) {
        ctx.getSharedPreferences("reflex", MODE_PRIVATE).edit().putBoolean(key, v).apply();
    }
    boolean autoStart() { return prefBool(this, "auto_start", true); }
    boolean toolShell() { return prefBool(this, "tool_shell", true); }
    boolean toolElevated() { return prefBool(this, "tool_elevated", true); }
    boolean toolFiles() { return prefBool(this, "tool_files", true); }
    boolean toolClipboard() { return prefBool(this, "tool_clipboard", true); }
    boolean privacyMode() { return prefBool(this, "privacy_mode", false); }
    boolean authEnabled() { return prefBool(this, "auth_enabled", true); }
    boolean adBlocking() { return prefBool(this, "ad_blocking", true); }
    // Fast Mode (Freefall-style) feature toggles, shown in the app UI.
    boolean fastStreaming() { return prefBool(this, "fast_streaming", true); }
    boolean fastLines() { return prefBool(this, "fast_lines", true); }
    boolean fastInstant() { return prefBool(this, "fast_instant", true); }
    boolean safetyGate() { return prefBool(this, "safety_gate", true); }
    boolean pauseOnTouch() { return prefBool(this, "pause_on_touch", true); }
    boolean dryRunDefault() { return prefBool(this, "dry_run_default", false); }
    // Hidden display / settle / pre-warm / cleanup (v10.58, own design).
    boolean hiddenDisplayEnabled() { return prefBool(this, "hidden_display", true); }
    boolean hiddenPrewarm() { return prefBool(this, "hidden_prewarm_v2", false); } // default OFF: warm hidden display caused scroll jitter (28% CPU idle, 2026-12-26)
    boolean screenSettleEnabled() { return prefBool(this, "screen_settle", true); }
    boolean hiddenCleanup() { return prefBool(this, "hidden_cleanup", true); }
    boolean fastTextNodes() { return prefBool(this, "fast_text_nodes", true); }
    // OsmoDive-inspired speed features (v10.66, MIT credit in NOTICES.md).
    // Ideas reimplemented for Android; no OsmoDive code copied.
    boolean instantRouter() { return prefBool(this, "instant_router", true); }
    // Tablet Router (v10.67): the tablet itself decides simple vs hard.
    // Simple runs on-device at once; hard is handed to Muse untouched.
    // No new security gate (the user excluded it); existing Safety Gate stays.
    boolean fastPolicy() { return prefBool(this, "fast_policy", true); }
    static volatile long lastRouteMs = -1;
    static final java.util.concurrent.atomic.AtomicLong fastBlocks =
            new java.util.concurrent.atomic.AtomicLong();
    boolean tabletRouterEnabled() { return prefBool(this, "tablet_router", true); }
    static final java.util.concurrent.atomic.AtomicLong tabletSimpleCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong tabletHardCount =
            new java.util.concurrent.atomic.AtomicLong();
    // 10.85 Medium Router: deterministic multi-step rules executed
    // fully on-tablet (no cloud decision per step).
    boolean mediumRouterEnabled() { return prefBool(this, "medium_router", true); }
    // 10.92 Stroke Engine: continuous curved-path handwriting on-tablet.
    boolean strokeEngineEnabled() { return prefBool(this, "stroke_engine", true); }
    static final java.util.concurrent.atomic.AtomicLong strokeCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong tabletMediumCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong tabletMediumActions =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile String tabletMediumLastRule = "";
    static volatile long tabletRouterLastAt = 0;
    static volatile String tabletRouterLastDecision = "";
    static volatile String tabletRouterLastReason = "";
    static volatile String tabletRouterLastCommand = "";
    static volatile long tabletRouterLastDecisionMs = 0;
    boolean numberedTargets() { return prefBool(this, "numbered_targets", true); }
    boolean stepStream() { return prefBool(this, "step_stream", true); }
    boolean earlyScan() { return prefBool(this, "early_scan", true); }
    boolean scanBudget() { return prefBool(this, "scan_budget", true); }
    boolean futureTap() { return prefBool(this, "future_tap", true); }
    // 10.69 Panel Paste: Gecko Sheets grid ignores synthetic typing /
    // accessibility paste (cell selects, text never lands). Real paste
    // needs a ClipboardEvent carrying text/plain (+ text/html table for
    // TSV) dispatched into the page, plus Android clipboard set first.
    boolean panelPaste() { return prefBool(this, "panel_paste", true); }
    static final java.util.concurrent.atomic.AtomicLong panelPasteCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long panelPasteLastAt = 0;
    static volatile String panelPasteLastCell = "";
    // 10.74 in-loop rescue (OsmoDive loop): name-verify inside the
    // streamed plan; mismatch stops that line, switches route, counts.
    static final java.util.concurrent.atomic.AtomicLong selfRescueCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long selfRescueLastAt = 0;
    static volatile String selfRescueLast = "";
    // 10.75 invisible internals under Plan2/Warm Start (no new UI):
    // incremental diff, Plan2 guards, route replay of Muse's plans.
    static final java.util.concurrent.atomic.AtomicLong diffCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long diffLastMs = 0;
    static volatile long diffSeq = 0;
    static final java.util.concurrent.atomic.AtomicLong guardCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile String guardLast = "";
    static final java.util.concurrent.atomic.AtomicLong routeSaveCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong routeReplayCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong routeMissCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static final Object diffLock = new Object();
    private static java.util.LinkedHashMap<String, JSONObject> diffPrev = null;
    private static String diffPrevPackage = "";
    private static final Object routeLock = new Object();
    // 10.76 live eye + local hand: task-time only. /task_watch start
    // arms a guard watcher thread (safe labels only) and long-poll
    // screen-change waits; stop / stop-all / timeout disarms it.
    static final java.util.concurrent.atomic.AtomicLong liveEyeCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong guardWatchCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong guardWatchFired =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile boolean taskWatchActive = false;
    static volatile long taskWatchStartedAt = 0;
    static volatile long taskWatchDeadline = 0;
    static volatile String taskWatchLastGuard = "";
    private static volatile String lastMissKey = "";
    private static volatile long lastMissHash = 0;
    // Pre-open/Ready: target opened + cell selected in a small panel
    // while research runs elsewhere, so paste lands at once.
    boolean preopenEnabled() { return prefBool(this, "preopen_ready", true); }
    static final java.util.concurrent.atomic.AtomicLong preopenCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long preopenLastAt = 0;
    static volatile String preopenLast = "";
    // Task Stream: continuous frames for the whole task only,
    // auto-stops at task end / stop word (no idle frame-taking).
    boolean taskStreamEnabled() { return prefBool(this, "task_stream", true); }
    static volatile boolean taskStreamRunning = false;
    static volatile String taskStreamId = "";
    static volatile long taskStreamStartedAt = 0;
    static final java.util.concurrent.atomic.AtomicLong taskStreamFrames =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong taskStreamChanged =
            new java.util.concurrent.atomic.AtomicLong();
    boolean siteSearch() { return prefBool(this, "site_search", true); }
    boolean smallPrompt() { return prefBool(this, "small_prompt", true); }
    boolean a11yPrewarm() { return prefBool(this, "a11y_prewarm", true); }
    boolean adaptiveSettle() { return prefBool(this, "adaptive_settle", true); }
    static volatile long settleQuietMs = 200; // adapts 80..400 by history
    static final java.util.concurrent.atomic.AtomicLong futureTapCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long futureTapLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong siteSearchCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long siteSearchLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong routerCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long routerLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong targetsCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long targetsLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong stepStreamCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long stepStreamLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong earlyScanCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long earlyScanLastAt = 0;
    // Early-scan snapshot: scanned the moment a command starts forming,
    // reused while fresh so the decision round-trip reads nothing twice.
    static volatile JSONObject earlySnapshot = null;
    static volatile long earlySeq = -1;
    static volatile long earlySnapshotAt = 0;
    static volatile JSONArray lastTargets = null;
    static volatile long lastTargetsAt = 0;
    static volatile String lastTargetsPackage = "";
    static volatile long hiddenLastActionAt = 0;
    static volatile String hiddenLastAction = "";
    static volatile long settleLastMs = 0;
    static volatile long settleCount = 0;

    // Live Fast Mode status, read by MainActivity for the visible
    // running/idle indicators (updated while the app is open).
    static final java.util.concurrent.atomic.AtomicInteger streamActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong streamFramesSent =
            new java.util.concurrent.atomic.AtomicLong(
                    System.currentTimeMillis() / 1000);
    static volatile long streamLastFrameAt = 0;
    static volatile long streamStartedAt = 0;
    static final java.util.concurrent.atomic.AtomicInteger linesActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong linesExecuted =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long linesLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong instantCount =
            new java.util.concurrent.atomic.AtomicLong();
    // 10.82 Logo Stop (the user 2026-12-25): hidden stop button on the
    // overlay logo. While a plan/lines batch runs the logo pill stays
    // visible and touchable; tapping it stopAll()s immediately.
    boolean logoStopEnabled() { return prefBool(this, "logo_stop", true); }
    // 10.83 Live Screen Streaming (MediaProjection) + Route Memory.
    boolean liveStreamEnabled() { return prefBool(this, "live_stream", true); }
    boolean routeMemoryEnabled() { return prefBool(this, "route_memory", true); }
    static final java.util.concurrent.atomic.AtomicLong logoStopCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long logoStopLastAt = 0;
    static int execActive() { return (int) plan2Active.get() + linesActive.get(); }
    /** Logo tap handler: immediate stop-all, counted. */
    void onLogoStopTap() {
        if (!logoStopEnabled()) return;
        logoStopCount.incrementAndGet();
        logoStopLastAt = System.currentTimeMillis();
        stopAll();
        try { CursorOverlay.hide(); } catch (Throwable ignored) {}
    }
    private void hideIndicatorNow() {
        try {
            android.view.WindowManager wm = (android.view.WindowManager)
                    getSystemService(WINDOW_SERVICE);
            if (indicatorView != null) {
                try { wm.removeView(indicatorView); } catch (Throwable ignored) {}
                indicatorView = null;
            }
            indicatorGen++;
        } catch (Throwable ignored) {}
    }
    static volatile long instantLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong riskyBlocked =
            new java.util.concurrent.atomic.AtomicLong();
    String prefStr(String key, String dflt) {
        return getSharedPreferences("reflex", MODE_PRIVATE).getString(key, dflt);
    }
    int prefInt(String key, int dflt) {
        return getSharedPreferences("reflex", MODE_PRIVATE).getInt(key, dflt);
    }
    static void setPrefStr(Context ctx, String key, String v) {
        ctx.getSharedPreferences("reflex", MODE_PRIVATE).edit().putString(key, v).apply();
    }
    static void setPrefInt(Context ctx, String key, int v) {
        ctx.getSharedPreferences("reflex", MODE_PRIVATE).edit().putInt(key, v).apply();
    }

    // ---------- Brain selector (10.97) ----------
    // Two selectable brains behind the SAME phone-control interface
    // (same port, auth, permissions, Stop, stroke batches):
    //   muse  - the working Muse AI + Reflex connection (default, active)
    //   codex - future Codex MCP client; "Not connected" until that
    //           client itself calls MCP health AND screen_text here.
    // Selecting Codex never switches control silently: Muse stays the
    // active brain until Codex is verified, and the UI/health say so.
    static String brainSelected(Context ctx) {
        String b = ctx.getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("brain_mode", "muse");
        return ("codex".equals(b) || "antigravity".equals(b)) ? b : "muse";
    }
    static long prefLong(Context ctx, String key) {
        return ctx.getSharedPreferences("reflex", MODE_PRIVATE).getLong(key, 0L);
    }
    static void setPrefLong(Context ctx, String key, long v) {
        ctx.getSharedPreferences("reflex", MODE_PRIVATE).edit().putLong(key, v).apply();
    }
    /** Codex counts as connected only after ITS OWN MCP client has
     *  successfully called health and screen_text (recorded below),
     *  and was seen recently. Anything else is "Not connected". */
    static boolean brainVerified(Context ctx, String brain) {
        return prefLong(ctx, brain + "_health_at") > 0
                && prefLong(ctx, brain + "_screen_text_at") > 0;
    }
    static boolean brainConnectedNow(Context ctx, String brain) {
        if (!brainVerified(ctx, brain)) return false;
        long last = Math.max(prefLong(ctx, brain + "_health_at"),
                prefLong(ctx, brain + "_screen_text_at"));
        return System.currentTimeMillis() - last < 15 * 60 * 1000L;
    }
    static boolean codexVerified(Context ctx) {
        return brainVerified(ctx, "codex");
    }
    static boolean codexConnectedNow(Context ctx) {
        return brainConnectedNow(ctx, "codex");
    }
    static String brainActive(Context ctx) {
        // The user's explicit selection IS the switch (never silent:
        // it only changes when they tap the selector). Codex becomes
        // active only while selected AND verified-connected; if it
        // drops, Muse stays active and health/UI say why.
        String sel = brainSelected(ctx);
        if (!"muse".equals(sel) && brainConnectedNow(ctx, sel))
            return sel;
        return "muse";
    }
    static JSONObject brainJson(Context ctx) throws Exception {
        JSONObject b = new JSONObject();
        String sel = brainSelected(ctx);
        boolean verified = codexVerified(ctx);
        boolean connected = codexConnectedNow(ctx);
        b.put("selected", sel);
        b.put("active", brainActive(ctx));
        b.put("muse_status", "connected");
        b.put("codex_status", connected ? "connected" : "not_connected");
        b.put("codex_verified", verified);
        b.put("codex_health_at", prefLong(ctx, "codex_health_at"));
        b.put("codex_screen_text_at", prefLong(ctx, "codex_screen_text_at"));
        b.put("codex_client", ctx.getSharedPreferences("reflex", MODE_PRIVATE)
                .getString("codex_client", ""));
        boolean agVerified = brainVerified(ctx, "antigravity");
        boolean agConnected = brainConnectedNow(ctx, "antigravity");
        b.put("antigravity_status",
                agConnected ? "connected" : "not_connected");
        b.put("antigravity_verified", agVerified);
        b.put("antigravity_health_at",
                prefLong(ctx, "antigravity_health_at"));
        b.put("antigravity_screen_text_at",
                prefLong(ctx, "antigravity_screen_text_at"));
        b.put("antigravity_client",
                ctx.getSharedPreferences("reflex", MODE_PRIVATE)
                        .getString("antigravity_client", ""));
        b.put("switch_policy", "never_silent");
        if (!"muse".equals(sel) && !brainConnectedNow(ctx, sel))
            b.put("notice", sel + " is selected but not connected. "
                    + "Muse remains the active brain; nothing was switched.");
        return b;
    }
    // Last MCP clientInfo name seen on initialize (per process).
    static volatile String lastMcpClient = "";

    private static final java.util.regex.Pattern EMAIL_RE =
            java.util.regex.Pattern.compile(
                    "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final java.util.regex.Pattern IBAN_RE =
            java.util.regex.Pattern.compile("\\b[A-Z]{2}\\d{2}(?:[ ]?[A-Z0-9]{4}){2,7}(?:[ ]?[A-Z0-9]{1,3})?\\b");
    private static final java.util.regex.Pattern CARD_RE =
            java.util.regex.Pattern.compile("\\b(?:\\d[ -]?){12,18}\\d\\b");
    private static final java.util.regex.Pattern AADHAAR_RE =
            java.util.regex.Pattern.compile("\\b\\d{4}[ ]\\d{4}[ ]\\d{4}\\b");
    private static final java.util.regex.Pattern PAN_RE =
            java.util.regex.Pattern.compile("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b");
    private static final java.util.regex.Pattern SSN_RE =
            java.util.regex.Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");
    private static final java.util.regex.Pattern PASSWORD_RE =
            java.util.regex.Pattern.compile(
                    "(?i)(password|passwd|pwd|otp|pin)(\\s*[:=]\\s*)\\S+");
    private static final java.util.regex.Pattern ADDRESS_RE =
            java.util.regex.Pattern.compile(
                    "(?i)\\b\\d{1,5}[A-Za-z]?\\s+[A-Za-z0-9. ]{2,40}?"
                    + "(street|st\\.|road|rd\\.|avenue|ave\\.|lane|nagar|para|pur|gram|district|pin\\s*code)\\b[^,\\n]{0,40}");
    private static final java.util.regex.Pattern NAME_RE =
            java.util.regex.Pattern.compile("\\b[A-Z][a-z]{2,}(?:\\s+[A-Z][a-z]{2,}){1,2}\\b");
    // 9+ digits, optionally +-prefixed and separated by space/-/( ) :
    // phone numbers and long account-style numbers. Short numbers, times
    // (9:43) and bounds (JSON ints, not strings) are untouched.
    private static final java.util.regex.Pattern PHONE_RE =
            java.util.regex.Pattern.compile("\\+?\\d(?:[\\s\\-()]?\\d){8,}");

    private String redact(String category, String matched) {
        // style: "redact" = [email redacted]; "pseudonym" = stable
        // placeholder like [email-3f2a] (same value -> same placeholder).
        if ("pseudonym".equals(prefStr("privacy_style", "redact")))
            return "[" + category + "-"
                    + Integer.toHexString(matched.hashCode() & 0xffff) + "]";
        return "[" + category + " redacted]";
    }

    private String applyRe(String s, java.util.regex.Pattern re, String category) {
        java.util.regex.Matcher m = re.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find())
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    "password".equals(category)
                            ? m.group(1) + m.group(2) + redact(category, m.group())
                            : redact(category, m.group())));
        m.appendTail(sb);
        return sb.toString();
    }

    String maskText(String s) {
        if (s == null || s.isEmpty()) return s;
        if (prefBool(this, "privacy_passwords", true))
            s = applyRe(s, PASSWORD_RE, "password");
        if (prefBool(this, "privacy_cards", true)) {
            s = applyRe(s, IBAN_RE, "iban");
            s = applyRe(s, CARD_RE, "card");
        }
        if (prefBool(this, "privacy_ids", true)) {
            s = applyRe(s, AADHAAR_RE, "id");
            s = applyRe(s, PAN_RE, "id");
            s = applyRe(s, SSN_RE, "id");
        }
        if (prefBool(this, "privacy_emails", true))
            s = applyRe(s, EMAIL_RE, "email");
        if (prefBool(this, "privacy_phones", true))
            s = applyRe(s, PHONE_RE, "phone");
        if (prefBool(this, "privacy_addresses", true))
            s = applyRe(s, ADDRESS_RE, "address");
        if (prefBool(this, "privacy_names", false))
            s = applyRe(s, NAME_RE, "name");
        return s;
    }

    /** Privacy Mode: mask emails/phones in every string of a JSON tree
     *  (screen nodes, OCR blocks/lines/words, find/wait results). */
    JSONObject applyPrivacy(JSONObject o) {
        if (o == null || !privacyMode()) return o;
        maskJson(o);
        return o;
    }
    private void maskJson(Object v) {
        try {
            if (v instanceof JSONObject) {
                JSONObject o = (JSONObject) v;
                java.util.Iterator<String> it = o.keys();
                java.util.List<String> keys = new java.util.ArrayList<>();
                while (it.hasNext()) keys.add(it.next());
                for (String k : keys) {
                    Object child = o.opt(k);
                    if (child instanceof String) o.put(k, maskText((String) child));
                    else maskJson(child);
                }
            } else if (v instanceof JSONArray) {
                JSONArray a = (JSONArray) v;
                for (int i = 0; i < a.length(); i++) {
                    Object child = a.opt(i);
                    if (child instanceof String) a.put(i, maskText((String) child));
                    else maskJson(child);
                }
            }
        } catch (Exception ignored) {}
    }
    private ServerSocket server;
    private final java.util.concurrent.atomic.AtomicInteger shellRunning =
            new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.List<String> shellHistory =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private volatile long lastTapAt = 0;

    // async type_loop jobs (forwarder drops HTTP responses >~15 s)
    static class Job {
        final String id;
        volatile String status = "running"; // running|done|error
        volatile int typed = 0;
        final JSONArray log = new JSONArray();
        volatile JSONObject result = null;
        final long startedAt = System.currentTimeMillis();
        Job(String id) { this.id = id; }
    }
    private final java.util.Map<String, Job> jobs =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());
    private final java.util.concurrent.atomic.AtomicLong jobSeq =
            new java.util.concurrent.atomic.AtomicLong();

    @Override public IBinder onBind(Intent i) { return null; }
    private android.app.Notification foregroundNotification = null;
    /** Camera panel needs a camera-type FGS, otherwise Android disables
     *  the camera by policy (foreground-only appop) after 1-2 minutes. */
    void updateForegroundType(boolean camera){
        try{
            if(foregroundNotification==null) return;
            int type = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    | (camera ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA : 0)
                    // Grant-survival (the user 2026-12-25): dropping the
                    // mediaProjection FGS type kills the projection and
                    // forces a re-grant. Once granted, always keep it.
                    | (LiveStream.granted
                        ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0)
                    | (listenEnabled() && micPermissionGranted()
                        ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
            startForeground(1, foregroundNotification, type);
            android.util.Log.i("ReflexCamera","foreground type camera="+camera);
        }catch(Throwable t){
            android.util.Log.e("ReflexCamera","foreground type failed camera="+camera,t);
            try{ startForeground(1, foregroundNotification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    | (LiveStream.granted
                        ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0));
            }catch(Throwable ignored){}
        }
    }

    /** 10.83: after the user grants screen capture, promote the FGS
     *  to include mediaProjection type (required before
     *  createVirtualDisplay on Android 14+). */
    void enableProjectionType() {
        try {
            if (foregroundNotification == null) return;
            int type = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    | android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    | (cameraPanelOn ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA : 0)
                    | (listenEnabled() && micPermissionGranted()
                        ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
            startForeground(1, foregroundNotification, type);
        } catch (Throwable t) {
            android.util.Log.e("ReflexLive", "projection FGS type failed", t);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(
                "reflex", "Muse Reflex", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "reflex")
                .setContentTitle("Muse Reflex running")
                .setContentText("Local executor on port " + PORT)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build();
        foregroundNotification = n;
        // Preserve camera type across service restarts: downgrading to
        // mediaPlayback-only makes Android reject camera by policy.
        updateForegroundType(cameraPanelOn);
        if (!running) {
            running = true;
            new Thread(this::serve, "reflex-http").start();
        }
        if (listenEnabled()) startListen();
        startHiddenHousekeeping();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        stopListenInternal();
        running = false;
        if (instance == this) instance = null;
        studyPanelOn = false; browserPanelOn = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private void serve() {
        try {
            String bindMode = prefStr("bind_mode", "network");
            java.net.InetAddress bindAddr = null; // network = 0.0.0.0
            if ("localhost".equals(bindMode))
                bindAddr = java.net.InetAddress.getByName("127.0.0.1");
            else if ("specific".equals(bindMode)) {
                String ip = prefStr("bind_ip", "").trim();
                if (!ip.isEmpty()) bindAddr = java.net.InetAddress.getByName(ip);
            }
            server = bindAddr == null ? new ServerSocket(PORT)
                    : new ServerSocket(PORT, 50, bindAddr);
            while (running) {
                Socket s = server.accept();
                new Thread(() -> handle(s)).start();
            }
        } catch (Exception e) {
            running = false;
        }
    }

    // HTTP/1.1 keep-alive: loop reading requests on one socket so a client
    // (requests.Session / http.client) pays the Tailscale-relay connect cost
    // once, not per request. Single-request clients (Connection: close, or
    // HTTP/1.0 without keep-alive) still get exactly one response then EOF.
    // Idle connections time out after 30 s; max 100 requests per connection.
    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setTcpNoDelay(true);
            OutputStream out = sock.getOutputStream();
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            for (int reqNo = 0; reqNo < 100; reqNo++) {
                sock.setSoTimeout(30000);
                String line;
                try {
                    line = readLine(in);
                    while (line != null && line.isEmpty()) line = readLine(in); // stray CRLF
                } catch (java.net.SocketTimeoutException e) {
                    return; // idle keep-alive connection: close silently
                }
                if (line == null) return; // client closed
                String[] parts = line.split(" ");
                if (parts.length < 2) {
                    respondJson(out, 400, err("bad request line"), false);
                    return;
                }
                String method = parts[0], fullPath = parts[1];
                String httpVersion = parts.length > 2 ? parts[2] : "HTTP/1.0";
                String path = fullPath.split("\\?")[0];
                Map<String, String> headers = new HashMap<>();
                String h;
                boolean headersComplete = false;
                int headerBytes = 0;
                while ((h = readLine(in)) != null) {
                    headerBytes += h.length() + 2;
                    if (headerBytes > 65536) break;
                    if (h.isEmpty()) { headersComplete = true; break; }
                    int i = h.indexOf(':');
                    if (i > 0) headers.put(h.substring(0, i).trim().toLowerCase(),
                            h.substring(i + 1).trim());
                }
                if (!headersComplete) return;
                String conn = headers.getOrDefault("connection", "").toLowerCase();
                boolean keepAlive = conn.contains("keep-alive")
                        || (httpVersion.equalsIgnoreCase("HTTP/1.1")
                            && !conn.contains("close"));
                if (reqNo == 99) keepAlive = false;
                int len = 0;
                try { len = Integer.parseInt(headers.getOrDefault("content-length", "0")); }
                catch (Exception ignored) {}
                if (len < 0 || len > 5_000_000) {
                    respondJson(out, 413, err("body too large"), false);
                    return;
                }
                if (headers.getOrDefault("expect", "").toLowerCase().contains("100-continue")) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
                // POST /lines with chunked body: true duplex. Each complete
                // line is executed as it arrives and its NDJSON result is
                // flushed back before the next line is even sent, instead of
                // buffering the whole body first (Freefall-style streaming).
                if (method.equals("POST")
                        && (path.equals("/lines") || path.equals("/steps"))
                        && headers.getOrDefault("transfer-encoding", "")
                                .toLowerCase().contains("chunked")) {
                    if (!isAuthed(headers)) {
                        respondJson(out, 401, err("unauthorized"), false);
                        return;
                    }
                    String gate = fastGateError(path);
                    if (gate != null) {
                        respondJson(out, 403, err(gate), false);
                        return;
                    }
                    ReflexAccessibilityService a11y = ReflexAccessibilityService.instance;
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), false);
                        return;
                    }
                    showToolIndicator(method + " " + path);
                    streamLinesChunked(a11y, in, out, parseQuery(fullPath), sock,
                            path.substring(1));
                    return;
                }
                // Read exactly Content-Length BYTES (v5 read chars, which
                // mis-framed non-ASCII bodies and would poison keep-alive),
                // or decode chunked transfer-encoding if the client used it.
                String body;
                if (headers.getOrDefault("transfer-encoding", "")
                        .toLowerCase().contains("chunked")) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    while (true) {
                        String sizeLine = readLine(in);
                        if (sizeLine == null) return;
                        int chunk;
                        try { chunk = Integer.parseInt(
                                sizeLine.split(";")[0].trim(), 16); }
                        catch (Exception e) { return; }
                        if (chunk == 0) { // trailers until blank line
                            String t;
                            while ((t = readLine(in)) != null && !t.isEmpty()) {}
                            break;
                        }
                        if (bos.size() + chunk > 5_000_000) return;
                        byte[] cb = new byte[chunk];
                        int cr = 0;
                        while (cr < chunk) {
                            int r = in.read(cb, cr, chunk - cr);
                            if (r < 0) return;
                            cr += r;
                        }
                        bos.write(cb);
                        readLine(in); // trailing CRLF after chunk
                    }
                    body = bos.toString("UTF-8");
                } else {
                    byte[] buf = new byte[len];
                    int read = 0;
                    while (read < len) {
                        int r = in.read(buf, read, len - read);
                        if (r < 0) return; // truncated body: cannot resync
                        read += r;
                    }
                    body = new String(buf, 0, read, StandardCharsets.UTF_8);
                }
                boolean keepGoing = route(method, fullPath, path, body, headers, out, keepAlive);
                if (!keepGoing) return;
            }
        } catch (Throwable ignored) {
            // Socket-level failure (reset/timeout mid-body): nothing sane
            // left to send on this connection.
        }
    }

    /** Read one CRLF/LF-terminated line from the raw stream (no buffering
     *  past the line, so the next keep-alive request stays intact). */
    private String readLine(BufferedInputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int c;
        boolean any = false;
        while ((c = in.read()) >= 0) {
            any = true;
            if (c == '\n') break;
            if (c != '\r') bos.write(c);
            if (bos.size() > 65536) break;
        }
        if (!any) return null;
        return bos.toString("UTF-8");
    }

    private Map<String, String> parseQuery(String fullPath) {
        Map<String, String> q = new HashMap<>();
        int i = fullPath.indexOf('?');
        if (i < 0) return q;
        for (String kv : fullPath.substring(i + 1).split("&")) {
            int eq = kv.indexOf('=');
            try {
                if (eq > 0) q.put(java.net.URLDecoder.decode(kv.substring(0, eq), "UTF-8"),
                        java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8"));
                else if (!kv.isEmpty()) q.put(java.net.URLDecoder.decode(kv, "UTF-8"), "");
            } catch (Exception ignored) {}
        }
        return q;
    }

    private int intParam(Map<String, String> q, String key, int dflt, int min, int max) {
        try {
            int v = Integer.parseInt(q.getOrDefault(key, ""));
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) { return dflt; }
    }

    private Integer optIntParam(Map<String, String> q, String key) {
        try { return Integer.valueOf(q.get(key)); }
        catch (Exception e) { return null; }
    }

    private boolean isAuthed(Map<String, String> headers) {
        String auth = headers.getOrDefault("authorization", "");
        String deviceToken = deviceToken(this);
        return !authEnabled()
                || auth.equals("Bearer " + deviceToken)
                || (!Token.VALUE.isEmpty() && auth.equals("Bearer " + Token.VALUE));
    }

    /** Toggle gate for the duplex fast routes; null means allowed. */
    private String fastGateError(String path) {
        if (path.equals("/lines") && !fastLines())
            return "streamed plan is OFF (turn on in Muse Reflex > Fast Mode)";
        if (path.equals("/steps") && !stepStream())
            return "step stream is OFF (turn on in Muse Reflex > Fast Mode)";
        return null;
    }

    /** Returns true if the connection may stay open for another request.
     *  Streaming routes (/stream, /lines) close after their terminator. */
    private boolean route(String method, String fullPath, String path, String body,
                       Map<String, String> headers, OutputStream out,
                       boolean keepAlive) throws Exception {
            if (!isAuthed(headers)) {
                respondJson(out, 401, err("unauthorized"), keepAlive); return keepAlive;
            }
            ReflexAccessibilityService a11y = ReflexAccessibilityService.instance;
            // 10.84: task activity auto-resumes idle-paused live stream.
            if (!path.equals("/health") && !path.equals("/subtitle")
                    && !path.equals("/subtitle/clear") && !path.equals("/say")
                    && !path.equals("/bubble") && !path.equals("/mode")
                    && !path.equals("/listen") && !path.startsWith("/voice"))
                LiveStream.touch();
            if (!path.equals("/health") && !path.equals("/subtitle")
                    && !path.equals("/subtitle/clear") && !path.equals("/say")
                    && !path.equals("/bubble") && !path.equals("/mode")
                    && !path.equals("/listen") && !path.startsWith("/voice"))
                showToolIndicator(method + " " + path);
            try {
                if (method.equals("GET") && path.equals("/health")) {
                    respondJson(out, 200, healthJson(a11y), keepAlive);
                } else if ((path.equals("/subtitle") || path.equals("/say")
                        || path.equals("/bubble"))
                        && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, subtitleControl(
                            method.equals("POST") ? parseBody(body)
                                    : new JSONObject()), keepAlive);
                } else if (method.equals("POST") && path.equals("/subtitle/clear")) {
                    JSONObject clr = new JSONObject(); clr.put("clear", true);
                    respondJson(out, 200, subtitleControl(clr), keepAlive);
                } else if (path.equals("/mode")
                        && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, voiceModeControl(
                            method.equals("POST") ? parseBody(body)
                                    : new JSONObject()), keepAlive);
                } else if (path.equals("/listen")
                        && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, listenControl(
                            method.equals("POST") ? parseBody(body)
                                    : new JSONObject()), keepAlive);
                } else if ((path.equals("/voice/next") || path.equals("/voice"))
                        && method.equals("GET")) {
                    respondJson(out, 200,
                            voiceNext(parseQuery(fullPath)), keepAlive);
                } else if (method.equals("POST") && path.equals("/voice/ack")) {
                    respondJson(out, 200, voiceAck(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/voice/clear")) {
                    synchronized (voiceQueue) { voiceQueue.clear(); }
                    JSONObject vo = new JSONObject();
                    vo.put("ok", true); vo.put("cleared", true);
                    respondJson(out, 200, vo, keepAlive);
                } else if (method.equals("POST") && path.equals("/panel")) {
                    respondJson(out, 200, showPanel(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel3")) {
                    respondJson(out, 200, showThirdPanel(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && (path.equals("/panel4")
                        || path.equals("/panel5") || path.equals("/panel6"))) {
                    respondJson(out, 200, showExtraPanel(
                            path.charAt(6) - '4', parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel_layout")) {
                    respondJson(out, 200, panelLayout(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && (path.equals("/panel_js")
                        || path.equals("/panel_type"))) {
                    respondJson(out, 200, panelJs(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel_desktop")) {
                    respondJson(out, 200, panelDesktop(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel_agent")) {
                    respondJson(out, 200, panelAgent(parseBody(body)), keepAlive);
                } else if (path.equals("/panel_agents")
                        && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, panelAgents(
                            method.equals("POST") ? parseBody(body)
                                    : new JSONObject()), keepAlive);
                } else if (path.equals("/browser_text") && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, browserPageText(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/camera")) {
                    respondJson(out, 200, cameraControl(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel/close")) {
                    respondJson(out, 200, closePanel(), keepAlive);
                } else if (path.equals("/mcp")) {
                    handleMcpHttp(method, body, out, keepAlive);
                } else if (method.equals("POST") && path.equals("/stroke")) {
                    if (!strokeEngineEnabled()) {
                        respondJson(out, 403, err("stroke engine is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    strokeBatchStream(a11y, parseBody(body), out);
                    return false;
                } else if (method.equals("POST") && path.equals("/shell")) {
                    respondJson(out, 200, runShell(parseBody(body)), keepAlive);
                } else if (method.equals("GET") && path.equals("/files")) {
                    respondJson(out, 200, listFiles(parseQuery(fullPath)), keepAlive);
                } else if (method.equals("GET") && path.equals("/file")) {
                    respondJson(out, 200, readFile(parseQuery(fullPath)), keepAlive);
                } else if (method.equals("POST") && path.equals("/file_write")) {
                    respondJson(out, 200, writeFile(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/file_delete")) {
                    respondJson(out, 200, deleteFile(parseBody(body)), keepAlive);
                } else if (path.equals("/clipboard") && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, clipboard(method, body), keepAlive);
                } else if (method.equals("POST") && path.equals("/stop")) {
                    // Stop-all: bump the generation every running stream /
                    // lines session / plan / type-loop checks between steps.
                    long gen = stopAll(); CursorOverlay.hide();
                    JSONObject o = new JSONObject();
                    o.put("ok", true); o.put("stopped", true);
                    o.put("generation", gen); o.put("stopped_at", lastStopAt);
                    respondJson(out, 200, o, keepAlive);
                } else if (path.equals("/hidden")
                        && (method.equals("GET") || method.equals("POST"))) {
                    if (!hiddenDisplayEnabled()) {
                        respondJson(out, 403, err("hidden display is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = method.equals("POST") ? parseBody(body)
                            : new JSONObject();
                    if (req.optString("action", "").equals("screenshot")) {
                        int slot = req.optInt("slot", 0);
                        HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                        if (hs == null) {
                            respondJson(out, 404, err("no hidden session slot " + slot),
                                    keepAlive);
                        } else if (privacyMode()) {
                            respondJson(out, 403, err("screenshot disabled by Privacy Mode"),
                                    keepAlive);
                        } else {
                            respond(out, 200, "image/jpeg",
                                    HiddenDisplay.screenshotJpeg(hs,
                                            req.optInt("w", 1000),
                                            req.optInt("q", 70)), keepAlive);
                        }
                    } else {
                        respondJson(out, 200, applyPrivacy(hiddenControl(a11y, req)),
                                keepAlive);
                    }
                } else if (path.equals("/settle")
                        && (method.equals("GET") || method.equals("POST"))) {
                    if (!screenSettleEnabled()) {
                        respondJson(out, 403, err("screen settle is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = method.equals("POST") ? parseBody(body)
                            : new JSONObject();
                    respondJson(out, 200, settleControl(a11y, req), keepAlive);
                } else if (method.equals("POST") && path.equals("/instant")) {
                    if (!fastInstant()) {
                        respondJson(out, 403, err("instant commands are OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = parseBody(body);
                    respondJson(out, 200, instant(a11y, req), keepAlive);
                } else if (method.equals("POST")
                        && (path.equals("/fast") || path.equals("/tablet_router")
                            || path.equals("/decide"))) {
                    if (!tabletRouterEnabled()) {
                        respondJson(out, 403, err("tablet router is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            fastDispatch(a11y, parseBody(body), path.equals("/fast")),
                            keepAlive);
                } else if (method.equals("POST") && path.equals("/router")) {
                    if (!instantRouter()) {
                        respondJson(out, 403, err("instant router is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            applyPrivacy(router(a11y, parseBody(body))), keepAlive);
                } else if (path.equals("/targets")
                        && (method.equals("GET") || method.equals("POST"))) {
                    if (!numberedTargets()) {
                        respondJson(out, 403, err("numbered targets are OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = method.equals("POST") ? parseBody(body)
                            : new JSONObject();
                    respondJson(out, 200,
                            applyPrivacy(targetsJson(a11y, req)), keepAlive);
                } else if (method.equals("POST") && path.equals("/tap_target")) {
                    if (!numberedTargets()) {
                        respondJson(out, 403, err("numbered targets are OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            applyPrivacy(tapTarget(a11y, parseBody(body))), keepAlive);
                } else if (path.equals("/early_scan")
                        && (method.equals("GET") || method.equals("POST"))) {
                    if (!earlyScan()) {
                        respondJson(out, 403, err("early scan is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = method.equals("POST") ? parseBody(body)
                            : new JSONObject();
                    respondJson(out, 200,
                            applyPrivacy(earlyScanJson(a11y, req)), keepAlive);
                } else if (method.equals("POST")
                        && (path.equals("/future_tap")
                            || path.equals("/tap_future"))) {
                    if (!futureTap()) {
                        respondJson(out, 403, err("future tap is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            applyPrivacy(futureTapEndpoint(a11y, parseBody(body))),
                            keepAlive);
} else if (method.equals("POST") && path.equals("/speculate")) {
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            applyPrivacy(speculateEndpoint(a11y, parseBody(body))),
                            keepAlive);
                } else if (method.equals("POST") && path.equals("/panel_paste")) {
                    if (!panelPaste()) {
                        respondJson(out, 403, err("panel paste is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200, panelPasteEndpoint(parseBody(body)),
                            keepAlive);
                } else if (method.equals("POST") && path.equals("/task_stream")) {
                    if (!taskStreamEnabled()) {
                        respondJson(out, 403, err("task stream is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            taskStreamControl(a11y, parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/preopen")) {
                    if (!preopenEnabled()) {
                        respondJson(out, 403, err("pre-open ready is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200, preopen(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/task_watch")) {
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            applyPrivacy(taskWatch(a11y, parseBody(body))), keepAlive);
                } else if (method.equals("POST") && path.equals("/diff")) {
                    if (a11y == null) {
                        respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                        return keepAlive;
                    }
                    respondJson(out, 200,
                            applyPrivacy(diffJson(a11y, parseBody(body))), keepAlive);
                } else if (method.equals("POST") && path.equals("/route")) {
                    respondJson(out, 200,
                            applyPrivacy(routeEndpoint(a11y, parseBody(body))), keepAlive);
                } else if (a11y == null) {
                    respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                } else if (method.equals("GET") && path.equals("/screen")) {
                    respondJson(out, 200, applyPrivacy(a11y.screenJson()), keepAlive);
                } else if (method.equals("GET") && path.equals("/screenshot")) {
                    if (fastPolicy()
                            && !"1".equals(parseQuery(fullPath).get("visual"))) {
                        respondJson(out, 403, slowPathError(), keepAlive);
                        return keepAlive;
                    }
                    if (privacyMode()) {
                        respondJson(out, 403, err("screenshot disabled by Privacy Mode"
                                + " (turn Privacy Mode off in Muse Reflex to allow)"),
                                keepAlive);
                        return keepAlive;
                    }
                    // Optional ?w=600&q=50&x1=&y1=&x2=&y2= (crop in device
                    // coords, clamped; then downscale to max width w).
                    // Defaults unchanged: w=1000, q=70, full screen.
                    Map<String, String> q = parseQuery(fullPath);
                    boolean small = smallPrompt()
                            && ("1".equals(q.get("small"))
                                || "true".equalsIgnoreCase(q.getOrDefault("small", "")));
                    respond(out, 200, "image/jpeg", a11y.screenshotJpeg(
                            intParam(q, "w", small ? 700 : 1000, 50, 4000),
                            intParam(q, "q", small ? 55 : 70, 10, 95),
                            optIntParam(q, "x1"), optIntParam(q, "y1"),
                            optIntParam(q, "x2"), optIntParam(q, "y2")), keepAlive);
                } else if (method.equals("GET") && path.equals("/watch")) {
                    respondJson(out, 200,
                            applyPrivacy(watch(a11y, parseQuery(fullPath))), keepAlive);
                } else if (method.equals("GET") && path.equals("/ocr")) {
                    respondJson(out, 200, applyPrivacy(ocrJson(a11y)), keepAlive);
                } else if (method.equals("GET") && path.equals("/keyboard")) {
                    respondJson(out, 200, keyboardJson(a11y, detectKeyboard(a11y)), keepAlive);
                } else if (method.equals("POST") && path.equals("/keyboard")) {
                    JSONObject req = parseBody(body);
                    saveCalibration(req.optJSONObject("keys"));
                    respondJson(out, 200, keyboardJson(a11y, detectKeyboard(a11y)), keepAlive);
                } else if (method.equals("GET") && path.equals("/job")) {
                    String id = parseQuery(fullPath).getOrDefault("id", "");
                    Job job = jobs.get(id);
                    if (job == null) {
                        respondJson(out, 404, err("unknown job: " + id), keepAlive);
                    } else {
                        JSONObject o = new JSONObject();
                        o.put("ok", true); o.put("job_id", job.id);
                        o.put("status", job.status);
                        o.put("typed_words", job.typed);
                        o.put("elapsed_ms", System.currentTimeMillis() - job.startedAt);
                        synchronized (job.log) { o.put("log", new JSONArray(job.log.toString())); }
                        if (job.result != null) o.put("result", job.result);
                        respondJson(out, 200, o, keepAlive);
                    }
                } else if (method.equals("POST") && path.equals("/type_loop")) {
                    JSONObject req = parseBody(body);
                    if (req.optBoolean("async", false)) {
                        Job job = new Job("job-" + jobSeq.incrementAndGet()
                                + "-" + System.currentTimeMillis());
                        synchronized (jobs) {
                            jobs.put(job.id, job);
                            while (jobs.size() > 20) // keep last 20
                                jobs.remove(jobs.keySet().iterator().next());
                        }
                        new Thread(() -> {
                            JSONObject r = runTypeLoop(a11y, req, job);
                            job.result = r;
                            job.status = r.optBoolean("ok", false) ? "done" : "error";
                        }, "reflex-type-loop").start();
                        JSONObject o = new JSONObject();
                        o.put("ok", true); o.put("job_id", job.id);
                        o.put("status", "running");
                        respondJson(out, 200, o, keepAlive);
                    } else {
                        respondJson(out, 200, runTypeLoop(a11y, req, null), keepAlive);
                    }
                } else if (method.equals("GET") && path.equals("/find")) {
                    respondJson(out, 200,
                            applyPrivacy(findNodes(a11y, parseQuery(fullPath))), keepAlive);
                } else if (method.equals("POST") && path.equals("/tap_node")) {
                    respondJson(out, 200,
                            applyPrivacy(tapNode(a11y, parseBody(body))), keepAlive);
                } else if (path.equals("/wait_text") && (method.equals("GET") || method.equals("POST"))) {
                    Map<String,String> q = parseQuery(fullPath);
                    JSONObject req = method.equals("POST") ? parseBody(body) : new JSONObject();
                    String text = req.optString("text", q.getOrDefault("text",""));
                    long to = req.optLong("timeout_ms", intParam(q,"timeout_ms",5000,0,120000));
                    long t0 = System.currentTimeMillis();
                    AccessibilityNodeInfo n = waitText(a11y, text, Math.max(0,Math.min(120000,to)));
                    JSONObject o = new JSONObject();
                    o.put("ok", n != null); o.put("found", n != null);
                    o.put("waited_ms", System.currentTimeMillis()-t0);
                    if (n != null) o.put("node", nodeJson(n));
                    respondJson(out, 200, applyPrivacy(o), keepAlive);
                } else if (method.equals("POST") && path.equals("/key")) {
                    JSONObject req = parseBody(body);
                    String action = req.optString("action", req.optString("key",""));
                    JSONObject o = new JSONObject();
                    o.put("ok", globalAction(a11y, action)); o.put("action", action);
                    respondJson(out, 200, o, keepAlive);
                } else if (method.equals("POST") && path.equals("/cursor")) {
                    JSONObject req = parseBody(body);
                    JSONObject o = new JSONObject();
                    if (req.optBoolean("hide", false)) CursorOverlay.hide();
                    else {
                        float cx = (float) req.optDouble("x", 0);
                        float cy = (float) req.optDouble("y", 0);
                        boolean hand = req.has("hand")
                                ? req.optBoolean("hand", false)
                                : a11y != null && a11y.isClickableAt(cx, cy);
                        CursorOverlay.show(this, cx, cy,
                                req.optBoolean("click", true), hand);
                        o.put("cursor_hand", hand);
                    }
                    o.put("ok", true); o.put("cursor_overlay", CursorOverlay.enabled(this));
                    respondJson(out, 200, o, keepAlive);
                } else if (method.equals("GET") && path.equals("/frame")) {
                    if (!liveStreamEnabled()) {
                        respondJson(out, 403, err("live stream is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    if (privacyMode()) {
                        respondJson(out, 403, err("frame disabled by Privacy Mode"), keepAlive);
                        return keepAlive;
                    }
                    Map<String, String> fq = parseQuery(fullPath);
                    byte[] jpeg = LiveStream.latestJpeg(
                            intParam(fq, "w", 700, 50, 2000),
                            intParam(fq, "q", 55, 10, 95));
                    if (jpeg == null) {
                        // Auto-recover: pop the system grant dialog
                        // directly (throttled) so the user only taps
                        // "Start now" — no navigating to Fast Mode.
                        LiveStream.maybePromptGrant(this);
                        JSONObject fo = new JSONObject();
                        fo.put("ok", false);
                        fo.put("error", "live stream not granted yet");
                        fo.put("grant_step", "Open Muse Reflex > Server > Fast Mode > "
                                + "12. Live Screen Streaming > Grant screen capture, "
                                + "then tap Start now in the system dialog");
                        fo.put("live_stream_granted", LiveStream.granted);
                        respondJson(out, 409, fo, keepAlive);
                        return keepAlive;
                    }
                    respond(out, 200, "image/jpeg", jpeg, keepAlive);
                } else if (method.equals("GET") && path.equals("/stream")) {
                    if (!fastStreaming()) {
                        respondJson(out, 403, err("screen streaming is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    if (privacyMode()) {
                        respondJson(out, 403, err("stream disabled by Privacy Mode"
                                + " (turn Privacy Mode off in Muse Reflex to allow)"),
                                keepAlive);
                        return keepAlive;
                    }
                    streamFrames(a11y, parseQuery(fullPath), out);
                    return false; // multipart stream ends the connection
                } else if (method.equals("POST")
                        && (path.equals("/lines") || path.equals("/steps"))) {
                    String gate = fastGateError(path);
                    if (gate != null) {
                        respondJson(out, 403, err(gate), keepAlive);
                        return keepAlive;
                    }
                    // Content-Length body: execute line by line, flushing
                    // each NDJSON result as its line completes.
                    streamLinesBody(a11y, body, parseQuery(fullPath), out,
                            path.substring(1));
                    return false;
                } else if (method.equals("POST") && path.equals("/plan2")) {
                    if (!plan2Enabled()) {
                        respondJson(out, 403, err("plan2 executor is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    streamPlan2(a11y, parseBody(body), out);
                    return false;
                } else if (method.equals("POST") && path.equals("/plan")) {
                    JSONObject req = parseBody(body);
                    if (req.optBoolean("dry_run", false) || dryRunDefault()) {
                        JSONArray steps = req.optJSONArray("steps");
                        JSONArray would = new JSONArray();
                        if (steps != null) for (int i = 0; i < steps.length(); i++) {
                            JSONObject st = steps.optJSONObject(i);
                            JSONObject w = new JSONObject();
                            w.put("index", i);
                            w.put("type", st == null ? "" : st.optString("type"));
                            w.put("risky", st != null && stepRisky(st));
                            would.put(w);
                        }
                        JSONObject o = new JSONObject();
                        o.put("ok", true); o.put("dry_run", true);
                        o.put("would_execute", would);
                        respondJson(out, 200, o, keepAlive);
                    } else {
                        respondJson(out, 200,
                                runPlan(a11y, req.optJSONArray("steps")), keepAlive);
                    }
                } else {
                    respondJson(out, 404, err("not found: " + method + " " + path), keepAlive);
                }
            } catch (Throwable e) {
                // Never empty/hang: always a JSON error body. Body was fully
                // consumed before routing, so keep-alive can continue.
                // (If a stream already sent its head, this write is a
                // best-effort trailer on a closing connection.)
                try { respondJson(out, 500, err("route failed: " + e), keepAlive); }
                catch (Throwable ignored) {}
                return false;
            }
            return keepAlive;
    }

    /** Tool-call indicator: notification text + optional overlay banner
     *  (needs "display over other apps" grant) for banner_wait seconds. */
    private volatile long indicatorUntil = 0;
    private android.view.View indicatorView = null;
    private android.widget.TextView indicatorTextView = null;
    private int indicatorGen = 0;
    private void showToolIndicator(String label) {
        if (!prefBool(this, "tool_indicator", true)) return;
        if (subtitleView != null && (subtitleUntil == 0
                || subtitleUntil > System.currentTimeMillis())) return;
        try {
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            Notification n = new Notification.Builder(this, "reflex")
                    .setContentTitle("Muse Reflex — tool call")
                    .setContentText(label)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .build();
            nm.notify(1, n);
        } catch (Throwable ignored) {}
        if (!android.provider.Settings.canDrawOverlays(this)) return;
        final int secs = Math.max(1, Math.min(30, prefInt("banner_wait_s", 3)));
        indicatorUntil = System.currentTimeMillis() + secs * 1000L;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                // the user 2026-12-26: while the watcher/tool calls keep
                // coming, ONE logo stays in place spinning at the
                // same speed -- never recreated, never popping in
                // and out. indicatorUntil was just extended above;
                // the hide check below re-reads it, so the logo
                // disappears by itself once calls stop (watcher off).
                if (indicatorView != null) {
                    // S on screenshot/stream, O on OCR, else blank
                    // (the user's earlier setting -- keep it).
                    if (indicatorTextView != null) {
                        String ll2 = label.toLowerCase();
                        indicatorTextView.setText(
                                (ll2.contains("screenshot")
                                        || ll2.contains("/stream")) ? "  S"
                                : ll2.contains("ocr") ? "  O" : "");
                    }
                    return;
                }
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                android.widget.LinearLayout tv = new android.widget.LinearLayout(this);
                tv.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                tv.setGravity(android.view.Gravity.CENTER);
                // Only the logo: no black pill/border behind it.
                tv.setBackground(null);
                tv.setPadding(0, 0, 0, 0);
                android.widget.ImageView logo = new android.widget.ImageView(this);
                int logoId = getResources().getIdentifier(
                        "skydive_logo", "drawable", getPackageName());
                if (logoId != 0) logo.setImageResource(logoId);
                int sz = (int) (20 * getResources().getDisplayMetrics().density);
                logo.setLayoutParams(new android.widget.LinearLayout.LayoutParams(sz, sz));
                android.animation.ObjectAnimator spin = android.animation.ObjectAnimator
                        .ofFloat(logo, "rotation", 0f, 360f);
                spin.setDuration(1200);
                spin.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                spin.setInterpolator(new android.view.animation.LinearInterpolator());
                spin.start();
                tv.addView(logo);
                android.widget.TextView txt = new android.widget.TextView(this);
                final String ll = label.toLowerCase();
                final String fullText = (ll.contains("screenshot") || ll.contains("/stream")) ? "  S"
                        : ll.contains("ocr") ? "  O" : "";
                txt.setText("");
                txt.setTextSize(12);
                txt.setTextColor(0xFFFFFFFF);
                indicatorTextView = txt;
                tv.addView(txt);
                if (logoStopEnabled()) {
                    tv.setClickable(true);
                    tv.setOnClickListener(v -> onLogoStopTap());
                    logo.setClickable(true);
                    logo.setOnClickListener(v -> onLogoStopTap());
                }
                android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                        | (logoStopEnabled() ? 0
                                                : android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
                                android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
                lp.y = 0;
                if (indicatorView != null) {
                    try { wm.removeView(indicatorView); } catch (Throwable ignored) {}
                    indicatorView = null;
                }
                final int gen = ++indicatorGen;
                indicatorView = tv;
                tv.setAlpha(0f);
                tv.setTranslationY(-40f);
                wm.addView(tv, lp);
                tv.animate().alpha(1f).translationY(0f).setDuration(250).start();
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    int i = 0;
                    public void run() {
                        if (i <= fullText.length()) {
                            txt.setText(fullText.substring(0, i++));
                            new android.os.Handler(android.os.Looper.getMainLooper())
                                    .postDelayed(this, 18);
                        }
                    }
                });
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(new Runnable() {
                            public void run() {
                            if (gen != indicatorGen) return;
                            // Watcher still calling: stay up, same
                            // logo, same spin. Disappear only when
                            // calls have stopped for banner_wait.
                            long remain = indicatorUntil
                                    - System.currentTimeMillis();
                            if (remain > 0) {
                                new android.os.Handler(android.os.Looper.getMainLooper())
                                        .postDelayed(this, remain);
                                return;
                            }
                            // Logo Stop: pill must stay tappable for the
                            // whole batch, not vanish after banner_wait.
                            if (logoStopEnabled() && execActive() > 0) {
                                new android.os.Handler(android.os.Looper.getMainLooper())
                                        .postDelayed(this, 1000);
                                return;
                            }
                            try {
                                tv.animate().alpha(0f).translationY(-40f)
                                        .setDuration(250)
                                        .withEndAction(() -> {
                                            try { wm.removeView(tv); }
                                            catch (Throwable ignored) {}
                                            if (indicatorView == tv) indicatorView = null;
                                        }).start();
                            } catch (Throwable ignored) {}
                            }
                        }, secs * 1000L);
            } catch (Throwable ignored) {}
        });
    }


    // ---------- Silent-mode subtitle bubble ----------
    // POST /subtitle {"text":"...","duration_ms":8000} pops the response
    // as text in a pill beside the logo (top-centre overlay) instead of
    // speaking it. duration_ms 0 = sticky until replaced/cleared; omitted
    // = auto from text length. {"clear":true} / POST /subtitle/clear
    // hides it. GET /subtitle returns the current state. Aliases /say
    // and /bubble do the same. Never touches the tool indicator (S/O).
    private android.view.View subtitleView = null;
    private android.widget.TextView subtitleTextView = null;
    private int subtitleGen = 0;
    private volatile String subtitleCurrentText = "";
    private volatile long subtitleUntil = 0;

    // Voice reply mode option: "subtitle" (listen only on the call,
    // reply pops in the subtitle bubble, never spoken), "silent"
    // (no spoken confirmations), "full" (talk and explain).
    String voiceMode() {
        String m = prefStr("voice_mode", "subtitle");
        return (m.equals("full") || m.equals("silent")) ? m : "subtitle";
    }

    private JSONObject voiceModeControl(JSONObject req) throws Exception {
        JSONObject o = new JSONObject();
        String m = req.optString("mode", req.optString("voice_mode", ""));
        if (!m.isEmpty()) {
            if (!(m.equals("subtitle") || m.equals("silent")
                    || m.equals("full"))) {
                o.put("ok", false);
                o.put("error", "mode must be subtitle, silent or full");
                o.put("voice_mode", voiceMode());
        o.put("listen", "/listen");
        o.put("listen_enabled", listenEnabled());
        o.put("listen_state", listenState);
        o.put("listen_lang", listenLang());
        o.put("mic_permission", micPermissionGranted());
        o.put("voice_queue_size", voiceQueue.size());
        o.put("voice_last_text", voiceLastText);
        o.put("voice_last_at", voiceLastAt);
                return o;
            }
            setPrefStr(this, "voice_mode", m);
            if (m.equals("subtitle"))
                setPrefBool(this, "subtitle_bubble", true);
        }
        o.put("ok", true); o.put("voice_mode", voiceMode());
        o.put("listen_only", voiceMode().equals("subtitle"));
        o.put("reply_via", voiceMode().equals("subtitle") ? "subtitle"
                : voiceMode().equals("silent") ? "none" : "voice");
        return o;
    }

    private JSONObject subtitleControl(JSONObject req) throws Exception {
        JSONObject o = new JSONObject();
        boolean clear = req.optBoolean("clear", false);
        String text = req.optString("text",
                req.optString("message", req.optString("subtitle", "")));
        if (clear || (req.has("text") && text.trim().isEmpty())) {
            hideSubtitle();
            o.put("ok", true); o.put("visible", false); o.put("cleared", true);
            o.put("text", "");
            return o;
        }
        if (text.trim().isEmpty()) {  // GET / state query
            o.put("ok", true);
            o.put("visible", subtitleView != null
                    && (subtitleUntil == 0
                        || subtitleUntil > System.currentTimeMillis()));
            o.put("text", subtitleCurrentText);
            o.put("until", subtitleUntil);
            o.put("enabled", prefBool(this, "subtitle_bubble", true));
            o.put("overlay_permission",
                    android.provider.Settings.canDrawOverlays(this));
            return o;
        }
        if (!prefBool(this, "subtitle_bubble", true)) {
            o.put("ok", false);
            o.put("error", "subtitle bubble is OFF"
                    + " (turn on in Muse Reflex > Settings > General)");
            return o;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            o.put("ok", false);
            o.put("error", "overlay permission not granted");
            return o;
        }
        long dur;
        if (req.has("duration_ms")) dur = req.optLong("duration_ms", 0);
        else if (req.has("seconds"))
            dur = Math.round(req.optDouble("seconds", 0) * 1000.0);
        else dur = Math.max(5000L,
                Math.min(20000L, 4000L + text.length() * 90L));
        if (dur != 0) dur = Math.max(1000L, Math.min(60000L, dur));
        showSubtitle(text.trim(), dur);
        o.put("ok", true); o.put("visible", true);
        o.put("text", text.trim()); o.put("duration_ms", dur);
        o.put("until", subtitleUntil);
        return o;
    }

    private void hideSubtitle() {
        subtitleCurrentText = "";
        subtitleUntil = 0;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            subtitleGen++;
            if (subtitleView != null) {
                try {
                    android.view.WindowManager wm =
                            (android.view.WindowManager)
                                    getSystemService(WINDOW_SERVICE);
                    wm.removeView(subtitleView);
                } catch (Throwable ignored) {}
                subtitleView = null;
                subtitleTextView = null;
            }
        });
    }

    private void showSubtitle(final String text, final long durMs) {
        subtitleCurrentText = text;
        subtitleUntil = durMs == 0 ? 0 : System.currentTimeMillis() + durMs;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                float density = getResources().getDisplayMetrics().density;
                int screenW = getResources().getDisplayMetrics().widthPixels;
                final int gen = ++subtitleGen;
                if (subtitleView != null && subtitleTextView != null) {
                    // Replace in place: one pill, never duplicates.
                    subtitleTextView.setMaxWidth((int) (screenW * 0.78f));
                    subtitleTextView.setText(text);
                    subtitleView.setAlpha(1f);
                } else {
                    android.widget.LinearLayout pill =
                            new android.widget.LinearLayout(this);
                    pill.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                    pill.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(0xCC1C1F26);
                    bg.setCornerRadius(999f);
                    pill.setBackground(bg);
                    pill.setClipToOutline(true);
                    // Size match with the existing logo section: the
                    // indicator pill is 28dp tall (20dp logo + 4dp
                    // top/bottom padding). The subtitle lives in that
                    // same section shape -- same height, logo at the
                    // left, text extending to the right.
                    pill.setPadding((int) (8 * density), (int) (4 * density),
                            (int) (16 * density), (int) (4 * density));
                    pill.setMinimumHeight((int) (28 * density));
                    android.widget.ImageView logo =
                            new android.widget.ImageView(this);
                    int logoId = getResources().getIdentifier(
                            "skydive_logo", "drawable", getPackageName());
                    if (logoId != 0) logo.setImageResource(logoId);
                    int logoSz = (int) (20 * density);
                    android.widget.LinearLayout.LayoutParams logoLp =
                            new android.widget.LinearLayout.LayoutParams(
                                    logoSz, logoSz);
                    logoLp.rightMargin = (int) (8 * density);
                    logo.setLayoutParams(logoLp);
                    pill.addView(logo);
                    android.widget.TextView txt =
                            new android.widget.TextView(this);
                    txt.setText(text);
                    txt.setTextSize(13);
                    txt.setTextColor(0xFFFFFFFF);
                    txt.setSingleLine(true);
                    txt.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    txt.setMaxWidth((int) (screenW * 0.78f));
                    pill.addView(txt);
                    pill.setClickable(true);
                    pill.setOnClickListener(v -> showSubtitleReply());
                    txt.setClickable(true);
                    txt.setOnClickListener(v -> showSubtitleReply());
                    if (logoStopEnabled()) {
                        logo.setClickable(true);
                        logo.setOnClickListener(v -> onLogoStopTap());
                    }
                    android.view.WindowManager.LayoutParams lp =
                            new android.view.WindowManager.LayoutParams(
                                    android.view.WindowManager.LayoutParams
                                            .WRAP_CONTENT,
                                    (int) (28 * density),
                                    android.view.WindowManager.LayoutParams
                                            .TYPE_APPLICATION_OVERLAY,
                                    android.view.WindowManager.LayoutParams
                                            .FLAG_NOT_FOCUSABLE,
                                    android.graphics.PixelFormat.TRANSLUCENT);
                    lp.gravity = android.view.Gravity.TOP
                            | android.view.Gravity.CENTER_HORIZONTAL;
                    // Same top section as the logo indicator (y=0,
                    // same 28dp height): the subtitle extends that
                    // section to the right instead of sitting below it
                    // as a separate taller bubble.
                    lp.y = 0;
                    subtitleView = pill;
                    subtitleTextView = txt;
                    pill.setAlpha(0f);
                    pill.setTranslationY(-24f * density);
                    wm.addView(pill, lp);
                    pill.animate().alpha(1f).translationY(0f)
                            .setDuration(220).start();
                }
                if (durMs > 0) {
                    final android.view.View shown = subtitleView;
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(() -> {
                                if (gen != subtitleGen || shown == null) return;
                                try {
                                    shown.animate().alpha(0f)
                                            .setDuration(220)
                                            .withEndAction(() -> {
                                                try { wm.removeView(shown); }
                                                catch (Throwable ignored) {}
                                                if (subtitleView == shown) {
                                                    subtitleView = null;
                                                    subtitleTextView = null;
                                                    subtitleCurrentText = "";
                                                    subtitleUntil = 0;
                                                }
                                            }).start();
                                } catch (Throwable ignored) {}
                            }, durMs);
                }
            } catch (Throwable ignored) {}
        });
    }


    // Subtitle-only mode: no listening required. Tapping the subtitle
    // pill opens a reply box; Send queues the typed reply for Muse
    // on the same /voice/next queue (source=subtitle_reply).
    private android.view.View subtitleReplyView = null;
    private void showSubtitleReply() {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                if (subtitleReplyView != null) return;
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                float density = getResources().getDisplayMetrics().density;
                android.widget.LinearLayout box =
                        new android.widget.LinearLayout(this);
                box.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                box.setGravity(android.view.Gravity.CENTER_VERTICAL);
                android.graphics.drawable.GradientDrawable bg =
                        new android.graphics.drawable.GradientDrawable();
                bg.setColor(0xFFFFFFFF); bg.setCornerRadius(24f * density); bg.setStroke((int)(1*density), 0xFFF2A7C3);
                box.setBackground(bg);
                box.setPadding((int)(14*density),(int)(4*density),
                        (int)(4*density),(int)(4*density));
                android.widget.EditText input =
                        new android.widget.EditText(this);
                input.setHint("Message");
                input.setTextColor(0xFF3A2E35); input.setTextSize(13);
                input.setHintTextColor(0xFFB08A99);
                input.setSingleLine(true);
                input.setLayoutParams(new android.widget.LinearLayout
                        .LayoutParams((int)(230*density),
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
                box.addView(input);
                android.widget.Button send = new android.widget.Button(this);
                send.setText("➤"); send.setTextSize(16); send.setTextColor(0xFFFFFFFF); android.graphics.drawable.GradientDrawable sb=new android.graphics.drawable.GradientDrawable(); sb.setShape(android.graphics.drawable.GradientDrawable.OVAL); sb.setColor(0xFFD65D8F); send.setBackground(sb); send.setLayoutParams(new android.widget.LinearLayout.LayoutParams((int)(36*density),(int)(36*density)));
                box.addView(send);
                android.widget.Button close = new android.widget.Button(this);
                close.setText("✕"); close.setTextSize(12); close.setTextColor(0xFFB08A99);
                box.addView(close);
                android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                            android.view.WindowManager.LayoutParams
                                    .TYPE_APPLICATION_OVERLAY,
                            0, android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = android.view.Gravity.TOP
                        | android.view.Gravity.CENTER_HORIZONTAL;
                lp.y = (int)(40*density);
                subtitleReplyView = box;
                wm.addView(box, lp);
                input.requestFocus();
                android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                close.setOnClickListener(v -> {
                    try { wm.removeView(box); } catch (Throwable ignored) {}
                    subtitleReplyView = null;
                });
                send.setOnClickListener(v -> {
                    String t = input.getText().toString().trim();
                    try { wm.removeView(box); } catch (Throwable ignored) {}
                    subtitleReplyView = null;
                    if (!t.isEmpty()) {
                        queueHeardText(t);
                        sendReplyToMuseChat(t);
                    }
                });
            } catch (Throwable ignored) {}
        });
    }

    // Reply goes into the Muse chat itself: open Muse, set the
    // Message field text, tap Send. Retries while the app opens.
    private void sendReplyToMuseChat(final String text) {
        try {
            android.content.Intent i = getPackageManager()
                    .getLaunchIntentForPackage("com.facebook.aura");
            if (i != null) {
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        } catch (Throwable ignored) {}
        final android.os.Handler h =
                new android.os.Handler(android.os.Looper.getMainLooper());
        final int[] tries = {0};
        final Runnable[] step = new Runnable[1];
        step[0] = () -> {
            tries[0]++;
            boolean done = false;
            try {
                ReflexAccessibilityService a11y =
                        ReflexAccessibilityService.instance;
                if (a11y != null) {
                    android.view.accessibility.AccessibilityNodeInfo root =
                            a11y.getRootInActiveWindow();
                    if (root != null) {
                        java.util.List<android.view.accessibility
                                .AccessibilityNodeInfo> nodes =
                                new java.util.ArrayList<>();
                        collectNodes(root, nodes);
                        android.view.accessibility.AccessibilityNodeInfo field = null;
                        android.view.accessibility.AccessibilityNodeInfo sendBtn = null;
                        for (android.view.accessibility.AccessibilityNodeInfo n : nodes) {
                            CharSequence cd = n.getContentDescription();
                            CharSequence tx = n.getText();
                            String label = (cd != null ? cd.toString() : "")
                                    + " " + (tx != null ? tx.toString() : "");
                            if (n.isEditable() && field == null) field = n;
                            if (label.toLowerCase().contains("send")
                                    && n.isClickable()) sendBtn = n;
                        }
                        if (field != null && tries[0] == 1) {
                            android.os.Bundle b = new android.os.Bundle();
                            b.putCharSequence(android.view.accessibility
                                    .AccessibilityNodeInfo
                                    .ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                            field.performAction(android.view.accessibility
                                    .AccessibilityNodeInfo.ACTION_SET_TEXT, b);
                            if (sendBtn != null) {
                                sendBtn.performAction(android.view.accessibility
                                        .AccessibilityNodeInfo.ACTION_CLICK);
                                done = true;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
            if (done) { return; }
            if (tries[0] < 12) h.postDelayed(step[0], 700);
            else { }
        };
        h.postDelayed(step[0], 900);
    }
    private void collectNodes(
            android.view.accessibility.AccessibilityNodeInfo n,
            java.util.List<android.view.accessibility.AccessibilityNodeInfo> out) {
        if (n == null || out.size() > 400) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++)
            collectNodes(n.getChild(i), out);
    }

    // ---------- Reflex Listen (on/off) ----------
    // POST /listen {"enabled":true|false,"lang":"bn-IN+en-IN"} turns the
    // microphone speech recognizer on/off. Bengali + English both: the
    // recognizer runs bn-IN with en-IN/en-US as additional languages
    // (lang "bn-IN" or "en-IN" alone also accepted). Heard speech is
    // queued as text only (no raw audio stored/sent); Muse polls
    // GET /voice/next?since=<id> and acks with POST /voice/ack {"id":N}.
    // Subtitle is reply-only: heard/partial text is NEVER shown in the
    // subtitle pill; only Muse's reply via POST /subtitle appears
    // there. Toggle is visible in Settings > General.
    private android.speech.SpeechRecognizer speechRecognizer = null;
    private volatile String listenState = "off";
    private volatile String listenLastError = "";
    private volatile String voiceLastText = "";
    private volatile long voiceLastAt = 0;
    private int listenGen = 0;
    private volatile String listenPartial = "";
    private volatile long listenPartialAt = 0;
    private final android.os.Handler listenWatchdogHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    // Song-interrupt guard: the recognition service requests
    // AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE for every session, which
    // pauses songs. So the mic stays always on through a local
    // AudioRecord voice-activity detector (no audio focus, no beep,
    // song uninterrupted in silence), and a recognizer session is
    // started only when speech is actually detected.
    private volatile boolean vadRunning = false;
    private volatile int vadGen = 0;
    private volatile double vadLevelDb = -90;
    private volatile double vadPeakDb = -90;
    private volatile double vadFloorDb = -62;
    private volatile double vadThresholdDb = -48;
    private volatile long vadCooldownUntil = 0;
    private android.media.AudioRecord vadRecord = null;
    private volatile String listenSessionLang = "";
    private volatile String listenSupport = "";
    private volatile boolean listenUseEnglishNext = false;
    private volatile boolean listenDownloadTriggered = false;
    private volatile boolean listenSessionActive = false;
    private volatile boolean vadAecOn = false;
    private volatile int listenSessionCount = 0;
    private volatile int listenQueuedCount = 0;
    private volatile int listenNoMatchCount = 0;
    private volatile int listenErrorStreak = 0;
    private volatile String listenRecognizerService = "";
    // Diagnostics + mode: continuous recognizer when no music is
    // playing (VAD threshold misses far-field voice entirely, so
    // commands got no response); VAD guard only while music plays.
    private volatile String listenMode = "vad";
    private volatile float listenRmsMax = -90;
    private volatile int listenBeginningCount = 0;
    private volatile int listenPartialCount = 0;
    private volatile long listenSessionStartedAt = 0;
    private volatile long listenLastSessionMs = 0;
    private volatile long musicLastActiveAt = 0;
    private android.media.audiofx.AcousticEchoCanceler vadAec = null;

    private boolean musicActiveRecently() {
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am != null && am.isMusicActive()) {
                musicLastActiveAt = System.currentTimeMillis();
                return true;
            }
        } catch (Throwable ignored) {}
        // A song paused by recognizer focus reads as inactive; stay
        // in VAD guard briefly so the loop does not keep pausing it.
        return System.currentTimeMillis() - musicLastActiveAt < 20000;
    }
    // No-ring rule: mic always on while Listen is ON, with no
    // recognizer "ting" at all. The Google TTS recognition service
    // plays its beep (USAGE_NOTIFICATION_EVENT) at BOTH session start
    // and session end/error; timed mute windows around start missed
    // the end beep, so it rang every restart cycle. Fix: keep the
    // beep streams muted CONTINUOUSLY for as long as Listen is ON,
    // re-asserting the mute periodically in case anything unmutes
    // them, and restore only the streams we muted when Listen turns
    // off. STREAM_MUSIC is deliberately not muted, so songs/series
    // keep playing; STREAM_ALARM/VOICE_CALL are left alone too.
    private final java.util.Set<Integer> beepMutedStreams =
            new java.util.HashSet<>();
    private final android.os.Handler beepHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean beepReassertRunning = false;
    private final Runnable beepReassertRunnable = new Runnable() {
        public void run() {
            if (!listenEnabled()) { beepReassertRunning = false; return; }
            muteRecognizerBeep();
            beepHandler.postDelayed(this, 5000);
        }
    };

    private void muteRecognizerBeep() {
        if (!listenEnabled()) return;
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            int[] streams = {
                android.media.AudioManager.STREAM_NOTIFICATION,
                android.media.AudioManager.STREAM_SYSTEM,
                android.media.AudioManager.STREAM_RING,
                android.media.AudioManager.STREAM_DTMF,
            };
            for (int stream : streams) {
                if (!am.isStreamMute(stream)) {
                    am.adjustStreamVolume(stream,
                            android.media.AudioManager.ADJUST_MUTE, 0);
                    beepMutedStreams.add(stream);
                }
            }
            if (!beepReassertRunning) {
                beepReassertRunning = true;
                beepHandler.postDelayed(beepReassertRunnable, 5000);
            }
        } catch (Throwable ignored) {}
    }

    private void unmuteRecognizerBeep() {
        beepHandler.removeCallbacks(beepReassertRunnable);
        beepReassertRunning = false;
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    getSystemService(AUDIO_SERVICE);
            if (am != null) {
                for (int stream : new java.util.ArrayList<>(beepMutedStreams))
                    am.adjustStreamVolume(stream,
                            android.media.AudioManager.ADJUST_UNMUTE, 0);
            }
        } catch (Throwable ignored) {}
        beepMutedStreams.clear();
    }
    private final java.util.List<JSONObject> voiceQueue =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private final java.util.concurrent.atomic.AtomicLong voiceSeq =
            new java.util.concurrent.atomic.AtomicLong();

    boolean listenEnabled() { return prefBool(this, "listen_enabled", false); }
    String listenLang() {
        String l = prefStr("listen_lang", "bn-IN+en-IN");
        return (l.equals("bn-IN") || l.equals("en-IN")) ? l : "bn-IN+en-IN";
    }
    boolean micPermissionGranted() {
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private JSONObject listenStatusJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("listen_enabled", listenEnabled());
        o.put("listen_state", listenState);
        o.put("listen_lang", listenLang());
        o.put("languages", "Bengali (bn-IN) + English (en-IN)");
        o.put("mic_permission", micPermissionGranted());
        o.put("recognition_available",
                android.speech.SpeechRecognizer.isRecognitionAvailable(this));
        o.put("voice_queue_size", voiceQueue.size());
        o.put("voice_last_text", voiceLastText);
        o.put("voice_last_at", voiceLastAt);
        if (!listenLastError.isEmpty()) o.put("last_error", listenLastError);
        o.put("listen_partial", listenPartial);
        o.put("listen_session_lang", listenSessionLang);
        o.put("listen_recognizer", listenRecognizerService);
        o.put("listen_error_streak", listenErrorStreak);
        o.put("listen_beep_muted", !beepMutedStreams.isEmpty());
        o.put("listen_mic_always_on", listenEnabled());
        o.put("subtitle_reply_only", true);
        o.put("listen_vad_mic", vadRunning);
        o.put("listen_vad_db", Math.round(vadLevelDb));
        o.put("listen_vad_peak_db", Math.round(vadPeakDb));
        o.put("listen_vad_floor_db", Math.round(vadFloorDb));
        o.put("listen_vad_threshold_db", Math.round(vadThresholdDb));
        o.put("listen_vad_cooldown_ms", Math.max(0,
                vadCooldownUntil - System.currentTimeMillis()));
        o.put("listen_song_guard", true);
        o.put("listen_vad_aec", vadAecOn);
        o.put("listen_sessions", listenSessionCount);
        o.put("listen_queued", listenQueuedCount);
        o.put("listen_no_match", listenNoMatchCount);
        o.put("listen_mode", listenMode);
        o.put("listen_rms_max", Math.round(listenRmsMax));
        o.put("listen_beginning", listenBeginningCount);
        o.put("listen_partials", listenPartialCount);
        o.put("listen_last_session_ms", listenLastSessionMs);
        if (!listenSupport.isEmpty()) o.put("listen_support", listenSupport);
        return o;
    }

    JSONObject listenControl(JSONObject req) throws Exception {
        if (req.has("service")) {
            String svc = req.optString("service", "default");
            if (svc.equals("default") || svc.equals("aiai")
                    || svc.equals("hatch") || svc.equals("google")) {
                setPrefStr(this, "listen_service", svc);
                // Force recognizer recreation with the new service.
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> {
                            listenGen++;
                            listenSessionActive = false;
                            if (speechRecognizer != null) {
                                try { speechRecognizer.cancel(); }
                                catch (Throwable ignored) {}
                                try { speechRecognizer.destroy(); }
                                catch (Throwable ignored) {}
                                speechRecognizer = null;
                            }
                            if (listenEnabled()) startListen();
                        });
            }
        }
        if (req.has("lang")) {
            String l = req.optString("lang", "");
            if (l.equals("bn-IN") || l.equals("en-IN")
                    || l.equals("bn-IN+en-IN") || l.equals("both"))
                setPrefStr(this, "listen_lang",
                        l.equals("both") ? "bn-IN+en-IN" : l);
        }
        if (req.has("enabled")) {
            boolean on = req.optBoolean("enabled", false);
            setPrefBool(this, "listen_enabled", on);
            if (on) {
                if (!micPermissionGranted()) {
                    listenState = "permission_needed";
                    JSONObject o = listenStatusJson();
                    o.put("ok", false);
                    o.put("error", "microphone permission not granted yet"
                            + " (turn on Listen in Muse Reflex > Settings"
                            + " > General and Allow microphone once)");
                    return o;
                }
                // No subtitle here: subtitle is Muse's reply only.
                muteRecognizerBeep();
                startListen();
            } else {
                stopListenInternal();
                listenState = "off";
            }
            updateForegroundType(cameraPanelOn);
        }
        return listenStatusJson();
    }

    private JSONObject voiceNext(Map<String, String> q) throws Exception {
        long since = 0;
        try { since = Long.parseLong(q.getOrDefault("since", "0")); }
        catch (Exception ignored) {}
        // Instant push, no queue wait: ?wait_ms=N holds the request
        // until a command is queued, then returns it immediately.
        long waitMs = 0;
        try { waitMs = Long.parseLong(q.getOrDefault("wait_ms", "0")); }
        catch (Exception ignored) {}
        waitMs = Math.max(0, Math.min(25000, waitMs));
        if (waitMs > 0) {
            long deadline = System.currentTimeMillis() + waitMs;
            synchronized (voiceQueue) {
                while (true) {
                    boolean has = false;
                    for (JSONObject it : voiceQueue)
                        if (it.optLong("id", 0) > since) { has = true; break; }
                    long left = deadline - System.currentTimeMillis();
                    if (has || left <= 0) break;
                    try { voiceQueue.wait(left); }
                    catch (InterruptedException e) { break; }
                }
            }
        }
        JSONArray items = new JSONArray();
        long lastId = since;
        synchronized (voiceQueue) {
            for (JSONObject it : voiceQueue) {
                if (it.optLong("id", 0) > since) {
                    items.put(it);
                    lastId = Math.max(lastId, it.optLong("id", 0));
                }
            }
        }
        JSONObject o = listenStatusJson();
        o.put("items", items);
        o.put("next_since", lastId);
        return o;
    }

    private JSONObject voiceAck(JSONObject req) throws Exception {
        long id = req.optLong("id", req.optLong("since", 0));
        synchronized (voiceQueue) {
            voiceQueue.removeIf(it -> it.optLong("id", 0) <= id);
        }
        JSONObject o = listenStatusJson();
        o.put("acked_id", id);
        return o;
    }

    private volatile String voiceLastAlts = "";


    // Recognition fix: the recognizer returns up to 5 alternatives;
    // blindly taking the first queues garble ("টক করে তোমার কাজ")
    // when a later alternative is the real command. Score by
    // confidence plus known command/app words and queue the best.
    private static final String[] COMMAND_HINTS = {
        "খোলো", "খুলো", "ওপেন", "open", "বন্ধ", "করো", "দাও", "বলো",
        "চালাও", "ক্রোম", "chrome", "নোট", "ক্যামেরা", "গ্যালারি",
        "সেটিংস", "ইউটিউব", "youtube", "ভলিউম", "volume", "ব্যাটারি",
        "battery", "হ্যালো", "hello", "শুনছো", "গান", "ভিডিও",
        "প্যানেল", "panel", "ক্যালেন্ডার", "calendar", "স্ক্রল",
        "scroll", "হোম", "home", "ব্যাক", "back", "পজ", "pause",
        "প্লে", "play", "দেখাও", "যাবো", "তারিখ", "কটা", "বাজে",
        "টেলিগ্রাম", "ক্যানভা", "জেমিনি", "ফেসবুক", "হোয়াটসঅ্যাপ",
        "স্পটিফাই", "মুভিবক্স", "অ্যানিভর্টেক্স", "ক্লক", "ফাইল"
    };

    private String bestHeardText(java.util.ArrayList<String> texts,
                                 float[] conf) {
        String best = null;
        double bestScore = -1e9;
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i) == null ? "" : texts.get(i).trim();
            if (t.isEmpty()) continue;
            String low = t.toLowerCase();
            double score = 0;
            if (conf != null && i < conf.length && conf[i] > 0)
                score += conf[i] * 4.0;
            score -= i * 0.35; // recognizer order still counts
            for (String h : COMMAND_HINTS)
                if (low.contains(h)) score += 1.2;
            int words = t.split("\\s+").length;
            if (words >= 2 && words <= 14) score += 0.4;
            if (score > bestScore) { bestScore = score; best = t; }
        }
        return best;
    }

    private void queueHeardText(String text) {
        queueHeardText(text, null);
    }

    private void queueHeardText(String text,
                                java.util.ArrayList<String> alts) {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (text.equals(voiceLastText) && now - voiceLastAt < 4000) return;
        try {
            JSONObject it = new JSONObject();
            it.put("id", voiceSeq.incrementAndGet());
            it.put("text", text);
            it.put("ts", now);
            it.put("lang", listenSessionLang.isEmpty()
                    ? listenLang() : listenSessionLang);
            if (alts != null && alts.size() > 1) {
                org.json.JSONArray ja = new org.json.JSONArray();
                for (String a : alts) ja.put(a);
                it.put("alts", ja);
                voiceLastAlts = ja.toString();
            }
            synchronized (voiceQueue) {
                voiceQueue.add(it);
                while (voiceQueue.size() > 50) voiceQueue.remove(0);
                voiceQueue.notifyAll(); // wake instant long-poll
            }
        } catch (Throwable ignored) {}
        voiceLastText = text;
        voiceLastAt = now;
        listenQueuedCount++;
        listenLastError = "";
        listenPartial = "";
        // Heard text is queued for Muse only; it is never shown in
        // the subtitle. Subtitle shows Muse's reply only.
    }

    private android.content.Intent listenIntent(String sessionLang) {
        android.content.Intent intent = new android.content.Intent(
                android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,
                sessionLang);
        if (listenLang().equals("bn-IN+en-IN")) {
            // EXTRA_ADDITIONAL_LANGUAGES expects ArrayList<String>;
            // a String[] here made the default TTS recognition service
            // die with ERROR_SERVER_DISCONNECTED (11) every session,
            // so nothing was ever heard and the beep looped.
            java.util.ArrayList<String> extraLangs =
                    new java.util.ArrayList<>();
            extraLangs.add(sessionLang.equals("bn-IN") ? "en-IN" : "bn-IN");
            extraLangs.add("en-US");
            intent.putStringArrayListExtra(
                    "android.speech.extra.ADDITIONAL_LANGUAGES", extraLangs);
            intent.putExtra(android.speech.RecognizerIntent
                    .EXTRA_LANGUAGE_PREFERENCE, sessionLang);
            java.util.ArrayList<String> detectLangs =
                    new java.util.ArrayList<>();
            detectLangs.add("bn-IN");
            detectLangs.add("en-IN");
            intent.putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION",
                    true);
            intent.putStringArrayListExtra(
                    "android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES",
                    detectLangs);
            intent.putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH",
                    "balanced");
            intent.putStringArrayListExtra(
                    "android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES",
                    detectLangs);
        }
        // Online recognition: the on-device (Soda) Bengali language pack
        // is not installed on this tablet, which made every bn-IN session
        // die with ERROR_SERVER_DISCONNECTED (11) / language-pack error 12
        // in logcat and nothing was ever heard. Prefer online, and also
        // trigger the pack download below so offline can work later.
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_PREFER_OFFLINE, false);
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_CALLING_PACKAGE, getPackageName());
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_MAX_RESULTS, 5);
        // Recognizer runs only after VAD hears speech (song guard),
        // so keep the session short: command ends, audio focus is
        // released, song resumes. A partial-stable watchdog queues
        // the command after ~3.5s of no new words regardless.
        // Silence windows: 700/500ms cut long commands mid-sentence
        // and queued fragments ("krom" for "open Chrome"). Give the
        // speaker a natural pause between words; the final result
        // still lands ~1.4s after speech ends.
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1800);
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900);
        intent.putExtra(android.speech.RecognizerIntent
                .EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                600);
        return intent;
    }

    private void triggerListenDownloads() {
        // Disabled: triggerModelDownload/checkRecognitionSupport target
        // the on-device service and disconnected live bn-IN sessions
        // (error 11 loop). Online recognition needs no pack.
        if (true) return;
        if (listenDownloadTriggered) return;
        listenDownloadTriggered = true;
        if (android.os.Build.VERSION.SDK_INT < 33
                || speechRecognizer == null) return;
        try {
            speechRecognizer.triggerModelDownload(listenIntent("bn-IN"));
        } catch (Throwable ignored) {}
        try {
            speechRecognizer.checkRecognitionSupport(listenIntent("bn-IN"),
                    Runnable::run,
                    new android.speech.RecognitionSupportCallback() {
                        public void onSupportResult(
                                android.speech.RecognitionSupport support) {
                            listenSupport = "installed="
                                    + support.getInstalledOnDeviceLanguages()
                                    + " supported="
                                    + support.getSupportedOnDeviceLanguages()
                                    + " pending="
                                    + support.getPendingOnDeviceLanguages()
                                    + " online="
                                    + support.getOnlineLanguages();
                        }
                        public void onError(int error) {
                            listenSupport = "support_error_" + error;
                        }
                    });
        } catch (Throwable ignored) {}
    }

    // After a recognizer session ends, go back to the always-on VAD
    // mic — never straight into another recognizer session, whose
    // exclusive audio focus would interrupt a playing song again.
    private void scheduleListenRestart(final int gen, long delayMs) {
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> {
                    if (gen != listenGen || !listenEnabled()) return;
                    // No music: continuous recognizer loop. The VAD
                    // gate missed far-field voice below its threshold
                    // (sessions 23, no_match 23, queued 0), so the
                    // recognizer itself must hold the mic. Music
                    // playing/recent: VAD guard so exclusive focus
                    // does not pause the song in silence.
                    if (musicActiveRecently()) startVadMic();
                    else startRecognizerSession();
                }, delayMs);
    }

    // If partial words stop changing for ~3.5s, the command is
    // complete — queue it now (heard text is never shown in the
    // subtitle), end the session so audio focus is released and a
    // paused song can resume, and return to the VAD mic.
    private void schedulePartialWatchdog(final int gen,
                                         final String partial) {
        listenWatchdogHandler.postDelayed(() -> {
            if (gen != listenGen || !listenEnabled()) return;
            if (!partial.equals(listenPartial) || partial.isEmpty())
                return;
            if (System.currentTimeMillis() - listenPartialAt < 800)
                return;
            listenGen++;
            listenSessionActive = false;
            queueHeardText(partial);
            muteRecognizerBeep();
            try {
                if (speechRecognizer != null) speechRecognizer.cancel();
            } catch (Throwable ignored) {}
            scheduleListenRestart(listenGen, 200);
        }, 1100);
    }

    // Entry point: mic always on via VAD; recognizer only on speech.
    void startListen() {
        if (!listenEnabled()) return;
        if (!micPermissionGranted()) { listenState = "permission_needed"; return; }
        muteRecognizerBeep();
        if (listenSessionActive || vadRunning) return;
        if (musicActiveRecently()) startVadMic();
        else startRecognizerSession();
    }

    private void stopVadMic() {
        vadRunning = false;
        vadGen++;
        if (vadAec != null) {
            try { vadAec.release(); } catch (Throwable ignored) {}
            vadAec = null; vadAecOn = false;
        }
        android.media.AudioRecord rec = vadRecord;
        vadRecord = null;
        if (rec != null) {
            try { rec.stop(); } catch (Throwable ignored) {}
            try { rec.release(); } catch (Throwable ignored) {}
        }
    }

    private void startVadMic() {
        if (!listenEnabled() || vadRunning || listenSessionActive) return;
        if (!micPermissionGranted()) { listenState = "permission_needed"; return; }
        muteRecognizerBeep();
        vadRunning = true;
        listenMode = "vad";
        final int gen = ++vadGen;
        listenState = "listening";
        new Thread(() -> {
            android.media.AudioRecord rec = null;
            try {
                int rate = 16000;
                int minBuf = android.media.AudioRecord.getMinBufferSize(
                        rate,
                        android.media.AudioFormat.CHANNEL_IN_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT);
                int bufSize = Math.max(minBuf * 2, 6400);
                // VOICE_COMMUNICATION + noise suppression crushed
                // far-field voice to about -48..-70 dBFS on this
                // tablet, below the old -42 threshold, so commands
                // never triggered the recognizer. VOICE_RECOGNITION
                // is tuned for speech pickup; keep it first.
                int[] sources = {
                    android.media.MediaRecorder.AudioSource
                            .VOICE_RECOGNITION,
                    android.media.MediaRecorder.AudioSource.MIC,
                    android.media.MediaRecorder.AudioSource
                            .VOICE_COMMUNICATION,
                };
                for (int src : sources) {
                    try {
                        rec = new android.media.AudioRecord(src, rate,
                                android.media.AudioFormat.CHANNEL_IN_MONO,
                                android.media.AudioFormat.ENCODING_PCM_16BIT,
                                bufSize);
                        if (rec.getState()
                                == android.media.AudioRecord.STATE_INITIALIZED)
                            break;
                        rec.release(); rec = null;
                    } catch (Throwable ignored) { rec = null; }
                }
                if (rec == null) throw new IllegalStateException(
                        "AudioRecord init failed");
                vadRecord = rec;
                // AEC only, no noise suppression: NS (with the old
                // VOICE_COMMUNICATION source) crushed far-field voice
                // to -48..-70 dBFS, but AEC alone subtracts the
                // tablet's own song/video playback from the mic, so
                // playback stops false-triggering the recognizer
                // (which paused the song) while the user's voice
                // still triggers it.
                vadAecOn = false;
                try {
                    if (android.media.audiofx.AcousticEchoCanceler
                            .isAvailable()) {
                        android.media.audiofx.AcousticEchoCanceler aec =
                            android.media.audiofx.AcousticEchoCanceler
                                .create(rec.getAudioSessionId());
                        if (aec != null) {
                            aec.setEnabled(true);
                            vadAec = aec;
                            vadAecOn = aec.getEnabled();
                        }
                    }
                } catch (Throwable ignored) {}
                rec.startRecording();
                short[] frame = new short[480]; // 30ms at 16kHz
                double floorDb = -62;
                int loudFrames = 0;
                while (vadRunning && gen == vadGen && listenEnabled()) {
                    int n = rec.read(frame, 0, frame.length);
                    if (n <= 0) {
                        if (n == android.media.AudioRecord
                                .ERROR_INVALID_OPERATION) break;
                        continue;
                    }
                    double sum = 0;
                    for (int i = 0; i < n; i++) sum += (double) frame[i]
                            * frame[i];
                    double rms = Math.sqrt(sum / n);
                    double db = rms < 1 ? -90
                            : 20 * Math.log10(rms / 32768.0);
                    vadLevelDb = db;
                    // Peak-hold with slow decay, for diagnosis.
                    vadPeakDb = Math.max(db, vadPeakDb - 0.02);
                    // Adaptive noise floor: falls fast, rises slowly,
                    // so steady song level becomes the floor and only
                    // voice above it triggers.
                    if (db < floorDb) floorDb = 0.95 * floorDb + 0.05 * db;
                    else floorDb += 0.005 * (db - floorDb);
                    vadFloorDb = floorDb;
                    // Song playing: beats exceed the normal threshold
                    // and false-trigger the recognizer, whose exclusive
                    // audio focus pauses the song. While music is
                    // active require much louder, sustained voice.
                    boolean music = false;
                    try {
                        android.media.AudioManager am =
                            (android.media.AudioManager) getSystemService(
                                    android.content.Context.AUDIO_SERVICE);
                        music = am != null && am.isMusicActive();
                        if (music) musicLastActiveAt =
                                System.currentTimeMillis();
                    } catch (Throwable ignored) {}
                    // Measured far-field voice peaks about -48 dBFS
                    // on this tablet; the old -42 threshold never
                    // triggered. -48 with floor+10 still rejects
                    // steady ambient. Music keeps a much higher bar
                    // so song beats do not pause the song.
                    // With AEC removing tablet playback, music no
                    // longer needs the -30 bar that made voice over
                    // a song unheard; -34/floor+14 with 6 frames.
                    // Non-music triggers in 2 frames (60ms) so the
                    // recognizer starts before the first word ends.
                    double threshold = music
                            ? Math.max(-36, floorDb + 12)
                            : Math.max(-52, floorDb + 8);
                    vadThresholdDb = threshold;
                    int needFrames = music ? 6 : 3;
                    if (db > threshold
                            && System.currentTimeMillis()
                                    > vadCooldownUntil) {
                        if (++loudFrames >= needFrames) {
                            // Speech: hand the mic to the recognizer.
                            vadRunning = false;
                            if (vadAec != null) {
                                try { vadAec.release(); }
                                catch (Throwable ignored) {}
                                vadAec = null; vadAecOn = false;
                            }
                            try { rec.stop(); } catch (Throwable ignored) {}
                            try { rec.release(); }
                            catch (Throwable ignored) {}
                            if (vadRecord == rec) vadRecord = null;
                            new android.os.Handler(
                                    android.os.Looper.getMainLooper())
                                    .post(this::startRecognizerSession);
                            return;
                        }
                    } else {
                        loudFrames = 0;
                    }
                }
            } catch (Throwable t) {
                listenLastError = "vad: " + t;
                if (listenEnabled() && gen == vadGen) {
                    listenState = "restarting";
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(() -> {
                                if (listenEnabled() && !vadRunning
                                        && !listenSessionActive)
                                    startVadMic();
                            }, 1500);
                }
            } finally {
                if (gen == vadGen) vadRunning = false;
                if (rec != null && vadRecord == rec) {
                    vadRecord = null;
                    try { rec.release(); } catch (Throwable ignored) {}
                }
            }
        }, "reflex-vad-mic").start();
    }

    private void startRecognizerSession() {
        if (!listenEnabled()) return;
        if (!micPermissionGranted()) { listenState = "permission_needed"; return; }
        stopVadMic();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                if (!listenEnabled()) return;
                if (speechRecognizer != null && listenSessionActive) {
                    // Reuse one recognizer across sessions; destroying and
                    // recreating it every restart caused server-disconnect
                    // loops on this device. Cancelling an already-ended
                    // session also fed the error/restart loop.
                    try { speechRecognizer.cancel(); } catch (Throwable ignored) {}
                    listenSessionActive = false;
                }
                if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
                    listenState = "unavailable";
                    listenLastError = "no speech recognition service on device";
                    return;
                }
                final int gen = ++listenGen;
                if (speechRecognizer == null) {
                    // Default service on this tablet is the Google TTS
                    // recognition service. The Google app legacy service
                    // is NOT a valid RecognitionService on this Android
                    // (logcat: "serviceComponent is not
                    // RecognitionService", error 10 loop) - do not use
                    // it. Service is switchable via POST /listen
                    // {"service":"default|aiai|hatch"} for testing
                    // without a reinstall; default is the system one.
                    String svc = prefStr("listen_service", "default");
                    android.content.ComponentName comp = null;
                    if (svc.equals("aiai"))
                        comp = new android.content.ComponentName(
                            "com.google.android.as",
                            "com.google.android.apps.miphone.aiai.app"
                                    + ".AiAiSpeechRecognitionService");
                    else if (svc.equals("hatch"))
                        comp = new android.content.ComponentName(
                            "com.facebook.aura",
                            "com.facebook.aura.assist.HatchRecognitionService");
                    else if (svc.equals("google"))
                        comp = new android.content.ComponentName(
                            "com.google.android.googlequicksearchbox",
                            "com.google.android.voicesearch.serviceapi"
                                    + ".GoogleRecognitionService");
                    try {
                        if (comp != null) {
                            speechRecognizer = android.speech.SpeechRecognizer
                                    .createSpeechRecognizer(this, comp);
                            listenRecognizerService =
                                    comp.flattenToShortString();
                        } else {
                            speechRecognizer = android.speech.SpeechRecognizer
                                    .createSpeechRecognizer(this);
                            listenRecognizerService = "default";
                        }
                    } catch (Throwable t) {
                        speechRecognizer = android.speech.SpeechRecognizer
                                .createSpeechRecognizer(this);
                        listenRecognizerService = "default";
                    }
                }
                triggerListenDownloads();
                speechRecognizer.setRecognitionListener(
                        new android.speech.RecognitionListener() {
                    public void onReadyForSpeech(android.os.Bundle p) {
                        if (gen != listenGen) return;
                        listenState = "listening";
                        // Beep streams stay muted while Listen is ON
                        // (no ring at start or end of session).
                        muteRecognizerBeep();
                    }
                    public void onBeginningOfSpeech() {
                        if (gen != listenGen) return;
                        listenState = "hearing";
                        listenErrorStreak = 0;
                        listenBeginningCount++;
                    }
                    public void onRmsChanged(float rms) {
                        if (rms > listenRmsMax) listenRmsMax = rms;
                    }
                    public void onBufferReceived(byte[] b) {}
                    public void onEndOfSpeech() {
                        if (gen != listenGen) return;
                        listenState = "processing";
                        // End-of-speech beep: streams already muted
                        // continuously while Listen is ON.
                        muteRecognizerBeep();
                    }
                    public void onPartialResults(android.os.Bundle p) {
                        if (gen != listenGen) return;
                        listenErrorStreak = 0;
                        try {
                            java.util.ArrayList<String> texts = p
                                    .getStringArrayList(android.speech
                                            .SpeechRecognizer
                                            .RESULTS_RECOGNITION);
                            if (texts != null && !texts.isEmpty()) {
                                String t = texts.get(0).trim();
                                if (!t.isEmpty()
                                        && !t.equals(listenPartial)) {
                                    listenPartial = t;
                                    listenPartialCount++;
                                    listenPartialAt =
                                            System.currentTimeMillis();
                                    listenState = "hearing";
                                    // Heard text never goes to the
                                    // subtitle (reply only); watchdog
                                    // queues it when words settle.
                                    schedulePartialWatchdog(gen, t);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                    public void onEvent(int t, android.os.Bundle p) {}
                    public void onResults(android.os.Bundle results) {
                        if (gen != listenGen) return;
                        muteRecognizerBeep();
                        listenSessionActive = false;
                        listenLastSessionMs = System.currentTimeMillis()
                                - listenSessionStartedAt;
                        listenErrorStreak = 0;
                        try {
                            java.util.ArrayList<String> texts = results
                                    .getStringArrayList(android.speech
                                            .SpeechRecognizer.RESULTS_RECOGNITION);
                            // Recognizer often returns empty final
                            // even though partials heard clearly;
                            // queue the partial, don't lose command.
                            float[] conf = results.getFloatArray(
                                    android.speech.SpeechRecognizer
                                            .CONFIDENCE_SCORES);
                            String best = (texts == null) ? null
                                    : bestHeardText(texts, conf);
                            if (best != null && !best.isEmpty())
                                queueHeardText(best, texts);
                            else if (!listenPartial.isEmpty()
                                    && System.currentTimeMillis()
                                            - listenPartialAt < 20000)
                                queueHeardText(listenPartial);
                        } catch (Throwable ignored) {}
                        listenPartial = "";
                        listenState = "listening";
                        scheduleListenRestart(gen, 200);
                    }
                    public void onError(int error) {
                        if (gen != listenGen) return;
                        muteRecognizerBeep();
                        listenSessionActive = false;
                        listenLastSessionMs = System.currentTimeMillis()
                                - listenSessionStartedAt;
                        String name;
                        long delay;
                        switch (error) {
                            case android.speech.SpeechRecognizer.ERROR_NO_MATCH:
                                name = "no_match"; delay = 200;
                                listenNoMatchCount++; break;
                            case android.speech.SpeechRecognizer
                                    .ERROR_SPEECH_TIMEOUT:
                                name = "speech_timeout"; delay = 200; break;
                            case android.speech.SpeechRecognizer
                                    .ERROR_RECOGNIZER_BUSY:
                                name = "busy"; delay = 1200; break;
                            case android.speech.SpeechRecognizer
                                    .ERROR_INSUFFICIENT_PERMISSIONS:
                                name = "permission_needed"; delay = 0; break;
                            case android.speech.SpeechRecognizer.ERROR_NETWORK:
                            case android.speech.SpeechRecognizer
                                    .ERROR_NETWORK_TIMEOUT:
                                name = "network"; delay = 3000; break;
                            case android.speech.SpeechRecognizer.ERROR_AUDIO:
                                name = "audio"; delay = 2000; break;
                            case android.speech.SpeechRecognizer
                                    .ERROR_SERVER_DISCONNECTED:
                                name = "server_disconnected";
                                delay = 1200; break;
                            case android.speech.SpeechRecognizer
                                    .ERROR_LANGUAGE_NOT_SUPPORTED:
                                name = "language_not_supported";
                                delay = 1200; break;
                            case android.speech.SpeechRecognizer
                                    .ERROR_LANGUAGE_UNAVAILABLE:
                                name = "language_unavailable";
                                delay = 1200; break;
                            default:
                                name = "error_" + error; delay = 1500; break;
                        }
                        // If words were heard but the session died before
                        // a final result, queue the partial instead of
                        // losing the command.
                        boolean hadPartial = !listenPartial.isEmpty()
                                && System.currentTimeMillis()
                                        - listenPartialAt < 6000;
                        if (hadPartial) queueHeardText(listenPartial);
                        listenPartial = "";
                        // False trigger (e.g. song) with nothing heard:
                        // brief cool down before VAD can trigger again.
                        // The old 20s cooldown made the mic deaf: a
                        // command spoken right after a missed one got
                        // no response at all. Music gets a longer
                        // cooldown so a song is not paused repeatedly;
                        // plain silence only 3s.
                        if (!hadPartial && (error == android.speech
                                        .SpeechRecognizer.ERROR_NO_MATCH
                                || error == android.speech.SpeechRecognizer
                                        .ERROR_SPEECH_TIMEOUT)) {
                            boolean musicNow = false;
                            try {
                                android.media.AudioManager am2 =
                                    (android.media.AudioManager)
                                        getSystemService(android.content
                                                .Context.AUDIO_SERVICE);
                                musicNow = am2 != null
                                        && am2.isMusicActive();
                            } catch (Throwable ignored) {}
                            // Short cooldown only: the old 3s/8s
                            // windows left the mic deaf for much of
                            // the time in a loud room (measured
                            // cooldown active in most samples), so
                            // real commands got no response.
                            vadCooldownUntil = System.currentTimeMillis()
                                    + (musicNow ? 3000 : 600);
                        }
                        // Bengali session failing (missing pack / server
                        // disconnect): run the next session in English so
                        // English commands still land, then try Bengali
                        // again. Only when both languages are enabled.
                        if ((error == android.speech.SpeechRecognizer
                                        .ERROR_SERVER_DISCONNECTED
                                || error == android.speech.SpeechRecognizer
                                        .ERROR_LANGUAGE_NOT_SUPPORTED
                                || error == android.speech.SpeechRecognizer
                                        .ERROR_LANGUAGE_UNAVAILABLE)
                                && listenLang().equals("bn-IN+en-IN")
                                && listenSessionLang.equals("bn-IN")) {
                            listenUseEnglishNext = true;
                            listenDownloadTriggered = false;
                        }
                        listenLastError = name;
                        if (delay == 0) { listenState = name; return; }
                        // Mild backoff on repeated errors; beep streams
                        // stay muted, so restarts make no ring, and the
                        // mic gap stays short (mic always on).
                        if (error == android.speech.SpeechRecognizer
                                        .ERROR_NO_MATCH
                                || error == android.speech.SpeechRecognizer
                                        .ERROR_SPEECH_TIMEOUT) {
                            // Silence is normal in the continuous
                            // loop; backoff here left the mic deaf
                            // for seconds after every quiet session.
                            listenErrorStreak = 0;
                            delay = 150;
                        } else {
                            listenErrorStreak++;
                            if (listenErrorStreak > 2)
                                delay = Math.min(
                                        delay * listenErrorStreak, 2500);
                        }
                        listenState = "restarting";
                        scheduleListenRestart(gen, delay);
                    }
                });
                String lang = listenLang();
                String sessionLang = lang.equals("en-IN") ? "en-IN"
                        : (listenUseEnglishNext ? "en-IN" : "bn-IN");
                listenUseEnglishNext = false;
                listenSessionLang = sessionLang;
                android.content.Intent intent = listenIntent(sessionLang);
                listenState = "starting";
                listenMode = musicActiveRecently() ? "vad" : "continuous";
                listenRmsMax = -90;
                listenSessionStartedAt = System.currentTimeMillis();
                muteRecognizerBeep();
                listenSessionActive = true;
                listenSessionCount++;
                speechRecognizer.startListening(intent);
                // Stuck-session guard: a session that produces no
                // partial/result/error for 20s (ambient lock-up)
                // would leave the mic deaf; cancel back to VAD.
                final int guardGen = gen;
                listenWatchdogHandler.postDelayed(() -> {
                    if (guardGen == listenGen && listenEnabled()
                            && listenSessionActive
                            && listenPartial.isEmpty()) {
                        listenGen++;
                        listenSessionActive = false;
                        listenLastError = "session_stuck_restart";
                        try {
                            if (speechRecognizer != null)
                                speechRecognizer.cancel();
                        } catch (Throwable ignored) {}
                        scheduleListenRestart(listenGen, 300);
                    }
                }, 20000);
            } catch (Throwable t) {
                listenSessionActive = false;
                // Keep beep streams muted and retry: mic always on
                // while Listen is ON, no ring on restart.
                muteRecognizerBeep();
                listenState = "error";
                listenLastError = String.valueOf(t);
                scheduleListenRestart(listenGen, 1500);
            }
        });
    }

    private void stopListenInternal() {
        listenGen++;
        listenSessionActive = false;
        listenErrorStreak = 0;
        stopVadMic();
        unmuteRecognizerBeep();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                if (speechRecognizer != null) {
                    try { speechRecognizer.cancel(); } catch (Throwable ignored) {}
                    try { speechRecognizer.destroy(); } catch (Throwable ignored) {}
                    speechRecognizer = null;
                }
            } catch (Throwable ignored) {}
        });
    }

    private android.view.View panelView = null;
    private android.widget.TextView panelText = null;
    private android.widget.ScrollView panelScroll = null;
    private android.widget.ImageView panelImage = null;
    private android.widget.VideoView panelVideo = null;
    private android.webkit.WebView panelWeb = null;
    private org.mozilla.geckoview.GeckoView panelGecko = null;
    private org.mozilla.geckoview.GeckoSession panelGeckoSession = null;
    private boolean panelKeepPlaying = false;
    private boolean panelSound = false;
    private android.media.session.MediaSession panelSession;
    private final Runnable panelKeepPlayingTick = new Runnable(){
        public void run(){
            try{
                if(panelKeepPlaying && panelWeb!=null && panelWeb.getVisibility()==android.view.View.VISIBLE){
                    panelWeb.evaluateJavascript("(function(){var want="+(panelSound?"false":"true")+";document.querySelectorAll('video').forEach(function(v){if(v.muted!==want)v.muted=want;if(v.paused&&!v.ended&&v.readyState>2){var p=v.play();if(p&&p.catch)p.catch(function(){});}});var b=document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button');if(b)b.click();})()", null);
                    panelHandler.postDelayed(this, 3000);
                }
            }catch(Throwable ignored){}
        }
    };
    private android.view.WindowManager.LayoutParams panelLp = null;
    private final android.graphics.Matrix panelImgMatrix = new android.graphics.Matrix();
    private int panelBmpW=0, panelBmpH=0;
    // Smooth pinch zoom: factor relative to fit, animated toward target
    // every frame so zoom is continuous, centred, position-stable, and
    // automatically preserved across panel resize.
    private float panelImgZoom=1f, panelImgZoomTarget=1f, panelImgPanFrac=0.5f;
    private boolean panelZoomTickRunning=false;
    private void applyPanelImageMatrix(){
        try{
            if(panelImage==null||panelBmpW<=0||panelBmpH<=0) return;
            int vw=panelImage.getWidth(), vh=panelImage.getHeight();
            if(vw<=0||vh<=0) return;
            float fit=Math.min((float)vw/panelBmpW,(float)vh/panelBmpH);
            float sc=fit*Math.max(1f,Math.min(6f,panelImgZoom));
            float imgW=panelBmpW*sc, imgH=panelBmpH*sc;
            float tx=(vw-imgW)/2f;
            float ty=imgH<=vh ? (vh-imgH)/2f
                    : Math.max(0f,Math.min(1f,panelImgPanFrac))*(vh-imgH);
            panelImgMatrix.reset(); panelImgMatrix.setScale(sc,sc);
            panelImgMatrix.postTranslate(tx,ty);
            panelImage.setImageMatrix(panelImgMatrix);
        }catch(Throwable ignored){}
    }
    private final Runnable panelZoomTick = new Runnable(){
        public void run(){
            float d=panelImgZoomTarget-panelImgZoom;
            if(Math.abs(d)>0.002f){
                panelImgZoom += d*0.35f;
                applyPanelImageMatrix();
                panelHandler.postDelayed(this,16);
            } else {
                panelImgZoom=panelImgZoomTarget;
                applyPanelImageMatrix();
                panelZoomTickRunning=false;
            }
        }};
    private void startPanelZoomTick(){
        if(!panelZoomTickRunning){
            panelZoomTickRunning=true;
            panelHandler.post(panelZoomTick);
        }
    }
    private android.media.MediaPlayer panelMp=null;
    private int panelVidW=0, panelVidH=0;
    private boolean panelMuted=false;
    private android.widget.TextView panelPlayBtn=null, panelMuteBtn=null;
    private final android.os.Handler panelHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable panelHideControls=() -> {
        if(panelPlayBtn!=null)panelPlayBtn.setVisibility(android.view.View.GONE);
        if(panelMuteBtn!=null)panelMuteBtn.setVisibility(android.view.View.GONE);
    };
    private void showPanelControls(){
        if(panelPlayBtn!=null)panelPlayBtn.setVisibility(android.view.View.VISIBLE);
        if(panelMuteBtn!=null)panelMuteBtn.setVisibility(android.view.View.VISIBLE);
        panelHandler.removeCallbacks(panelHideControls);
        panelHandler.postDelayed(panelHideControls,5000);
    }
    private void fitPanelVideo(){
        try{
            if(panelVideo==null||panelVidW==0) return;
            android.view.View parent=(android.view.View)panelVideo.getParent();
            int vw2=parent.getWidth(), vh2=parent.getHeight();
            if(vw2==0||vh2==0){ panelVideo.post(this::fitPanelVideo); return; }
            float sc2=Math.min((float)vw2/panelVidW,(float)vh2/panelVidH);
            android.widget.FrameLayout.LayoutParams vlp=
                new android.widget.FrameLayout.LayoutParams((int)(panelVidW*sc2),(int)(panelVidH*sc2));
            vlp.gravity=android.view.Gravity.CENTER;
            panelVideo.setLayoutParams(vlp);
        }catch(Throwable ignored){}
    }
    // ---- Second panel: proper browser (Gecko engine) for web/YouTube ----
    private android.view.View browserView = null;
    private org.mozilla.geckoview.GeckoView browserGecko = null;
    private android.view.View browserNav = null;
    private android.view.View panelNav = null;
    private android.view.View thirdNav = null;
    private org.mozilla.geckoview.GeckoSession browserSession = null;
    private static org.mozilla.geckoview.GeckoRuntime browserRuntime = null;
    // Page-text bridge: built-in WebExtension content script <-> native port,
    // so browser-panel page text/DOM words are readable like text nodes.
    private volatile org.mozilla.geckoview.WebExtension.Port browserTextPort = null;
    private volatile org.json.JSONObject browserTextLast = null;
    private volatile java.util.concurrent.CountDownLatch browserTextLatch = null;
    private volatile long browserTextReadyAt = 0;

    // ---- Ad blocking (Brave-Shields style): Gecko content blocking +
    // built-in WebExtension cancelling ad/tracker requests before load,
    // cosmetic hiding, YouTube ad-endpoint blocking. Toggle: pref
    // "ad_blocking" (default ON), shown in Browser page of the app. ----
    private volatile org.mozilla.geckoview.WebExtension.Port adBlockPort = null;
    void installAdBlockExtension(){
        try{
            browserRuntime.getWebExtensionController()
                .ensureBuiltIn("resource://android/assets/adblock/", "reflex-adblock@muse")
                .accept(ext -> {
                    ext.setMessageDelegate(new org.mozilla.geckoview.WebExtension.MessageDelegate(){
                        public void onConnect(org.mozilla.geckoview.WebExtension.Port port){
                            adBlockPort = port;
                            port.setDelegate(new org.mozilla.geckoview.WebExtension.PortDelegate(){
                                public void onPortMessage(Object message,
                                        org.mozilla.geckoview.WebExtension.Port pp){
                                    try{
                                        org.json.JSONObject o = message instanceof org.json.JSONObject
                                            ? (org.json.JSONObject) message
                                            : new org.json.JSONObject(String.valueOf(message));
                                        if("adblock_query".equals(o.optString("type")))
                                            sendAdBlockState();
                                    }catch(Throwable ignored){}
                                }
                                public void onDisconnect(org.mozilla.geckoview.WebExtension.Port pp){
                                    if(adBlockPort==pp) adBlockPort = null;
                                }
                            });
                            sendAdBlockState();
                        }
                    }, "reflex");
                    android.util.Log.i("ReflexAdBlock","extension installed");
                }, e -> android.util.Log.e("ReflexAdBlock","install failed", e));
        }catch(Throwable t){ android.util.Log.e("ReflexAdBlock","install",t); }
    }
    void sendAdBlockState(){
        try{
            if(adBlockPort!=null){
                org.json.JSONObject o=new org.json.JSONObject();
                o.put("type","adblock_state"); o.put("on",adBlocking());
                adBlockPort.postMessage(o);
            }
        }catch(Throwable ignored){}
    }
    void applyAdBlocking(){
        try{
            if(browserRuntime!=null){
                org.mozilla.geckoview.ContentBlocking.Settings cb =
                    browserRuntime.getSettings().getContentBlocking();
                if(adBlocking()){
                    cb.setAntiTracking(
                        org.mozilla.geckoview.ContentBlocking.AntiTracking.AD
                        | org.mozilla.geckoview.ContentBlocking.AntiTracking.ANALYTIC
                        | org.mozilla.geckoview.ContentBlocking.AntiTracking.SOCIAL
                        | org.mozilla.geckoview.ContentBlocking.AntiTracking.CRYPTOMINING
                        | org.mozilla.geckoview.ContentBlocking.AntiTracking.FINGERPRINTING
                        | org.mozilla.geckoview.ContentBlocking.AntiTracking.EMAIL);
                    cb.setEnhancedTrackingProtectionLevel(
                        org.mozilla.geckoview.ContentBlocking.EtpLevel.STRICT);
                } else {
                    cb.setAntiTracking(
                        org.mozilla.geckoview.ContentBlocking.AntiTracking.NONE);
                    cb.setEnhancedTrackingProtectionLevel(
                        org.mozilla.geckoview.ContentBlocking.EtpLevel.NONE);
                }
            }
        }catch(Throwable t){ android.util.Log.e("ReflexAdBlock","apply",t); }
        sendAdBlockState();
    }
    /** Called from the app toggle: persist + apply live to all panels. */
    void setAdBlocking(boolean on){
        setPrefBool(this,"ad_blocking",on);
        ensureBrowserRuntime();
        applyAdBlocking();
    }
    void installBrowserTextExtension(){
        android.util.Log.i("ReflexBrowserText","installing");
        try{
            browserRuntime.getWebExtensionController()
                .ensureBuiltIn("resource://android/assets/messaging/", "reflex-text@claude")
                .accept(ext -> {
                    ext.setMessageDelegate(new org.mozilla.geckoview.WebExtension.MessageDelegate(){
                        public void onConnect(org.mozilla.geckoview.WebExtension.Port port){
                            browserTextPort = port;
                            port.setDelegate(new org.mozilla.geckoview.WebExtension.PortDelegate(){
                                public void onPortMessage(Object message,
                                        org.mozilla.geckoview.WebExtension.Port p){
                                    try{
                                        org.json.JSONObject o = message instanceof org.json.JSONObject
                                            ? (org.json.JSONObject) message
                                            : new org.json.JSONObject(String.valueOf(message));
                                        if("ready".equals(o.optString("type"))){
                                            browserTextReadyAt = System.currentTimeMillis();
                                            android.util.Log.i("ReflexBrowserText","ready "+o.optString("url"));
                                        } else if("page_text".equals(o.optString("type"))){
                                            browserTextLast = o;
                                        }
                                    }catch(Throwable t){ android.util.Log.e("ReflexBrowserText","msg",t); }
                                }
                                public void onDisconnect(org.mozilla.geckoview.WebExtension.Port p){
                                    if(browserTextPort==p) browserTextPort = null;
                                }
                            });
                            android.util.Log.i("ReflexBrowserText","port connected");
                        }
                    }, "reflex");
                    android.util.Log.i("ReflexBrowserText","extension installed");
                }, e -> android.util.Log.e("ReflexBrowserText","install failed", e));
        }catch(Throwable t){ android.util.Log.e("ReflexBrowserText","install",t); }
    }
    // Per-panel page-text buffers (left|middle|browser), RTX title chunks.
    private final java.util.Map<String,StringBuilder> panelTextBufs =
        new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,JSONObject> panelTextLast =
        new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,java.util.concurrent.CountDownLatch> panelTextLatches =
        new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,String> panelLastUrl =
        new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String,String> panelLastTitle =
        new java.util.concurrent.ConcurrentHashMap<>();
    void handlePanelTextChunk(String panel, String t){
        try{
            int c1=t.indexOf(':'); if(c1<0) return;
            String head=t.substring(3,c1); String data=t.substring(c1+1);
            StringBuilder buf=panelTextBufs.computeIfAbsent(panel,k->new StringBuilder());
            synchronized(buf){
                if(head.equals("END")){
                    String payload=buf.toString(); buf.setLength(0);
                    JSONObject o=new JSONObject();
                    String[] parts=payload.split("\n",3);
                    String meta=parts.length>0?parts[0]:"";
                    String wordsPart=parts.length>1?parts[1]:"";
                    String textPart=parts.length>2?parts[2]:"";
                    String[] m=meta.split("\t",-1);
                    o.put("type","page_text"); o.put("panel",panel);
                    o.put("active_index", m.length>0&&!m[0].isEmpty()?Integer.parseInt(m[0]):-1);
                    o.put("typed_count", m.length>1&&!m[1].isEmpty()?Integer.parseInt(m[1]):-1);
                    o.put("url", m.length>2?m[2]:panelLastUrl.getOrDefault(panel,""));
                    o.put("title", m.length>3?m[3]:panelLastTitle.getOrDefault(panel,""));
                    org.json.JSONArray wa=new org.json.JSONArray();
                    for(String w: wordsPart.split(" ")) if(!w.isEmpty()) wa.put(w);
                    o.put("words",wa); o.put("word_count",wa.length());
                    o.put("text",textPart);
                    panelTextLast.put(panel,o);
                    java.util.concurrent.CountDownLatch l=panelTextLatches.get(panel);
                    if(l!=null) l.countDown();
                } else {
                    buf.append(java.net.URLDecoder.decode(data,"UTF-8"));
                }
            }
        }catch(Throwable e){ android.util.Log.e("ReflexPanelText","chunk",e); }
    }
    void handleBrowserTextChunk(String t){ handlePanelTextChunk("browser",t); }
    JSONObject panelPageText(JSONObject req) throws Exception {
        String panel=req==null?"browser":req.optString("panel","browser");
        int pidx=panelAgentIndex(panel);
        if(pidx<0){ pidx=1; panel="browser"; }
        panel=PANEL_AGENT_NAMES[pidx];
        final org.mozilla.geckoview.GeckoSession sess =
            panelSessionFor(pidx);
        JSONObject o=new JSONObject();
        if(sess==null){ o.put("ok",false); o.put("error","panel not open: "+panel); return o; }
        long t0=System.currentTimeMillis();
        panelTextLast.remove(panel);
        StringBuilder buf=panelTextBufs.computeIfAbsent(panel,k->new StringBuilder());
        synchronized(buf){ buf.setLength(0); }
        java.util.concurrent.CountDownLatch latch=new java.util.concurrent.CountDownLatch(1);
        panelTextLatches.put(panel,latch);
        String sel=req==null?"":req.optString("selector","");
        String js="javascript:(function(){try{"
          +"var els=[].slice.call(document.querySelectorAll('#words .word,.word'));"
          +"var ws=els.map(function(e){return e.textContent.trim()}).filter(Boolean).join(' ');"
          +"var ai=els.findIndex(function(e){return e.classList.contains('active')});"
          +"var tc=els.filter(function(e){return e.classList.contains('typed')||e.classList.contains('correct')||e.classList.contains('error')}).length;"
          +"if(ai>=0)tc=Math.max(tc,ai);"
          +"var sel="+JSONObject.quote(sel)+";"
          +"var st=sel?[].slice.call(document.querySelectorAll(sel)).map(function(e){return (e.innerText||e.textContent||'').trim()}).filter(Boolean).join(' | '):'';"
          +"var code='';try{if(window.monaco&&monaco.editor&&monaco.editor.getModels().length)code=monaco.editor.getModels()[0].getValue();}catch(e){}"
          +"var meta=ai+'\\t'+tc+'\\t'+location.href.replace(/[\\t\\n]/g,' ')+'\\t'+document.title.replace(/[\\t\\n]/g,' ');"
          +"var payload=meta+'\\n'+ws+'\\n'+(code?code+'\\n':'')+(st?st+'\\n':'')+(document.body?document.body.innerText.slice(0,40000):'');"
          +"var i=0;function step(){if(i>=payload.length){document.title='RTXEND:';return;}"
          +"var chunk=payload.slice(i,i+1200);i+=1200;"
          +"document.title='RTX'+i+':'+encodeURIComponent(chunk);setTimeout(step,20);}"
          +"step();}catch(e){document.title='RTXEND:';}})()";
        final String uri=js;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{ sess.loadUri(uri); }catch(Throwable t){ android.util.Log.e("ReflexPanelText","js",t); }
        });
        boolean got=latch.await(10,java.util.concurrent.TimeUnit.SECONDS);
        JSONObject last=panelTextLast.get(panel);
        if(!got||last==null){ o.put("ok",false); o.put("error","panel text timeout: "+panel); return o; }
        last.put("ok",true); last.put("elapsed_ms",System.currentTimeMillis()-t0);
        return last;
    }
    JSONObject browserPageText(JSONObject req) throws Exception {
        JSONObject r=req==null?new JSONObject():req; r.put("panel","browser");
        return panelPageText(r);
    }
    private android.widget.TextView browserUrlBar = null;
    private android.view.WindowManager.LayoutParams browserLp = null;
    private org.mozilla.geckoview.MediaSession browserMedia = null;
    private volatile boolean browserPlaying = false;
    private volatile boolean browserResizing = false;
    private volatile boolean browserWasPlaying = false;
    private volatile long browserGuardUntil = 0;
    private int browserRootW = 0, browserRootH = 0;
    private android.view.View browserRootView = null;
    /** Permanent sync: browser content root is fixed-size and shown via
     *  scale transform inside the wrap window; controls live on the wrap.
     *  Any window size change MUST re-apply this scale or content and
     *  controls detach (panel looks shifted, dots float away). */
    private void applyBrowserScale(){
        try{
            if(browserRootView==null || browserLp==null
                    || browserRootW<=0 || browserRootH<=0) return;
            browserRootView.setPivotX(0f); browserRootView.setPivotY(0f);
            browserRootView.setScaleX((float)browserLp.width/browserRootW);
            browserRootView.setScaleY((float)browserLp.height/browserRootH);
            browserRootView.setTranslationX(0f);
            browserRootView.setTranslationY(0f);
        }catch(Throwable ignored){}
    }
    private void browserResumeWatchdog(final int tries){
        if(tries<=0 || !browserWasPlaying) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->{
            try{
                if(browserSession!=null) browserSession.setActive(true);
                if(browserMedia!=null && !browserPlaying){
                    browserMedia.play();
                    android.util.Log.i("ReflexBrowser","watchdog resume try="+tries);
                }
            }catch(Throwable ignored){}
            if(!browserPlaying && System.currentTimeMillis()<browserGuardUntil)
                browserResumeWatchdog(tries-1);
        },400);
    }
    // ---- Browser history + logged-in sites (for the app Browser section) ----
    static final String DEFAULT_BROWSER_URL =
            "https://www.youtube.com/watch?v=xvT1jH8B9AM";
    private String pendingHistoryUrl = "";
    void recordHistory(String url, String title){
        try{
            if(url==null || url.isEmpty() || url.startsWith("about:")) return;
            android.content.SharedPreferences sp =
                    getSharedPreferences("reflex", MODE_PRIVATE);
            String old = sp.getString("browser_history", "");
            StringBuilder sb = new StringBuilder();
            sb.append(System.currentTimeMillis()).append('\t')
              .append(url.replace("\t"," ").replace("\n"," ")).append('\t')
              .append(title==null?"":title.replace("\t"," ").replace("\n"," "));
            int kept = 1;
            for(String line : old.split("\n")){
                if(line.isEmpty() || kept>=100) continue;
                String[] p = line.split("\t",3);
                if(p.length>=2 && p[1].equals(url)) continue; // dedupe, newest first
                sb.append('\n').append(line); kept++;
            }
            sp.edit().putString("browser_history", sb.toString()).apply();
        }catch(Throwable ignored){}
    }
    static java.util.List<String[]> browserHistory(Context ctx){
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try{
            String h = ctx.getSharedPreferences("reflex", MODE_PRIVATE)
                    .getString("browser_history", "");
            for(String line : h.split("\n")){
                if(line.isEmpty()) continue;
                String[] p = line.split("\t",3);
                if(p.length>=2) out.add(new String[]{p[0], p[1],
                        p.length>2?p[2]:""});
            }
        }catch(Throwable ignored){}
        return out;
    }
    static void clearBrowserHistory(Context ctx){
        ctx.getSharedPreferences("reflex", MODE_PRIVATE).edit()
                .remove("browser_history").apply();
    }
    /** Only sites where the user actually entered a password and saved the
     *  login in the browser panel (Gecko logins.json hostnames).
     *  Scattered cookie hosts are NOT logins and are never listed.
     *  Hostnames only; usernames/passwords are never read or shown. */
    static java.util.List<String> browserSessionSites(Context ctx){
        java.util.TreeSet<String> hosts = new java.util.TreeSet<>();
        try{
            java.io.File moz = new java.io.File(ctx.getFilesDir(), "mozilla");
            java.io.File[] profiles = moz.listFiles();
            if(profiles!=null) for(java.io.File prof : profiles){
                java.io.File f = new java.io.File(prof, "logins.json");
                if(!f.exists()) continue;
                try{
                    String txt = new String(java.nio.file.Files.readAllBytes(
                            f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                    org.json.JSONArray logins =
                            new org.json.JSONObject(txt).optJSONArray("logins");
                    if(logins==null) continue;
                    for(int i=0;i<logins.length();i++){
                        String host = logins.optJSONObject(i)==null ? ""
                                : logins.optJSONObject(i).optString("hostname","");
                        host = host.replaceFirst("^https?://","")
                                   .replaceFirst("/.*$","");
                        if(!host.isEmpty()) hosts.add(host);
                    }
                }catch(Throwable ignored){}
            }
        }catch(Throwable ignored){}
        return new java.util.ArrayList<>(hosts);
    }
    // ---- Panel on/off from the app UI ----
    void setStudyPanelOn(boolean on){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                if(on){
                    if(panelView!=null){
                        panelView.setVisibility(android.view.View.VISIBLE);
                        studyPanelOn = true;
                        try{ if(panelGeckoSession!=null)
                            panelGeckoSession.setActive(true); }
                        catch(Throwable ignored){}
                    } else {
                        JSONObject req = new JSONObject();
                        req.put("text", "Study Panel\n\nএখানে question / PDF / ছবি দেখানো হবে।");
                        showPanel(req);
                    }
                } else {
                    // off/close stops media, same as the red dot
                    panelKeepPlaying=false;
                    panelHandler.removeCallbacks(panelKeepPlayingTick);
                    try{ if(panelVideo!=null) panelVideo.pause(); }
                    catch(Throwable ignored){}
                    try{ if(panelWeb!=null){
                        panelWeb.evaluateJavascript(
                            "document.querySelectorAll('video,audio')"
                            + ".forEach(function(m){try{m.pause();}catch(e){}})",
                            null);
                        panelWeb.onPause(); } }
                    catch(Throwable ignored){}
                    pauseGeckoMedia(panelGeckoSession);
                    if(panelView!=null)
                        panelView.setVisibility(android.view.View.GONE);
                    studyPanelOn = false;
                }
            }catch(Throwable ignored){}
        });
    }
    void setBrowserPanelOn(boolean on){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                if(on){
                    String url = browserLastUrl.isEmpty()
                            ? DEFAULT_BROWSER_URL : browserLastUrl;
                    showBrowserPanel(url, true, -1);
                } else {
                    hideBrowserPanel();
                    try{ if(browserMedia!=null && browserPlaying)
                        browserMedia.pause(); }catch(Throwable ignored){}
                }
            }catch(Throwable ignored){}
        });
    }
    /** Close means media stops: pause every media element in the page,
     *  then deactivate the Gecko session so nothing keeps playing
     *  invisibly in the background. */
    private void pauseGeckoMedia(org.mozilla.geckoview.GeckoSession sess){
        if(sess==null) return;
        try{ sess.loadUri("javascript:(function(){document.querySelectorAll('video,audio')"
                + ".forEach(function(m){try{m.pause();}catch(e){}});})()"); }
        catch(Throwable ignored){}
        try{ sess.setActive(false); }catch(Throwable ignored){}
    }
    private void hideBrowserPanel(){
        browserPanelOn = false;
        // clear resume guards first so the pause below cannot trigger
        // the resize watchdog and restart playback after close
        browserWasPlaying = false;
        browserGuardUntil = 0;
        browserResizing = false;
        try{ if(browserMedia!=null) browserMedia.pause(); }catch(Throwable ignored){}
        pauseGeckoMedia(browserSession);
        hideNav(browserNav);
        setBrowserFocusable(false);
        try{ if(browserView!=null) browserView.setVisibility(android.view.View.GONE); }catch(Throwable ignored){}
    }
    /** Glowing border removed (the user 2026-12-19): no border/colour/animation. */
    private void addGlowBorder(final android.widget.FrameLayout root,
            final float cornerRadiusPx, final boolean oval){
        // No glow/border/animation (the user 2026-12-19). Hook only re-applies
        // system light/dark theme once the panel fields are assigned.
        root.postDelayed(this::applyPanelTheme, 120);
    }
    private boolean isDarkMode(){
        int m=getResources().getConfiguration().uiMode
            & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return m==android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }
    private int panelBg(){ return isDarkMode()?0xF21C1C1E:0xF2FFFFFF; }
    private int panelFg(){ return isDarkMode()?0xFFF5F5F7:0xFF111111; }
    private int panelCloseBg(){ return 0x99FF3B30; } // Apple-style red close
    private int panelCloseStroke(){ return 0xFFD70015; }

    /** Apple traffic lights beside red close: orange minimize to a
     *  small bubble (panel NOT closed/cut; tap bubble to restore exact
     *  size/position), green maximize/restore. Small, slightly
     *  transparent. Session goes inactive while bubbled (battery). */
    /** Small transparent panel number badge, top-left corner. */
    private void addPanelNumber(android.widget.FrameLayout root,
            android.util.DisplayMetrics dm, int num){
        android.widget.TextView b = new android.widget.TextView(this);
        b.setText(String.valueOf(num)); b.setTextSize(11);
        b.setTextColor(0xE6FFFFFF);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setGravity(android.view.Gravity.CENTER);
        b.setElevation(60f);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xAA808080); bg.setCornerRadius(999f);
        b.setBackground(bg);
        int sz=(int)(16*dm.density);
        android.widget.FrameLayout.LayoutParams blp =
            new android.widget.FrameLayout.LayoutParams(sz,sz);
        blp.gravity = android.view.Gravity.TOP|android.view.Gravity.START;
        blp.topMargin=(int)(8*dm.density);
        blp.leftMargin=(int)(8*dm.density);
        root.addView(b, blp);
        b.bringToFront();
    }
    /** POST /panel_layout {panel:left|middle|browser|panel4|panel5|panel6,
     *  x,y,w,h} device px. Moves/resizes an open panel exactly. */
    private JSONObject panelLayout(JSONObject req) throws Exception {
        final String panel = req.optString("panel","");
        final int x=req.optInt("x",-1), y=req.optInt("y",-1);
        final int w=req.optInt("w",-1), h=req.optInt("h",-1);
        final android.view.View[] viewBox = new android.view.View[1];
        final android.view.WindowManager.LayoutParams[] lpBox =
            new android.view.WindowManager.LayoutParams[1];
        if(panel.equals("left")){ viewBox[0]=panelView; lpBox[0]=panelLp; }
        else if(panel.equals("middle")){ viewBox[0]=thirdView; lpBox[0]=thirdLp; }
        else if(panel.equals("browser")){ viewBox[0]=browserView; lpBox[0]=browserLp; }
        else if(panel.startsWith("panel") && panel.length()==6
                && panel.charAt(5)>='4' && panel.charAt(5)<='6'){
            int idx=panel.charAt(5)-'4';
            viewBox[0]=extraView[idx]; lpBox[0]=extraLp[idx];
        }
        JSONObject o=new JSONObject();
        if(viewBox[0]==null || lpBox[0]==null){
            o.put("ok",false); o.put("error","panel not open: "+panel); return o;
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                if(x>=0) lpBox[0].x=x;
                if(y>=0) lpBox[0].y=y;
                if(w>0) lpBox[0].width=w;
                if(h>0) lpBox[0].height=h;
                if(panel.equals("browser")) applyBrowserScale();
                ((android.view.WindowManager)getSystemService(WINDOW_SERVICE))
                    .updateViewLayout(viewBox[0], lpBox[0]);
            }catch(Throwable ignored){}
        });
        o.put("ok",true); o.put("panel",panel);
        return o;
    }
    private android.widget.TextView trafficBtn(
            android.widget.FrameLayout root, android.util.DisplayMetrics dm,
            String glyph, int color, int stroke, int rightDp){
        android.widget.TextView b = new android.widget.TextView(this);
        b.setText(glyph); b.setTextSize(10);
        b.setTextColor(0xFFFFFFFF);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setElevation(60f);
        b.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(color);
        bg.setStroke(Math.max(1,(int)(1f*dm.density)),stroke);
        bg.setCornerRadius(999f);
        b.setBackground(bg);
        int sz=(int)(13*dm.density);
        android.widget.FrameLayout.LayoutParams blp =
            new android.widget.FrameLayout.LayoutParams(sz,sz);
        blp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
        blp.topMargin=(int)(8*dm.density);
        blp.rightMargin=(int)(rightDp*dm.density);
        root.addView(b, blp);
        b.bringToFront();
        return b;
    }
    // windowView MUST be the view added to WindowManager. Browser panel
    // root is a scaled child of wrap; updateViewLayout(root, lp) replaced
    // root's FrameLayout params with WindowManager.LayoutParams and the
    // next measure crashed the whole process (ClassCastException,
    // 2026-12-20) closing every panel. Controls/bubble live on windowView
    // so they are unscaled and same size as other panels.
    private void addMinimizeButton(final android.widget.FrameLayout root,
            final android.widget.FrameLayout windowView,
            final android.util.DisplayMetrics dm, final int panelNum,
            final android.view.WindowManager.LayoutParams lp,
            final android.view.WindowManager wm,
            final java.util.function.Consumer<Boolean> onBubble){
        final int[] saved = new int[4];
        final boolean[] bubbled = {false};
        final boolean[] maximized = {false};
        final java.util.Map<android.view.View,Integer> childVis = new java.util.HashMap<>();
        final android.widget.TextView bubble = new android.widget.TextView(this);
        bubble.setText(panelNum>0?String.valueOf(panelNum):"\u29c9"); bubble.setTextSize(22);
        bubble.setTextColor(0xFFFFFFFF);
        bubble.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bubble.setGravity(android.view.Gravity.CENTER);
        bubble.setElevation(70f);
        android.graphics.drawable.GradientDrawable bbg =
                new android.graphics.drawable.GradientDrawable();
        bbg.setColor(0xE63A3A3C); bbg.setCornerRadius(999f);
        bbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),0xE6FF9500);
        bubble.setBackground(bbg);
        bubble.setVisibility(android.view.View.GONE);
        windowView.addView(bubble, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        final Runnable restoreBubble = () -> {
            if(!bubbled[0]) return;
            bubbled[0]=false;
            lp.width=saved[0]; lp.height=saved[1]; lp.x=saved[2]; lp.y=saved[3];
            for(int i=0;i<windowView.getChildCount();i++){
                android.view.View c=windowView.getChildAt(i);
                if(c!=bubble){
                    Integer vis=childVis.get(c);
                    c.setVisibility(vis!=null?vis:android.view.View.VISIBLE);
                }
            }
            bubble.setVisibility(android.view.View.GONE);
            try{ wm.updateViewLayout(windowView,lp); }catch(Throwable ignored){}
            if(onBubble!=null) onBubble.accept(false);
        };
        bubble.setOnTouchListener(new android.view.View.OnTouchListener(){
            float sx,sy; int ox,oy; boolean dragged;
            public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                if(!bubbled[0]) return false;
                if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                    sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; dragged=false; return true;
                } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                    float dx=e.getRawX()-sx, dy=e.getRawY()-sy;
                    if(Math.abs(dx)>12*dm.density || Math.abs(dy)>12*dm.density) dragged=true;
                    if(dragged){
                        lp.x=Math.max(0,Math.min(dm.widthPixels-lp.width, ox+(int)dx));
                        lp.y=Math.max(0,Math.min(dm.heightPixels-lp.height, oy+(int)dy));
                        try{ wm.updateViewLayout(windowView,lp); }catch(Throwable ignored){}
                    }
                    return true;
                } else if(e.getAction()==android.view.MotionEvent.ACTION_UP
                        || e.getAction()==android.view.MotionEvent.ACTION_CANCEL){
                    if(!dragged && e.getAction()==android.view.MotionEvent.ACTION_UP)
                        restoreBubble.run();
                    return true;
                }
                return true;
            }});
        android.widget.TextView mn = trafficBtn(windowView,dm,"",
                0x99FF9500,0x99CC7700,24);
        mn.setOnClickListener(v -> {
            if(bubbled[0]) return;
            saved[0]=lp.width; saved[1]=lp.height; saved[2]=lp.x; saved[3]=lp.y;
            bubbled[0]=true;
            int bs=(int)(56*dm.density);
            lp.width=bs; lp.height=bs;
            // bubble docks at right corner; restore returns to saved place
            lp.x=Math.max(0, dm.widthPixels-bs-(int)(16*dm.density));
            lp.y=Math.max(0, dm.heightPixels-bs-(int)(90*dm.density));
            childVis.clear();
            for(int i=0;i<windowView.getChildCount();i++){
                android.view.View c=windowView.getChildAt(i);
                if(c!=bubble){
                    childVis.put(c,c.getVisibility());
                    c.setVisibility(android.view.View.GONE);
                }
            }
            bubble.setVisibility(android.view.View.VISIBLE);
            bubble.bringToFront();
            try{ wm.updateViewLayout(windowView,lp); }catch(Throwable ignored){}
            if(onBubble!=null) onBubble.accept(true);
        });
    }
    private void themeViewTree(android.view.View v){
        if(v==null) return;
        try{
            if(v instanceof android.widget.TextView){
                android.widget.TextView tv=(android.widget.TextView)v;
                String t=String.valueOf(tv.getText());
                if(t.equals("\u2715")){
                    tv.setTextColor(0xFFFFFFFF);
                    if(tv.getBackground() instanceof android.graphics.drawable.GradientDrawable){
                        android.graphics.drawable.GradientDrawable d=
                            (android.graphics.drawable.GradientDrawable)tv.getBackground();
                        d.setColor(panelCloseBg());
                        d.setStroke(Math.max(2,(int)(1.5f*getResources().getDisplayMetrics().density)),panelCloseStroke());
                    }
                } else if(tv==panelText || tv==thirdText){
                    tv.setTextColor(panelFg());
                }
            }
            if("cornerMask".equals(v.getTag())) v.invalidate();
            if(v instanceof android.view.ViewGroup){
                android.view.ViewGroup g=(android.view.ViewGroup)v;
                for(int i=0;i<g.getChildCount();i++) themeViewTree(g.getChildAt(i));
            }
        }catch(Throwable ignored){}
    }
    private void applyPanelTheme(){
        try{
            android.view.View[] roots={panelView,thirdView,cameraView,
                extraView[0],extraView[1],extraView[2]};
            for(android.view.View r: roots){
                if(r!=null && r.getBackground() instanceof android.graphics.drawable.GradientDrawable)
                    ((android.graphics.drawable.GradientDrawable)r.getBackground()).setColor(panelBg());
                themeViewTree(r);
            }
            if(browserView instanceof android.view.ViewGroup){
                android.view.ViewGroup wrap=(android.view.ViewGroup)browserView;
                if(wrap.getChildCount()>0){
                    android.view.View root=wrap.getChildAt(0);
                    if(root.getBackground() instanceof android.graphics.drawable.GradientDrawable)
                        ((android.graphics.drawable.GradientDrawable)root.getBackground()).setColor(panelBg());
                }
                themeViewTree(browserView);
            }
            if(panelImage!=null) panelImage.setBackgroundColor(panelBg());
            if(thirdImage!=null) thirdImage.setBackgroundColor(panelBg());
            if(panelGecko!=null) panelGecko.setBackgroundColor(panelBg());
            if(thirdGecko!=null) thirdGecko.setBackgroundColor(panelBg());
            if(browserGecko!=null) browserGecko.setBackgroundColor(panelBg());
            for(int i=0;i<3;i++)
                if(extraGecko[i]!=null)
                    extraGecko[i].setBackgroundColor(panelBg());
            if(browserRuntime!=null) browserRuntime.getSettings()
                .setPreferredColorScheme(org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM);
        }catch(Throwable ignored){}
    }
    public void onConfigurationChanged(android.content.res.Configuration newConfig){
        super.onConfigurationChanged(newConfig);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(this::applyPanelTheme);
    }

    private void ensureBrowserRuntime(){
        if(browserRuntime==null){
            org.mozilla.geckoview.GeckoRuntimeSettings rs=
                new org.mozilla.geckoview.GeckoRuntimeSettings.Builder()
                    .javaScriptEnabled(true)
                    .lowMemoryDetection(true)
                    .loginAutofillEnabled(true)
                    .preferredColorScheme(org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM).build();
            browserRuntime=org.mozilla.geckoview.GeckoRuntime.create(this, rs);
            installBrowserTextExtension();
            installAdBlockExtension();
            applyAdBlocking();
        }
    }
    private org.mozilla.geckoview.GeckoSession newPanelGeckoSession(final String panelName){
        ensureBrowserRuntime();
        org.mozilla.geckoview.GeckoSession sess=new org.mozilla.geckoview.GeckoSession();
        sess.setContentDelegate(new org.mozilla.geckoview.GeckoSession.ContentDelegate(){
            public void onTitleChange(org.mozilla.geckoview.GeckoSession s2,String t){
                if(t!=null && t.startsWith("RTX")){ handlePanelTextChunk(panelName,t); return; }
                panelLastTitle.put(panelName,t==null?"":t);
            }
        });
        sess.setNavigationDelegate(new org.mozilla.geckoview.GeckoSession.NavigationDelegate(){
            public void onLocationChange(org.mozilla.geckoview.GeckoSession s2,String u,
                java.util.List<org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission> perms,Boolean g){
                if(u!=null&&!u.isEmpty()&&!u.startsWith("about:")) panelLastUrl.put(panelName,u);
            }
        });
        sess.open(browserRuntime); sess.setActive(true);
        schedulePanelIdle();
        return sess;
    }
    /** Rounded corners on content surfaces too: parent clip does not
     *  clip Gecko/Video surfaces, so each content view clips itself. */
    private void applyRoundedClip(android.view.View v, float radiusDp){
        if(v==null) return;
        final float r=radiusDp*getResources().getDisplayMetrics().density;
        v.setOutlineProvider(new android.view.ViewOutlineProvider(){
            public void getOutline(android.view.View view, android.graphics.Outline o){
                o.setRoundRect(0,0,view.getWidth(),view.getHeight(),r); }});
        v.setClipToOutline(true);
        // Root cause of corner poke-out (10.43): Gecko creates/recreates
        // its inner SurfaceView asynchronously, often AFTER the one-shot
        // delayed re-clips ran, so the new surface never got a corner
        // radius and its square page corner showed outside the panel
        // curve. Fix permanently: clip on hierarchy change (surface
        // added), on every surfaceCreated/surfaceChanged (surface
        // recreated), and on layout/attach as before.
        clipSurfaceDescendants(v, radiusDp);
        if(v instanceof android.view.ViewGroup){
            ((android.view.ViewGroup)v).setOnHierarchyChangeListener(
                new android.view.ViewGroup.OnHierarchyChangeListener(){
                    public void onChildViewAdded(android.view.View parent,
                            android.view.View child){
                        clipSurfaceDescendants(v, radiusDp);
                    }
                    public void onChildViewRemoved(android.view.View parent,
                            android.view.View child){}
                });
        }
        v.addOnLayoutChangeListener((view,l,t,rt,b,ol,ot,ort,ob)->
            clipSurfaceDescendants(view, radiusDp));
        v.addOnAttachStateChangeListener(
            new android.view.View.OnAttachStateChangeListener(){
                public void onViewAttachedToWindow(android.view.View view){
                    clipSurfaceDescendants(view, radiusDp);
                    view.postDelayed(()->clipSurfaceDescendants(view, radiusDp), 500);
                    view.postDelayed(()->clipSurfaceDescendants(view, radiusDp), 1500);
                    view.postDelayed(()->clipSurfaceDescendants(view, radiusDp), 4000);
                }
                public void onViewDetachedFromWindow(android.view.View view){}
            });
        v.postDelayed(()->clipSurfaceDescendants(v, radiusDp), 300);
        v.postDelayed(()->clipSurfaceDescendants(v, radiusDp), 4000);
    }
    private void applySurfaceCorner(android.view.SurfaceView c, float radiusDp){
        // SurfaceControl.setCornerRadius does not exist on this device
        // (NoSuchMethodException, 10.45) and TextureView brought jitter
        // back (10.44), so corners are masked by CornerMaskView in the
        // panel root instead. Nothing to do per-surface.
    }
    private void clipSurfaceDescendants(android.view.View v, float radiusDp){
        if(v instanceof android.view.SurfaceView){
            android.view.SurfaceView sv=(android.view.SurfaceView)v;
            final float r=radiusDp
                *getResources().getDisplayMetrics().density;
            if(!Boolean.TRUE.equals(sv.getTag(0x7f0c0002))){
                sv.setTag(0x7f0c0002,Boolean.TRUE);
                sv.setOutlineProvider(new android.view.ViewOutlineProvider(){
                    public void getOutline(android.view.View view,
                            android.graphics.Outline o){
                        o.setRoundRect(0,0,view.getWidth(),
                            view.getHeight(),r); }});
                sv.setClipToOutline(true);
                // Recreated surface = new SurfaceControl with no radius:
                // re-apply the moment it is created/changes size.
                try{
                    sv.getHolder().addCallback(
                        new android.view.SurfaceHolder.Callback(){
                            public void surfaceCreated(
                                    android.view.SurfaceHolder h){
                                applySurfaceCorner(sv, radiusDp);
                            }
                            public void surfaceChanged(
                                    android.view.SurfaceHolder h,
                                    int f,int w,int ht){
                                applySurfaceCorner(sv, radiusDp);
                            }
                            public void surfaceDestroyed(
                                    android.view.SurfaceHolder h){}
                        });
                }catch(Throwable ignored){}
            }
            applySurfaceCorner(sv, radiusDp);
        }
        if(v instanceof android.view.ViewGroup){
            android.view.ViewGroup g=(android.view.ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)
                clipSurfaceDescendants(g.getChildAt(i), radiusDp);
        }
    }
    /** Very slim border + previous rounded corner (all panels 1-6):
     *  content inset only 4dp inside the 28dp rounded root, content
     *  itself clipped to 24dp so its corners follow the root curve
     *  and nothing pokes outside. */
    private android.widget.FrameLayout.LayoutParams panelContentLp(){
        android.widget.FrameLayout.LayoutParams lp=
            new android.widget.FrameLayout.LayoutParams(-1,-1);
        int inset=(int)(8.5f*getResources().getDisplayMetrics().density);
        lp.setMargins(inset,inset,inset,inset);
        return lp;
    }
    private org.mozilla.geckoview.GeckoView makePanelGecko(
            org.mozilla.geckoview.GeckoSession sess){
        org.mozilla.geckoview.GeckoView v=new org.mozilla.geckoview.GeckoView(this);
        // SurfaceView backend (120Hz direct composition). Corner
        // geometry: content inset 8.5dp inside the 28dp root puts
        // the square surface corner inside the outer curve
        // (8.5 >= 28*(1-1/sqrt2)=8.2), so no square corner pokes
        // out and no black corner triangle is painted. Border is
        // the slimmed 8.5dp ring (was 10dp in the version the user
        // screenshot-approved for refresh+corner).
        applyRoundedClip(v,19.5f);
        v.setBackgroundColor(panelBg());
        v.setSession(sess);
        v.setVisibility(android.view.View.GONE);
        return v;
    }
    private String normalizePanelUrl(String u){
        u=u==null?"":u.trim();
        if(!u.isEmpty() && !u.contains("://") && !u.startsWith("about:"))
            u="https://"+u;
        return u;
    }
    // Lower back/forward: website visits only, tap shows, auto-hide 5s
    // after tap (the user 2026-12-19). Never on text/image/video/PDF content:
    // setPanelWebVisible(false) hides immediately and web touch is the
    // only show trigger besides opening a website.
    private void showNavTemporarily(final android.view.View nav){
        if(nav==null) return;
        try{
            Object old=nav.getTag();
            if(old instanceof Runnable) nav.removeCallbacks((Runnable)old);
            nav.setVisibility(android.view.View.VISIBLE);
            Runnable hide=() -> nav.setVisibility(android.view.View.GONE);
            nav.setTag(hide);
            nav.postDelayed(hide,5000);
        }catch(Throwable ignored){}
    }
    private void hideNav(final android.view.View nav){
        if(nav==null) return;
        try{
            Object old=nav.getTag();
            if(old instanceof Runnable) nav.removeCallbacks((Runnable)old);
            nav.setVisibility(android.view.View.GONE);
        }catch(Throwable ignored){}
    }
    private void bindPanelNav(final android.view.View webView,
            final android.view.View nav){
        if(webView==null || nav==null) return;
        webView.setTag(nav);
        webView.setOnTouchListener((v,e)->{
            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN
                    && v.getVisibility()==android.view.View.VISIBLE)
                showNavTemporarily(nav);
            return false;
        });
    }
    private android.view.View addPanelNav(android.widget.FrameLayout root,
            final java.util.function.Supplier<org.mozilla.geckoview.GeckoSession> sup,
            final android.view.View webView){
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        final android.widget.LinearLayout nav=new android.widget.LinearLayout(this);
        nav.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        android.graphics.drawable.GradientDrawable nbg=new android.graphics.drawable.GradientDrawable();
        nbg.setColor(0xCC333333); nbg.setCornerRadius(999f); nav.setBackground(nbg);
        nav.setElevation(25f); // above resize grips, below close
        int nsz=(int)(44*dm.density);
        android.widget.TextView back=new android.widget.TextView(this);
        back.setText("\u2039"); back.setTextSize(26); back.setTextColor(0xFFFFFFFF);
        back.setGravity(android.view.Gravity.CENTER);
        back.setOnClickListener(v->{ showNavTemporarily(nav);
            try{ org.mozilla.geckoview.GeckoSession ss=sup.get();
            if(ss!=null) ss.goBack(); }catch(Throwable ignored){} });
        nav.addView(back,new android.widget.LinearLayout.LayoutParams(nsz,nsz));
        android.widget.TextView fwd=new android.widget.TextView(this);
        fwd.setText("\u203A"); fwd.setTextSize(26); fwd.setTextColor(0xFFFFFFFF);
        fwd.setGravity(android.view.Gravity.CENTER);
        fwd.setOnClickListener(v->{ showNavTemporarily(nav);
            try{ org.mozilla.geckoview.GeckoSession ss=sup.get();
            if(ss!=null) ss.goForward(); }catch(Throwable ignored){} });
        nav.addView(fwd,new android.widget.LinearLayout.LayoutParams(nsz,nsz));
        android.widget.FrameLayout.LayoutParams nlp=new android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        nlp.gravity=android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL;
        nlp.bottomMargin=(int)(12*dm.density);
        nav.setVisibility(android.view.View.GONE);
        root.addView(nav,nlp);
        webView.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(android.view.View v){}
            public void onViewDetachedFromWindow(android.view.View v){ hideNav(nav); }
        });
        bindPanelNav(webView, nav);
        return nav;
    }
    private void setPanelWebVisible(android.view.View webView, boolean vis){
        if(webView==null) return;
        webView.setVisibility(vis?android.view.View.VISIBLE:android.view.View.GONE);
        Object t=webView.getTag();
        if(t instanceof android.view.View){
            if(vis) showNavTemporarily((android.view.View)t);
            else hideNav((android.view.View)t);
        }
    }
    // Toggle browser overlay focusability (see wrap intercept in
    // showBrowserPanel): focusable only while interacting inside it.
    private void setBrowserFocusable(boolean focusable){
        try{
            if(browserLp==null || browserView==null) return;
            int nf = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            int want = focusable ? (browserLp.flags & ~nf) : (browserLp.flags | nf);
            if(want==browserLp.flags) return;
            browserLp.flags = want;
            ((android.view.WindowManager)getSystemService(WINDOW_SERVICE))
                .updateViewLayout(browserView, browserLp);
            android.util.Log.i("ReflexBrowser","focusable="+focusable);
        }catch(Throwable ignored){}
    }

    // Dynamic focus for Study Panel + Panel 3, mirroring browser panel:
    // NOT_FOCUSABLE by default (no focus steal / multi-window block),
    // touch inside clears it so keyboard + shell typing land in that
    // panel's GeckoView; outside touch restores it. Only one panel
    // holds input focus at a time.
    private void setAnyPanelFocusable(android.view.View view,
            android.view.WindowManager.LayoutParams lp, boolean focusable){
        try{
            if(view==null || lp==null) return;
            // 10.55 per-panel agents: each panel keeps its OWN focus
            // state; taking focus in one panel never releases another.
            // (Android IME/keyboard focus is still OS-single, but agent
            // typing is per-session JS and needs no keyboard focus.)
            int nf = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            int want = focusable ? (lp.flags & ~nf) : (lp.flags | nf);
            if(want==lp.flags) return;
            lp.flags = want;
            ((android.view.WindowManager)getSystemService(WINDOW_SERVICE))
                .updateViewLayout(view, lp);
            android.util.Log.i("ReflexPanelFocus","focusable="+focusable);
        }catch(Throwable ignored){}
    }
    /** Panel windows must request the display's current refresh rate:
     *  without it Android's frame-rate category caps overlays at the
     *  "normal" rate (60Hz here) while the display runs 120Hz, which
     *  reads as jitter. No battery saver involved. */
    private float currentRefreshRate(){
        try{
            android.hardware.display.DisplayManager dm=
                (android.hardware.display.DisplayManager)
                getSystemService(DISPLAY_SERVICE);
            android.view.Display d=dm.getDisplay(
                android.view.Display.DEFAULT_DISPLAY);
            if(d!=null) return d.getMode().getRefreshRate();
        }catch(Throwable ignored){}
        return 0f;
    }
    private void applyPanelRefresh(
            android.view.WindowManager.LayoutParams lp){
        try{
            float r=currentRefreshRate();
            if(r>0) lp.preferredRefreshRate=r;
        }catch(Throwable ignored){}
    }
    /** Panel root with browser-style dynamic focus. Chrome touches
     *  (corner grips, top drag/close strip, bottom nav) never toggle
     *  focus, so resize/drag/close keep working. */

    // TextureView corner clip (original browser-panel method) costs
    // frame rate when all six Gecko sessions composite at once.
    // Only the touched panel stays active; others keep their last
    // texture frame visible but stop compositing. A panel playing
    // media (browser song/video) is never deactivated.
    private volatile long lastPanelTouchMs = 0;
    private void activateOnlyPanel(
            org.mozilla.geckoview.GeckoSession keep){
        lastPanelTouchMs = System.currentTimeMillis();
        try{ if(keep!=null) keep.setActive(true); }
        catch(Throwable ignored){}
    }
    private void schedulePanelIdle(){}
    /** Paints panelBg over everything outside the content's rounded
     *  rect (frame ring + corner triangles), so a square Gecko
     *  SurfaceView page corner can never appear outside the panel
     *  curve, while SurfaceView composition stays 120Hz smooth.
     *  Slim stroke redrawn on the root curve. Static: redraws only
     *  on resize/theme, no per-frame cost. */
    class CornerMaskView extends android.view.View {
        CornerMaskView(android.content.Context ctx){ super(ctx);
            setTag("cornerMask"); setClickable(false); setFocusable(false); setElevation(40f);
        }
        protected void onDraw(android.graphics.Canvas canvas){
            float d=getResources().getDisplayMetrics().density;
            float inset=8.5f*d, r=19.5f*d;
            android.graphics.Path path=new android.graphics.Path();
            path.setFillType(android.graphics.Path.FillType.EVEN_ODD);
            // Only the slim ring between the 28dp outer curve and the
            // 24dp content curve. Painting the whole square outside
            // the content rect filled the corner triangles outside
            // the outer curve with panelBg (black square corners,
            // page never reaches the corner). Root clipToOutline
            // (FocusPanelLayout) clips the square SurfaceView corner
            // to the outer curve, so triangles stay transparent.
            path.addRoundRect(new android.graphics.RectF(
                0,0,getWidth(),getHeight()),28*d,28*d,
                android.graphics.Path.Direction.CW);
            path.addRoundRect(new android.graphics.RectF(
                inset,inset,getWidth()-inset,getHeight()-inset),r,r,
                android.graphics.Path.Direction.CW);
            android.graphics.Paint paint=new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
            paint.setColor(panelBg());
            canvas.drawPath(path,paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f,0.5f*d));
            paint.setColor(0xFFD8DCE6);
            float half=paint.getStrokeWidth()/2f;
            canvas.drawRoundRect(new android.graphics.RectF(
                half,half,getWidth()-half,getHeight()-half),
                28*d,28*d,paint);
        }
    }
    class FocusPanelLayout extends android.widget.FrameLayout {
        android.view.WindowManager.LayoutParams lpRef = null;
        java.util.function.Supplier<org.mozilla.geckoview.GeckoView> geckoRef = null;
        java.util.function.Supplier<android.view.View> navRef = null;
        FocusPanelLayout(android.content.Context ctx){ super(ctx);
            // HW outline clip to the 28dp rounded root. The old
            // dispatchDraw clipPath allocated a Path every frame and
            // forced an expensive anti-aliased path clip on all six
            // panels (median 19ms frames, 57% janky at 120Hz).
            final float r=28*getResources().getDisplayMetrics().density;
            setOutlineProvider(new android.view.ViewOutlineProvider(){
                public void getOutline(android.view.View view,
                        android.graphics.Outline o){
                    o.setRoundRect(0,0,view.getWidth(),view.getHeight(),r);
                }});
            addView(new CornerMaskView(ctx),
                new android.widget.FrameLayout.LayoutParams(-1,-1));
        }
        private boolean isChromeTouch(android.view.MotionEvent e){
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            float x=e.getX(), y=e.getY();
            int w=getWidth(), h=getHeight();
            if(w<=0||h<=0) return false;
            float g=52*dm.density;
            boolean corner=(x<g||x>w-g)&&(y<g||y>h-g);
            boolean top=y<50*dm.density;
            boolean nav=y>h-72*dm.density && Math.abs(x-w/2f)<80*dm.density;
            return corner||top||nav;
        }
        public boolean dispatchTouchEvent(android.view.MotionEvent e){
            try{
                if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                    if(navRef!=null) showNavTemporarily(navRef.get());
                    org.mozilla.geckoview.GeckoView gv =
                        geckoRef==null?null:geckoRef.get();
                    if(gv!=null && gv.getSession()!=null)
                        activateOnlyPanel(gv.getSession());
                }
                if(e.getAction()==android.view.MotionEvent.ACTION_OUTSIDE){
                    setAnyPanelFocusable(this, lpRef, false);
                    org.mozilla.geckoview.GeckoView g =
                        geckoRef==null?null:geckoRef.get();
                    if(g!=null) g.clearFocus();
                }
            }catch(Throwable ignored){}
            return super.dispatchTouchEvent(e);
        }
        public boolean onInterceptTouchEvent(android.view.MotionEvent e){
            try{
                if(e.getAction()==android.view.MotionEvent.ACTION_OUTSIDE){
                    setAnyPanelFocusable(this, lpRef, false);
                } else if(e.getAction()==android.view.MotionEvent.ACTION_DOWN
                        && isChromeTouch(e)){
                    // Top search bars sit in chrome strip: still take
                    // focus (no consume) so input tap raises keyboard.
                    setAnyPanelFocusable(this, lpRef, true);
                    return false;
                } else if(e.getAction()==android.view.MotionEvent.ACTION_DOWN
                        && lpRef!=null
                        && (lpRef.flags & android.view.WindowManager
                            .LayoutParams.FLAG_NOT_FOCUSABLE)!=0){
                    // Toggling focusability mid-touch cancels the tap
                    // before Gecko sees it: consume, take focus, then
                    // re-dispatch the same tap once focusable.
                    setAnyPanelFocusable(this, lpRef, true);
                    android.util.DisplayMetrics dm =
                        getResources().getDisplayMetrics();
                    if(e.getY() < 50*dm.density) return false;
                    final float tx=e.getX(), ty=e.getY();
                    postDelayed(() -> {
                        try{
                            org.mozilla.geckoview.GeckoView g =
                                geckoRef==null?null:geckoRef.get();
                            if(g!=null) g.requestFocus();
                            long now=android.os.SystemClock.uptimeMillis();
                            android.view.MotionEvent d=android.view.MotionEvent
                                .obtain(now,now,android.view.MotionEvent
                                    .ACTION_DOWN,tx,ty,0);
                            android.view.MotionEvent u=android.view.MotionEvent
                                .obtain(now,now+60,android.view.MotionEvent
                                    .ACTION_UP,tx,ty,0);
                            dispatchTouchEvent(d);
                            dispatchTouchEvent(u);
                            d.recycle(); u.recycle();
                            // No explicit showSoftInput: Gecko raises the
                            // keyboard only when an editable element is
                            // focused (search/input), not on any tap
                            // (the user 2026-12-20).
                        }catch(Throwable ignored){}
                    }, 180);
                    return true;
                }
            }catch(Throwable ignored){}
            return false;
        }
        public boolean onTouchEvent(android.view.MotionEvent e){
            return true; // consume intercepted first tap (re-dispatched)
        }
    }
    /** Four-corner resize for Study-like panels: grab any corner,
     *  opposite corner stays anchored. */
    private void addCornerResize(final android.widget.FrameLayout root,
            final android.view.WindowManager.LayoutParams lp,
            final android.view.WindowManager wm,
            final android.util.DisplayMetrics dm,
            final Runnable onResize){
        addCornerResize(root,lp,wm,dm,onResize,false);
    }
    private void addCornerResize(final android.widget.FrameLayout root,
            final android.view.WindowManager.LayoutParams lp,
            final android.view.WindowManager wm,
            final android.util.DisplayMetrics dm,
            final Runnable onResize, final boolean square){
        android.widget.TextView icon = new android.widget.TextView(this);
        icon.setText("\u2921"); icon.setTextSize(30);
        icon.setTextColor(0xFF555555);
        icon.setGravity(android.view.Gravity.CENTER);
        icon.setElevation(19f);
        int isz=(int)(76*dm.density);
        android.widget.FrameLayout.LayoutParams ilp =
            new android.widget.FrameLayout.LayoutParams(isz,isz);
        ilp.gravity = android.view.Gravity.BOTTOM|android.view.Gravity.END;
        root.addView(icon, ilp);
        final int[][] corners = {{-1,-1},{1,-1},{-1,1},{1,1}};
        for(final int[] c : corners){
            final int dirX=c[0], dirY=c[1];
            android.view.View grip = new android.view.View(this);
            grip.setElevation(20f); // above content/nav: every corner grabbable
            int gsz=(int)(44*dm.density); // corner-only, small so scroll near edges never grabs resize
            android.widget.FrameLayout.LayoutParams glp =
                new android.widget.FrameLayout.LayoutParams(gsz,gsz);
            glp.gravity = (dirY<0?android.view.Gravity.TOP:android.view.Gravity.BOTTOM)
                    | (dirX<0?android.view.Gravity.START:android.view.Gravity.END);
            if(dirX>0 && dirY<0) glp.topMargin=(int)(40*dm.density);
            root.addView(grip, glp);
            grip.setOnTouchListener(new android.view.View.OnTouchListener(){
                float sx,sy; int ox,oy,ow,oh; int mode; // 0 undecided 1 resize 2 scroll-ignore
                public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                    int act=e.getActionMasked();
                    if(act==android.view.MotionEvent.ACTION_DOWN){
                        sx=e.getRawX(); sy=e.getRawY(); mode=0;
                        ox=lp.x; oy=lp.y; ow=lp.width; oh=lp.height;
                        android.util.Log.i("ReflexResize","corner down "+dirX+","+dirY+" "+ow+"x"+oh+" at "+ox+","+oy);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_MOVE){
                        int dx=(int)(e.getRawX()-sx), dy=(int)(e.getRawY()-sy);
                        // Vertical-dominant drag starting in a corner grip
                        // is a scroll, not a resize (Panel 5 size changed
                        // while scrolling): ignore it, size stays fixed.
                        // Diagonal/horizontal drag resizes as before.
                        if(mode==0 && Math.max(Math.abs(dx),Math.abs(dy))>28)
                            mode = Math.abs(dx)>=Math.abs(dy)*0.5f ? 1 : 2;
                        if(mode==2) return true;
                        if(mode==0) return true;
                        int nw=Math.max(320, ow + dirX*dx);
                        int nh=Math.max(320, oh + dirY*dy);
                        if(square){
                            int ddx=dirX*dx, ddy=dirY*dy;
                            int delta=Math.abs(ddx)>=Math.abs(ddy)?ddx:ddy;
                            int side=Math.max(280, ow+delta); nw=side; nh=side;
                        }
                        lp.x = dirX<0 ? ox + (ow-nw) : ox;
                        lp.y = dirY<0 ? Math.max(0, oy + (oh-nh)) : oy;
                        lp.width=nw; lp.height=nh;
                        try{ wm.updateViewLayout(root,lp); }catch(Throwable ignored){}
                        if(onResize!=null) root.post(onResize);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_UP
                            ||act==android.view.MotionEvent.ACTION_CANCEL){
                        android.util.Log.i("ReflexResize","corner up "+dirX+","+dirY+" "+lp.width+"x"+lp.height+" at "+lp.x+","+lp.y);
                        return true;
                    } return true;
                }});
        }
        // Resize is corner-only (the user 2026-12-20): no edge/side grips.
    }
    /** Four-corner resize for the Browser panel, scale-transform only so
     *  GeckoView is never relaid out and playback never pauses. */
    private void addBrowserCornerResize(final android.widget.FrameLayout root,
            final android.widget.FrameLayout wrap,
            final android.view.WindowManager.LayoutParams lp,
            final android.view.WindowManager wm,
            final android.util.DisplayMetrics dm){
        android.widget.TextView icon=new android.widget.TextView(this);
        icon.setText("\u2921"); icon.setTextSize(30);
        icon.setTextColor(0xFF555555);
        icon.setGravity(android.view.Gravity.CENTER);
        icon.setElevation(19f);
        int isz=(int)(76*dm.density);
        android.widget.FrameLayout.LayoutParams ilp=
            new android.widget.FrameLayout.LayoutParams(isz,isz);
        ilp.gravity=android.view.Gravity.BOTTOM|android.view.Gravity.END;
        root.addView(icon,ilp);
        final int[][] corners = {{-1,-1},{1,-1},{-1,1},{1,1}};
        for(final int[] c : corners){
            final int dirX=c[0], dirY=c[1];
            android.view.View grip = new android.view.View(this);
            grip.setElevation(20f); // above content/nav: every corner grabbable
            int gsz=(int)(44*dm.density); // corner-only, small so scroll near edges never grabs resize
            android.widget.FrameLayout.LayoutParams glp =
                new android.widget.FrameLayout.LayoutParams(gsz,gsz);
            glp.gravity = (dirY<0?android.view.Gravity.TOP:android.view.Gravity.BOTTOM)
                    | (dirX<0?android.view.Gravity.START:android.view.Gravity.END);
            if(dirX>0 && dirY<0) glp.topMargin=(int)(40*dm.density);
            root.addView(grip, glp);
            grip.setOnTouchListener(new android.view.View.OnTouchListener(){
                float sx,sy; int ox,oy,ow,oh,nw,nh; int mode;
                private void applyScale(int wantLeft, int wantTop){
                    float scx=(float)nw/browserRootW, scy=(float)nh/browserRootH;
                    float px=dirX<0?browserRootW:0f;
                    float py=dirY<0?browserRootH:0f;
                    root.setPivotX(px); root.setPivotY(py);
                    root.setScaleX(scx); root.setScaleY(scy);
                    root.setTranslationX(wantLeft - px*(1f-scx));
                    root.setTranslationY(wantTop - py*(1f-scy));
                }
                public boolean onTouch(android.view.View v,android.view.MotionEvent e){
                    int act=e.getActionMasked();
                    if(act==android.view.MotionEvent.ACTION_DOWN){
                        sx=e.getRawX(); sy=e.getRawY(); mode=0;
                        ox=lp.x; oy=lp.y; ow=lp.width; oh=lp.height; nw=ow; nh=oh;
                        browserResizing=true; browserWasPlaying=browserPlaying;
                        browserGuardUntil=System.currentTimeMillis()+8000;
                        try{ if(browserSession!=null) browserSession.setActive(true); }catch(Throwable ignored){}
                        android.util.Log.i("ReflexBrowser","resize start corner "
                                +dirX+","+dirY+" "+ow+"x"+oh+" playing="+browserPlaying);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_MOVE){
                        int dx=(int)(e.getRawX()-sx), dy=(int)(e.getRawY()-sy);
                        if(mode==0 && Math.max(Math.abs(dx),Math.abs(dy))>28)
                            mode = Math.abs(dx)>=Math.abs(dy)*0.5f ? 1 : 2;
                        if(mode!=1) return true;
                        nw=Math.max(320,Math.min(dm.widthPixels, ow+dirX*dx));
                        nh=Math.max(320,Math.min(dm.heightPixels, oh+dirY*dy));
                        applyScale(dirX<0?ow-nw:0, dirY<0?oh-nh:0);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_UP
                            ||act==android.view.MotionEvent.ACTION_CANCEL){
                        lp.x = dirX<0 ? ox+(ow-nw) : ox;
                        lp.y = dirY<0 ? Math.max(0, oy+(oh-nh)) : oy;
                        lp.width=nw; lp.height=nh;
                        applyBrowserScale();
                        try{ wm.updateViewLayout(wrap,lp); }catch(Throwable ignored){}
                        // drag was scale-only; now render at real size
                        try{ if(browserSession!=null) browserSession.setActive(true); }catch(Throwable ignored){}
                        browserResizing=false;
                        browserGuardUntil=System.currentTimeMillis()+8000;
                        android.util.Log.i("ReflexBrowser","resize applied scale-only corner "
                                +dirX+","+dirY+" "+nw+"x"+nh
                                +" wasPlaying="+browserWasPlaying+" playing="+browserPlaying);
                        if(browserWasPlaying) browserResumeWatchdog(20);
                        return true;
                    } return true;
                }});
        }
    }
    // ---- Front camera panel: live preview, digital zoom, pinch/pan ----
    static volatile boolean cameraPanelOn = false;
    static volatile float cameraZoomUi = 1f;
    private android.view.View cameraView = null;
    private android.view.TextureView cameraTexture = null;
    private android.view.WindowManager.LayoutParams cameraLp = null;
    private android.hardware.camera2.CameraDevice cameraDevice = null;
    private android.hardware.camera2.CameraCaptureSession cameraSession = null;
    private android.hardware.camera2.CaptureRequest.Builder cameraReq = null;
    private android.graphics.Rect cameraActive = null;
    private volatile int cameraSensorOrientation = 270;
    private volatile int cameraAppliedRotation = -1;
    /** Upright mirrored selfie preview for current display rotation.
     *  Front-camera display orientation formula:
     *  result = (360 - ((sensorOrientation + displayDegrees) % 360)) % 360.
     *  View scaleX=-1 mirrors, which flips apparent rotation sign, so the
     *  texture matrix rotates by -result. Re-applied on rotation change. */
    void applyCameraOrientation(){
        cameraUiHandler.post(() -> {
            try{
                if(cameraTexture==null) return;
                int rot = android.view.Surface.ROTATION_0;
                try{
                    android.view.WindowManager wm =
                        (android.view.WindowManager)getSystemService(WINDOW_SERVICE);
                    rot = wm.getDefaultDisplay().getRotation();
                }catch(Throwable ignored){}
                int displayDegrees = rot==android.view.Surface.ROTATION_90 ? 90
                        : rot==android.view.Surface.ROTATION_180 ? 180
                        : rot==android.view.Surface.ROTATION_270 ? 270 : 0;
                int result = (360 - ((cameraSensorOrientation + displayDegrees) % 360)) % 360;
                int w = cameraTexture.getWidth(), h = cameraTexture.getHeight();
                if(w<=0 || h<=0){ cameraTexture.post(this::applyCameraOrientation); return; }
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.setRotate(-result, w/2f, h/2f);
                cameraTexture.setTransform(m);
                if(cameraAppliedRotation != result){
                    cameraAppliedRotation = result;
                    android.util.Log.i("ReflexCamera","orientation sensor="
                            +cameraSensorOrientation+" display="+displayDegrees
                            +" result="+result);
                }
            }catch(Throwable t){ android.util.Log.e("ReflexCamera","orientation",t); }
        });
    }
    private volatile float cameraZoom = 1f, cameraZoomTarget = 1f;
    private volatile float cameraPanX = 0f, cameraPanY = 0f;
    private final android.os.Handler cameraUiHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    // Camera work on its own thread: main-looper stalls (Gecko/panels)
    // must not freeze the preview or its repeating request.
    private final android.os.Handler cameraHandler = makeCameraHandler();
    private static android.os.Handler makeCameraHandler(){
        android.os.HandlerThread t = new android.os.HandlerThread("reflex-camera");
        t.start();
        return new android.os.Handler(t.getLooper());
    }
    private volatile long cameraLastFrameAt = 0;
    private volatile long cameraOpenedAt = 0;
    private volatile int cameraRecoveries = 0;
    private boolean cameraZoomTickRunning = false;
    private final Runnable cameraZoomTick = new Runnable(){
        public void run(){
            float d = cameraZoomTarget - cameraZoom;
            if (Math.abs(d) > 0.004f){
                cameraZoom += d * 0.35f;
                applyCameraCrop();
                cameraHandler.postDelayed(this, 16);
            } else {
                cameraZoom = cameraZoomTarget; applyCameraCrop();
                cameraZoomTickRunning = false;
            }
            cameraZoomUi = cameraZoom;
        }};
    private void startCameraZoomTick(){
        cameraHandler.post(() -> {
            if(!cameraZoomTickRunning){
                cameraZoomTickRunning = true;
                cameraHandler.post(cameraZoomTick);
            }
        });
    }
    // Frame watchdog: if frames stop while panel is on, first re-issue
    // the repeating request, then reopen the camera automatically.
    private final Runnable cameraWatchdog = new Runnable(){
        public void run(){
            try{
                if(cameraPanelOn){
                    updateForegroundType(true);
                    applyCameraOrientation();
                    long now = System.currentTimeMillis();
                    long sinceFrame = cameraLastFrameAt==0 ? 0 : now-cameraLastFrameAt;
                    long sinceOpen = cameraOpenedAt==0 ? 0 : now-cameraOpenedAt;
                    if(sinceFrame>6000 && sinceOpen>6000){
                        cameraRecoveries++;
                        android.util.Log.w("ReflexCamera","watchdog reopen #"
                                +cameraRecoveries+" sinceFrame="+sinceFrame);
                        closeCameraDevice();
                        cameraLastFrameAt = now;
                        openFrontCamera();
                    } else if(sinceFrame>3000 && sinceOpen>3000){
                        android.util.Log.w("ReflexCamera","watchdog reissue sinceFrame="+sinceFrame);
                        applyCameraCrop(true);
                    }
                    cameraHandler.postDelayed(this, 2000);
                }
            }catch(Throwable t){ android.util.Log.e("ReflexCamera","watchdog",t); }
        }};
    private void closeCameraDevice(){
        try{ if(cameraSession!=null){cameraSession.close(); cameraSession=null;} }catch(Throwable ignored){}
        try{ if(cameraDevice!=null){cameraDevice.close(); cameraDevice=null;} }catch(Throwable ignored){}
        cameraReq = null;
    }
    void setCameraPanelOn(boolean on){ if(on) showCameraPanel(cameraZoomTarget); else hideCameraPanel(); }
    void hideCameraPanel(){
        cameraPanelOn = false;
        updateForegroundType(false);
        cameraHandler.removeCallbacks(cameraWatchdog);
        cameraHandler.post(this::closeCameraDevice);
        cameraUiHandler.post(() -> {
            try{ if(cameraView!=null) cameraView.setVisibility(android.view.View.GONE); }catch(Throwable ignored){}
        });
    }
    private android.graphics.Rect cameraLastCrop = null;
    private void applyCameraCrop(){ applyCameraCrop(false); }
    private void applyCameraCrop(boolean force){
        try{
            if(cameraReq==null || cameraSession==null || cameraActive==null) return;
            float z = Math.max(1f, Math.min(6f, cameraZoom));
            // Square crop for the circular panel: no aspect stretch.
            int side = (int)(Math.min(cameraActive.width(),cameraActive.height())/z);
            int w = side, h = side;
            int cx = cameraActive.centerX() + (int)(cameraPanX*(cameraActive.width()-w)/2f);
            int cy = cameraActive.centerY() + (int)(cameraPanY*(cameraActive.height()-h)/2f);
            int l = Math.max(cameraActive.left, Math.min(cameraActive.right-w, cx-w/2));
            int t = Math.max(cameraActive.top, Math.min(cameraActive.bottom-h, cy-h/2));
            android.graphics.Rect crop = new android.graphics.Rect(l,t,l+w,t+h);
            if(!force && cameraLastCrop!=null
                    && Math.abs(crop.left-cameraLastCrop.left)<2
                    && Math.abs(crop.top-cameraLastCrop.top)<2
                    && Math.abs(crop.width()-cameraLastCrop.width())<2) return;
            cameraLastCrop = crop;
            cameraReq.set(android.hardware.camera2.CaptureRequest.SCALER_CROP_REGION, crop);
            cameraReq.set(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE,
                    android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            cameraSession.setRepeatingRequest(cameraReq.build(), null, cameraHandler);
        }catch(Throwable t){ android.util.Log.e("ReflexCamera","crop failed",t); }
    }
    private void openFrontCamera(){
        if(cameraDevice!=null) return;
        cameraOpenedAt = System.currentTimeMillis();
        try{
            if(checkSelfPermission(android.Manifest.permission.CAMERA)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED){
                android.util.Log.e("ReflexCamera","camera permission not granted");
                return;
            }
            android.hardware.camera2.CameraManager cm =
                (android.hardware.camera2.CameraManager)getSystemService(CAMERA_SERVICE);
            String frontId = null;
            for(String id : cm.getCameraIdList()){
                android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer facing = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                if(facing!=null && facing==android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT){
                    frontId = id;
                    cameraActive = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                    Integer so = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION);
                    if(so!=null) cameraSensorOrientation = so;
                    break;
                }
            }
            if(frontId==null){ android.util.Log.e("ReflexCamera","no front camera"); return; }
            cm.openCamera(frontId, new android.hardware.camera2.CameraDevice.StateCallback(){
                public void onOpened(android.hardware.camera2.CameraDevice dev){
                    cameraDevice = dev;
                    try{
                        android.view.Surface surf = new android.view.Surface(cameraTexture.getSurfaceTexture());
                        cameraReq = dev.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_PREVIEW);
                        cameraReq.addTarget(surf);
                        dev.createCaptureSession(java.util.Collections.singletonList(surf),
                            new android.hardware.camera2.CameraCaptureSession.StateCallback(){
                                public void onConfigured(android.hardware.camera2.CameraCaptureSession ses){
                                    cameraSession = ses; cameraLastCrop=null;
                                    cameraLastFrameAt = System.currentTimeMillis();
                                    applyCameraCrop(true);
                                    android.util.Log.i("ReflexCamera","front camera preview on zoom="+cameraZoom);
                                }
                                public void onConfigureFailed(android.hardware.camera2.CameraCaptureSession ses){
                                    android.util.Log.e("ReflexCamera","session configure failed");
                                }}, cameraHandler);
                    }catch(Throwable t){ android.util.Log.e("ReflexCamera","session failed",t); }
                }
                public void onDisconnected(android.hardware.camera2.CameraDevice dev){
                    android.util.Log.w("ReflexCamera","disconnected");
                    if(cameraDevice==dev){ cameraDevice=null; cameraSession=null; cameraReq=null; }
                    try{ dev.close(); }catch(Throwable ignored){}
                    if(cameraPanelOn) cameraHandler.postDelayed(() -> openFrontCamera(), 800);
                }
                public void onError(android.hardware.camera2.CameraDevice dev,int e){
                    android.util.Log.e("ReflexCamera","camera error "+e);
                    if(cameraDevice==dev){ cameraDevice=null; cameraSession=null; cameraReq=null; }
                    try{ dev.close(); }catch(Throwable ignored){}
                    if(cameraPanelOn) cameraHandler.postDelayed(() -> openFrontCamera(), 1200);
                }
            }, cameraHandler);
        }catch(Throwable t){ android.util.Log.e("ReflexCamera","open failed",t); }
    }
    JSONObject showCameraPanel(float zoom){
        cameraZoomTarget = Math.max(1f, Math.min(6f, zoom));
        updateForegroundType(true);
        cameraUiHandler.post(() -> {
            try{
                android.view.WindowManager wm = (android.view.WindowManager)getSystemService(WINDOW_SERVICE);
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                if(cameraView==null){
                    // Circular (গোল) camera panel, thin flat border.
                    android.widget.FrameLayout root = new android.widget.FrameLayout(this);
                    android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                    bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                    bg.setColor(panelBg());
                    root.setBackground(bg);
                    root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setOval(0,0,v.getWidth(),v.getHeight()); }});
                    root.setClipToOutline(true);
                    int inset=(int)(2*dm.density);
                    root.setPadding(inset,inset,inset,inset);
                    cameraTexture = new android.view.TextureView(this);
                    cameraTexture.setScaleX(-1f); // mirror like selfie preview
                    cameraTexture.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setOval(0,0,v.getWidth(),v.getHeight()); }});
                    cameraTexture.setClipToOutline(true);
                    root.addView(cameraTexture, new android.widget.FrameLayout.LayoutParams(-1,-1));
                    // pinch/spread zoom + one-finger pan on the preview itself
                    final android.view.ScaleGestureDetector sgd = new android.view.ScaleGestureDetector(this,
                        new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener(){
                            public boolean onScale(android.view.ScaleGestureDetector d){
                                cameraZoomTarget = Math.max(1f, Math.min(6f,
                                        cameraZoomTarget*d.getScaleFactor()));
                                startCameraZoomTick();
                                return true; }});
                    cameraTexture.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float lx,ly;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            sgd.onTouchEvent(e);
                            if(e.getPointerCount()==1){
                                if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){ lx=e.getX(); ly=e.getY(); }
                                else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE && cameraZoomTarget>1.05f){
                                    cameraPanX = Math.max(-1f, Math.min(1f,
                                            cameraPanX - (e.getX()-lx)/Math.max(1f,v.getWidth())*2f));
                                    cameraPanY = Math.max(-1f, Math.min(1f,
                                            cameraPanY - (e.getY()-ly)/Math.max(1f,v.getHeight())*2f));
                                    lx=e.getX(); ly=e.getY();
                                    cameraHandler.post(() -> applyCameraCrop());
                                }
                            }
                            return true; }});
                    cameraTexture.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener(){
                        public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st,int w,int h){
                            st.setDefaultBufferSize(960,960);
                            cameraLastFrameAt = System.currentTimeMillis();
                            applyCameraOrientation();
                            cameraHandler.post(() -> openFrontCamera()); }
                        public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st,int w,int h){
                            applyCameraOrientation(); }
                        public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st){
                            cameraHandler.post(() -> closeCameraDevice());
                            return true; }
                        public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st){
                            cameraLastFrameAt = System.currentTimeMillis(); }
                    });
                    int camSide = (int)(Math.min(dm.widthPixels,dm.heightPixels)*0.30);
                    final android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            camSide, camSide,
                            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                            android.graphics.PixelFormat.TRANSLUCENT);
                    lp.gravity = android.view.Gravity.TOP|android.view.Gravity.START;
                    lp.x = (int)(dm.widthPixels*0.35); lp.y = (int)(dm.heightPixels*0.30);
                    android.view.View handle = new android.view.View(this);
                    android.graphics.drawable.GradientDrawable hb = new android.graphics.drawable.GradientDrawable();
                    hb.setColor(0x99D8DCE6); hb.setCornerRadius(999f); handle.setBackground(hb);
                    android.widget.FrameLayout.LayoutParams hlp =
                        new android.widget.FrameLayout.LayoutParams((int)(44*dm.density),(int)(4*dm.density));
                    hlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    hlp.topMargin = (int)(20*dm.density);
                    root.addView(handle, hlp);
                    android.view.View dragArea = new android.view.View(this);
                    android.widget.FrameLayout.LayoutParams dlp =
                        new android.widget.FrameLayout.LayoutParams((int)(180*dm.density),(int)(44*dm.density));
                    dlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    root.addView(dragArea, dlp);
                    dragArea.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float sx,sy; int ox,oy;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; return true;
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                                lp.x=ox+(int)(e.getRawX()-sx);
                                lp.y=Math.max(0,oy+(int)(e.getRawY()-sy));
                                wm.updateViewLayout(root,lp); return true;
                            } return true; }});
                    addCornerResize(root, lp, wm, dm, null, true);
                    android.widget.TextView cx = new android.widget.TextView(this);
                    cx.setText(""); cx.setTextSize(10); cx.setTextColor(0xFFFFFFFF); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(60f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f); cx.setBackground(cbg);
                    int csz=(int)(13*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(34*dm.density); clp.rightMargin=(int)(34*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> hideCameraPanel());
                    addMinimizeButton(root, root, dm, 0, lp, wm, b -> {}); 
                    addGlowBorder(root, 9999f, true);
                    cameraView = root; cameraLp = lp;
                    applyPanelRefresh(lp); wm.addView(root, lp);
                }
                cameraView.setVisibility(android.view.View.VISIBLE);
                cameraPanelOn = true;
                if(cameraTexture.isAvailable() && cameraDevice==null)
                    cameraHandler.post(() -> openFrontCamera());
                cameraHandler.removeCallbacks(cameraWatchdog);
                cameraHandler.postDelayed(cameraWatchdog, 2000);
                applyCameraOrientation();
                startCameraZoomTick();
            }catch(Throwable t){ android.util.Log.e("ReflexCamera","panel failed",t); }
        });
        JSONObject o = new JSONObject();
        try{ o.put("ok",true); o.put("camera","shown"); o.put("zoom",cameraZoomTarget); }catch(Throwable ignored){}
        return o;
    }
    JSONObject cameraControl(JSONObject req) throws Exception {
        boolean on = req.optBoolean("on", true);
        if(!on){ hideCameraPanel(); JSONObject o=new JSONObject(); o.put("ok",true); o.put("camera","off"); return o; }
        if(req.has("pan_x")) cameraPanX = Math.max(-1f,Math.min(1f,(float)req.optDouble("pan_x",0)));
        if(req.has("pan_y")) cameraPanY = Math.max(-1f,Math.min(1f,(float)req.optDouble("pan_y",0)));
        float z = req.has("zoom") ? (float)req.optDouble("zoom",1)
                : (req.has("zoom_delta") ? cameraZoomTarget*(float)req.optDouble("zoom_delta",1)
                                          : cameraZoomTarget);
        return showCameraPanel(z);
    }
    // ---- Third panel: middle, Study-like (text / image / local video) ----
    private android.view.View thirdView = null;
    private android.widget.TextView thirdText = null;
    private android.widget.ScrollView thirdScroll = null;
    private android.widget.ImageView thirdImage = null;
    private android.widget.VideoView thirdVideo = null;
    private android.webkit.WebView thirdWeb = null;
    private org.mozilla.geckoview.GeckoView thirdGecko = null;
    private org.mozilla.geckoview.GeckoSession thirdGeckoSession = null;
    private android.webkit.WebView makePanelWebView(){
        android.webkit.WebView w = new android.webkit.WebView(this);
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setMediaPlaybackRequiresUserGesture(false);
        w.getSettings().setUseWideViewPort(true);
        w.getSettings().setLoadWithOverviewMode(true);
        w.setWebViewClient(new android.webkit.WebViewClient());
        w.setWebChromeClient(new android.webkit.WebChromeClient());
        w.setVisibility(android.view.View.GONE);
        return w;
    }
    private android.view.WindowManager.LayoutParams thirdLp = null;
    private final android.graphics.Matrix thirdImgMatrix = new android.graphics.Matrix();
    private int thirdBmpW=0, thirdBmpH=0;
    private float thirdImgZoom=1f, thirdImgZoomTarget=1f, thirdImgPanFrac=0.5f;
    private boolean thirdZoomTickRunning=false;
    private void applyThirdImageMatrix(){
        try{
            if(thirdImage==null||thirdBmpW<=0||thirdBmpH<=0) return;
            int vw=thirdImage.getWidth(), vh=thirdImage.getHeight();
            if(vw<=0||vh<=0) return;
            float fit=Math.min((float)vw/thirdBmpW,(float)vh/thirdBmpH);
            float sc=fit*Math.max(1f,Math.min(6f,thirdImgZoom));
            float imgW=thirdBmpW*sc, imgH=thirdBmpH*sc;
            float tx=(vw-imgW)/2f;
            float ty=imgH<=vh ? (vh-imgH)/2f
                    : Math.max(0f,Math.min(1f,thirdImgPanFrac))*(vh-imgH);
            thirdImgMatrix.reset(); thirdImgMatrix.setScale(sc,sc);
            thirdImgMatrix.postTranslate(tx,ty);
            thirdImage.setImageMatrix(thirdImgMatrix);
        }catch(Throwable ignored){}
    }
    private final Runnable thirdZoomTick = new Runnable(){
        public void run(){
            float d=thirdImgZoomTarget-thirdImgZoom;
            if(Math.abs(d)>0.002f){
                thirdImgZoom += d*0.35f;
                applyThirdImageMatrix();
                panelHandler.postDelayed(this,16);
            } else {
                thirdImgZoom=thirdImgZoomTarget;
                applyThirdImageMatrix();
                thirdZoomTickRunning=false;
            }
        }};
    private void startThirdZoomTick(){
        if(!thirdZoomTickRunning){
            thirdZoomTickRunning=true;
            panelHandler.post(thirdZoomTick);
        }
    }
    void hideThirdPanel(){
        thirdPanelOn = false;
        setAnyPanelFocusable(thirdView, thirdLp, false);
        try{ if(thirdVideo!=null) thirdVideo.pause(); }catch(Throwable ignored){}
        pauseGeckoMedia(thirdGeckoSession);
        try{ if(thirdView!=null) thirdView.setVisibility(android.view.View.GONE); }catch(Throwable ignored){}
    }
    void setThirdPanelOn(boolean on){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                if(on){
                    if(thirdView!=null){
                        thirdView.setVisibility(android.view.View.VISIBLE);
                        thirdPanelOn = true;
                        try{ if(thirdGeckoSession!=null)
                            thirdGeckoSession.setActive(true); }
                        catch(Throwable ignored){}
                    } else {
                        JSONObject req = new JSONObject();
                        req.put("text", "Panel 3\n\nএখানে question / PDF / ছবি / video দেখানো হবে।");
                        showThirdPanel(req);
                    }
                } else hideThirdPanel();
            }catch(Throwable ignored){}
        });
    }
    private JSONObject showThirdPanel(JSONObject req) throws Exception {
        final String text = req.optString("text", "");
        final String imgB64 = req.optString("image_base64", "");
        final String videoPath = req.optString("video_path", "");
        final String url = !req.optString("url", "").isEmpty() ? req.optString("url", "") : req.optString("video_url", "");
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                if(thirdView==null){
                    final float cornerR = 28*dm.density;
                    FocusPanelLayout root = new FocusPanelLayout(this);
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(panelBg()); bg.setCornerRadius(cornerR);
                    bg.setStroke(Math.max(1,(int)(0.5f*dm.density)), 0xFFD8DCE6);
                    root.setBackground(bg);
                    root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                        }});
                    // no root clipToOutline: it would clip CornerMaskView corners too
                    android.widget.ScrollView sv = new android.widget.ScrollView(this);
                    thirdScroll = sv;
                    applyRoundedClip(sv,19.5f);
                    thirdText = new android.widget.TextView(this);
                    thirdText.setTextColor(panelFg()); thirdText.setTextSize(15);
                    int pad = (int)(18*dm.density);
                    thirdText.setPadding(pad,pad,pad,pad*2);
                    sv.addView(thirdText);
                    root.addView(sv, panelContentLp());
                    thirdImage = new android.widget.ImageView(this);
                    thirdImage.setScaleType(android.widget.ImageView.ScaleType.MATRIX);
                    applyRoundedClip(thirdImage,19.5f);
                    thirdImage.setBackgroundColor(panelBg());
                    thirdImage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or2,ob) -> {
                        if(thirdImage.getVisibility()==android.view.View.VISIBLE)
                            applyThirdImageMatrix();
                    });
                    final android.view.ScaleGestureDetector tsgd =
                        new android.view.ScaleGestureDetector(this,
                        new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener(){
                            public boolean onScale(android.view.ScaleGestureDetector d){
                                thirdImgZoomTarget=Math.max(1f,Math.min(6f,
                                        thirdImgZoomTarget*d.getScaleFactor()));
                                startThirdZoomTick();
                                return true;
                            }});
                    try{ tsgd.setQuickScaleEnabled(false); }catch(Throwable ignored){}
                    thirdImage.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float ly; boolean dragging=false;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            tsgd.onTouchEvent(e);
                            if(e.getPointerCount()==1){
                                if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                    ly=e.getY(); dragging=true;
                                } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE && dragging){
                                    float dy=e.getY()-ly; ly=e.getY();
                                    int vw=v.getWidth(), vh=v.getHeight();
                                    if(thirdBmpW>0 && vw>0 && vh>0){
                                        float fit=Math.min((float)vw/thirdBmpW,(float)vh/thirdBmpH);
                                        float imgH=thirdBmpH*fit*thirdImgZoom;
                                        if(imgH>vh){
                                            thirdImgPanFrac=Math.max(0f,Math.min(1f,
                                                    thirdImgPanFrac+dy/(vh-imgH)));
                                            applyThirdImageMatrix();
                                        }
                                    }
                                } else if(e.getAction()==android.view.MotionEvent.ACTION_UP){
                                    dragging=false;
                                }
                            }
                            return true;
                        }});
                    thirdImage.setVisibility(android.view.View.GONE);
                    root.addView(thirdImage, panelContentLp());
                    thirdVideo = new android.widget.VideoView(this);
                    applyRoundedClip(thirdVideo,19.5f);
                    thirdVideo.setVisibility(android.view.View.GONE);
                    root.addView(thirdVideo, panelContentLp());
                    thirdGeckoSession = newPanelGeckoSession("middle");
                    thirdGecko = makePanelGecko(thirdGeckoSession);
                    root.addView(thirdGecko, panelContentLp());
                    final android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            (int)(dm.widthPixels*0.30), (int)(dm.heightPixels*0.80),
                            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                |android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                |android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                            android.graphics.PixelFormat.TRANSLUCENT);
                    lp.softInputMode=android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
                    lp.gravity = android.view.Gravity.TOP|android.view.Gravity.START;
                    lp.x = (int)(dm.widthPixels*0.36); lp.y = 120;
                    android.view.View handle = new android.view.View(this);
                    android.graphics.drawable.GradientDrawable hb =
                            new android.graphics.drawable.GradientDrawable();
                    hb.setColor(0x99D8DCE6); hb.setCornerRadius(999f);
                    handle.setBackground(hb);
                    android.widget.FrameLayout.LayoutParams hlp =
                        new android.widget.FrameLayout.LayoutParams(
                            (int)(44*dm.density),(int)(4*dm.density));
                    hlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    hlp.topMargin = (int)(8*dm.density);
                    root.addView(handle, hlp);
                    android.view.View dragArea = new android.view.View(this);
                    android.widget.FrameLayout.LayoutParams dlp =
                        new android.widget.FrameLayout.LayoutParams(
                            (int)(180*dm.density),(int)(36*dm.density));
                    dlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    root.addView(dragArea, dlp);
                    dragArea.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float sx,sy; int ox,oy;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; return true;
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                                lp.x=ox+(int)(e.getRawX()-sx);
                                lp.y=Math.max(0,oy+(int)(e.getRawY()-sy));
                                wm.updateViewLayout(root,lp); return true;
                            } return true;
                        }});
                    addCornerResize(root, lp, wm, dm, null);
                    android.widget.TextView cx = new android.widget.TextView(this);
                    cx.setText(""); cx.setTextSize(10); cx.setTextColor(0xFFFFFFFF); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(60f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg =
                            new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f);
                    cx.setBackground(cbg);
                    int csz=(int)(13*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> hideThirdPanel());
                    addPanelNumber(root, dm, 3); addMinimizeButton(root, root, dm, 3, lp, wm, b -> { try{ if(thirdGeckoSession!=null) thirdGeckoSession.setActive(!b); }catch(Throwable ignored){} });
                    thirdNav=addPanelNav(root, () -> thirdGeckoSession, thirdGecko);
                    addGlowBorder(root, cornerR, false);
                    root.lpRef = lp;
                    root.geckoRef = () -> thirdGecko;
                    root.navRef = () -> thirdNav;
                    thirdView = root; thirdLp = lp;
                    applyPanelRefresh(lp); wm.addView(root, lp);
                }
                thirdView.setVisibility(android.view.View.VISIBLE);
                thirdPanelOn = true;
                if(!url.isEmpty()){
                    if(thirdScroll!=null) thirdScroll.setVisibility(android.view.View.GONE);
                    thirdText.setText("");
                    thirdImage.setVisibility(android.view.View.GONE);
                    try{ thirdVideo.stopPlayback(); }catch(Throwable ignored){}
                    thirdVideo.setVisibility(android.view.View.GONE);
                    if(thirdGecko==null){ thirdGeckoSession=newPanelGeckoSession("middle");
                        thirdGecko=makePanelGecko(thirdGeckoSession);
                        ((android.widget.FrameLayout)thirdView).addView(thirdGecko,3,
                            panelContentLp());
                        bindPanelNav(thirdGecko, thirdNav); }
                    setPanelWebVisible(thirdGecko,true);
                    thirdGeckoSession.setActive(true);
                    thirdGeckoSession.loadUri(normalizePanelUrl(url));
                } else if(!videoPath.isEmpty()){
                    if(thirdGecko!=null){setPanelWebVisible(thirdGecko,false);}
                    if(thirdScroll!=null) thirdScroll.setVisibility(android.view.View.GONE);
                    thirdText.setText("");
                    thirdImage.setVisibility(android.view.View.GONE);
                    thirdVideo.setVisibility(android.view.View.VISIBLE);
                    thirdVideo.setVideoPath(videoPath);
                    thirdVideo.setOnPreparedListener(mp -> { mp.setLooping(true); thirdVideo.start(); });
                } else if(!imgB64.isEmpty()){
                    if(thirdGecko!=null){setPanelWebVisible(thirdGecko,false);}
                    if(thirdScroll!=null) thirdScroll.setVisibility(android.view.View.GONE);
                    thirdText.setText("");
                    try{ thirdVideo.stopPlayback(); }catch(Throwable ignored){}
                    thirdVideo.setVisibility(android.view.View.GONE);
                    byte[] ib = android.util.Base64.decode(imgB64, android.util.Base64.DEFAULT);
                    android.graphics.Bitmap bmp =
                        android.graphics.BitmapFactory.decodeByteArray(ib,0,ib.length);
                    thirdBmpW=bmp.getWidth(); thirdBmpH=bmp.getHeight();
                    thirdImgZoom=1f; thirdImgZoomTarget=1f; thirdImgPanFrac=0.5f;
                    thirdImage.setImageBitmap(bmp);
                    thirdImage.post(this::applyThirdImageMatrix);
                    thirdImage.setVisibility(android.view.View.VISIBLE);
                } else {
                    if(thirdGecko!=null){setPanelWebVisible(thirdGecko,false);}
                    try{ thirdVideo.stopPlayback(); }catch(Throwable ignored){}
                    thirdVideo.setVisibility(android.view.View.GONE);
                    thirdImage.setVisibility(android.view.View.GONE);
                    thirdImage.setImageBitmap(null);
                    if(thirdScroll!=null) thirdScroll.setVisibility(android.view.View.VISIBLE);
                    thirdText.setText(text);
                }
            }catch(Throwable t){ android.util.Log.e("ReflexPanel3","failed",t); }
        });
        JSONObject o = new JSONObject(); o.put("ok", true); o.put("panel3","shown");
        return o;
    }


    // ---- Extra panels 4/5/6: lazy, off by default, session inactive when
    // hidden so they cost no battery until switched on. Same design traits
    // as Panel 3: rounded, close, corner resize, drag handle, website Gecko.
    private final android.view.View[] extraView = new android.view.View[3];
    private final org.mozilla.geckoview.GeckoView[] extraGecko =
            new org.mozilla.geckoview.GeckoView[3];
    private final org.mozilla.geckoview.GeckoSession[] extraSession =
            new org.mozilla.geckoview.GeckoSession[3];
    private final android.view.WindowManager.LayoutParams[] extraLp =
            new android.view.WindowManager.LayoutParams[3];
    private final android.view.View[] extraNav = new android.view.View[3];

    void hideExtraPanel(int idx){
        extraPanelOn[idx] = false;
        setAnyPanelFocusable(extraView[idx], extraLp[idx], false);
        pauseGeckoMedia(extraSession[idx]);
        try{ if(extraView[idx]!=null){
            android.widget.VideoView vv = (android.widget.VideoView)
                    extraView[idx].findViewWithTag("extraVideo");
            if(vv!=null) vv.stopPlayback();
        }}catch(Throwable ignored){}
        try{ if(extraView[idx]!=null)
            extraView[idx].setVisibility(android.view.View.GONE); }
        catch(Throwable ignored){}
    }
    void setExtraPanelOn(int idx, boolean on){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                if(on){
                    if(extraView[idx]!=null){
                        extraView[idx].setVisibility(android.view.View.VISIBLE);
                        extraPanelOn[idx] = true;
                        if(extraSession[idx]!=null) extraSession[idx].setActive(true);
                    } else {
                        JSONObject req = new JSONObject();
                        req.put("text", "Panel " + (idx+4)
                            + "\n\nWebsite / text এখানে দেখানো হবে।");
                        showExtraPanel(idx, req);
                    }
                } else hideExtraPanel(idx);
            }catch(Throwable ignored){}
        });
    }
    private JSONObject showExtraPanel(final int idx, JSONObject req) throws Exception {
        final String text = req.optString("text", "");
        final String imgB64 = req.optString("image_base64", "");
        final String videoPath = req.optString("video_path", "");
        final String pdfPath = req.optString("pdf_path", "");
        String u = !req.optString("url", "").isEmpty()
                ? req.optString("url", "") : req.optString("video_url", "");
        if(u.isEmpty() && !pdfPath.isEmpty())
            u = pdfPath.startsWith("file://") ? pdfPath : "file://" + pdfPath;
        final String url = u;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                if(extraView[idx]==null){
                    final float cornerR = 28*dm.density;
                    FocusPanelLayout root = new FocusPanelLayout(this);
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(panelBg()); bg.setCornerRadius(cornerR);
                    bg.setStroke(Math.max(1,(int)(0.5f*dm.density)), 0xFFD8DCE6);
                    root.setBackground(bg);
                    root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                        }});
                    // no root clipToOutline: it would clip CornerMaskView corners too
                    android.widget.TextView tv = new android.widget.TextView(this);
                    tv.setTextColor(panelFg()); tv.setTextSize(15);
                    int pad = (int)(18*dm.density);
                    tv.setPadding(pad,pad,pad,pad*2);
                    tv.setTag("extraText");
                    root.addView(tv, panelContentLp());
                    android.widget.ImageView iv = new android.widget.ImageView(this);
                    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    applyRoundedClip(iv,19.5f);
                    iv.setBackgroundColor(panelBg());
                    iv.setTag("extraImage");
                    iv.setVisibility(android.view.View.GONE);
                    root.addView(iv, panelContentLp());
                    android.widget.VideoView vv = new android.widget.VideoView(this);
                    applyRoundedClip(vv,19.5f);
                    vv.setTag("extraVideo");
                    vv.setVisibility(android.view.View.GONE);
                    root.addView(vv, panelContentLp());
                    extraSession[idx] = newPanelGeckoSession("panel"+(idx+4));
                    extraGecko[idx] = makePanelGecko(extraSession[idx]);
                    root.addView(extraGecko[idx], panelContentLp());
                    final android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            (int)(dm.widthPixels*0.26), (int)(dm.heightPixels*0.62),
                            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                |android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                |android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                            android.graphics.PixelFormat.TRANSLUCENT);
                    lp.softInputMode=android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
                    lp.gravity = android.view.Gravity.TOP|android.view.Gravity.START;
                    lp.x = (int)(dm.widthPixels*(0.06+0.30*idx));
                    lp.y = 150 + idx*90;
                    android.view.View handle = new android.view.View(this);
                    android.graphics.drawable.GradientDrawable hb =
                            new android.graphics.drawable.GradientDrawable();
                    hb.setColor(0x99D8DCE6); hb.setCornerRadius(999f);
                    handle.setBackground(hb);
                    android.widget.FrameLayout.LayoutParams hlp =
                        new android.widget.FrameLayout.LayoutParams(
                            (int)(44*dm.density),(int)(4*dm.density));
                    hlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    hlp.topMargin = (int)(8*dm.density);
                    root.addView(handle, hlp);
                    android.view.View dragArea = new android.view.View(this);
                    android.widget.FrameLayout.LayoutParams dlp =
                        new android.widget.FrameLayout.LayoutParams(
                            (int)(180*dm.density),(int)(36*dm.density));
                    dlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    root.addView(dragArea, dlp);
                    dragArea.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float sx,sy; int ox,oy;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; return true;
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                                lp.x=ox+(int)(e.getRawX()-sx);
                                lp.y=Math.max(0,oy+(int)(e.getRawY()-sy));
                                wm.updateViewLayout(root,lp); return true;
                            } return true;
                        }});
                    addCornerResize(root, lp, wm, dm, null);
                    android.widget.TextView cx = new android.widget.TextView(this);
                    cx.setText(""); cx.setTextSize(10); cx.setTextColor(0xFFFFFFFF);
                    cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(60f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg =
                            new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg());
                    cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke());
                    cbg.setCornerRadius(999f);
                    cx.setBackground(cbg);
                    int csz=(int)(13*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> hideExtraPanel(idx));
                    addPanelNumber(root, dm, idx+4); addMinimizeButton(root, root, dm, idx+4, lp, wm, b -> { try{ if(extraSession[idx]!=null) extraSession[idx].setActive(!b); }catch(Throwable ignored){} });
                    extraNav[idx]=addPanelNav(root, () -> extraSession[idx], extraGecko[idx]);
                    addGlowBorder(root, cornerR, false);
                    root.lpRef = lp;
                    root.geckoRef = () -> extraGecko[idx];
                    root.navRef = () -> extraNav[idx];
                    extraView[idx] = root; extraLp[idx] = lp;
                    applyPanelRefresh(lp); wm.addView(root, lp);
                }
                extraView[idx].setVisibility(android.view.View.VISIBLE);
                extraPanelOn[idx] = true;
                android.view.View tv = extraView[idx].findViewWithTag("extraText");
                android.widget.ImageView iv = (android.widget.ImageView)
                        extraView[idx].findViewWithTag("extraImage");
                android.widget.VideoView vv = (android.widget.VideoView)
                        extraView[idx].findViewWithTag("extraVideo");
                if(tv!=null) tv.setVisibility(android.view.View.GONE);
                if(iv!=null) iv.setVisibility(android.view.View.GONE);
                if(vv!=null){ try{ vv.stopPlayback(); }catch(Throwable ignored){}
                    vv.setVisibility(android.view.View.GONE); }
                if(!url.isEmpty()){
                    setPanelWebVisible(extraGecko[idx], true);
                    extraSession[idx].setActive(true);
                    extraSession[idx].loadUri(normalizePanelUrl(url));
                } else if(!videoPath.isEmpty()){
                    setPanelWebVisible(extraGecko[idx], false);
                    try{ extraSession[idx].setActive(false); }catch(Throwable ignored){}
                    if(vv!=null){
                        vv.setVisibility(android.view.View.VISIBLE);
                        vv.setVideoPath(videoPath);
                        vv.setOnPreparedListener(mp -> { mp.setLooping(true); vv.start(); });
                    }
                } else if(!imgB64.isEmpty()){
                    setPanelWebVisible(extraGecko[idx], false);
                    try{ extraSession[idx].setActive(false); }catch(Throwable ignored){}
                    if(iv!=null){
                        byte[] ib = android.util.Base64.decode(imgB64,
                                android.util.Base64.DEFAULT);
                        iv.setImageBitmap(android.graphics.BitmapFactory
                                .decodeByteArray(ib,0,ib.length));
                        iv.setVisibility(android.view.View.VISIBLE);
                    }
                } else {
                    setPanelWebVisible(extraGecko[idx], false);
                    try{ extraSession[idx].setActive(false); }catch(Throwable ignored){}
                    if(tv!=null){
                        tv.setVisibility(android.view.View.VISIBLE);
                        ((android.widget.TextView)tv).setText(text);
                    }
                }
            }catch(Throwable t){ android.util.Log.e("ReflexPanel"+(idx+4),"failed",t); }
        });
        JSONObject o = new JSONObject(); o.put("ok", true);
        o.put("panel"+(idx+4), "shown");
        return o;
    }

    /** Desktop mode for a named panel: desktop UA + desktop viewport so
     *  sites (Google Sheets/Slides) serve the small desktop editor instead
     *  of the blank mobile viewer. Body: {panel, desktop:true, url?}.
     *  Without url, reloads the current page. */
    private JSONObject panelDesktop(JSONObject req) throws Exception {
        String panel = req.optString("panel", "browser");
        final org.mozilla.geckoview.GeckoSession sess =
            panel.equals("left") ? panelGeckoSession
            : panel.equals("middle") ? thirdGeckoSession
            : panel.startsWith("panel") && panel.length()==6
                && panel.charAt(5)>='4' && panel.charAt(5)<='6'
                ? extraSession[panel.charAt(5)-'4']
            : browserSession;
        JSONObject o = new JSONObject();
        if(sess==null){ o.put("ok",false);
            o.put("error","panel session not open: "+panel); return o; }
        final boolean desktop = req.optBoolean("desktop", true);
        final String url = req.optString("url", "");
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                org.mozilla.geckoview.GeckoSessionSettings st = sess.getSettings();
                st.setUserAgentMode(desktop
                    ? org.mozilla.geckoview.GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                    : org.mozilla.geckoview.GeckoSessionSettings.USER_AGENT_MODE_MOBILE);
                st.setViewportMode(desktop
                    ? org.mozilla.geckoview.GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                    : org.mozilla.geckoview.GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
                sess.setActive(true);
                if(!url.isEmpty()) sess.loadUri(normalizePanelUrl(url));
                else sess.reload();
            }catch(Throwable t){ android.util.Log.e("ReflexPanelDesktop","failed",t); }
        });
        o.put("ok", true); o.put("panel", panel); o.put("desktop", desktop);
        return o;
    }

    /** Command typing without keyboard/focus: run JS in a named panel's
     *  Gecko session (left|middle|browser). Body: {panel, js} raw, or
     *  {panel, text} synthetic key events char by char, or
     *  {panel, code} set Monaco model / textarea value. Fire-and-forget;
     *  caller verifies visibly (screenshot). */
    private JSONObject panelJs(JSONObject req) throws Exception {
        String panel = req.optString("panel", "browser");
        final org.mozilla.geckoview.GeckoSession sess =
            panel.equals("left") ? panelGeckoSession
            : panel.equals("middle") ? thirdGeckoSession
            : panel.startsWith("panel") && panel.length()==6
                && panel.charAt(5)>='4' && panel.charAt(5)<='6'
                ? extraSession[panel.charAt(5)-'4']
            : browserSession;
        JSONObject o = new JSONObject();
        if(sess==null){ o.put("ok",false);
            o.put("error","panel session not open: "+panel); return o; }
        String js = req.optString("js", "");
        String text = req.optString("text", "");
        String code = req.optString("code", "");
        String paste = req.optString("paste", "");
        if(js.isEmpty() && !paste.isEmpty() && panelPaste()){
            // Set the real Android clipboard too, so any native paste
            // path the page triggers reads the same text.
            try{
                ClipboardManager cm=(ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
                if(cm!=null) cm.setPrimaryClip(
                    android.content.ClipData.newPlainText("reflex",paste));
            }catch(Throwable ignored){}
            panelPasteCount.incrementAndGet();
            panelPasteLastAt = System.currentTimeMillis();
            String pasteCell = req.optString("cell", "A1");
            panelPasteLastCell = pasteCell;
            // 10.71: select the target cell first (Name Box, else grid
            // click) so paste lands with no manual pre-selection and
            // no keyboard clipboard chip, then dispatch the real
            // ClipboardEvent into the focused grid.
            js = "(function(){var t=" + JSONObject.quote(paste) + ";"
              + "var cell=" + JSONObject.quote(pasteCell) + ";"
              + "function esc(s){return s.replace(/&/g,'&amp;')"
              + ".replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
              + "var html='<table>'+t.split(/\\r?\\n/).map(function(r){"
              + "return '<tr>'+r.split('\\t').map(function(c){"
              + "return '<td>'+esc(c)+'</td>';}).join('')+'</tr>';"
              + "}).join('')+'</table>';"
              + "function selectCell(){"
              + "var nb=document.querySelector('#t-name-box,"
              + "input[aria-label=\"Name Box\"],.waffle-name-box input,"
              + "input.waffle-name-box');"
              + "if(nb){nb.focus();try{nb.select();}catch(e){}"
              + "nb.value=cell;"
              + "nb.dispatchEvent(new Event('input',{bubbles:true}));"
              + "nb.dispatchEvent(new Event('change',{bubbles:true}));"
              + "['keydown','keypress','keyup'].forEach(function(ty){"
              + "nb.dispatchEvent(new KeyboardEvent(ty,{key:'Enter',"
              + "code:'Enter',keyCode:13,which:13,bubbles:true,"
              + "cancelable:true}));});"
              + "try{nb.blur();}catch(e){}return;}"
              + "var g=document.querySelector('.grid-container,canvas');"
              + "if(g){var r=g.getBoundingClientRect();"
              + "var m=cell.toUpperCase().match(/^([A-Z]+)([0-9]+)$/);"
              + "var col=0;if(m){for(var i=0;i<m[1].length;i++)"
              + "col=col*26+(m[1].charCodeAt(i)-64);col-=1;}"
              + "var row=m?parseInt(m[2],10)-1:0;"
              + "var x=r.left+46+col*100+50,y=r.top+21+row*21+10;"
              + "['mousedown','mouseup','click'].forEach(function(ty){"
              + "g.dispatchEvent(new MouseEvent(ty,{bubbles:true,"
              + "cancelable:true,clientX:x,clientY:y,button:0}));});}}"
              + "function pasteNow(){"
              + "var dt;try{dt=new DataTransfer();}catch(e){dt=null;}"
              + "if(dt){dt.setData('text/plain',t);"
              + "dt.setData('text/html',html);"
              + "var ev;try{ev=new ClipboardEvent('paste',"
              + "{clipboardData:dt,bubbles:true,cancelable:true});}"
              + "catch(e){ev=new Event('paste',"
              + "{bubbles:true,cancelable:true});"
              + "Object.defineProperty(ev,'clipboardData',{value:dt});}"
              + "var tgt=document.querySelector('.grid-container')"
              + "||document.activeElement||document.body;"
              + "tgt.dispatchEvent(ev);"
              + "if(!ev.defaultPrevented){document.dispatchEvent(ev);}"
              + "}else{try{document.execCommand('insertText',false,t);}"
              + "catch(e){}}"
              + "['keydown','keyup'].forEach(function(ty){"
              + "(document.activeElement||document.body).dispatchEvent("
              + "new KeyboardEvent(ty,{key:'v',code:'KeyV',keyCode:86,"
              + "which:86,ctrlKey:true,bubbles:true,cancelable:true}));});"
              + "}"
              + "function typeRows(){"
              + "if(!document.querySelector('#t-name-box,.grid-container'))return;"
              + "selectCell();"
              + "function key(k,code,kc){['keydown','keypress','keyup']"
              + ".forEach(function(ty){(document.activeElement||document.body)"
              + ".dispatchEvent(new KeyboardEvent(ty,{key:k,code:code,"
              + "keyCode:kc,which:kc,bubbles:true,cancelable:true}));});}"
              + "function typeText(str){for(var i=0;i<str.length;i++){"
              + "var ch=str[i];key(ch,ch===' '?'Space':"
              + "('Key'+ch.toUpperCase()),ch===' '?32:"
              + "ch.toUpperCase().charCodeAt(0));"
              + "var a=document.activeElement;"
              + "if(a&&(a.tagName==='TEXTAREA'||a.isContentEditable))"
              + "try{document.execCommand('insertText',false,ch);}"
              + "catch(e){}}}"
              + "var rows=t.replace(/\\r/g,'').split('\\n');"
              + "if(rows.length&&rows[rows.length-1]==='')rows.pop();"
              + "var delay=0;rows.forEach(function(row){"
              + "var cells=row.split('\\t');"
              + "cells.forEach(function(cellText,ci){"
              + "setTimeout(function(){typeText(cellText);"
              + "if(ci<cells.length-1)key('Tab','Tab',9);"
              + "else key('Enter','Enter',13);},delay);"
              + "delay+=70;});});}"
              + "selectCell();setTimeout(pasteNow,420);"
              // 10.79: typeRows only if paste did NOT land (it used
              // to run unconditionally and could double-write).
              + "setTimeout(function(){var first=t.split('\\t')[0]"
              + ".split('\\n')[0].trim().slice(0,24);"
              + "var fb=document.querySelector('#t-formula-bar-input,"
              + ".cell-input');var seen=(fb&&(fb.value||fb.textContent)"
              + ".indexOf(first)>=0)||(document.body&&document.body"
              + ".innerText.indexOf(first)>=0);"
              + "if(!seen)typeRows();},1100);})()";
        }
        if(js.isEmpty() && !code.isEmpty()){
            js = "(function(){var code="+JSONObject.quote(code)+";"
              + "try{if(window.monaco&&monaco.editor"
              + "&&monaco.editor.getModels().length){"
              + "monaco.editor.getModels()[0].setValue(code);return;}}catch(e){}"
              + "var ta=document.querySelector('textarea.inputarea,textarea');"
              + "if(ta){ta.focus();try{document.execCommand('selectAll');"
              + "document.execCommand('insertText',false,code);}catch(e){"
              + "ta.value=code;ta.dispatchEvent(new Event('input',{bubbles:true}));}}"
              + "})()";
        } else if(js.isEmpty() && !text.isEmpty()){
            js = "(function(){var t="+JSONObject.quote(text)+";"
              + "var el=document.activeElement||document.body;"
              + "if(el&&el.focus)try{el.focus();}catch(e){}"
              + "for(var i=0;i<t.length;i++){var ch=t[i];"
              + "var kc=ch===' '?32:ch.toUpperCase().charCodeAt(0);"
              + "var code2=ch===' '?'Space':('Key'+ch.toUpperCase());"
              + "['keydown','keypress','keyup'].forEach(function(type){"
              + "var e=new KeyboardEvent(type,{key:ch,code:code2,"
              + "keyCode:kc,which:kc,bubbles:true,cancelable:true});"
              + "(document.activeElement||document.body).dispatchEvent(e);});"
              + "var a=document.activeElement;"
              + "if(a&&(a.tagName==='TEXTAREA'||a.isContentEditable)"
              + "&&!(a.className&&String(a.className).indexOf('inputarea')>=0)){"
              + "try{document.execCommand('insertText',false,ch);}catch(e){}}"
              + "}})()";
        }
        if(js.isEmpty()){ o.put("ok",false);
            o.put("error","need js, text or code"); return o; }
        final String uri = "javascript:void(" + js + ")";
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{ sess.loadUri(uri); }catch(Throwable ignored){}
        });
        o.put("ok", true); o.put("panel", panel); o.put("queued", true);
        return o;
    }

    // ---- 10.55: six independent panel agents ----
    // Each panel (1..6) owns its GeckoSession, its own single-thread
    // command queue and its own focus state, so six agents work truly
    // simultaneously: a command for one panel never waits on, steals
    // focus from, or garbles typing in another. Agent typing runs as
    // in-page JS on that panel's session only (no shared keyboard).
    static final String[] PANEL_AGENT_NAMES =
        {"left","browser","middle","panel4","panel5","panel6"};
    static int panelAgentIndex(String panel){
        if(panel==null) return -1;
        switch(panel.trim().toLowerCase()){
            case "1": case "panel1": case "left": case "study": return 0;
            case "2": case "panel2": case "browser": return 1;
            case "3": case "panel3": case "middle": return 2;
            case "4": case "panel4": return 3;
            case "5": case "panel5": return 4;
            case "6": case "panel6": return 5;
            default: return -1;
        }
    }
    private org.mozilla.geckoview.GeckoSession panelSessionFor(int idx){
        switch(idx){
            case 0: return panelGeckoSession;
            case 1: return browserSession;
            case 2: return thirdGeckoSession;
            default: return extraSession[idx-3];
        }
    }
    private android.view.View panelViewFor(int idx){
        switch(idx){
            case 0: return panelView;
            case 1: return browserView;
            case 2: return thirdView;
            default: return extraView[idx-3];
        }
    }
    private android.view.WindowManager.LayoutParams panelLpFor(int idx){
        switch(idx){
            case 0: return panelLp;
            case 1: return browserLp;
            case 2: return thirdLp;
            default: return extraLp[idx-3];
        }
    }
    static class PanelAgent {
        final int idx;
        final java.util.concurrent.ExecutorService exec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t=new Thread(r,"panel-agent-"+(0)); t.setDaemon(true);
                return t; });
        final java.util.concurrent.atomic.AtomicInteger queued =
            new java.util.concurrent.atomic.AtomicInteger();
        volatile String lastAction="", lastResult="";
        volatile long lastAt=0;
        PanelAgent(int idx){ this.idx=idx; }
    }
    private final PanelAgent[] panelAgents = new PanelAgent[6];
    private PanelAgent agentFor(int idx){
        if(panelAgents[idx]==null) panelAgents[idx]=new PanelAgent(idx);
        return panelAgents[idx];
    }
    private JSONObject panelAgentStatus(int idx) throws Exception {
        JSONObject o=new JSONObject();
        o.put("panel",idx+1); o.put("name",PANEL_AGENT_NAMES[idx]);
        org.mozilla.geckoview.GeckoSession sess=panelSessionFor(idx);
        o.put("session_open",sess!=null && sess.isOpen());
        android.view.WindowManager.LayoutParams lp=panelLpFor(idx);
        o.put("focusable",lp!=null && (lp.flags
            & android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)==0);
        o.put("visible",panelViewFor(idx)!=null
            && panelViewFor(idx).getVisibility()==android.view.View.VISIBLE);
        PanelAgent a=agentFor(idx);
        o.put("queued",a.queued.get());
        o.put("last_action",a.lastAction); o.put("last_result",a.lastResult);
        o.put("url",panelLastUrl.getOrDefault(PANEL_AGENT_NAMES[idx],""));
        o.put("title",panelLastTitle.getOrDefault(PANEL_AGENT_NAMES[idx],""));
        return o;
    }
    private JSONObject runPanelAgentCommand(int idx, JSONObject req)
            throws Exception {
        String action=req.optString("action","open");
        JSONObject o=new JSONObject();
        o.put("panel",idx+1); o.put("name",PANEL_AGENT_NAMES[idx]);
        o.put("action",action);
        String name=PANEL_AGENT_NAMES[idx];
        switch(action){
            case "open": {
                JSONObject r=new JSONObject(req.toString());
                if(idx==0) return mergeAgent(o,showPanel(r));
                if(idx==1){ String u=r.optString("url","");
                    showBrowserPanel(u.isEmpty()?DEFAULT_BROWSER_URL:u,
                        r.optBoolean("sound",true),-1);
                    o.put("ok",true); return o; }
                if(idx==2) return mergeAgent(o,showThirdPanel(r));
                return mergeAgent(o,showExtraPanel(idx-3,r));
            }
            case "js": case "code": {
                JSONObject r=new JSONObject(req.toString());
                r.put("panel",name); return mergeAgent(o,panelJs(r));
            }
            case "type": {
                // Tick-tick typing inside THIS panel's page only.
                String text=req.optString("text","");
                int interval=Math.max(0,req.optInt("interval_ms",30));
                String js="(function(){var t="+JSONObject.quote(text)+";"
                  +"var iv="+interval+";var i=0;"
                  +"function ins(ch){var a=document.activeElement;"
                  +"var kc=ch===' '?32:ch.toUpperCase().charCodeAt(0);"
                  +"var cd=ch===' '?'Space':('Key'+ch.toUpperCase());"
                  +"['keydown','keypress','keyup'].forEach(function(ty){"
                  +"(a||document.body).dispatchEvent(new KeyboardEvent(ty,"
                  +"{key:ch,code:cd,keyCode:kc,which:kc,bubbles:true,"
                  +"cancelable:true}));});"
                  +"if(a&&(a.tagName==='TEXTAREA'||a.tagName==='INPUT'"
                  +"||a.isContentEditable)"
                  +"&&!(a.className&&String(a.className)"
                  +".indexOf('inputarea')>=0))"
                  +"try{document.execCommand('insertText',false,ch);}"
                  +"catch(e){}}"
                  +"function step(){if(i>=t.length)return;ins(t[i++]);"
                  +"if(iv>0)setTimeout(step,iv);else step();}step();})()";
                JSONObject r=new JSONObject();
                r.put("panel",name); r.put("js",js);
                JSONObject res=mergeAgent(o,panelJs(r));
                res.put("typing_chars",text.length());
                res.put("interval_ms",interval);
                return res;
            }
            case "paste": {
                // 10.69: bulk paste into THIS panel (Sheets TSV etc).
                JSONObject r=new JSONObject();
                r.put("panel",name);
                r.put("paste",req.optString("text",
                    req.optString("paste","")));
                r.put("cell",req.optString("cell","A1"));
                JSONObject res=mergeAgent(o,panelJs(r));
                res.put("paste_chars",r.optString("paste").length());
                return res;
            }
            case "desktop": {
                JSONObject r=new JSONObject(req.toString());
                r.put("panel",name); return mergeAgent(o,panelDesktop(r));
            }
            case "text": {
                JSONObject r=new JSONObject(req.toString());
                r.put("panel",name); return mergeAgent(o,panelPageText(r));
            }
            case "scroll": {
                int dy=req.optInt("dy",600);
                JSONObject r=new JSONObject(); r.put("panel",name);
                r.put("js","window.scrollBy(0,"+dy+")");
                return mergeAgent(o,panelJs(r));
            }
            case "focus": {
                boolean f=req.optBoolean("focus",true);
                new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> {
                        if(idx==1) setBrowserFocusable(f);
                        else setAnyPanelFocusable(panelViewFor(idx),
                            panelLpFor(idx),f);
                        org.mozilla.geckoview.GeckoSession s=
                            panelSessionFor(idx);
                        if(s!=null) try{ s.setActive(true); }
                            catch(Throwable ignored){}
                    });
                o.put("ok",true); o.put("focus",f); return o;
            }
            case "reload": case "back": case "forward": {
                org.mozilla.geckoview.GeckoSession s=panelSessionFor(idx);
                if(s==null){ o.put("ok",false);
                    o.put("error","panel not open"); return o; }
                new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> { try{
                        s.setActive(true);
                        if(action.equals("reload")) s.reload();
                        else if(action.equals("back")) s.goBack();
                        else s.goForward();
                    }catch(Throwable ignored){} });
                o.put("ok",true); return o;
            }
            case "layout": {
                JSONObject r=new JSONObject(req.toString());
                r.put("panel",name); return mergeAgent(o,panelLayout(r));
            }
            case "status": return mergeAgent(o,panelAgentStatus(idx));
            default:
                o.put("ok",false); o.put("error","unknown action: "+action);
                return o;
        }
    }
    private JSONObject mergeAgent(JSONObject base, JSONObject res)
            throws Exception {
        if(res!=null){
            java.util.Iterator<String> it=res.keys();
            while(it.hasNext()){ String k=it.next();
                if(!base.has(k)) base.put(k,res.opt(k)); }
        }
        if(!base.has("ok")) base.put("ok",true);
        return base;
    }
    private java.util.concurrent.Future<JSONObject> submitPanelAgent(
            int idx, JSONObject req){
        PanelAgent a=agentFor(idx);
        a.queued.incrementAndGet();
        return a.exec.submit(() -> {
            try{
                JSONObject res=runPanelAgentCommand(idx,req);
                a.lastAction=req.optString("action","open");
                a.lastResult=res.optBoolean("ok",false)?"ok"
                    :res.optString("error","error");
                a.lastAt=System.currentTimeMillis();
                return res;
            } finally { a.queued.decrementAndGet(); }
        });
    }
    /** POST /panel_agent {panel:1..6|name, action, ...} one agent. */
    private JSONObject panelAgent(JSONObject req) throws Exception {
        int idx=panelAgentIndex(req.optString("panel",""));
        JSONObject o=new JSONObject();
        if(idx<0){ o.put("ok",false);
            o.put("error","panel must be 1-6"); return o; }
        if(req.optBoolean("async",false)){
            submitPanelAgent(idx,req);
            o.put("ok",true); o.put("panel",idx+1); o.put("queued",true);
            return o;
        }
        return submitPanelAgent(idx,req)
            .get(35,java.util.concurrent.TimeUnit.SECONDS);
    }
    /** GET /panel_agents status; POST {commands:[...]} runs every
     *  command on its own panel agent in parallel and waits for all. */
    private JSONObject panelAgents(JSONObject req) throws Exception {
        JSONObject o=new JSONObject();
        org.json.JSONArray cmds=req==null?null:req.optJSONArray("commands");
        if(cmds==null || cmds.length()==0){
            org.json.JSONArray arr=new org.json.JSONArray();
            for(int i=0;i<6;i++) arr.put(panelAgentStatus(i));
            o.put("ok",true); o.put("agents",arr); return o;
        }
        java.util.List<java.util.concurrent.Future<JSONObject>> futs=
            new java.util.ArrayList<>();
        for(int i=0;i<cmds.length();i++){
            JSONObject c=cmds.optJSONObject(i);
            int idx=c==null?-1:panelAgentIndex(c.optString("panel",""));
            if(idx<0){
                final JSONObject bad=new JSONObject();
                bad.put("ok",false); bad.put("error","panel must be 1-6");
                futs.add(java.util.concurrent.CompletableFuture
                    .completedFuture(bad));
            } else futs.add(submitPanelAgent(idx,c));
        }
        org.json.JSONArray results=new org.json.JSONArray();
        boolean allOk=true;
        for(java.util.concurrent.Future<JSONObject> f: futs){
            JSONObject r;
            try{ r=f.get(35,java.util.concurrent.TimeUnit.SECONDS); }
            catch(Exception e){ r=new JSONObject();
                r.put("ok",false); r.put("error",String.valueOf(e)); }
            if(!r.optBoolean("ok",false)) allOk=false;
            results.put(r);
        }
        o.put("ok",allOk); o.put("parallel",true);
        o.put("results",results);
        return o;
    }

    private boolean isBrowserChromeTouch(android.view.MotionEvent e,
            android.util.DisplayMetrics dm){
        try{
            if(browserView==null) return false;
            float x=e.getX(), y=e.getY();
            int w=browserView.getWidth(), h=browserView.getHeight();
            if(w<=0||h<=0) return false;
            float g=52*dm.density; // corner grip zone (84dp grip + slack)
            boolean corner=(x<g||x>w-g)&&(y<g||y>h-g);
            boolean top=y<50*dm.density;
            boolean nav=y>h-72*dm.density && Math.abs(x-w/2f)<80*dm.density;
            return corner||top||nav;
        }catch(Throwable ignored){ return false; }
    }
    private void showBrowserPanel(final String url, final boolean sound, final int yOff){
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> showBrowserPanel(url, sound, yOff));
            return;
        }
        try{
            android.view.WindowManager wm=(android.view.WindowManager)getSystemService(WINDOW_SERVICE);
            if(browserView==null){
                ensureBrowserRuntime();
                android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
                final float cornerR = 28*dm.density;
                // Wrapper fills the overlay window; root keeps a FIXED layout size
                // forever and is only scale-transformed on resize, so GeckoView
                // is never relaid out / viewport never changes (that paused YouTube).
                // Dynamic focus: NOT_FOCUSABLE by default so the overlay does
                // not steal input focus and block tablet multi-window/split
                // (the user 2026-12-18); touching inside clears the flag so the
                // keyboard can show for browser text fields, touching outside
                // (WATCH_OUTSIDE_TOUCH) restores it and returns focus.
                android.widget.FrameLayout wrap=new android.widget.FrameLayout(this){
                    // ACTION_OUTSIDE never reaches onInterceptTouchEvent
                    // (ViewGroup only intercepts DOWN / active targets), so
                    // the panel kept input+IME focus forever after the
                    // first inside tap: Chrome/YouTube search taps got no
                    // keyboard, served view stayed GeckoView (the user
                    // 2026-12-18). Catch it in dispatch instead.
                    public boolean dispatchTouchEvent(android.view.MotionEvent e){
                        try{
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                showNavTemporarily(browserNav);
                                if(browserSession!=null)
                                    activateOnlyPanel(browserSession);
                            }
                            if(e.getAction()==android.view.MotionEvent.ACTION_OUTSIDE){
                                setBrowserFocusable(false);
                                if(browserGecko!=null) browserGecko.clearFocus();
                            }
                        }catch(Throwable ignored){}
                        return super.dispatchTouchEvent(e);
                    }
                    public boolean onInterceptTouchEvent(android.view.MotionEvent e){
                        try{
                            if(e.getAction()==android.view.MotionEvent.ACTION_OUTSIDE){
                                setBrowserFocusable(false);
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_DOWN
                                    && isBrowserChromeTouch(e, dm)){
                                // Corner grips / drag / nav / close: never
                                // consume, or resize drags die as a
                                // re-dispatched tap (the user 2026-12-19). Still
                                // take focus: top search bars are in this
                                // strip and need IME focus for keyboard.
                                setBrowserFocusable(true);
                                return false;
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_DOWN
                                    && browserLp!=null
                                    && (browserLp.flags
                                        & android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)!=0){
                                // Toggling focusability mid-touch cancels the
                                // tap before Gecko sees it, so text fields
                                // never focus and the keyboard never opens
                                // (the user 2026-12-18). Consume this first tap,
                                // take focus, then re-dispatch the same tap
                                // once the window is focusable. Top strip is
                                // the drag handle/close: let it through.
                                setBrowserFocusable(true);
                                if(e.getY() < 50*dm.density) return false;
                                final float tx=e.getX(), ty=e.getY();
                                postDelayed(() -> {
                                    try{
                                        if(browserGecko!=null) browserGecko.requestFocus();
                                        long now=android.os.SystemClock.uptimeMillis();
                                        android.view.MotionEvent d=android.view.MotionEvent.obtain(
                                            now,now,android.view.MotionEvent.ACTION_DOWN,tx,ty,0);
                                        android.view.MotionEvent u=android.view.MotionEvent.obtain(
                                            now,now+60,android.view.MotionEvent.ACTION_UP,tx,ty,0);
                                        dispatchTouchEvent(d);
                                        dispatchTouchEvent(u);
                                        d.recycle(); u.recycle();
                            // No explicit showSoftInput: Gecko raises the
                            // keyboard only when an editable element is
                            // focused (search/input), not on any tap
                            // (the user 2026-12-20).
                                    }catch(Throwable ignored){}
                                }, 180);
                                return true;
                            }
                        }catch(Throwable ignored){}
                        return false;
                    }
                    public boolean onTouchEvent(android.view.MotionEvent e){
                        // consume the intercepted first tap (re-dispatched above)
                        return true;
                    }
                };
                wrap.setBackgroundColor(0x00000000);
                FocusPanelLayout root=new FocusPanelLayout(this);
                android.graphics.drawable.GradientDrawable bbg=
                    new android.graphics.drawable.GradientDrawable();
                bbg.setColor(panelBg()); bbg.setCornerRadius(cornerR);
                bbg.setStroke(Math.max(1,(int)(0.5f*dm.density)), 0xFFD8DCE6);
                root.setBackground(bbg);
                root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                    public void getOutline(android.view.View v,android.graphics.Outline o){
                        o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                    }});
                // no root clipToOutline: it would clip CornerMaskView corners too
                browserRootW=(int)(dm.widthPixels*0.56);
                browserRootH=(int)(dm.heightPixels*0.94);
                android.widget.FrameLayout.LayoutParams rootLp=
                    new android.widget.FrameLayout.LayoutParams(browserRootW,browserRootH);
                rootLp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;
                wrap.addView(root,rootLp);
                browserRootView=root;
                root.geckoRef = () -> browserGecko;
                root.setPivotX(0f); root.setPivotY(0f);
                android.widget.LinearLayout content=new android.widget.LinearLayout(this);
                content.setOrientation(android.widget.LinearLayout.VERTICAL);
                // very slim 4dp inset inside 28dp rounded root (see panelContentLp)
                int inset=(int)(8.5f*dm.density);
                android.widget.FrameLayout.LayoutParams contentLp=
                    new android.widget.FrameLayout.LayoutParams(-1,-1);
                contentLp.setMargins(inset,inset,inset,inset);
                root.addView(content,contentLp);
                android.widget.LinearLayout bar=new android.widget.LinearLayout(this);
                bar.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                bar.setBackgroundColor(0xFFF1F3F4);
                bar.setPadding(24,(int)(34*dm.density),24,14);
                browserUrlBar=new android.widget.TextView(this);
                browserUrlBar.setTextColor(0xFF202124); browserUrlBar.setTextSize(13);
                browserUrlBar.setSingleLine(true);
                browserUrlBar.setEllipsize(android.text.TextUtils.TruncateAt.END);
                bar.addView(browserUrlBar,new android.widget.LinearLayout.LayoutParams(0,android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,1f));
                // full view: no URL bar visible (bar object kept only for delegate updates)
                browserGecko=new org.mozilla.geckoview.GeckoView(this);
                try{ browserGecko.setViewBackend(
                    org.mozilla.geckoview.GeckoView.BACKEND_TEXTURE_VIEW); }
                catch(Throwable ignored){}
                applyRoundedClip(browserGecko,19.5f);
                content.addView(browserGecko,new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,0,1f));
                browserSession=new org.mozilla.geckoview.GeckoSession();
                browserSession.setContentDelegate(new org.mozilla.geckoview.GeckoSession.ContentDelegate(){
                    public void onTitleChange(org.mozilla.geckoview.GeckoSession s,String t){
                        if(t!=null && t.startsWith("RTX")){
                            handleBrowserTextChunk(t);
                            return;
                        }
                        android.util.Log.i("ReflexBrowser","title "+t);
                        browserLastTitle = t==null?"":t;
                        if(!pendingHistoryUrl.isEmpty())
                            recordHistory(pendingHistoryUrl, browserLastTitle);
                    }
                    public void onPageStart(org.mozilla.geckoview.GeckoSession s,String u){ android.util.Log.i("ReflexBrowser","start "+u); }
                    public void onPageStop(org.mozilla.geckoview.GeckoSession s,boolean ok){ android.util.Log.i("ReflexBrowser","stop "+ok); }
                });
                browserSession.setNavigationDelegate(new org.mozilla.geckoview.GeckoSession.NavigationDelegate(){
                    public void onLocationChange(org.mozilla.geckoview.GeckoSession s,String u,
                        java.util.List<org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission> perms,Boolean hasUserGesture){
                        if(browserUrlBar!=null) browserUrlBar.setText(u);
                        if(u!=null && !u.isEmpty() && !u.startsWith("about:")){
                            browserLastUrl = u; pendingHistoryUrl = u;
                            recordHistory(u, browserLastTitle);
                        }
                    }
                });
                browserSession.setMediaSessionDelegate(new org.mozilla.geckoview.MediaSession.Delegate(){
                    public void onActivated(org.mozilla.geckoview.GeckoSession s,org.mozilla.geckoview.MediaSession ms){
                        browserMedia=ms; android.util.Log.i("ReflexBrowser","media activated");
                    }
                    public void onPlay(org.mozilla.geckoview.GeckoSession s,org.mozilla.geckoview.MediaSession ms){
                        browserMedia=ms; browserPlaying=true; browserPlayingUi=true; android.util.Log.i("ReflexBrowser","media play");
                    }
                    public void onPause(org.mozilla.geckoview.GeckoSession s,org.mozilla.geckoview.MediaSession ms){
                        browserMedia=ms; browserPlaying=false; browserPlayingUi=false; android.util.Log.i("ReflexBrowser","media pause resizing="+browserResizing+" guard="+(System.currentTimeMillis()<browserGuardUntil));
                        // resize must never pause playback: resume if it was playing,
                        // including pauses arriving seconds after the resize ends
                        if(browserWasPlaying && (browserResizing
                                || System.currentTimeMillis()<browserGuardUntil)){
                            browserResumeWatchdog(20);
                        }
                    }
                });
                browserSession.open(browserRuntime);
                browserSession.setActive(true);
                browserGecko.setSession(browserSession);
                final android.view.WindowManager.LayoutParams lp=new android.view.WindowManager.LayoutParams(
                    browserRootW,browserRootH,
                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        |android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        |android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;
                // keyboard overlays the panel; never resize GeckoView
                lp.softInputMode=android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
                lp.x=Math.max(0,dm.widthPixels-lp.width-12); lp.y=yOff>=0?yOff:120;
                // drag handle (top bar, same as study panel)
                android.view.View handle=new android.view.View(this);
                android.graphics.drawable.GradientDrawable hb=
                    new android.graphics.drawable.GradientDrawable();
                hb.setColor(0x99D8DCE6); hb.setCornerRadius(999f);
                handle.setBackground(hb);
                android.widget.FrameLayout.LayoutParams hlp=new android.widget.FrameLayout.LayoutParams(
                    (int)(44*dm.density),(int)(4*dm.density));
                hlp.gravity=android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                hlp.topMargin=(int)(8*dm.density);
                root.addView(handle,hlp);
                // larger invisible touch area around handle for easy dragging
                android.view.View dragArea=new android.view.View(this);
                android.widget.FrameLayout.LayoutParams dlp=new android.widget.FrameLayout.LayoutParams(
                    (int)(180*dm.density),(int)(36*dm.density));
                dlp.gravity=android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                root.addView(dragArea,dlp);
                dragArea.setOnTouchListener(new android.view.View.OnTouchListener(){
                    float sx,sy; int ox,oy;
                    public boolean onTouch(android.view.View v,android.view.MotionEvent e){
                        if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                            sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; return true;
                        } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                            lp.x=ox+(int)(e.getRawX()-sx);
                            lp.y=Math.max(0,oy+(int)(e.getRawY()-sy));
                            wm.updateViewLayout(wrap,lp); return true;
                        } return true;
                    }});
                // four-corner resize, scale-only (no play-pause)
                addBrowserCornerResize(root, wrap, lp, wm, dm);
                // manual close (top-right circle, same as study panel)
                android.widget.TextView cx=new android.widget.TextView(this);
                cx.setText(""); cx.setTextSize(10); cx.setTextColor(0xFFFFFFFF); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(60f);
                cx.setGravity(android.view.Gravity.CENTER);
                android.graphics.drawable.GradientDrawable cbg=
                    new android.graphics.drawable.GradientDrawable();
                cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f);
                cx.setBackground(cbg);
                int csz=(int)(13*dm.density);
                android.widget.FrameLayout.LayoutParams clp=new android.widget.FrameLayout.LayoutParams(csz,csz);
                clp.gravity=android.view.Gravity.TOP|android.view.Gravity.END;
                clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                wrap.addView(cx,clp); // window-level: unscaled, same 13dp as other panels
                cx.setOnClickListener(v->hideBrowserPanel());
                addPanelNumber(wrap, dm, 2); addMinimizeButton(wrap, wrap, dm, 2, lp, wm, b -> { try{ if(browserSession!=null) browserSession.setActive(!b); }catch(Throwable ignored){} });
                // back / forward, bottom middle, small transparent like video controls
                final android.widget.LinearLayout nav=new android.widget.LinearLayout(this);
                nav.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                android.graphics.drawable.GradientDrawable nbg=new android.graphics.drawable.GradientDrawable();
                nbg.setColor(0x33000000); nbg.setCornerRadius(999f); nav.setBackground(nbg);
                nav.setElevation(8f);
                int nsz=(int)(40*dm.density);
                android.widget.TextView back=new android.widget.TextView(this);
                back.setText("\u2039"); back.setTextSize(22); back.setTextColor(0xCCFFFFFF);
                back.setGravity(android.view.Gravity.CENTER);
                back.setOnClickListener(v->{ showNavTemporarily(nav); try{ if(browserSession!=null) browserSession.goBack(); }catch(Throwable ignored){} });
                nav.addView(back,new android.widget.LinearLayout.LayoutParams(nsz,nsz));
                android.widget.TextView fwd=new android.widget.TextView(this);
                fwd.setText("\u203A"); fwd.setTextSize(22); fwd.setTextColor(0xCCFFFFFF);
                fwd.setGravity(android.view.Gravity.CENTER);
                fwd.setOnClickListener(v->{ showNavTemporarily(nav); try{ if(browserSession!=null) browserSession.goForward(); }catch(Throwable ignored){} });
                nav.addView(fwd,new android.widget.LinearLayout.LayoutParams(nsz,nsz));
                android.widget.FrameLayout.LayoutParams nlp=new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
                nlp.gravity=android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL;
                nlp.bottomMargin=(int)(12*dm.density);
                nav.setVisibility(android.view.View.GONE);
                root.addView(nav,nlp);
                browserNav=nav;
                bindPanelNav(browserGecko, nav);
                addGlowBorder(root, cornerR, false);
                browserView=wrap; browserLp=lp;
                applyPanelRefresh(lp); wm.addView(wrap,lp);
            }
            // stable position on the right
            try{
                android.util.DisplayMetrics dm2=getResources().getDisplayMetrics();
                if(browserLp!=null){
                    browserLp.x=Math.max(0,dm2.widthPixels-browserLp.width-12);
                    if(browserLp.y<0) browserLp.y=120;
                    applyBrowserScale();
                    ((android.view.WindowManager)getSystemService(WINDOW_SERVICE))
                        .updateViewLayout(browserView,browserLp);
                }
            }catch(Throwable ignored){}
            browserView.setVisibility(android.view.View.VISIBLE);
            browserPanelOn = true;
            showNavTemporarily(browserNav);
            setBrowserFocusable(false);
            if(browserTextPort==null) installBrowserTextExtension();
            if(url!=null && !url.isEmpty()) browserLastUrl = url;
            if(browserUrlBar!=null) browserUrlBar.setText(url);
            if(browserSession!=null && !browserSession.isOpen()) browserSession.open(browserRuntime);
            if(browserSession!=null){ browserSession.setActive(true); browserSession.loadUri(url); }
            browserPanelError = "";
        }catch(Throwable t){
            browserPanelError = String.valueOf(t);
            android.util.Log.e("ReflexBrowser","browser panel failed",t);
        }
    }
    private JSONObject showPanel(JSONObject req) throws Exception {
        final String text = req.optString("text", "");
        final String imgB64 = req.optString("image_base64", "");
        final String videoPath = req.optString("video_path", "");
        final String videoUrl = req.optString("video_url", "");
        final String url = req.optString("url", "");
        final boolean keepPlaying = req.optBoolean("keep_playing", true);
        final boolean sound = req.optBoolean("sound", false);
        final int yOff = req.optInt("y", -1);
        JSONObject o = new JSONObject();
        if (!android.provider.Settings.canDrawOverlays(this)) {
            o.put("ok", false); o.put("error", "overlay permission not granted"); return o;
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                if (!videoUrl.isEmpty()) { showBrowserPanel(videoUrl, sound, yOff); return; }
                studyPanelOn = true;
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                if (panelView == null) {
                    FocusPanelLayout root = new FocusPanelLayout(this);
                    final float cornerR = 28*getResources().getDisplayMetrics().density;
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(panelBg()); bg.setCornerRadius(cornerR);
                    bg.setStroke(Math.max(1,(int)(0.5f*getResources().getDisplayMetrics().density)), 0xFFD8DCE6);
                    root.setBackground(bg);
                    root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                        }});
                    // no root clipToOutline: it would clip CornerMaskView corners too
                    android.widget.ScrollView sv = new android.widget.ScrollView(this);
                    panelScroll = sv;
                    applyRoundedClip(sv,19.5f);
                    panelText = new android.widget.TextView(this);
                    panelText.setTextColor(panelFg());
                    panelText.setTextSize(15);
                    int pad = (int)(18*getResources().getDisplayMetrics().density);
                    panelText.setPadding(pad,pad,pad,pad*2);
                    sv.addView(panelText);
                    root.addView(sv, panelContentLp());
                    panelImage = new android.widget.ImageView(this);
                    panelImage.setScaleType(android.widget.ImageView.ScaleType.MATRIX);
                    applyRoundedClip(panelImage,19.5f);
                    panelImage.setBackgroundColor(panelBg());
                    panelImage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or2,ob) -> {
                        // Resize preserves zoom factor + centre + pan.
                        if(panelImage.getVisibility()==android.view.View.VISIBLE)
                            applyPanelImageMatrix();
                    });
                    final android.view.ScaleGestureDetector sgd =
                        new android.view.ScaleGestureDetector(this,
                        new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener(){
                            public boolean onScale(android.view.ScaleGestureDetector d){
                                panelImgZoomTarget=Math.max(1f,Math.min(6f,
                                        panelImgZoomTarget*d.getScaleFactor()));
                                startPanelZoomTick();
                                return true;
                            }});
                    try{ sgd.setQuickScaleEnabled(false); }catch(Throwable ignored){}
                    panelImage.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float ly; boolean dragging=false;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            sgd.onTouchEvent(e);
                            if(e.getPointerCount()==1){
                                if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                    ly=e.getY(); dragging=true;
                                } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE && dragging){
                                    float dy=e.getY()-ly; ly=e.getY();
                                    int vw=v.getWidth(), vh=v.getHeight();
                                    if(panelBmpW>0 && vw>0 && vh>0){
                                        float fit=Math.min((float)vw/panelBmpW,(float)vh/panelBmpH);
                                        float imgH=panelBmpH*fit*panelImgZoom;
                                        if(imgH>vh){
                                            panelImgPanFrac=Math.max(0f,Math.min(1f,
                                                    panelImgPanFrac+dy/(vh-imgH)));
                                            applyPanelImageMatrix();
                                        }
                                    }
                                } else if(e.getAction()==android.view.MotionEvent.ACTION_UP){
                                    dragging=false;
                                }
                            }
                            return true;
                        }});
                    panelImage.setVisibility(android.view.View.GONE);
                    root.addView(panelImage, panelContentLp());
                    panelVideo = new android.widget.VideoView(this);
                    applyRoundedClip(panelVideo,19.5f);
                    try{ panelVideo.setAudioFocusRequest(android.media.AudioManager.AUDIOFOCUS_NONE); }catch(Throwable ignored){}
                    panelVideo.setOnClickListener(v -> showPanelControls());
                    panelVideo.setVisibility(android.view.View.GONE);
                    root.addView(panelVideo, panelContentLp());
                    panelGeckoSession = newPanelGeckoSession("left");
                    panelGecko = makePanelGecko(panelGeckoSession);
                    root.addView(panelGecko, panelContentLp());
                    android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                    final android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            (int)(dm.widthPixels*0.34), (int)(dm.heightPixels*0.92),
                            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                |android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                |android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                            android.graphics.PixelFormat.TRANSLUCENT);
                    lp.softInputMode=android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
                    lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                    lp.x = 12; lp.y = 40;
                    // drag handle (top bar)
                    android.view.View handle = new android.view.View(this);
                    android.graphics.drawable.GradientDrawable hb =
                            new android.graphics.drawable.GradientDrawable();
                    hb.setColor(0x99D8DCE6); hb.setCornerRadius(999f);
                    handle.setBackground(hb);
                    int hw=(int)(44*dm.density), hh=(int)(4*dm.density);
                    android.widget.FrameLayout.LayoutParams hlp =
                        new android.widget.FrameLayout.LayoutParams(hw,hh);
                    hlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    hlp.topMargin = (int)(8*dm.density);
                    root.addView(handle, hlp);
                    handle.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float sx,sy; int ox,oy;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; return true;
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                                lp.x=ox+(int)(e.getRawX()-sx);
                                lp.y=Math.max(0,oy+(int)(e.getRawY()-sy));
                                wm.updateViewLayout(root,lp); return true;
                            } return true;
                        }});
                    // invisible larger drag touch area (pill itself is small)
                    android.view.View dragArea = new android.view.View(this);
                    android.widget.FrameLayout.LayoutParams dlp =
                        new android.widget.FrameLayout.LayoutParams(
                            (int)(180*dm.density),(int)(36*dm.density));
                    dlp.gravity = android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL;
                    root.addView(dragArea, dlp);
                    dragArea.setOnTouchListener(new android.view.View.OnTouchListener(){
                        float sx,sy; int ox,oy;
                        public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){
                                sx=e.getRawX(); sy=e.getRawY(); ox=lp.x; oy=lp.y; return true;
                            } else if(e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                                lp.x=ox+(int)(e.getRawX()-sx);
                                lp.y=Math.max(0,oy+(int)(e.getRawY()-sy));
                                wm.updateViewLayout(root,lp); return true;
                            } return true;
                        }});
                    // four-corner resize
                    addCornerResize(root, lp, wm, dm, this::fitPanelVideo);
                    android.widget.TextView cx = new android.widget.TextView(this);
                    cx.setText(""); cx.setTextSize(10); cx.setTextColor(0xFFFFFFFF); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(60f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg =
                            new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f);
                    cx.setBackground(cbg);
                    int csz=(int)(13*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> {
                        // close stops media before the view goes away
                        panelKeepPlaying=false; panelHandler.removeCallbacks(panelKeepPlayingTick);
                        try{ if(panelVideo!=null) panelVideo.stopPlayback(); }catch(Throwable ignored){}
                        try{ if(panelWeb!=null){ panelWeb.loadUrl("about:blank"); panelWeb.onPause(); } }catch(Throwable ignored){}
                        pauseGeckoMedia(panelGeckoSession);
                        try { wm.removeView(root); } catch (Throwable ignored) {}
                        studyPanelOn=false;
                        panelView=null; panelText=null; panelImage=null; panelVideo=null; panelWeb=null; panelGecko=null; try{if(panelGeckoSession!=null)panelGeckoSession.close();}catch(Throwable ignored){} panelGeckoSession=null;
                    });
                    addPanelNumber(root, dm, 1); addMinimizeButton(root, root, dm, 1, lp, wm, b -> {
                        try{ if(panelGeckoSession!=null)
                            panelGeckoSession.setActive(!b); }
                        catch(Throwable ignored){}
                    });
                    panelNav=addPanelNav(root, () -> panelGeckoSession, panelGecko);
                    panelPlayBtn = new android.widget.TextView(this);
                    panelPlayBtn.setText("❚❚"); panelPlayBtn.setTextSize(13); panelPlayBtn.setTextColor(0xFF333333);
                    panelPlayBtn.setTextColor(0xFF111111); panelPlayBtn.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable pbg=new android.graphics.drawable.GradientDrawable();
                    pbg.setColor(0x00000000); pbg.setCornerRadius(999f); panelPlayBtn.setBackground(pbg);
                    int bsz=(int)(36*dm.density);
                    android.widget.FrameLayout.LayoutParams blp=new android.widget.FrameLayout.LayoutParams(bsz,bsz);
                    blp.gravity=android.view.Gravity.BOTTOM|android.view.Gravity.START;
                    blp.bottomMargin=(int)(10*dm.density); blp.leftMargin=(int)(10*dm.density);
                    panelPlayBtn.setVisibility(android.view.View.GONE);
                    panelPlayBtn.setElevation(30f);
                    root.addView(panelPlayBtn, blp);
                    panelPlayBtn.setOnClickListener(v -> { showPanelControls();
                        try{ if(panelVideo.isPlaying()){panelVideo.pause();panelPlayBtn.setText("▶");}
                             else{panelVideo.start();panelPlayBtn.setText("❚❚");} }catch(Throwable ignored){}
                    });
                    panelMuteBtn = new android.widget.TextView(this);
                    panelMuteBtn.setText("♪"); panelMuteBtn.setTextSize(16); panelMuteBtn.setTextColor(0xFF333333);
                    panelMuteBtn.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable mbg=new android.graphics.drawable.GradientDrawable();
                    mbg.setColor(0x00000000); mbg.setCornerRadius(999f); panelMuteBtn.setBackground(mbg);
                    android.widget.FrameLayout.LayoutParams mlp=new android.widget.FrameLayout.LayoutParams(bsz,bsz);
                    mlp.gravity=android.view.Gravity.BOTTOM|android.view.Gravity.START;
                    mlp.bottomMargin=(int)(10*dm.density); mlp.leftMargin=(int)(50*dm.density);
                    panelMuteBtn.setVisibility(android.view.View.GONE);
                    panelMuteBtn.setElevation(30f);
                    root.addView(panelMuteBtn, mlp);
                    panelMuteBtn.setOnClickListener(v -> { showPanelControls();
                        panelMuted=!panelMuted;
                        try{ if(panelMp!=null) panelMp.setVolume(panelMuted?0f:1f,panelMuted?0f:1f); }catch(Throwable ignored){}
                        panelMuteBtn.setText(panelMuted?"✕":"♪");
                    });
                    addGlowBorder(root, cornerR, false);
                    root.lpRef = lp;
                    root.geckoRef = () -> panelGecko;
                    root.navRef = () -> panelNav;
                    panelView = root; panelLp = lp;
                    applyPanelRefresh(lp); wm.addView(root, lp);
                }
                if (panelView != null)
                    panelView.setVisibility(android.view.View.VISIBLE);
                if (yOff >= 0 && panelLp != null) {
                    panelLp.y = yOff;
                    try { wm.updateViewLayout(panelView, panelLp); } catch (Throwable ignored) {}
                }
                boolean studyTextMode = url.isEmpty() && videoUrl.isEmpty() && videoPath.isEmpty() && imgB64.isEmpty();
                if(panelScroll!=null) panelScroll.setVisibility(studyTextMode
                        ? android.view.View.VISIBLE : android.view.View.GONE);
                panelText.setText(studyTextMode ? text : "");
                try {
                    if (!url.isEmpty()) {
                        panelKeepPlaying=false; panelHandler.removeCallbacks(panelKeepPlayingTick);
                        panelImage.setVisibility(android.view.View.GONE);
                        panelVideo.stopPlayback(); panelVideo.setVisibility(android.view.View.GONE);
                        if(panelPlayBtn!=null)panelPlayBtn.setVisibility(android.view.View.GONE);
                        if(panelMuteBtn!=null)panelMuteBtn.setVisibility(android.view.View.GONE);
                        if(panelGecko==null){ panelGeckoSession=newPanelGeckoSession("left");
                            panelGecko=makePanelGecko(panelGeckoSession);
                            ((android.widget.FrameLayout)panelView).addView(panelGecko,3,
                                panelContentLp());
                            bindPanelNav(panelGecko, panelNav); }
                        setPanelWebVisible(panelGecko,true);
                        panelGeckoSession.setActive(true);
                        panelGeckoSession.loadUri(normalizePanelUrl(url));
                    } else if (!videoUrl.isEmpty()) {
                        panelImage.setVisibility(android.view.View.GONE);
                        panelVideo.stopPlayback(); panelVideo.setVisibility(android.view.View.GONE);
                        if(panelPlayBtn!=null)panelPlayBtn.setVisibility(android.view.View.GONE);
                        if(panelMuteBtn!=null)panelMuteBtn.setVisibility(android.view.View.GONE);
                        setPanelWebVisible(panelGecko,true);
                        if(panelView!=null) panelView.setVisibility(android.view.View.VISIBLE);
                        panelKeepPlaying = keepPlaying; panelSound = sound;
                        try{
                            if(false){ android.content.Intent pi=new android.content.Intent(ServerService.this, PanelActivity.class);
                            pi.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                            pi.putExtra("url", videoUrl); pi.putExtra("sound", sound);
                            startActivity(pi); }
                        }catch(Throwable ignored){}
                        try{
                            if(panelSession==null) panelSession=new android.media.session.MediaSession(ServerService.this,"reflex-panel");
                            panelSession.setPlaybackState(new android.media.session.PlaybackState.Builder()
                                .setState(android.media.session.PlaybackState.STATE_PLAYING,0,1f)
                                .setActions(android.media.session.PlaybackState.ACTION_PLAY|android.media.session.PlaybackState.ACTION_PAUSE).build());
                            panelSession.setActive(true);
                            android.media.AudioManager am=(android.media.AudioManager)getSystemService(AUDIO_SERVICE);
                            am.requestAudioFocus(new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                                .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                                .setOnAudioFocusChangeListener(fc->{}).build());
                        }catch(Throwable ignored){}
                        if(panelGeckoSession!=null) panelGeckoSession.loadUri(normalizePanelUrl(videoUrl));
                        panelHandler.removeCallbacks(panelKeepPlayingTick);
                        if(panelKeepPlaying) panelHandler.postDelayed(panelKeepPlayingTick, 1200);
                    } else if (!videoPath.isEmpty()) {
                        panelKeepPlaying=false; panelHandler.removeCallbacks(panelKeepPlayingTick);
                        if(panelGecko!=null){setPanelWebVisible(panelGecko,false);}
                        panelImage.setVisibility(android.view.View.GONE);
                        panelVideo.setVisibility(android.view.View.VISIBLE);
                        showPanelControls();
                        panelVideo.setVideoPath(videoPath);
                        panelVideo.setOnPreparedListener(mp -> { mp.setLooping(true);
                            panelMp=mp; panelVidW=mp.getVideoWidth(); panelVidH=mp.getVideoHeight();
                            if(panelMuted) mp.setVolume(0f,0f);
                            fitPanelVideo();
                            panelVideo.start();
                            if(panelPlayBtn!=null) panelPlayBtn.setText("❚❚"); });
                    } else if (!imgB64.isEmpty()) {
                        if(panelGecko!=null){setPanelWebVisible(panelGecko,false);}
                        panelVideo.stopPlayback();
                        panelVideo.setVisibility(android.view.View.GONE);
                        if(panelPlayBtn!=null)panelPlayBtn.setVisibility(android.view.View.GONE);
                        if(panelMuteBtn!=null)panelMuteBtn.setVisibility(android.view.View.GONE);
                        byte[] ib = android.util.Base64.decode(imgB64, android.util.Base64.DEFAULT);
                        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(ib,0,ib.length);
                        panelBmpW=bmp.getWidth(); panelBmpH=bmp.getHeight();
                        panelImgZoom=1f; panelImgZoomTarget=1f; panelImgPanFrac=0.5f;
                        panelImage.setImageBitmap(bmp);
                        panelImage.post(this::applyPanelImageMatrix);
                        panelImage.setVisibility(android.view.View.VISIBLE);
                    } else {
                        if(panelGecko!=null){setPanelWebVisible(panelGecko,false);}
                        panelVideo.stopPlayback();
                        panelVideo.setVisibility(android.view.View.GONE);
                        panelImage.setVisibility(android.view.View.GONE);
                        panelImage.setImageBitmap(null);
                    }
                } catch (Throwable ignored) {}
                ((android.widget.ScrollView)((android.widget.FrameLayout)panelView)
                        .getChildAt(0)).scrollTo(0,0);
            } catch (Throwable ignored) {}
        });
        o.put("ok", true); o.put("panel", "shown"); return o;
    }
    private JSONObject closePanel() throws Exception {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                if (PanelActivity.instance != null) PanelActivity.instance.finish();
                hideBrowserPanel();
                hideThirdPanel();
                hideExtraPanel(0); hideExtraPanel(1); hideExtraPanel(2);
                hideCameraPanel();
                studyPanelOn = false;
                panelKeepPlaying=false;
                panelHandler.removeCallbacks(panelKeepPlayingTick);
                try{ if(panelVideo!=null) panelVideo.stopPlayback(); }
                catch(Throwable ignored){}
                try{ if(panelWeb!=null){ panelWeb.loadUrl("about:blank");
                    panelWeb.onPause(); } }catch(Throwable ignored){}
                pauseGeckoMedia(panelGeckoSession);
                if (panelView != null) {
                    ((android.view.WindowManager)getSystemService(WINDOW_SERVICE))
                        .removeView(panelView);
                    panelView = null; panelText = null; panelScroll = null; panelImage = null;
                    panelVideo = null; panelWeb = null; panelGecko = null;
                    try{ if(panelGeckoSession!=null) panelGeckoSession.close(); }
                    catch(Throwable ignored){}
                    panelGeckoSession = null;
                }
            } catch (Throwable ignored) {}
        });
        JSONObject o = new JSONObject(); o.put("ok", true); return o;
    }
    static String regenerateDeviceToken(Context ctx) {
        ctx.getSharedPreferences("reflex", MODE_PRIVATE).edit()
                .remove("device_token").apply();
        return deviceToken(ctx);
    }

    /** POST /stroke {strokes:[{points:[[x,y],...],duration_ms}],gap_ms}
     *  Whole page of handwriting in ONE request: tablet plays every
     *  curved stroke sequentially, stop generation honoured between
     *  strokes. Response is chunked NDJSON: a progress line every 20
     *  strokes keeps bytes flowing so the Tailscale proxy idle timeout
     *  (~30 s, the 2026-12-26 disconnect fault) cannot kill a long
     *  batch mid-page; the last line is the final result.
     *  Bounded: max 5000 strokes, 2000 points/stroke. Over the cap is
     *  an honest error, never silent truncation (old cap was 400). */
    private void strokeBatchStream(ReflexAccessibilityService a11y,
                                   JSONObject req, OutputStream out)
            throws Exception {
        String head = "HTTP/1.1 200 OK\r\nContent-Type: application/x-ndjson"
                + "\r\nTransfer-Encoding: chunked"
                + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();
        JSONObject o = new JSONObject();
        org.json.JSONArray strokes = req.optJSONArray("strokes");
        if (a11y == null || strokes == null || strokes.length() == 0
                || strokes.length() > 5000) {
            o.put("ok", false);
            o.put("error", a11y == null ? "accessibility off"
                    : strokes == null || strokes.length() == 0 ? "no strokes"
                    : "too many strokes: " + strokes.length() + " > 5000");
            o.put("strokes_done", 0); o.put("strokes_failed", 0);
            o.put("strokes_total", strokes == null ? 0 : strokes.length());
            writeNdjsonChunk(out, o.toString() + "\n");
            writeNdjsonChunk(out, null);
            return;
        }
        long gap = Math.max(0, Math.min(500, req.optLong("gap_ms", 60)));
        long gen = stopGen.get();
        long t0 = System.currentTimeMillis();
        long lastProgress = t0;
        int done = 0, failed = 0;
        int n = strokes.length();
        for (int i = 0; i < n; i++) {
            if (stopGen.get() != gen) break;
            JSONObject st = strokes.optJSONObject(i);
            if (st == null) { failed++; continue; }
            org.json.JSONArray pts = st.optJSONArray("points");
            if (pts == null || pts.length() < 2) { failed++; continue; }
            int m = Math.min(pts.length(), 2000);
            float[][] arr = new float[m][2];
            boolean bad = false;
            for (int j = 0; j < m; j++) {
                org.json.JSONArray pt = pts.optJSONArray(j);
                if (pt == null || pt.length() < 2) { bad = true; break; }
                arr[j][0] = (float) pt.optDouble(0);
                arr[j][1] = (float) pt.optDouble(1);
            }
            if (bad) { failed++; continue; }
            long dur = Math.max(20, Math.min(10000,
                    st.optLong("duration_ms", 300)));
            if (a11y.gesturePath(arr, dur)) { done++; strokeCount.incrementAndGet(); }
            else failed++;
            if (gap > 0 && i + 1 < n) Thread.sleep(gap);
            long now = System.currentTimeMillis();
            if ((i + 1) % 20 == 0 || now - lastProgress > 2000) {
                lastProgress = now;
                JSONObject pr = new JSONObject();
                pr.put("progress", true);
                pr.put("strokes_done", done);
                pr.put("strokes_total", n);
                pr.put("ms", now - t0);
                writeNdjsonChunk(out, pr.toString() + "\n");
            }
        }
        o.put("ok", failed == 0 && done == n);
        o.put("strokes_done", done); o.put("strokes_failed", failed);
        o.put("strokes_total", n);
        o.put("ms", System.currentTimeMillis() - t0);
        o.put("stopped", stopGen.get() != gen);
        writeNdjsonChunk(out, o.toString() + "\n");
        writeNdjsonChunk(out, null);
    }

    private void writeNdjsonChunk(OutputStream out, String s) throws Exception {
        if (s == null) {
            out.write("0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        } else {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            out.write((Integer.toHexString(b.length) + "\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(b);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.flush();
    }

    private JSONObject healthJson(ReflexAccessibilityService a11y) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true); o.put("version", VERSION); o.put("display_refresh_rate", currentRefreshRate()); o.put("ad_blocking", adBlocking());
        o.put("stream", "/stream"); o.put("lines", "/lines");
        o.put("instant", "/instant");
        o.put("fast_dispatch", "/fast");
        o.put("router", "/router"); o.put("tablet_router", "/tablet_router");
        o.put("targets", "/targets");
        o.put("tap_target", "/tap_target"); o.put("steps", "/steps");
        o.put("early_scan", "/early_scan");
        o.put("plan2", "/plan2");
        o.put("diff", "/diff");
        o.put("route", "/route");
        o.put("future_tap", "/future_tap");
        o.put("panel_paste", "/panel_paste");
        o.put("task_stream", "/task_stream");
        o.put("preopen", "/preopen");
        o.put("wait_text", "/wait_text");
        o.put("stop", "/stop"); o.put("stroke", "/stroke");
        o.put("subtitle", "/subtitle");
        o.put("subtitle_visible", subtitleView != null
                && (subtitleUntil == 0
                    || subtitleUntil > System.currentTimeMillis()));
        o.put("subtitle_text", subtitleCurrentText);
        o.put("voice_mode", voiceMode());
        o.put("listen_enabled", listenEnabled());
        o.put("listen_state", listenState);
        o.put("listen_lang", listenLang());
        o.put("mic_permission", micPermissionGranted());
        o.put("voice_queue_size", voiceQueue.size());
        o.put("voice_last_text", voiceLastText);
        o.put("voice_last_at", voiceLastAt);
        o.put("last_user_touch_at", ReflexAccessibilityService.lastUserTouchAt);
        o.put("port", PORT); o.put("mcp", "/mcp");
        o.put("auto_start", autoStart());
        o.put("auth_enabled", authEnabled());
        o.put("bind_mode", prefStr("bind_mode", "network"));
        o.put("bind_ip", prefStr("bind_ip", ""));
        o.put("device_slug", prefStr("device_slug", ""));
        o.put("public_url", prefStr("public_url", ""));
        o.put("storage_write", prefBool(this, "storage_write", false));
        o.put("storage_delete", prefBool(this, "storage_delete", false));
        o.put("shell_running", shellRunning.get());
        o.put("privacy_mode", privacyMode());
        o.put("brain", brainJson(this));
        JSONObject fast = new JSONObject();
        fast.put("streaming", fastStreaming());
        fast.put("stream_active", streamActive.get());
        fast.put("stream_frames_sent", streamFramesSent.get());
        fast.put("stream_last_frame_at", streamLastFrameAt);
        fast.put("lines", fastLines());
        fast.put("lines_active", linesActive.get());
        fast.put("lines_executed", linesExecuted.get());
        fast.put("instant", fastInstant());
        fast.put("instant_count", instantCount.get());
        fast.put("safety_gate", safetyGate());
        fast.put("risky_blocked", riskyBlocked.get());
        fast.put("pause_on_touch", pauseOnTouch());
        fast.put("dry_run_default", dryRunDefault());
        fast.put("early_start", listenEnabled());
        fast.put("early_start_reason", listenEnabled()
                ? "Reflex Listen on: Bengali + English speech queued at /voice/next"
                : "Reflex Listen off (Settings > General > Listen)");
        fast.put("last_stop_at", lastStopAt);
        fast.put("hidden_display", hiddenDisplayEnabled());
        fast.put("hidden_prewarm", hiddenPrewarm());
        fast.put("screen_settle", screenSettleEnabled());
        fast.put("hidden_cleanup", hiddenCleanup());
        fast.put("fast_text_nodes", fastTextNodes());
        fast.put("tablet_router", tabletRouterEnabled());
        fast.put("fast_policy", fastPolicy());
        fast.put("blocked_slow_requests", fastBlocks.get());
        fast.put("last_dispatch_ms", lastRouteMs);
        fast.put("tablet_router_simple_count", tabletSimpleCount.get());
        fast.put("tablet_router_hard_count", tabletHardCount.get());
        fast.put("medium_router", mediumRouterEnabled());
        fast.put("stroke_engine", strokeEngineEnabled());
        fast.put("stroke_count", strokeCount.get());
        fast.put("tablet_router_medium_count", tabletMediumCount.get());
        fast.put("tablet_router_medium_actions", tabletMediumActions.get());
        fast.put("tablet_router_medium_last_rule", tabletMediumLastRule);
        fast.put("tablet_router_last_decision", tabletRouterLastDecision);
        fast.put("tablet_router_last_reason", tabletRouterLastReason);
        fast.put("tablet_router_last_command", tabletRouterLastCommand);
        fast.put("tablet_router_last_decision_ms", tabletRouterLastDecisionMs);
        fast.put("tablet_router_last_at", tabletRouterLastAt);
        fast.put("instant_router", instantRouter());
        fast.put("router_count", routerCount.get());
        fast.put("numbered_targets", numberedTargets());
        fast.put("targets_count", targetsCount.get());
        fast.put("step_stream", stepStream());
        fast.put("step_stream_count", stepStreamCount.get());
        fast.put("early_scan", earlyScan());
        fast.put("early_scan_count", earlyScanCount.get());
        fast.put("early_snapshot_age_ms", earlySnapshotAt == 0 ? -1
                : System.currentTimeMillis() - earlySnapshotAt);
        fast.put("scan_budget", scanBudget());
        fast.put("scan_cap", ReflexAccessibilityService.scanCapNodes);
        fast.put("scan_deadline_ms", ReflexAccessibilityService.scanDeadlineMs);
        fast.put("scan_pruned", ReflexAccessibilityService.lastScanPruned);
        fast.put("scan_truncated", ReflexAccessibilityService.lastScanTruncated);
        fast.put("future_tap", futureTap());
        fast.put("future_tap_count", futureTapCount.get());
        fast.put("panel_paste", panelPaste());
        fast.put("panel_paste_count", panelPasteCount.get());
        fast.put("panel_paste_last_at", panelPasteLastAt);
        fast.put("panel_paste_last_cell", panelPasteLastCell);
        fast.put("future_tap_last_at", futureTapLastAt);
        fast.put("streamed_plan", fastLines());
        fast.put("loop_rescue_count", selfRescueCount.get());
        fast.put("loop_rescue_last", selfRescueLast);
        fast.put("browser_panel_on", browserPanelOn);
        fast.put("browser_panel_error", browserPanelError);
        fast.put("self_rescue_count", selfRescueCount.get());
        fast.put("self_rescue_last", selfRescueLast);
        fast.put("self_rescue_last_at", selfRescueLastAt);
        fast.put("preopen_ready", preopenEnabled());
        fast.put("preopen_count", preopenCount.get());
        fast.put("preopen_last", preopenLast);
        fast.put("preopen_last_at", preopenLastAt);
        fast.put("task_stream", taskStreamEnabled());
        fast.put("task_stream_running", taskStreamRunning);
        fast.put("task_stream_id", taskStreamId);
        fast.put("task_stream_frames", taskStreamFrames.get());
        fast.put("task_stream_changed_frames", taskStreamChanged.get());
        fast.put("task_stream_started_at", taskStreamStartedAt);
        fast.put("stream_last_frame_age_ms", streamLastFrameAt == 0 ? -1
                : System.currentTimeMillis() - streamLastFrameAt);
        fast.put("plan2", plan2Enabled());
        fast.put("plan2_count", plan2Count.get());
        fast.put("plan2_active", plan2Active.get());
        fast.put("plan2_last_ms", plan2LastMs);
        fast.put("plan2_last_result", plan2LastResult);
        fast.put("plan2_last_at", plan2LastAt);
        fast.put("diff_count", diffCount.get());
        fast.put("guarded_chunk", prefBool(this, "guarded_chunk", true));
        fast.put("ocr_targets", prefBool(this, "ocr_targets", true));
        fast.put("chunk_count", chunkCount.get());
        fast.put("chunk_abort_count", chunkAbortCount.get());
        fast.put("chunk_steps_count", chunkStepsCount.get());
        fast.put("ocr_targets_count", ocrTargetsCount.get());
        fast.put("live_stream", liveStreamEnabled());
        fast.put("live_stream_active", LiveStream.active());
        fast.put("live_stream_granted", LiveStream.granted);
        fast.put("live_stream_frames", LiveStream.framesCaptured.get());
        fast.put("live_stream_changed", LiveStream.framesChanged.get());
        fast.put("live_stream_served", LiveStream.framesServed.get());
        fast.put("live_stream_fps", LiveStream.fps());
        fast.put("live_stream_max_fps", LiveStream.MAX_FPS);
        fast.put("live_stream_skipped", LiveStream.framesSkipped.get());
        fast.put("live_stream_age_ms", LiveStream.latestAgeMs());
        fast.put("live_stream_error", LiveStream.lastError);
        fast.put("live_stream_paused", LiveStream.paused);
        fast.put("live_stream_pause_count", LiveStream.pauseCount.get());
        fast.put("live_stream_resume_count", LiveStream.resumeCount.get());
        fast.put("live_stream_idle_pause_ms", LiveStream.IDLE_PAUSE_MS);
        fast.put("live_stream_last_used_age_ms", LiveStream.lastUsedAgeMs());
        fast.put("live_stream_last_resume_ms", LiveStream.lastResumeMs);
        fast.put("live_stream_grant_lost_count", LiveStream.grantLostCount.get());
        fast.put("live_stream_grant_prompt_count", LiveStream.grantPromptCount.get());
        fast.put("live_stream_last_grant_lost_at", LiveStream.lastGrantLostAt);
        fast.put("route_memory", routeMemoryEnabled());
        fast.put("logo_stop", logoStopEnabled());
        fast.put("logo_stop_count", logoStopCount.get());
        fast.put("logo_stop_last_at", logoStopLastAt);
        fast.put("exec_active", execActive());
        fast.put("stop_generation", stopGen.get());
        fast.put("diff_last_ms", diffLastMs);
        fast.put("diff_seq", diffSeq);
        fast.put("guard_count", guardCount.get());
        fast.put("guard_last", guardLast);
        fast.put("route_save_count", routeSaveCount.get());
        fast.put("route_replay_count", routeReplayCount.get());
        fast.put("route_miss_count", routeMissCount.get());
        fast.put("live_eye_count", liveEyeCount.get());
        fast.put("guard_watch_count", guardWatchCount.get());
        fast.put("guard_watch_fired", guardWatchFired.get());
        fast.put("task_watch_active", taskWatchActive);
        fast.put("event_seq", ReflexAccessibilityService.eventSeq.get());
        fast.put("site_search", siteSearch());
        fast.put("site_search_count", siteSearchCount.get());
        fast.put("small_prompt", smallPrompt());
        fast.put("mcp_gate_blocks", mcpGateBlocks.get());
        fast.put("screenshot_quota", mcpQuota("screenshot", 2, 600000));
        fast.put("emergency_quota",
                mcpQuota("screenshot_emergency", 3, 600000));
        fast.put("emergency_shots_total", mcpEmergencyShots.get());
        fast.put("last_emergency", mcpLastEmergency);
        fast.put("a11y_prewarm", a11yPrewarm());
        fast.put("a11y_warm_ms", ReflexAccessibilityService.a11yWarmMs);
        fast.put("adaptive_settle", adaptiveSettle());
        fast.put("settle_quiet_ms", settleQuietMs);
        fast.put("last_node_read_ms", ReflexAccessibilityService.lastNodeReadMs);
        fast.put("hidden_status", HiddenDisplay.statusText());
        fast.put("cursor_overlay", CursorOverlay.enabled(this));
        fast.put("cursor_shows", CursorOverlay.showCount);
        fast.put("cursor_visible", CursorOverlay.visible);
        fast.put("cursor_hand", CursorOverlay.lastHand);
        fast.put("cursor_fps", CursorOverlay.measuredFps);
        fast.put("cursor_last_at", CursorOverlay.lastShowAt);
        o.put("hidden", HiddenDisplay.statusJson());
        o.put("fast_mode", fast);
        JSONObject tools = new JSONObject();
        tools.put("shell", toolShell()); tools.put("elevated", toolElevated());
        tools.put("files", toolFiles()); tools.put("clipboard", toolClipboard());
        o.put("tools", tools);
        o.put("shizuku", shizukuJson());
        o.put("accessibility", a11y != null);
        o.put("package", a11y == null ? "" : a11y.foregroundPackage);
        return o;
    }

    private static android.graphics.Bitmap cachedBmp;
    private static long cachedBmpAt;
    private static final Object captureLock = new Object();
    private JSONObject ocrJson(ReflexAccessibilityService a11y) throws Exception {
        long t0 = System.currentTimeMillis();
        android.graphics.Bitmap bmp;
        synchronized (captureLock) {
            if (cachedBmp == null || System.currentTimeMillis() - cachedBmpAt > 300) {
                cachedBmp = a11y.screenshotBitmap();
                cachedBmpAt = System.currentTimeMillis();
            }
            bmp = cachedBmp;
        }
        OcrEngine.Result r = OcrEngine.ocr(bmp, 0, 0);
        r.json.put("total_ms", System.currentTimeMillis() - t0);
        r.json.put("width", bmp.getWidth());
        r.json.put("height", bmp.getHeight());
        return r.json;
    }

    // ---------- v8 MCP server (POST /mcp, JSON-RPC 2.0) ----------
    // Streamable-HTTP style, stateless: same bearer token as HTTP routes.
    // initialize / ping / tools/list / tools/call; notifications get 202.
    // No public tunnel: reach it over Tailscale, token is the Access layer
    // (replaces ARC Tunnel/OAuth/HTTPS). GET /mcp (SSE) is not offered.
    private void handleMcpHttp(String method, String body, OutputStream out,
                               boolean keepAlive) throws Exception {
        if (!method.equals("POST")) {
            respondJson(out, 405, rpcError(null, -32600,
                    "MCP endpoint is POST only (no SSE stream)"), keepAlive);
            return;
        }
        Object parsed;
        try {
            String t = body == null ? "" : body.trim();
            parsed = t.startsWith("[") ? new JSONArray(t) : new JSONObject(t);
        } catch (Exception e) {
            respondJson(out, 400, rpcError(null, -32700, "parse error: " + e), keepAlive);
            return;
        }
        if (parsed instanceof JSONArray) { // tolerate batch even though spec dropped it
            JSONArray arr = (JSONArray) parsed, replies = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = handleRpc(arr.optJSONObject(i));
                if (r != null) replies.put(r);
            }
            if (replies.length() == 0) respond(out, 202, "application/json", new byte[0], keepAlive);
            else respond(out, 200, "application/json",
                    replies.toString().getBytes(StandardCharsets.UTF_8), keepAlive);
            return;
        }
        JSONObject reply = handleRpc((JSONObject) parsed);
        if (reply == null) respond(out, 202, "application/json", new byte[0], keepAlive);
        else respondJson(out, 200, reply, keepAlive);
    }

    private JSONObject rpcError(Object id, int code, String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("jsonrpc", "2.0");
            o.put("id", id == null ? JSONObject.NULL : id);
            JSONObject e = new JSONObject();
            e.put("code", code); e.put("message", msg);
            o.put("error", e);
        } catch (Exception ignored) {}
        return o;
    }

    private JSONObject rpcResult(Object id, JSONObject result) throws Exception {
        JSONObject o = new JSONObject();
        o.put("jsonrpc", "2.0");
        o.put("id", id == null ? JSONObject.NULL : id);
        o.put("result", result);
        return o;
    }

    /** Returns null for notifications (no id) -> HTTP 202, no body. */
    private JSONObject handleRpc(JSONObject req) {
        if (req == null) return rpcError(null, -32600, "invalid request");
        Object id = req.has("id") ? req.opt("id") : null;
        boolean notification = !req.has("id");
        String method = req.optString("method", "");
        JSONObject params = req.optJSONObject("params");
        if (params == null) params = new JSONObject();
        try {
            switch (method) {
                case "initialize": {
                    JSONObject ci = params.optJSONObject("clientInfo");
                    if (ci != null) {
                        lastMcpClient = ci.optString("name", "");
                        // Persist: a long-lived MCP session may not
                        // re-initialize after Reflex restarts/updates,
                        // but its later tools/call must still be
                        // attributable to that authenticated client.
                        setPrefStr(this, "mcp_last_client", lastMcpClient);
                        setPrefLong(this, "mcp_last_client_at",
                                System.currentTimeMillis());
                    }
                    JSONObject r = new JSONObject();
                    r.put("protocolVersion",
                            params.optString("protocolVersion", "2025-03-26"));
                    JSONObject caps = new JSONObject();
                    caps.put("tools", new JSONObject());
                    r.put("capabilities", caps);
                    JSONObject info = new JSONObject();
                    info.put("name", "muse-reflex"); info.put("version", VERSION);
                    r.put("serverInfo", info);
                    r.put("instructions", "Muse Reflex: fast local hands/eyes on the "
                            + "user's Android device. Prefer screen_text, then plan "
                            + "batches; screenshot/ocr only when visual content matters. "
                            + "Human-rate tap guard applies unless fast=true (tests only).");
                    return notification ? null : rpcResult(id, r);
                }
                case "notifications/initialized":
                case "notifications/cancelled":
                    return null;
                case "ping":
                    return notification ? null : rpcResult(id, new JSONObject());
                case "tools/list": {
                    JSONObject r = new JSONObject();
                    r.put("tools", mcpTools());
                    return notification ? null : rpcResult(id, r);
                }
                case "tools/call": {
                    JSONObject r = mcpCall(params.optString("name", ""),
                            params.optJSONObject("arguments"));
                    return notification ? null : rpcResult(id, r);
                }
                default:
                    return notification ? null
                            : rpcError(id, -32601, "method not found: " + method);
            }
        } catch (Throwable e) {
            return notification ? null : rpcError(id, -32603, "internal error: " + e);
        }
    }

    private JSONObject toolDef(String name, String desc, JSONObject schema)
            throws Exception {
        JSONObject t = new JSONObject();
        t.put("name", name); t.put("description", desc);
        t.put("inputSchema", schema);
        return t;
    }

    /** Tiny JSON-Schema builder: props = name,type,description triples. */
    private JSONObject schema(String[] required, String... props) throws Exception {
        JSONObject s = new JSONObject();
        s.put("type", "object");
        JSONObject p = new JSONObject();
        for (int i = 0; i + 2 < props.length; i += 3) {
            JSONObject prop = new JSONObject();
            prop.put("type", props[i + 1]);
            prop.put("description", props[i + 2]);
            p.put(props[i], prop);
        }
        s.put("properties", p);
        if (required != null && required.length > 0)
            s.put("required", new JSONArray(java.util.Arrays.asList(required)));
        return s;
    }


    /** 10.101 MCP fast upgrade (Antigravity/Codex): compact screen
     *  read - labels + centres only, no full node tree to parse. */
    private JSONObject compactScreen(JSONObject sj, int maxNodes)
            throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", !sj.has("error"));
        o.put("package", sj.optString("package", ""));
        JSONArray nodes = sj.optJSONArray("nodes");
        StringBuilder sb = new StringBuilder();
        int count = 0;
        if (nodes != null) for (int i = 0; i < nodes.length()
                && count < maxNodes; i++) {
            JSONObject n = nodes.optJSONObject(i);
            if (n == null) continue;
            String label = n.optString("text", "").trim();
            if (label.isEmpty())
                label = n.optString("contentDescription", "").trim();
            boolean click = n.optBoolean("clickable", false);
            boolean edit = n.optString("className", "").endsWith("EditText");
            if (label.isEmpty() && !click && !edit) continue;
            JSONArray b = n.optJSONArray("bounds");
            if (b == null || b.length() < 4) continue;
            if (label.length() > 100) label = label.substring(0, 100);
            sb.append(label.replace("|", "/").replace("\n", " "))
              .append("|").append((b.optInt(0) + b.optInt(2)) / 2)
              .append(",").append((b.optInt(1) + b.optInt(3)) / 2)
              .append(edit ? "|edit" : click ? "|click" : "")
              .append("\n");
            count++;
        }
        o.put("count", count);
        o.put("labels", sb.toString());
        return o;
    }

    /** Attach compact next-state to an action result so the calling
     *  brain needs no extra screen_text turn to verify/decide. */
    private JSONObject withNext(JSONObject o,
            ReflexAccessibilityService a11y, JSONObject args)
            throws Exception {
        if (o != null && a11y != null
                && (args == null || args.optBoolean("include_next", true))) {
            try {
                o.put("next_state", applyPrivacy(
                        compactScreen(a11y.screenJson(), 80)));
            } catch (Throwable ignored) {}
        }
        return o;
    }

    /** Stroke batch for MCP (non-streaming twin of /stroke). */
    private JSONObject strokeMcp(ReflexAccessibilityService a11y,
            JSONObject req) throws Exception {
        JSONObject o = new JSONObject();
        JSONArray strokes = req.optJSONArray("strokes");
        if (!strokeEngineEnabled()) {
            o.put("ok", false);
            o.put("error", "stroke engine is OFF (Fast Mode)");
            return o;
        }
        if (strokes == null || strokes.length() == 0
                || strokes.length() > 5000) {
            o.put("ok", false);
            o.put("error", strokes == null || strokes.length() == 0
                    ? "no strokes" : "too many strokes > 5000");
            o.put("strokes_done", 0);
            o.put("strokes_total", strokes == null ? 0 : strokes.length());
            return o;
        }
        long gap = Math.max(0, Math.min(500, req.optLong("gap_ms", 60)));
        long gen = stopGen.get();
        long t0 = System.currentTimeMillis();
        int done = 0, failed = 0, n = strokes.length();
        for (int i = 0; i < n; i++) {
            if (stopGen.get() != gen) break;
            JSONObject st = strokes.optJSONObject(i);
            JSONArray pts = st == null ? null : st.optJSONArray("points");
            if (pts == null || pts.length() < 2) { failed++; continue; }
            int m = Math.min(pts.length(), 2000);
            float[][] arr = new float[m][2];
            boolean bad = false;
            for (int j = 0; j < m; j++) {
                JSONArray pt = pts.optJSONArray(j);
                if (pt == null || pt.length() < 2) { bad = true; break; }
                arr[j][0] = (float) pt.optDouble(0);
                arr[j][1] = (float) pt.optDouble(1);
            }
            if (bad) { failed++; continue; }
            long dur = Math.max(20, Math.min(10000,
                    st.optLong("duration_ms", 300)));
            if (a11y.gesturePath(arr, dur)) {
                done++; strokeCount.incrementAndGet();
            } else failed++;
            if (gap > 0 && i + 1 < n) Thread.sleep(gap);
        }
        o.put("ok", failed == 0 && done == n);
        o.put("strokes_done", done); o.put("strokes_failed", failed);
        o.put("strokes_total", n);
        o.put("ms", System.currentTimeMillis() - t0);
        o.put("stopped", stopGen.get() != gen);
        return o;
    }

    private JSONArray mcpTools() throws Exception {
        JSONArray tools = new JSONArray();
        tools.put(toolDef("health",
                "Server/accessibility/Shizuku status, version, tool toggles, privacy mode",
                schema(null)));
        tools.put(toolDef("fast_dispatch",
                "Prefer for a single Android command. Hard requests return targets for planning. Never repeat an executed command. Result includes compact next_state (package+labels) unless include_next=false - verify from it, do not re-read screen.",
                schema(new String[]{"command"}, "command", "string", "One explicit command",
                        "dry_run", "boolean", "Classify without execution",
                        "include_context", "boolean", "Attach targets on planner handoff",
                        "include_next", "boolean", "Attach compact next_state (default true)")));
        tools.put(toolDef("screen_text",
                "Accessibility text nodes, COMPACT by default (labels+centres). Full node tree only with full=true. Duplicate reads within 8s are gate-blocked.",
                schema(null, "full", "boolean", "Full node tree (slow, avoid)",
                        "max_nodes", "integer", "Compact cap, default 120")));
        tools.put(toolDef("targets",
                "Numbered tappable targets in ONE read (compact by default, OCR pseudo-targets auto-merged on sparse/canvas screens). Tap with tap_target n or tap_text. Prefer this over screen_text+screenshot for planning.",
                schema(null, "cap", "integer", "Max targets, default 120",
                        "compact", "boolean", "Compact text form (default true)",
                        "ocr", "boolean", "Force OCR pseudo-targets",
                        "auto_ocr", "boolean", "OCR when sparse (default true)")));
        tools.put(toolDef("tap_target",
                "Tap numbered target n from the last targets call (label rechecked live; mismatch rescues by name or fails, never blind). Result includes next_state.",
                schema(new String[]{"n"}, "n", "integer", "Target number",
                        "expect_name", "string", "Expected label guard",
                        "include_next", "boolean", "Attach next_state (default true)")));
        tools.put(toolDef("plan2",
                "Guarded batch executor: 3-8 predictable steps in ONE call, on-tablet preconditions (pre.must_have), wait_text readiness, expect_text outcomes, popup guard, problem packet on miss. Ops: open_app, open_url, tap_name, tap_target, tap_xy, type (set_text; NOT for Slides canvas - use clipboard_set + shell elevated input keyevent 279), key, swipe, scroll, wait_text, wait_ms (<500), if_text, shell, clipboard_set. Result includes events + next_state.",
                schema(new String[]{"steps"}, "steps", "array", "array of step objects",
                        "chunk", "boolean", "Guarded chunk mode (recommended)",
                        "deadline_ms", "integer", "default 60000",
                        "plan_id", "string", "optional id",
                        "include_next", "boolean", "Attach next_state (default true)")));
        tools.put(toolDef("future_tap",
                "Wait for a label to appear and tap it the moment it lands (no polling turns). Result includes next_state.",
                schema(new String[]{"text"}, "text", "string", "label to wait for and tap",
                        "timeout_ms", "integer", "default 10000",
                        "include_next", "boolean", "Attach next_state (default true)")));
        tools.put(toolDef("early_scan",
                "Cheap warmed snapshot: foreground package + labels, for start-state check without a full read.",
                schema(null)));
        tools.put(toolDef("diff",
                "What changed since last diff call: added/removed/changed labels + compact targets from same snapshot. Use instead of re-reading whole screen after an action.",
                schema(null, "cap", "integer", "Max entries, default 80",
                        "reset", "boolean", "Reset baseline")));
        tools.put(toolDef("route",
                "Route Memory: action=list|save|replay|delete. Replay a verified saved workflow with on-device checks and zero re-deciding. Save every successful multi-step workflow.",
                schema(null, "action", "string", "list|save|replay|delete",
                        "name", "string", "route name",
                        "steps", "array", "steps for save",
                        "end_must_have", "array", "labels that must exist at end")));
        tools.put(toolDef("stroke",
                "Handwriting/drawing stroke batch in ONE call: strokes=[{points:[[x,y]...],duration_ms}], gap_ms. Whole line/page at once, never per-letter.",
                schema(new String[]{"strokes"}, "strokes", "array", "stroke objects",
                        "gap_ms", "integer", "gap between strokes, default 60")));
        tools.put(toolDef("screenshot",
                "JPEG screenshot as image content, normal quota 2 per 10 min (result reports remaining quota + reset). Emergency: emergency=true + emergency_reason>=12 grants +3 per 10 min audit-logged, only when router/targets/live_frame cannot read a genuinely visual step. Optional w/q and crop x1/y1/x2/y2 "
                        + "in device coordinates. Blocked when Privacy Mode is on.",
                schema(null, "visual", "boolean", "Set true for visual work such as a chessboard or canvas",
                        "w", "integer", "max width (default 1000)",
                        "q", "integer", "JPEG quality (default 70)",
                        "x1", "integer", "crop left", "y1", "integer", "crop top",
                        "x2", "integer", "crop right", "y2", "integer", "crop bottom",
                        "emergency", "boolean", "User-approved emergency visual capture only after router/targets/live_frame cannot read it: +3 per 10 min, audit-logged",
                        "emergency_reason", "string", "Why genuinely visual and urgent, >=12 chars")));
        tools.put(toolDef("live_frame",
                "Live screen-stream frame as image content (supported streaming path, NOT screenshot). Requires visual=true. Gated: max 120 frames per 10 min per client; screenshot gate unchanged. Use for games/canvas where text cannot read the screen. If grant missing, returns grant_step and pops system dialog.",
                schema(null, "visual", "boolean", "Must be true: genuine visual/game work",
                        "w", "integer", "max width (default 900)",
                        "q", "integer", "JPEG quality (default 60)")));
        tools.put(toolDef("ocr",
                "SLOW PATH, gate-blocked unless visual=true (max 2 per 10 min). Prefer targets: OCR pseudo-targets auto-merge there.",
                schema(null, "visual", "boolean", "Genuine canvas/visual work only")));
        tools.put(toolDef("watch",
                "Long-poll until screen changes or timeout; returns COMPACT labels (full=true for nodes). Chess/game loop: watch -> decide -> plan, no file parse.",
                schema(null, "timeout_ms", "integer", "default 10000, max 120000",
                        "interval_ms", "integer", "poll interval, default 200")));
        tools.put(toolDef("plan",
                "Batch of steps executed locally: open_app{package}, tap_text{text}, "
                        + "tap_xy{x,y}, long_press_xy, swipe{x1,y1,x2,y2}, type_text{text}, "
                        + "key{action}, wait_text{text}, wait_ms{ms}, assert_text{text}. "
                        + "Each step may set timeout_ms, continue_on_error, fast (tests only). "
                        + "type_text is ACTION_SET_TEXT: it does NOT land in Google Slides/Docs web canvas - there use clipboard_set + shell elevated:true 'input keyevent 279'. "
                        + "Before typing verify foreground package is the target app, never ai.antigem. Result includes next_state.",
                schema(new String[]{"steps"}, "steps", "array", "array of step objects",
                        "include_next", "boolean", "Attach next_state (default true)")));
        tools.put(toolDef("tap_text",
                "Wait for UI text and tap it (or tap x,y / bounds centre)",
                schema(null, "text", "string", "text to find and tap",
                        "x", "integer", "tap x instead", "y", "integer", "tap y instead",
                        "timeout_ms", "integer", "wait timeout, default 5000",
                        "long_press", "boolean", "long-press instead of tap",
                        "include_next", "boolean", "Attach next_state (default true)")));
        tools.put(toolDef("find",
                "Find screen nodes matching text (substring, or exact=true)",
                schema(new String[]{"text"}, "text", "string", "text to find",
                        "exact", "boolean", "exact match")));
        tools.put(toolDef("wait_text",
                "Wait until text appears on screen",
                schema(new String[]{"text"}, "text", "string", "text to wait for",
                        "timeout_ms", "integer", "default 5000")));
        tools.put(toolDef("open_app",
                "Launch an app by package id",
                schema(new String[]{"package"}, "package", "string",
                        "e.g. com.android.chrome")));
        tools.put(toolDef("key",
                "Global key: back/home/recents/notifications/quick_settings/"
                        + "power_dialog/lock_screen/take_screenshot",
                schema(new String[]{"action"}, "action", "string", "key action")));
        tools.put(toolDef("subtitle",
                "Subtitle-only reply mode (no Listen needed): pop text in the top subtitle pill. The user taps the pill to open a Telegram-style narrow rounded reply box at the top; his typed reply queues for voice_next. duration_ms 0 "
                        + "= sticky, omitted = auto from length, clear=true hides.",
                schema(null, "text", "string", "subtitle text to show",
                        "duration_ms", "integer", "0 sticky, max 60000",
                        "clear", "boolean", "hide the bubble")));
        tools.put(toolDef("listen",
                "Reflex Listen on/off (Bengali + English speech to text, "
                        + "queued for Muse). enabled=true/false, lang "
                        + "bn-IN+en-IN (both), bn-IN or en-IN. No arg = status.",
                schema(null, "enabled", "boolean", "turn listen on/off",
                        "lang", "string", "bn-IN+en-IN | bn-IN | en-IN")));
        tools.put(toolDef("voice_next",
                "User subtitle replies queued since an id (tap subtitle, type, Send). Poll after showing a subtitle; treat each reply as a user instruction and act on it. No Listen/redirect.",
                schema(null, "since", "integer", "last seen voice id")));
        if (toolShell()) tools.put(toolDef("shell",
                "Shell command (app uid; elevated=true via Shizuku uid 2000 if granted)",
                schema(new String[]{"command"}, "command", "string", "sh -c command",
                        "elevated", "boolean", "run via Shizuku",
                        "timeout_ms", "integer", "default 30000, max 120000",
                        "workdir", "string", "default /data/local/tmp")));
        if (toolClipboard()) {
            tools.put(toolDef("clipboard_get", "Read clipboard text", schema(null)));
            tools.put(toolDef("clipboard_set", "Set clipboard text",
                    schema(new String[]{"text"}, "text", "string", "text to copy")));
        }
        if (toolFiles()) {
            tools.put(toolDef("files_list",
                    "List a directory (external storage, /data/local/tmp, app dirs)",
                    schema(null, "path", "string", "default /sdcard")));
            tools.put(toolDef("file_read",
                    "Read a small file as base64 (default max 1 MB, max 4 MB)",
                    schema(new String[]{"path"}, "path", "string", "file path",
                            "max_bytes", "integer", "size cap")));
            if (prefBool(this, "storage_write", false))
                tools.put(toolDef("file_write",
                        "Write a small file (text or base64, max 4 MB)",
                        schema(new String[]{"path"}, "path", "string", "file path",
                                "text", "string", "text content",
                                "base64", "string", "base64 content")));
            if (prefBool(this, "storage_delete", false))
                tools.put(toolDef("file_delete", "Delete a file",
                        schema(new String[]{"path"}, "path", "string", "file path")));
        }
        return tools;
    }

    private JSONObject mcpTextResult(JSONObject o) throws Exception {
        JSONObject r = new JSONObject();
        JSONArray content = new JSONArray();
        JSONObject c = new JSONObject();
        c.put("type", "text"); c.put("text", o.toString());
        content.put(c);
        r.put("content", content);
        r.put("isError", !o.optBoolean("ok", true));
        return r;
    }

    /** Record a successful read-only MCP call ONLY when the calling
     *  client identified itself as Codex on initialize. This is the
     *  sole evidence that can flip Codex from "Not connected". */
    private void noteBrainTool(String name, boolean ok) {
        if (!ok) return;
        String client = lastMcpClient;
        if (client == null || client.isEmpty()) {
            long at = prefLong(this, "mcp_last_client_at");
            if (System.currentTimeMillis() - at < 7L * 24 * 3600 * 1000)
                client = getSharedPreferences("reflex", MODE_PRIVATE)
                        .getString("mcp_last_client", "");
        }
        if (client == null) return;
        String lc = client.toLowerCase(java.util.Locale.US);
        String brain = lc.contains("codex") ? "codex"
                : lc.contains("antigravity") ? "antigravity" : null;
        if (brain == null) return;
        long now = System.currentTimeMillis();
        if (name.equals("health"))
            setPrefLong(this, brain + "_health_at", now);
        else if (name.equals("screen_text"))
            setPrefLong(this, brain + "_screen_text_at", now);
        else return;
        setPrefStr(this, brain + "_client", client);
    }


    // 10.102 MCP code gate: slow paths and known Antigravity failure
    // modes are blocked in code, not by prompt wording.
    static final java.util.concurrent.ConcurrentHashMap<String,
            java.util.ArrayDeque<Long>> mcpGateHits =
            new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger mcpGateBlocks =
            new java.util.concurrent.atomic.AtomicInteger();
    static volatile String mcpLastReadKey = "";
    static volatile long mcpLastReadAt = 0;
    static volatile long mcpLastActionAt = 0;

    private JSONObject mcpGateBlock(String msg) throws Exception {
        mcpGateBlocks.incrementAndGet();
        JSONObject o = err("MCP gate: " + msg);
        o.put("gate_blocked", true);
        o.put("gate_blocks", mcpGateBlocks.get());
        return o;
    }

    private boolean mcpRateOk(String tool, int cap, long windowMs) {
        String key = lastMcpClient + "|" + tool;
        java.util.ArrayDeque<Long> dq = mcpGateHits.computeIfAbsent(
                key, k -> new java.util.ArrayDeque<>());
        long now = System.currentTimeMillis();
        synchronized (dq) {
            while (!dq.isEmpty() && now - dq.peekFirst() > windowMs)
                dq.pollFirst();
            if (dq.size() >= cap) return false;
            dq.addLast(now);
            return true;
        }
    }

    // 10.105 emergency screenshot allowance (user-approved design):
    // normal 2/10min unchanged; emergency=true + reason>=12 chars
    // grants +3/10min, audit-logged, quota/reset always reported.
    static final java.util.concurrent.atomic.AtomicInteger
            mcpEmergencyShots = new java.util.concurrent.atomic.AtomicInteger();
    static volatile String mcpLastEmergency = "";

    private JSONObject mcpQuota(String tool, int cap, long windowMs)
            throws Exception {
        String key = lastMcpClient + "|" + tool;
        java.util.ArrayDeque<Long> dq = mcpGateHits.get(key);
        long now = System.currentTimeMillis();
        int used = 0; long resetIn = 0;
        if (dq != null) synchronized (dq) {
            while (!dq.isEmpty() && now - dq.peekFirst() > windowMs)
                dq.pollFirst();
            used = dq.size();
            if (!dq.isEmpty())
                resetIn = Math.max(0, windowMs - (now - dq.peekFirst()));
        }
        JSONObject q = new JSONObject();
        q.put("tool", tool); q.put("cap", cap); q.put("used", used);
        q.put("remaining", Math.max(0, cap - used));
        q.put("window_ms", windowMs); q.put("reset_in_ms", resetIn);
        return q;
    }

    private void mcpAuditEmergency(String reason) {
        mcpEmergencyShots.incrementAndGet();
        mcpLastEmergency = System.currentTimeMillis() + " client="
                + lastMcpClient + " reason=" + reason;
        try {
            java.io.File f = new java.io.File(getFilesDir(),
                    "mcp-emergency-audit.log");
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write(mcpLastEmergency + "\n"); w.close();
        } catch (Exception ignored) {}
    }

    private JSONObject mcpGate(String name, JSONObject args,
            ReflexAccessibilityService a11y) throws Exception {
        if (!fastPolicy()) return null;
        long now = System.currentTimeMillis();
        boolean isRead = name.equals("screen_text") || name.equals("targets")
                || name.equals("early_scan") || name.equals("diff")
                || name.equals("find");
        if (isRead) {
            String key = lastMcpClient + "|" + name + "|" + args.toString();
            if (key.equals(mcpLastReadKey) && now - mcpLastReadAt < 8000
                    && mcpLastActionAt <= mcpLastReadAt)
                return mcpGateBlock("duplicate read blocked - screen "
                        + "unchanged since last read; use next_state/diff "
                        + "or act, do not re-read");
            mcpLastReadKey = key; mcpLastReadAt = now;
        }
        if (name.equals("live_frame")) {
            if (!args.optBoolean("visual", false))
                return mcpGateBlock("live_frame needs visual=true "
                        + "(genuine visual/game work only)");
            if (!mcpRateOk("live_frame", 120, 600000))
                return mcpGateBlock("live_frame budget exceeded "
                        + "(max 120 per 10 min)");
        }
        if (name.equals("screenshot")
                && !mcpRateOk("screenshot", 2, 600000)) {
            boolean emerg = args.optBoolean("emergency", false);
            String reason = args.optString("emergency_reason", "").trim();
            if (emerg && reason.length() >= 12
                    && mcpRateOk("screenshot_emergency", 3, 600000)) {
                mcpAuditEmergency(reason);
            } else {
                JSONObject b = mcpGateBlock("screenshot budget exceeded "
                        + "(normal max 2 per 10 min). Fast path first: "
                        + "router/targets/live_frame. Genuinely visual "
                        + "urgent step only: emergency=true + "
                        + "emergency_reason>=12 chars grants +3 per "
                        + "10 min, audit-logged.");
                b.put("screenshot_quota",
                        mcpQuota("screenshot", 2, 600000));
                b.put("emergency_quota",
                        mcpQuota("screenshot_emergency", 3, 600000));
                return b;
            }
        }
        if (name.equals("ocr")) {
            if (!args.optBoolean("visual", false))
                return mcpGateBlock("ocr is a slow path - use targets "
                        + "(OCR pseudo-targets auto-merge). For genuine "
                        + "canvas work pass visual=true");
            if (!mcpRateOk("ocr", 2, 600000))
                return mcpGateBlock("ocr budget exceeded (max 2 per "
                        + "10 min) - use targets/diff");
        }
        if (name.equals("shell")) {
            String cmd = args.optString("command", "");
            if ((cmd.contains("input keyevent 279")
                    || cmd.contains("input keycombination"))
                    && !args.optBoolean("elevated", false))
                return mcpGateBlock("paste keyevent needs elevated:true "
                        + "(Shizuku) or it fails INJECT_EVENTS - resend "
                        + "with elevated:true");
        }
        if (name.equals("plan") || name.equals("plan2")) {
            String expectPkg = args.optString("expect_package", "").trim();
            String fg = a11y == null ? "" : a11y.foregroundPackage;
            if (!expectPkg.isEmpty() && fg != null
                    && !expectPkg.equals(fg)) {
                // Allow when plan itself opens the expected app
                // before any typing step (10.103 fix: 10.102 blocked
                // legitimate open-then-type plans).
                boolean opensFirst = false;
                JSONArray stps = args.optJSONArray("steps");
                if (stps != null) for (int i = 0; i < stps.length(); i++) {
                    JSONObject st = stps.optJSONObject(i);
                    if (st == null) continue;
                    String ty = st.optString("type", "");
                    if (ty.equals("type") || ty.equals("type_text")) break;
                    if ((ty.equals("open_app")
                            && expectPkg.equals(st.optString("package", "")))
                            || ty.equals("open_url")) {
                        opensFirst = true; break;
                    }
                }
                if (!opensFirst)
                    return mcpGateBlock("foreground guard: expected "
                            + expectPkg + " but foreground is " + fg
                            + " - open target app first (separate "
                            + "open_app call, or open_app/open_url as "
                            + "first plan step), nothing typed");
            }
            JSONArray steps = args.optJSONArray("steps");
            if (steps != null && "ai.antigem".equals(fg)
                    && !args.optBoolean("allow_self_type", false)) {
                for (int i = 0; i < steps.length(); i++) {
                    JSONObject st = steps.optJSONObject(i);
                    if (st == null) continue;
                    String ty = st.optString("type", "");
                    if ((ty.equals("type") || ty.equals("type_text"))
                            && st.optString("text", "").length() > 80)
                        return mcpGateBlock("foreground guard: long "
                                + "typing blocked while ai.antigem is "
                                + "foreground (would type into your own "
                                + "chat) - open target app, verify "
                                + "package, then type");
                }
            }
        }
        if (!isRead && !name.equals("health"))
            mcpLastActionAt = now;
        return null;
    }

    private JSONObject mcpCall(String name, JSONObject args) throws Exception {
        if (args == null) args = new JSONObject();
        ReflexAccessibilityService a11y = ReflexAccessibilityService.instance;
        boolean needsA11y = !(name.equals("health") || name.equals("subtitle")
                || name.equals("listen") || name.equals("voice_next")
                || name.equals("shell")
                || name.equals("clipboard_get") || name.equals("clipboard_set")
                || name.equals("files_list") || name.equals("file_read")
                || name.equals("file_write") || name.equals("file_delete"));
        if (needsA11y && a11y == null)
            return mcpTextResult(err("accessibility not enabled"));
        JSONObject gateErr = mcpGate(name, args, a11y);
        if (gateErr != null) return mcpTextResult(gateErr);
        switch (name) {
            case "health": {
                JSONObject hj = healthJson(a11y);
                noteBrainTool(name, hj.optBoolean("ok", false));
                return mcpTextResult(hj);
            }
            case "fast_dispatch":
                return mcpTextResult(withNext(
                        fastDispatch(a11y, args, true), a11y, args));
            case "screen_text": {
                JSONObject sj = applyPrivacy(a11y.screenJson());
                noteBrainTool(name, !sj.has("error"));
                if (!args.optBoolean("full", false))
                    return mcpTextResult(compactScreen(sj,
                            Math.max(1, Math.min(400,
                                    args.optInt("max_nodes", 120)))));
                return mcpTextResult(sj);
            }
            case "targets": {
                if (!numberedTargets())
                    return mcpTextResult(err("numbered targets are OFF (Fast Mode)"));
                JSONObject req = new JSONObject(args.toString());
                if (!req.has("compact")) req.put("compact", true);
                if (!req.has("cap")) req.put("cap", 120);
                if (!req.has("auto_ocr")) req.put("auto_ocr", true);
                return mcpTextResult(applyPrivacy(targetsJson(a11y, req)));
            }
            case "tap_target":
                if (!numberedTargets())
                    return mcpTextResult(err("numbered targets are OFF (Fast Mode)"));
                return mcpTextResult(withNext(
                        applyPrivacy(tapTarget(a11y, args)), a11y, args));
            case "plan2": {
                if (!plan2Enabled())
                    return mcpTextResult(err("plan2 executor is OFF (Fast Mode)"));
                JSONArray events = new JSONArray();
                JSONObject done = executePlan2(a11y, args,
                        ev -> events.put(ev));
                JSONObject o = done == null ? new JSONObject() : done;
                o.put("events", events);
                return mcpTextResult(withNext(applyPrivacy(o), a11y, args));
            }
            case "future_tap":
                if (!futureTap())
                    return mcpTextResult(err("future tap is OFF (Fast Mode)"));
                return mcpTextResult(withNext(applyPrivacy(
                        futureTapEndpoint(a11y, args)), a11y, args));
            case "early_scan":
                if (!earlyScan())
                    return mcpTextResult(err("early scan is OFF (Fast Mode)"));
                return mcpTextResult(applyPrivacy(earlyScanJson(a11y, args)));
            case "diff":
                return mcpTextResult(applyPrivacy(diffJson(a11y, args)));
            case "route":
                return mcpTextResult(withNext(
                        applyPrivacy(routeEndpoint(a11y, args)), a11y, args));
            case "stroke":
                return mcpTextResult(strokeMcp(a11y, args));
            case "screenshot": {
                if (fastPolicy() && !args.optBoolean("visual", false))
                    return mcpTextResult(slowPathError());
                if (privacyMode())
                    return mcpTextResult(err("screenshot disabled by Privacy Mode"
                            + " (turn Privacy Mode off in Muse Reflex to allow)"));
                byte[] jpeg = a11y.screenshotJpeg(
                        clampInt(args.optInt("w", 1000), 50, 4000),
                        clampInt(args.optInt("q", 70), 10, 95),
                        args.has("x1") ? args.optInt("x1") : null,
                        args.has("y1") ? args.optInt("y1") : null,
                        args.has("x2") ? args.optInt("x2") : null,
                        args.has("y2") ? args.optInt("y2") : null);
                JSONObject r = new JSONObject();
                JSONArray content = new JSONArray();
                JSONObject img = new JSONObject();
                img.put("type", "image");
                img.put("data", android.util.Base64.encodeToString(
                        jpeg, android.util.Base64.NO_WRAP));
                img.put("mimeType", "image/jpeg");
                content.put(img);
                JSONObject qmeta = new JSONObject();
                qmeta.put("type", "text");
                JSONObject qq = new JSONObject();
                qq.put("screenshot_quota",
                        mcpQuota("screenshot", 2, 600000));
                qq.put("emergency_quota",
                        mcpQuota("screenshot_emergency", 3, 600000));
                qq.put("emergency_used_total", mcpEmergencyShots.get());
                qmeta.put("text", qq.toString());
                content.put(qmeta);
                r.put("content", content);
                r.put("isError", false);
                return r;
            }
            case "live_frame": {
                if (!liveStreamEnabled())
                    return mcpTextResult(err("live stream is OFF "
                            + "(turn on in Muse Reflex > Fast Mode)"));
                if (privacyMode())
                    return mcpTextResult(err("live_frame disabled by "
                            + "Privacy Mode"));
                byte[] jpeg = LiveStream.latestJpeg(
                        clampInt(args.optInt("w", 900), 50, 2000),
                        clampInt(args.optInt("q", 60), 10, 95));
                // 10.106: never serve a stale cached frame as live.
                // Grant lost / frame older than 5s = prompt + error.
                if (jpeg != null && (!LiveStream.granted
                        || LiveStream.latestAgeMs() > 5000))
                    jpeg = null;
                if (jpeg == null) {
                    LiveStream.maybePromptGrant(this);
                    JSONObject fo = err("live stream not granted yet");
                    fo.put("grant_step", "Tap Start now in the system "
                            + "screen-capture dialog, then call "
                            + "live_frame again");
                    fo.put("live_stream_granted", LiveStream.granted);
                    return mcpTextResult(fo);
                }
                JSONObject r = new JSONObject();
                JSONArray content = new JSONArray();
                JSONObject img = new JSONObject();
                img.put("type", "image");
                img.put("data", android.util.Base64.encodeToString(
                        jpeg, android.util.Base64.NO_WRAP));
                img.put("mimeType", "image/jpeg");
                content.put(img);
                JSONObject meta = new JSONObject();
                meta.put("type", "text");
                meta.put("text", "{\"live_frame\":true,\"bytes\":"
                        + jpeg.length + ",\"age_ms\":"
                        + LiveStream.latestAgeMs()
                        + ",\"frames_captured\":"
                        + LiveStream.framesCaptured.get()
                        + ",\"frames_served\":"
                        + LiveStream.framesServed.get() + "}");
                content.put(meta);
                r.put("content", content);
                r.put("isError", false);
                return r;
            }
            case "ocr":
                return mcpTextResult(applyPrivacy(ocrJson(a11y)));
            case "watch": {
                Map<String, String> q = new HashMap<>();
                q.put("timeout_ms", String.valueOf(args.optInt("timeout_ms", 10000)));
                q.put("interval_ms", String.valueOf(args.optInt("interval_ms", 200)));
                if (args.optBoolean("include_clock", false)) q.put("include_clock", "1");
                JSONObject wo = applyPrivacy(watch(a11y, q));
                if (!args.optBoolean("full", false)) {
                    // 10.104: compact watch - labels only, no huge
                    // node JSON (was offloaded to file + extra parse
                    // turn per chess move, 5-10s per cycle).
                    JSONObject snap = new JSONObject();
                    snap.put("package", wo.optString("package", ""));
                    snap.put("nodes", wo.optJSONArray("nodes"));
                    JSONObject c = compactScreen(snap, 80);
                    wo.remove("nodes");
                    wo.put("labels", c.optString("labels", ""));
                    wo.put("count", c.optInt("count", 0));
                }
                return mcpTextResult(wo);
            }
            case "plan":
                return mcpTextResult(withNext(
                        runPlan(a11y, args.optJSONArray("steps")), a11y, args));
            case "tap_text":
                return mcpTextResult(withNext(
                        applyPrivacy(tapNode(a11y, args)), a11y, args));
            case "find": {
                Map<String, String> q = new HashMap<>();
                q.put("text", args.optString("text", ""));
                if (args.optBoolean("exact", false)) q.put("exact", "1");
                return mcpTextResult(applyPrivacy(findNodes(a11y, q)));
            }
            case "wait_text": {
                String text = args.optString("text", "");
                long to = Math.max(0, Math.min(120000, args.optLong("timeout_ms", 5000)));
                long t0 = System.currentTimeMillis();
                AccessibilityNodeInfo n = waitText(a11y, text, to);
                JSONObject o = new JSONObject();
                o.put("ok", n != null); o.put("found", n != null);
                o.put("waited_ms", System.currentTimeMillis() - t0);
                if (n != null) o.put("node", nodeJson(n));
                return mcpTextResult(applyPrivacy(o));
            }
            case "open_app": {
                JSONArray steps = new JSONArray();
                JSONObject step = new JSONObject();
                step.put("type", "open_app");
                step.put("package", args.optString("package", ""));
                steps.put(step);
                return mcpTextResult(withNext(runPlan(a11y, steps), a11y, args));
            }
            case "key": {
                String action = args.optString("action", args.optString("key", ""));
                JSONObject o = new JSONObject();
                o.put("ok", globalAction(a11y, action)); o.put("action", action);
                return mcpTextResult(o);
            }
            case "subtitle":
                return mcpTextResult(subtitleControl(args));
            case "listen":
                return mcpTextResult(listenControl(args));
            case "voice_next": {
                Map<String, String> q = new HashMap<>();
                q.put("since", String.valueOf(args.optLong("since", 0)));
                return mcpTextResult(voiceNext(q));
            }
            case "shell":
                return mcpTextResult(runShell(args));
            case "clipboard_get":
                return mcpTextResult(clipboard("GET", ""));
            case "clipboard_set": {
                JSONObject b = new JSONObject();
                b.put("text", args.optString("text", ""));
                return mcpTextResult(clipboard("POST", b.toString()));
            }
            case "files_list": {
                Map<String, String> q = new HashMap<>();
                q.put("path", args.optString("path", "/sdcard"));
                return mcpTextResult(listFiles(q));
            }
            case "file_write":
                return mcpTextResult(writeFile(args));
            case "file_delete":
                return mcpTextResult(deleteFile(args));
            case "file_read": {
                Map<String, String> q = new HashMap<>();
                q.put("path", args.optString("path", ""));
                if (args.has("max_bytes"))
                    q.put("max_bytes", String.valueOf(args.optInt("max_bytes")));
                return mcpTextResult(readFile(q));
            }
            default:
                return mcpTextResult(err("unknown tool: " + name));
        }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Long-poll: snapshot node texts+bounds hash, poll locally every
     *  interval_ms, return as soon as it changes (opponent move) or on
     *  timeout — one network trip instead of repeated /screenshot polls.
     *  Clock-like texts (9:43) are excluded from the hash by default so a
     *  ticking chess clock does not fire it every second; pass
     *  include_clock=1 for the literal all-texts hash. Nodes returned are
     *  the full /screen shape either way. */
    private JSONObject watch(ReflexAccessibilityService a11y, Map<String, String> q)
            throws Exception {
        long timeoutMs = intParam(q, "timeout_ms", 60000, 0, 120000);
        long intervalMs = intParam(q, "interval_ms", 300, 250, 2000);
        boolean includeClock = "1".equals(q.get("include_clock"))
                || "true".equalsIgnoreCase(q.getOrDefault("include_clock", ""));
        long t0 = System.currentTimeMillis();
        JSONObject snap = a11y.screenJson();
        long baseHash = screenHash(snap, includeClock);
        boolean changed = false;
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            long remaining = timeoutMs - (System.currentTimeMillis() - t0);
            Thread.sleep(Math.min(intervalMs, Math.max(1, remaining)));
            snap = a11y.screenJson();
            if (screenHash(snap, includeClock) != baseHash) { changed = true; break; }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("changed", changed);
        o.put("waited_ms", System.currentTimeMillis() - t0);
        o.put("timeout_ms", timeoutMs);
        o.put("interval_ms", intervalMs);
        o.put("package", snap.optString("package", a11y.foregroundPackage));
        o.put("nodes", snap.optJSONArray("nodes"));
        return o;
    }

    private long screenHash(JSONObject snap, boolean includeClock) {
        long hash = 0xcbf29ce484222325L; // FNV-1a 64
        hash = fnv(hash, snap.optString("package", ""));
        JSONArray nodes = snap.optJSONArray("nodes");
        if (nodes == null) return hash;
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject n = nodes.optJSONObject(i);
            if (n == null) continue;
            String text = n.optString("text", "");
            String desc = n.optString("contentDescription", "");
            if (!includeClock && (isClockLike(text) || isClockLike(desc))) continue;
            hash = fnv(hash, text);
            hash = fnv(hash, desc);
            JSONArray b = n.optJSONArray("bounds");
            if (b != null) for (int j = 0; j < b.length(); j++)
                hash = fnv(hash, String.valueOf(b.optInt(j)));
            hash = fnv(hash, n.optBoolean("clickable", false) ? "1" : "0");
            hash = fnv(hash, n.optString("viewId", ""));
        }
        return hash;
    }

    private long fnv(long hash, String v) {
        for (int i = 0; i < v.length(); i++) {
            hash ^= v.charAt(i);
            hash *= 0x100000001b3L;
        }
        hash ^= 0xff; hash *= 0x100000001b3L; // field separator
        return hash;
    }

    private boolean isClockLike(String v) {
        return v != null && v.trim().matches("\\d{1,2}:\\d{2}(:\\d{2})?(\\.\\d+)?");
    }

    private JSONObject err(String msg) {
        JSONObject o = new JSONObject();
        try { o.put("ok", false); o.put("error", msg); } catch (Exception ignored) {}
        return o;
    }

    private JSONObject parseBody(String body) throws Exception {
        if (body == null || body.trim().isEmpty()) return new JSONObject();
        return new JSONObject(body);
    }

    private void respondJson(OutputStream out, int code, JSONObject o,
                             boolean keepAlive) throws Exception {
        respond(out, code, "application/json",
                o.toString().getBytes(StandardCharsets.UTF_8), keepAlive);
    }

    private void respond(OutputStream out, int code, String type, byte[] body,
                         boolean keepAlive) throws Exception {
        String head = "HTTP/1.1 " + code + " OK\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length
                + (keepAlive
                        ? "\r\nConnection: keep-alive\r\nKeep-Alive: timeout=30, max=100"
                        : "\r\nConnection: close")
                + "\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private void humanGuard(JSONObject step) throws Exception {
        if (step.optBoolean("fast", false)) return;
        long now = System.currentTimeMillis();
        long wait = 300 - (now - lastTapAt);
        if (wait > 0) Thread.sleep(wait);
    }

    private boolean pasteText(ReflexAccessibilityService a11y, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("reflex", text));
        AccessibilityNodeInfo f = a11y.findFocusedEditable();
        if (f != null) return f.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        return false;
    }

    // ---------- keyboard detection ----------
    static class Keyboard {
        Map<String, int[]> keys = new HashMap<>();
        String source = "none";
        int evidence = 0; // letters seen via nodes/OCR before fallback
    }

    private Map<String, int[]> loadCalibration() {
        Map<String, int[]> m = new HashMap<>();
        try {
            String raw = getSharedPreferences("reflex", MODE_PRIVATE).getString("kb_keys", "");
            if (raw == null || raw.isEmpty()) return m;
            JSONObject o = new JSONObject(raw);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next(); JSONArray a = o.optJSONArray(k);
                if (a != null && a.length() >= 2) m.put(k, new int[]{a.getInt(0), a.getInt(1)});
            }
        } catch (Exception ignored) {}
        return m;
    }

    private void saveCalibration(JSONObject keys) {
        if (keys == null) return;
        getSharedPreferences("reflex", MODE_PRIVATE).edit()
                .putString("kb_keys", keys.toString()).apply();
    }

    /** Hardcoded OnePlus/Gboard split landscape layout, scaled to display. */
    private Map<String, int[]> fallbackKeyboard(int w, int h) {
        Map<String, int[]> m = new HashMap<>();
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        double[] rowY = {0.705, 0.795, 0.885};
        // split keyboard: left cluster + centre gap + right cluster
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            for (int i = 0; i < row.length(); i++) {
                double fx;
                if (r == 0) fx = i < 5 ? 0.055 + i * 0.072 : 0.595 + (i - 5) * 0.072;
                else if (r == 1) fx = i < 5 ? 0.075 + i * 0.072 : 0.615 + (i - 5) * 0.072;
                else fx = i < 4 ? 0.115 + i * 0.072 : 0.635 + (i - 4) * 0.072;
                m.put(String.valueOf(row.charAt(i)),
                        new int[]{(int) (fx * w), (int) (rowY[r] * h)});
            }
        }
        m.put(" ", new int[]{(int) (0.50 * w), (int) (0.955 * h)});
        return m;
    }

    private Keyboard detectKeyboard(ReflexAccessibilityService a11y) {
        Keyboard kb = new Keyboard();
        try {
            Map<String, int[]> calib = loadCalibration();
            if (calib.size() >= 20) { kb.keys = calib; kb.source = "calibration"; kb.evidence = calib.size(); return kb; }
            Map<String, int[]> nodeKeys = a11y.keyboardNodeKeys();
            kb.evidence = nodeKeys.size();
            if (nodeKeys.size() >= 20) { kb.keys = nodeKeys; kb.source = "accessibility-nodes"; return kb; }
            // OCR keyboard region (bottom 55%)
            android.graphics.Bitmap bmp = a11y.screenshotBitmap();
            int w = bmp.getWidth(), h = bmp.getHeight();
            int y1 = (int) (h * 0.45);
            android.graphics.Bitmap crop = android.graphics.Bitmap.createBitmap(bmp, 0, y1, w, h - y1);
            OcrEngine.Result r = OcrEngine.ocr(crop, 0, y1);
            Map<String, int[]> ocrKeys = new HashMap<>();
            for (OcrEngine.Word word : r.words) {
                String t = word.text.trim().toLowerCase();
                if (t.length() == 1 && t.charAt(0) >= 'a' && t.charAt(0) <= 'z') {
                    ocrKeys.putIfAbsent(t, new int[]{word.bounds.centerX(), word.bounds.centerY()});
                }
            }
            kb.evidence = Math.max(kb.evidence, ocrKeys.size());
            if (ocrKeys.size() >= 20) {
                ocrKeys.putIfAbsent(" ", new int[]{w / 2, (int) (h * 0.955)});
                kb.keys = ocrKeys; kb.source = "ocr"; return kb;
            }
            if (kb.evidence >= 8) {
                // keyboard is up but letters not fully readable: hardcoded layout,
                // refined by any OCR/node keys we did find.
                Map<String, int[]> fb = fallbackKeyboard(w, h);
                fb.putAll(ocrKeys); fb.putAll(nodeKeys);
                kb.keys = fb; kb.source = "hardcoded-fallback+ocr-refine"; return kb;
            }
            kb.keys = ocrKeys; kb.source = "none";
            return kb;
        } catch (Throwable e) {
            kb.source = "error:" + e;
            return kb;
        }
    }

    private JSONObject keyboardJson(ReflexAccessibilityService a11y, Keyboard kb) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", kb.keys.size() >= 20);
        o.put("source", kb.source);
        o.put("evidence_letters", kb.evidence);
        int[] size = a11y.displaySize();
        o.put("width", size[0]); o.put("height", size[1]);
        JSONObject keys = new JSONObject();
        for (Map.Entry<String, int[]> e : kb.keys.entrySet()) {
            JSONArray a = new JSONArray(); a.put(e.getValue()[0]); a.put(e.getValue()[1]);
            keys.put(e.getKey(), a);
        }
        o.put("keys", keys);
        return o;
    }

    // ---------- type_loop v5 accuracy-first: word-queue OCR -> keyboard taps -> settle ----------
    // Monkeytype keeps the just-typed line as the TOP line (black) until the
    // following line is typed, so "first OCR line" is NOT the next target
    // after cycle 1. Instead maintain a queue of upcoming words from all
    // visible lines: type queue head line, settle, OCR again, merge only the
    // new bottom words into the queue, continue. Queue head is validated
    // against the OCR view each cycle; mismatch -> resync, never retype the
    // completed (black) line.
    private static int indexOfSublist(java.util.List<String> hay,
                                      java.util.List<String> needle) {
        if (needle.isEmpty() || needle.size() > hay.size()) return -1;
        outer:
        for (int i = 0; i + needle.size() <= hay.size(); i++) {
            for (int j = 0; j < needle.size(); j++)
                if (!hay.get(i + j).equals(needle.get(j))) continue outer;
            return i;
        }
        return -1;
    }

    private JSONObject runTypeLoop(ReflexAccessibilityService a11y, JSONObject req, Job job) {
        long t0 = System.currentTimeMillis();
        JSONArray log = job != null ? job.log : new JSONArray();
        int maxWords = Math.min(200, Math.max(1, req.optInt("max_words", 100)));
        boolean accuracy = req.optBoolean("accuracy", true);
        long keyDelay = Math.max(0, Math.min(300,
                req.optLong("key_delay_ms", accuracy ? 70 : 40)));
        long settleMs = Math.max(0, Math.min(3000,
                req.optLong("settle_ms", accuracy ? 700 : 600)));
        long strokeMs = Math.max(10, Math.min(120,
                req.optLong("stroke_ms", accuracy ? 40 : 20)));
        long timeoutMs = Math.max(5000, Math.min(150000, req.optLong("timeout_ms", 90000)));
        int minY = req.optInt("min_y", 560); // exclude 'english' label (~y509)
        JSONObject region = req.optJSONObject("region");
        int typed = 0, cycles = 0, rejects = 0, resyncs = 0;
        String mechanism = "keyboard-gesture";
        String error = null;
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        java.util.List<String> lastChunk = new java.util.ArrayList<>();
        try {
            Keyboard kb = detectKeyboard(a11y);
            synchronized (log) {
                log.put("keyboard source=" + kb.source + " keys=" + kb.keys.size()
                        + " evidence=" + kb.evidence);
            }
            boolean useKeyboard = kb.keys.size() >= 20;
            if (!useKeyboard) mechanism = "paste-fallback";
            long deadline = t0 + timeoutMs;
            long genAtStart = stopGen.get();
            while (typed < maxWords && System.currentTimeMillis() < deadline) {
                if (stopGen.get() != genAtStart) { error = "stopped by /stop"; break; }
                cycles++;
                long c0 = System.currentTimeMillis();
                // --- OCR current view ---
                android.graphics.Bitmap bmp = a11y.screenshotBitmap();
                int dx = 0, dy = 0;
                if (region != null) {
                    int x1 = Math.max(0, region.optInt("x1", 0));
                    int y1 = Math.max(0, region.optInt("y1", 0));
                    int x2 = Math.min(bmp.getWidth(), region.optInt("x2", bmp.getWidth()));
                    int y2 = Math.min(bmp.getHeight(), region.optInt("y2", bmp.getHeight()));
                    if (x2 > x1 && y2 > y1) {
                        bmp = android.graphics.Bitmap.createBitmap(bmp, x1, y1, x2 - x1, y2 - y1);
                        dx = x1; dy = y1;
                    }
                }
                OcrEngine.Result r = OcrEngine.ocr(bmp, dx, dy);
                long ocrMs = r.ms;
                java.util.List<OcrEngine.Word> ws = new java.util.ArrayList<>();
                for (OcrEngine.Word w : r.words) {
                    if (w.bounds.centerY() < minY) continue;
                    if (w.bounds.centerY() > a11y.displaySize()[1] * 0.62) continue;
                    String clean = w.text.toLowerCase().replaceAll("[^a-z]", "");
                    if (!clean.isEmpty()) ws.add(new OcrEngine.Word(clean, w.bounds));
                }
                ws.sort((a, b) -> a.bounds.centerY() != b.bounds.centerY()
                        ? a.bounds.centerY() - b.bounds.centerY()
                        : a.bounds.centerX() - b.bounds.centerX());
                java.util.List<java.util.List<String>> rawLines = new java.util.ArrayList<>();
                int lineY = -10000;
                for (OcrEngine.Word w : ws) {
                    if (rawLines.isEmpty() || Math.abs(w.bounds.centerY() - lineY) > 70) {
                        rawLines.add(new java.util.ArrayList<>());
                        lineY = w.bounds.centerY();
                    }
                    rawLines.get(rawLines.size() - 1).add(w.text);
                }
                if (rawLines.isEmpty()) {
                    synchronized (log) { log.put("cycle " + cycles + ": no words OCRed, settling"); }
                    Thread.sleep(settleMs);
                    if (cycles > 4 && typed == 0) { error = "no words OCRed"; break; }
                    if (typed > 0 && queue.isEmpty()) break; // result screen
                    continue;
                }
                // validate/correct words line by line (merged words may split)
                java.util.List<java.util.List<String>> lines = new java.util.ArrayList<>();
                java.util.List<String> bad = new java.util.ArrayList<>();
                for (java.util.List<String> raw : rawLines) {
                    java.util.List<String> line = new java.util.ArrayList<>();
                    for (String w : raw) {
                        java.util.List<String> v = WordList.validate(w);
                        if (!v.isEmpty()) { line.addAll(v); continue; }
                        // OCR fragment (e.g. 'ld' split from 'world'): merge
                        // with previous word if that forms a known word,
                        // else drop short fragments instead of aborting.
                        if (w.length() <= 2) {
                            if (!line.isEmpty()) {
                                String merged = line.get(line.size() - 1) + w;
                                if (WordList.SET.contains(merged)) {
                                    line.set(line.size() - 1, merged);
                                    synchronized (log) { log.put("fragment merged: " + merged); }
                                    continue;
                                }
                            }
                            synchronized (log) { log.put("fragment dropped: " + w); }
                            continue;
                        }
                        bad.add(w); line.add(w);
                    }
                    if (!line.isEmpty()) lines.add(line);
                }
                if (!bad.isEmpty() && rejects < 4) {
                    rejects++;
                    synchronized (log) {
                        log.put("cycle " + cycles + ": OCR suspect " + bad
                                + " -> settle+re-OCR (" + rejects + "/4)");
                    }
                    Thread.sleep(settleMs);
                    continue;
                }
                rejects = 0;
                java.util.List<String> view = new java.util.ArrayList<>();
                for (java.util.List<String> l : lines) view.addAll(l);

                // --- merge view into queue ---
                if (queue.isEmpty()) {
                    // first cycle (or drained): all visible lines are upcoming,
                    // unless top line is the just-typed one (resync case)
                    int from = 0;
                    if (typed > 0 && !lines.isEmpty() && lines.get(0).equals(lastChunk))
                        from = 1;
                    for (int i = from; i < lines.size(); i++) queue.addAll(lines.get(i));
                } else {
                    java.util.List<String> q = new java.util.ArrayList<>(queue);
                    int pos = indexOfSublist(view, q);
                    if (pos >= 0) {
                        // append only words after the queued ones (new bottom line)
                        for (int i = pos + q.size(); i < view.size(); i++) queue.add(view.get(i));
                    } else {
                        // try aligning by queue tail (head may have scrolled off)
                        int tail = Math.min(7, q.size());
                        int tpos = indexOfSublist(view, q.subList(q.size() - tail, q.size()));
                        if (tpos >= 0) {
                            for (int i = tpos + tail; i < view.size(); i++) queue.add(view.get(i));
                        } else if (resyncs < 10) {
                            // queue head not in view: resync from view, dropping
                            // the completed top line if it matches last chunk
                            resyncs++;
                            queue.clear();
                            int from = (!lines.isEmpty() && lines.get(0).equals(lastChunk)) ? 1 : 0;
                            for (int i = from; i < lines.size(); i++) queue.addAll(lines.get(i));
                            synchronized (log) {
                                log.put("cycle " + cycles + ": resync #" + resyncs
                                        + " queue=" + queue);
                            }
                        } else {
                            error = "queue/view mismatch, cannot resync: queue=" + q
                                    + " view=" + view;
                            break;
                        }
                    }
                }
                if (queue.isEmpty()) {
                    if (typed > 0) break; // nothing upcoming (test finished)
                    Thread.sleep(settleMs);
                    continue;
                }
                // chunk = words from queue head to end of its OCR line
                int chunkSize = Math.min(7, queue.size());
                String head = queue.peek();
                int acc = 0;
                for (java.util.List<String> l : lines) {
                    int idx = l.indexOf(head);
                    // head line must start at/after typed region: prefer line
                    // whose suffix matches queue head sequence
                    if (idx >= 0) {
                        java.util.List<String> suffix = l.subList(idx, l.size());
                        java.util.List<String> qHead = new java.util.ArrayList<>(queue)
                                .subList(0, Math.min(suffix.size(), queue.size()));
                        if (suffix.equals(qHead)) { chunkSize = suffix.size(); break; }
                    }
                    acc += l.size();
                }
                int take = Math.min(chunkSize, Math.min(queue.size(), maxWords - typed));
                java.util.List<String> chunk = new java.util.ArrayList<>();
                for (int i = 0; i < take; i++) chunk.add(queue.poll());
                long type0 = System.currentTimeMillis();
                int chars = 0;
                if (useKeyboard) {
                    for (String w : chunk) {
                        for (char ch : (w + " ").toCharArray()) {
                            int[] key = kb.keys.get(String.valueOf(ch));
                            if (key == null) throw new Exception("no key for '" + ch + "'");
                            if (!a11y.tapKey(key[0], key[1], strokeMs))
                                throw new Exception("key tap failed '" + ch + "'");
                            chars++;
                            if (keyDelay > 0) Thread.sleep(keyDelay);
                        }
                    }
                } else {
                    for (String w : chunk) {
                        if (!pasteText(a11y, w + " "))
                            throw new Exception("paste fallback failed (no focused editable)");
                        chars += w.length() + 1;
                        Thread.sleep(80);
                    }
                }
                // --- per-line verification (accuracy mode, keyboard only) ---
                java.util.List<String> corrections = new java.util.ArrayList<>();
                if (accuracy && useKeyboard) {
                    try {
                        Thread.sleep(Math.min(settleMs, 500));
                        android.graphics.Bitmap vb = a11y.screenshotBitmap();
                        OcrEngine.Result vr = OcrEngine.ocr(vb, 0, 0);
                        java.util.List<OcrEngine.Word> vw = new java.util.ArrayList<>();
                        for (OcrEngine.Word w : vr.words) {
                            if (w.bounds.centerY() < minY) continue;
                            if (w.bounds.centerY() > a11y.displaySize()[1] * 0.62) continue;
                            String clean = w.text.toLowerCase().replaceAll("[^a-z]", "");
                            if (!clean.isEmpty()) vw.add(new OcrEngine.Word(clean, w.bounds));
                        }
                        vw.sort((a, b) -> a.bounds.centerY() != b.bounds.centerY()
                                ? a.bounds.centerY() - b.bounds.centerY()
                                : a.bounds.centerX() - b.bounds.centerX());
                        // first line = just-typed line
                        java.util.List<String> seen = new java.util.ArrayList<>();
                        if (!vw.isEmpty()) {
                            int ly = vw.get(0).bounds.centerY();
                            for (OcrEngine.Word w : vw)
                                if (Math.abs(w.bounds.centerY() - ly) <= 70) seen.add(w.text);
                        }
                        if (!seen.equals(chunk)) {
                            synchronized (log) {
                                log.put("verify mismatch target=" + chunk + " seen=" + seen);
                            }
                            // correctable only if last word differs (backspace
                            // into previous word, delete it, retype)
                            if (seen.size() == chunk.size() && !chunk.isEmpty()
                                    && seen.subList(0, seen.size() - 1)
                                            .equals(chunk.subList(0, chunk.size() - 1))) {
                                String wrong = seen.get(seen.size() - 1);
                                String right = chunk.get(chunk.size() - 1);
                                int[] del = kb.keys.get("\u232b");
                                if (del == null) {
                                    int[] sp = kb.keys.get(" ");
                                    int[] size = a11y.displaySize();
                                    del = new int[]{(int) (size[0] * 0.95),
                                            sp != null ? sp[1] - 174 : (int) (size[1] * 0.85)};
                                }
                                for (int i = 0; i < wrong.length() + 1; i++) {
                                    a11y.tapKey(del[0], del[1], strokeMs);
                                    Thread.sleep(keyDelay);
                                }
                                for (char ch : (right + " ").toCharArray()) {
                                    int[] key = kb.keys.get(String.valueOf(ch));
                                    if (key != null) a11y.tapKey(key[0], key[1], strokeMs);
                                    Thread.sleep(keyDelay);
                                }
                                corrections.add(wrong + "->" + right);
                                synchronized (log) {
                                    log.put("corrected last word " + wrong + " -> " + right);
                                }
                            }
                        }
                    } catch (Throwable ve) {
                        synchronized (log) { log.put("verify skipped: " + ve); }
                    }
                }
                long typeMs = System.currentTimeMillis() - type0;
                typed += take;
                if (job != null) job.typed = typed;
                lastChunk = new java.util.ArrayList<>(chunk);
                long cycleMs = System.currentTimeMillis() - c0;
                JSONObject entry = new JSONObject();
                entry.put("cycle", cycles); entry.put("ocr_ms", ocrMs);
                entry.put("type_ms", typeMs); entry.put("chars", chars);
                entry.put("words", new JSONArray(chunk));
                entry.put("queue_left", queue.size());
                entry.put("corrections", new JSONArray(corrections));
                entry.put("typed_total", typed); entry.put("cycle_ms", cycleMs);
                synchronized (log) { log.put(entry); }
                if (typed < maxWords) Thread.sleep(settleMs);
            }
            if (typed < maxWords && error == null)
                error = "timeout/incomplete: typed " + typed + "/" + maxWords;
        } catch (Throwable e) {
            error = String.valueOf(e);
            synchronized (log) { log.put("exception: " + e); }
        }
        JSONObject res = new JSONObject();
        try {
            res.put("ok", error == null && typed >= maxWords);
            res.put("mechanism", mechanism);
            res.put("typed_words", typed);
            res.put("cycles", cycles);
            res.put("ms", System.currentTimeMillis() - t0);
            if (error != null) res.put("error", error);
            synchronized (log) { res.put("log", new JSONArray(log.toString())); }
        } catch (Exception ignored) {}
        return res;
    }

    private JSONObject runPlan(ReflexAccessibilityService a11y, JSONArray steps) throws Exception {
        long planT0 = System.currentTimeMillis();
        JSONObject res = new JSONObject();
        JSONArray results = new JSONArray();
        boolean allOk = true;
        long genAtStart = stopGen.get();
        if (steps == null) steps = new JSONArray();
        if (fastPolicy()) {
            for (int i = 0; i < steps.length(); i++) {
                JSONObject st = steps.optJSONObject(i);
                if (st != null && "wait_ms".equals(st.optString("type"))
                        && st.optLong("ms", 500) >= 500) {
                    fastBlocks.incrementAndGet();
                    return err("Fast policy: replace fixed wait_ms >=500 with wait_text or checked Plan2. No steps ran.");
                }
            }
        }
        for (int i = 0; i < steps.length(); i++) {
            if (stopGen.get() != genAtStart) {
                allOk = false;
                res.put("stopped", true);
                break;
            }
            JSONObject step = steps.getJSONObject(i);
            long t0 = System.currentTimeMillis();
            JSONObject r = new JSONObject();
            r.put("index", i);
            r.put("type", step.optString("type"));
            try {
                boolean ok = runStep(a11y, step);
                r.put("ok", ok);
                if (!ok) allOk = false;
            } catch (Exception e) {
                r.put("ok", false);
                r.put("error", String.valueOf(e));
                allOk = false;
            }
            r.put("ms", System.currentTimeMillis() - t0);
            results.put(r);
            if (!r.getBoolean("ok") && !step.optBoolean("continue_on_error", false)) break;
        }
        res.put("ok", allOk);
        res.put("ms", System.currentTimeMillis() - planT0);
        res.put("package", a11y.foregroundPackage);
        res.put("results", results);
        return res;
    }

    // ---------- v10.71: Self-Rescue / Route Cache / Pre-open ----------
    // New features first (user order). Self-Rescue watches for the
    // expected state; if it does not arrive inside a short timebox
    // (stuck detector: screen hash unchanged), it runs known fallback
    // routes on-device at once instead of waiting for Muse to decide.
    // Every successful route is saved in Route Cache (SharedPreferences,
    // never deleted) and replayed first next time with zero decision.
    // Pre-open readies a target (Sheet grid + selected cell) in a small
    // panel while research runs elsewhere.

    private String screenLabels(ReflexAccessibilityService a11y) {
        try {
            JSONObject snap = a11y.screenJson();
            StringBuilder sb = new StringBuilder();
            sb.append(snap.optString("package", "")).append('\n');
            JSONArray nodes = snap.optJSONArray("nodes");
            if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                sb.append(n.optString("text", "")).append('\n');
                sb.append(n.optString("contentDescription", "")).append('\n');
            }
            return sb.toString();
        } catch (Throwable e) { return ""; }
    }

    private boolean sheetGridVisible(ReflexAccessibilityService a11y) {
        String l = screenLabels(a11y).toLowerCase();
        return l.contains("untitled spreadsheet")
                || (l.contains("sheet1") && (l.contains("share")
                    || l.contains("formula") || l.contains("file")))
                || l.contains("google sheets") && l.contains("sheet1");
    }

    private boolean rescueTap(ReflexAccessibilityService a11y, String text,
                              long timeoutMs, JSONArray log, String step)
            throws Exception {
        AccessibilityNodeInfo n = waitText(a11y, text, timeoutMs);
        JSONObject e = new JSONObject();
        e.put("step", step); e.put("tap_text", text);
        if (n == null) { e.put("ok", false); e.put("error", "not found");
            log.put(e); return false; }
        ReflexAccessibilityService.markAgentAction(1500);
        boolean ok = a11y.clickNode(n);
        e.put("ok", ok); log.put(e);
        return ok;
    }

    private String panelNameFor(String panel) {
        switch (panel) {
            case "1": case "left": return "left";
            case "2": case "browser": return "browser";
            case "3": case "middle": return "middle";
            case "4": case "panel4": return "panel4";
            case "5": case "panel5": return "panel5";
            case "6": case "panel6": return "panel6";
            default: return panel;
        }
    }

    private String sheetSelectCellJs(String cell) {
        String c = (cell == null || cell.trim().isEmpty())
                ? "A1" : cell.trim().toUpperCase();
        return "(function(){var cell=" + JSONObject.quote(c) + ";"
          + "var nb=document.querySelector('#t-name-box,"
          + "input[aria-label=\"Name Box\"],.waffle-name-box input,"
          + "input.waffle-name-box');"
          + "if(nb){nb.focus();try{nb.select();}catch(e){}"
          + "nb.value=cell;"
          + "nb.dispatchEvent(new Event('input',{bubbles:true}));"
          + "nb.dispatchEvent(new Event('change',{bubbles:true}));"
          + "['keydown','keypress','keyup'].forEach(function(ty){"
          + "nb.dispatchEvent(new KeyboardEvent(ty,{key:'Enter',"
          + "code:'Enter',keyCode:13,which:13,bubbles:true,"
          + "cancelable:true}));});"
          + "try{nb.blur();}catch(e){}return 'namebox';}"
          + "var g=document.querySelector('.grid-container,canvas');"
          + "if(g){var r=g.getBoundingClientRect();"
          + "var m=cell.match(/^([A-Z]+)([0-9]+)$/);var col=0;"
          + "if(m){for(var i=0;i<m[1].length;i++)"
          + "col=col*26+(m[1].charCodeAt(i)-64);col-=1;}"
          + "var row=m?parseInt(m[2],10)-1:0;"
          + "var x=r.left+46+col*100+50,y=r.top+21+row*21+10;"
          + "['mousedown','mouseup','click'].forEach(function(ty){"
          + "g.dispatchEvent(new MouseEvent(ty,{bubbles:true,"
          + "cancelable:true,clientX:x,clientY:y,button:0}));});"
          + "return 'grid';}return 'none';})()";
    }

    private JSONObject preopen(JSONObject req) throws Exception {
        long t0 = System.currentTimeMillis();
        String panel = req.optString("panel", "3");
        int idx = panelAgentIndex(panel);
        if (idx < 0) idx = 2;
        String name = PANEL_AGENT_NAMES[idx];
        String url = req.optString("url",
                "https://docs.google.com/spreadsheets/u/0/create");
        String cell = req.optString("cell", "A1");
        JSONObject open = new JSONObject(req.toString());
        open.put("url", url);
        JSONObject res;
        if (idx == 0) res = showPanel(open);
        else if (idx == 1) {
            showBrowserPanel(url, false, -1);
            res = new JSONObject(); res.put("ok", true);
        } else if (idx == 2) res = showThirdPanel(open);
        else res = showExtraPanel(idx - 3, open);
        // Desktop editor for Sheets/Slides, small panel on the right so
        // the user's current page stays visible on the left.
        JSONObject desk = new JSONObject();
        desk.put("panel", name); desk.put("desktop", true);
        desk.put("url", url);
        try { panelDesktop(desk); } catch (Throwable ignored) {}
        Thread.sleep(600);
        JSONObject lay = new JSONObject();
        lay.put("panel", idx == 0 ? "left" : idx == 1 ? "browser"
                : idx == 2 ? "middle" : "panel" + (idx + 1));
        lay.put("x", req.optInt("x", 1720));
        lay.put("y", req.optInt("y", 70));
        lay.put("w", req.optInt("w", 1220));
        lay.put("h", req.optInt("h", 1080));
        try { panelLayout(lay); } catch (Throwable ignored) {}
        long waitMs = Math.max(800, Math.min(15000,
                req.optLong("wait_ms", 4200)));
        Thread.sleep(waitMs);
        // Sheets create often lands on the mobile /htmlview viewer in
        // Gecko; convert to the desktop /edit grid before selecting.
        try {
            JSONObject ptReq = new JSONObject();
            ptReq.put("panel", name);
            JSONObject pt = panelPageText(ptReq);
            String cur = pt.optString("url", "");
            if (cur.contains("/htmlview")) {
                String edit = cur.replace("/htmlview", "/edit");
                JSONObject d2 = new JSONObject();
                d2.put("panel", name); d2.put("desktop", true);
                d2.put("url", edit);
                panelDesktop(d2);
                Thread.sleep(4500);
                url = edit;
            }
        } catch (Throwable ignored) {}
        JSONObject sel = new JSONObject();
        sel.put("panel", name);
        sel.put("js", sheetSelectCellJs(cell));
        JSONObject selRes = panelJs(sel);
        Thread.sleep(500);
        boolean ok = res != null && res.optBoolean("ok", true)
                && selRes.optBoolean("ok", false);
        if (ok) {
            preopenCount.incrementAndGet();
            preopenLastAt = System.currentTimeMillis();
            preopenLast = "panel" + (idx + 1) + " " + cell + " " + url;
        }
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("panel", idx + 1);
        o.put("name", name);
        o.put("url", url);
        o.put("cell", cell);
        o.put("ready", ok);
        o.put("preopen_count", preopenCount.get());
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }

    // ---------- v10.71 fixes: Future Tap / Panel Paste / Task Stream --

    /** Find a label in the screenJson node list (text or
     *  contentDescription, clickable or not) and return its bounds
     *  centre. This is the same list /targets shows, so a label the
     *  agent can SEE is a label Future Tap can tap. */
    private JSONObject scanLabelBounds(ReflexAccessibilityService a11y,
            String text, boolean exact) {
        try {
            JSONArray nodes = a11y.screenJson().optJSONArray("nodes");
            if (nodes == null) return null;
            String want = text.trim().toLowerCase();
            JSONObject best = null; boolean bestClick = false;
            boolean bestExact = false;
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject nd = nodes.optJSONObject(i);
                if (nd == null) continue;
                String tx = nd.optString("text", "").trim();
                String dc = nd.optString("contentDescription", "").trim();
                boolean ex = tx.equalsIgnoreCase(text)
                        || dc.equalsIgnoreCase(text);
                boolean hit = ex || (!exact
                        && (tx.toLowerCase().contains(want)
                            || dc.toLowerCase().contains(want)));
                if (!hit) continue;
                JSONArray b = nd.optJSONArray("bounds");
                if (b == null || b.length() < 4) continue;
                int w = b.optInt(2) - b.optInt(0);
                int h = b.optInt(3) - b.optInt(1);
                if (w <= 0 || h <= 0) continue;
                boolean click = nd.optBoolean("clickable", false);
                if (best == null || (ex && !bestExact)
                        || (ex == bestExact && click && !bestClick)) {
                    best = new JSONObject();
                    best.put("label", tx.isEmpty() ? dc : tx);
                    best.put("cx", (b.optInt(0) + b.optInt(2)) / 2);
                    best.put("cy", (b.optInt(1) + b.optInt(3)) / 2);
                    best.put("clickable", click);
                    bestClick = click; bestExact = ex;
                    if (ex && click) break;
                }
            }
            return best;
        } catch (Throwable e) { return null; }
    }

    private JSONObject futureTapEndpoint(ReflexAccessibilityService a11y,
                                         JSONObject req) throws Exception {
        String text = req.optString("text",
                req.optString("name", req.optString("label", ""))).trim();
        // 10.79: short default. A 12s not-found wait burned the
        // whole ad twice on 2026-12-24; switch method fast instead.
        long timeout = Math.max(0, Math.min(30000,
                req.optLong("timeout_ms", 4000)));
        JSONObject o = new JSONObject();
        o.put("text", text);
        if (text.isEmpty()) {
            o.put("ok", false); o.put("error", "need text");
            return o;
        }
        long t0 = System.currentTimeMillis();
        boolean exact = req.optBoolean("exact", false);
        AccessibilityNodeInfo n = null;
        JSONObject boundsHit = null;
        long fdl = t0 + timeout;
        long futureGeneration = stopGen.get();
        while (true) {
            if (stopGen.get() != futureGeneration) return err("stopped");
            long uiVersion = ReflexAccessibilityService.eventSeq.get();
            n = a11y.findByText(text);
            if (n != null) break;
            // Bounds fallback: targets/screenJson DID show the ad
            // Skip label while findByText timed out. Tap its centre.
            boundsHit = scanLabelBounds(a11y, text, exact);
            if (boundsHit != null) break;
            if (System.currentTimeMillis() >= fdl) break;
            awaitUi(uiVersion, Math.min(120L, fdl - System.currentTimeMillis()));
        }
        if (stopGen.get() != futureGeneration) return err("stopped");
        o.put("waited_ms", System.currentTimeMillis() - t0);
        if (n == null && boundsHit == null) {
            o.put("ok", false);
            o.put("error", "future tap: not found: " + text);
            o.put("future_tap_count", futureTapCount.get());
            return o;
        }
        // True verify: snapshot stable labels before the tap; a tap on
        // plain text that changes nothing is a MISS, never ok (the
        // Egg/Banana false-ok failure). Opt out only with explicit
        // verify_change:false (e.g. play/pause toggles).
        boolean verify = req.optBoolean("verify_change", true);
        java.util.Set<String> beforeLabels = null;
        String beforePkg = a11y.foregroundPackage;
        if (verify) {
            try { beforeLabels = stableLabels(a11y.screenJson()); }
            catch (Throwable ignored) {}
        }
        ReflexAccessibilityService.markAgentAction(1500);
        boolean tapped = n != null ? a11y.clickNode(n)
                : a11y.gesture(boundsHit.optInt("cx"),
                        boundsHit.optInt("cy"), boundsHit.optInt("cx"),
                        boundsHit.optInt("cy"), 60);
        o.put("via_bounds", n == null);
        if (boundsHit != null)
            o.put("matched_label", boundsHit.optString("label"));
        boolean changed = !verify;
        int labelDelta = -1;
        if (verify && tapped && beforeLabels != null) {
            long vdl = System.currentTimeMillis()
                    + Math.max(300, Math.min(6000,
                            req.optLong("verify_ms", 2500)));
            while (System.currentTimeMillis() < vdl) {
                Thread.sleep(150);
                try {
                    java.util.Set<String> now =
                            stableLabels(a11y.screenJson());
                    int d = stableLabelDelta(beforeLabels, now);
                    labelDelta = d;
                    if (d > 0 || !beforePkg.equals(a11y.foregroundPackage)) {
                        changed = true; break;
                    }
                } catch (Throwable ignored) {}
            }
        }
        boolean ok = tapped && changed;
        if (ok) {
            futureTapCount.incrementAndGet();
            futureTapLastAt = System.currentTimeMillis();
        }
        o.put("ok", ok);
        o.put("tapped", tapped);
        o.put("screen_changed", changed);
        o.put("label_delta", labelDelta);
        if (tapped && !changed) {
            o.put("miss", true);
            o.put("error", "tap landed but screen did not change"
                    + " (plain text?): " + text);
            o.put("expected", "screen change after tap");
            o.put("actual_package", a11y.foregroundPackage);
        }
        o.put("via", "future_tap");
        o.put("future_tap_count", futureTapCount.get());
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }

    // Prediction/speculative execution (the user 2026-12-28): send several
    // predicted branches {when_text, steps:[plan2 steps]} BEFORE the
    // screen appears. Tablet watches locally (120ms UI-event wait, no
    // cloud turn); first branch whose when_text appears executes its
    // steps immediately on-tablet. Hides cloud decision latency.
    private JSONObject speculateEndpoint(ReflexAccessibilityService a11y,
                                         JSONObject req) throws Exception {
        JSONArray branches = req.optJSONArray("branches");
        long timeout = Math.max(0, Math.min(60000,
                req.optLong("timeout_ms", 15000)));
        JSONObject o = new JSONObject();
        if (branches == null || branches.length() == 0) {
            o.put("ok", false); o.put("error", "need branches");
            return o;
        }
        long t0 = System.currentTimeMillis();
        long gen = stopGen.get();
        long dl = t0 + timeout;
        while (true) {
            if (stopGen.get() != gen) return err("stopped");
            long uiVersion = ReflexAccessibilityService.eventSeq.get();
            for (int i = 0; i < branches.length(); i++) {
                JSONObject b = branches.optJSONObject(i);
                if (b == null) continue;
                String when = b.optString("when_text", "").trim();
                if (when.isEmpty()) continue;
                if (a11y.findByText(when) != null
                        || scanLabelBounds(a11y, when, false) != null) {
                    o.put("matched_branch", i);
                    o.put("when_text", when);
                    o.put("waited_ms", System.currentTimeMillis() - t0);
                    JSONArray steps = b.optJSONArray("steps");
                    JSONArray results = new JSONArray();
                    boolean allOk = true;
                    if (steps != null) {
                        JSONObject ctx = new JSONObject();
                        ctx.put("gen", gen);
                        for (int s = 0; s < steps.length(); s++) {
                            JSONObject st = steps.optJSONObject(s);
                            if (st == null) continue;
                            JSONObject r = plan2Step(a11y, st, ctx);
                            results.put(r);
                            if (!r.optBoolean("ok", false)) allOk = false;
                        }
                    }
                    o.put("steps", results);
                    o.put("ok", allOk);
                    o.put("via", "speculate");
                    o.put("ms", System.currentTimeMillis() - t0);
                    return o;
                }
            }
            if (System.currentTimeMillis() >= dl) break;
            awaitUi(uiVersion, Math.min(120L, dl - System.currentTimeMillis()));
        }
        o.put("ok", false);
        o.put("error", "speculate: no branch matched");
        o.put("waited_ms", System.currentTimeMillis() - t0);
        return o;
    }

    private JSONObject panelPasteEndpoint(JSONObject req) throws Exception {
        JSONObject r = new JSONObject(req.toString());
        String panel = req.optString("panel", "3");
        int idx = panelAgentIndex(panel);
        r.put("panel", idx >= 0 ? PANEL_AGENT_NAMES[idx] : panel);
        String text = req.optString("text", req.optString("paste", ""));
        r.put("paste", text);
        if (!r.has("cell")) r.put("cell", "A1");
        JSONObject res = panelJs(r);
        res.put("cell", r.optString("cell", "A1"));
        res.put("paste_chars", text.length());
        res.put("panel_paste_count", panelPasteCount.get());
        // 10.79 read-back: queued is NOT landed (2026-12-24 panel
        // Sheet stayed empty behind a clipboard bubble while this
        // endpoint said ok). Verify the first cell text is readable
        // in the panel; report landed honestly either way.
        String first = text.split("\t")[0].split("\n")[0].trim();
        if (first.length() > 24) first = first.substring(0, 24);
        boolean landed = false; String verifyHow = "none";
        if (res.optBoolean("ok", false) && !first.isEmpty()) {
            long waitMs = Math.max(1200, Math.min(8000,
                    req.optLong("verify_wait_ms", 2200)));
            Thread.sleep(waitMs);
            try {
                JSONObject ptReq = new JSONObject();
                ptReq.put("panel", r.optString("panel"));
                ptReq.put("selector",
                        "#t-formula-bar-input,.cell-input,#t-name-box");
                JSONObject pt = panelPageText(ptReq);
                String body = pt.optString("text", "");
                if (body.contains(first)) {
                    landed = true; verifyHow = "panel_page_text";
                }
            } catch (Throwable ignored) {}
            if (!landed) {
                try {
                    ReflexAccessibilityService a11y =
                            ReflexAccessibilityService.instance;
                    if (a11y != null && scanLabelBounds(a11y, first,
                            false) != null) {
                        landed = true; verifyHow = "a11y_labels";
                    }
                } catch (Throwable ignored) {}
            }
        }
        res.put("landed", landed);
        res.put("verify", verifyHow);
        res.put("ok", landed);
        if (!landed) res.put("error",
                "panel paste queued but NOT read back (first cell '"
                + first + "' not found); do not claim written");
        return res;
    }

    private JSONObject taskStreamControl(ReflexAccessibilityService a11y,
                                         JSONObject req) throws Exception {
        String action = req.optString("action", "start");
        JSONObject o = new JSONObject();
        if (action.equals("stop")) {
            taskStreamRunning = false;
            o.put("ok", true); o.put("stopped", true);
            o.put("task_id", taskStreamId);
            o.put("frames", taskStreamFrames.get());
            o.put("changed_frames", taskStreamChanged.get());
            return o;
        }
        if (a11y == null) {
            o.put("ok", false); o.put("error", "accessibility not enabled");
            return o;
        }
        if (taskStreamRunning) {
            o.put("ok", true); o.put("already_running", true);
            o.put("task_id", taskStreamId);
            o.put("stream_active", streamActive.get());
            return o;
        }
        final long timeoutMs = Math.max(5000, Math.min(900000,
                req.optLong("timeout_ms", 600000)));
        final long intervalMs = Math.max(150, Math.min(2000,
                req.optLong("interval_ms", 280)));
        taskStreamId = req.optString("task_id",
                "task-" + System.currentTimeMillis());
        taskStreamRunning = true;
        taskStreamStartedAt = System.currentTimeMillis();
        final long gen = stopGen.get();
        final ReflexAccessibilityService svc = a11y;
        Thread th = new Thread(() -> {
            streamActive.incrementAndGet();
            streamStartedAt = System.currentTimeMillis();
            int[] prev = null;
            long deadline = System.currentTimeMillis() + timeoutMs;
            try {
                while (taskStreamRunning && stopGen.get() == gen
                        && System.currentTimeMillis() < deadline) {
                    try {
                        android.graphics.Bitmap bmp = svc.screenshotBitmap();
                        int[] thumb = thumbPixels(bmp);
                        double changed = changedFraction(prev, thumb);
                        taskStreamFrames.incrementAndGet();
                        streamLastFrameAt = System.currentTimeMillis();
                        if (prev == null || changed > 0.001) {
                            taskStreamChanged.incrementAndGet();
                            streamFramesSent.incrementAndGet();
                            prev = thumb;
                        }
                    } catch (Throwable captureErr) {
                        // Accessibility screenshot throttle: wait, retry.
                        Thread.sleep(320);
                        continue;
                    }
                    Thread.sleep(intervalMs);
                }
            } catch (Throwable ignored) {
            } finally {
                taskStreamRunning = false;
                streamActive.decrementAndGet();
            }
        }, "reflex-task-stream");
        th.setDaemon(true);
        th.start();
        o.put("ok", true);
        o.put("task_id", taskStreamId);
        o.put("started_at", taskStreamStartedAt);
        o.put("timeout_ms", timeoutMs);
        return o;
    }

    // ---------- Plan2 on-device executor (v10.70) ----------
    // One JSON plan from Muse, executed entirely on-tablet: conditional
    // branches, fallback chains, settle waits, per-step timeboxes.
    // First unrecoverable miss stops the plan and returns a compact
    // diff + numbered targets, so recovery needs no screenshot and no
    // extra read round trip. Stop generation (the user saying stop) is
    // checked between steps and inside every wait. Muse stays the
    // only brain; this is deterministic execution of Muse's own plan.
    boolean plan2Enabled() { return prefBool(this, "plan2", true); }
    static final java.util.concurrent.atomic.AtomicLong plan2Count =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong plan2Active =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long plan2LastAt = 0;
    static volatile long plan2LastMs = 0;
    static volatile String plan2LastResult = "";
    // 10.80 guarded chunks + OCR pseudo-targets (deterministic helpers,
    // Muse stays the brain): chunk = 3-8 actions in ONE plan, each step
    // precondition-checked on-tablet before it runs; false precondition
    // aborts the chunk cleanly, later steps never execute.
    static final java.util.concurrent.atomic.AtomicLong chunkCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong chunkAbortCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong chunkStepsCount =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong ocrTargetsCount =
            new java.util.concurrent.atomic.AtomicLong();

    /** Check one chunk step precondition locally. pre:
     *  {must_have:[label substrings], must_not_have:[...],
     *   package:"exact.package", wait_ms:2500}. Polls the a11y tree
     *  (no screenshot, no cloud round-trip) until it holds or times out. */
    private JSONObject checkPrecondition(ReflexAccessibilityService a11y,
            JSONObject pre, long gen) {
        JSONObject r = new JSONObject();
        long t0 = System.currentTimeMillis();
        long waitMs = Math.max(0, Math.min(8000, pre.optLong("wait_ms", 2500)));
        String wantPkg = pre.optString("package", "").trim();
        java.util.List<String> must = new java.util.ArrayList<>();
        java.util.List<String> mustNot = new java.util.ArrayList<>();
        JSONArray a = pre.optJSONArray("must_have");
        if (a != null) for (int i = 0; i < a.length(); i++)
            must.add(a.optString(i, "").trim().toLowerCase());
        a = pre.optJSONArray("must_not_have");
        if (a != null) for (int i = 0; i < a.length(); i++)
            mustNot.add(a.optString(i, "").trim().toLowerCase());
        JSONArray missing = new JSONArray(), forbidden = new JSONArray();
        String pkg = "";
        boolean ok = false;
        while (true) {
            long seqBeforeScan = ReflexAccessibilityService.eventSeq.get();
            missing = new JSONArray(); forbidden = new JSONArray();
            try {
                JSONObject snap = a11y.screenJson();
                pkg = snap.optString("package", a11y.foregroundPackage);
                java.util.List<String> labels = new java.util.ArrayList<>();
                for (String l : plan2Labels(snap)) labels.add(l.toLowerCase());
                for (String m : must) {
                    if (m.isEmpty()) continue;
                    boolean found = false;
                    for (String l : labels) if (l.contains(m)) { found = true; break; }
                    if (!found) missing.put(m);
                }
                for (String m : mustNot) {
                    if (m.isEmpty()) continue;
                    for (String l : labels) if (l.contains(m)) { forbidden.put(m); break; }
                }
            } catch (Throwable e) {
                missing.put("scan_error:" + e);
            }
            boolean pkgOk = wantPkg.isEmpty() || wantPkg.equals(pkg)
                    || wantPkg.equals(a11y.foregroundPackage);
            if (!pkgOk) {
                // topAppPackage excludes Reflex itself, so its own
                // package never appears there; check every window.
                try {
                    for (android.view.accessibility.AccessibilityNodeInfo root
                            : a11y.allRoots()) {
                        CharSequence rp = root.getPackageName();
                        if (rp != null && wantPkg.equals(rp.toString())) {
                            pkgOk = true; break;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            ok = missing.length() == 0 && forbidden.length() == 0 && pkgOk;
            if (ok || System.currentTimeMillis() - t0 >= waitMs
                    || stopGen.get() != gen) break;
            try { awaitUi(seqBeforeScan, Math.min(120L, waitMs - (System.currentTimeMillis() - t0))); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        try {
            r.put("ok", ok);
            r.put("missing", missing);
            r.put("forbidden_present", forbidden);
            r.put("package", pkg);
            if (!wantPkg.isEmpty()) r.put("want_package", wantPkg);
            r.put("waited_ms", System.currentTimeMillis() - t0);
        } catch (Throwable ignored) {}
        return r;
    }

    private java.util.LinkedHashSet<String> plan2Labels(JSONObject snap) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        JSONArray nodes = snap == null ? null : snap.optJSONArray("nodes");
        if (nodes != null) for (int i = 0; i < nodes.length() && out.size() < 300; i++) {
            JSONObject n = nodes.optJSONObject(i);
            if (n == null) continue;
            String l = n.optString("text", "").trim();
            if (l.isEmpty()) l = n.optString("contentDescription", "").trim();
            if (!l.isEmpty()) out.add(l.length() > 80 ? l.substring(0, 80) : l);
        }
        return out;
    }

    // 10.77: labels that change on their own (status bar, clocks,
    // relative-time/count status lines) must never count as a page
    // change in verify_change — they caused plain-text false-ok.
    private boolean isVolatileLabel(String l) {
        if (l == null) return true;
        String s = l.trim();
        String low = s.toLowerCase();
        if (s.isEmpty()) return true;
        if (isClockLike(s)) return true;
        if (s.matches("\\d{1,2}:\\d{2}(:\\d{2})?\\s*/.*")) return true;
        if (s.matches("\\d+%")) return true;
        if (s.matches("[\\d.]+\\s*(KB|MB|GB|B)/s")) return true;
        if (low.contains("network speed") || low.contains("status bar item")
                || low.contains("remaining battery")
                || low.contains("battery status")
                || low.contains("wi-fi signal") || low.contains("wifi signal")
                || low.startsWith("bluetooth") || low.equals("vpn")
                || low.contains("mobile signal") || low.contains("signal full")
                || low.contains("signal weak") || low.equals("on call")
                || low.contains("muse notification")) return true;
        if (low.contains(" ago") || low.contains("just now")
                || low.contains(", last ") || low.contains("last never")
                || low.matches(".*\\blast\\s+\\d+[smh]\\b.*")) return true;
        if (low.matches(".*\\b\\d+\\s+(scans|lists|plans|plan lines|taps|"
                + "waited taps|rescues|simple|hard|checks|frames)\\b.*")
                && (low.contains("last") || low.contains("idle")
                    || low.contains("on \u2014") || low.contains("ready")))
            return true;
        return false;
    }

    private java.util.LinkedHashSet<String> stableLabels(JSONObject snap) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String l : plan2Labels(snap))
            if (!isVolatileLabel(l)) out.add(l);
        return out;
    }

    private int stableLabelDelta(java.util.Set<String> before,
                                 java.util.Set<String> now) {
        int d = 0;
        for (String l : now) if (!before.contains(l)) d++;
        for (String l : before) if (!now.contains(l)) d++;
        return d;
    }

    private JSONObject plan2Diff(ReflexAccessibilityService a11y,
                                 java.util.Set<String> startLabels) {
        JSONObject d = new JSONObject();
        try {
            JSONObject snap = a11y.screenJson();
            java.util.Set<String> now = plan2Labels(snap);
            JSONArray added = new JSONArray(), removed = new JSONArray();
            for (String l : now) if (!startLabels.contains(l) && added.length() < 40) added.put(l);
            for (String l : startLabels) if (!now.contains(l) && removed.length() < 40) removed.put(l);
            d.put("package", snap.optString("package", a11y.foregroundPackage));
            d.put("added", added); d.put("removed", removed);
            d.put("label_count", now.size());
            d.put("label_hash", new java.util.TreeSet<>(now).hashCode());
            JSONObject req = new JSONObject();
            req.put("compact", true); req.put("cap", 80);
            JSONObject t = targetsJson(a11y, req);
            d.put("targets_compact", t.optString("compact", ""));
            d.put("targets_count", t.optInt("count", 0));
        } catch (Throwable e) {
            try { d.put("diff_error", String.valueOf(e)); } catch (Throwable ignored) {}
        }
        return d;
    }



    // ---------- 10.79: ad-guard that actually fires ----------
    // 2026-12-24 proof: YouTube PW Pi OTT ad, visible "Skip"/"Skip ad"
    // labels, guard_watch_count 4, fired 0. Cause: both guards required
    // clickable==true and YouTube's Skip label node is non-clickable.
    // Fix: match text OR contentDescription, clickable or not, tap the
    // bounds centre, and count fired ONLY after a rescan shows the ad
    // label gone. "Skip" matches exact-only (never substring).
    private JSONObject guardHit(JSONArray nodes,
            java.util.List<String> guards, String stepTarget) {
        if (nodes == null) return null;
        JSONObject best = null; long bestArea = Long.MAX_VALUE;
        boolean bestClick = false;
        for (String g : guards) {
            if (g == null || g.trim().isEmpty()) continue;
            if (stepTarget != null && g.equalsIgnoreCase(stepTarget.trim()))
                continue;
            String gl = g.trim().toLowerCase();
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject nd = nodes.optJSONObject(i);
                if (nd == null) continue;
                String tx = nd.optString("text", "").trim();
                String dc = nd.optString("contentDescription", "").trim();
                boolean exact = tx.equalsIgnoreCase(g)
                        || dc.equalsIgnoreCase(g);
                boolean contains = gl.contains(" ")
                        && (tx.toLowerCase().contains(gl)
                            || dc.toLowerCase().contains(gl));
                if (!exact && !contains) continue;
                JSONArray b = nd.optJSONArray("bounds");
                if (b == null || b.length() < 4) continue;
                int w = b.optInt(2) - b.optInt(0);
                int h = b.optInt(3) - b.optInt(1);
                if (w <= 0 || h <= 0 || w > 1400 || h > 500) continue;
                // Never guard-tap document/filmstrip content on the
                // left edge (2026-12-24: exact "Skip" word inside a
                // Slides deck was tapped, jumping slides). Ad Skip
                // sits right-of-centre; popups are centred.
                if ((b.optInt(0) + b.optInt(2)) / 2 < 600) continue;
                boolean click = nd.optBoolean("clickable", false);
                long area = (long) w * h;
                if (best == null || (click && !bestClick)
                        || (click == bestClick && area < bestArea)) {
                    best = new JSONObject();
                    try {
                        best.put("label", tx.isEmpty() ? dc : tx);
                        best.put("guard", g);
                        best.put("cx", (b.optInt(0) + b.optInt(2)) / 2);
                        best.put("cy", (b.optInt(1) + b.optInt(3)) / 2);
                        best.put("clickable", click);
                    } catch (Throwable ignored) {}
                    bestArea = area; bestClick = click;
                }
            }
            if (best != null && bestClick) break;
        }
        return best;
    }

    private boolean guardLabelPresent(ReflexAccessibilityService a11y,
            java.util.List<String> guards) {
        try {
            JSONArray nodes = a11y.screenJson().optJSONArray("nodes");
            return guardHit(nodes, guards, "") != null;
        } catch (Throwable e) { return true; }
    }

    /** Tap a guard hit by bounds centre; verified only when the ad
     *  label is gone on rescan. One retry, short waits (no 12s). */
    private boolean guardTapVerify(ReflexAccessibilityService a11y,
            JSONObject hit, java.util.List<String> guards)
            throws Exception {
        if (hit == null) return false;
        for (int attempt = 0; attempt < 2; attempt++) {
            ReflexAccessibilityService.markAgentAction(1500);
            if (!a11y.gesture(hit.optInt("cx"), hit.optInt("cy"),
                    hit.optInt("cx"), hit.optInt("cy"), 60))
                return false;
            lastTapAt = System.currentTimeMillis();
            Thread.sleep(500);
            if (!guardLabelPresent(a11y, guards)) return true;
        }
        return false;
    }

    private static final java.util.List<String> SAFE_GUARDS =
            java.util.Arrays.asList("Skip ad", "Skip Ads", "Skip",
                    "Not now");

    // ---------- 10.76: live eye + local hand (/task_watch) ----------
    // start: arm guard watcher for this task only (safe labels, taps
    // on-device, counted). wait: long-poll until the accessibility
    // event sequence moves past since_seq (screen changed), then
    // return seq+package+diff totals. stop: disarm. Auto-expires at
    // deadline (default 120s) and on stop-all, so it never runs idle.
    private JSONObject taskWatch(ReflexAccessibilityService a11y,
                                 JSONObject req) throws Exception {
        String action = req.optString("action", "status");
        JSONObject o = new JSONObject();
        long gen = stopGen.get();
        if (action.equals("start")) {
            long ttl = Math.max(5000, Math.min(600000,
                    req.optLong("ttl_ms", 120000)));
            boolean was = taskWatchActive;
            taskWatchActive = true;
            taskWatchStartedAt = System.currentTimeMillis();
            taskWatchDeadline = taskWatchStartedAt + ttl;
            if (!was) {
                guardWatchCount.incrementAndGet();
                final long watchGen = gen;
                new Thread(() -> {
                    java.util.List<String> safe = SAFE_GUARDS;
                    long lastSeq = -1;
                    while (taskWatchActive && stopGen.get() == watchGen
                            && System.currentTimeMillis()
                                    < taskWatchDeadline) {
                        try {
                            long seq = ReflexAccessibilityService
                                    .eventSeq.get();
                            if (seq != lastSeq) {
                                lastSeq = seq;
                                JSONArray nodes = a11y.screenJson()
                                        .optJSONArray("nodes");
                                JSONObject hit = guardHit(nodes, safe, "");
                                if (hit != null && taskWatchActive
                                        && stopGen.get() == watchGen
                                        && guardTapVerify(a11y, hit, safe)) {
                                    guardCount.incrementAndGet();
                                    guardWatchFired.incrementAndGet();
                                    guardLast = hit.optString("label");
                                    taskWatchLastGuard =
                                            hit.optString("label");
                                    Thread.sleep(400);
                                }
                            }
                            Thread.sleep(250);
                        } catch (Throwable ignored) {
                            try { Thread.sleep(400); }
                            catch (Throwable ignored2) {}
                        }
                    }
                    if (stopGen.get() == watchGen)
                        taskWatchActive = false;
                }, "reflex-guard-watch").start();
            }
            o.put("ok", true); o.put("active", true);
            o.put("already_active", was);
            o.put("event_seq",
                    ReflexAccessibilityService.eventSeq.get());
            o.put("guard_watch_count", guardWatchCount.get());
            return o;
        }
        if (action.equals("stop")) {
            taskWatchActive = false;
            o.put("ok", true); o.put("active", false);
            o.put("guard_watch_fired", guardWatchFired.get());
            o.put("guard_count", guardCount.get());
            o.put("last_guard", taskWatchLastGuard);
            return o;
        }
        if (action.equals("wait")) {
            long since = req.optLong("since_seq", -1);
            long timeout = Math.max(0, Math.min(60000,
                    req.optLong("timeout_ms", 10000)));
            long t0 = System.currentTimeMillis();
            long cur = ReflexAccessibilityService.eventSeq.get();
            if (since < 0) since = cur;
            synchronized (ReflexAccessibilityService.eventLock) {
                while (ReflexAccessibilityService.eventSeq.get() <= since
                        && System.currentTimeMillis() - t0 < timeout
                        && stopGen.get() == gen) {
                    long remain = timeout
                            - (System.currentTimeMillis() - t0);
                    if (remain <= 0) break;
                    ReflexAccessibilityService.eventLock.wait(
                            Math.min(remain, 1000));
                }
            }
            cur = ReflexAccessibilityService.eventSeq.get();
            boolean changed = cur > since;
            liveEyeCount.incrementAndGet();
            o.put("ok", true);
            o.put("changed", changed);
            o.put("event_seq", cur);
            o.put("since_seq", since);
            o.put("package", a11y.foregroundPackage);
            o.put("waited_ms", System.currentTimeMillis() - t0);
            o.put("live_eye_count", liveEyeCount.get());
            if (changed && req.optBoolean("diff", true)) {
                JSONObject d = diffJson(a11y, new JSONObject());
                o.put("diff_added", d.optInt("added_total", 0));
                o.put("diff_removed", d.optInt("removed_total", 0));
                o.put("diff_package", d.optString("package", ""));
            }
            return o;
        }
        o.put("ok", true);
        o.put("active", taskWatchActive);
        o.put("event_seq", ReflexAccessibilityService.eventSeq.get());
        o.put("guard_watch_count", guardWatchCount.get());
        o.put("guard_watch_fired", guardWatchFired.get());
        o.put("live_eye_count", liveEyeCount.get());
        return o;
    }

    // ---------- 10.75: incremental diff / route replay ----------
    // Invisible internals under Plan2/Warm Start. Deterministic only:
    // Muse remains the brain; Reflex compares and replays Muse's plans.
    private String nodeLabel(JSONObject n) {
        if (n == null) return "";
        String l = n.optString("text", "").trim();
        if (l.isEmpty()) l = n.optString("contentDescription", "").trim();
        return l.length() > 80 ? l.substring(0, 80) : l;
    }

    private boolean labelsContain(java.util.Set<String> labels, String needle) {
        if (needle == null || needle.trim().isEmpty()) return false;
        String want = needle.trim().toLowerCase();
        for (String l : labels)
            if (l.toLowerCase().contains(want)) return true;
        return false;
    }

    /** POST /diff: compare current visible labels/targets with the
     *  previous snapshot kept on-device. First call/reset = snapshot
     *  returned as added. One screen scan; compact capped lists. */
    private JSONObject diffJson(ReflexAccessibilityService a11y, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        applyScanBudget(req);
        int cap = Math.max(1, Math.min(260, req.optInt("cap", 80)));
        boolean reset = req.optBoolean("reset", false);
        JSONObject snap = req.optLong("max_age_ms", 0) > 0
                ? freshSnapshot(a11y, req.optLong("max_age_ms", 0))
                : a11y.screenJson();
        String pkg = snap.optString("package", a11y.foregroundPackage);
        JSONArray nodes = snap.optJSONArray("nodes");
        java.util.LinkedHashMap<String, JSONObject> now =
                new java.util.LinkedHashMap<>();
        java.util.HashMap<String, Integer> occurrence = new java.util.HashMap<>();
        if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
            JSONObject n = nodes.optJSONObject(i);
            if (n == null) continue;
            String label = nodeLabel(n);
            boolean click = n.optBoolean("clickable", false);
            boolean edit = n.optString("className", "").endsWith("EditText");
            if (label.isEmpty() && !click && !edit) continue;
            JSONArray b = n.optJSONArray("bounds");
            if (b == null || b.length() < 4) continue;
            String base = b.optInt(0) + "," + b.optInt(1) + ","
                    + b.optInt(2) + "," + b.optInt(3) + "|"
                    + n.optString("className", "") + "|" + click;
            int occ = occurrence.getOrDefault(base, 0);
            occurrence.put(base, occ + 1);
            JSONObject e = new JSONObject();
            e.put("label", label); e.put("bounds", b);
            e.put("clickable", click); e.put("editable", edit);
            now.put(base + "|" + occ, e);
        }
        // Compact numbered targets from the same snapshot (no 2nd scan,
        // does not inflate targets_count).
        StringBuilder compact = new StringBuilder();
        compact.append(pkg).append("\n");
        int tCount = 0;
        for (int pass = 0; pass < 2 && tCount < cap; pass++) {
            for (JSONObject e : now.values()) {
                if (tCount >= cap) break;
                boolean click = e.optBoolean("clickable", false);
                boolean edit = e.optBoolean("editable", false);
                String label = e.optString("label", "");
                if (pass == 0 && !click && !edit) continue;
                if (pass == 1 && (click || edit || label.isEmpty())) continue;
                JSONArray b = e.optJSONArray("bounds");
                tCount++;
                compact.append(tCount).append("|")
                        .append(label.replace("|", "/")).append("|")
                        .append((b.optInt(0) + b.optInt(2)) / 2).append(",")
                        .append((b.optInt(1) + b.optInt(3)) / 2).append("\n");
            }
        }
        JSONArray added = new JSONArray(), removed = new JSONArray(),
                changed = new JSONArray();
        int addedTotal = 0, removedTotal = 0, changedTotal = 0;
        long seq;
        synchronized (diffLock) {
            java.util.Map<String, JSONObject> prev =
                    (reset || diffPrev == null)
                            ? new java.util.LinkedHashMap<>() : diffPrev;
            for (java.util.Map.Entry<String, JSONObject> en : now.entrySet()) {
                JSONObject old = prev.get(en.getKey());
                if (old == null) {
                    addedTotal++;
                    if (added.length() < cap) added.put(en.getValue());
                } else if (!old.optString("label", "")
                        .equals(en.getValue().optString("label", ""))) {
                    changedTotal++;
                    if (changed.length() < cap) {
                        JSONObject c = new JSONObject();
                        c.put("from", old.optString("label", ""));
                        c.put("to", en.getValue().optString("label", ""));
                        c.put("bounds", en.getValue().optJSONArray("bounds"));
                        changed.put(c);
                    }
                }
            }
            for (java.util.Map.Entry<String, JSONObject> en : prev.entrySet()) {
                if (!now.containsKey(en.getKey())) {
                    removedTotal++;
                    if (removed.length() < cap) removed.put(en.getValue());
                }
            }
            diffPrev = now;
            diffPrevPackage = pkg;
            seq = ++diffSeq;
        }
        long quietMs = ReflexAccessibilityService.lastEventAt == 0
                ? settleQuietMs
                : System.currentTimeMillis()
                        - ReflexAccessibilityService.lastEventAt;
        JSONObject o = new JSONObject();
        o.put("ok", true); o.put("seq", seq); o.put("package", pkg);
        o.put("reset", reset);
        o.put("added", added); o.put("removed", removed);
        o.put("changed", changed);
        o.put("added_total", addedTotal);
        o.put("removed_total", removedTotal);
        o.put("changed_total", changedTotal);
        o.put("truncated", addedTotal > added.length()
                || removedTotal > removed.length()
                || changedTotal > changed.length());
        o.put("targets_compact", compact.toString());
        o.put("targets_count", tCount);
        o.put("count", now.size());
        o.put("scan_ms", snap.optLong("elapsed_ms", 0));
        o.put("settled", quietMs >= settleQuietMs);
        o.put("quiet_ms", quietMs);
        o.put("ms", System.currentTimeMillis() - t0);
        diffCount.incrementAndGet();
        diffLastMs = o.optLong("ms", 0);
        o.put("diff_count", diffCount.get());
        return o;
    }

    private JSONObject routesStore() {
        try {
            String raw = getSharedPreferences("reflex_routes", MODE_PRIVATE)
                    .getString("routes_json", "{}");
            return new JSONObject(raw == null || raw.isEmpty() ? "{}" : raw);
        } catch (Throwable e) { return new JSONObject(); }
    }

    private void routesSaveStore(JSONObject store) {
        getSharedPreferences("reflex_routes", MODE_PRIVATE).edit()
                .putString("routes_json", store.toString()).apply();
    }

    private Object substituteParams(Object v, JSONObject params) throws Exception {
        if (v instanceof String) {
            String out = (String) v;
            java.util.Iterator<String> keys = params.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                out = out.replace("{{" + k + "}}",
                        String.valueOf(params.opt(k)));
            }
            return out;
        }
        if (v instanceof JSONObject) {
            JSONObject src = (JSONObject) v;
            JSONObject out = new JSONObject();
            java.util.Iterator<String> keys = src.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                out.put(k, substituteParams(src.opt(k), params));
            }
            return out;
        }
        if (v instanceof JSONArray) {
            JSONArray src = (JSONArray) v;
            JSONArray out = new JSONArray();
            for (int i = 0; i < src.length(); i++)
                out.put(substituteParams(src.opt(i), params));
            return out;
        }
        return v;
    }

    /** POST /route: save/list/delete/replay a Muse plan as a program.
     *  Replay verifies the start signature before any tap, substitutes
     *  {{param}} in step strings, runs the Plan2 machinery, then
     *  verifies end_must_have. No visible UI; deterministic replay. */
    private JSONObject routeEndpoint(ReflexAccessibilityService a11y,
                                     JSONObject req) throws Exception {
        String action = req.optString("action", "list").trim().toLowerCase();
        if (!routeMemoryEnabled() && !action.equals("list")) {
            JSONObject off = new JSONObject();
            off.put("ok", false);
            off.put("error", "route memory is OFF (turn on in Muse Reflex > Fast Mode)");
            return off;
        }
        String name = req.optString("name", "").trim();
        JSONObject o = new JSONObject();
        synchronized (routeLock) {
            JSONObject store = routesStore();
            if (action.equals("save")) {
                JSONArray steps = req.optJSONArray("steps");
                if (name.isEmpty() || steps == null) {
                    o.put("ok", false);
                    o.put("error", "route save needs name and steps[]");
                    return o;
                }
                JSONObject route = new JSONObject();
                route.put("name", name);
                route.put("signature", req.optJSONObject("signature") == null
                        ? new JSONObject() : req.optJSONObject("signature"));
                route.put("params", req.optJSONObject("params") == null
                        ? new JSONObject() : req.optJSONObject("params"));
                route.put("steps", steps);
                route.put("end_must_have",
                        req.optJSONArray("end_must_have") == null
                                ? new JSONArray()
                                : req.optJSONArray("end_must_have"));
                if (req.has("guards")) route.put("guards", req.optJSONArray("guards"));
                if (req.has("guards_enabled"))
                    route.put("guards_enabled", req.optBoolean("guards_enabled", true));
                if (req.has("deadline_ms"))
                    route.put("deadline_ms", req.optLong("deadline_ms", 60000));
                route.put("saved_at", System.currentTimeMillis());
                store.put(name, route);
                routesSaveStore(store);
                routeSaveCount.incrementAndGet();
                o.put("ok", true); o.put("action", "save");
                o.put("name", name); o.put("steps", steps.length());
                o.put("route_save_count", routeSaveCount.get());
                return o;
            }
            if (action.equals("list")) {
                JSONArray routes = new JSONArray();
                java.util.Iterator<String> keys = store.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    JSONObject r = store.optJSONObject(k);
                    if (r == null) continue;
                    JSONObject m = new JSONObject();
                    m.put("name", k);
                    m.put("signature", r.optJSONObject("signature"));
                    m.put("steps", r.optJSONArray("steps") == null
                            ? 0 : r.optJSONArray("steps").length());
                    m.put("end_must_have", r.optJSONArray("end_must_have"));
                    m.put("saved_at", r.optLong("saved_at", 0));
                    m.put("replay_count", r.optLong("replay_count", 0));
                    m.put("miss_count", r.optLong("miss_count", 0));
                    m.put("last_replay_at", r.optLong("last_replay_at", 0));
                    m.put("last_ok", r.optBoolean("last_ok", false));
                    routes.put(m);
                }
                o.put("ok", true); o.put("action", "list");
                o.put("routes", routes); o.put("count", routes.length());
                return o;
            }
            if (action.equals("delete")) {
                boolean existed = store.has(name);
                store.remove(name);
                routesSaveStore(store);
                o.put("ok", existed); o.put("action", "delete");
                o.put("name", name);
                if (!existed) o.put("error", "unknown route: " + name);
                return o;
            }
            if (!action.equals("replay")) {
                o.put("ok", false);
                o.put("error", "unknown route action: " + action);
                return o;
            }
            JSONObject route = store.optJSONObject(name);
            if (route == null) {
                o.put("ok", false); o.put("error", "unknown route: " + name);
                return o;
            }
            if (a11y == null) {
                o.put("ok", false);
                o.put("error", "accessibility not enabled");
                return o;
            }
            long t0 = System.currentTimeMillis();
            JSONObject params = new JSONObject();
            JSONObject storedParams = route.optJSONObject("params");
            if (storedParams != null) {
                java.util.Iterator<String> keys = storedParams.keys();
                while (keys.hasNext()) {
                    String k = keys.next(); params.put(k, storedParams.opt(k));
                }
            }
            JSONObject reqParams = req.optJSONObject("params");
            if (reqParams != null) {
                java.util.Iterator<String> keys = reqParams.keys();
                while (keys.hasNext()) {
                    String k = keys.next(); params.put(k, reqParams.opt(k));
                }
            }
            JSONObject sig = route.optJSONObject("signature");
            if (sig == null) sig = new JSONObject();
            JSONObject snap = a11y.screenJson();
            String actualPkg = snap.optString("package", a11y.foregroundPackage);
            java.util.Set<String> labels = plan2Labels(snap);
            JSONArray missing = new JSONArray();
            String wantPkg = sig.optString("package", "").trim();
            if (!wantPkg.isEmpty() && !wantPkg.equals(actualPkg))
                missing.put("package:" + wantPkg);
            JSONArray mustHave = sig.optJSONArray("must_have");
            if (mustHave != null) for (int i = 0; i < mustHave.length(); i++) {
                String want = mustHave.optString(i, "");
                if (!want.trim().isEmpty() && !labelsContain(labels, want))
                    missing.put(want);
            }
            if (missing.length() > 0) {
                routeMissCount.incrementAndGet();
                o.put("ok", false); o.put("ev", "miss");
                o.put("action", "replay"); o.put("route", name);
                o.put("error", "route signature mismatch");
                o.put("expected", sig);
                o.put("actual_package", actualPkg);
                o.put("missing", missing);
                o.put("completed_steps", 0);
                o.put("stuck", false);
                o.put("diff", plan2Diff(a11y, labels));
                o.put("route_miss_count", routeMissCount.get());
                o.put("ms", System.currentTimeMillis() - t0);
                return o;
            }
            JSONArray steps = (JSONArray) substituteParams(
                    route.optJSONArray("steps") == null
                            ? new JSONArray() : route.optJSONArray("steps"),
                    params);
            JSONObject plan = new JSONObject();
            plan.put("plan_id", "route-" + name);
            plan.put("steps", steps);
            plan.put("deadline_ms", req.optLong("deadline_ms",
                    route.optLong("deadline_ms", 60000)));
            if (req.has("guards")) plan.put("guards", req.optJSONArray("guards"));
            else if (route.has("guards")) plan.put("guards", route.optJSONArray("guards"));
            if (req.has("guards_enabled"))
                plan.put("guards_enabled", req.optBoolean("guards_enabled", true));
            else if (route.has("guards_enabled"))
                plan.put("guards_enabled", route.optBoolean("guards_enabled", true));
            JSONArray events = new JSONArray();
            JSONObject done = executePlan2(a11y, plan, ev -> events.put(ev));
            JSONArray endMust = route.optJSONArray("end_must_have");
            JSONArray missingEnd = new JSONArray();
            if (endMust != null && endMust.length() > 0) {
                java.util.Set<String> endLabels =
                        plan2Labels(a11y.screenJson());
                for (int i = 0; i < endMust.length(); i++) {
                    String want = endMust.optString(i, "");
                    // End labels may use {{param}} too.
                    want = String.valueOf(substituteParams(want, params));
                    if (!want.trim().isEmpty()
                            && !labelsContain(endLabels, want))
                        missingEnd.put(want);
                }
            }
            boolean ok = done != null && done.optBoolean("ok", false)
                    && missingEnd.length() == 0;
            if (ok) routeReplayCount.incrementAndGet();
            else routeMissCount.incrementAndGet();
            route.put("replay_count", route.optLong("replay_count", 0) + (ok ? 1 : 0));
            route.put("miss_count", route.optLong("miss_count", 0) + (ok ? 0 : 1));
            route.put("last_replay_at", System.currentTimeMillis());
            route.put("last_ok", ok);
            routesSaveStore(store);
            o.put("ok", ok); o.put("action", "replay");
            o.put("route", name);
            o.put("events", events);
            o.put("completed_steps",
                    done == null ? 0 : done.optInt("completed_steps", 0));
            o.put("actual_package", a11y.foregroundPackage);
            o.put("expected_end", endMust == null ? new JSONArray() : endMust);
            o.put("missing_end", missingEnd);
            o.put("route_replay_count", routeReplayCount.get());
            o.put("route_miss_count", routeMissCount.get());
            o.put("ms", System.currentTimeMillis() - t0);
            return o;
        }
    }

    private JSONObject plan2Expected(JSONObject step) {
        JSONObject e = new JSONObject();
        try {
            if (step == null) return e;
            e.put("op", step.optString("op", step.optString("type", "")));
            for (String k : new String[]{"name", "text", "contains",
                    "name_contains", "pkg", "package", "url", "tag"}) {
                String v = step.optString(k, "");
                if (!v.isEmpty()) e.put(k, v);
            }
            if (step.has("any")) e.put("any", step.optJSONArray("any"));
            if (step.has("n")) e.put("n", step.optInt("n", 0));
        } catch (Throwable ignored) {}
        return e;
    }

    // Wake on UI changes, with a bounded fallback for silent apps.
    private static void awaitUi(long seq, long cap) throws InterruptedException {
        if (cap <= 0) return;
        long started = android.os.SystemClock.elapsedRealtime();
        synchronized (ReflexAccessibilityService.eventLock) {
            if (seq == ReflexAccessibilityService.eventSeq.get())
                ReflexAccessibilityService.eventLock.wait(cap);
        }
        // Bound repeated scans during event storms to roughly one per frame.
        long gap = Math.min(16L, cap) - (android.os.SystemClock.elapsedRealtime() - started);
        if (gap > 0) Thread.sleep(gap);
    }

    private static String visibleLabels(JSONArray nodes) {
        StringBuilder labels = new StringBuilder();
        if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
            JSONObject node = nodes.optJSONObject(i);
            if (node == null) continue;
            String text = node.optString("text", "").trim();
            if (text.isEmpty()) text = node.optString("contentDescription", "").trim();
            if (!text.isEmpty()) labels.append(text).append('|');
        }
        return labels.toString();
    }

    private boolean plan2WaitText(ReflexAccessibilityService a11y, JSONArray any,
                                 long timeoutMs, long gen) throws Exception {
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
        while (true) {
            long uiVersion = ReflexAccessibilityService.eventSeq.get();
            for (int i = 0; i < any.length(); i++) {
                String s = any.optString(i, "");
                if (!s.isEmpty() && a11y.findByText(s) != null) return true;
            }
            if (stopGen.get() != gen) return false;
            if (System.currentTimeMillis() >= deadline) return false;
            awaitUi(uiVersion, Math.min(80L, deadline - System.currentTimeMillis()));
        }
    }

    private JSONArray plan2Any(JSONObject step) {
        JSONArray any = step.optJSONArray("any");
        if (any != null && any.length() > 0) return any;
        any = new JSONArray();
        String s = step.optString("contains",
                step.optString("text", step.optString("name", "")));
        if (!s.isEmpty()) any.put(s);
        return any;
    }

    private boolean plan2Settle(ReflexAccessibilityService a11y, long timeoutMs,
                                long quietMs, long gen) throws Exception {
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
        long lastHash = screenHash(a11y.screenJson(), false);
        long quietSince = System.currentTimeMillis();
        while (true) {
            Thread.sleep(80);
            long h = screenHash(a11y.screenJson(), false);
            long now = System.currentTimeMillis();
            if (h != lastHash) { lastHash = h; quietSince = now; }
            if (now - quietSince >= quietMs) return true;
            if (stopGen.get() != gen) return false;
            if (now >= deadline) return false;
        }
    }

    /** Execute one plan2 step (no fallback handling here). */
    private JSONObject plan2Step(ReflexAccessibilityService a11y, JSONObject step,
                                 JSONObject ctx) throws Exception {
        JSONObject r = new JSONObject();
        String op = step.optString("op", step.optString("type", ""));
        r.put("op", op);
        long gen = ctx.optLong("gen", stopGen.get());
        long timeout = step.optLong("timeout_ms", 4000);
        boolean ok = false;
        ReflexAccessibilityService.markAgentAction(1500);
        try {
            switch (op) {
                case "open_app": {
                    String pkg = step.optString("pkg", step.optString("package", ""));
                    if (pkg.isEmpty() && !step.optString("name", "").isEmpty()) {
                        String[] hit = resolveAppByName(step.optString("name"));
                        if (hit != null) { pkg = hit[0]; r.put("label", hit[1]); }
                    }
                    r.put("package", pkg);
                    Intent launch = pkg.isEmpty() ? null
                            : getPackageManager().getLaunchIntentForPackage(pkg);
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(launch); ok = true;
                    }
                    break;
                }
                case "wait_text":
                    ok = plan2WaitText(a11y, plan2Any(step), timeout, gen);
                    break;
                case "expect": case "assert_text": case "expect_text":
                    ok = plan2WaitText(a11y, plan2Any(step),
                            step.optLong("timeout_ms", 1500), gen);
                    break;
                case "tap_name": case "tap_text": {
                    String name = step.optString("name", step.optString("text", "")).trim();
                    r.put("name", name);
                    if (name.isEmpty()) { r.put("error", "empty tap name"); break; }
                    AccessibilityNodeInfo n = null;
                    long dl = System.currentTimeMillis() + Math.max(0, timeout);
                    while (n == null) {
                        long uiVersion = ReflexAccessibilityService.eventSeq.get();
                        n = a11y.findByText(name);
                        if (n != null || System.currentTimeMillis() >= dl
                                || stopGen.get() != gen) break;
                        awaitUi(uiVersion, Math.min(80L, dl - System.currentTimeMillis()));
                    }
                    if (n != null && stopGen.get() == gen) {
                        // verify_change steps must change the stable
                        // screen or they miss (fallback then runs).
                        boolean verify = step.optBoolean("verify_change", false);
                        java.util.Set<String> before = null;
                        String beforePkg = a11y.foregroundPackage;
                        if (verify) {
                            try { before = stableLabels(a11y.screenJson()); }
                            catch (Throwable ignored) {}
                        }
                        humanGuard(step);
                        boolean tapped = a11y.clickNode(n);
                        lastTapAt = System.currentTimeMillis();
                        ok = tapped;
                        if (verify && tapped && before != null) {
                            ok = false;
                            long vdl = System.currentTimeMillis()
                                    + Math.max(300, Math.min(6000,
                                            step.optLong("verify_ms", 2500)));
                            while (System.currentTimeMillis() < vdl
                                    && stopGen.get() == gen) {
                                awaitUi(ReflexAccessibilityService.eventSeq.get(),
                                        Math.min(150L, vdl - System.currentTimeMillis()));
                                if (stopGen.get() != gen) break;
                                try {
                                    java.util.Set<String> now =
                                            stableLabels(a11y.screenJson());
                                    int d = stableLabelDelta(before, now);
                                    r.put("label_delta", d);
                                    if (d > 0 || !beforePkg.equals(
                                            a11y.foregroundPackage)) {
                                        ok = true; break;
                                    }
                                } catch (Throwable ignored) {}
                            }
                            r.put("screen_changed", ok);
                            if (!ok) r.put("error",
                                    "tap landed but screen did not change"
                                    + " (plain text?): " + name);
                        }
                    }
                    break;
                }
                case "tap_target": {
                    JSONObject req = new JSONObject();
                    req.put("n", step.optInt("n", 0));
                    JSONObject t = tapTarget(a11y, req);
                    r.put("label", t.optString("label", ""));
                    ok = t.optBoolean("ok", false);
                    break;
                }
                case "tap_target_fresh": {
                    String want = step.optString("name_contains",
                            step.optString("name", "")).trim().toLowerCase();
                    // exact_label is a BOOLEAN. A string value (the
                    // 2026-12-24 Slides mistake) means: exact-match
                    // that string. Never silently substring-match.
                    Object exObj = step.opt("exact_label");
                    boolean exactLabel = exObj instanceof Boolean
                            ? (Boolean) exObj : exObj != null;
                    if (exObj instanceof String
                            && !((String) exObj).trim().isEmpty())
                        want = ((String) exObj).trim().toLowerCase();
                    // Empty want would contains("")-match every target.
                    if (want.isEmpty()) { r.put("error", "empty name_contains"); break; }
                    JSONObject req = new JSONObject(); req.put("cap", 260);
                    JSONObject t = targetsJson(a11y, req);
                    JSONArray ts = t.optJSONArray("targets");
                    int found = 0; String label = "";
                    boolean skipExact = step.optBoolean("skip_exact", false);
                    int minCy = step.optInt("min_cy", 0);
                    if (ts != null) for (int i = 0; i < ts.length(); i++) {
                        JSONObject cand = ts.optJSONObject(i);
                        if (cand == null) continue;
                        String cl = cand.optString("label", "");
                        String clNorm = cl.trim().toLowerCase()
                                .replace('+', ' ');
                        String wantNorm = want.replace('+', ' ');
                        if (exactLabel
                                ? !(clNorm.equals(wantNorm)
                                    || cl.trim().equalsIgnoreCase(want))
                                : !(clNorm.contains(wantNorm)
                                    || cl.toLowerCase().contains(want)))
                            continue;
                        if (minCy > 0 && cand.optInt("cy", 0) < minCy)
                            continue;
                        // Never tap the search field / suggestion chrome
                        // when hunting a result (YouTube route failure).
                        if (cand.optBoolean("editable", false)
                                && !step.optBoolean("allow_editable", false))
                            continue;
                        if (cl.toLowerCase().startsWith("edit suggestion"))
                            continue;
                        if (skipExact && cl.trim().equalsIgnoreCase(want))
                            continue;
                        if (cand.optBoolean("clickable", false)) {
                            found = cand.optInt("n"); label = cl; break;
                        }
                        if (found == 0) {
                            found = cand.optInt("n"); label = cl;
                        }
                    }
                    r.put("label", label); r.put("n", found);
                    if (found > 0) {
                        boolean verify = step.optBoolean(
                                "verify_change", false);
                        java.util.Set<String> before = null;
                        String beforePkg = a11y.foregroundPackage;
                        if (verify) {
                            try { before = stableLabels(a11y.screenJson()); }
                            catch (Throwable ignored) {}
                        }
                        JSONObject treq = new JSONObject(); treq.put("n", found);
                        ok = tapTarget(a11y, treq).optBoolean("ok", false);
                        if (verify && ok && before != null) {
                            ok = false;
                            long vdl = System.currentTimeMillis()
                                    + Math.max(300, Math.min(6000,
                                            step.optLong("verify_ms", 2500)));
                            while (System.currentTimeMillis() < vdl
                                    && stopGen.get() == gen) {
                                awaitUi(ReflexAccessibilityService.eventSeq.get(),
                                        Math.min(150L, vdl - System.currentTimeMillis()));
                                if (stopGen.get() != gen) break;
                                try {
                                    int d = stableLabelDelta(before,
                                            stableLabels(a11y.screenJson()));
                                    r.put("label_delta", d);
                                    if (d > 0 || !beforePkg.equals(
                                            a11y.foregroundPackage)) {
                                        ok = true; break;
                                    }
                                } catch (Throwable ignored) {}
                            }
                            r.put("screen_changed", ok);
                            if (!ok) r.put("error",
                                    "tap landed but screen did not change"
                                    + " (plain text?): " + label);
                        }
                    }
                    break;
                }
                case "ocr_tap": {
                    String want = step.optString("text", "").trim().toLowerCase();
                    if (want.isEmpty()) { r.put("error", "empty ocr text"); break; }
                    JSONObject ocr = ocrJson(a11y);
                    JSONArray lines = ocr.optJSONArray("lines");
                    if (lines != null) for (int i = 0; i < lines.length() && !ok; i++) {
                        JSONObject ln = lines.optJSONObject(i);
                        if (ln == null || !ln.optString("text", "")
                                .toLowerCase().contains(want)) continue;
                        JSONArray b = ln.optJSONArray("bounds");
                        if (b == null || b.length() < 4) continue;
                        int cx = (b.optInt(0) + b.optInt(2)) / 2;
                        int cy = (b.optInt(1) + b.optInt(3)) / 2;
                        humanGuard(step);
                        ok = a11y.gesture(cx, cy, cx, cy, 60);
                        lastTapAt = System.currentTimeMillis();
                        r.put("ocr_text", ln.optString("text", ""));
                    }
                    break;
                }
                case "tap_xy": {
                    humanGuard(step);
                    float x = (float) step.optDouble("x", 0);
                    float y = (float) step.optDouble("y", 0);
                    ok = a11y.gesture(x, y, x, y, step.optLong("duration_ms", 60));
                    lastTapAt = System.currentTimeMillis();
                    break;
                }
                case "assert_focused": {
                    // Prove focus is in the named field BEFORE typing
                    // (Sheets Name Box failure: "A1" typed into a cell
                    // because focus was never verified).
                    String wantF = step.optString("name_contains",
                            step.optString("name", "")).trim()
                            .toLowerCase();
                    AccessibilityNodeInfo ff = a11y.findFocusedEditable();
                    String fl = "";
                    if (ff != null) {
                        CharSequence ft = ff.getText();
                        CharSequence fd = ff.getContentDescription();
                        fl = ((ft == null ? "" : ft.toString()) + " "
                                + (fd == null ? "" : fd.toString()))
                                .trim();
                        r.put("focused_label", fl);
                        r.put("focused_class", ff.getClassName() == null
                                ? "" : ff.getClassName().toString());
                    }
                    ok = ff != null && (wantF.isEmpty()
                            || fl.toLowerCase().contains(wantF));
                    if (!ok) r.put("error",
                            "focus not in named field: want " + wantF
                            + " focused=" + fl);
                    break;
                }
                case "type": case "type_text": {
                    String text = step.optString("text", "");
                    String via = step.optString("via", "set_text");
                    AccessibilityNodeInfo f = a11y.findFocusedEditable();
                    String reqFocus = step.optString(
                            "require_focus_contains", "").trim()
                            .toLowerCase();
                    if (!reqFocus.isEmpty()) {
                        String fl = "";
                        if (f != null) {
                            CharSequence ft = f.getText();
                            CharSequence fd = f.getContentDescription();
                            fl = ((ft == null ? "" : ft.toString()) + " "
                                    + (fd == null ? "" : fd.toString()))
                                    .trim().toLowerCase();
                        }
                        if (f == null || !fl.contains(reqFocus)) {
                            r.put("error", "refusing to type: focus is '"
                                    + fl + "', need '" + reqFocus + "'");
                            break;
                        }
                    }
                    if (!via.equals("paste") && f != null && a11y.setText(f, text)) {
                        ok = true; r.put("via_used", "set_text");
                    } else {
                        ClipboardManager cm = (ClipboardManager)
                                getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("reflex", text));
                        if (f == null) f = a11y.findFocusedEditable();
                        if (f != null) {
                            ok = f.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                            r.put("via_used", "paste");
                        }
                    }
                    r.put("chars", text.length());
                    // verify_text is real now (gate required it, Java
                    // ignored it): read back a label containing it.
                    String verifyText = step.optString("verify_text", "")
                            .trim();
                    if (ok && !verifyText.isEmpty()) {
                        long vdl = System.currentTimeMillis()
                                + Math.max(500, Math.min(6000,
                                        step.optLong("verify_ms", 3000)));
                        boolean seen = false;
                        while (System.currentTimeMillis() < vdl && stopGen.get() == gen) {
                            long verifySeq = ReflexAccessibilityService.eventSeq.get();
                            if (a11y.findByText(verifyText) != null
                                    || scanLabelBounds(a11y, verifyText,
                                            false) != null) {
                                seen = true; break;
                            }
                            awaitUi(verifySeq, Math.min(150L, vdl - System.currentTimeMillis()));
                        }
                        r.put("verify_text_seen", seen);
                        if (!seen) {
                            ok = false;
                            r.put("error", "typed/pasted but verify_text "
                                    + "not read back: " + verifyText);
                        }
                    }
                    break;
                }
                case "key": {
                    String action = step.optString("action", step.optString("key", ""));
                    r.put("key", action);
                    ok = globalAction(a11y, action);
                    if (!ok) {
                        String code = action.equals("enter") ? "66"
                                : action.equals("search") ? "84"
                                : action.equals("tab") ? "61" : "";
                        if (!code.isEmpty()) {
                            JSONObject req = new JSONObject();
                            req.put("command", "input keyevent " + code);
                            req.put("elevated", true); req.put("timeout_ms", 3000);
                            ok = runShell(req).optBoolean("ok", false);
                        }
                    }
                    break;
                }
                case "scroll": {
                    JSONObject st = new JSONObject();
                    st.put("type", "scroll"); st.put("dir", step.optString("dir", "down"));
                    ok = runStep(a11y, st);
                    break;
                }
                case "swipe":
                    ok = a11y.gesture((float) step.optDouble("x1", 0),
                            (float) step.optDouble("y1", 0),
                            (float) step.optDouble("x2", 0),
                            (float) step.optDouble("y2", 0),
                            step.optLong("duration_ms", 300));
                    break;
                case "scroll_until": {
                    String want = step.optString("text", "").trim();
                    if (want.isEmpty()) { r.put("error", "empty scroll_until text"); break; }
                    int max = Math.max(1, Math.min(30, step.optInt("max", 12)));
                    for (int i = 0; i <= max && !ok; i++) {
                        if (a11y.findByText(want) != null) { ok = true; r.put("scrolls", i); break; }
                        if (i == max || stopGen.get() != gen) break;
                        JSONObject st = new JSONObject();
                        st.put("type", "scroll"); st.put("dir", step.optString("dir", "down"));
                        runStep(a11y, st);
                        plan2Settle(a11y, 1500, 200, gen);
                    }
                    break;
                }
                case "wait_settle":
                    ok = plan2Settle(a11y, timeout,
                            step.optLong("quiet_ms", settleQuietMs), gen);
                    break;
                case "wait_changed": {
                    JSONObject st = new JSONObject();
                    st.put("type", "wait_changed"); st.put("timeout_ms", timeout);
                    if (step.has("since_hash")) st.put("since_hash", step.optString("since_hash"));
                    ok = runStep(a11y, st);
                    break;
                }
                case "wait_ms": {
                    // Interruptible wait: logo stop lands within ~50ms,
                    // not after the whole wait finishes.
                    long waitEnd = System.currentTimeMillis()
                            + Math.max(0, Math.min(30000, step.optLong("ms", 500)));
                    while (System.currentTimeMillis() < waitEnd
                            && stopGen.get() == gen)
                        Thread.sleep(Math.min(50,
                                Math.max(1, waitEnd - System.currentTimeMillis())));
                    ok = stopGen.get() == gen;
                    break;
                }
                case "if_text": {
                    boolean present = plan2WaitText(a11y, plan2Any(step),
                            step.optLong("timeout_ms", 800), gen);
                    r.put("present", present);
                    JSONArray branch = present ? step.optJSONArray("then")
                            : step.optJSONArray("else");
                    ok = true;
                    if (branch != null) {
                        JSONArray sub = new JSONArray();
                        for (int i = 0; i < branch.length(); i++) {
                            JSONObject sr = plan2Exec(a11y, branch.optJSONObject(i), ctx);
                            sub.put(sr);
                            if (!sr.optBoolean("ok", false)) { ok = false; break; }
                        }
                        r.put("branch", sub);
                    }
                    break;
                }
                case "emit": {
                    JSONObject collected = ctx.optJSONObject("collected");
                    if (collected == null) { collected = new JSONObject(); ctx.put("collected", collected); }
                    String tag = step.optString("tag", "emit");
                    JSONArray labels = new JSONArray();
                    for (String l : plan2Labels(a11y.screenJson()))
                        if (labels.length() < 40) labels.put(l);
                    collected.put(tag, labels);
                    collected.put(tag + "_package", a11y.foregroundPackage);
                    r.put("tag", tag); ok = true;
                    break;
                }
                case "shell": {
                    JSONObject req = new JSONObject();
                    req.put("command", step.optString("command", ""));
                    req.put("elevated", step.optBoolean("elevated", true));
                    req.put("timeout_ms", step.optLong("timeout_ms", 30000));
                    JSONObject res = runShell(req);
                    r.put("stdout", res.optString("stdout", "").length() > 2000
                            ? res.optString("stdout", "").substring(0, 2000)
                            : res.optString("stdout", ""));
                    r.put("exit", res.optInt("exit", res.optInt("exit_code", -1)));
                    ok = res.optBoolean("ok", false);
                    String want = step.optString("expect_contains", "");
                    if (ok && !want.isEmpty())
                        ok = res.optString("stdout", "").contains(want);
                    break;
                }
                case "panel": case "panel_open": case "panel_paste":
                case "panel_type": case "panel_js": case "panel_scroll":
                case "panel_focus": case "panel_close": {
                    if (op.equals("panel_close")) {
                        ok = closePanel().optBoolean("ok", true);
                        break;
                    }
                    int idx = panelAgentIndex(step.optString("panel", "1"));
                    if (idx < 0) { r.put("error", "bad panel"); break; }
                    JSONObject req = new JSONObject(step.toString());
                    if (op.equals("panel_open")) req.put("action", "open");
                    else if (op.equals("panel_paste")) req.put("action", "paste");
                    else if (op.equals("panel_type")) req.put("action", "type");
                    else if (op.equals("panel_js")) req.put("action", "js");
                    else if (op.equals("panel_scroll")) req.put("action", "scroll");
                    else if (op.equals("panel_focus")) req.put("action", "focus");
                    JSONObject res = runPanelAgentCommand(idx, req);
                    r.put("panel", idx + 1);
                    r.put("action", req.optString("action", "open"));
                    if (res.has("url")) r.put("url", res.optString("url", ""));
                    ok = res.optBoolean("ok", false);
                    break;
                }
                case "open_url": {
                    String url = step.optString("url", "");
                    Intent view = new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(url));
                    String pkg = step.optString("pkg", step.optString("package", ""));
                    if (!pkg.isEmpty()) view.setPackage(pkg);
                    view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(view); ok = true; }
                    catch (Throwable e) { r.put("error", String.valueOf(e)); }
                    r.put("url", url);
                    break;
                }
                case "drag": case "orbit": {
                    // Slow stroke: canvas draw, 3D orbit/pan, slider drag.
                    humanGuard(step);
                    ok = a11y.gesture((float) step.optDouble("x1", 0),
                            (float) step.optDouble("y1", 0),
                            (float) step.optDouble("x2", 0),
                            (float) step.optDouble("y2", 0),
                            Math.max(50, step.optLong("duration_ms", 600)));
                    lastTapAt = System.currentTimeMillis();
                    break;
                }
                case "long_press_xy": {
                    humanGuard(step);
                    float x = (float) step.optDouble("x", 0);
                    float y = (float) step.optDouble("y", 0);
                    ok = a11y.gesture(x, y, x, y, step.optLong("duration_ms", 700));
                    lastTapAt = System.currentTimeMillis();
                    break;
                }
                case "long_press_name": {
                    String lpName = step.optString("name",
                            step.optString("text", "")).trim();
                    if (lpName.isEmpty()) { r.put("error", "empty long_press name"); break; }
                    AccessibilityNodeInfo n = a11y.findByText(lpName);
                    if (n != null) {
                        android.graphics.Rect b = new android.graphics.Rect();
                        n.getBoundsInScreen(b);
                        humanGuard(step);
                        ok = a11y.gesture(b.centerX(), b.centerY(),
                                b.centerX(), b.centerY(),
                                step.optLong("duration_ms", 700));
                        lastTapAt = System.currentTimeMillis();
                    }
                    break;
                }
                case "pinch": {
                    // Two-finger zoom for canvas/3D/maps.
                    int[] ds = a11y.displaySize();
                    float cx = (float) step.optDouble("cx", ds[0] / 2.0);
                    float cy = (float) step.optDouble("cy", ds[1] / 2.0);
                    float from = (float) step.optDouble("from", 120);
                    float to = (float) step.optDouble("to", 420);
                    long dur = Math.max(100, step.optLong("duration_ms", 500));
                    android.graphics.Path p1 = new android.graphics.Path();
                    p1.moveTo(cx - from, cy); p1.lineTo(cx - to, cy);
                    android.graphics.Path p2 = new android.graphics.Path();
                    p2.moveTo(cx + from, cy); p2.lineTo(cx + to, cy);
                    android.accessibilityservice.GestureDescription.Builder gb =
                            new android.accessibilityservice.GestureDescription.Builder();
                    gb.addStroke(new android.accessibilityservice
                            .GestureDescription.StrokeDescription(p1, 0, dur));
                    gb.addStroke(new android.accessibilityservice
                            .GestureDescription.StrokeDescription(p2, 0, dur));
                    final java.util.concurrent.CountDownLatch latch =
                            new java.util.concurrent.CountDownLatch(1);
                    final boolean[] done = {false};
                    boolean sent = a11y.dispatchGesture(gb.build(),
                            new android.accessibilityservice.AccessibilityService
                                    .GestureResultCallback() {
                                public void onCompleted(android.accessibilityservice
                                        .GestureDescription g) {
                                    done[0] = true; latch.countDown();
                                }
                                public void onCancelled(android.accessibilityservice
                                        .GestureDescription g) { latch.countDown(); }
                            }, null);
                    if (sent) latch.await(dur + 2000,
                            java.util.concurrent.TimeUnit.MILLISECONDS);
                    ok = done[0];
                    break;
                }
                case "file_write": {
                    JSONObject req = new JSONObject();
                    req.put("path", step.optString("path", ""));
                    if (step.has("base64")) req.put("base64", step.optString("base64"));
                    else req.put("text", step.optString("text", ""));
                    JSONObject res = writeFile(req);
                    r.put("path", res.optString("path", ""));
                    r.put("size", res.optLong("size", 0));
                    ok = res.optBoolean("ok", false);
                    if (!ok) r.put("error", res.optString("error", ""));
                    break;
                }
                case "clipboard_set": {
                    ClipboardManager cm = (ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("reflex",
                            step.optString("text", "")));
                    ok = true;
                    break;
                }
                case "repeat": {
                    int times = Math.max(1, Math.min(200, step.optInt("times", 1)));
                    JSONArray subSteps = step.optJSONArray("steps");
                    ok = subSteps != null;
                    int ran = 0;
                    if (subSteps != null) for (int t = 0; t < times && ok; t++) {
                        if (stopGen.get() != gen) { ok = false; break; }
                        for (int i = 0; i < subSteps.length(); i++) {
                            JSONObject sr = plan2Exec(a11y,
                                    subSteps.optJSONObject(i), ctx);
                            ran++;
                            if (!sr.optBoolean("ok", false)) { ok = false; break; }
                        }
                    }
                    r.put("ran", ran);
                    break;
                }
                case "collect_targets": {
                    JSONObject collected = ctx.optJSONObject("collected");
                    if (collected == null) { collected = new JSONObject(); ctx.put("collected", collected); }
                    JSONObject req = new JSONObject();
                    req.put("compact", true); req.put("cap", step.optInt("cap", 80));
                    JSONObject t = targetsJson(a11y, req);
                    collected.put(step.optString("tag", "targets"),
                            t.optString("compact", ""));
                    ok = true;
                    break;
                }
                default:
                    r.put("error", "unknown op: " + op);
                    ok = false;
            }
        } finally {
            ReflexAccessibilityService.markAgentAction(800);
        }
        r.put("ok", ok);
        return r;
    }

    /** One step with its fallback chain; first success wins. */
    private JSONObject plan2Exec(ReflexAccessibilityService a11y, JSONObject step,
                                 JSONObject ctx) throws Exception {
        if (step == null) {
            JSONObject r = new JSONObject(); r.put("ok", false);
            r.put("error", "null step"); return r;
        }
        long t0 = System.currentTimeMillis();
        JSONObject r = plan2Step(a11y, step, ctx);
        if (!r.optBoolean("ok", false)) {
            JSONArray fb = step.optJSONArray("fallback");
            if (fb != null) for (int i = 0; i < fb.length(); i++) {
                if (stopGen.get() != ctx.optLong("gen", stopGen.get())) break;
                JSONObject fr = plan2Step(a11y, fb.optJSONObject(i), ctx);
                fr.put("fallback_index", i);
                if (fr.optBoolean("ok", false)) {
                    fr.put("recovered_from", r.optString("op", ""));
                    r = fr; break;
                }
                r.put("fallback_" + i, fr);
            }
        }
        r.put("ms", System.currentTimeMillis() - t0);
        return r;
    }

    /** POST /plan2: NDJSON events step_ok / guard / miss / done. */
    private void streamPlan2(ReflexAccessibilityService a11y, JSONObject plan,
                             OutputStream out) throws Exception {
        writeChunkedHead(out);
        try {
            executePlan2(a11y, plan, ev -> {
                try {
                    writeChunk(out, (ev.toString() + "\n")
                            .getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        } finally {
            try { writeChunk(out, new byte[0]); } catch (Throwable ignored) {}
        }
    }

    /** Plan2 core shared by /plan2 streaming and /route replay.
     *  Guards (10.75, invisible under Plan2): before each step, tap a
     *  present clickable guard label (safe defaults Skip ad/Skip Ads/
     *  Not now; Allow/Delete/Send/Cancel are never guard-tapped).
     *  Guard checks reuse the plan-start snapshot and only rescan when
     *  an accessibility event says the screen changed, so a quiet
     *  screen costs no extra scan per step. Miss events carry a
     *  problem packet: expected, completed_steps, actual_package,
     *  diff+targets_compact, stuck flag. Stop generation is checked
     *  between steps and inside waits, as before. */
    private JSONObject executePlan2(ReflexAccessibilityService a11y,
                                    JSONObject plan,
                                    java.util.function.Consumer<JSONObject> sink)
            throws Exception {
        long planT0 = System.currentTimeMillis();
        long gen = stopGen.get();
        plan2Count.incrementAndGet(); plan2Active.incrementAndGet();
        showToolIndicator("plan2 running");
        plan2LastAt = planT0;
        JSONObject done = null;
        try {
            JSONArray steps = plan.optJSONArray("steps");
            if (steps == null) steps = new JSONArray();
            long deadline = planT0 + Math.max(1000,
                    Math.min(300000, plan.optLong("deadline_ms", 60000)));
            int resumeFrom = Math.max(0, plan.optInt("resume_from", 0));
            JSONObject ctx = new JSONObject();
            ctx.put("gen", gen);
            ctx.put("collected", new JSONObject());
            JSONObject startSnap = null;
            java.util.Set<String> startLabels;
            try {
                startSnap = a11y.screenJson();
                startLabels = plan2Labels(startSnap);
            } catch (Throwable e) {
                startLabels = new java.util.LinkedHashSet<>();
            }
            // Guard list: plan-provided or safe defaults.
            boolean guardsEnabled = plan.optBoolean("guards_enabled", true);
            java.util.List<String> guards = new java.util.ArrayList<>();
            JSONArray guardArr = plan.optJSONArray("guards");
            if (guardArr == null) {
                guards.addAll(SAFE_GUARDS);
            } else {
                for (int gi = 0; gi < guardArr.length(); gi++) {
                    String g = guardArr.optString(gi, "").trim();
                    String gl = g.toLowerCase();
                    if (g.isEmpty() || gl.equals("allow") || gl.equals("delete")
                            || gl.equals("send") || gl.equals("cancel")
                            || gl.startsWith("allow ") || gl.startsWith("delete ")
                            || gl.startsWith("send ") || gl.startsWith("cancel "))
                        continue;
                    guards.add(g);
                }
            }
            JSONObject guardSnap = startSnap;
            long guardEventAt = ReflexAccessibilityService.lastEventAt;
            int guardChecks = 0; long guardCheckMs = 0; int guardsFired = 0;
            boolean chunkMode = prefBool(this, "guarded_chunk", true)
                    && plan.optBoolean("chunk", false);
            if (!chunkMode) for (int ci = 0; ci < steps.length(); ci++) {
                JSONObject cs = steps.optJSONObject(ci);
                if (cs != null && cs.optJSONObject("pre") != null
                        && prefBool(this, "guarded_chunk", true)) {
                    chunkMode = true; break;
                }
            }
            if (chunkMode) chunkCount.incrementAndGet();
            JSONObject hello = new JSONObject();
            hello.put("ev", "plan_start");
            hello.put("chunk", chunkMode);
            hello.put("plan_id", plan.optString("plan_id", ""));
            hello.put("steps", steps.length());
            hello.put("resume_from", resumeFrom);
            hello.put("guards_enabled", guardsEnabled);
            sink.accept(hello);
            java.util.HashSet<String> doneKeys = new java.util.HashSet<>();
            boolean allOk = true; int missIndex = -1; boolean stopped = false;
            int completedSteps = 0;
            for (int i = 0; i < steps.length(); i++) {
                if (stopGen.get() != gen) { stopped = true; allOk = false; break; }
                JSONObject step = steps.optJSONObject(i);
                String key = step == null ? "" : step.optString("key", "");
                if (i < resumeFrom || (!key.isEmpty() && doneKeys.contains(key))) {
                    JSONObject ev = new JSONObject();
                    ev.put("ev", "step_skip"); ev.put("i", i); ev.put("key", key);
                    sink.accept(ev);
                    completedSteps++;
                    continue;
                }
                if (System.currentTimeMillis() > deadline) {
                    allOk = false; missIndex = i;
                    JSONObject ev = new JSONObject();
                    ev.put("ev", "miss"); ev.put("i", i);
                    ev.put("error", "plan deadline exceeded");
                    JSONObject diff = plan2Diff(a11y, startLabels);
                    ev.put("diff", diff);
                    ev.put("expected", plan2Expected(step));
                    ev.put("completed_steps", completedSteps);
                    ev.put("actual_package", diff.optString("package",
                            a11y.foregroundPackage));
                    ev.put("stuck", false);
                    sink.accept(ev);
                    break;
                }
                // Automatic guards before the step (max 3 popups).
                if (guardsEnabled && !guards.isEmpty() && step != null) {
                    String stepTarget = step.optString("name",
                            step.optString("text", "")).trim();
                    for (int gTry = 0; gTry < 3; gTry++) {
                        if (stopGen.get() != gen) break;
                        long gc0 = System.currentTimeMillis();
                        if (guardSnap == null
                                || ReflexAccessibilityService.lastEventAt
                                        != guardEventAt) {
                            try { guardSnap = a11y.screenJson(); }
                            catch (Throwable e) { guardSnap = null; }
                            guardEventAt =
                                    ReflexAccessibilityService.lastEventAt;
                        }
                        guardChecks++;
                        JSONArray gNodes = guardSnap == null ? null
                                : guardSnap.optJSONArray("nodes");
                        JSONObject hit = guardHit(gNodes, guards,
                                stepTarget);
                        guardCheckMs += System.currentTimeMillis() - gc0;
                        if (hit == null) break;
                        boolean gOk = guardTapVerify(a11y, hit, guards);
                        if (!gOk) break;
                        guardCount.incrementAndGet();
                        guardLast = hit.optString("label");
                        guardsFired++;
                        JSONObject gev = new JSONObject();
                        gev.put("ev", "guard"); gev.put("i", i);
                        gev.put("label", hit.optString("label"));
                        gev.put("clickable",
                                hit.optBoolean("clickable", false));
                        gev.put("verified_gone", true);
                        gev.put("guard_count", guardCount.get());
                        sink.accept(gev);
                        guardEventAt = -1; // force rescan before step
                    }
                    if (stopGen.get() != gen) {
                        stopped = true; allOk = false; break;
                    }
                }
                // 10.80 guarded chunk: precondition checked ON TABLET
                // before this step runs. False = abort cleanly with the
                // failed step + current screen; later steps never run.
                JSONObject pre = (step == null || !chunkMode) ? null
                        : step.optJSONObject("pre");
                if (pre != null) {
                    JSONObject preR = checkPrecondition(a11y, pre, gen);
                    if (!preR.optBoolean("ok", false)) {
                        chunkAbortCount.incrementAndGet();
                        allOk = false; missIndex = i;
                        JSONObject ev = new JSONObject();
                        ev.put("ev", "miss"); ev.put("i", i);
                        ev.put("op", step.optString("op", ""));
                        ev.put("error", "precondition_failed");
                        ev.put("aborted", true);
                        ev.put("precondition", preR);
                        JSONObject diff = plan2Diff(a11y, startLabels);
                        ev.put("diff", diff);
                        ev.put("expected", plan2Expected(step));
                        ev.put("completed_steps", completedSteps);
                        ev.put("actual_package",
                                diff.optString("package",
                                        a11y.foregroundPackage));
                        ev.put("stuck", false);
                        sink.accept(ev);
                        break;
                    }
                    chunkStepsCount.incrementAndGet();
                }
                JSONObject r = plan2Exec(a11y, step, ctx);
                boolean ok = r.optBoolean("ok", false);
                if (ok && !key.isEmpty()) doneKeys.add(key);
                if (ok) completedSteps++;
                JSONObject ev = new JSONObject();
                ev.put("ev", ok ? "step_ok" : "miss");
                ev.put("i", i);
                ev.put("op", r.optString("op", ""));
                ev.put("ms", r.optLong("ms", 0));
                ev.put("result", r);
                if (!ok) {
                    JSONObject diff = plan2Diff(a11y, startLabels);
                    ev.put("diff", diff);
                    JSONObject expected = plan2Expected(step);
                    ev.put("expected", expected);
                    ev.put("completed_steps", completedSteps);
                    ev.put("actual_package", diff.optString("package",
                            a11y.foregroundPackage));
                    long hash = diff.optLong("label_hash", 0);
                    String missKey = expected.toString();
                    boolean unchanged = diff.optJSONArray("added") != null
                            && diff.optJSONArray("added").length() == 0
                            && diff.optJSONArray("removed") != null
                            && diff.optJSONArray("removed").length() == 0;
                    boolean stuck = unchanged
                            || (missKey.equals(lastMissKey)
                                    && hash == lastMissHash);
                    ev.put("stuck", stuck);
                    if (stuck) ev.put("stuck_reason", unchanged
                            ? "screen unchanged from plan start"
                            : "same label-set on retry of same step");
                    lastMissKey = missKey; lastMissHash = hash;
                    if (step != null && (step.optBoolean("optional", false)
                            || step.optBoolean("continue_on_error", false)))
                        ev.put("optional", true);
                }
                sink.accept(ev);
                if (!ok && !(step != null && (step.optBoolean("optional", false)
                        || step.optBoolean("continue_on_error", false)))) {
                    allOk = false; missIndex = i; break;
                }
            }
            if (allOk && !stopped) { lastMissKey = ""; lastMissHash = 0; }
            done = new JSONObject();
            done.put("ev", stopped ? "stopped" : "done");
            done.put("ok", allOk && !stopped);
            done.put("plan_id", plan.optString("plan_id", ""));
            done.put("ms", System.currentTimeMillis() - planT0);
            done.put("package", a11y.foregroundPackage);
            done.put("completed_steps", completedSteps);
            done.put("guard_count", guardCount.get());
            done.put("guards_fired", guardsFired);
            done.put("guard_checks", guardChecks);
            done.put("chunk", chunkMode);
            done.put("chunk_count", chunkCount.get());
            done.put("chunk_abort_count", chunkAbortCount.get());
            done.put("chunk_steps_count", chunkStepsCount.get());
            done.put("guard_check_ms", guardCheckMs);
            if (missIndex >= 0) done.put("miss_index", missIndex);
            done.put("collected", ctx.optJSONObject("collected"));
            sink.accept(done);
            plan2LastResult = stopped ? "stopped" : allOk ? "ok" : "miss@" + missIndex;
            return done;
        } finally {
            plan2Active.decrementAndGet();
            plan2LastMs = System.currentTimeMillis() - planT0;
        }
    }

    // ---------- instant commands / fast check / safety gate ----------
    // Simple actions parsed and executed on-device with no planner
    // round-trip beyond the one HTTP call itself; local yes/no checks
    // without a screenshot; risky-action confirmation; stop-all;
    // dry-run. Same bearer-token auth as every other route.

    private static final java.util.concurrent.atomic.AtomicLong stopGen =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long lastStopAt = 0;
    /** Stop-all, also callable from the app UI button. */
    static long stopAll() {
        taskStreamRunning = false;
        taskWatchActive = false;
        long gen = stopGen.incrementAndGet();
        lastStopAt = System.currentTimeMillis();
        // Hidden plans check the same generation between steps; mark
        // sessions idle so status never claims work that was stopped.
        try {
            JSONObject st = HiddenDisplay.statusJson();
            JSONArray arr = st.optJSONArray("sessions");
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                HiddenDisplay.Session hs =
                        HiddenDisplay.get(arr.getJSONObject(i).optInt("slot"));
                if (hs != null) hs.busy = false;
            }
        } catch (Throwable ignored) {}
        return gen;
    }

    private static final String[] RISKY_WORDS = {
            "delete", "uninstall", "remove app", "factory reset", "format",
            "pay", "purchase", "buy now", "checkout", "transfer", "send money",
            "erase", "wipe", "power off", "restart", "shut down"};

    private boolean isRisky(String text) {
        if (text == null) return false;
        String t = text.toLowerCase();
        for (String w : RISKY_WORDS) if (t.contains(w)) return true;
        return false;
    }

    private boolean stepRisky(JSONObject step) {
        String type = step.optString("type");
        if (type.equals("key")) {
            String a = step.optString("action", step.optString("key", ""));
            return a.equals("power_dialog") || a.equals("lock_screen");
        }
        if (type.equals("tap_text") || type.equals("type_text"))
            return isRisky(step.optString("text", ""));
        if (type.equals("open_app"))
            return isRisky(step.optString("package", ""));
        return false;
    }

    /** Resolve an app by its launcher label: exact, then prefix, then
     *  shortest containing label. Returns {package,label} or null. */
    private String[] resolveAppByName(String name) {
        String want = name.trim().toLowerCase();
        if (want.isEmpty()) return null;
        android.content.pm.PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        String[] exact = null, prefix = null, contains = null;
        for (android.content.pm.ResolveInfo ri
                : pm.queryIntentActivities(main, 0)) {
            String label = ri.loadLabel(pm).toString();
            String pkg = ri.activityInfo.packageName;
            String low = label.toLowerCase();
            if (low.equals(want)) { exact = new String[]{pkg, label}; break; }
            if (prefix == null && low.startsWith(want))
                prefix = new String[]{pkg, label};
            if (low.contains(want) && (contains == null
                    || label.length() < contains[1].length()))
                contains = new String[]{pkg, label};
        }
        return exact != null ? exact : prefix != null ? prefix : contains;
    }

    /** Parse a plain-English instant command into a descriptor. */
    private JSONObject parseInstant(String raw) throws Exception {
        String cmd = raw.trim().toLowerCase().replaceAll("\\s+", " ");
        JSONObject d = new JSONObject();
        d.put("command", raw.trim());
        if (cmd.startsWith("scroll ")) {
            String dir = cmd.substring(7).trim();
            if (!dir.equals("down") && !dir.equals("up")
                    && !dir.equals("left") && !dir.equals("right"))
                throw new Exception("scroll needs down|up|left|right");
            d.put("action", "scroll"); d.put("dir", dir);
        } else if (cmd.equals("back") || cmd.equals("go back")) {
            d.put("action", "key"); d.put("key", "back");
        } else if (cmd.equals("home") || cmd.equals("go home")) {
            d.put("action", "key"); d.put("key", "home");
        } else if (cmd.equals("recents")) {
            d.put("action", "key"); d.put("key", "recents");
        } else if (cmd.equals("notifications")) {
            d.put("action", "key"); d.put("key", "notifications");
        } else if (cmd.equals("quick settings")) {
            d.put("action", "key"); d.put("key", "quick_settings");
        } else if (cmd.equals("volume up") || cmd.equals("volume down")
                || cmd.equals("mute") || cmd.equals("unmute")) {
            d.put("action", "volume");
            d.put("dir", cmd.equals("volume up") ? "up"
                    : cmd.equals("volume down") ? "down" : cmd);
        } else if (cmd.startsWith("open ")) {
            String name = raw.trim().substring(5).trim();
            if (name.toLowerCase().startsWith("app "))
                name = name.substring(4).trim();
            if (name.isEmpty()) throw new Exception("open needs an app name");
            d.put("action", "open_app_name"); d.put("name", name);
        } else if (cmd.startsWith("tap ")) {
            d.put("action", "tap_text");
            d.put("text", raw.trim().substring(4).trim());
        } else if (cmd.startsWith("type ")) {
            d.put("action", "type_text");
            d.put("text", raw.trim().substring(5));
        } else {
            throw new Exception("unknown instant command: " + raw.trim()
                    + " (scroll down|up|left|right, back, home, recents,"
                    + " notifications, volume up|down, mute, open <app>,"
                    + " tap <text>, type <text>)");
        }
        return d;
    }

    private JSONObject instant(ReflexAccessibilityService a11y, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        String raw = req.optString("command", req.optString("cmd", ""));
        boolean dryRun = req.optBoolean("dry_run", false) || dryRunDefault();
        boolean confirm = req.optBoolean("confirm", false);
        JSONObject d = parseInstant(raw);
        String action = d.getString("action");
        JSONObject o = new JSONObject();
        o.put("command", raw.trim());
        o.put("action", action);
        o.put("dry_run", dryRun);
        boolean risky = isRisky(d.optString("text", ""))
                || isRisky(d.optString("name", ""))
                || "power_dialog".equals(d.optString("key", ""));
        o.put("risky", risky);
        if (risky && safetyGate() && !confirm && !dryRun) {
            riskyBlocked.incrementAndGet();
            o.put("ok", false);
            o.put("error", "risky action needs confirmation (confirm:true)");
            o.put("needs_confirmation", true);
            o.put("ms", System.currentTimeMillis() - t0);
            return o;
        }
        boolean ok = true;
        switch (action) {
            case "scroll": {
                if (a11y == null) { ok = false; o.put("error", "accessibility not enabled"); break; }
                int[] size = a11y.displaySize();
                float cx = size[0] / 2f, cy = size[1] / 2f;
                String dir = d.getString("dir");
                o.put("dir", dir);
                if (!dryRun) {
                    ReflexAccessibilityService.markAgentAction(1500);
                    if (dir.equals("down"))
                        ok = a11y.gesture(cx, size[1] * 0.72f, cx, size[1] * 0.32f, 280);
                    else if (dir.equals("up"))
                        ok = a11y.gesture(cx, size[1] * 0.28f, cx, size[1] * 0.68f, 280);
                    else if (dir.equals("left"))
                        ok = a11y.gesture(size[0] * 0.78f, cy, size[0] * 0.22f, cy, 280);
                    else
                        ok = a11y.gesture(size[0] * 0.22f, cy, size[0] * 0.78f, cy, 280);
                    ReflexAccessibilityService.markAgentAction(800);
                }
                break;
            }
            case "key": {
                o.put("key", d.getString("key"));
                if (a11y == null) { ok = false; o.put("error", "accessibility not enabled"); break; }
                if (!dryRun) {
                    ReflexAccessibilityService.markAgentAction(1500);
                    ok = globalAction(a11y, d.getString("key"));
                }
                break;
            }
            case "volume": {
                android.media.AudioManager am = (android.media.AudioManager)
                        getSystemService(Context.AUDIO_SERVICE);
                int stream = android.media.AudioManager.STREAM_MUSIC;
                String dir = d.getString("dir");
                o.put("dir", dir);
                if (!dryRun) {
                    int adj = dir.equals("up")
                            ? android.media.AudioManager.ADJUST_RAISE
                            : dir.equals("down")
                            ? android.media.AudioManager.ADJUST_LOWER
                            : dir.equals("mute")
                            ? android.media.AudioManager.ADJUST_MUTE
                            : android.media.AudioManager.ADJUST_UNMUTE;
                    am.adjustStreamVolume(stream, adj, 0);
                }
                o.put("volume", am.getStreamVolume(stream));
                o.put("volume_max", am.getStreamMaxVolume(stream));
                break;
            }
            case "open_app_name": {
                String[] hit = resolveAppByName(d.getString("name"));
                if (hit == null) {
                    ok = false;
                    o.put("error", "no app matching: " + d.getString("name"));
                    break;
                }
                o.put("package", hit[0]); o.put("label", hit[1]);
                if (!dryRun) {
                    Intent launch = getPackageManager()
                            .getLaunchIntentForPackage(hit[0]);
                    if (launch == null) { ok = false; break; }
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ReflexAccessibilityService.markAgentAction(2000);
                    startActivity(launch);
                }
                break;
            }
            case "tap_text": case "type_text": {
                o.put("text", d.optString("text", ""));
                if (a11y == null) { ok = false; o.put("error", "accessibility not enabled"); break; }
                if (!dryRun) {
                    JSONObject step = new JSONObject();
                    step.put("type", action);
                    step.put("text", d.getString("text"));
                    step.put("timeout_ms", req.optLong("timeout_ms", 3000));
                    ok = runStep(a11y, step);
                }
                break;
            }
            default:
                ok = false; o.put("error", "unhandled action " + action);
        }
        o.put("ok", ok);
        o.put("ms", System.currentTimeMillis() - t0);
        instantCount.incrementAndGet();
        instantLastAt = System.currentTimeMillis();
        return o;
    }


    // ---------- Freefall-style streaming: /stream + /lines ----------
    // Ideas implemented natively in Reflex (no external code): a
    // change-gated screen stream so the planner no longer pays one
    // screenshot request per step, and line-by-line commands that run
    // the moment each line is complete instead of after a whole plan.
    // Same bearer-token auth as every other route; nothing new is
    // exposed beyond the existing server socket.

    private static final java.util.concurrent.atomic.AtomicLong streamSeq =
            new java.util.concurrent.atomic.AtomicLong();

    private double doubleParam(Map<String, String> q, String key,
                               double dflt, double min, double max) {
        try {
            double v = Double.parseDouble(q.getOrDefault(key, ""));
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) { return dflt; }
    }

    /** Quantised grayscale thumbnail (72 px wide) for change detection. */
    private int[] thumbPixels(android.graphics.Bitmap bmp) {
        int tw = 72;
        int th = Math.max(8, Math.min(160,
                (int) ((long) bmp.getHeight() * tw / Math.max(1, bmp.getWidth()))));
        android.graphics.Bitmap t =
                android.graphics.Bitmap.createScaledBitmap(bmp, tw, th, true);
        int[] px = new int[tw * th];
        t.getPixels(px, 0, tw, 0, 0, tw, th);
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int gray = (((c >> 16) & 0xff) + ((c >> 8) & 0xff) + (c & 0xff)) / 3;
            px[i] = gray >> 3; // 32 levels: ignore JPEG-ish noise
        }
        return px;
    }

    /** Fraction of thumbnail pixels that moved by more than one level. */
    private double changedFraction(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return 1.0;
        int changed = 0;
        for (int i = 0; i < a.length; i++)
            if (Math.abs(a[i] - b[i]) > 1) changed++;
        return (double) changed / a.length;
    }

    private long thumbHash(int[] px) {
        long hash = 0xcbf29ce484222325L;
        for (int v : px) { hash ^= (v + 1); hash *= 0x100000001b3L; }
        return hash;
    }

    /** GET /stream?w=700&q=55&interval_ms=200&timeout_ms=12000
     *      &max_frames=100&min_change=0.001
     *  multipart/x-mixed-replace JPEG frames, sent only when the screen
     *  actually changed (first frame always sent). Each part carries
     *  X-Frame-Seq (monotonic), X-Frame-Ts (capture epoch ms),
     *  X-Frame-Hash, X-Changed (fraction), X-Capture-Ms. Polling is
     *  local to the tablet, so an unchanged screen costs no network
     *  trips at all. Stream ends at timeout/max_frames; reconnect to
     *  continue. Defaults stay under the forwarder's ~15 s drop. */
    private void streamFrames(ReflexAccessibilityService a11y,
                              Map<String, String> q, OutputStream out)
            throws Exception {
        int w = intParam(q, "w", 700, 50, 2000);
        int quality = intParam(q, "q", 55, 10, 95);
        long intervalMs = intParam(q, "interval_ms", 200, 50, 2000);
        long timeoutMs = intParam(q, "timeout_ms", 12000, 500, 55000);
        int maxFrames = intParam(q, "max_frames", 100, 1, 1000);
        double minChange = doubleParam(q, "min_change", 0.001, 0.0, 1.0);
        long deadline = System.currentTimeMillis() + timeoutMs;
        long genAtStart = stopGen.get();
        streamActive.incrementAndGet();
        streamStartedAt = System.currentTimeMillis();
        try {
            streamFramesInner(a11y, w, quality, intervalMs, deadline,
                    maxFrames, minChange, genAtStart, out);
        } finally {
            streamActive.decrementAndGet();
        }
    }

    private void streamFramesInner(ReflexAccessibilityService a11y, int w,
            int quality, long intervalMs, long deadline, int maxFrames,
            double minChange, long genAtStart, OutputStream out)
            throws Exception {

        // Capture the first frame before sending the head, so a capture
        // failure still becomes a clean JSON 500 from route().
        long capT0 = System.currentTimeMillis();
        android.graphics.Bitmap bmp = (liveStreamEnabled() && LiveStream.active())
                ? LiveStream.latestBitmap() : a11y.screenshotBitmap();
        long captureMs = System.currentTimeMillis() - capT0;
        long captureTs = capT0;
        int[] prevThumb = null;
        int sent = 0;

        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: multipart/x-mixed-replace; boundary=reflexframe\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();

        while (true) {
            int[] thumb = thumbPixels(bmp);
            double changed = changedFraction(prevThumb, thumb);
            if (prevThumb == null || changed > minChange) {
                byte[] jpeg = a11y.jpegFromBitmap(bmp, w, quality);
                long seq = streamSeq.incrementAndGet();
                String part = "--reflexframe\r\n"
                        + "Content-Type: image/jpeg\r\n"
                        + "Content-Length: " + jpeg.length + "\r\n"
                        + "X-Frame-Seq: " + seq + "\r\n"
                        + "X-Frame-Ts: " + captureTs + "\r\n"
                        + "X-Frame-Hash: " + Long.toHexString(thumbHash(thumb)) + "\r\n"
                        + "X-Changed: " + String.format(java.util.Locale.US, "%.4f", changed) + "\r\n"
                        + "X-Capture-Ms: " + captureMs + "\r\n\r\n";
                out.write(part.getBytes(StandardCharsets.UTF_8));
                out.write(jpeg);
                out.write("\r\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                prevThumb = thumb;
                sent++;
                streamFramesSent.incrementAndGet();
                streamLastFrameAt = System.currentTimeMillis();
                if (sent >= maxFrames) break;
            }
            if (stopGen.get() != genAtStart || !fastStreaming()) break;
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) break;
            Thread.sleep(Math.min(intervalMs, remaining));
            if (System.currentTimeMillis() >= deadline) break;
            // Android rate-limits accessibility screenshots (captures
            // closer than ~250 ms fail); wait and retry, never kill
            // the stream for a throttled capture.
            while (true) {
                capT0 = System.currentTimeMillis();
                try {
                    bmp = (liveStreamEnabled() && LiveStream.active())
                            ? LiveStream.latestBitmap()
                            : a11y.screenshotBitmap();
                    if (bmp == null) throw new Exception("no live frame yet");
                    break;
                } catch (Exception captureErr) {
                    if (System.currentTimeMillis() >= deadline) {
                        out.write("--reflexframe--\r\n"
                                .getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        return;
                    }
                    Thread.sleep(300);
                }
            }
            captureMs = System.currentTimeMillis() - capT0;
            captureTs = capT0;
        }
        out.write("--reflexframe--\r\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    // ----- /lines: one command per line, executed as each line lands -----
    // Plain form:  tap_text <text...> | tap_xy x y [ms] | swipe x1 y1 x2 y2 [ms]
    //              type <text...> | key back|home|... | wait <ms>
    //              assert <text...> | wait_text <text...> | open_app <pkg>
    //              long_press_xy x y [ms]      (prefix "fast " skips the
    //              human-pace guard, same as plan steps with fast:true)
    // JSON form:   {"type":"tap_xy","x":1,"y":2}  (aliases type/wait/assert)
    // Blank lines and #-comments are skipped. Results stream back as
    // NDJSON, one object per executed line, flushed immediately, then a
    // final {"done":true,...}. Stops at the first failed line unless
    // ?continue_on_error=1 (or the line itself sets continue_on_error).

    /** Quoted segments of a plan line: click 0 "Send" -> [Send]. */
    private java.util.List<String> quotedParts(String rest) {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"([^\"]*)\"").matcher(rest);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** OsmoDive loop plan format (10.74): one streamed plan, each line
     *  runs as it arrives. click N "Name" = numbered tap, name-verified
     *  in-loop (mismatch -> rescue). click 0 "Name" = future tap by
     *  name: tablet polls every 60 ms, two agreeing reads, taps on
     *  appearance. type 0 "Field" "text" = future type by name. */
    private JSONObject parseLineCommand(String raw) throws Exception {
        String line = raw.trim();
        if (line.isEmpty() || line.startsWith("#")) return null;
        if (line.startsWith("{")) {
            JSONObject step = new JSONObject(line);
            String type = step.optString("type", step.optString("cmd", ""));
            if (type.equals("type")) type = "type_text";
            else if (type.equals("wait")) type = "wait_ms";
            else if (type.equals("assert")) type = "assert_text";
            else if (type.equals("long_press")) type = "long_press_xy";
            else if (type.equals("wait_ready")) type = "wait_text";
            if (type.isEmpty()) throw new Exception("missing type");
            step.put("type", type);
            return step;
        }
        JSONObject step = new JSONObject();
        if (line.startsWith("fast ")) {
            step.put("fast", true);
            line = line.substring(5).trim();
        }
        if (line.startsWith("confirm ")) {
            step.put("confirm", true);
            line = line.substring(8).trim();
        }
        int sp = line.indexOf(' ');
        String cmd = sp < 0 ? line : line.substring(0, sp);
        String rest = sp < 0 ? "" : line.substring(sp + 1).trim();
        String[] args = rest.isEmpty() ? new String[0] : rest.split("\\s+");
        switch (cmd) {
            case "tap_text":
                if (rest.isEmpty()) throw new Exception("tap_text needs text");
                step.put("type", "tap_text"); step.put("text", rest); break;
            case "wait_text": case "wait_ready":
                if (rest.isEmpty()) throw new Exception("wait_text needs text");
                step.put("type", "wait_text"); step.put("text", rest); break;
            case "wait_changed":
                step.put("type", "wait_changed");
                if (args.length > 0) step.put("since_hash", args[0]);
                break;
            case "assert": case "assert_text":
                if (rest.isEmpty()) throw new Exception("assert needs text");
                step.put("type", "assert_text"); step.put("text", rest); break;
            case "type": case "type_text": {
                java.util.List<String> q = quotedParts(rest);
                if (rest.startsWith("0 ") && q.size() >= 2) {
                    step.put("type", "type_future");
                    step.put("text", q.get(0));
                    step.put("value", q.get(1));
                    step.put("timeout_ms", 9000);
                } else {
                    step.put("type", "type_text"); step.put("text", rest);
                }
                break;
            }
            case "key":
                if (args.length < 1) throw new Exception("key needs an action");
                step.put("type", "key"); step.put("action", args[0]); break;
            case "wait": case "wait_ms":
                step.put("type", "wait_ms");
                step.put("ms", args.length > 0 ? Long.parseLong(args[0]) : 500); break;
            case "tap_xy":
                if (args.length < 2) throw new Exception("tap_xy needs x y");
                step.put("type", "tap_xy");
                step.put("x", Double.parseDouble(args[0]));
                step.put("y", Double.parseDouble(args[1]));
                if (args.length > 2) step.put("duration_ms", Long.parseLong(args[2]));
                break;
            case "long_press": case "long_press_xy":
                if (args.length < 2) throw new Exception("long_press_xy needs x y");
                step.put("type", "long_press_xy");
                step.put("x", Double.parseDouble(args[0]));
                step.put("y", Double.parseDouble(args[1]));
                if (args.length > 2) step.put("duration_ms", Long.parseLong(args[2]));
                break;
            case "swipe":
                if (args.length < 4) throw new Exception("swipe needs x1 y1 x2 y2");
                step.put("type", "swipe");
                step.put("x1", Double.parseDouble(args[0]));
                step.put("y1", Double.parseDouble(args[1]));
                step.put("x2", Double.parseDouble(args[2]));
                step.put("y2", Double.parseDouble(args[3]));
                if (args.length > 4) step.put("duration_ms", Long.parseLong(args[4]));
                break;
            case "scroll":
                step.put("type", "scroll");
                step.put("dir", args.length > 0 ? args[0] : "down"); break;
            case "volume":
                step.put("type", "volume");
                step.put("dir", args.length > 0 ? args[0] : "up"); break;
            case "open_app":
                if (args.length < 1) throw new Exception("open_app needs a package");
                step.put("type", "open_app"); step.put("package", args[0]); break;
            case "click": case "tap_target": {
                if (args.length < 1) throw new Exception("click needs a target number");
                int n = Integer.parseInt(args[0]);
                java.util.List<String> q = quotedParts(rest);
                String name = q.isEmpty() ? "" : q.get(0);
                if (n == 0) {
                    if (name.isEmpty()) throw new Exception(
                            "click 0 needs a quoted name: click 0 \"Send\"");
                    step.put("type", "tap_future");
                    step.put("text", name);
                    long to = 9000;
                    String tail = rest.substring(rest.lastIndexOf('"') + 1).trim();
                    if (!tail.isEmpty()) {
                        try { to = Long.parseLong(tail.split("\\s+")[0]); }
                        catch (Exception ignored) {}
                    }
                    step.put("timeout_ms", to);
                } else {
                    step.put("type", "tap_target");
                    step.put("n", n);
                    if (!name.isEmpty()) step.put("expect_name", name);
                }
                break;
            }
            case "tap_future": case "wait_tap":
                if (rest.isEmpty()) throw new Exception("tap_future needs text");
                step.put("type", "tap_future"); step.put("text", rest);
                step.put("timeout_ms", 10000); break;
            case "router":
                if (rest.isEmpty()) throw new Exception("router needs a command");
                step.put("type", "router"); step.put("command", rest); break;
            default:
                throw new Exception("unknown command: " + cmd);
        }
        return step;
    }

    private void writeChunk(OutputStream out, byte[] data) throws Exception {
        synchronized (out) {
            out.write((Integer.toHexString(data.length) + "\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(data);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private void writeChunkedHead(OutputStream out) throws Exception {
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/x-ndjson\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** One /lines session: feeds lines, streams each result at once. */
    private class LineSession {
        final ReflexAccessibilityService a11y;
        final OutputStream out;
        final String mode; // "lines" | "planner" | "session"
        final boolean continueOnError;
        final boolean dryRun;
        final boolean sessionConfirm;
        final long genAtStart = stopGen.get();
        final long touchAtStart = ReflexAccessibilityService.lastUserTouchAt;
        final long t0 = System.currentTimeMillis();
        int lineNo = 0, executed = 0, skipped = 0;
        boolean allOk = true, stopped = false;
        LineSession(ReflexAccessibilityService a11y, OutputStream out,
                    Map<String, String> q) { this(a11y, out, q, "lines"); }
        LineSession(ReflexAccessibilityService a11y, OutputStream out,
                    Map<String, String> q, String mode) {
            this.a11y = a11y; this.out = out; this.mode = mode;
            String v = q.getOrDefault("continue_on_error", "");
            this.continueOnError = v.equals("1") || v.equalsIgnoreCase("true");
            String dv = q.getOrDefault("dry_run", "");
            this.dryRun = dv.equals("1") || dv.equalsIgnoreCase("true")
                    || dryRunDefault();
            String cv = q.getOrDefault("confirm", "");
            this.sessionConfirm = cv.equals("1") || cv.equalsIgnoreCase("true");
        }
        void feed(String raw) throws Exception {
            lineNo++;
            if (stopped) { skipped++; return; }
            if (stopGen.get() != genAtStart) {
                stopped = true; skipped++;
                JSONObject r = new JSONObject();
                r.put("line", lineNo); r.put("ok", false);
                r.put("error", "stopped by /stop"); r.put("stopped", true);
                writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!dryRun && pauseOnTouch() && executed > 0
                    && ReflexAccessibilityService.lastUserTouchAt > touchAtStart
                    && ReflexAccessibilityService.lastUserTouchAt > t0) {
                stopped = true; skipped++;
                JSONObject r = new JSONObject();
                r.put("line", lineNo); r.put("ok", false);
                r.put("error", "paused: user touched the screen");
                r.put("paused_user_touch", true);
                writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            JSONObject step;
            try {
                step = parseLineCommand(raw);
            } catch (Exception e) {
                JSONObject r = new JSONObject();
                r.put("line", lineNo); r.put("ok", false);
                r.put("error", String.valueOf(e)); r.put("ms", 0);
                executed++; allOk = false;
                writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                if (!continueOnError) stopped = true;
                return;
            }
            if (step == null) return; // blank / comment
            if (dryRun) {
                JSONObject r = new JSONObject();
                r.put("line", lineNo); r.put("cmd", step.optString("type"));
                r.put("ok", true); r.put("dry_run", true);
                r.put("risky", stepRisky(step));
                r.put("would_execute", step);
                r.put("ms", 0);
                executed++;
                writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (stepRisky(step) && safetyGate() && !sessionConfirm
                    && !step.optBoolean("confirm", false)) {
                riskyBlocked.incrementAndGet();
                JSONObject r = new JSONObject();
                r.put("line", lineNo); r.put("cmd", step.optString("type"));
                r.put("ok", false); r.put("risky", true);
                r.put("needs_confirmation", true);
                r.put("error", "risky action needs confirmation"
                        + " (prefix 'confirm ' or ?confirm=1)");
                r.put("ms", 0);
                executed++; allOk = false;
                if (!continueOnError) stopped = true;
                writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            long s0 = System.currentTimeMillis();
            JSONObject r = new JSONObject();
            r.put("line", lineNo);
            r.put("cmd", step.optString("type"));
            boolean ok;
            try {
                ok = runStep(a11y, step);
            } catch (Exception e) {
                ok = false;
                r.put("error", String.valueOf(e));
            }
            r.put("ok", ok);
            JSONObject detail = step.optJSONObject("_result");
            if (detail != null) {
                java.util.Iterator<String> dk = detail.keys();
                while (dk.hasNext()) { String k = dk.next(); r.put(k, detail.opt(k)); }
            }
            r.put("ms", System.currentTimeMillis() - s0);
            executed++;
            linesExecuted.incrementAndGet();
            linesLastAt = System.currentTimeMillis();
            if (!ok) {
                allOk = false;
                if (!continueOnError && !step.optBoolean("continue_on_error", false))
                    stopped = true;
            }
            writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        void finish() throws Exception {
            JSONObject done = new JSONObject();
            done.put("done", true);
            done.put("ok", allOk);
            done.put("lines", executed);
            done.put("skipped", skipped);
            done.put("stopped", stopped);
            done.put("dry_run", dryRun);
            done.put("mode", mode);
            done.put("package", a11y.foregroundPackage);
            done.put("ms", System.currentTimeMillis() - t0);
            writeChunk(out, (done.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            out.write("0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    /** Content-Length body: lines already here, still run+report one by one.
     *  mode: lines | planner (whole plan, line-by-line) | session
     *  (continuous: changed frames interleaved with command results). */
    private void streamLinesBody(ReflexAccessibilityService a11y, String body,
                                 Map<String, String> q, OutputStream out,
                                 String mode)
            throws Exception {
        writeChunkedHead(out);
        enterFastMode(mode);
        try {
            LineSession session = new LineSession(a11y, out, q, mode);
            if (body != null)
                for (String raw : body.split("\n", -1)) session.feed(raw);
            session.finish();
        } finally {
            exitFastMode(mode);
        }
    }

    private void enterFastMode(String mode) {
        linesActive.incrementAndGet();
        showToolIndicator("lines running");
        if (mode.equals("steps")) {
            stepStreamCount.incrementAndGet();
            stepStreamLastAt = System.currentTimeMillis();
        }
    }

    private void exitFastMode(String mode) {
        linesActive.decrementAndGet();
    }

    /** Chunked body: duplex — read a chunk, run every complete line in
     *  it, flush results, then read the next chunk. A planner can send
     *  line 1 and have it acted on before line 2 is even written. */
    private void streamLinesChunked(ReflexAccessibilityService a11y,
                                    BufferedInputStream in, OutputStream out,
                                    Map<String, String> q, Socket sock,
                                    String mode)
            throws Exception {
        sock.setSoTimeout(120000);
        writeChunkedHead(out);
        enterFastMode(mode);
        try {
        LineSession session = new LineSession(a11y, out, q, mode);
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) break;
            int chunk;
            try { chunk = Integer.parseInt(sizeLine.split(";")[0].trim(), 16); }
            catch (Exception e) { break; }
            if (chunk == 0) { // trailers until blank line
                String t;
                while ((t = readLine(in)) != null && !t.isEmpty()) {}
                break;
            }
            if (pending.size() + chunk > 5_000_000) break;
            byte[] cb = new byte[chunk];
            int cr = 0;
            while (cr < chunk) {
                int r = in.read(cb, cr, chunk - cr);
                if (r < 0) break;
                cr += r;
            }
            pending.write(cb, 0, cr);
            readLine(in); // trailing CRLF after chunk
            // Execute every complete line now; keep the partial tail.
            byte[] buf = pending.toByteArray();
            int start = 0;
            for (int i = 0; i < buf.length; i++) {
                if (buf[i] == '\n') {
                    session.feed(new String(buf, start, i - start,
                            StandardCharsets.UTF_8));
                    start = i + 1;
                }
            }
            pending.reset();
            if (start < buf.length) pending.write(buf, start, buf.length - start);
            if (cr < chunk) break; // truncated chunk: client went away
        }
        if (pending.size() > 0)
            session.feed(pending.toString("UTF-8"));
        session.finish();
        } finally {
            exitFastMode(mode);
        }
    }

    private AccessibilityNodeInfo waitText(ReflexAccessibilityService a11y, String text, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        long generation = stopGen.get();
        while (true) {
            long seq = ReflexAccessibilityService.eventSeq.get();
            AccessibilityNodeInfo n = a11y.findByText(text);
            if (generation != stopGen.get()) return null;
            if (n != null) return n;
            if (System.currentTimeMillis() >= deadline) return null;
            awaitUi(seq, Math.min(100L, deadline - System.currentTimeMillis()));
        }
    }

    private boolean runStep(ReflexAccessibilityService a11y, JSONObject step) throws Exception {
        ReflexAccessibilityService.markAgentAction(1500);
        try {
            return runStepInner(a11y, step);
        } finally {
            ReflexAccessibilityService.markAgentAction(800);
        }
    }

    private boolean runStepInner(ReflexAccessibilityService a11y, JSONObject step) throws Exception {
        String type = step.optString("type");
        long timeout = step.optLong("timeout_ms", 5000);
        switch (type) {
            case "wait_text": {
                long w0 = System.currentTimeMillis();
                try {
                    return waitText(a11y, step.getString("text"), timeout) != null;
                } finally {
                }
            }
            case "wait_changed": {
                // Readiness = screen hash moved from the given hash, or
                // from the hash at the moment this step starts.
                String since = step.optString("since_hash", "");
                long base = since.isEmpty()
                        ? screenHash(a11y.screenJson(), false)
                        : Long.parseUnsignedLong(since.trim(), 16);
                long w0 = System.currentTimeMillis();
                long deadline = w0 + timeout;
                try {
                    while (true) {
                        long seq = ReflexAccessibilityService.eventSeq.get();
                        if (screenHash(a11y.screenJson(), false) != base)
                            return true;
                        if (System.currentTimeMillis() >= deadline) return false;
                        awaitUi(seq, Math.min(100L, deadline - System.currentTimeMillis()));
                    }
                } finally {
                }
            }
            case "assert_text":
                return a11y.findByText(step.getString("text")) != null;
            case "tap_text": {
                AccessibilityNodeInfo n = waitText(a11y, step.getString("text"), timeout);
                if (n == null) return false;
                humanGuard(step);
                boolean ok = a11y.clickNode(n);
                lastTapAt = System.currentTimeMillis();
                return ok;
            }
            case "tap_xy": {
                humanGuard(step);
                boolean ok = a11y.gesture((float) step.getDouble("x"), (float) step.getDouble("y"),
                        (float) step.getDouble("x"), (float) step.getDouble("y"),
                        Math.max(10, Math.min(1000, step.optLong("duration_ms", 60))));
                lastTapAt = System.currentTimeMillis();
                return ok;
            }
            case "long_press_xy": {
                humanGuard(step);
                boolean ok = a11y.gesture((float) step.getDouble("x"), (float) step.getDouble("y"),
                        (float) step.getDouble("x"), (float) step.getDouble("y"),
                        step.optLong("duration_ms", 600));
                lastTapAt = System.currentTimeMillis();
                return ok;
            }
            case "swipe":
                return a11y.gesture((float) step.getDouble("x1"), (float) step.getDouble("y1"),
                        (float) step.getDouble("x2"), (float) step.getDouble("y2"),
                        step.optLong("duration_ms", 300));
            case "type_text": {
                String text = step.getString("text");
                AccessibilityNodeInfo f = a11y.findFocusedEditable();
                if (f != null && a11y.setText(f, text)) return true;
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("reflex", text));
                if (f != null) return f.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                return false;
            }
            case "key": {
                String action = step.optString("action", step.optString("key", ""));
                return globalAction(a11y, action);
            }
            case "open_app": {
                Intent launch = getPackageManager().getLaunchIntentForPackage(step.getString("package"));
                if (launch == null) return false;
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return true;
            }
            case "wait_ms":
                Thread.sleep(step.optLong("ms", 500));
                return true;
            case "scroll": {
                JSONObject req = new JSONObject();
                req.put("command", "scroll " + step.optString("dir", "down"));
                req.put("confirm", true);
                return instant(a11y, req).optBoolean("ok", false);
            }
            case "volume": {
                JSONObject req = new JSONObject();
                String dir = step.optString("dir", "up");
                req.put("command", dir.equals("mute") || dir.equals("unmute")
                        ? dir : "volume " + dir);
                req.put("confirm", true);
                return instant(a11y, req).optBoolean("ok", false);
            }
            case "tap_future": case "type_future": {
                // Future control by name (OsmoDive byName): poll the
                // tree every 60 ms, require the same bounds in two
                // consecutive reads (never tap the old screen's
                // same-named control), act the moment it appears.
                if (!futureTap()) return false;
                String name = step.getString("text");
                long ft0 = System.currentTimeMillis();
                long deadline = ft0 + Math.max(0, Math.min(60000, timeout));
                AccessibilityNodeInfo n = null;
                android.graphics.Rect prev = null;
                int polls = 0;
                while (true) {
                    polls++;
                    AccessibilityNodeInfo cand = a11y.findByText(name);
                    if (cand != null) {
                        android.graphics.Rect b = new android.graphics.Rect();
                        cand.getBoundsInScreen(b);
                        if (prev != null && prev.equals(b)) { n = cand; break; }
                        prev = b;
                    } else prev = null;
                    if (System.currentTimeMillis() >= deadline) break;
                    Thread.sleep(60);
                }
                JSONObject detail = new JSONObject();
                detail.put("future_name", name);
                detail.put("polls", polls);
                detail.put("waited_ms", System.currentTimeMillis() - ft0);
                if (n == null) {
                    detail.put("error", "future tap: not found: " + name);
                    step.put("_result", detail);
                    return false;
                }
                humanGuard(step);
                boolean verify = step.optBoolean("verify_change", false)
                        && type.equals("tap_future");
                java.util.Set<String> beforeLabels = null;
                String beforePkg = a11y.foregroundPackage;
                if (verify) {
                    try { beforeLabels = stableLabels(a11y.screenJson()); }
                    catch (Throwable ignored) {}
                }
                boolean ok = a11y.clickNode(n);
                if (verify && ok && beforeLabels != null) {
                    boolean changed = false;
                    long vdl = System.currentTimeMillis() + Math.max(300,
                            Math.min(6000, step.optLong("verify_ms", 2500)));
                    while (System.currentTimeMillis() < vdl) {
                        Thread.sleep(150);
                        try {
                            int d = stableLabelDelta(beforeLabels,
                                    stableLabels(a11y.screenJson()));
                            detail.put("label_delta", d);
                            if (d > 0 || !beforePkg.equals(
                                    a11y.foregroundPackage)) {
                                changed = true; break;
                            }
                        } catch (Throwable ignored) {}
                    }
                    detail.put("screen_changed", changed);
                    if (!changed) {
                        detail.put("miss", true);
                        detail.put("error", "tap landed but screen did not"
                                + " change (plain text?): " + name);
                    }
                    ok = changed;
                }
                if (ok && type.equals("type_future")) {
                    Thread.sleep(120);
                    AccessibilityNodeInfo f = a11y.findFocusedEditable();
                    ok = f != null && a11y.setText(f, step.optString("value", ""));
                }
                lastTapAt = System.currentTimeMillis();
                if (ok) {
                    futureTapCount.incrementAndGet();
                    futureTapLastAt = System.currentTimeMillis();
                }
                detail.put("future_tap_count", futureTapCount.get());
                step.put("_result", detail);
                return ok;
            }
            case "tap_target": {
                JSONObject req = new JSONObject();
                req.put("n", step.optInt("n", 0));
                if (step.has("expect_name"))
                    req.put("expect_name", step.optString("expect_name", ""));
                if (step.optBoolean("fast", false)) req.put("fast", true);
                JSONObject res = tapTarget(a11y, req);
                step.put("_result", res);
                return res.optBoolean("ok", false);
            }
            case "router": {
                JSONObject req = new JSONObject();
                req.put("command", step.optString("command", ""));
                return router(a11y, req).optBoolean("ok", false);
            }
            default:
                return false;
        }
    }

    // ---------- OsmoDive-inspired speed (v10.66) ----------
    // Ideas from OsmoDive (MIT, credit in NOTICES.md), reimplemented
    // for Android. No safety gate here: the user excluded it; the existing
    // Safety Gate toggle still governs /instant and /lines as before.

    /** Numbered targets: compact list the planner answers with one
     *  short step ("click 12") instead of coordinates or long labels.
     *  Cap 260, deduped by label+bounds, clickable/editable first. */
    private JSONObject targetsJson(ReflexAccessibilityService a11y, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        applyScanBudget(req);
        int cap = Math.max(1, Math.min(260, req.optInt("cap", 260)));
        JSONObject snap = freshSnapshot(a11y, req.optLong("max_age_ms", 0));
        JSONArray nodes = snap.optJSONArray("nodes");
        JSONArray targets = new JSONArray();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        // Two passes: clickable/editable first, then labelled text.
        for (int pass = 0; pass < 2 && targets.length() < cap; pass++) {
            if (nodes == null) break;
            for (int i = 0; i < nodes.length() && targets.length() < cap; i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String label = n.optString("text", "").trim();
                if (label.isEmpty()) label = n.optString("contentDescription", "").trim();
                boolean click = n.optBoolean("clickable", false);
                String cls = n.optString("className", "");
                boolean edit = cls.endsWith("EditText");
                if (pass == 0 && !click && !edit) continue;
                if (pass == 1 && (click || edit || label.isEmpty())) continue;
                JSONArray b = n.optJSONArray("bounds");
                if (b == null || b.length() < 4) continue;
                int l = b.optInt(0), tp = b.optInt(1), r = b.optInt(2), bt = b.optInt(3);
                if (r <= l || bt <= tp) continue;
                String key = label + "|" + l + "," + tp + "," + r + "," + bt;
                if (!seen.add(key)) continue;
                JSONObject t = new JSONObject();
                t.put("n", targets.length() + 1);
                t.put("label", label.length() > 80 ? label.substring(0, 80) : label);
                t.put("clickable", click);
                t.put("editable", edit);
                t.put("bounds", b);
                t.put("cx", (l + r) / 2);
                t.put("cy", (tp + bt) / 2);
                targets.put(t);
            }
        }
        // 10.80 OCR pseudo-targets: canvas/sparse screens get ML Kit
        // OCR lines merged as tappable numbered targets in the SAME
        // call, so Muse taps by name/number with no screenshot
        // decision. Explicit ocr:true, or auto_ocr:true when the a11y
        // tree is sparse (<12 labelled targets).
        int ocrMerged = 0; long ocrMs = 0;
        boolean wantOcr = prefBool(this, "ocr_targets", true)
                && (req.optBoolean("ocr", false)
                || (req.optBoolean("auto_ocr", false) && targets.length() < 12));
        if (wantOcr && targets.length() < cap) {
            try {
                long o0 = System.currentTimeMillis();
                JSONObject ocr = ocrJson(a11y);
                ocrMs = System.currentTimeMillis() - o0;
                java.util.HashSet<String> have = new java.util.HashSet<>();
                for (int i = 0; i < targets.length(); i++)
                    have.add(targets.optJSONObject(i)
                            .optString("label", "").trim().toLowerCase());
                JSONArray lines = ocr.optJSONArray("lines");
                if (lines != null) for (int i = 0;
                        i < lines.length() && targets.length() < cap; i++) {
                    JSONObject ln = lines.optJSONObject(i);
                    if (ln == null) continue;
                    String label = ln.optString("text", "").trim();
                    if (label.length() < 2) continue;
                    if (have.contains(label.toLowerCase())) continue;
                    JSONArray b = ln.optJSONArray("bounds");
                    if (b == null || b.length() < 4) continue;
                    int l = b.optInt(0), tp = b.optInt(1),
                        r2 = b.optInt(2), bt = b.optInt(3);
                    if (r2 <= l || bt <= tp) continue;
                    have.add(label.toLowerCase());
                    JSONObject t = new JSONObject();
                    t.put("n", targets.length() + 1);
                    t.put("label", label.length() > 80
                            ? label.substring(0, 80) : label);
                    t.put("clickable", false);
                    t.put("editable", false);
                    t.put("source", "ocr");
                    t.put("pseudo", true);
                    t.put("bounds", b);
                    t.put("cx", (l + r2) / 2);
                    t.put("cy", (tp + bt) / 2);
                    targets.put(t);
                    ocrMerged++;
                }
                ocrTargetsCount.incrementAndGet();
            } catch (Throwable e) {
                // OCR failure must never break plain targets.
            }
        }
        lastTargets = targets;
        lastTargetsAt = System.currentTimeMillis();
        lastTargetsPackage = snap.optString("package", "");
        targetsCount.incrementAndGet();
        targetsLastAt = lastTargetsAt;
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("package", lastTargetsPackage);
        o.put("count", targets.length());
        o.put("targets", targets);
        o.put("hint", "answer with: click <n>");
        o.put("ocr_merged", ocrMerged);
        o.put("ocr_ms", ocrMs);
        o.put("ocr_targets_count", ocrTargetsCount.get());
        if (smallPrompt() && req.optBoolean("compact", false)) {
            StringBuilder sb = new StringBuilder();
            sb.append(lastTargetsPackage).append("\n");
            for (int i = 0; i < targets.length(); i++) {
                JSONObject t = targets.optJSONObject(i);
                sb.append(t.optInt("n")).append("|")
                  .append(t.optString("label", "").replace("|", "/"))
                  .append("|").append(t.optInt("cx"))
                  .append(",").append(t.optInt("cy"))
                  .append("ocr".equals(t.optString("source", ""))
                          ? "|ocr" : "").append("\n");
            }
            o.put("compact", sb.toString());
            o.put("compact_bytes", sb.toString().getBytes(StandardCharsets.UTF_8).length);
            if (!req.optBoolean("full", false)) o.remove("targets");
        }
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }

    /** Tap target n from the last /targets list. Rechecks the live
     *  screen first: if the label moved, tap its fresh centre; if it
     *  vanished, fail instead of tapping whatever replaced it. */
    private JSONObject tapTarget(ReflexAccessibilityService a11y, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        int n = req.optInt("n", 0);
        JSONObject o = new JSONObject();
        o.put("n", n);
        JSONArray targets = lastTargets;
        if (targets == null || n < 1 || n > targets.length()) {
            o.put("ok", false);
            o.put("error", "no target " + n + " (call /targets first)");
            return o;
        }
        JSONObject t = targets.optJSONObject(n - 1);
        String label = t.optString("label", "");
        o.put("label", label);
        // In-loop rescue (OsmoDive Step.names): the plan quotes the
        // label it clicks. Wrong number => name mismatch => stop this
        // line, switch route: tap the named control wherever it now
        // is; if it is gone, fail with the mismatch, never tap blind.
        String expect = req.optString("expect_name", "").trim();
        if (prefBool(this, "loop_rescue", true) && !expect.isEmpty() && !label.equalsIgnoreCase(expect)
                && (label.isEmpty()
                    || (!label.toLowerCase().contains(expect.toLowerCase())
                        && !expect.toLowerCase().contains(label.toLowerCase())))) {
            selfRescueCount.incrementAndGet();
            selfRescueLastAt = System.currentTimeMillis();
            selfRescueLast = "name mismatch: click " + n + " expected \""
                    + expect + "\" but target is \"" + label + "\"";
            o.put("rescued", true);
            o.put("loop_rescue_count", selfRescueCount.get());
            o.put("expected", expect);
            AccessibilityNodeInfo alt = a11y.findByText(expect);
            if (alt == null) {
                o.put("ok", false);
                o.put("error", selfRescueLast + " (named control not on screen)");
                o.put("ms", System.currentTimeMillis() - t0);
                return o;
            }
            humanGuard(req);
            boolean okAlt = a11y.clickNode(alt);
            lastTapAt = System.currentTimeMillis();
            o.put("ok", okAlt);
            o.put("via", "loop_rescue_by_name");
            o.put("ms", System.currentTimeMillis() - t0);
            return o;
        }
        int cx = t.optInt("cx"), cy = t.optInt("cy");
        if ("ocr".equals(t.optString("source", ""))) {
            humanGuard(req);
            boolean okOcr = a11y.gesture(cx, cy, cx, cy, 60);
            lastTapAt = System.currentTimeMillis();
            o.put("ok", okOcr);
            o.put("via", "ocr_pseudo_target");
            o.put("cx", cx); o.put("cy", cy);
            o.put("ms", System.currentTimeMillis() - t0);
            return o;
        }
        // Covered/moved recheck against a fresh node read.
        JSONObject snap = a11y.screenJson();
        JSONArray nodes = snap.optJSONArray("nodes");
        boolean found = false;
        if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
            JSONObject nd = nodes.optJSONObject(i);
            if (nd == null) continue;
            String l2 = nd.optString("text", "").trim();
            if (l2.isEmpty()) l2 = nd.optString("contentDescription", "").trim();
            if (!label.isEmpty() && !l2.equals(label)
                    && !l2.startsWith(label.substring(0,
                        Math.min(40, label.length())))) continue;
            JSONArray b = nd.optJSONArray("bounds");
            if (b == null || b.length() < 4) continue;
            int ncx = (b.optInt(0) + b.optInt(2)) / 2;
            int ncy = (b.optInt(1) + b.optInt(3)) / 2;
            if (label.isEmpty()
                    && (Math.abs(ncx - cx) > 4 || Math.abs(ncy - cy) > 4)) continue;
            cx = ncx; cy = ncy; found = true;
            if (nd.optBoolean("clickable", false)) break;
        }
        if (!found) {
            o.put("ok", false);
            o.put("error", "target moved or vanished: " + label);
            o.put("ms", System.currentTimeMillis() - t0);
            return o;
        }
        humanGuard(req);
        boolean ok = a11y.gesture(cx, cy, cx, cy, 60);
        lastTapAt = System.currentTimeMillis();
        o.put("ok", ok);
        o.put("cx", cx); o.put("cy", cy);
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }



    /** Medium Router (10.85): deterministic multi-step commands run
     *  end-to-end on the tablet. Returns null when no medium rule
     *  matches (caller falls through to simple/hard). Rules:
     *  search <site> <q> tap first | open <app> search <q> [tap first]
     *  open url <url> | panel <N> <url> | volume <n>% | alarm <h:mm> */
    private JSONObject mediumRouter(ReflexAccessibilityService a11y,
            String raw, String cmd, boolean dry) throws Exception {
        java.util.regex.Matcher m;
        String rule = null; JSONObject ex = new JSONObject();
        JSONArray steps = new JSONArray(); int actions = 0;
        long t0 = System.currentTimeMillis();
        java.util.function.BiConsumer<String,Boolean> step = (name, ok) -> {
            try { JSONObject st = new JSONObject();
                st.put("step", name); st.put("ok", ok);
                st.put("at_ms", System.currentTimeMillis() - t0);
                steps.put(st); } catch (Exception ignored) {}
        };

        // volume <n>%  (set exact + read back)
        m = java.util.regex.Pattern.compile(
            "^(?:set )?volume (\\d{1,3}) ?%?$").matcher(cmd);
        if (m.matches()) {
            rule = "medium_volume_percent";
            int pct = Math.min(100, Integer.parseInt(m.group(1)));
            android.media.AudioManager am = (android.media.AudioManager)
                    getSystemService(Context.AUDIO_SERVICE);
            int stream = android.media.AudioManager.STREAM_MUSIC;
            int max = am.getStreamMaxVolume(stream);
            int want = Math.round(max * pct / 100f);
            if (!dry) {
                am.setStreamVolume(stream, want,
                        android.media.AudioManager.FLAG_SHOW_UI);
                if (Math.abs(am.getStreamVolume(stream) - want) > 1)
                    Thread.sleep(250);
                for (int i = 0; i < 30
                        && Math.abs(am.getStreamVolume(stream) - want) > 1;
                        i++) {
                    am.adjustStreamVolume(stream,
                            am.getStreamVolume(stream) < want
                                ? android.media.AudioManager.ADJUST_RAISE
                                : android.media.AudioManager.ADJUST_LOWER, 0);
                    Thread.sleep(60);
                }
            }
            actions += 2; step.accept("set_volume_" + pct + "pct", true);
            int got = am.getStreamVolume(stream);
            step.accept("read_back", dry || Math.abs(got - want) <= 1);
            ex.put("volume", got); ex.put("volume_max", max);
            ex.put("percent", Math.round(100f * got / Math.max(1, max)));
            ex.put("ok", dry || Math.abs(got - want) <= 1);
        }
        // alarm <h>[:mm] [am|pm] [every day]
        if (rule == null) {
            m = java.util.regex.Pattern.compile(
                "^(?:set )?alarm (\\d{1,2})(?::(\\d{2}))? ?(am|pm)?( every day| daily)?$")
                .matcher(cmd);
            if (m.matches()) {
                rule = "medium_alarm";
                int h = Integer.parseInt(m.group(1));
                int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
                if ("pm".equals(m.group(3)) && h < 12) h += 12;
                if ("am".equals(m.group(3)) && h == 12) h = 0;
                boolean daily = m.group(4) != null;
                if (!dry) {
                    Intent it = new Intent(
                        android.provider.AlarmClock.ACTION_SET_ALARM);
                    it.putExtra(android.provider.AlarmClock.EXTRA_HOUR, h);
                    it.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, min);
                    it.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
                    if (daily) {
                        java.util.ArrayList<Integer> days =
                                new java.util.ArrayList<>();
                        for (int d = 1; d <= 7; d++) days.add(d);
                        it.putExtra(android.provider.AlarmClock.EXTRA_DAYS, days);
                    }
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ReflexAccessibilityService.markAgentAction(2000);
                    startActivity(it);
                }
                actions += 2; step.accept("set_alarm_intent", true);
                step.accept("skip_ui_requested", true);
                ex.put("hour", h); ex.put("minute", min);
                ex.put("daily", daily); ex.put("ok", true);
            }
        }
        // panel <N> <url>
        if (rule == null) {
            m = java.util.regex.Pattern.compile(
                "^(?:open )?panel ([1-6])(?: open| with)? ((?:https?://|www\\.)\\S+|[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,}(?:/\\S*)?)$")
                .matcher(cmd);
            if (m.matches()) {
                rule = "medium_panel_url";
                int idx = Integer.parseInt(m.group(1)) - 1;
                String url = m.group(2);
                if (!url.startsWith("http")) url = "https://" + url;
                boolean ok = true;
                if (!dry) {
                    JSONObject open = new JSONObject(); open.put("url", url);
                    if (idx == 0) ok = showPanel(open).optBoolean("ok", true);
                    else if (idx == 1) showBrowserPanel(url, false, -1);
                    else if (idx == 2) ok = showThirdPanel(open).optBoolean("ok", true);
                    else ok = showExtraPanel(idx - 3, open).optBoolean("ok", true);
                }
                actions += 2; step.accept("open_panel_" + (idx + 1), ok);
                step.accept("load_url", ok);
                ex.put("panel", idx + 1); ex.put("url", url); ex.put("ok", ok);
            }
        }
        // open url <url>
        if (rule == null) {
            m = java.util.regex.Pattern.compile(
                "^open (?:url )?((?:https?://|www\\.)\\S+|[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,}(?:/\\S*)?)$")
                .matcher(cmd);
            if (m.matches()) {
                rule = "medium_open_url";
                String url = m.group(1);
                if (!url.startsWith("http")) url = "https://" + url;
                String before = a11y == null ? "" : a11y.foregroundPackage;
                if (!dry) {
                    Intent view = new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(url));
                    view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ReflexAccessibilityService.markAgentAction(2000);
                    startActivity(view);
                    // verify on-tablet: foreground settles to a browser/app
                    for (int i = 0; i < 15; i++) {
                        Thread.sleep(200);
                        String fg = a11y == null ? "" : a11y.foregroundPackage;
                        if (fg != null && !fg.isEmpty()
                                && !fg.equals(getPackageName())) break;
                    }
                }
                actions += 2; step.accept("open_url", true);
                String fg = a11y == null ? "" : a11y.foregroundPackage;
                step.accept("foreground_verified",
                        dry || (fg != null && !fg.isEmpty()));
                ex.put("url", url); ex.put("package", fg);
                ex.put("ok", dry || (fg != null && !fg.isEmpty()
                        && !fg.equals(getPackageName())));
            }
        }
        // search <site> <q> [tap first] | open <app> [and] search <q> [tap first]
        if (rule == null) {
            String site = null, query = null; boolean tapFirst = false;
            m = java.util.regex.Pattern.compile(
                "^(?:open )?(youtube|google|amazon|flipkart|wikipedia|github|spotify|maps) search (.+?)(?: and)?( tap first(?: result| video)?)?$")
                .matcher(cmd);
            if (m.matches()) {
                site = m.group(1); query = m.group(2).trim();
                tapFirst = m.group(3) != null;
            } else {
                m = java.util.regex.Pattern.compile(
                    "^search (youtube|google|amazon|flipkart|wikipedia|github|spotify|maps) (.+?)(?: and)?( tap first(?: result| video)?)?$")
                    .matcher(cmd);
                if (m.matches()) {
                    site = m.group(1); query = m.group(2).trim();
                    tapFirst = m.group(3) != null;
                }
            }
            if (site != null && !query.isEmpty()) {
                rule = tapFirst ? "medium_search_tap_first"
                        : "medium_search";
                String url = siteSearchUrl(site, query);
                String beforeTexts = "";
                final long searchGen = stopGen.get();
                if (!dry) {
                    Intent view = new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(url));
                    view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ReflexAccessibilityService.markAgentAction(2000);
                    startActivity(view);
                }
                actions++; step.accept("open_" + site + "_search", true);
                ex.put("site", site); ex.put("query", query);
                ex.put("url", url);
                boolean ok = true;
                if (tapFirst && !dry) {
                    // poll on-tablet for first real result, tap it,
                    // verify screen changed — no cloud decision.
                    JSONObject cand = null;
                    long deadline = System.currentTimeMillis() + (fastPolicy() ? 4000 : 9000);
                    long resultSeq = ReflexAccessibilityService.eventSeq.get();
                    boolean firstRead = true;
                    while (System.currentTimeMillis() < deadline
                            && cand == null && stopGen.get() == searchGen) {
                        if (firstRead) Thread.sleep(350);
                        else awaitUi(resultSeq, Math.min(350L, deadline - System.currentTimeMillis()));
                        firstRead = false;
                        resultSeq = ReflexAccessibilityService.eventSeq.get();
                        if (stopGen.get() != searchGen) break;
                        if (a11y == null) break;
                        JSONArray nodes = a11y.screenJson()
                                .optJSONArray("nodes");
                        if (nodes == null) continue;
                        StringBuilder sb = new StringBuilder();
                        JSONObject best = null; int bestTop = Integer.MAX_VALUE;
                        JSONObject bestQ = null; int bestQTop = Integer.MAX_VALUE;
                        for (int i = 0; i < nodes.length(); i++) {
                            JSONObject nd = nodes.optJSONObject(i);
                            if (nd == null) continue;
                            String t = nd.optString("text", "").trim();
                            if (t.isEmpty())
                                t = nd.optString("contentDescription", "").trim();
                            if (!t.isEmpty()) sb.append(t).append('|');
                            JSONArray b = nd.optJSONArray("bounds");
                            if (b == null || b.length() < 4) continue;
                            int top = b.optInt(1), hgt = b.optInt(3) - top;
                            int wid = b.optInt(2) - b.optInt(0);
                            String low = t.toLowerCase();
                            if (!nd.optBoolean("clickable", false)) continue;
                            if (t.length() < 12 || hgt < 60 || wid < 300) continue;
                            if (top < 250) continue;
                            if (low.equals("search") || low.startsWith("search ")
                                    || low.contains("sign in")
                                    || low.contains("all filters")
                                    || low.equals("home") || low.equals("shorts")
                                    || low.equals("subscriptions")
                                    || low.startsWith("skip")
                                    || low.startsWith("see results")
                                    || low.startsWith("about this result")
                                    || low.contains("people also ask")
                                    || low.contains("accessibility help")) continue;
                            if (top < bestTop) { bestTop = top; best = nd; }
                            String qw0 = query.toLowerCase().split(" ")[0];
                            if (low.contains(qw0) && top < bestQTop) {
                                bestQTop = top; bestQ = nd; }
                        }
                        beforeTexts = sb.toString();
                        // require query word visible = results loaded
                        String qw = query.toLowerCase().split(" ")[0];
                        if (bestQ != null) cand = bestQ;
                        else if (best != null && beforeTexts.toLowerCase()
                                .contains(qw)) cand = best;
                    }
                    actions++; step.accept("wait_results", cand != null);
                    if (cand == null) {
                        ok = false;
                        ex.put("recovery", "Inspect current targets. Do not repeat the search.");
                    }
                    else {
                        JSONArray b = cand.optJSONArray("bounds");
                        int cx = (b.optInt(0) + b.optInt(2)) / 2;
                        int cy = (b.optInt(1) + b.optInt(3)) / 2;
                        String label = cand.optString("text", "").trim();
                        if (label.isEmpty()) label =
                            cand.optString("contentDescription", "").trim();
                        ex.put("tapped", label.length() > 120
                                ? label.substring(0, 120) : label);
                        ReflexAccessibilityService.markAgentAction(1500);
                        boolean tapped = stopGen.get() == searchGen && a11y.gesture(cx, cy, cx, cy, 60);
                        actions++; step.accept("tap_first_result", tapped);
                        long startCheck = android.os.SystemClock.elapsedRealtime();
                        long until = startCheck + 1600;
                        boolean changed = false;
                        String previous = "";
                        long seenAt = 0;
                        while (tapped && stopGen.get() == searchGen) {
                            long version = ReflexAccessibilityService.eventSeq.get();
                            long left = until - android.os.SystemClock.elapsedRealtime();
                            if (left <= 0) break;
                            awaitUi(version, Math.min(150L, left));
                            if (stopGen.get() != searchGen) break;
                            String current = visibleLabels(a11y.screenJson().optJSONArray("nodes"));
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (!current.equals(previous)) {
                                previous = current;
                                seenAt = now;
                            } else if (!current.isEmpty() && !current.equals(beforeTexts)
                                    && now - seenAt >= 100) {
                                changed = true;
                                break;
                            }
                        }
                        ex.put("verify_ms", android.os.SystemClock.elapsedRealtime() - startCheck);
                        actions++; step.accept("verify_screen_changed", changed);
                        ok = tapped && changed;
                    }
                } else if (tapFirst) { actions += 3; }
                ex.put("ok", ok);
            }
        }
        if (rule == null) return null;
        ex.put("steps", steps); ex.put("actions", actions);
        ex.put("rule", rule);
        ex.put("ms", System.currentTimeMillis() - t0);
        tabletMediumLastRule = rule;
        return ex;
    }

    /** Tablet Router (v10.67): on-device simple-vs-hard decision, no AI
     *  round-trip to decide. Simple = one known verb, executed here at
     *  once via the instant router. Hard = question / research / build /
     *  multi-step / unknown: nothing is executed, needs_muse=true so
     *  Muse plans it. Bengali + English command forms both recognised.
     *  No security gate added here. */
    private JSONObject slowPathError() {
        fastBlocks.incrementAndGet();
        return err("Fast policy: use /targets or screen_text. For a visual task use /screenshot?visual=1 or MCP visual=true. No action executed.");
    }

    private JSONObject fastDispatch(ReflexAccessibilityService a11y, JSONObject req,
                                    boolean primary) throws Exception {
        if (!tabletRouterEnabled()) return err("tablet router is OFF");
        long start = android.os.SystemClock.elapsedRealtime();
        boolean preview = dryRunDefault() || req.optBoolean("dry_run", false)
                || req.optBoolean("classify_only", false) || !req.optBoolean("execute", true);
        if (preview) req.put("dry_run", true);
        if (primary && req.optString("command", req.optString("text", req.optString("cmd", ""))).trim().isEmpty())
            return err("Expected one Android command");
        if (primary && req.has("steps")) return err("Send checked steps via /plan2, not /fast");
        if (primary && !req.has("include_context"))
            req.put("include_context", !preview && !privacyMode());
        if (!numberedTargets() || preview) req.put("include_context", false);
        JSONObject result = tabletRouter(a11y, req);
        long elapsed = android.os.SystemClock.elapsedRealtime() - start;
        lastRouteMs = elapsed;
        result.put("dispatch_ms", elapsed);
        result.put("preview", preview);
        result.put("policy_active", fastPolicy());
        return applyPrivacy(result);
    }

    private JSONObject tabletRouter(ReflexAccessibilityService a11y,
            JSONObject req) throws Exception {
        long t0 = System.currentTimeMillis();
        String raw = req.optString("command",
                req.optString("text", req.optString("cmd", ""))).trim();
        String cmd = raw.toLowerCase().replaceAll("\\s+", " ")
                .replaceAll("[।.!?]+$", "").trim();
        String decision = "hard", reason = "unknown_needs_planning";
        String canonical = "", rule = "";
        double confidence = 0.60;
        int repeat = 1;

        String[] multi = {" and then ", " then ", " তারপর ", " এরপর ",
            "simultaneously", "একসাথে", "দুটো কাজ", "দুটি কাজ", ";"};
        String[] hardWords = {"why", "how", "when", "what", "who", "which",
            "compare", "explain", "research", "summarize", "summarise",
            "translate", "analyse", "analyze", "plan ", "build", "create",
            "make a", "write", "find a", "find the", "tell me",
            "কেন", "কবে", "কোনটা", "কত তারিখ", "কি রিলিজ", "বলো",
            "লেখো", "বানাও", "তৈরি করো", "খুঁজে দেখো", "দেখো তো",
            "বুঝিয়ে", "তুলনা"};
        boolean isMulti = false, isHardWord = false;
        for (String w : multi) if (cmd.contains(w)) isMulti = true;
        for (String w : hardWords)
            if (cmd.equals(w.trim()) || cmd.startsWith(w)
                    || cmd.contains(" " + w)) isHardWord = true;

        // Medium rules first: they contain "and"/multi words by design.
        if (mediumRouterEnabled() && !cmd.isEmpty() && !isMulti) {
            boolean dryM = req.optBoolean("dry_run", false)
                    || req.optBoolean("classify_only", false);
            JSONObject mex = mediumRouter(a11y, raw, cmd, dryM);
            if (mex != null) {
                long dms = System.currentTimeMillis() - t0;
                JSONObject o = new JSONObject();
                o.put("ok", mex.optBoolean("ok", false));
                o.put("command", raw);
                o.put("decision", "medium");
                o.put("simple", false); o.put("medium", true);
                o.put("needs_muse", false);
                o.put("reason", "known_medium_rule");
                o.put("rule", mex.optString("rule", ""));
                o.put("confidence", 0.95);
                o.put("canonical_command", raw);
                o.put("decision_ms", dms);
                o.put("decided_on", "tablet");
                o.put("dry_run", dryM);
                o.put("executed", !dryM);
                o.put("execution", mex);
                o.put("actions", mex.optInt("actions", 0));
                long wall = System.currentTimeMillis() - t0;
                o.put("ms", wall);
                o.put("actions_per_min", wall > 0
                        ? Math.round(60000.0 * mex.optInt("actions", 0) / wall)
                        : 0);
                if (!dryM) {
                    tabletMediumCount.incrementAndGet();
                    tabletMediumActions.addAndGet(mex.optInt("actions", 0));
                }
                tabletRouterLastAt = System.currentTimeMillis();
                tabletRouterLastDecision = "medium";
                tabletRouterLastReason = "known_medium_rule";
                tabletRouterLastCommand = raw.length() > 80
                        ? raw.substring(0, 80) : raw;
                tabletRouterLastDecisionMs = dms;
                return o;
            }
        }
        if (cmd.isEmpty()) {
            reason = "empty_command";
        } else if (isMulti) {
            reason = "multi_step"; confidence = 0.92;
        } else if (isHardWord) {
            reason = "question_or_creative"; confidence = 0.90;
        } else if (cmd.matches("(click|tap) \\d+")) {
            decision = "simple"; canonical = cmd; rule = "numbered_target";
            confidence = 0.98;
        } else if (cmd.matches("scroll (down|up|left|right)( fast)?")
                || cmd.contains("scroll করো") || cmd.contains("স্ক্রল করো")
                || cmd.equals("scroll") || cmd.equals("স্ক্রল")) {
            boolean up = cmd.contains("up") || cmd.contains("উপরে")
                    || cmd.contains("উপরে");
            decision = "simple"; rule = "scroll"; confidence = 0.97;
            canonical = up ? "scroll up" : "scroll down";
            if (cmd.contains("fast") || cmd.contains("জোরে")) repeat = 3;
        } else if (cmd.equals("back") || cmd.equals("go back")
                || cmd.equals("ব্যাক") || cmd.contains("পিছনে যাও")) {
            decision = "simple"; canonical = "back"; rule = "key";
            confidence = 0.98;
        } else if (cmd.equals("home") || cmd.equals("go home")
                || cmd.contains("হোমে যাও") || cmd.equals("হোম")) {
            decision = "simple"; canonical = "home"; rule = "key";
            confidence = 0.98;
        } else if (cmd.equals("recents") || cmd.equals("notifications")
                || cmd.equals("quick settings")) {
            decision = "simple"; canonical = cmd; rule = "key";
            confidence = 0.98;
        } else if (cmd.equals("stop") || cmd.equals("থামো")
                || cmd.equals("stop all")) {
            decision = "simple"; canonical = "stop"; rule = "stop";
            confidence = 0.98;
        } else if (cmd.matches("volume (up|down)") || cmd.equals("mute")
                || cmd.equals("unmute")
                || ((cmd.contains("volume") || cmd.contains("ভলিউম"))
                    && (cmd.contains("বাড়াও") || cmd.contains("কমাও")
                        || cmd.contains("up") || cmd.contains("down")))) {
            boolean up = cmd.contains("up") || cmd.contains("বাড়াও");
            decision = "simple"; rule = "volume"; confidence = 0.97;
            canonical = cmd.equals("mute") ? "mute"
                    : cmd.equals("unmute") ? "unmute"
                    : up ? "volume up" : "volume down";
        } else if ((cmd.contains("panel") || cmd.contains("প্যানেল"))
                && (cmd.contains("close") || cmd.contains("বন্ধ")
                    || cmd.contains("কেটে") || cmd.contains("কাটো"))) {
            decision = "simple"; canonical = "close_panels";
            rule = "close_panels"; confidence = 0.95;
        } else if (cmd.startsWith("search ")
                && siteSearchUrl(cmd.split(" ")[1], "x") != null
                && cmd.split(" ").length >= 3) {
            decision = "simple"; canonical = raw; rule = "site_search";
            confidence = 0.96;
        } else if (cmd.startsWith("wait tap ") || cmd.startsWith("tap when ")
                || cmd.startsWith("tap_future ") || cmd.startsWith("tap_future:")
                || cmd.startsWith("future tap ")
                || cmd.startsWith("future_tap ")) {
            decision = "simple"; canonical = raw; rule = "future_tap";
            confidence = 0.95;
        } else if (cmd.startsWith("open ")
                && cmd.substring(5).trim().split(" ").length <= 4) {
            decision = "simple"; canonical = raw; rule = "open_app";
            confidence = 0.95;
        } else if ((cmd.endsWith(" খোলো") || cmd.endsWith(" খুলো")
                || cmd.endsWith(" ওপেন করো") || cmd.endsWith(" open করো"))
                && cmd.split(" ").length <= 5) {
            String app = raw.replaceAll(
                    "(?i)\\s*(খোলো|খুলো|ওপেন করো|open করো)$", "").trim();
            if (!app.isEmpty()) {
                decision = "simple"; canonical = "open " + app;
                rule = "open_app_bn"; confidence = 0.93;
            }
        } else if (cmd.startsWith("tap ") && cmd.split(" ").length <= 7) {
            decision = "simple"; canonical = raw; rule = "tap_text";
            confidence = 0.92;
        } else if (cmd.startsWith("type ")) {
            decision = "simple"; canonical = raw; rule = "type_text";
            confidence = 0.95;
        } else if (cmd.split(" ").length > 12) {
            reason = "long_command"; confidence = 0.85;
        }
        if (decision.equals("simple")) reason = "known_simple_verb";

        long decisionMs = System.currentTimeMillis() - t0;
        boolean dry = req.optBoolean("dry_run", false)
                || req.optBoolean("classify_only", false);
        boolean execute = req.optBoolean("execute", true) && !dry;
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("command", raw);
        o.put("decision", decision);
        o.put("simple", decision.equals("simple"));
        o.put("needs_muse", decision.equals("hard"));
        o.put("reason", reason);
        o.put("rule", rule);
        o.put("confidence", confidence);
        o.put("canonical_command", canonical);
        o.put("decision_ms", decisionMs);
        o.put("decided_on", "tablet");
        o.put("dry_run", dry);
        boolean executed = false;
        if (decision.equals("simple") && execute) {
            if (canonical.equals("close_panels")) {
                o.put("execution", closePanel()); executed = true;
            } else if (canonical.equals("stop")) {
                long gen = stopAll(); CursorOverlay.hide();
                JSONObject ex = new JSONObject();
                ex.put("ok", true); ex.put("stopped", true);
                ex.put("generation", gen);
                o.put("execution", ex); executed = true;
            } else {
                JSONObject last = null;
                long dispatchGen = stopGen.get();
                for (int i = 0; i < repeat; i++) {
                    if (stopGen.get() != dispatchGen) { last = err("stopped"); break; }
                    JSONObject rr = new JSONObject();
                    rr.put("command", canonical);
                    last = router(a11y, rr);
                    if (!last.optBoolean("ok", false)) break;
                }
                o.put("execution", last);
                o.put("repeat", repeat);
                executed = last != null && last.optBoolean("ok", false);
                o.put("ok", executed);
            }
        }
        o.put("executed", executed);
        if (decision.equals("hard")) {
            o.put("package", a11y == null ? "" : a11y.foregroundPackage);
            if (req.optBoolean("include_context", false) && a11y != null) {
                try {
                    JSONObject ctx = new JSONObject();
                    ctx.put("compact", true);
                    ctx.put("max_age_ms", 120);
                    o.put("context", targetsJson(a11y, ctx));
                } catch (Throwable ignored) {}
            }
        }
        if (decision.equals("simple")) tabletSimpleCount.incrementAndGet();
        else tabletHardCount.incrementAndGet();
        tabletRouterLastAt = System.currentTimeMillis();
        tabletRouterLastDecision = decision;
        tabletRouterLastReason = reason;
        tabletRouterLastCommand = raw.length() > 80
                ? raw.substring(0, 80) : raw;
        tabletRouterLastDecisionMs = decisionMs;
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }

    /** Instant router: simple commands executed on-device with zero
     *  planner/AI round-trip. Unrecognised commands return
     *  routed:false so the planner handles them normally. */
    private JSONObject router(ReflexAccessibilityService a11y, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        String raw = req.optString("command", req.optString("cmd", "")).trim();
        String cmd = raw.toLowerCase().replaceAll("\\s+", " ");
        JSONObject o = new JSONObject();
        o.put("command", raw);
        // click 12 / tap 12 -> numbered target
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(?:click|tap)\\s+(\\d+)$").matcher(cmd);
        if (m.matches()) {
            if (a11y == null) { o.put("ok", false); o.put("error", "accessibility not enabled"); return o; }
            JSONObject tr = new JSONObject();
            tr.put("n", Integer.parseInt(m.group(1)));
            JSONObject r = tapTarget(a11y, tr);
            r.put("routed", true); r.put("via", "numbered_target");
            routerCount.incrementAndGet(); routerLastAt = System.currentTimeMillis();
            return r;
        }
        // Direct site search table: search youtube <q> opens the
        // site's own results page at once, no typing into a box.
        if (siteSearch() && cmd.startsWith("search ")) {
            String rest = raw.substring(7).trim();
            int sp = rest.indexOf(' ');
            if (sp > 0) {
                String site = rest.substring(0, sp).toLowerCase();
                String query = rest.substring(sp + 1).trim();
                String url = siteSearchUrl(site, query);
                if (url != null && !query.isEmpty()) {
                    boolean dry = req.optBoolean("dry_run", false);
                    if (!dry) {
                        Intent view = new Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse(url));
                        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        ReflexAccessibilityService.markAgentAction(2000);
                        startActivity(view);
                    }
                    o.put("ok", true); o.put("routed", true);
                    o.put("via", "site_search"); o.put("site", site);
                    o.put("query", query); o.put("url", url);
                    o.put("dry_run", dry);
                    o.put("ms", System.currentTimeMillis() - t0);
                    siteSearchCount.incrementAndGet();
                    siteSearchLastAt = System.currentTimeMillis();
                    routerCount.incrementAndGet();
                    routerLastAt = System.currentTimeMillis();
                    return o;
                }
            }
        }
        // Future control by name: wait tap <text> / tap when <text>
        String futureText = null;
        if (cmd.startsWith("wait tap ")) futureText = raw.substring(9).trim();
        else if (cmd.startsWith("tap when ")) futureText = raw.substring(9).trim();
        else if (cmd.startsWith("tap_future "))
            futureText = raw.substring(11).trim();
        else if (cmd.startsWith("tap_future:"))
            futureText = raw.substring(11).trim();
        else if (cmd.startsWith("future tap "))
            futureText = raw.substring(11).trim();
        else if (cmd.startsWith("future_tap "))
            futureText = raw.substring(11).trim();
        if (futureText != null && !futureText.isEmpty()) {
            if (!futureTap()) {
                o.put("ok", false); o.put("routed", false);
                o.put("error", "future tap is OFF (Fast Mode)");
                return o;
            }
            if (a11y == null) { o.put("ok", false); o.put("error", "accessibility not enabled"); return o; }
            JSONObject step = new JSONObject();
            step.put("type", "tap_future"); step.put("text", futureText);
            step.put("timeout_ms", req.optLong("timeout_ms", 10000));
            boolean ok = req.optBoolean("dry_run", false)
                    || runStep(a11y, step);
            o.put("ok", ok); o.put("routed", true); o.put("via", "future_tap");
            o.put("text", futureText);
            o.put("ms", System.currentTimeMillis() - t0);
            routerCount.incrementAndGet(); routerLastAt = System.currentTimeMillis();
            return o;
        }
        // search <words> -> tap a Search field/box if one is on screen
        if (cmd.startsWith("search ") && a11y != null) {
            AccessibilityNodeInfo n = a11y.findByText("Search");
            if (n != null) {
                boolean ok = a11y.clickNode(n);
                o.put("ok", ok); o.put("routed", true); o.put("via", "search_field");
                o.put("query", raw.substring(7).trim());
                o.put("ms", System.currentTimeMillis() - t0);
                routerCount.incrementAndGet(); routerLastAt = System.currentTimeMillis();
                return o;
            }
        }
        try {
            JSONObject d = parseInstant(raw);
            JSONObject ir = new JSONObject();
            ir.put("command", raw);
            ir.put("confirm", true); // router verbs are the simple set only
            if (req.optBoolean("dry_run", false)) ir.put("dry_run", true);
            JSONObject r = instant(a11y, ir);
            r.put("routed", true);
            r.put("via", "instant_router");
            routerCount.incrementAndGet(); routerLastAt = System.currentTimeMillis();
            return r;
        } catch (Exception e) {
            o.put("ok", false);
            o.put("routed", false);
            o.put("error", "not a simple command: " + raw);
            o.put("ms", System.currentTimeMillis() - t0);
            return o;
        }
    }

    /** Early scan: snapshot taken as soon as a command starts forming.
     *  POST starts/refreshes it; GET reuses it while fresh. */
    private JSONObject earlyScanJson(ReflexAccessibilityService a11y, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        applyScanBudget(req);
        long maxAge = Math.max(0, Math.min(10000, req.optLong("max_age_ms", 1500)));
        boolean refresh = req.optBoolean("refresh", false);
        JSONObject snap;
        boolean reused = false;
        long age = earlySnapshotAt == 0 ? -1
                : System.currentTimeMillis() - earlySnapshotAt;
        if (!refresh && earlySeq == ReflexAccessibilityService.eventSeq.get() && earlySnapshot != null && age >= 0 && age <= maxAge) {
            snap = earlySnapshot; reused = true;
        } else {
            long version = ReflexAccessibilityService.eventSeq.get();
            snap = a11y.screenJson();
            earlySnapshot = snap;
            earlySeq = version;
            earlySnapshotAt = System.currentTimeMillis();
            age = 0;
        }
        earlyScanCount.incrementAndGet();
        earlyScanLastAt = System.currentTimeMillis();
        JSONObject o = new JSONObject(snap.toString());
        o.put("ok", true);
        o.put("early_scan", true);
        o.put("reused", reused);
        o.put("snapshot_age_ms", age);
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }

    /** Snapshot for /targets: reuse the early scan while fresh. */
    private JSONObject freshSnapshot(ReflexAccessibilityService a11y, long maxAgeMs)
            throws Exception {
        long age = earlySnapshotAt == 0 ? -1
                : System.currentTimeMillis() - earlySnapshotAt;
        long version = ReflexAccessibilityService.eventSeq.get();
        if (earlyScan() && maxAgeMs > 0 && earlySeq == version && earlySnapshot != null && age >= 0
                && age <= Math.max(0, maxAgeMs)) return earlySnapshot;
        JSONObject snap = a11y.screenJson();
        if (earlyScan()) {
            earlySnapshot = snap;
            earlySeq = version;
            earlySnapshotAt = System.currentTimeMillis();
        }
        return snap;
    }

    /** Scan budget prefs -> accessibility scan cap/deadline. */
    private void applyScanBudget(JSONObject req) {
        if (!scanBudget()) {
            ReflexAccessibilityService.scanCapNodes = 2000;
            ReflexAccessibilityService.scanDeadlineMs = 2000;
            return;
        }
        ReflexAccessibilityService.scanCapNodes =
                Math.max(50, Math.min(2000, req.optInt("scan_cap",
                        prefInt("scan_cap_nodes", 600))));
        ReflexAccessibilityService.scanDeadlineMs =
                Math.max(50, Math.min(2000, req.optLong("scan_deadline_ms",
                        prefInt("scan_deadline_ms", 300))));
    }

    /** Direct site-search table (search <site> <query>). */
    private String siteSearchUrl(String site, String query) {
        String q;
        try { q = java.net.URLEncoder.encode(query, "UTF-8"); }
        catch (Exception e) { q = query; }
        switch (site) {
            case "youtube": return "https://www.youtube.com/results?search_query=" + q;
            case "google": return "https://www.google.com/search?q=" + q;
            case "amazon": return "https://www.amazon.in/s?k=" + q;
            case "flipkart": return "https://www.flipkart.com/search?q=" + q;
            case "wikipedia": return "https://en.wikipedia.org/w/index.php?search=" + q;
            case "github": return "https://github.com/search?q=" + q;
            case "spotify": return "https://open.spotify.com/search/" + q;
            case "maps": return "https://www.google.com/maps/search/" + q;
            default: return null;
        }
    }

    // ---------- v7 ARC features ----------
    /** Per-device token generated on first launch, stored in prefs, shown
     *  in MainActivity for sharing. Baked Token.VALUE (user build only)
     *  is also accepted for backward compatibility. */
    static String deviceToken(Context ctx) {
        android.content.SharedPreferences prefs =
                ctx.getSharedPreferences("reflex", MODE_PRIVATE);
        String t = prefs.getString("device_token", "");
        if (t == null || t.isEmpty()) {
            byte[] b = new byte[24];
            new java.security.SecureRandom().nextBytes(b);
            t = android.util.Base64.encodeToString(b,
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP
                            | android.util.Base64.NO_PADDING);
            prefs.edit().putString("device_token", t).apply();
        }
        return t;
    }

    private JSONObject shizukuJson() {
        JSONObject o = new JSONObject();
        try {
            boolean binder = rikka.shizuku.Shizuku.pingBinder();
            o.put("binder", binder);
            o.put("permission", binder
                    && rikka.shizuku.Shizuku.checkSelfPermission()
                            == android.content.pm.PackageManager.PERMISSION_GRANTED);
            if (binder) o.put("uid", rikka.shizuku.Shizuku.getUid());
        } catch (Throwable e) {
            try { o.put("binder", false); o.put("error", String.valueOf(e)); }
            catch (Exception ignored) {}
        }
        return o;
    }

    private boolean globalAction(ReflexAccessibilityService a11y, String action) {
        int code;
        switch (action == null ? "" : action.toLowerCase()) {
            case "back": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK; break;
            case "home": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME; break;
            case "recents": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS; break;
            case "notifications": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS; break;
            case "quick_settings": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS; break;
            case "power_dialog": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG; break;
            case "lock_screen": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN; break;
            case "take_screenshot": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT; break;
            case "dismiss_keyboard": code = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE; break;
            default: return false;
        }
        return a11y.performGlobalAction(code);
    }

    private JSONObject nodeJson(AccessibilityNodeInfo n) throws Exception {
        JSONObject o = new JSONObject();
        CharSequence t = n.getText(), d = n.getContentDescription();
        o.put("text", t == null ? "" : t.toString());
        o.put("contentDescription", d == null ? "" : d.toString());
        android.graphics.Rect r = new android.graphics.Rect(); n.getBoundsInScreen(r);
        JSONArray b = new JSONArray(); b.put(r.left); b.put(r.top); b.put(r.right); b.put(r.bottom);
        o.put("bounds", b);
        o.put("clickable", n.isClickable());
        o.put("className", n.getClassName() == null ? "" : n.getClassName().toString());
        o.put("viewId", n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName());
        return o;
    }

    private JSONObject findNodes(ReflexAccessibilityService a11y, Map<String,String> q) throws Exception {
        String text = q.getOrDefault("text", "");
        boolean exact = "1".equals(q.get("exact")) || "true".equalsIgnoreCase(q.getOrDefault("exact",""));
        JSONArray matches = new JSONArray();
        JSONArray nodes = a11y.screenJson().optJSONArray("nodes");
        if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            String t = n.optString("text",""), d = n.optString("contentDescription","");
            boolean hit = exact ? (t.equalsIgnoreCase(text) || d.equalsIgnoreCase(text))
                    : (t.toLowerCase().contains(text.toLowerCase())
                       || d.toLowerCase().contains(text.toLowerCase()));
            if (!text.isEmpty() && hit) matches.put(n);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true); o.put("text", text); o.put("count", matches.length());
        o.put("matches", matches); o.put("package", a11y.foregroundPackage);
        return o;
    }

    private JSONObject tapNode(ReflexAccessibilityService a11y, JSONObject req) throws Exception {
        JSONObject o = new JSONObject();
        long t0 = System.currentTimeMillis();
        boolean ok;
        if (req.has("x") && req.has("y")) {
            int x = req.getInt("x"), y = req.getInt("y");
            ok = a11y.gesture(x, y, x, y, Math.max(10, Math.min(1000, req.optLong("duration_ms", 60))));
            o.put("x", x); o.put("y", y);
        } else if (req.optJSONArray("bounds") != null && req.optJSONArray("bounds").length() >= 4) {
            JSONArray b = req.optJSONArray("bounds");
            int x = (b.getInt(0) + b.getInt(2)) / 2, y = (b.getInt(1) + b.getInt(3)) / 2;
            ok = a11y.gesture(x, y, x, y, 60);
            o.put("x", x); o.put("y", y);
        } else {
            String text = req.optString("text", "");
            AccessibilityNodeInfo n = waitText(a11y, text,
                    Math.max(0, Math.min(30000, req.optLong("timeout_ms", 5000))));
            if (n == null) { o.put("ok", false); o.put("error", "not found: " + text); return o; }
            o.put("node", nodeJson(n));
            ok = req.optBoolean("long_press", false)
                    ? n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) || a11y.clickNode(n)
                    : a11y.clickNode(n);
        }
        lastTapAt = System.currentTimeMillis();
        o.put("ok", ok); o.put("ms", System.currentTimeMillis() - t0);
        o.put("package", a11y.foregroundPackage);
        return o;
    }

    private java.io.File allowedFile(String path) throws Exception {
        String p = (path == null || path.isEmpty()) ? "/sdcard" : path;
        java.io.File f = new java.io.File(p).getCanonicalFile();
        String cp = f.getPath();
        String ext = android.os.Environment.getExternalStorageDirectory().getCanonicalPath();
        boolean ok = cp.equals(ext) || cp.startsWith(ext + "/")
                || cp.equals("/data/local/tmp") || cp.startsWith("/data/local/tmp/")
                || cp.startsWith(getFilesDir().getCanonicalPath())
                || (getExternalFilesDir(null) != null
                    && cp.startsWith(getExternalFilesDir(null).getCanonicalPath()));
        if (!ok) throw new Exception("path not allowed: " + cp
                + " (allowed: " + ext + ", /data/local/tmp, app dirs; use /shell elevated for more)");
        return f;
    }

    private JSONObject listFiles(Map<String,String> q) throws Exception {
        if (!toolFiles()) return err("files tool disabled in Muse Reflex (MCP Tools)");
        java.io.File dir = allowedFile(q.getOrDefault("path", "/sdcard"));
        JSONObject o = new JSONObject();
        o.put("ok", dir.isDirectory()); o.put("path", dir.getPath());
        JSONArray entries = new JSONArray();
        java.io.File[] kids = dir.listFiles();
        if (kids != null) {
            java.util.Arrays.sort(kids, (a,b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (java.io.File k : kids) {
                if (entries.length() >= 1000) break;
                JSONObject e = new JSONObject();
                e.put("name", k.getName()); e.put("path", k.getPath());
                e.put("dir", k.isDirectory());
                e.put("size", k.isDirectory() ? 0 : k.length());
                e.put("modified_ms", k.lastModified());
                entries.put(e);
            }
        } else if (dir.isDirectory()) {
            o.put("error", "listFiles returned null (storage permission not granted?)");
        }
        o.put("entries", entries);
        return o;
    }

    private JSONObject readFile(Map<String,String> q) throws Exception {
        if (!toolFiles()) return err("files tool disabled in Muse Reflex (MCP Tools)");
        java.io.File f = allowedFile(q.getOrDefault("path", ""));
        int max = intParam(q, "max_bytes", 1048576, 1, 4194304);
        JSONObject o = new JSONObject();
        o.put("path", f.getPath()); o.put("size", f.length());
        if (!f.isFile()) { o.put("ok", false); o.put("error", "not a file"); return o; }
        if (f.length() > max) {
            o.put("ok", false);
            o.put("error", "file too large: " + f.length() + " > max_bytes " + max);
            return o;
        }
        byte[] data = java.nio.file.Files.readAllBytes(f.toPath());
        o.put("ok", true);
        o.put("base64", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
        return o;
    }

    private JSONObject writeFile(JSONObject req) throws Exception {
        if (!toolFiles()) return err("files tool disabled in Muse Reflex (MCP Tools)");
        if (!prefBool(this, "storage_write", false))
            return err("storage write disabled in Muse Reflex (Storage)");
        java.io.File f = allowedFile(req.optString("path", ""));
        byte[] data;
        if (req.has("base64"))
            data = android.util.Base64.decode(req.optString("base64", ""),
                    android.util.Base64.DEFAULT);
        else data = req.optString("text", "").getBytes(StandardCharsets.UTF_8);
        if (data.length > 4194304) return err("file too large (max 4 MB)");
        java.io.File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        java.nio.file.Files.write(f.toPath(), data);
        JSONObject o = new JSONObject();
        o.put("ok", true); o.put("path", f.getPath()); o.put("size", data.length);
        return o;
    }

    private JSONObject deleteFile(JSONObject req) throws Exception {
        if (!toolFiles()) return err("files tool disabled in Muse Reflex (MCP Tools)");
        if (!prefBool(this, "storage_delete", false))
            return err("storage delete disabled in Muse Reflex (Storage)");
        java.io.File f = allowedFile(req.optString("path", ""));
        JSONObject o = new JSONObject();
        o.put("path", f.getPath());
        o.put("ok", f.isFile() && f.delete());
        if (!o.getBoolean("ok")) o.put("error", "not a file or delete failed");
        return o;
    }

    private JSONObject clipboard(String method, String body) throws Exception {
        if (!toolClipboard())
            return err("clipboard tool disabled in Muse Reflex (MCP Tools)");
        final JSONObject o = new JSONObject();
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final String text = method.equals("POST") ? parseBody(body).optString("text", "") : null;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (method.equals("POST")) {
                    cm.setPrimaryClip(ClipData.newPlainText("reflex", text));
                    o.put("ok", true); o.put("set", text);
                } else {
                    ClipData clip = cm.getPrimaryClip();
                    String v = (clip != null && clip.getItemCount() > 0
                            && clip.getItemAt(0).getText() != null)
                            ? clip.getItemAt(0).getText().toString() : null;
                    o.put("ok", v != null);
                    o.put("text", v == null ? JSONObject.NULL : v);
                    if (v == null) o.put("error",
                            "clipboard empty or blocked for background app (Android 10+)");
                }
            } catch (Throwable e) {
                try { o.put("ok", false); o.put("error", String.valueOf(e)); }
                catch (Exception ignored) {}
            }
            latch.countDown();
        });
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        return o;
    }


    // ---------- hidden display / settle / pre-warm / cleanup ----------
    // Reflex's own implementation on public Android APIs: virtual
    // display + ImageReader frame signal + accessibility windows per
    // display + display-targeted gestures, elevated shell as fallback
    // for launch/input. No third-party agent code.
    private final android.os.Handler hiddenHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean hiddenHousekeepingOn = false;

    private synchronized void startHiddenHousekeeping() {
        if (hiddenHousekeepingOn) return;
        hiddenHousekeepingOn = true;
        hiddenHandler.postDelayed(new Runnable() {
            @Override public void run() {
                try { hiddenHousekeepingTick(); } catch (Throwable ignored) {}
                hiddenHandler.postDelayed(this, 30000);
            }
        }, 1500);
    }

    private void hiddenHousekeepingTick() {
        if (!hiddenDisplayEnabled()) {
            if (HiddenDisplay.count() > 0) HiddenDisplay.releaseAll();
            return;
        }
        if (hiddenCleanup())
            HiddenDisplay.cleanupExpired(hiddenPrewarm());
        if (!hiddenPrewarm()) {
            HiddenDisplay.Session warm = HiddenDisplay.get(0);
            if (warm != null && !warm.busy) HiddenDisplay.release(0);
        }
        if (hiddenPrewarm() && HiddenDisplay.get(0) == null) {
            new Thread(() -> {
                try { ensureHiddenHelper(); HiddenDisplay.ensure(this, 0); }
                catch (Throwable ignored) {}
            }, "reflex-hidden-prewarm").start();
        }
    }

    /** Called from MainActivity toggles for immediate effect. */
    static void hiddenPrefChanged(Context ctx) {
        ServerService svc = instance;
        if (svc != null) svc.hiddenHousekeepingTick();
    }

    private JSONObject shellElevated(String command, long timeoutMs)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("command", command);
        req.put("elevated", true);
        req.put("timeout_ms", timeoutMs);
        return runShell(req);
    }

    private static String shQuote(String v) {
        return "'" + v.replace("'", "'\\''") + "'";
    }


    /** Start HiddenHelper as shell uid via Shizuku if not answering.
     *  Token lives in private prefs + a shell-owned 600 file the
     *  helper reads; socket is localhost-only. */
    private synchronized void ensureHiddenHelper() throws Exception {
        String tok = prefStr("hidden_token", "");
        if (tok.isEmpty()) {
            byte[] b = new byte[24];
            new java.security.SecureRandom().nextBytes(b);
            tok = android.util.Base64.encodeToString(b,
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP);
            setPrefStr(this, "hidden_token", tok);
        }
        HiddenDisplay.helperToken = tok;
        try {
            JSONObject ping = HiddenDisplay.ping();
            if (ping.optBoolean("ok", false)
                    && HiddenHelper.HELPER_VERSION.equals(
                            ping.optString("helper_version"))) return;
            // Stale helper from an older build: ask it to quit.
            JSONObject q = new JSONObject(); q.put("action", "quit");
            try { HiddenDisplay.helperCall(q); } catch (Throwable ignored) {}
            Thread.sleep(400);
        } catch (Throwable ignored) {}
        String cmd = "printf %s " + shQuote(tok)
                + " > /data/local/tmp/.reflex-hidden-token"
                + " && chmod 600 /data/local/tmp/.reflex-hidden-token"
                + " && APK=$(pm path com.muse.reflex | head -1 | cut -d: -f2)"
                + " && setsid nohup env CLASSPATH=$APK app_process /system/bin"
                + " --nice-name=reflex-hidden com.muse.reflex.HiddenHelper "
                + HiddenDisplay.HELPER_PORT
                + " /data/local/tmp/.reflex-hidden-token"
                + " > /data/local/tmp/reflex-hidden.log 2>&1 < /dev/null &"
                + " echo launched";
        JSONObject r = shellElevated(cmd, 20000);
        if (!r.optBoolean("ok", false))
            throw new Exception("hidden helper launch failed: "
                    + r.optString("stderr", r.optString("error", "")));
        long deadline = System.currentTimeMillis() + 8000;
        Throwable last = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                JSONObject ping = HiddenDisplay.ping();
                if (ping.optBoolean("ok", false)) return;
            } catch (Throwable t) { last = t; }
            Thread.sleep(250);
        }
        throw new Exception("hidden helper did not answer: " + last
                + " (log: /data/local/tmp/reflex-hidden.log)");
    }

    private JSONObject hiddenControl(ReflexAccessibilityService a11y,
                                     JSONObject req) throws Exception {
        String action = req.optString("action", "status");
        int slot = req.optInt("slot", 0);
        hiddenLastActionAt = System.currentTimeMillis();
        hiddenLastAction = action + " slot " + slot;
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("action", action);
        switch (action) {
            case "status": {
                o.put("hidden", HiddenDisplay.statusJson());
                o.put("prewarm", hiddenPrewarm());
                o.put("cleanup", hiddenCleanup());
                return o;
            }
            case "open": {
                long t0 = System.currentTimeMillis();
                boolean wasWarm = HiddenDisplay.get(slot) != null;
                ensureHiddenHelper();
                HiddenDisplay.Session hs = HiddenDisplay.ensure(this, slot);
                hs.busy = true;
                hs.label = req.optString("label", "");
                long leaseS = req.optLong("lease_s", 600);
                hs.leaseUntil = System.currentTimeMillis()
                        + Math.max(30, Math.min(86400, leaseS)) * 1000L;
                o.put("slot", slot); o.put("display_id", hs.displayId);
                o.put("width", hs.width); o.put("height", hs.height);
                o.put("was_warm", wasWarm);
                o.put("open_ms", System.currentTimeMillis() - t0);
                return o;
            }
            case "close": {
                o.put("released", HiddenDisplay.release(slot));
                return o;
            }
            case "cleanup": {
                // Task-end cleanup: slot returns to warm pool (0) or is
                // released; explicit release=true always releases.
                HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                if (hs == null) { o.put("cleaned", false); return o; }
                hs.busy = false; hs.label = ""; hs.pkg = "";
                hs.leaseUntil = 0;
                if (req.optBoolean("release", false) || slot != 0
                        || !hiddenPrewarm()) {
                    o.put("released", HiddenDisplay.release(slot));
                } else {
                    o.put("released", false);
                    o.put("returned_to_warm_pool", true);
                }
                o.put("cleaned", true);
                return o;
            }
            case "launch": {
                ensureHiddenHelper();
                HiddenDisplay.Session hs = HiddenDisplay.ensure(this, slot);
                hs.busy = true;
                hs.leaseUntil = System.currentTimeMillis()
                        + Math.max(30, req.optLong("lease_s", 600)) * 1000L;
                String pkg = req.optString("package", "");
                String comp = req.optString("component", "");
                String url = req.optString("url", "");
                String name = req.optString("app", "");
                if (pkg.isEmpty() && !name.isEmpty()) {
                    String[] found = resolveAppByName(name);
                    if (found != null) pkg = found[0];
                }
                hs.label = !name.isEmpty() ? name : pkg;
                hs.pkg = pkg;
                String route = "none";
                String error = "";
                // Route 1: elevated shell am start --display (shell uid
                // can launch onto any display; most reliable).
                if (!comp.isEmpty() || !pkg.isEmpty() || !url.isEmpty()) {
                    String cmd;
                    if (!url.isEmpty()) {
                        cmd = "am start --display " + hs.displayId
                                + " -a android.intent.action.VIEW -d "
                                + shQuote(url);
                    } else if (!comp.isEmpty()) {
                        cmd = "am start --display " + hs.displayId
                                + " -n " + shQuote(comp);
                    } else {
                        cmd = "monkey -p " + shQuote(pkg)
                                + " -c android.intent.category.LAUNCHER 1"
                                + " >/dev/null 2>&1; am start --display "
                                + hs.displayId + " -a android.intent.action.MAIN"
                                + " -c android.intent.category.LAUNCHER -p "
                                + shQuote(pkg);
                    }
                    JSONObject r = shellElevated(cmd, 15000);
                    String outTxt = r.optString("stdout", "")
                            + r.optString("stderr", "");
                    if (r.optBoolean("ok", false)
                            && !outTxt.contains("Error")
                            && !outTxt.contains("error")) {
                        route = "shell-am-display";
                    } else {
                        error = outTxt.trim();
                    }
                }
                // Route 2: app-process launch with launch display id.
                if (route.equals("none") && !pkg.isEmpty()) {
                    try {
                        Intent intent = getPackageManager()
                                .getLaunchIntentForPackage(pkg);
                        if (intent == null)
                            throw new Exception("no launcher intent for " + pkg);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        android.app.ActivityOptions opts =
                                android.app.ActivityOptions.makeBasic();
                        opts.setLaunchDisplayId(hs.displayId);
                        startActivity(intent, opts.toBundle());
                        route = "activity-options";
                        error = "";
                    } catch (Throwable t) {
                        error = (error + " | " + t).trim();
                    }
                }
                o.put("slot", slot); o.put("display_id", hs.displayId);
                o.put("package", pkg); o.put("route", route);
                o.put("ok", !route.equals("none"));
                if (!error.isEmpty()) o.put("error_detail", error);
                if (req.optBoolean("settle", true))
                    o.put("settle", HiddenDisplay.settle(hs,
                            req.optLong("quiet_ms", 250),
                            req.optLong("timeout_ms", 4000)));
                if (a11y != null) {
                    String top = a11y.topPackageForDisplay(hs.displayId);
                    o.put("top_package", top);
                    if (top.isEmpty() && o.optBoolean("ok", false)) {
                        o.put("ok", false);
                        o.put("error_detail", (o.optString("error_detail")
                                + " | launched but nothing on hidden display")
                                .trim());
                    }
                }
                return o;
            }
            case "nodes": {
                HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                if (hs == null) throw new Exception("no hidden session slot " + slot);
                if (a11y == null) throw new Exception("accessibility not enabled");
                hs.lastUsedAt = System.currentTimeMillis();
                JSONObject nodes = a11y.screenJson(hs.displayId);
                o.put("slot", slot);
                o.put("screen", nodes);
                return o;
            }
            case "tap": case "swipe": {
                HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                if (hs == null) throw new Exception("no hidden session slot " + slot);
                float x = (float) req.optDouble("x", 0);
                float y = (float) req.optDouble("y", 0);
                float x2 = (float) req.optDouble("x2", x);
                float y2 = (float) req.optDouble("y2", y);
                long dur = req.optLong("duration_ms",
                        action.equals("tap") ? 60 : 300);
                // tap_text resolves through hidden text nodes first.
                String text = req.optString("text", "");
                if (!text.isEmpty() && a11y != null) {
                    AccessibilityNodeInfo n =
                            a11y.findByTextOnDisplay(hs.displayId, text);
                    if (n == null) {
                        o.put("ok", false);
                        o.put("error", "text not found on hidden display: " + text);
                        return o;
                    }
                    android.graphics.Rect r = new android.graphics.Rect();
                    n.getBoundsInScreen(r);
                    x = x2 = r.centerX(); y = y2 = r.centerY();
                    o.put("tapped_text", text);
                }
                boolean done = a11y != null && a11y.gestureDisplay(
                        hs.displayId, x, y, x2, y2, dur);
                String route = done ? "gesture-display" : "none";
                if (!done) {
                    String cmd = action.equals("tap")
                            ? "input -d " + hs.displayId + " tap "
                                    + (int) x + " " + (int) y
                            : "input -d " + hs.displayId + " swipe "
                                    + (int) x + " " + (int) y + " "
                                    + (int) x2 + " " + (int) y2 + " " + dur;
                    JSONObject r = shellElevated(cmd, 10000);
                    done = r.optBoolean("ok", false);
                    route = done ? "shell-input-display" : "none";
                    if (!done) o.put("error_detail",
                            r.optString("stderr", r.optString("error", "")));
                }
                hs.lastUsedAt = System.currentTimeMillis();
                o.put("ok", done); o.put("route", route);
                o.put("x", x); o.put("y", y);
                if (req.optBoolean("settle", false))
                    o.put("settle", HiddenDisplay.settle(hs,
                            req.optLong("quiet_ms", 200),
                            req.optLong("timeout_ms", 3000)));
                return o;
            }
            case "type": {
                HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                if (hs == null) throw new Exception("no hidden session slot " + slot);
                String text = req.optString("text", "");
                String esc = text.replace("%", "%%").replace(" ", "%s")
                        .replace("'", "");
                JSONObject r = shellElevated("input -d " + hs.displayId
                        + " text " + shQuote(esc), 15000);
                o.put("ok", r.optBoolean("ok", false));
                o.put("route", "shell-input-display");
                if (!r.optBoolean("ok", false))
                    o.put("error_detail", r.optString("stderr", ""));
                return o;
            }
            case "key": {
                HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                if (hs == null) throw new Exception("no hidden session slot " + slot);
                String key = req.optString("key", "back");
                int code = key.equals("home") ? 3 : key.equals("back") ? 4
                        : key.equals("enter") ? 66 : key.equals("tab") ? 61
                        : req.optInt("code", 4);
                JSONObject r = shellElevated("input -d " + hs.displayId
                        + " keyevent " + code, 10000);
                o.put("ok", r.optBoolean("ok", false));
                o.put("key", key); o.put("code", code);
                return o;
            }
            case "settle": {
                HiddenDisplay.Session hs = HiddenDisplay.get(slot);
                if (hs == null) throw new Exception("no hidden session slot " + slot);
                JSONObject st = HiddenDisplay.settle(hs,
                        req.optLong("quiet_ms", 200),
                        req.optLong("timeout_ms", 3000));
                settleCount++; settleLastMs = st.optLong("waited_ms");
                o.put("settle", st);
                return o;
            }
            case "plan": {
                // Batched hidden plan: steps run on-device in order,
                // settle between steps when asked, stop generation
                // honoured between every step.
                JSONArray steps = req.optJSONArray("steps");
                JSONArray results = new JSONArray();
                long gen = stopGen.get();
                boolean allOk = true;
                if (steps != null) for (int i = 0; i < steps.length(); i++) {
                    if (stopGen.get() != gen) { allOk = false;
                        JSONObject sr = new JSONObject();
                        sr.put("index", i); sr.put("ok", false);
                        sr.put("error", "stopped"); results.put(sr); break; }
                    JSONObject step = steps.optJSONObject(i);
                    if (step == null) continue;
                    if (!step.has("slot")) step.put("slot", slot);
                    JSONObject r;
                    try { r = hiddenControl(a11y, step); }
                    catch (Throwable t) {
                        r = new JSONObject();
                        r.put("ok", false); r.put("error", String.valueOf(t));
                    }
                    r.put("index", i);
                    results.put(r);
                    if (!r.optBoolean("ok", false)) {
                        allOk = false;
                        if (!step.optBoolean("continue_on_error", false)) break;
                    }
                }
                o.put("ok", allOk);
                o.put("results", results);
                return o;
            }
            default:
                o.put("ok", false);
                o.put("error", "unknown hidden action: " + action);
                return o;
        }
    }

    /** Main-display settle: quiet accessibility events + stable node
     *  hash. Hidden slot delegates to the frame signal. */
    private JSONObject settleControl(ReflexAccessibilityService a11y,
                                     JSONObject req) throws Exception {
        long quietMs = req.has("quiet_ms") ? req.optLong("quiet_ms", 200)
                : adaptiveSettle() ? settleQuietMs : 200;
        quietMs = Math.max(40, Math.min(1000, quietMs));
        long timeoutMs = req.optLong("timeout_ms", 3000);
        if (req.has("slot")) {
            HiddenDisplay.Session hs = HiddenDisplay.get(req.optInt("slot", 0));
            if (hs == null) throw new Exception("no hidden session");
            JSONObject st = HiddenDisplay.settle(hs, quietMs, timeoutMs);
            settleCount++; settleLastMs = st.optLong("waited_ms");
            st.put("display", "hidden");
            return st;
        }
        if (a11y == null) throw new Exception("accessibility not enabled");
        long t0 = System.currentTimeMillis();
        long deadline = t0 + Math.max(0, timeoutMs);
        long lastHash = Long.MIN_VALUE;
        long stableSince = t0;
        boolean settled = false;
        while (true) {
            long now = System.currentTimeMillis();
            long hash = screenHash(a11y.screenJson(), false);
            if (hash != lastHash) { lastHash = hash; stableSince = now; }
            long quietFor = Math.min(now - stableSince,
                    now - ReflexAccessibilityService.lastEventAt);
            if (quietFor >= quietMs) { settled = true; break; }
            if (now >= deadline) break;
            Thread.sleep(25);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true); o.put("settled", settled);
        o.put("display", "main");
        o.put("waited_ms", System.currentTimeMillis() - t0);
        o.put("quiet_ms", quietMs);
        o.put("adaptive_settle", adaptiveSettle());
        settleCount++; settleLastMs = o.optLong("waited_ms");
        if (adaptiveSettle()) {
            // Fast settles shrink the quiet window; timeouts grow it.
            if (settled && settleLastMs < quietMs * 2)
                settleQuietMs = Math.max(80, settleQuietMs - 20);
            else if (!settled)
                settleQuietMs = Math.min(400, settleQuietMs + 40);
            o.put("next_quiet_ms", settleQuietMs);
        }
        return o;
    }

    private JSONObject runShell(JSONObject req) throws Exception {
        String command = req.optString("command", "");
        boolean elevated = req.optBoolean("elevated", false);
        long timeoutMs = Math.max(1000, Math.min(120000, req.optLong("timeout_ms", 30000)));
        String workdir = req.optString("workdir", "/data/local/tmp");
        long t0 = System.currentTimeMillis();
        JSONObject o = new JSONObject();
        o.put("elevated", elevated);
        if (!toolShell()) {
            o.put("ok", false);
            o.put("error", "shell tool disabled in Muse Reflex (MCP Tools)");
            return o;
        }
        if (elevated && !toolElevated()) {
            o.put("ok", false);
            o.put("error", "elevated shell disabled in Muse Reflex (MCP Tools)");
            return o;
        }
        if (command.isEmpty()) { o.put("ok", false); o.put("error", "empty command"); return o; }
        // Shell blocklist: whole-command match, * = wildcard, one per line.
        for (String pat : prefStr("shell_blocklist", "").split("\n")) {
            pat = pat.trim();
            if (pat.isEmpty()) continue;
            String regex = "^" + java.util.regex.Pattern.quote(pat)
                    .replace("\\*", ".*") + "$";
            if (command.trim().matches(regex)) {
                o.put("ok", false);
                o.put("error", "command blocked by shell blocklist pattern: " + pat);
                return o;
            }
        }
        try {
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile(
                "input\\s+(?:-d\\s+0\\s+)?(?:tap|swipe)\\s+(\\d+)\\s+(\\d+)(?:\\s+(\\d+)\\s+(\\d+))?")
                .matcher(command);
            if (cm.find() && !command.contains("--display")
                    && !command.matches(".*input\\s+-d\\s+[1-9].*")) {
                float cx = cm.group(3) != null ? Float.parseFloat(cm.group(3))
                        : Float.parseFloat(cm.group(1));
                float cy = cm.group(4) != null ? Float.parseFloat(cm.group(4))
                        : Float.parseFloat(cm.group(2));
                ReflexAccessibilityService a11y2 =
                        ReflexAccessibilityService.instance;
                boolean tapOnly = cm.group(3) == null;
                CursorOverlay.show(this, cx, cy, tapOnly,
                        tapOnly && a11y2 != null && a11y2.isClickableAt(cx, cy));
            }
        } catch (Throwable ignored) {}
        int maxRunning = Math.max(1, Math.min(16, prefInt("shell_max_running", 4)));
        if (shellRunning.incrementAndGet() > maxRunning) {
            shellRunning.decrementAndGet();
            o.put("ok", false);
            o.put("error", "too many shell commands running (max " + maxRunning + ")");
            return o;
        }
        try {
            return runShellInner(req, command, elevated, timeoutMs, workdir, t0, o);
        } finally {
            shellRunning.decrementAndGet();
            synchronized (shellHistory) {
                shellHistory.add(command);
                int keep = Math.max(0, Math.min(200, prefInt("shell_keep_finished", 20)));
                while (shellHistory.size() > keep) shellHistory.remove(0);
            }
        }
    }

    private JSONObject runShellInner(JSONObject req, String command, boolean elevated,
            long timeoutMs, String workdir, long t0, JSONObject o) throws Exception {
        Process proc;
        try {
            if (elevated) {
                proc = shizukuProcess(command, workdir);
            } else {
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", command);
                java.io.File wd = new java.io.File(workdir);
                if (wd.isDirectory()) pb.directory(wd);
                pb.redirectErrorStream(false);
                proc = pb.start();
            }
        } catch (Throwable e) {
            o.put("ok", false); o.put("error", String.valueOf(e));
            o.put("shizuku", shizukuJson());
            return o;
        }
        StringBuilder outBuf = new StringBuilder(), errBuf = new StringBuilder();
        Thread tOut = drain(proc.getInputStream(), outBuf);
        Thread tErr = drain(proc.getErrorStream(), errBuf);
        // Do NOT use proc.waitFor(timeout)/isAlive(): ShizukuRemoteProcess
        // .exitValue() throws IllegalArgumentException("process hasn't
        // exited") instead of IllegalThreadStateException, which breaks
        // Process's default polling waitFor/isAlive. Poll exitValue
        // ourselves, treating any throw as "still running".
        int exitCode = -1;
        boolean finished = false;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            try {
                exitCode = proc.exitValue();
                finished = true;
                break;
            } catch (Throwable stillRunning) {
                if (System.currentTimeMillis() >= deadline) break;
                try { Thread.sleep(50); }
                catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        boolean timedOut = !finished;
        if (!finished) {
            try { proc.destroyForcibly(); } catch (Throwable ignored) {}
            // Give it a brief chance to actually die / flush output.
            long killDeadline = System.currentTimeMillis() + 1000;
            while (System.currentTimeMillis() < killDeadline) {
                try { exitCode = proc.exitValue(); finished = true; break; }
                catch (Throwable stillRunning) {
                    try { Thread.sleep(50); }
                    catch (InterruptedException ie) {
                        Thread.currentThread().interrupt(); break;
                    }
                }
            }
        }
        tOut.join(2000); tErr.join(2000);
        o.put("ok", finished && !timedOut);
        o.put("exit_code", finished ? exitCode : -1);
        o.put("timed_out", timedOut);
        o.put("stdout", outBuf.toString());
        o.put("stderr", errBuf.toString());
        o.put("ms", System.currentTimeMillis() - t0);
        return o;
    }

    private Thread drain(InputStream in, StringBuilder buf) {
        Thread t = new Thread(() -> {
            try {
                byte[] b = new byte[8192]; int r;
                while ((r = in.read(b)) >= 0) {
                    synchronized (buf) {
                        if (buf.length() < 200000)
                            buf.append(new String(b, 0, Math.min(r, 200000 - buf.length()),
                                    StandardCharsets.UTF_8));
                    }
                }
            } catch (Throwable ignored) {}
        });
        t.setDaemon(true); t.start();
        return t;
    }

    /** Elevated shell (uid 2000) via Shizuku: IShizukuService.newProcess
     *  reached by reflection (not public API in 13.1.5), wrapped in
     *  ShizukuRemoteProcess. Needs Shizuku running + permission granted to
     *  com.muse.reflex (MainActivity button / Shizuku app). */
    private Process shizukuProcess(String command, String workdir) throws Exception {
        if (!rikka.shizuku.Shizuku.pingBinder())
            throw new Exception("Shizuku binder not available (Shizuku not running?)");
        if (rikka.shizuku.Shizuku.checkSelfPermission()
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            throw new Exception("Shizuku permission not granted to com.muse.reflex"
                    + " (open Muse Reflex and tap 'Request Shizuku permission')");
        java.lang.reflect.Method require = rikka.shizuku.Shizuku.class
                .getDeclaredMethod("requireService");
        require.setAccessible(true);
        Object service = require.invoke(null);
        java.lang.reflect.Method newProcess = service.getClass()
                .getMethod("newProcess", String[].class, String[].class, String.class);
        Object remote = newProcess.invoke(service,
                new String[]{"/system/bin/sh", "-c", command}, null,
                workdir == null || workdir.isEmpty() ? "/data/local/tmp" : workdir);
        Class<?> remoteCls = Class.forName("moe.shizuku.server.IRemoteProcess");
        java.lang.reflect.Constructor<?> ctor = rikka.shizuku.ShizukuRemoteProcess.class
                .getDeclaredConstructor(remoteCls);
        ctor.setAccessible(true);
        return (Process) ctor.newInstance(remote);
    }
}
