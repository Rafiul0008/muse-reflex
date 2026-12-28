package com.muse.reflex;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hidden (virtual) display sessions for background work.
 *
 * The displays themselves live in HiddenHelper, a shell-uid process
 * (a normal app cannot create a public virtual display other apps
 * run on). This class is Reflex's client + session bookkeeping:
 * slots, leases, warm pool, auto cleanup. Apps on a hidden display
 * are read through that display's accessibility windows and tapped
 * with display-targeted gestures, so the user's screen and panels stay
 * completely free. Reflex's own design and code.
 */
final class HiddenDisplay {
    static final int MAX_SLOTS = 3;
    static final int HELPER_PORT = 18766;

    static final class Session {
        int slot;
        int displayId = -1;
        int width, height;
        volatile long createdAt, lastUsedAt, leaseUntil;
        volatile boolean busy;
        volatile String label = "";
        volatile String pkg = "";
    }

    private static final Map<Integer, Session> SESSIONS = new LinkedHashMap<>();
    static volatile String helperToken = "";

    private HiddenDisplay() {}

    static synchronized Session get(int slot) { return SESSIONS.get(slot); }
    static synchronized int count() { return SESSIONS.size(); }

    /** One request/response line to the helper. */
    static JSONObject helperCall(JSONObject req) throws Exception {
        req.put("token", helperToken);
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", HELPER_PORT), 1500);
            s.setSoTimeout(15000);
            OutputStream out = s.getOutputStream();
            out.write((req.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(
                    s.getInputStream(), StandardCharsets.UTF_8));
            String line = in.readLine();
            if (line == null) throw new Exception("hidden helper closed");
            return new JSONObject(line);
        }
    }

    static JSONObject ping() throws Exception {
        JSONObject req = new JSONObject();
        req.put("action", "ping");
        return helperCall(req);
    }

    /** Open (or return) a slot. Helper must already be running. */
    static Session ensure(Context ctx, int slot) throws Exception {
        if (slot < 0 || slot >= MAX_SLOTS)
            throw new Exception("hidden slot must be 0.." + (MAX_SLOTS - 1));
        // Always confirm with the helper: if it restarted, our cached
        // display id is stale and launching onto it would fall back
        // to the main screen. Helper open is idempotent and fast.
        JSONObject req = new JSONObject();
        req.put("action", "open");
        req.put("slot", slot);
        JSONObject r = helperCall(req);
        if (!r.optBoolean("ok", false))
            throw new Exception("hidden open failed: " + r.optString("error"));
        synchronized (HiddenDisplay.class) {
            Session s = SESSIONS.get(slot);
            if (s == null) {
                s = new Session();
                s.slot = slot;
                s.createdAt = System.currentTimeMillis();
                SESSIONS.put(slot, s);
            }
            s.displayId = r.optInt("display_id", -1);
            s.width = r.optInt("width");
            s.height = r.optInt("height");
            s.lastUsedAt = System.currentTimeMillis();
            return s;
        }
    }

    /** Frame-settle on the hidden display, via the helper's signal. */
    static JSONObject settle(Session s, long quietMs, long timeoutMs)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("action", "settle");
        req.put("slot", s.slot);
        req.put("quiet_ms", quietMs);
        req.put("timeout_ms", timeoutMs);
        JSONObject r = helperCall(req);
        r.put("quiet_ms", quietMs);
        return r;
    }

    static byte[] screenshotJpeg(Session s, int maxWidth, int quality)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("action", "screenshot");
        req.put("slot", s.slot);
        req.put("w", maxWidth);
        req.put("q", quality);
        JSONObject r = helperCall(req);
        if (!r.optBoolean("ok", false))
            throw new Exception("hidden screenshot: " + r.optString("error"));
        return Base64.decode(r.optString("jpeg_base64"), Base64.DEFAULT);
    }

    static boolean release(int slot) {
        Session s;
        synchronized (HiddenDisplay.class) { s = SESSIONS.remove(slot); }
        if (s == null) return false;
        try {
            JSONObject req = new JSONObject();
            req.put("action", "close");
            req.put("slot", slot);
            helperCall(req);
        } catch (Throwable ignored) {}
        return true;
    }

    static int releaseAll() {
        int n;
        synchronized (HiddenDisplay.class) { n = SESSIONS.size(); }
        for (int slot = 0; slot < MAX_SLOTS; slot++) release(slot);
        return n;
    }

    /**
     * Lease expiry (auto cleanup). Slot 0 returns to the warm pool
     * when pre-warm is on; other expired slots are released.
     */
    static int cleanupExpired(boolean keepWarmPool) {
        long now = System.currentTimeMillis();
        int cleaned = 0;
        java.util.List<Integer> toRelease = new java.util.ArrayList<>();
        synchronized (HiddenDisplay.class) {
            for (Session s : SESSIONS.values()) {
                if (s.leaseUntil == 0 || now < s.leaseUntil) continue;
                if (s.slot == 0 && keepWarmPool) {
                    if (s.busy || !s.label.isEmpty()) {
                        s.busy = false; s.label = ""; s.pkg = "";
                        s.leaseUntil = 0; cleaned++;
                    }
                } else {
                    toRelease.add(s.slot);
                }
            }
        }
        for (int slot : toRelease) if (release(slot)) cleaned++;
        return cleaned;
    }

    static JSONObject statusJson() throws Exception {
        JSONObject o = new JSONObject();
        JSONArray arr = new JSONArray();
        synchronized (HiddenDisplay.class) {
            for (Session s : SESSIONS.values()) {
                JSONObject j = new JSONObject();
                j.put("slot", s.slot);
                j.put("display_id", s.displayId);
                j.put("width", s.width); j.put("height", s.height);
                j.put("busy", s.busy);
                j.put("label", s.label);
                j.put("package", s.pkg);
                j.put("lease_ms_left", s.leaseUntil == 0 ? -1
                        : Math.max(0, s.leaseUntil - System.currentTimeMillis()));
                arr.put(j);
            }
        }
        o.put("sessions", arr);
        o.put("count", arr.length());
        o.put("max_slots", MAX_SLOTS);
        return o;
    }

    static String statusText() {
        synchronized (HiddenDisplay.class) {
            if (SESSIONS.isEmpty()) return "○ Idle, ready — no hidden display yet";
            StringBuilder sb = new StringBuilder();
            for (Session s : SESSIONS.values()) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append(s.busy ? "● Slot " : "○ Slot ").append(s.slot)
                        .append(s.busy ? " working" : " warm")
                        .append(s.label.isEmpty() ? "" : " — " + s.label);
            }
            return sb.toString();
        }
    }
}
