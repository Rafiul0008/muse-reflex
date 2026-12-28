package com.muse.reflex;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/** 10.83 Live Screen Streaming: MediaProjection continuous capture.
 *  One user grant (system dialog from MainActivity) starts a
 *  VirtualDisplay feeding an ImageReader; the newest frame is kept
 *  as a downscaled bitmap so /stream and /frame serve it with no
 *  accessibility-screenshot throttle (~250ms). Changed-frame aware:
 *  frames are counted, and identical consecutive frames are marked
 *  unchanged by a cheap thumbnail hash. Stops on projection stop,
 *  toggle off, or stop-all. Muse stays the only brain.
 *
 *  10.84 auto-pause (the user 2026-12-25: pause when not in use so the
 *  battery is not drained): after IDLE_PAUSE_MS with no frame
 *  served and no task activity, the VirtualDisplay surface is
 *  detached (setSurface(null)) and the listener drains without
 *  bitmap copy/hash, so no frames are processed. The
 *  MediaProjection grant/token is KEPT (projection and display
 *  stay alive), so resume is just setSurface(reader surface)
 *  again — no re-grant dialog. Any /frame request or task
 *  activity touches lastUsedAt and auto-resumes instantly;
 *  latestJpeg waits briefly for the first fresh frame. */
public class LiveStream {
    static final long IDLE_PAUSE_MS = 60_000;
    // 10.91 (the user 2026-12-26: restore 10.87-style working):
    // 18 FPS cap removed for real (10.90 claimed removal but
    // kept 55ms interval). 25ms interval = ~40 FPS capture,
    // frames arriving sooner are deferred (newest kept).
    static final int MAX_FPS = 40;
    static final long MIN_FRAME_INTERVAL_MS = 25;
    static final AtomicLong framesSkipped = new AtomicLong();
    private static volatile long lastProcessedAt = 0;
    private static Image pendingImage;
    private static int pendingW, pendingH;
    private static boolean pendingScheduled = false;
    private static final java.util.ArrayDeque<Long> recentFrames =
            new java.util.ArrayDeque<>();
    static final AtomicLong framesCaptured = new AtomicLong();
    static final AtomicLong framesChanged = new AtomicLong();
    static final AtomicLong framesServed = new AtomicLong();
    static final AtomicLong pauseCount = new AtomicLong();
    static final AtomicLong resumeCount = new AtomicLong();
    static volatile long startedAt = 0;
    static volatile long lastFrameAt = 0;
    static volatile long lastUsedAt = 0;
    static volatile long pausedAt = 0;
    static volatile long lastResumeMs = -1;
    static volatile boolean granted = false;
    static final AtomicLong grantLostCount = new AtomicLong();
    static final AtomicLong grantPromptCount = new AtomicLong();
    static volatile long lastGrantLostAt = 0;
    private static volatile long lastPromptAt = 0;
    static volatile boolean paused = false;
    static volatile String lastError = "";

    private static MediaProjection projection;
    private static VirtualDisplay display;
    private static ImageReader reader;
    private static HandlerThread thread;
    private static Handler handler;
    private static volatile Bitmap latest;
    private static volatile long latestAt = 0;
    private static volatile long latestHash = 0;
    private static volatile boolean latestChanged = true;

    static boolean active() { return projection != null && latest != null; }
    static Bitmap latestBitmap() { return latest; }
    static long latestAgeMs() {
        return latestAt == 0 ? -1 : System.currentTimeMillis() - latestAt;
    }
    static boolean latestWasChanged() { return latestChanged; }
    static long latestHash() { return latestHash; }

    static double fps() {
        // Recent-window FPS (last 5s of processed frames), so the
        // 18 FPS cap is measurable and idle pause doesn't dilute.
        long now = System.currentTimeMillis();
        synchronized (recentFrames) {
            while (!recentFrames.isEmpty()
                    && now - recentFrames.peekFirst() > 5_000)
                recentFrames.pollFirst();
            if (recentFrames.size() < 2) return 0;
            long span = recentFrames.peekLast() - recentFrames.peekFirst();
            if (span <= 0) return 0;
            return (recentFrames.size() - 1) * 1000.0 / span;
        }
    }

    static long lastUsedAgeMs() {
        return lastUsedAt == 0 ? -1
                : System.currentTimeMillis() - lastUsedAt;
    }

    /** Task activity / frame demand: mark used and auto-resume. */
    static void touch() {
        lastUsedAt = System.currentTimeMillis();
        if (paused) resume();
    }

    /** Pause frame processing, keeping the projection grant. */
    static synchronized boolean pause() {
        if (paused || projection == null || display == null) return false;
        try {
            // Detach the surface: VirtualDisplay stops delivering
            // frames, projection + display stay alive for resume.
            display.setSurface(null);
        } catch (Throwable e) {
            // Fallback lowest-power idle: keep surface, listener
            // drains images with no bitmap copy/hash while paused.
            lastError = "pause setSurface: " + e;
        }
        paused = true;
        pausedAt = System.currentTimeMillis();
        pauseCount.incrementAndGet();
        return true;
    }

