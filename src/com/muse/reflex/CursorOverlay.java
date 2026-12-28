package com.muse.reflex;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.LinearGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** Static flame cursor shown where Muse taps (10.64).
 *  Normal tap = flame arrow; tap on a clickable/link/button/text field
 *  = flame hand, fingertip at the tap point. No animation: drawn once,
 *  unmoving. Disappears only after 1 minute idle, or on hide(). */
final class CursorOverlay {
    static volatile long lastShowAt = 0;
    static volatile int showCount = 0;
    static volatile boolean visible = false;
    static volatile boolean lastHand = false;
    static volatile int measuredFps = 0; // static: no frames
    static final long IDLE_HIDE_MS = 60 * 1000L;
    private static CursorView view;
    private static WindowManager wm;
    private static WindowManager.LayoutParams lp;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final Runnable IDLE_HIDE = () -> hideNow();

    private CursorOverlay() {}

    static boolean enabled(Context ctx) {
        return ServerService.prefBool(ctx, "cursor_overlay", true);
    }

    static void show(Context ctx, float x, float y, boolean click) {
        show(ctx, x, y, click, false);
    }

    static void show(final Context ctx, final float x, final float y,
                     final boolean click, final boolean hand) {
        if (ctx == null || !enabled(ctx)) return;
        final Context app = ctx.getApplicationContext();
        UI.post(() -> {
            try {
                if (!enabled(app)) { hideNow(); return; }
                ensure(app);
                if (view == null) return;
                lastShowAt = System.currentTimeMillis();
                showCount++;
                visible = true;
                lastHand = hand;
                view.hand = hand;
                view.setAlpha(1f);
                view.setVisibility(View.VISIBLE);
                place(x, y); // instant, no movement animation
                view.invalidate(); // one static draw
                // Disappear only after 1 minute idle; each show resets it.
                UI.removeCallbacks(IDLE_HIDE);
                UI.postDelayed(IDLE_HIDE, IDLE_HIDE_MS);
            } catch (Throwable ignored) {}
        });
    }

    static void hide() {
        UI.post(() -> {
            UI.removeCallbacks(IDLE_HIDE);
            hideNow();
        });
    }

    private static void hideNow() {
        try {
            visible = false;
            if (view != null) view.setVisibility(View.GONE);
        } catch (Throwable ignored) {}
    }

    private static void place(float x, float y) {
        lp.x = Math.round(x) - CursorView.TIP;
        lp.y = Math.round(y) - CursorView.TIP;
        try { wm.updateViewLayout(view, lp); } catch (Throwable ignored) {}
    }

    private static void ensure(Context app) {
        if (view != null) return;
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        view = new CursorView(app);
        int size = CursorView.SIZE;
        lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = -size; lp.y = -size;
        wm.addView(view, lp);
    }

    static final class CursorView extends View {
        static final int SIZE = 200;
        static final int TIP = 88; // tip of flame = tap point
        private final Paint bmpPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG
                        | Paint.DITHER_FLAG);
        private final Paint flamePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap custom;
        private long customMtime = -1;
        private Bitmap handBmp;
        private long handMtime = -1;
        volatile boolean hand = false;
        private final Context appCtx;

        CursorView(Context c) {
            super(c);
            appCtx = c.getApplicationContext();
            // Flame bitmaps are embedded in the APK (assets/cursor/) so the
            // cursor can never break when files in Download are moved.
            // A PNG in Download still overrides the embedded one.
            custom = loadAsset(c, "cursor/reflex-cursor.png");
            handBmp = loadAsset(c, "cursor/reflex-cursor-hand.png");
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(1.25f); // vibrant but smooth edges
            float[] m = cm.getArray();
            m[0] *= 1.12f; m[6] *= 1.12f; m[12] *= 1.12f;
            bmpPaint.setColorFilter(new ColorMatrixColorFilter(cm));
        }

        private static Bitmap loadAsset(Context c, String name) {
            try (java.io.InputStream in = c.getAssets().open(name)) {
                return BitmapFactory.decodeStream(in);
            } catch (Throwable ignored) { return null; }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            try {
                java.io.File file = new java.io.File("/sdcard/Download/reflex-cursor.png");
                long mt = file.exists() ? file.lastModified() : 0;
                if (mt != customMtime) {
                    // Download PNG overrides; when absent/removed, keep or
                    // restore the embedded bitmap (never null it out).
                    if (mt > 0) {
                        Bitmap b = BitmapFactory.decodeFile(file.getAbsolutePath());
                        if (b != null) custom = b;
                    } else if (customMtime > 0 || custom == null) {
                        custom = loadAsset(appCtx, "cursor/reflex-cursor.png");
                    }
                    customMtime = mt;
                }
            } catch (Throwable ignored) {}
            try {
                java.io.File hf = new java.io.File(
                        "/sdcard/Download/reflex-cursor-hand.png");
                long hm = hf.exists() ? hf.lastModified() : 0;
                if (hm != handMtime) {
                    if (hm > 0) {
                        Bitmap b = BitmapFactory.decodeFile(hf.getAbsolutePath());
                        if (b != null) handBmp = b;
                    } else if (handMtime > 0 || handBmp == null) {
                        handBmp = loadAsset(appCtx,
                                "cursor/reflex-cursor-hand.png");
                    }
                    handMtime = hm;
                }
            } catch (Throwable ignored) {}
            if (hand && handBmp != null) {
                // Fingertip at x=107/512 of the square, y=0 = tap point.
                float s = 64f; // small, Mac-cursor-like
                float left = TIP - 0.209f * s;
                RectF dst = new RectF(left, TIP, left + s, TIP + s);
                canvas.drawBitmap(handBmp, null, dst, bmpPaint);
            } else if (custom != null) {
                float s = 64f; // small, Mac-cursor-like
                RectF dst = new RectF(TIP, TIP, TIP + s, TIP + s);
                canvas.drawBitmap(custom, null, dst, bmpPaint);
            } else {
                // Static fallback flame, drawn once, no flicker.
                float cx = TIP + 30, baseY = TIP + 62, w = 50, h = 98;
                Path p = new Path();
                p.moveTo(cx - w / 2, baseY);
                p.cubicTo(cx - w / 2, baseY - h * 0.45f,
                        cx - w * 0.18f, baseY - h * 0.72f, cx, baseY - h);
                p.cubicTo(cx + w * 0.22f, baseY - h * 0.70f,
                        cx + w / 2, baseY - h * 0.42f, cx + w / 2, baseY);
                p.quadTo(cx, baseY + h * 0.10f, cx - w / 2, baseY);
                p.close();
                flamePaint.setShader(new LinearGradient(cx, baseY, cx, baseY - h,
                        new int[]{0xF2FF6D00, 0xE6FFA000, 0x88FFD54F},
                        null, Shader.TileMode.CLAMP));
                canvas.drawPath(p, flamePaint);
            }
        }
    }
}
