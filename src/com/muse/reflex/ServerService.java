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
    static final String VERSION = "10.0";
    static volatile boolean running = false;
    static volatile ServerService instance = null;
    // Live panel state for the app UI toggles (updated on main thread).
    static volatile boolean studyPanelOn = false;
    static volatile boolean browserPanelOn = false;
    static volatile String browserLastUrl = "";
    static volatile String browserLastTitle = "";
    static volatile boolean browserPlayingUi = false;
    static volatile boolean thirdPanelOn = false;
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
    // Fast Mode (Freefall-style) feature toggles, shown in the app UI.
    boolean fastStreaming() { return prefBool(this, "fast_streaming", true); }
    boolean fastLines() { return prefBool(this, "fast_lines", true); }
    boolean fastInstant() { return prefBool(this, "fast_instant", true); }
    boolean fastCheckEnabled() { return prefBool(this, "fast_check", true); }
    boolean safetyGate() { return prefBool(this, "safety_gate", true); }
    boolean pauseOnTouch() { return prefBool(this, "pause_on_touch", true); }
    boolean dryRunDefault() { return prefBool(this, "dry_run_default", false); }
    boolean plannerMode() { return prefBool(this, "planner_mode", true); }
    boolean continuousSession() { return prefBool(this, "continuous_session", true); }
    boolean fastWaitEnabled() { return prefBool(this, "fast_wait", true); }

    // Live Fast Mode status, read by MainActivity for the visible
    // running/idle indicators (updated while the app is open).
    static final java.util.concurrent.atomic.AtomicInteger streamActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong streamFramesSent =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long streamLastFrameAt = 0;
    static volatile long streamStartedAt = 0;
    static final java.util.concurrent.atomic.AtomicInteger linesActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong linesExecuted =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long linesLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong instantCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long instantLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong checkCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long checkLastAt = 0;
    static final java.util.concurrent.atomic.AtomicLong riskyBlocked =
            new java.util.concurrent.atomic.AtomicLong();
    // Planner Mode: whole plan in, executed line-by-line as lines land.
    static final java.util.concurrent.atomic.AtomicInteger plannerActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong plannerSessions =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong plannerLines =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long plannerLastAt = 0;
    static volatile String plannerLastLine = "";
    // Continuous Session: one connection, frames + commands together.
    static final java.util.concurrent.atomic.AtomicInteger sessionActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong sessionTotal =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong sessionFrames =
            new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong sessionCommands =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long sessionStartedAt = 0;
    static volatile long sessionLastAt = 0;
    // Fast Wait: on-device readiness polling instead of fixed sleeps.
    static final java.util.concurrent.atomic.AtomicInteger fastWaitActive =
            new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong fastWaitCount =
            new java.util.concurrent.atomic.AtomicLong();
    static volatile long fastWaitLastAt = 0;
    static volatile long fastWaitLastMs = 0;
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
                    | (camera ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA : 0);
            startForeground(1, foregroundNotification, type);
            android.util.Log.i("ReflexCamera","foreground type camera="+camera);
        }catch(Throwable t){
            android.util.Log.e("ReflexCamera","foreground type failed camera="+camera,t);
            try{ startForeground(1, foregroundNotification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            }catch(Throwable ignored){}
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
        return START_STICKY;
    }

    @Override public void onDestroy() {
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
                        && (path.equals("/lines") || path.equals("/planner")
                            || path.equals("/session"))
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
            return "line-by-line commands are OFF (turn on in Muse Reflex > Fast Mode)";
        if (path.equals("/planner") && !plannerMode())
            return "planner mode is OFF (turn on in Muse Reflex > Fast Mode)";
        if (path.equals("/session") && !continuousSession())
            return "continuous session is OFF (turn on in Muse Reflex > Fast Mode)";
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
            if (!path.equals("/health")) showToolIndicator(method + " " + path);
            try {
                if (method.equals("GET") && path.equals("/health")) {
                    respondJson(out, 200, healthJson(a11y), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel")) {
                    respondJson(out, 200, showPanel(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel3")) {
                    respondJson(out, 200, showThirdPanel(parseBody(body)), keepAlive);
                } else if (path.equals("/browser_text") && (method.equals("GET") || method.equals("POST"))) {
                    respondJson(out, 200, browserPageText(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/camera")) {
                    respondJson(out, 200, cameraControl(parseBody(body)), keepAlive);
                } else if (method.equals("POST") && path.equals("/panel/close")) {
                    respondJson(out, 200, closePanel(), keepAlive);
                } else if (path.equals("/mcp")) {
                    handleMcpHttp(method, body, out, keepAlive);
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
                    long gen = stopAll();
                    JSONObject o = new JSONObject();
                    o.put("ok", true); o.put("stopped", true);
                    o.put("generation", gen); o.put("stopped_at", lastStopAt);
                    respondJson(out, 200, o, keepAlive);
                } else if (method.equals("POST") && path.equals("/instant")) {
                    if (!fastInstant()) {
                        respondJson(out, 403, err("instant commands are OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = parseBody(body);
                    respondJson(out, 200, instant(a11y, req), keepAlive);
                } else if (a11y == null) {
                    respondJson(out, 503, err("accessibility not enabled"), keepAlive);
                } else if (method.equals("GET") && path.equals("/screen")) {
                    respondJson(out, 200, applyPrivacy(a11y.screenJson()), keepAlive);
                } else if (method.equals("GET") && path.equals("/screenshot")) {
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
                    respond(out, 200, "image/jpeg", a11y.screenshotJpeg(
                            intParam(q, "w", 1000, 50, 4000),
                            intParam(q, "q", 70, 10, 95),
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
                } else if (path.equals("/wait") && (method.equals("GET") || method.equals("POST"))) {
                    if (!fastWaitEnabled()) {
                        respondJson(out, 403, err("fast wait is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = method.equals("POST") ? parseBody(body) : null;
                    respondJson(out, 200,
                            applyPrivacy(fastWait(a11y, parseQuery(fullPath), req)),
                            keepAlive);
                } else if (path.equals("/wait_text") && (method.equals("GET") || method.equals("POST"))) {
                    if (!fastWaitEnabled()) {
                        respondJson(out, 403, err("fast wait is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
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
                } else if (path.equals("/check")
                        && (method.equals("GET") || method.equals("POST"))) {
                    if (!fastCheckEnabled()) {
                        respondJson(out, 403, err("fast check is OFF"
                                + " (turn on in Muse Reflex > Fast Mode)"), keepAlive);
                        return keepAlive;
                    }
                    JSONObject req = method.equals("POST") ? parseBody(body) : null;
                    respondJson(out, 200,
                            applyPrivacy(fastCheck(a11y, parseQuery(fullPath), req)),
                            keepAlive);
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
                        && (path.equals("/lines") || path.equals("/planner")
                            || path.equals("/session"))) {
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
    private int indicatorGen = 0;
    private void showToolIndicator(String label) {
        if (!prefBool(this, "tool_indicator", true)) return;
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
                android.view.WindowManager wm = (android.view.WindowManager)
                        getSystemService(WINDOW_SERVICE);
                android.widget.LinearLayout tv = new android.widget.LinearLayout(this);
                tv.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                tv.setGravity(android.view.Gravity.CENTER);
                android.graphics.drawable.GradientDrawable bg =
                        new android.graphics.drawable.GradientDrawable();
                bg.setColor(0xCC1C1F26);
                bg.setCornerRadius(999f);
                tv.setBackground(bg);
                tv.setClipToOutline(true);
                tv.setPadding(12, 4, 16, 4);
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
                tv.addView(txt);
                android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                        | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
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
                        .postDelayed(() -> {
                            if (gen != indicatorGen) return;
                            try {
                                tv.animate().alpha(0f).translationY(-40f)
                                        .setDuration(250)
                                        .withEndAction(() -> {
                                            try { wm.removeView(tv); }
                                            catch (Throwable ignored) {}
                                            if (indicatorView == tv) indicatorView = null;
                                        }).start();
                            } catch (Throwable ignored) {}
                        }, secs * 1000L);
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
                                            java.util.concurrent.CountDownLatch l = browserTextLatch;
                                            if(l!=null) l.countDown();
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
    private final StringBuilder browserTextBuf = new StringBuilder();
    void handleBrowserTextChunk(String t){
        try{
            int c1=t.indexOf(':'); if(c1<0) return;
            String head=t.substring(3,c1); String data=t.substring(c1+1);
            synchronized(browserTextBuf){
                if(head.equals("END")){
                    String payload=browserTextBuf.toString();
                    browserTextBuf.setLength(0);
                    JSONObject o=new JSONObject();
                    int nl=payload.indexOf('\n');
                    String wordsPart=nl>=0?payload.substring(0,nl):"";
                    o.put("type","page_text");
                    o.put("url",browserLastUrl);
                    o.put("title",browserLastTitle);
                    org.json.JSONArray wa=new org.json.JSONArray();
                    for(String w: wordsPart.split(" ")) if(!w.isEmpty()) wa.put(w);
                    o.put("words",wa);
                    o.put("text",nl>=0?payload.substring(nl+1):payload);
                    browserTextLast=o;
                    java.util.concurrent.CountDownLatch l=browserTextLatch;
                    if(l!=null) l.countDown();
                } else {
                    browserTextBuf.append(java.net.URLDecoder.decode(data,"UTF-8"));
                }
            }
        }catch(Throwable e){ android.util.Log.e("ReflexBrowserText","chunk",e); }
    }
    JSONObject browserPageText(JSONObject req) throws Exception {
        JSONObject o = new JSONObject();
        if(browserSession==null){ o.put("ok",false); o.put("error","browser panel not open"); return o; }
        long t0 = System.currentTimeMillis();
        browserTextLast = null;
        synchronized(browserTextBuf){ browserTextBuf.setLength(0); }
        browserTextLatch = new java.util.concurrent.CountDownLatch(1);
        String sel = req==null?"":req.optString("selector","");
        String js = "javascript:(function(){try{"
          + "var ws=[].slice.call(document.querySelectorAll('#words .word,.word')).map(function(e){return e.textContent.trim()}).filter(Boolean).join(' ');"
          + "var sel=" + JSONObject.quote(sel) + ";"
          + "var st=sel?[].slice.call(document.querySelectorAll(sel)).map(function(e){return (e.innerText||e.textContent||'').trim()}).filter(Boolean).join(' | '):'';"
          + "var payload=ws+'\\n'+(st?st+'\\n':'')+(document.body?document.body.innerText.slice(0,40000):'');"
          + "var i=0;function step(){if(i>=payload.length){document.title='RTXEND:';return;}"
          + "var chunk=payload.slice(i,i+1200);i+=1200;"
          + "document.title='RTX'+i+':'+encodeURIComponent(chunk);setTimeout(step,30);}"
          + "step();}catch(e){document.title='RTXEND:';}})()";
        final String uri = js;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{ browserSession.loadUri(uri); }catch(Throwable t){ android.util.Log.e("ReflexBrowserText","js",t); }
        });
        boolean got = browserTextLatch.await(8, java.util.concurrent.TimeUnit.SECONDS);
        if(!got || browserTextLast==null){ o.put("ok",false); o.put("error","page text timeout"); return o; }
        o = browserTextLast;
        o.put("ok", true);
        o.put("elapsed_ms", System.currentTimeMillis()-t0);
        return o;
    }
    private android.widget.TextView browserUrlBar = null;
    private android.view.WindowManager.LayoutParams browserLp = null;
    private org.mozilla.geckoview.MediaSession browserMedia = null;
    private volatile boolean browserPlaying = false;
    private volatile boolean browserResizing = false;
    private volatile boolean browserWasPlaying = false;
    private volatile long browserGuardUntil = 0;
    private int browserRootW = 0, browserRootH = 0;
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
                    } else {
                        JSONObject req = new JSONObject();
                        req.put("text", "Study Panel\n\nএখানে question / PDF / ছবি দেখানো হবে।");
                        showPanel(req);
                    }
                } else {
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
    private void hideBrowserPanel(){
        browserPanelOn = false;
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
    private int panelCloseBg(){ return isDarkMode()?0xFF2C2C2E:0xFFFFFFFF; }
    private int panelCloseStroke(){ return isDarkMode()?0xFF636366:0xFF9AA0A6; }
    private void themeViewTree(android.view.View v){
        if(v==null) return;
        try{
            if(v instanceof android.widget.TextView){
                android.widget.TextView tv=(android.widget.TextView)v;
                String t=String.valueOf(tv.getText());
                if(t.equals("\u2715")){
                    tv.setTextColor(panelFg());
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
            if(v instanceof android.view.ViewGroup){
                android.view.ViewGroup g=(android.view.ViewGroup)v;
                for(int i=0;i<g.getChildCount();i++) themeViewTree(g.getChildAt(i));
            }
        }catch(Throwable ignored){}
    }
    private void applyPanelTheme(){
        try{
            android.view.View[] roots={panelView,thirdView,cameraView};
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
                    .javaScriptEnabled(true).consoleOutput(true).debugLogging(true)
                    .loginAutofillEnabled(true)
                    .preferredColorScheme(org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM).build();
            browserRuntime=org.mozilla.geckoview.GeckoRuntime.create(this, rs);
            installBrowserTextExtension();
        }
    }
    private org.mozilla.geckoview.GeckoSession newPanelGeckoSession(){
        ensureBrowserRuntime();
        org.mozilla.geckoview.GeckoSession sess=new org.mozilla.geckoview.GeckoSession();
        sess.open(browserRuntime); sess.setActive(true);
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
    }
    /** Content inset like the browser panel (6dp inside the 28dp rounded
     *  root): Gecko/Video surfaces ignore clipToOutline, so filling the
     *  root pokes square corners outside the curve (the user 2026-12-19). */
    private android.widget.FrameLayout.LayoutParams panelContentLp(){
        android.widget.FrameLayout.LayoutParams lp=
            new android.widget.FrameLayout.LayoutParams(-1,-1);
        int inset=(int)(6*getResources().getDisplayMetrics().density);
        lp.setMargins(inset,inset,inset,inset);
        return lp;
    }
    private org.mozilla.geckoview.GeckoView makePanelGecko(
            org.mozilla.geckoview.GeckoSession sess){
        org.mozilla.geckoview.GeckoView v=new org.mozilla.geckoview.GeckoView(this);
        applyRoundedClip(v,24f);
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
            int gsz=(int)(84*dm.density);
            android.widget.FrameLayout.LayoutParams glp =
                new android.widget.FrameLayout.LayoutParams(gsz,gsz);
            glp.gravity = (dirY<0?android.view.Gravity.TOP:android.view.Gravity.BOTTOM)
                    | (dirX<0?android.view.Gravity.START:android.view.Gravity.END);
            root.addView(grip, glp);
            grip.setOnTouchListener(new android.view.View.OnTouchListener(){
                float sx,sy; int ox,oy,ow,oh;
                public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                    int act=e.getActionMasked();
                    if(act==android.view.MotionEvent.ACTION_DOWN){
                        sx=e.getRawX(); sy=e.getRawY();
                        ox=lp.x; oy=lp.y; ow=lp.width; oh=lp.height;
                        android.util.Log.i("ReflexResize","corner down "+dirX+","+dirY+" "+ow+"x"+oh+" at "+ox+","+oy);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_MOVE){
                        int dx=(int)(e.getRawX()-sx), dy=(int)(e.getRawY()-sy);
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
        // Edge grips: hold any of the four edges to resize too.
        final int[][] edges = {{0,1},{-1,0},{1,0}}; // top edge = drag pill
        for(final int[] ed : edges){
            final int dirX=ed[0], dirY=ed[1];
            android.view.View grip = new android.view.View(this);
            grip.setElevation(20f);
            int gsz=(int)(72*dm.density);
            android.widget.FrameLayout.LayoutParams glp =
                new android.widget.FrameLayout.LayoutParams(
                    dirX==0 ? (int)(160*dm.density) : gsz,
                    dirY==0 ? (int)(160*dm.density) : gsz);
            glp.gravity = dirY<0 ? android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL
                    : dirY>0 ? android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL
                    : dirX<0 ? android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL
                    : android.view.Gravity.END|android.view.Gravity.CENTER_VERTICAL;
            root.addView(grip, glp);
            grip.setOnTouchListener(new android.view.View.OnTouchListener(){
                float sx,sy; int ox,oy,ow,oh;
                public boolean onTouch(android.view.View v, android.view.MotionEvent e){
                    int act=e.getActionMasked();
                    if(act==android.view.MotionEvent.ACTION_DOWN){
                        sx=e.getRawX(); sy=e.getRawY();
                        ox=lp.x; oy=lp.y; ow=lp.width; oh=lp.height;
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_MOVE){
                        int dx=(int)(e.getRawX()-sx), dy=(int)(e.getRawY()-sy);
                        int nw=dirX==0?ow:Math.max(320, ow+dirX*dx);
                        int nh=dirY==0?oh:Math.max(320, oh+dirY*dy);
                        if(square){
                            int delta=dirX!=0?dirX*dx:dirY*dy;
                            int side=Math.max(280, ow+delta); nw=side; nh=side;
                        }
                        lp.x = dirX<0 ? ox+(ow-nw) : dirX==0&&square ? ox+(ow-nw)/2 : ox;
                        lp.y = dirY<0 ? Math.max(0,oy+(oh-nh)) : dirY==0&&square ? Math.max(0,oy+(oh-nh)/2) : oy;
                        lp.width=nw; lp.height=nh;
                        try{ wm.updateViewLayout(root,lp); }catch(Throwable ignored){}
                        if(onResize!=null) root.post(onResize);
                        return true;
                    } return true;
                }});
        }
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
            int gsz=(int)(84*dm.density);
            android.widget.FrameLayout.LayoutParams glp =
                new android.widget.FrameLayout.LayoutParams(gsz,gsz);
            glp.gravity = (dirY<0?android.view.Gravity.TOP:android.view.Gravity.BOTTOM)
                    | (dirX<0?android.view.Gravity.START:android.view.Gravity.END);
            root.addView(grip, glp);
            grip.setOnTouchListener(new android.view.View.OnTouchListener(){
                float sx,sy; int ox,oy,ow,oh,nw,nh;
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
                        sx=e.getRawX(); sy=e.getRawY();
                        ox=lp.x; oy=lp.y; ow=lp.width; oh=lp.height; nw=ow; nh=oh;
                        browserResizing=true; browserWasPlaying=browserPlaying;
                        browserGuardUntil=System.currentTimeMillis()+8000;
                        try{ if(browserSession!=null) browserSession.setActive(true); }catch(Throwable ignored){}
                        android.util.Log.i("ReflexBrowser","resize start corner "
                                +dirX+","+dirY+" "+ow+"x"+oh+" playing="+browserPlaying);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_MOVE){
                        int dx=(int)(e.getRawX()-sx), dy=(int)(e.getRawY()-sy);
                        nw=Math.max(320,Math.min(dm.widthPixels, ow+dirX*dx));
                        nh=Math.max(320,Math.min(dm.heightPixels, oh+dirY*dy));
                        applyScale(dirX<0?ow-nw:0, dirY<0?oh-nh:0);
                        return true;
                    } else if(act==android.view.MotionEvent.ACTION_UP
                            ||act==android.view.MotionEvent.ACTION_CANCEL){
                        lp.x = dirX<0 ? ox+(ow-nw) : ox;
                        lp.y = dirY<0 ? Math.max(0, oy+(oh-nh)) : oy;
                        lp.width=nw; lp.height=nh;
                        applyScale(0,0);
                        try{ wm.updateViewLayout(wrap,lp); }catch(Throwable ignored){}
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
                    cx.setText("\u2715"); cx.setTextSize(13); cx.setTextColor(panelFg()); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(30f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f); cx.setBackground(cbg);
                    int csz=(int)(30*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(34*dm.density); clp.rightMargin=(int)(34*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> hideCameraPanel());
                    addGlowBorder(root, 9999f, true);
                    cameraView = root; cameraLp = lp;
                    wm.addView(root, lp);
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
        try{ if(thirdVideo!=null) thirdVideo.pause(); }catch(Throwable ignored){}
        try{ if(thirdView!=null) thirdView.setVisibility(android.view.View.GONE); }catch(Throwable ignored){}
    }
    void setThirdPanelOn(boolean on){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try{
                if(on){
                    if(thirdView!=null){
                        thirdView.setVisibility(android.view.View.VISIBLE);
                        thirdPanelOn = true;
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
                    android.widget.FrameLayout root = new android.widget.FrameLayout(this);
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(panelBg()); bg.setCornerRadius(cornerR);
                    bg.setStroke(Math.max(2,(int)(1.5f*dm.density)), 0xFFD8DCE6);
                    root.setBackground(bg);
                    root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                        }});
                    root.setClipToOutline(true);
                    android.widget.ScrollView sv = new android.widget.ScrollView(this);
                    thirdScroll = sv;
                    applyRoundedClip(sv,24f);
                    thirdText = new android.widget.TextView(this);
                    thirdText.setTextColor(panelFg()); thirdText.setTextSize(15);
                    int pad = (int)(18*dm.density);
                    thirdText.setPadding(pad,pad,pad,pad*2);
                    sv.addView(thirdText);
                    root.addView(sv, panelContentLp());
                    thirdImage = new android.widget.ImageView(this);
                    thirdImage.setScaleType(android.widget.ImageView.ScaleType.MATRIX);
                    applyRoundedClip(thirdImage,24f);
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
                    applyRoundedClip(thirdVideo,24f);
                    thirdVideo.setVisibility(android.view.View.GONE);
                    root.addView(thirdVideo, panelContentLp());
                    thirdGeckoSession = newPanelGeckoSession();
                    thirdGecko = makePanelGecko(thirdGeckoSession);
                    root.addView(thirdGecko, panelContentLp());
                    final android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            (int)(dm.widthPixels*0.30), (int)(dm.heightPixels*0.80),
                            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                            android.graphics.PixelFormat.TRANSLUCENT);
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
                    cx.setText("\u2715"); cx.setTextSize(13); cx.setTextColor(panelFg()); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(30f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg =
                            new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f);
                    cx.setBackground(cbg);
                    int csz=(int)(30*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> hideThirdPanel());
                    thirdNav=addPanelNav(root, () -> thirdGeckoSession, thirdGecko);
                    addGlowBorder(root, cornerR, false);
                    thirdView = root; thirdLp = lp;
                    wm.addView(root, lp);
                }
                thirdView.setVisibility(android.view.View.VISIBLE);
                thirdPanelOn = true;
                if(!url.isEmpty()){
                    if(thirdScroll!=null) thirdScroll.setVisibility(android.view.View.GONE);
                    thirdText.setText("");
                    thirdImage.setVisibility(android.view.View.GONE);
                    try{ thirdVideo.stopPlayback(); }catch(Throwable ignored){}
                    thirdVideo.setVisibility(android.view.View.GONE);
                    if(thirdGecko==null){ thirdGeckoSession=newPanelGeckoSession();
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
    private boolean isBrowserChromeTouch(android.view.MotionEvent e,
            android.util.DisplayMetrics dm){
        try{
            if(browserView==null) return false;
            float x=e.getX(), y=e.getY();
            int w=browserView.getWidth(), h=browserView.getHeight();
            if(w<=0||h<=0) return false;
            float g=92*dm.density; // corner grip zone (84dp grip + slack)
            boolean corner=(x<g||x>w-g)&&(y<g||y>h-g);
            boolean top=y<50*dm.density;
            boolean nav=y>h-72*dm.density && Math.abs(x-w/2f)<80*dm.density;
            return corner||top||nav;
        }catch(Throwable ignored){ return false; }
    }
    private void showBrowserPanel(final String url, final boolean sound, final int yOff){
        try{
            android.view.WindowManager wm=(android.view.WindowManager)getSystemService(WINDOW_SERVICE);
            if(browserView==null){
                ensureBrowserRuntime();
                android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
                final float cornerR=28*dm.density;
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
                            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN)
                                showNavTemporarily(browserNav);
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
                                // consume or toggle focus, or resize drags
                                // die as a re-dispatched tap (the user 2026-12-19).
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
                                        postDelayed(() -> {
                                            try{
                                                android.view.inputmethod.InputMethodManager imm=
                                                    (android.view.inputmethod.InputMethodManager)
                                                    getSystemService(INPUT_METHOD_SERVICE);
                                                if(imm!=null && browserGecko!=null)
                                                    imm.showSoftInput(browserGecko,
                                                        android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                                            }catch(Throwable ignored){}
                                        }, 350);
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
                android.widget.FrameLayout root=new android.widget.FrameLayout(this);
                android.graphics.drawable.GradientDrawable bbg=
                    new android.graphics.drawable.GradientDrawable();
                bbg.setColor(panelBg()); bbg.setCornerRadius(cornerR);
                bbg.setStroke(Math.max(2,(int)(1.5f*dm.density)), 0xFFD8DCE6);
                root.setBackground(bbg);
                root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                    public void getOutline(android.view.View v,android.graphics.Outline o){
                        o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                    }});
                root.setClipToOutline(true);
                browserRootW=(int)(dm.widthPixels*0.56);
                browserRootH=(int)(dm.heightPixels*0.94);
                android.widget.FrameLayout.LayoutParams rootLp=
                    new android.widget.FrameLayout.LayoutParams(browserRootW,browserRootH);
                rootLp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;
                wrap.addView(root,rootLp);
                root.setPivotX(0f); root.setPivotY(0f);
                android.widget.LinearLayout content=new android.widget.LinearLayout(this);
                content.setOrientation(android.widget.LinearLayout.VERTICAL);
                // inset content so white rounded frame is visible around Gecko surface
                int inset=(int)(6*dm.density);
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
                final float geckoR=24*dm.density;
                browserGecko.setOutlineProvider(new android.view.ViewOutlineProvider(){
                    public void getOutline(android.view.View v,android.graphics.Outline o){
                        o.setRoundRect(0,0,v.getWidth(),v.getHeight(),geckoR);
                    }});
                browserGecko.setClipToOutline(true);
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
                cx.setText("\u2715"); cx.setTextSize(13); cx.setTextColor(panelFg()); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(30f);
                cx.setGravity(android.view.Gravity.CENTER);
                android.graphics.drawable.GradientDrawable cbg=
                    new android.graphics.drawable.GradientDrawable();
                cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f);
                cx.setBackground(cbg);
                int csz=(int)(30*dm.density);
                android.widget.FrameLayout.LayoutParams clp=new android.widget.FrameLayout.LayoutParams(csz,csz);
                clp.gravity=android.view.Gravity.TOP|android.view.Gravity.END;
                clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                root.addView(cx,clp);
                cx.setOnClickListener(v->hideBrowserPanel());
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
                wm.addView(wrap,lp);
            }
            // stable position on the right
            try{
                android.util.DisplayMetrics dm2=getResources().getDisplayMetrics();
                if(browserLp!=null){
                    browserLp.x=Math.max(0,dm2.widthPixels-browserLp.width-12);
                    if(browserLp.y<0) browserLp.y=120;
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
        }catch(Throwable t){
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
                    android.widget.FrameLayout root = new android.widget.FrameLayout(this);
                    final float cornerR = 28*getResources().getDisplayMetrics().density;
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(panelBg()); bg.setCornerRadius(cornerR);
                    bg.setStroke(Math.max(2,(int)(1.5f*getResources().getDisplayMetrics().density)), 0xFFD8DCE6);
                    root.setBackground(bg);
                    root.setOutlineProvider(new android.view.ViewOutlineProvider(){
                        public void getOutline(android.view.View v, android.graphics.Outline o){
                            o.setRoundRect(0,0,v.getWidth(),v.getHeight(),cornerR);
                        }});
                    root.setClipToOutline(true);
                    android.widget.ScrollView sv = new android.widget.ScrollView(this);
                    panelScroll = sv;
                    applyRoundedClip(sv,24f);
                    panelText = new android.widget.TextView(this);
                    panelText.setTextColor(panelFg());
                    panelText.setTextSize(15);
                    int pad = (int)(18*getResources().getDisplayMetrics().density);
                    panelText.setPadding(pad,pad,pad,pad*2);
                    sv.addView(panelText);
                    root.addView(sv, panelContentLp());
                    panelImage = new android.widget.ImageView(this);
                    panelImage.setScaleType(android.widget.ImageView.ScaleType.MATRIX);
                    applyRoundedClip(panelImage,24f);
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
                    applyRoundedClip(panelVideo,24f);
                    try{ panelVideo.setAudioFocusRequest(android.media.AudioManager.AUDIOFOCUS_NONE); }catch(Throwable ignored){}
                    panelVideo.setOnClickListener(v -> showPanelControls());
                    panelVideo.setVisibility(android.view.View.GONE);
                    root.addView(panelVideo, panelContentLp());
                    panelGeckoSession = newPanelGeckoSession();
                    panelGecko = makePanelGecko(panelGeckoSession);
                    root.addView(panelGecko, panelContentLp());
                    android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                    final android.view.WindowManager.LayoutParams lp =
                        new android.view.WindowManager.LayoutParams(
                            (int)(dm.widthPixels*0.34), (int)(dm.heightPixels*0.92),
                            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                            android.graphics.PixelFormat.TRANSLUCENT);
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
                    cx.setText("✕"); cx.setTextSize(13); cx.setTextColor(panelFg()); cx.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); cx.setElevation(30f);
                    cx.setGravity(android.view.Gravity.CENTER);
                    android.graphics.drawable.GradientDrawable cbg =
                            new android.graphics.drawable.GradientDrawable();
                    cbg.setColor(panelCloseBg()); cbg.setStroke(Math.max(2,(int)(1.5f*dm.density)),panelCloseStroke()); cbg.setCornerRadius(999f);
                    cx.setBackground(cbg);
                    int csz=(int)(30*dm.density);
                    android.widget.FrameLayout.LayoutParams clp =
                        new android.widget.FrameLayout.LayoutParams(csz,csz);
                    clp.gravity = android.view.Gravity.TOP|android.view.Gravity.END;
                    clp.topMargin=(int)(8*dm.density); clp.rightMargin=(int)(8*dm.density);
                    root.addView(cx, clp);
                    cx.setOnClickListener(v -> {
                        try { wm.removeView(root); } catch (Throwable ignored) {}
                        studyPanelOn=false;
                        panelKeepPlaying=false; panelHandler.removeCallbacks(panelKeepPlayingTick); panelView=null; panelText=null; panelImage=null; panelVideo=null; panelWeb=null; panelGecko=null; try{if(panelGeckoSession!=null)panelGeckoSession.close();}catch(Throwable ignored){} panelGeckoSession=null;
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
                    panelView = root; panelLp = lp;
                    wm.addView(root, lp);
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
                        if(panelGecko==null){ panelGeckoSession=newPanelGeckoSession();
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
                hideCameraPanel();
                studyPanelOn = false;
                if (panelView != null) {
                    ((android.view.WindowManager)getSystemService(WINDOW_SERVICE))
                        .removeView(panelView);
                    panelView = null; panelText = null; panelScroll = null; panelImage = null;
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

    private JSONObject healthJson(ReflexAccessibilityService a11y) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true); o.put("version", VERSION);
        o.put("stream", "/stream"); o.put("lines", "/lines");
        o.put("instant", "/instant"); o.put("check", "/check");
        o.put("planner", "/planner"); o.put("session", "/session");
        o.put("wait", "/wait");
        o.put("stop", "/stop");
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
        fast.put("check", fastCheckEnabled());
        fast.put("check_count", checkCount.get());
        fast.put("safety_gate", safetyGate());
        fast.put("risky_blocked", riskyBlocked.get());
        fast.put("pause_on_touch", pauseOnTouch());
        fast.put("dry_run_default", dryRunDefault());
        fast.put("planner_mode", plannerMode());
        fast.put("planner_active", plannerActive.get());
        fast.put("planner_sessions", plannerSessions.get());
        fast.put("planner_lines", plannerLines.get());
        fast.put("planner_last_line", plannerLastLine);
        fast.put("planner_last_at", plannerLastAt);
        fast.put("continuous_session", continuousSession());
        fast.put("session_active", sessionActive.get());
        fast.put("session_total", sessionTotal.get());
        fast.put("session_frames", sessionFrames.get());
        fast.put("session_commands", sessionCommands.get());
        fast.put("session_started_at", sessionStartedAt);
        fast.put("session_last_at", sessionLastAt);
        fast.put("fast_wait", fastWaitEnabled());
        fast.put("fast_wait_active", fastWaitActive.get());
        fast.put("fast_wait_count", fastWaitCount.get());
        fast.put("fast_wait_last_ms", fastWaitLastMs);
        fast.put("fast_wait_last_at", fastWaitLastAt);
        fast.put("early_start", false);
        fast.put("early_start_reason",
                "voice partial transcript is not available to Reflex; "
                + "voice goes through the Muse app");
        fast.put("last_stop_at", lastStopAt);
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

    private JSONArray mcpTools() throws Exception {
        JSONArray tools = new JSONArray();
        tools.put(toolDef("health",
                "Server/accessibility/Shizuku status, version, tool toggles, privacy mode",
                schema(null)));
        tools.put(toolDef("screen_text",
                "Accessibility text nodes with bounds (fast, text-first reading)",
                schema(null)));
        tools.put(toolDef("screenshot",
                "JPEG screenshot as image content. Optional w/q and crop x1/y1/x2/y2 "
                        + "in device coordinates. Blocked when Privacy Mode is on.",
                schema(null, "w", "integer", "max width (default 1000)",
                        "q", "integer", "JPEG quality (default 70)",
                        "x1", "integer", "crop left", "y1", "integer", "crop top",
                        "x2", "integer", "crop right", "y2", "integer", "crop bottom")));
        tools.put(toolDef("ocr",
                "On-device OCR of the screen with block/line/word bounds",
                schema(null)));
        tools.put(toolDef("watch",
                "Long-poll until screen text changes or timeout; returns nodes",
                schema(null, "timeout_ms", "integer", "default 10000, max 120000",
                        "interval_ms", "integer", "poll interval, default 200")));
        tools.put(toolDef("plan",
                "Batch of steps executed locally: open_app{package}, tap_text{text}, "
                        + "tap_xy{x,y}, long_press_xy, swipe{x1,y1,x2,y2}, type_text{text}, "
                        + "key{action}, wait_text{text}, wait_ms{ms}, assert_text{text}. "
                        + "Each step may set timeout_ms, continue_on_error, fast (tests only).",
                schema(new String[]{"steps"}, "steps", "array", "array of step objects")));
        tools.put(toolDef("tap_text",
                "Wait for UI text and tap it (or tap x,y / bounds centre)",
                schema(null, "text", "string", "text to find and tap",
                        "x", "integer", "tap x instead", "y", "integer", "tap y instead",
                        "timeout_ms", "integer", "wait timeout, default 5000",
                        "long_press", "boolean", "long-press instead of tap")));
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

    private JSONObject mcpCall(String name, JSONObject args) throws Exception {
        if (args == null) args = new JSONObject();
        ReflexAccessibilityService a11y = ReflexAccessibilityService.instance;
        boolean needsA11y = !(name.equals("health") || name.equals("shell")
                || name.equals("clipboard_get") || name.equals("clipboard_set")
                || name.equals("files_list") || name.equals("file_read")
                || name.equals("file_write") || name.equals("file_delete"));
        if (needsA11y && a11y == null)
            return mcpTextResult(err("accessibility not enabled"));
        switch (name) {
            case "health":
                return mcpTextResult(healthJson(a11y));
            case "screen_text":
                return mcpTextResult(applyPrivacy(a11y.screenJson()));
            case "screenshot": {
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
                return mcpTextResult(applyPrivacy(watch(a11y, q)));
            }
            case "plan":
                return mcpTextResult(runPlan(a11y, args.optJSONArray("steps")));
            case "tap_text":
                return mcpTextResult(applyPrivacy(tapNode(a11y, args)));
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
                return mcpTextResult(runPlan(a11y, steps));
            }
            case "key": {
                String action = args.optString("action", args.optString("key", ""));
                JSONObject o = new JSONObject();
                o.put("ok", globalAction(a11y, action)); o.put("action", action);
                return mcpTextResult(o);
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
        long gen = stopGen.incrementAndGet();
        lastStopAt = System.currentTimeMillis();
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

    /** Fast local decision check: no screenshot, node tree only.
     *  Params (query or JSON): text, since_hash, expect_package.
     *  done = every supplied condition holds. */
    private JSONObject fastCheck(ReflexAccessibilityService a11y,
                                 Map<String, String> q, JSONObject req)
            throws Exception {
        long t0 = System.currentTimeMillis();
        String text = req != null && req.has("text")
                ? req.optString("text", "") : q.getOrDefault("text", "");
        String sinceHash = req != null && req.has("since_hash")
                ? req.optString("since_hash", "") : q.getOrDefault("since_hash", "");
        String expectPkg = req != null && req.has("expect_package")
                ? req.optString("expect_package", "")
                : q.getOrDefault("expect_package", "");
        JSONObject snap = a11y.screenJson();
        long hash = screenHash(snap, false);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("package", snap.optString("package", a11y.foregroundPackage));
        o.put("screen_hash", Long.toHexString(hash));
        JSONArray nodes = snap.optJSONArray("nodes");
        o.put("node_count", nodes == null ? 0 : nodes.length());
        boolean done = true;
        if (!text.isEmpty()) {
            boolean present = false;
            String needle = text.toLowerCase();
            if (nodes != null) for (int i = 0; i < nodes.length(); i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n != null && (n.optString("text", "").toLowerCase().contains(needle)
                        || n.optString("contentDescription", "")
                                .toLowerCase().contains(needle))) {
                    present = true; break;
                }
            }
            o.put("text", text); o.put("text_present", present);
            done = done && present;
        }
        if (!sinceHash.isEmpty()) {
            boolean changed = !Long.toHexString(hash).equalsIgnoreCase(sinceHash.trim());
            o.put("changed", changed);
            done = done && changed;
        }
        if (!expectPkg.isEmpty()) {
            boolean match = expectPkg.equals(o.optString("package"));
            o.put("expect_package", expectPkg);
            o.put("package_match", match);
            done = done && match;
        }
        o.put("done", done);
        long touch = ReflexAccessibilityService.lastUserTouchAt;
        o.put("last_user_touch_at", touch);
        o.put("ms_since_user_touch",
                touch == 0 ? -1 : System.currentTimeMillis() - touch);
        o.put("ms", System.currentTimeMillis() - t0);
        checkCount.incrementAndGet();
        checkLastAt = System.currentTimeMillis();
        return o;
    }

    /** Fast Wait: poll readiness on-device (text present / screen
     *  changed since a hash / package match) every poll_ms until done
     *  or timeout, so the planner never sleeps a fixed guess. Same
     *  conditions as /check. Returns waited_ms and poll count. */
    private JSONObject fastWait(ReflexAccessibilityService a11y,
                                Map<String, String> q, JSONObject req)
            throws Exception {
        String text = req != null && req.has("text")
                ? req.optString("text", "") : q.getOrDefault("text", "");
        String sinceHash = req != null && req.has("since_hash")
                ? req.optString("since_hash", "") : q.getOrDefault("since_hash", "");
        String expectPkg = req != null && req.has("expect_package")
                ? req.optString("expect_package", "")
                : q.getOrDefault("expect_package", "");
        long timeoutMs = req != null && req.has("timeout_ms")
                ? req.optLong("timeout_ms", 5000)
                : intParam(q, "timeout_ms", 5000, 0, 60000);
        timeoutMs = Math.max(0, Math.min(60000, timeoutMs));
        long pollMs = req != null && req.has("poll_ms")
                ? req.optLong("poll_ms", 100)
                : intParam(q, "poll_ms", 100, 30, 2000);
        pollMs = Math.max(30, Math.min(2000, pollMs));
        long genAtStart = stopGen.get();
        long t0 = System.currentTimeMillis();
        long deadline = t0 + timeoutMs;
        int polls = 0;
        JSONObject last = null;
        boolean done = false, stopped = false;
        fastWaitActive.incrementAndGet();
        try {
            while (true) {
                polls++;
                JSONObject snap = a11y.screenJson();
                long hash = screenHash(snap, false);
                last = new JSONObject();
                last.put("package", snap.optString("package", a11y.foregroundPackage));
                last.put("screen_hash", Long.toHexString(hash));
                done = true;
                if (!text.isEmpty()) {
                    boolean present = a11y.findByText(text) != null;
                    last.put("text", text);
                    last.put("text_present", present);
                    done = done && present;
                }
                if (!sinceHash.isEmpty()) {
                    boolean changed = !Long.toHexString(hash)
                            .equalsIgnoreCase(sinceHash.trim());
                    last.put("changed", changed);
                    done = done && changed;
                }
                if (!expectPkg.isEmpty()) {
                    boolean match = expectPkg.equals(last.optString("package"));
                    last.put("expect_package", expectPkg);
                    last.put("package_match", match);
                    done = done && match;
                }
                if (done) break;
                if (stopGen.get() != genAtStart) { stopped = true; break; }
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) break;
                Thread.sleep(Math.min(pollMs, remain));
            }
        } finally {
            fastWaitActive.decrementAndGet();
        }
        long waited = System.currentTimeMillis() - t0;
        fastWaitCount.incrementAndGet();
        fastWaitLastMs = waited;
        fastWaitLastAt = System.currentTimeMillis();
        JSONObject o = last == null ? new JSONObject() : last;
        o.put("ok", done);
        o.put("done", done);
        o.put("stopped", stopped);
        o.put("waited_ms", waited);
        o.put("polls", polls);
        o.put("timeout_ms", timeoutMs);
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
        android.graphics.Bitmap bmp = a11y.screenshotBitmap();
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
                    bmp = a11y.screenshotBitmap();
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
            case "type": case "type_text":
                step.put("type", "type_text"); step.put("text", rest); break;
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
            String stepType = step.optString("type");
            if ((stepType.equals("wait_text") || stepType.equals("wait_changed"))
                    && !fastWaitEnabled()) {
                JSONObject r = new JSONObject();
                r.put("line", lineNo); r.put("cmd", stepType);
                r.put("ok", false);
                r.put("error", "fast wait is OFF"
                        + " (turn on in Muse Reflex > Fast Mode)");
                r.put("ms", 0);
                executed++; allOk = false;
                if (!continueOnError) stopped = true;
                writeChunk(out, (r.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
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
            r.put("ms", System.currentTimeMillis() - s0);
            executed++;
            linesExecuted.incrementAndGet();
            linesLastAt = System.currentTimeMillis();
            if (mode.equals("planner")) {
                plannerLines.incrementAndGet();
                plannerLastAt = System.currentTimeMillis();
                String rawLine = raw.trim();
                plannerLastLine = rawLine.length() > 80
                        ? rawLine.substring(0, 80) : rawLine;
            } else if (mode.equals("session")) {
                sessionCommands.incrementAndGet();
                sessionLastAt = System.currentTimeMillis();
            }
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
        Thread frames = mode.equals("session")
                ? startSessionFrames(a11y, q, out) : null;
        try {
            LineSession session = new LineSession(a11y, out, q, mode);
            if (body != null)
                for (String raw : body.split("\n", -1)) session.feed(raw);
            stopSessionFrames(frames);
            session.finish();
        } finally {
            stopSessionFrames(frames);
            exitFastMode(mode);
        }
    }

    private void enterFastMode(String mode) {
        if (mode.equals("planner")) {
            plannerActive.incrementAndGet();
            plannerSessions.incrementAndGet();
            plannerLastAt = System.currentTimeMillis();
        } else if (mode.equals("session")) {
            sessionActive.incrementAndGet();
            sessionTotal.incrementAndGet();
            sessionStartedAt = System.currentTimeMillis();
            sessionLastAt = sessionStartedAt;
        } else {
            linesActive.incrementAndGet();
        }
    }

    private void exitFastMode(String mode) {
        if (mode.equals("planner")) plannerActive.decrementAndGet();
        else if (mode.equals("session")) {
            sessionActive.decrementAndGet();
            sessionLastAt = System.currentTimeMillis();
        } else linesActive.decrementAndGet();
    }

    private final java.util.Set<Thread> sessionFrameThreads =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** Continuous Session frame pump: change-gated frames as NDJSON
     *  events on the same connection that carries commands, so one
     *  long-lived session both watches and acts. ?frames=0 disables,
     *  ?w=&q=&interval_ms= tune it. Privacy Mode disables frames. */
    private Thread startSessionFrames(ReflexAccessibilityService a11y,
                                      Map<String, String> q, OutputStream out) {
        String fv = q.getOrDefault("frames", "1");
        boolean framesOn = !(fv.equals("0") || fv.equalsIgnoreCase("false"));
        try {
            JSONObject hello = new JSONObject();
            hello.put("event", "session_start");
            hello.put("mode", "session");
            hello.put("frames", framesOn && !privacyMode());
            if (privacyMode()) hello.put("frames_note", "disabled by Privacy Mode");
            hello.put("started_at", sessionStartedAt);
            writeChunk(out, (hello.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
        if (!framesOn || privacyMode()) return null;
        int w = intParam(q, "w", 700, 50, 2000);
        int quality = intParam(q, "q", 55, 10, 95);
        long intervalMs = intParam(q, "interval_ms", 300, 250, 2000);
        long genAtStart = stopGen.get();
        Thread t = new Thread(() -> {
            int[] prevThumb = null;
            while (!Thread.currentThread().isInterrupted()
                    && stopGen.get() == genAtStart && continuousSession()) {
                try {
                    long capT0 = System.currentTimeMillis();
                    android.graphics.Bitmap bmp = a11y.screenshotBitmap();
                    int[] thumb = thumbPixels(bmp);
                    double changed = changedFraction(prevThumb, thumb);
                    if (prevThumb == null || changed > 0.001) {
                        byte[] jpeg = a11y.jpegFromBitmap(bmp, w, quality);
                        JSONObject ev = new JSONObject();
                        ev.put("event", "frame");
                        ev.put("seq", streamSeq.incrementAndGet());
                        ev.put("ts", capT0);
                        ev.put("hash", Long.toHexString(thumbHash(thumb)));
                        ev.put("changed", Math.round(changed * 10000) / 10000.0);
                        ev.put("capture_ms", System.currentTimeMillis() - capT0);
                        ev.put("jpeg_b64", android.util.Base64.encodeToString(
                                jpeg, android.util.Base64.NO_WRAP));
                        writeChunk(out, (ev.toString() + "\n")
                                .getBytes(StandardCharsets.UTF_8));
                        prevThumb = thumb;
                        sessionFrames.incrementAndGet();
                        streamFramesSent.incrementAndGet();
                        streamLastFrameAt = System.currentTimeMillis();
                        sessionLastAt = streamLastFrameAt;
                    }
                    Thread.sleep(intervalMs);
                } catch (InterruptedException e) {
                    break;
                } catch (Exception e) {
                    // Capture throttled or client gone: brief pause, retry
                    // unless the session itself has ended.
                    try { Thread.sleep(300); }
                    catch (InterruptedException ie) { break; }
                }
            }
            sessionFrameThreads.remove(Thread.currentThread());
        }, "reflex-session-frames");
        t.setDaemon(true);
        sessionFrameThreads.add(t);
        t.start();
        return t;
    }

    private void stopSessionFrames(Thread t) {
        if (t == null) return;
        t.interrupt();
        try { t.join(600); } catch (InterruptedException ignored) {}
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
        Thread frames = mode.equals("session")
                ? startSessionFrames(a11y, q, out) : null;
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
        stopSessionFrames(frames);
        session.finish();
        } finally {
            stopSessionFrames(frames);
            exitFastMode(mode);
        }
    }

    private AccessibilityNodeInfo waitText(ReflexAccessibilityService a11y, String text, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            AccessibilityNodeInfo n = a11y.findByText(text);
            if (n != null) return n;
            if (System.currentTimeMillis() >= deadline) return null;
            Thread.sleep(100);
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
                fastWaitActive.incrementAndGet();
                try {
                    return waitText(a11y, step.getString("text"), timeout) != null;
                } finally {
                    fastWaitActive.decrementAndGet();
                    fastWaitCount.incrementAndGet();
                    fastWaitLastMs = System.currentTimeMillis() - w0;
                    fastWaitLastAt = System.currentTimeMillis();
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
                fastWaitActive.incrementAndGet();
                try {
                    while (true) {
                        if (screenHash(a11y.screenJson(), false) != base)
                            return true;
                        if (System.currentTimeMillis() >= deadline) return false;
                        Thread.sleep(100);
                    }
                } finally {
                    fastWaitActive.decrementAndGet();
                    fastWaitCount.incrementAndGet();
                    fastWaitLastMs = System.currentTimeMillis() - w0;
                    fastWaitLastAt = System.currentTimeMillis();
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
            default:
                return false;
        }
    }

    // ---------- v7 ARC features ----------
    /** Per-device token generated on first launch, stored in prefs, shown
     *  in MainActivity for sharing. Baked Token.VALUE (the user build only)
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
