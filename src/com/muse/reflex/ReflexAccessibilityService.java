package com.muse.reflex;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class ReflexAccessibilityService extends AccessibilityService {
    static volatile ReflexAccessibilityService instance;
    volatile String foregroundPackage = "";
    // User-touch heuristic: Android gives an accessibility service no
    // reliable "the human touched" signal (touch-exploration mode would
    // change the whole UX, so it is NOT requested). Click/scroll events
    // arriving outside the window where the agent itself just acted are
    // treated as the user touching the screen.
    static volatile long lastUserTouchAt = 0;
    // Screen-settle signal for the main display: last accessibility
    // event of any kind. Quiet event stream + stable node hash means
    // the screen stopped changing.
    static volatile long lastEventAt = 0;
    // 10.76 live eye: every accessibility event bumps a sequence and
    // wakes long-poll waiters. Cheap counter only; no scanning, no
    // screenshot stream. Scanning happens only while a task watch is
    // active (ServerService /task_watch).
    static final java.util.concurrent.atomic.AtomicLong eventSeq =
            new java.util.concurrent.atomic.AtomicLong();
    static final Object eventLock = new Object();
    static volatile String lastEventPackage = "";
    static volatile long lastNodeReadMs = 0;
    static volatile long nodeReadCount = 0;
    // Scan budget (v10.66): hard cap + deadline + pruning so a huge
    // tree can never stall the decision round-trip.
    static volatile int scanCapNodes = 600;
    static volatile long scanDeadlineMs = 300;
    static volatile long lastScanPruned = 0;
    static volatile boolean lastScanTruncated = false;
    // Accessibility pre-warm timing: first read after connect is slow;
    // warm it once and record how long it took.
    static volatile long a11yWarmMs = -1;
    static volatile long a11yWarmAt = 0;
    static volatile long agentActionUntil = 0;
    static void markAgentAction(long windowMs) {
        agentActionUntil = Math.max(agentActionUntil,
                System.currentTimeMillis() + windowMs);
    }

    @Override public void onServiceConnected() {
        instance = this;
        // Pre-warm: one node read now so the first real command does
        // not pay the cold accessibility-tree cost.
        new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                screenJson();
                a11yWarmMs = System.currentTimeMillis() - t0;
                a11yWarmAt = System.currentTimeMillis();
            } catch (Throwable ignored) {}
        }, "reflex-a11y-prewarm").start();
    }
    @Override public void onDestroy() { if (instance == this) instance = null; super.onDestroy(); }
    @Override public void onInterrupt() {}
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        lastEventAt = System.currentTimeMillis();
        if (e.getPackageName() != null)
            lastEventPackage = e.getPackageName().toString();
        eventSeq.incrementAndGet();
        synchronized (eventLock) { eventLock.notifyAll(); }
        int type = e.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && e.getPackageName() != null) {
            foregroundPackage = e.getPackageName().toString();
        } else if (type == AccessibilityEvent.TYPE_VIEW_CLICKED
                || type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            long now = System.currentTimeMillis();
            if (now > agentActionUntil) {
                lastUserTouchAt = now;
                // 10.88: the user's touch/activity auto-resumes the
                // idle-paused live stream, grant kept, no re-grant.
                LiveStream.touch();
            }
        }
    }

    /** All window roots, best first: focused/active application window,
     *  then other application windows, then everything else (IME, system,
     *  overlay). getRootInActiveWindow() alone often returns the IME or
     *  our own overlay, which made Fast Wait / Fast Check miss text that
     *  was plainly on screen and burn the whole timeout. */
    java.util.List<AccessibilityNodeInfo> allRoots() {
        java.util.List<AccessibilityNodeInfo> app = new java.util.ArrayList<>();
        java.util.List<AccessibilityNodeInfo> other = new java.util.ArrayList<>();
        try {
            List<android.view.accessibility.AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                // Highest layer first = visually on top.
                wins.sort((a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
                for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
                    if (w.getDisplayId() != 0) continue; // main display only
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    CharSequence pkg = r.getPackageName();
                    String p = pkg == null ? "" : pkg.toString();
                    boolean isApp = w.getType()
                            == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                            && !p.equals(getPackageName());
                    if (isApp && (w.isFocused() || w.isActive())) app.add(0, r);
                    else if (isApp) app.add(r);
                    else other.add(r);
                }
            }
        } catch (Throwable ignored) {}
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null && !app.contains(active) && !other.contains(active))
            app.add(active);
        app.addAll(other);
        return app;
    }

    /** Package of the topmost application window (not IME/overlay). */
    String topAppPackage() {
        for (AccessibilityNodeInfo r : allRoots()) {
            CharSequence pkg = r.getPackageName();
            if (pkg != null && pkg.length() > 0
                    && !pkg.toString().equals(getPackageName())
                    && !pkg.toString().contains("inputmethod"))
                return pkg.toString();
        }
        return foregroundPackage;
    }

    /** Window roots on one display (hidden-display text nodes). */
    java.util.List<AccessibilityNodeInfo> rootsForDisplay(int displayId) {
        java.util.List<AccessibilityNodeInfo> roots = new java.util.ArrayList<>();
        try {
            android.util.SparseArray<java.util.List<
                    android.view.accessibility.AccessibilityWindowInfo>> all =
                    getWindowsOnAllDisplays();
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> wins =
                    all == null ? null : all.get(displayId);
            if (wins != null) {
                wins.sort((a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
                for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r != null) roots.add(r);
                }
            }
        } catch (Throwable ignored) {}
        if (roots.isEmpty()) {
            try {
                List<android.view.accessibility.AccessibilityWindowInfo> wins = getWindows();
                if (wins != null)
                    for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
                        if (w.getDisplayId() != displayId) continue;
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null) roots.add(r);
                    }
            } catch (Throwable ignored) {}
        }
        return roots;
    }

    String topPackageForDisplay(int displayId) {
        for (AccessibilityNodeInfo r : rootsForDisplay(displayId)) {
            CharSequence pkg = r.getPackageName();
            if (pkg != null && pkg.length() > 0
                    && !pkg.toString().equals(getPackageName()))
                return pkg.toString();
        }
        return "";
    }

    JSONObject screenJson() throws Exception { return screenJson(-1); }

    /** Text nodes for the main display (-1) or one hidden display.
     *  Timed: elapsed_ms proves the fast-node read on device. */
    JSONObject screenJson(int displayId) throws Exception {
        long t0 = System.nanoTime();
        JSONObject out = new JSONObject();
        out.put("display_id", displayId);
        out.put("package", displayId < 0 ? topAppPackage()
                : topPackageForDisplay(displayId));
        JSONArray nodes = new JSONArray();
        java.util.List<AccessibilityNodeInfo> roots = displayId < 0
                ? allRoots() : rootsForDisplay(displayId);
        int cap = Math.max(50, Math.min(2000, scanCapNodes));
        long deadline = System.currentTimeMillis()
                + Math.max(50, Math.min(2000, scanDeadlineMs));
        long pruned = 0;
        boolean truncated = false;
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        int[] ds = displaySize();
        for (AccessibilityNodeInfo root : roots) {
            ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
            q.add(root);
            while (!q.isEmpty()) {
                if (nodes.length() >= cap) { truncated = true; break; }
                if ((nodes.length() & 31) == 0
                        && System.currentTimeMillis() > deadline) {
                    truncated = true; break;
                }
                AccessibilityNodeInfo n = q.poll();
                CharSequence text = n.getText();
                CharSequence desc = n.getContentDescription();
                boolean hasLabel = (text != null && text.length() > 0)
                        || (desc != null && desc.length() > 0);
                if (hasLabel || n.isClickable()) {
                    Rect r = new Rect(); n.getBoundsInScreen(r);
                    // Prune: zero-size, unlabelled full-screen containers,
                    // and exact label+bounds duplicates.
                    boolean fullScreen = r.width() >= ds[0] * 0.98f
                            && r.height() >= ds[1] * 0.98f;
                    String key = (text == null ? "" : text.toString()) + "|"
                            + (desc == null ? "" : desc.toString()) + "|"
                            + r.left + "," + r.top + "," + r.right + "," + r.bottom;
                    if (r.width() <= 0 || r.height() <= 0
                            || (fullScreen && !hasLabel)
                            || !seen.add(key)) {
                        pruned++;
                    } else {
                        JSONObject o = new JSONObject();
                        o.put("text", text == null ? "" : text.toString());
                        o.put("contentDescription", desc == null ? "" : desc.toString());
                        JSONArray b = new JSONArray(); b.put(r.left); b.put(r.top); b.put(r.right); b.put(r.bottom);
                        o.put("bounds", b);
                        o.put("clickable", n.isClickable());
                        o.put("className", n.getClassName() == null ? "" : n.getClassName().toString());
                        o.put("viewId", n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName());
                        nodes.put(o);
                    }
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i);
                    if (c != null) q.add(c);
                }
            }
            if (truncated) break;
        }
        lastScanPruned = pruned;
        lastScanTruncated = truncated;
        out.put("nodes", nodes);
        out.put("node_count", nodes.length());
        out.put("scan_cap", cap);
        out.put("scan_deadline_ms", scanDeadlineMs);
        out.put("scan_pruned", pruned);
        out.put("scan_truncated", truncated);
        long elapsed = (System.nanoTime() - t0) / 1000000;
        lastNodeReadMs = elapsed; nodeReadCount++;
        out.put("elapsed_ms", elapsed);
        return out;
    }

    /** Find node whose text or contentDescription contains needle
     *  (case-insensitive), searching every window, app windows first. */
    AccessibilityNodeInfo findByText(String needle) {
        // Ranked match (10.79): exact clickable > exact any >
        // contains clickable > contains any, over BOTH text and
        // contentDescription. YouTube's ad "Skip"/"Skip ad" labels
        // are non-clickable; the old first-clickable-contains scan
        // could also return a wrong substring hit (e.g. "title" in
        // "Untitled") before ever reaching the real node.
        String low = needle.trim().toLowerCase();
        AccessibilityNodeInfo exactAny = null, containsClick = null,
                containsAny = null;
        for (AccessibilityNodeInfo root : allRoots()) {
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int guard = 0;
        while (!q.isEmpty() && guard++ < 12000) {
            AccessibilityNodeInfo n = q.poll();
            CharSequence t = n.getText();
            CharSequence d = n.getContentDescription();
            String ts = t == null ? "" : t.toString().trim().toLowerCase();
            String ds = d == null ? "" : d.toString().trim().toLowerCase();
            boolean exact = ts.equals(low) || ds.equals(low);
            boolean hit = exact || ts.contains(low) || ds.contains(low);
            if (hit) {
                if (exact && n.isClickable()) return n;
                if (exact && exactAny == null) exactAny = n;
                else if (!exact && n.isClickable()
                        && containsClick == null) containsClick = n;
                else if (!exact && containsAny == null) containsAny = n;
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) q.add(c);
            }
        }
        if (exactAny != null) return exactAny;
        }
        if (containsClick != null) return containsClick;
        return containsAny;
    }

    AccessibilityNodeInfo findFocusedEditable() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f != null && f.isEditable()) return f;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            AccessibilityNodeInfo n = q.poll();
            if (n.isEditable() && n.isFocused()) return n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) q.add(c);
            }
        }
        return null;
    }

    /** True if (x,y) lands on a clickable / editable / long-clickable
     *  node (button, link, text field) on the main display. */
    boolean isClickableAt(float x, float y) {
        try {
            for (AccessibilityNodeInfo root : allRoots()) {
                ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
                q.add(root);
                int guard = 0;
                while (!q.isEmpty() && guard++ < 4000) {
                    AccessibilityNodeInfo n = q.poll();
                    Rect b = new Rect(); n.getBoundsInScreen(b);
                    if (b.contains((int) x, (int) y)
                            && (n.isClickable() || n.isEditable()
                                || n.isLongClickable())) {
                        // Ignore full-screen clickable containers.
                        int[] ds = displaySize();
                        if (b.width() < ds[0] * 0.98f
                                || b.height() < ds[1] * 0.98f) return true;
                    }
                    for (int i = 0; i < n.getChildCount(); i++) {
                        AccessibilityNodeInfo c = n.getChild(i);
                        if (c != null) q.add(c);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    synchronized boolean gesture(float x1, float y1, float x2, float y2, long durationMs) {
        boolean tap = x1 == x2 && y1 == y2;
        CursorOverlay.show(this, x2, y2, tap, tap && isClickableAt(x2, y2));
        Path p = new Path();
        p.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) p.lineTo(x2, y2);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, durationMs)))
                .build();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Boolean> ok = new AtomicReference<>(false);
        boolean dispatched = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) { ok.set(true); latch.countDown(); }
            @Override public void onCancelled(GestureDescription gd) { latch.countDown(); }
        }, null);
        if (!dispatched) return false;
        try { latch.await(durationMs + 2000, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return ok.get();
    }

    /** Stroke Engine (10.92): one continuous curved path gesture.
     *  Points are smoothed with quadTo through midpoints so handwriting
     *  strokes flow instead of straight segments. Tablet plays the
     *  whole stroke itself; Muse sends one line and verifies after. */
    synchronized boolean gesturePath(float[][] pts, long durationMs) {
        if (pts == null || pts.length < 2) return false;
        CursorOverlay.show(this, pts[pts.length-1][0],
                pts[pts.length-1][1], false, false);
        Path p = new Path();
        p.moveTo(pts[0][0], pts[0][1]);
        for (int i = 1; i < pts.length - 1; i++) {
            float mx = (pts[i][0] + pts[i+1][0]) / 2f;
            float my = (pts[i][1] + pts[i+1][1]) / 2f;
            p.quadTo(pts[i][0], pts[i][1], mx, my);
        }
        p.lineTo(pts[pts.length-1][0], pts[pts.length-1][1]);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(
                        p, 0, Math.max(30, durationMs)))
                .build();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Boolean> ok = new AtomicReference<>(false);
        boolean dispatched = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) { ok.set(true); latch.countDown(); }
            @Override public void onCancelled(GestureDescription gd) { latch.countDown(); }
        }, null);
        if (!dispatched) return false;
        try { latch.await(durationMs + 3000, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return ok.get();
    }

    boolean clickNode(AccessibilityNodeInfo n) {
        Rect cb = new Rect(); n.getBoundsInScreen(cb);
        boolean hand = n.isClickable() || n.isEditable()
                || n.isLongClickable() || isClickableAt(cb.centerX(), cb.centerY());
        CursorOverlay.show(this, cb.centerX(), cb.centerY(), true, hand);
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 6 && cur != null; i++) {
            if (cur.isClickable()
                    && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            cur = cur.getParent();
        }
        Rect r = new Rect(); n.getBoundsInScreen(r);
        return gesture(r.centerX(), r.centerY(), r.centerX(), r.centerY(), 60);
    }

    boolean setText(AccessibilityNodeInfo n, String text) {
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }


    int[] displaySize() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    /** Scan ALL windows (incl. IME) for single-letter key nodes. */
    Map<String,int[]> keyboardNodeKeys() {
        Map<String,int[]> keys = new HashMap<>();
        List<android.view.accessibility.AccessibilityWindowInfo> wins = getWindows();
        java.util.List<AccessibilityNodeInfo> roots = new java.util.ArrayList<>();
        if (wins != null) for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
            AccessibilityNodeInfo r = w.getRoot(); if (r != null) roots.add(r);
        }
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) roots.add(active);
        int[] size = displaySize();
        for (AccessibilityNodeInfo root : roots) {
            ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>(); q.add(root);
            int guard = 0;
            while (!q.isEmpty() && guard++ < 3000) {
                AccessibilityNodeInfo n = q.poll();
                CharSequence t = n.getText(); CharSequence d = n.getContentDescription();
                String label = null;
                if (t != null && t.length() == 1) label = t.toString();
                else if (d != null && d.length() == 1) label = d.toString();
                else if (d != null && d.toString().equalsIgnoreCase("space")) label = " ";
                else if (d != null && (d.toString().toLowerCase().contains("delete")
                        || d.toString().toLowerCase().contains("backspace"))) label = "\u232b";
                if (label != null) {
                    String k = label.toLowerCase();
                    if (k.equals(" ") || k.equals("\u232b")
                            || (k.charAt(0) >= 'a' && k.charAt(0) <= 'z')) {
                        Rect r = new Rect(); n.getBoundsInScreen(r);
                        // keyboard lives in lower half; ignore page letters
                        if (r.centerY() > size[1] * 0.45 && r.width() > 20 && r.height() > 20)
                            keys.putIfAbsent(k, new int[]{r.centerX(), r.centerY()});
                    }
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i); if (c != null) q.add(c);
                }
            }
        }
        return keys;
    }

    /** Keyboard key tap. gesture() is synchronized and waits for the
     *  dispatchGesture completion callback, so taps never overlap
     *  (accidental double letters). Longer stroke = surer registration. */
    boolean tapFast(float x, float y) { return tapKey(x, y, 40); }
    boolean tapKey(float x, float y, long strokeMs) {
        return gesture(x, y, x, y, Math.max(10, strokeMs));
    }

    /** Gesture targeted at a hidden display (Android 14+). */
    boolean gestureDisplay(int displayId, float x1, float y1,
                           float x2, float y2, long durationMs) {
        if (android.os.Build.VERSION.SDK_INT < 34) return false;
        Path p = new Path();
        p.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) p.lineTo(x2, y2);
        GestureDescription g = new GestureDescription.Builder()
                .setDisplayId(displayId)
                .addStroke(new GestureDescription.StrokeDescription(
                        p, 0, Math.max(1, durationMs)))
                .build();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Boolean> ok = new AtomicReference<>(false);
        markAgentAction(durationMs + 500);
        boolean dispatched = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) {
                ok.set(true); latch.countDown();
            }
            @Override public void onCancelled(GestureDescription gd) {
                latch.countDown();
            }
        }, null);
        if (!dispatched) return false;
        try { latch.await(durationMs + 2000, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return ok.get();
    }

    AccessibilityNodeInfo findByTextOnDisplay(int displayId, String needle) {
        String low = needle.toLowerCase();
        AccessibilityNodeInfo fallback = null;
        for (AccessibilityNodeInfo root : rootsForDisplay(displayId)) {
            ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
            q.add(root);
            int guard = 0;
            while (!q.isEmpty() && guard++ < 4000) {
                AccessibilityNodeInfo n = q.poll();
                CharSequence t = n.getText();
                CharSequence d = n.getContentDescription();
                boolean hit = (t != null && t.toString().toLowerCase().contains(low))
                        || (d != null && d.toString().toLowerCase().contains(low));
                if (hit) {
                    if (n.isClickable()) return n;
                    if (fallback == null) fallback = n;
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i);
                    if (c != null) q.add(c);
                }
            }
            if (fallback != null) return fallback;
        }
        return fallback;
    }

    Bitmap screenshotBitmap() throws Exception {
        return screenshotBitmap(Display.DEFAULT_DISPLAY);
    }

    Bitmap screenshotBitmap(int displayId) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Bitmap> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        takeScreenshot(displayId, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult sr) {
                try {
                    Bitmap bmp = Bitmap.wrapHardwareBuffer(sr.getHardwareBuffer(), sr.getColorSpace());
                    if (bmp == null) throw new Exception("null bitmap");
                    result.set(bmp.copy(Bitmap.Config.ARGB_8888, false));
                } catch (Exception e) { error.set(e); }
                latch.countDown();
            }
            @Override public void onFailure(int code) {
                error.set(new Exception("takeScreenshot failed code " + code));
                latch.countDown();
            }
        });
        if (!latch.await(5, TimeUnit.SECONDS)) throw new Exception("screenshot timeout");
        if (error.get() != null) throw error.get();
        return result.get();
    }

    byte[] screenshotJpeg() throws Exception {
        return screenshotJpeg(1000, 70, null, null, null, null);
    }

    byte[] screenshotJpegDisplay(int displayId, int maxWidth, int quality)
            throws Exception {
        return jpegFromBitmap(screenshotBitmap(displayId), maxWidth, quality);
    }

    /** JPEG screenshot with optional crop (device coords, clamped to the
     *  screen, reversed corners normalised) then downscale to max width
     *  (never upscale) at the given quality. Crop-then-shrink lets a chess
     *  board region ship far fewer bytes than the full 1000/q70 frame. */
    byte[] screenshotJpeg(int maxWidth, int quality,
                          Integer x1, Integer y1, Integer x2, Integer y2) throws Exception {
        Bitmap soft = screenshotBitmap();
        int sw = soft.getWidth(), sh = soft.getHeight();
        if (x1 != null || y1 != null || x2 != null || y2 != null) {
            int cx1 = clamp(x1 == null ? 0 : x1, 0, sw - 1);
            int cy1 = clamp(y1 == null ? 0 : y1, 0, sh - 1);
            int cx2 = clamp(x2 == null ? sw : x2, 1, sw);
            int cy2 = clamp(y2 == null ? sh : y2, 1, sh);
            if (cx2 < cx1) { int t = cx1; cx1 = cx2; cx2 = t; }
            if (cy2 < cy1) { int t = cy1; cy1 = cy2; cy2 = t; }
            if (cx2 - cx1 < 1) cx2 = Math.min(sw, cx1 + 1);
            if (cy2 - cy1 < 1) cy2 = Math.min(sh, cy1 + 1);
            soft = Bitmap.createBitmap(soft, cx1, cy1, cx2 - cx1, cy2 - cy1);
        }
        int w = clamp(maxWidth, 50, 4000);
        if (soft.getWidth() > w) {
            int h = Math.max(1, (int) ((long) soft.getHeight() * w / soft.getWidth()));
            soft = Bitmap.createScaledBitmap(soft, w, h, true);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        soft.compress(Bitmap.CompressFormat.JPEG, clamp(quality, 10, 95), bos);
        return bos.toByteArray();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Encode an already-captured bitmap as a downscaled JPEG (stream frames). */
    byte[] jpegFromBitmap(Bitmap soft, int maxWidth, int quality) {
        int w = clamp(maxWidth, 50, 4000);
        Bitmap out = soft;
        if (out.getWidth() > w) {
            int h = Math.max(1, (int) ((long) out.getHeight() * w / out.getWidth()));
            out = Bitmap.createScaledBitmap(out, w, h, true);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.JPEG, clamp(quality, 10, 95), bos);
        return bos.toByteArray();
    }
}
