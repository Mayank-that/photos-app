package com.mayank.experiences;

import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks GitHub every 15s while the app is open and swaps in a new index.html. */
public class Updater {
    // GitHub Pages has no hourly request limit (the GitHub API allows only 60/hour). A unique ?t= skips the CDN cache.
    static final String SRC = "https://mayank-that.github.io/photos-app/index.html";
    final MainActivity a;
    volatile boolean running = false;
    Thread t;

    Updater(MainActivity a) { this.a = a; }

    synchronized void start() {
        if (running) return;
        running = true;
        t = new Thread(new Runnable() { public void run() { loop(); } });
        t.start();
    }

    void stop() { running = false; }

    void loop() {
        while (running) {
            try { check(); } catch (Exception ignored) {}
            for (int i = 0; i < 15 && running; i++) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
        }
    }

    void check() throws Exception {
        android.content.SharedPreferences p = a.getSharedPreferences("upd", 0);
        String etag = p.getString("etag2", null);
        HttpURLConnection c = (HttpURLConnection) new URL(SRC + "?t=" + System.currentTimeMillis()).openConnection();
        c.setRequestProperty("User-Agent", "UnforgettableExperiences-Android");
        c.setUseCaches(false);
        if (etag != null) c.setRequestProperty("If-None-Match", etag);
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        int code = c.getResponseCode();
        if (code != 200) { c.disconnect(); return; }
        String html = MainActivity.readAll(c.getInputStream());
        String newTag = c.getHeaderField("ETag");
        c.disconnect();
        if (html.length() < 1000 || !html.contains("<html")) return;
        File f = new File(a.getFilesDir(), "index.html");
        String old = f.exists() ? MainActivity.readAll(new java.io.FileInputStream(f)) : null;
        if (newTag != null) p.edit().putString("etag2", newTag).apply();
        if (html.equals(old)) return;
        if (old == null) {
            String bundled = MainActivity.readAll(a.getAssets().open("index.html"));
            if (html.equals(bundled)) { write(f, html); return; }
        }
        write(f, html);
        a.ui.post(new Runnable() { public void run() { a.reloadIfIdle(); } });
    }

    static void write(File f, String s) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        o.write(s.getBytes("UTF-8"));
        o.close();
        tmp.renameTo(f);
    }
}
