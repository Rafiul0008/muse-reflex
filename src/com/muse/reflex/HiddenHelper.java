package com.muse.reflex;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hidden-display helper, run as the shell user (uid 2000) through
 * Shizuku:  app_process /system/bin com.muse.reflex.HiddenHelper
 *
 * Why a helper: a normal app may only create an own-content virtual
 * display; a public display that other apps can run on needs the
 * shell's capture permission. The helper owns the virtual displays
 * and their ImageReader frame signal, and serves Reflex over a
 * token-authenticated localhost socket. Reflex's own design and code.
 */
public final class HiddenHelper {
    static final String HELPER_VERSION = "3";
    private static final int MAX_WIDTH = 1920;

    static final class Session {
        int slot;
        VirtualDisplay vd;
        ImageReader reader;
        HandlerThread thread;
        int displayId = -1, width, height;
        volatile long createdAt, lastFrameAt, frameCount;
        volatile Bitmap latest;
        volatile long latestAt;
    }

    private static final Map<Integer, Session> SESSIONS = new LinkedHashMap<>();
    private static Context systemContext;
    private static String token = "";
    private static volatile long lastCommandAt = System.currentTimeMillis();

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 18766;
        if (args.length > 1) {
            token = new String(Files.readAllBytes(Paths.get(args[1])),
                    StandardCharsets.UTF_8).trim();
        }
        Looper.prepareMainLooper();
        systemContext = systemContext();
        // Virtual display ownership checks package vs uid: as shell
        // uid the owning package must be com.android.shell.
        try {
            systemContext = systemContext.createPackageContext(
                    "com.android.shell", 0);
        } catch (Throwable ignored) {}
        // Idle watchdog: never linger forever if Reflex dies.
        Thread watchdog = new Thread(() -> {
            while (true) {
                try { Thread.sleep(60000); } catch (InterruptedException e) { return; }
                if (System.currentTimeMillis() - lastCommandAt > 30 * 60 * 1000L)
                    System.exit(0);
            }
        }, "hidden-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        ServerSocket server = new ServerSocket(port, 8,
                InetAddress.getByName("127.0.0.1"));
        System.out.println("reflex-hidden ready port=" + port);
        System.out.flush();
        while (true) {
            Socket s = server.accept();
            new Thread(() -> handle(s), "hidden-conn").start();
        }
    }

    private static Context systemContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        return (Context) at.getMethod("getSystemContext").invoke(thread);
    }

    private static void handle(Socket s) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(
                    s.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = s.getOutputStream();
            String line;
            while ((line = in.readLine()) != null) {
                JSONObject reply;
                try {
                    JSONObject req = new JSONObject(line);
                    if (!token.isEmpty()
                            && !token.equals(req.optString("token", ""))) {
                        reply = err("unauthorized");
                    } else {
                        lastCommandAt = System.currentTimeMillis();
                        reply = dispatch(req);
                    }
                } catch (Throwable t) {
                    reply = err(String.valueOf(t));
                }
                out.write((reply.toString() + "\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
                if (reply.optBoolean("quit", false)) {
                    s.close();
                    System.exit(0);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    private static JSONObject err(String m) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", false); o.put("error", m);
        return o;
    }

    private static JSONObject dispatch(JSONObject req) throws Exception {
        String action = req.optString("action", "ping");
        int slot = req.optInt("slot", 0);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("helper_version", HELPER_VERSION);
        switch (action) {
            case "ping":
                o.put("uid", android.os.Process.myUid());
                o.put("sessions", statusArray());
                return o;
            case "quit":
                o.put("quit", true);
                return o;
            case "open": {
                Session s = ensure(slot);
                o.put("slot", slot);
                o.put("display_id", s.displayId);
                o.put("width", s.width); o.put("height", s.height);
                return o;
            }
            case "status":
                o.put("sessions", statusArray());
                return o;
            case "close":
                o.put("released", release(slot));
                return o;
            case "settle": {
                Session s = get(slot);
                if (s == null) return err("no session slot " + slot);
                long quiet = req.optLong("quiet_ms", 200);
                long timeout = req.optLong("timeout_ms", 3000);
                long t0 = System.currentTimeMillis();
                boolean settled = false;
                long lastHash = Long.MIN_VALUE;
                long hashStableSince = t0;
                while (true) {
                    long now = System.currentTimeMillis();
                    long quietFor = s.lastFrameAt == 0 ? now - s.createdAt
                            : now - s.lastFrameAt;
                    // Some pages render frames forever (scanning
                    // animations) while the picture itself is static:
                    // a stable frame-content hash also means settled.
                    long hash = frameHash(s.latest);
                    if (hash != lastHash) {
                        lastHash = hash; hashStableSince = now;
                    }
                    if (quietFor >= quiet
                            || now - hashStableSince >= quiet) {
                        settled = true; break;
                    }
                    if (now - t0 >= timeout) break;
                    Thread.sleep(20);
                }
                o.put("settled", settled);
                o.put("waited_ms", System.currentTimeMillis() - t0);
                o.put("frames", s.frameCount);
                return o;
            }
            case "screenshot": {
                Session s = get(slot);
                if (s == null) return err("no session slot " + slot);
                Bitmap bmp = s.latest;
                if (bmp == null) return err("no frame yet");
                int w = Math.max(50, Math.min(4000, req.optInt("w", 1000)));
                Bitmap outBmp = bmp;
                if (outBmp.getWidth() > w) {
                    int h = Math.max(1,
                            (int) ((long) outBmp.getHeight() * w / outBmp.getWidth()));
                    outBmp = Bitmap.createScaledBitmap(outBmp, w, h, true);
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                outBmp.compress(Bitmap.CompressFormat.JPEG,
                        Math.max(10, Math.min(95, req.optInt("q", 70))), bos);
                o.put("jpeg_base64", Base64.encodeToString(
                        bos.toByteArray(), Base64.NO_WRAP));
                o.put("frame_ago_ms",
                        System.currentTimeMillis() - s.latestAt);
                return o;
            }
            default:
                return err("unknown action " + action);
        }
    }

    private static JSONArray statusArray() throws Exception {
        JSONArray arr = new JSONArray();
        synchronized (SESSIONS) {
            for (Session s : SESSIONS.values()) {
                JSONObject j = new JSONObject();
                j.put("slot", s.slot);
                j.put("display_id", s.displayId);
                j.put("width", s.width); j.put("height", s.height);
                j.put("frames", s.frameCount);
                j.put("last_frame_ago_ms", s.lastFrameAt == 0 ? -1
                        : System.currentTimeMillis() - s.lastFrameAt);
                arr.put(j);
            }
        }
        return arr;
    }

    private static Session get(int slot) {
        synchronized (SESSIONS) { return SESSIONS.get(slot); }
    }

    private static Session ensure(int slot) throws Exception {
        synchronized (SESSIONS) {
            Session s = SESSIONS.get(slot);
            if (s != null && s.vd != null) return s;
            DisplayMetrics dm = systemContext.getResources().getDisplayMetrics();
            int w = dm.widthPixels, h = dm.heightPixels;
            if (w > MAX_WIDTH) {
                h = Math.max(1, (int) ((long) h * MAX_WIDTH / w));
                w = MAX_WIDTH;
            }
            s = new Session();
            s.slot = slot; s.width = w; s.height = h;
            s.createdAt = System.currentTimeMillis();
            s.thread = new HandlerThread("hidden-frames-" + slot);
            s.thread.start();
            Handler handler = new Handler(s.thread.getLooper());
            s.reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            final Session fs = s;
            s.reader.setOnImageAvailableListener(r -> onFrame(fs, r), handler);
            Surface surface = s.reader.getSurface();
            DisplayManager dmgr = (DisplayManager) systemContext
                    .getSystemService(Context.DISPLAY_SERVICE);
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION;
            s.vd = dmgr.createVirtualDisplay(
                    "MuseReflexHidden" + slot, w, h, dm.densityDpi,
                    surface, flags);
            if (s.vd == null || s.vd.getDisplay() == null)
                throw new Exception("createVirtualDisplay returned null");
            s.displayId = s.vd.getDisplay().getDisplayId();
            SESSIONS.put(slot, s);
            return s;
        }
    }

    private static void onFrame(Session s, ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            s.frameCount++;
            s.lastFrameAt = System.currentTimeMillis();
            if (s.latest == null
                    || System.currentTimeMillis() - s.latestAt > 250) {
                Bitmap bmp = imageToBitmap(img);
                if (bmp != null) {
                    if (bmp.getWidth() > 1280) {
                        int h = Math.max(1, (int) ((long) bmp.getHeight()
                                * 1280 / bmp.getWidth()));
                        bmp = Bitmap.createScaledBitmap(bmp, 1280, h, true);
                    }
                    s.latest = bmp; s.latestAt = s.lastFrameAt;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (img != null) try { img.close(); } catch (Throwable ignored) {}
        }
    }

    private static Bitmap imageToBitmap(Image img) {
        try {
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int w = img.getWidth(), h = img.getHeight();
            int rowPadding = rowStride - pixelStride * w;
            Bitmap bmp = Bitmap.createBitmap(
                    w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);
            if (rowPadding != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, w, h);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    private static long frameHash(Bitmap bmp) {
        if (bmp == null) return 0;
        try {
            Bitmap small = Bitmap.createScaledBitmap(bmp, 16, 16, true);
            long h = 1469598103934665603L;
            for (int y = 0; y < 16; y++)
                for (int x = 0; x < 16; x++) {
                    int px = small.getPixel(x, y);
                    int gray = ((px >> 16) & 0xff) * 3
                            + ((px >> 8) & 0xff) * 6 + (px & 0xff);
                    h ^= (gray / 16);
                    h *= 1099511628211L;
                }
            return h;
        } catch (Throwable t) {
            return System.nanoTime();
        }
    }

    private static boolean release(int slot) {
        Session s;
        synchronized (SESSIONS) { s = SESSIONS.remove(slot); }
        if (s == null) return false;
        try { if (s.vd != null) s.vd.release(); } catch (Throwable ignored) {}
        try { if (s.reader != null) s.reader.close(); } catch (Throwable ignored) {}
        try { if (s.thread != null) s.thread.quitSafely(); } catch (Throwable ignored) {}
        return true;
    }
}
