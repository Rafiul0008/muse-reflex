package com.muse.reflex;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;

public class PanelActivity extends Activity {
    public static PanelActivity instance;
    private WebView web;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean sound = true;
    private final Runnable tick = new Runnable() {
        public void run() {
            try {
                if (web != null) {
                    web.evaluateJavascript("(function(){var want=" + (sound ? "false" : "true") +
                        ";document.querySelectorAll('video').forEach(function(v){if(v.muted!==want)v.muted=want;" +
                        "if(v.paused&&!v.ended&&v.readyState>2){var p=v.play();if(p&&p.catch)p.catch(function(){});}});" +
                        "var b=document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button');if(b)b.click();})()", null);
                }
            } catch (Throwable ignored) {}
            handler.postDelayed(this, 3000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instance = this;
        sound = getIntent().getBooleanExtra("sound", true);
        String url = getIntent().getStringExtra("url");

        WindowManager.LayoutParams lp = getWindow().getAttributes();
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        lp.width = (int) (dm.widthPixels * 0.42);
        lp.height = (int) (dm.heightPixels * 0.92);
        lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        lp.dimAmount = 0f;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                  | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        getWindow().setAttributes(lp);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF111111);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new android.webkit.WebViewClient());
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(0xFFFFFFFF);
        close.setBackgroundColor(0x88000000);
        close.setPadding(24, 8, 24, 8);
        close.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2);
        clp.gravity = Gravity.TOP | Gravity.END;
        root.addView(close, clp);

        setContentView(root);
        if (url != null) web.loadUrl(url);
        handler.postDelayed(tick, 1500);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        sound = intent.getBooleanExtra("sound", true);
        String url = intent.getStringExtra("url");
        if (url != null && web != null) web.loadUrl(url);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(tick);
        if (instance == this) instance = null;
        if (web != null) { web.loadUrl("about:blank"); web.destroy(); }
        super.onDestroy();
    }
}
