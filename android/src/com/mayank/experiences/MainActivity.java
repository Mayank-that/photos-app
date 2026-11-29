package com.mayank.experiences;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

public class MainActivity extends Activity {
    static final String BASE = "https://mayank-that.github.io/photos-app/";
    WebView web;
    Updater updater;
    final Handler ui = new Handler(Looper.getMainLooper());
    String pendingPayload;
    ValueCallback<Uri[]> fileCb;
    boolean sheetOpen = false, resumed = false;
    boolean pageReady = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0B0B0F"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(this), "Native");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i;
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    i = new Intent("android.provider.action.PICK_IMAGES");
                    i.putExtra("android.provider.extra.PICK_IMAGES_MAX", android.provider.MediaStore.getPickImagesMaxLimit());
                } else {
                    i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try { startActivityForResult(i, 77); } catch (Exception e) {
                    try { startActivityForResult(params.createIntent(), 77); } catch (Exception e2) { fileCb = null; return false; }
                }
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith(BASE) || u.startsWith("about:")) return false;
                openExternal(u);
                return true;
            }
            @Override
            public void onPageFinished(WebView v, String url) {
                pageReady = true;
                flushPayload();
            }
        });
        setContentView(web);
        loadApp();
        handleIntent(getIntent());
        updater = new Updater(this);
    }

    String readHtml() {
        try {
            File f = new File(getFilesDir(), "index.html");
            if (f.exists() && f.length() > 1000) return readAll(new FileInputStream(f));
        } catch (Exception ignored) {}
        try { return readAll(getAssets().open("index.html")); } catch (Exception e) { return "<h1>Error</h1>"; }
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        in.close();
        return o.toString("UTF-8");
    }

    void loadApp() {
        pageReady = false;
        web.loadDataWithBaseURL(BASE + "app", readHtml(), "text/html", "UTF-8", null);
    }

    void openExternal(String u) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    void openInApp(String u) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
            Bundle ex = new Bundle();
            ex.putBinder("android.support.customtabs.extra.SESSION", null);
            i.putExtras(ex);
            i.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", Color.parseColor("#0B0B0F"));
            i.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
            i.putExtra("androidx.browser.customtabs.extra.SHARE_STATE", 2);
            i.putExtra("android.support.customtabs.extra.ENABLE_URLBAR_HIDING", true);
            int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.9);
            i.putExtra("androidx.browser.customtabs.extra.INITIAL_ACTIVITY_HEIGHT_PX", h);
            i.putExtra("androidx.browser.customtabs.extra.ACTIVITY_HEIGHT_RESIZE_BEHAVIOR", 1);
            i.putExtra("androidx.browser.customtabs.extra.TOOLBAR_CORNER_RADIUS_DP", 16);
            startActivityForResult(i, 99);
            sheetOpen = true;
            log("sheet opened (taskId " + getTaskId() + ")");
        } catch (Exception e) { openExternal(u); }
    }

    /** Closes the in-app Google sheet we opened, without needing to start an activity from the background. */
    void closeInApp() {
        log("closeInApp: sheetOpen=" + sheetOpen + " resumed=" + resumed);
        try { finishActivity(99); log("finishActivity(99) called"); } catch (Exception e) { log("finishActivity error " + e); }
        sheetOpen = false;
    }

    static final StringBuilder LOG = new StringBuilder();
    static synchronized void log(String m) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + m + "\n";
        LOG.append(line);
        if (LOG.length() > 6000) LOG.delete(0, LOG.length() - 6000);
    }

    void js(final String code) {
        ui.post(new Runnable() { public void run() { web.evaluateJavascript(code, null); } });
    }

    void handleIntent(Intent it) {
        if (it == null) return;
        String p = it.getStringExtra("payload");
        if (p == null && it.getData() != null && "unforgettable".equals(it.getData().getScheme())) {
            p = it.getData().getQueryParameter("payload");
        }
        if (p != null) { pendingPayload = p; flushPayload(); }
    }

    void flushPayload() {
        if (pendingPayload == null || !pageReady) return;
        final String p = pendingPayload;
        pendingPayload = null;
        js("window.__onAuth && window.__onAuth(" + Bridge.q(p) + ")");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == 99) { log("sheet result " + res); sheetOpen = false; return; }
        if (req != 77) { super.onActivityResult(req, res, data); return; }
        if (fileCb == null) return;
        Uri[] out = null;
        if (res == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                out = new Uri[n];
                for (int k = 0; k < n; k++) out[k] = data.getClipData().getItemAt(k).getUri();
            } else if (data.getData() != null) {
                out = new Uri[]{ data.getData() };
            }
        }
        fileCb.onReceiveValue(out);
        fileCb = null;
    }

    @Override
    protected void onNewIntent(Intent it) {
        super.onNewIntent(it);
        setIntent(it);
        handleIntent(it);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        log("app resumed");
        if (updater != null) updater.start();
        if (pageReady) js("window.__onResume && window.__onResume()");
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        log("app paused");
        if (updater != null) updater.stop();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(window.__back && window.__back()) ? '1' : '0'", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v == null || !v.contains("1")) moveTaskToBack(true);
            }
        });
    }

    void reloadIfIdle() {
        if (fileCb != null) { ui.postDelayed(new Runnable() { public void run() { reloadIfIdle(); } }, 2000); return; }
        web.evaluateJavascript("(window.__busy && window.__busy()) ? '1' : '0'", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v != null && v.contains("1")) {
                    ui.postDelayed(new Runnable() { public void run() { reloadIfIdle(); } }, 2000);
                } else {
                    loadApp();
                }
            }
        });
    }
}