    /** Resume instantly from the kept grant; no re-grant dialog. */
    static synchronized boolean resume() {
        if (!paused) return false;
        if (projection == null || display == null || reader == null) {
            paused = false;
            return false;
        }
        long t0 = System.currentTimeMillis();
        try {
            display.setSurface(reader.getSurface());
        } catch (Throwable e) {
            lastError = "resume setSurface: " + e;
            return false;
        }
        paused = false;
        pausedAt = 0;
        lastUsedAt = System.currentTimeMillis();
        resumeCount.incrementAndGet();
        lastResumeMs = System.currentTimeMillis() - t0;
        return true;
    }

    /** Resume (if paused) and wait for the first fresh frame.
     *  Returns ms waited, or -1 if no fresh frame arrived. */
    static long resumeAndWaitFresh(long timeoutMs) {
        if (!paused) return 0;
        long before = latestAt;
        long t0 = System.currentTimeMillis();
        if (!resume()) return -1;
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            if (latestAt > before) {
                lastResumeMs = System.currentTimeMillis() - t0;
                return lastResumeMs;
            }
            try { Thread.sleep(10); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return -1;
    }

    private static final Runnable idleCheck = new Runnable() {
        @Override public void run() {
            try {
                if (projection != null && !paused && lastUsedAt != 0
                        && System.currentTimeMillis() - lastUsedAt
                                >= IDLE_PAUSE_MS) {
                    pause();
                }
            } catch (Throwable ignored) {}
            Handler h = handler;
            if (h != null && projection != null)
                h.postDelayed(this, 5_000);
        }
    };

    /** Called from MainActivity.onActivityResult after the user
     *  grants the system screen-capture dialog. */
    static synchronized boolean start(Context ctx, int resultCode, Intent data) {
        stop();
        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                    ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) {
                lastError = "getMediaProjection returned null";
                return false;
            }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    // System revoked the projection (install, force-stop,
                    // user stop chip). Token is dead; Android requires a
                    // fresh consent — count it so health shows why.
                    grantLostCount.incrementAndGet();
                    lastGrantLostAt = System.currentTimeMillis();
                    stop();
                }
            }, null);
            WindowManager wm = (WindowManager)
                    ctx.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            // Capture at half resolution: plenty for decisions,
            // far less encode/transfer time than full 3000px.
            final int w = Math.max(360, dm.widthPixels / 2);
            final int h = Math.max(360, dm.heightPixels / 2);
            final int dpi = dm.densityDpi;
            thread = new HandlerThread("reflex-live-stream");
            thread.start();
            handler = new Handler(thread.getLooper());
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
            reader.setOnImageAvailableListener(r -> {
                Image img = null;
                try {
                    img = r.acquireLatestImage();
                    if (img == null) return;
                    if (paused) return; // drain only, no processing
                    long nowMs = System.currentTimeMillis();
                    long waitMs = MIN_FRAME_INTERVAL_MS
                            - (nowMs - lastProcessedAt);
                    if (waitMs > 0 && lastProcessedAt != 0) {
                        // 18 FPS cap: defer newest frame instead of
                        // dropping it, so a then-static screen still
                        // lands its final frame ~25ms later.
                        framesSkipped.incrementAndGet();
                        Image oldPending = pendingImage;
                        pendingImage = img; pendingW = w; pendingH = h;
                        img = null; // ownership moves to pending
                        if (oldPending != null) oldPending.close();
                        // ONE timer only: a timer per deferred frame
                        // fires staggered at input rate and defeats
                        // the cap (measured 37 FPS on 10.88).
                        schedulePending(w, h, waitMs);
                        return;
                    }
                    Image toProcess = img;
                    img = null;
                    processImage(toProcess, w, h);
                } catch (Throwable e) {
                    lastError = String.valueOf(e);
                } finally {
                    if (img != null) img.close();
                }
            }, handler);
            display = projection.createVirtualDisplay("reflex-live",
                    w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, handler);
            granted = true;
            paused = false;
            pausedAt = 0;
            startedAt = System.currentTimeMillis();
            lastUsedAt = startedAt;
            framesCaptured.set(0);
            framesChanged.set(0);
            framesSkipped.set(0);
            lastProcessedAt = 0;
            pendingScheduled = false;
            synchronized (recentFrames) { recentFrames.clear(); }
            lastError = "";
            handler.postDelayed(idleCheck, 5_000);
            return true;
        } catch (Throwable e) {
            lastError = String.valueOf(e);
            stop();
            return false;
        }
    }


    private static void schedulePending(int w, int h, long delayMs) {
        Handler hh = handler;
        if (hh == null || pendingScheduled) return;
        pendingScheduled = true;
        hh.postDelayed(() -> {
            pendingScheduled = false;
            long elapsed = System.currentTimeMillis() - lastProcessedAt;
            if (lastProcessedAt != 0 && elapsed < MIN_FRAME_INTERVAL_MS) {
                schedulePending(w, h, MIN_FRAME_INTERVAL_MS - elapsed);
                return;
            }
            Image p = pendingImage;
            pendingImage = null;
            if (p != null) processImage(p, w, h);
        }, Math.max(1, delayMs));
    }

    private static void processImage(Image img, int w, int h) {
        try {
            if (paused) return;
            lastProcessedAt = System.currentTimeMillis();
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * w;
            Bitmap bmp = Bitmap.createBitmap(
                    w + rowPadding / pixelStride, h,
                    Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);
            Bitmap cropped = (rowPadding == 0) ? bmp
                    : Bitmap.createBitmap(bmp, 0, 0, w, h);
            long hash = thumbHash(cropped);
            latestChanged = hash != latestHash;
            if (latestChanged) framesChanged.incrementAndGet();
            latestHash = hash;
            Bitmap old = latest;
            latest = cropped;
            latestAt = System.currentTimeMillis();
            lastFrameAt = latestAt;
            framesCaptured.incrementAndGet();
            synchronized (recentFrames) {
                recentFrames.addLast(latestAt);
                while (!recentFrames.isEmpty()
                        && latestAt - recentFrames.peekFirst() > 5_000)
                    recentFrames.pollFirst();
            }
            // Do NOT recycle old latest: /frame compresses it on a
            // server thread; recycling mid-compress threw and
            // /frame returned 500. GC reclaims it.
            if (bmp != cropped) bmp.recycle();
        } catch (Throwable e) {
            lastError = String.valueOf(e);
        } finally {
            if (img != null) img.close();
        }
    }

    static synchronized void stop() {
        if (handler != null) {
            try { handler.removeCallbacks(idleCheck); }
            catch (Throwable ignored) {}
            handler = null;
        }
        try { if (display != null) display.release(); } catch (Throwable ignored) {}
        display = null;
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        reader = null;
        try { if (projection != null) projection.stop(); } catch (Throwable ignored) {}
        projection = null;
        if (thread != null) { thread.quitSafely(); thread = null; }
        if (pendingImage != null) {
            try { pendingImage.close(); } catch (Throwable ignored) {}
            pendingImage = null;
        }
        pendingScheduled = false;
        granted = false;
        paused = false;
        pausedAt = 0;
    }

    private static long thumbHash(Bitmap bmp) {
        long hash = 1469598103934665603L;
        int stepX = Math.max(1, bmp.getWidth() / 32);
        int stepY = Math.max(1, bmp.getHeight() / 32);
        for (int y = 0; y < bmp.getHeight(); y += stepY) {
            for (int x = 0; x < bmp.getWidth(); x += stepX) {
                hash ^= bmp.getPixel(x, y) & 0xF8F8F8;
                hash *= 1099511628211L;
            }
        }
        return hash;
    }

    static byte[] latestJpeg(int maxWidth, int quality) {
        // Frame demand auto-resumes from idle pause and waits for
        // the first fresh frame so the caller never gets stale.
        if (paused) resumeAndWaitFresh(1_500);
        lastUsedAt = System.currentTimeMillis();
        Bitmap bmp = latest;
        if (bmp == null) return null;
        Bitmap out = bmp;
        if (bmp.getWidth() > maxWidth) {
            int nh = Math.max(1, bmp.getHeight() * maxWidth / bmp.getWidth());
            out = Bitmap.createScaledBitmap(bmp, maxWidth, nh, true);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        if (out != bmp) out.recycle();
        framesServed.incrementAndGet();
        return bos.toByteArray();
    }

    /** If not granted, launch MainActivity with auto_grant so the
     *  system consent dialog appears directly. Throttled to once
     *  per 60s so frame polls never spam dialogs. Android limit:
     *  consent itself cannot be stored/replayed — after APK
     *  install/update or force-stop, one "Start now" tap is
     *  unavoidable. This makes that the ONLY step. */
    static void maybePromptGrant(Context ctx) {
        if (granted) return;
        long now = System.currentTimeMillis();
        if (now - lastPromptAt < 60_000) return;
        lastPromptAt = now;
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            i.putExtra("auto_grant", true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(i);
            grantPromptCount.incrementAndGet();
        } catch (Throwable e) { lastError = "grant prompt: " + e; }
    }

    static Intent captureIntent(Activity act) {
        MediaProjectionManager mpm = (MediaProjectionManager)
                act.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        return mpm.createScreenCaptureIntent();
    }
}
