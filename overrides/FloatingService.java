package com.floattube.app;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public class FloatingService extends Service {
    private static final String HOME = "https://m.youtube.com/";
    private static final String STOP = "com.floattube.app.STOP";

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private FrameLayout root, content, videoHolder;
    private LinearLayout bar;
    private View resizeGrip, dragStrip;
    private TextView title;
    private WebView web;
    private WebChromeClient.CustomViewCallback videoCallback;
    private boolean videoMode, full;
    private int oldX, oldY, oldW, oldH;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(1, notification());
        if (root == null) createWindow();
        return START_NOT_STICKY;
    }

    private Notification notification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel("ft_player", "FloatTube",
                    NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(c);
            b = new Notification.Builder(this, "ft_player");
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, FloatingService.class).setAction(STOP),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("FloatTube يعمل")
                .setContentText("اضغط للإغلاق")
                .setContentIntent(stop).build();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return m;
    }

    @SuppressLint({"ClickableViewAccessibility", "SetJavaScriptEnabled"})
    private void createWindow() {
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics s = screen();
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        // Medium floating window close to the size shown in the user's car-screen photo.
        int w = clamp((int) (s.widthPixels * 0.40f), dp(240), dp(440));
        int h = Math.max(dp(150), w * 9 / 16 + dp(36));
        lp = new WindowManager.LayoutParams(w, h, type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        // Keep the overlay focusable so WebView search/login fields can open the keyboard.
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = dp(12);
        lp.y = dp(40);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF202020);

        bar.addView(button("‹", v -> {
            if (videoCallback != null) hideVideo();
            else if (web != null && web.canGoBack()) web.goBack();
        }));
        bar.addView(button("⌂", v -> { if (web != null) web.loadUrl(HOME); }));
        title = new TextView(this);
        title.setText("اسحب لتحريك النافذة");
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        title.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    dx = lp.x - e.getRawX(); dy = lp.y - e.getRawY();
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    DisplayMetrics m = screen();
                    lp.x = clamp((int)(e.getRawX() + dx), 0, m.widthPixels - lp.width);
                    lp.y = clamp((int)(e.getRawY() + dy), 0, m.heightPixels - lp.height);
                    wm.updateViewLayout(root, lp);
                    return true;
                }
                return e.getAction() == MotionEvent.ACTION_UP;
            }
        });
        bar.addView(title, new LinearLayout.LayoutParams(0, dp(40), 1));
        bar.addView(button("⛶", v -> toggleFull()));
        bar.addView(button("✕", v -> stopSelf()));

        content = new FrameLayout(this);
        videoHolder = new FrameLayout(this);
        videoHolder.setBackgroundColor(Color.BLACK);
        videoHolder.setVisibility(View.GONE);
        createWebView(HOME);
        content.addView(videoHolder, new FrameLayout.LayoutParams(-1, -1));

        column.addView(bar, new LinearLayout.LayoutParams(-1, dp(40)));
        column.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));

        resizeGrip = new TextView(this);
        ((TextView) resizeGrip).setText("◢");
        ((TextView) resizeGrip).setTextColor(0xCCFFFFFF);
        ((TextView) resizeGrip).setTextSize(18);
        ((TextView) resizeGrip).setGravity(Gravity.RIGHT | Gravity.BOTTOM);
        resizeGrip.setOnTouchListener(new View.OnTouchListener() {
            float x, y; int startW, startH;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    x = e.getRawX(); y = e.getRawY(); startW = lp.width; startH = lp.height;
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    DisplayMetrics m = screen();
                    lp.width = clamp(startW + (int)(e.getRawX()-x), dp(220), m.widthPixels);
                    lp.height = lp.width * 9 / 16;
                    wm.updateViewLayout(root, lp);
                    return true;
                }
                return true;
            }
        });
        root.addView(resizeGrip, new FrameLayout.LayoutParams(dp(28), dp(28),
                Gravity.RIGHT | Gravity.BOTTOM));

        // A nearly invisible top-edge handle keeps the video itself visually clean.
        dragStrip = new View(this);
        dragStrip.setBackgroundColor(Color.TRANSPARENT);
        dragStrip.setAlpha(0.01f);
        dragStrip.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    dx = lp.x - e.getRawX(); dy = lp.y - e.getRawY(); moved = false;
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    if (Math.abs(e.getRawX() + dx - lp.x) + Math.abs(e.getRawY() + dy - lp.y) > dp(3)) moved = true;
                    if (moved) {
                        DisplayMetrics m = screen();
                        lp.x = clamp((int)(e.getRawX()+dx), 0, m.widthPixels-lp.width);
                        lp.y = clamp((int)(e.getRawY()+dy), 0, m.heightPixels-lp.height);
                        wm.updateViewLayout(root, lp);
                    }
                    return true;
                }
                return true;
            }
        });
        root.addView(dragStrip, new FrameLayout.LayoutParams(-1, dp(18), Gravity.TOP));
        dragStrip.setVisibility(View.GONE);

        wm.addView(root, lp);
    }

    private TextView button(String text, View.OnClickListener listener) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(21); t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(listener);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return t;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(v, Math.max(min, max)));
    }

    private void toggleFull() {
        full = !full;
        if (full) {
            oldX = lp.x; oldY = lp.y; oldW = lp.width; oldH = lp.height;
            lp.x = 0; lp.y = 0;
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        } else {
            lp.x = oldX; lp.y = oldY; lp.width = oldW; lp.height = oldH;
        }
        wm.updateViewLayout(root, lp);
    }

    private void setFocusableWindow(boolean focus) {
        boolean now = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
        if (focus == now) return;
        if (focus) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        else {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            InputMethodManager imm = (InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if (root != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        }
        wm.updateViewLayout(root, lp);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView(String url) {
        web = new WebView(this);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadsImagesAutomatically(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String scheme = r.getUrl().getScheme();
                return !"https".equals(scheme) && !"http".equals(scheme);
            }
            @Override public void onPageFinished(WebView v, String u) {
                v.evaluateJavascript(Scripts.PAGE, null);
                // When the user starts a video, request the WebView fullscreen video surface.
                v.evaluateJavascript("(function(){if(window.__ftAutoFs)return;window.__ftAutoFs=1;" +
                        "document.addEventListener('play',function(e){var x=e.target;" +
                        "if(x&&x.tagName==='VIDEO'&&x.requestFullscreen){" +
                        "try{var p=x.requestFullscreen();if(p&&p.catch)p.catch(function(){});}catch(_){}}},true);})();", null);
                CookieManager.getInstance().flush();
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                if (videoCallback != null) hideVideo();
                content.removeView(v);
                v.destroy();
                createWebView(HOME);
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                if (videoCallback != null) { callback.onCustomViewHidden(); return; }
                videoCallback = callback;
                videoHolder.removeAllViews();
                videoHolder.addView(view, new FrameLayout.LayoutParams(-1, -1));
                videoHolder.setVisibility(View.VISIBLE);
                // The WebView page must not remain above the actual fullscreen video surface.
                // Keeping it INVISIBLE (rather than removing it) preserves playback/session state.
                web.setVisibility(View.INVISIBLE);
                videoHolder.bringToFront();
                videoMode = true;
                bar.setVisibility(View.GONE);
                resizeGrip.setVisibility(View.GONE);
                dragStrip.setVisibility(View.GONE);
                root.setBackgroundColor(Color.TRANSPARENT);
                content.setBackgroundColor(Color.TRANSPARENT);
            }
            @Override public void onHideCustomView() { hideVideo(); }
        });

        content.addView(web, 0, new FrameLayout.LayoutParams(-1, -1));
        web.requestFocus(View.FOCUS_DOWN);
        web.loadUrl(url);
    }

    private void hideVideo() {
        if (videoCallback == null) return;
        videoHolder.removeAllViews();
        videoHolder.setVisibility(View.GONE);
        if (web != null) web.setVisibility(View.VISIBLE);
        WebChromeClient.CustomViewCallback callback = videoCallback;
        videoCallback = null;
        videoMode = false;
        bar.setVisibility(View.VISIBLE);
        resizeGrip.setVisibility(View.VISIBLE);
        dragStrip.setVisibility(View.GONE);
        root.setBackgroundColor(Color.BLACK);
        content.setBackgroundColor(Color.BLACK);
        callback.onCustomViewHidden();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (web != null && level >= TRIM_MEMORY_RUNNING_LOW && !videoMode) {
            web.freeMemory();
        }
    }

    @Override public void onDestroy() {
        if (root != null) {
            if (videoCallback != null) hideVideo();
            CookieManager.getInstance().flush();
            wm.removeView(root);
            if (web != null) {
                content.removeView(web);
                web.stopLoading();
                web.destroy();
            }
            root = null;
        }
        super.onDestroy();
    }
}
