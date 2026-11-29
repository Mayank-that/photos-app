package com.mayank.experiences;

import android.webkit.JavascriptInterface;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;

/** Native helpers: network calls without CORS limits, and Google Photos -> Cloudinary transfers. */
public class Bridge {
    final MainActivity a;
    Bridge(MainActivity a) { this.a = a; }

    static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

    void reply(String id, int status, String body) {
        a.js("window.__native && window.__native(" + q(id) + "," + status + "," + q(body) + ")");
    }

    @JavascriptInterface public String version() { return "9"; }

    @JavascriptInterface public String nativeLog() { synchronized (MainActivity.class) { return MainActivity.LOG.toString(); } }

    /** Downloads a newer APK and opens the Android installer for it. */
    @JavascriptInterface public void installUpdate(final String id, final String url) {
        new Thread(new Runnable() { public void run() {
            try {
                if (android.os.Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                    android.content.Intent s = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + a.getPackageName()));
                    s.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    a.startActivity(s);
                    reply(id, 2, "permission");
                    return;
                }
                File f = ApkProvider.apk(a);
                f.getParentFile().mkdirs();
                HttpURLConnection d = openFollow(url, "{}");
                if (d.getResponseCode() != 200) { reply(id, 0, "download " + d.getResponseCode()); return; }
                InputStream in = d.getInputStream();
                OutputStream o = new BufferedOutputStream(new FileOutputStream(f));
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                o.close(); in.close(); d.disconnect();
                android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW);
                i.setDataAndType(android.net.Uri.parse("content://com.mayank.experiences.apk/update.apk"), "application/vnd.android.package-archive");
                i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
                reply(id, 200, "ok");
            } catch (Throwable e) { reply(id, 0, String.valueOf(e.getMessage())); }
        }}).start();
    }

    volatile String watchId;

    /** Polls the Google Photos picker session natively and jumps back to the app as soon as the user taps Done. */
    @JavascriptInterface public void watchPicker(final String sessionUrl, final String token) {
        final String my = sessionUrl + "#" + System.nanoTime();
        watchId = my;
        MainActivity.log("watch start");
        new Thread(new Runnable() { public void run() {
            long end = System.currentTimeMillis() + 45 * 60 * 1000L;
            while (my.equals(watchId) && System.currentTimeMillis() < end) {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(sessionUrl).openConnection();
                    c.setRequestProperty("Authorization", "Bearer " + token);
                    c.setConnectTimeout(15000); c.setReadTimeout(15000);
                    int code = c.getResponseCode();
                    if (code != 200) MainActivity.log("watch poll " + code);
                    if (code == 200) {
                        JSONObject j = new JSONObject(MainActivity.readAll(c.getInputStream()));
                        if (j.optBoolean("mediaItemsSet", false)) {
                            MainActivity.log("watch: picked, closing sheet");
                            c.disconnect();
                            watchId = null;
                            a.ui.post(new Runnable() { public void run() { a.closeInApp(); } });
                            try { Thread.sleep(1500); } catch (InterruptedException ie) {}
                            MainActivity.log("after close resumed=" + a.resumed);
                            if (!a.resumed) { MainActivity.log("bringToFront"); bringToFront(); }
                            a.js("window.__pickerDone && window.__pickerDone()");
                            return;
                        }
                    } else if (code == 401 || code == 404) { c.disconnect(); watchId = null; return; }
                    c.disconnect();
                } catch (Exception e) { MainActivity.log("watch error " + e.getMessage()); }
                try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
            }
        }}).start();
    }

    @JavascriptInterface public void stopWatch() { watchId = null; }

    @JavascriptInterface public void closeSheet() {
        a.ui.post(new Runnable() { public void run() { a.closeInApp(); } });
    }

    /** Opens a page in an in-app browser sheet (Custom Tab) so the user never leaves the app. */
    @JavascriptInterface public void openInApp(final String u) {
        a.ui.post(new Runnable() { public void run() { a.openInApp(u); } });
    }

    /** Brings the app back on top (closes the in-app browser sheet). */
    @JavascriptInterface public void bringToFront() {
        a.ui.post(new Runnable() { public void run() {
            android.content.Intent i = new android.content.Intent(a, MainActivity.class);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            a.startActivity(i);
        } });
    }

    @JavascriptInterface public void openUrl(String u) {
        final String url = u;
        a.ui.post(new Runnable() { public void run() { a.openExternal(url); } });
    }

    @JavascriptInterface public void toast(final String m) {
        a.ui.post(new Runnable() { public void run() { Toast.makeText(a, m, Toast.LENGTH_SHORT).show(); } });
    }

    @JavascriptInterface public void http(final String id, final String method, final String url, final String headers, final String body) {
        new Thread(new Runnable() { public void run() {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestMethod(method);
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                setHeaders(c, headers);
                if (body != null && body.length() > 0 && !"GET".equals(method)) {
                    c.setDoOutput(true);
                    OutputStream o = c.getOutputStream();
                    o.write(body.getBytes("UTF-8"));
                    o.close();
                }
                int code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                String text = in == null ? "" : MainActivity.readAll(in);
                reply(id, code, text);
            } catch (Exception e) {
                reply(id, 0, String.valueOf(e.getMessage()));
            } finally { if (c != null) c.disconnect(); }
        }}).start();
    }

    static void setHeaders(HttpURLConnection c, String headers) throws Exception {
        if (headers == null || headers.length() == 0) return;
        JSONObject h = new JSONObject(headers);
        Iterator<String> k = h.keys();
        while (k.hasNext()) { String n = k.next(); c.setRequestProperty(n, h.getString(n)); }
    }

    /** Opens a GET connection, following redirects by hand so the Authorization header survives. */
    static HttpURLConnection openFollow(String src, String headers) throws Exception {
        String url = src;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection d = (HttpURLConnection) new URL(url).openConnection();
            d.setInstanceFollowRedirects(false);
            d.setConnectTimeout(20000);
            d.setReadTimeout(120000);
            d.setRequestProperty("User-Agent", "UnforgettableExperiences-Android");
            if (hop == 0 || new URL(url).getHost().endsWith("googleusercontent.com") || new URL(url).getHost().endsWith("google.com")) setHeaders(d, headers);
            int c = d.getResponseCode();
            if (c >= 300 && c < 400 && d.getHeaderField("Location") != null) {
                url = new URL(new URL(url), d.getHeaderField("Location")).toString();
                d.disconnect();
                continue;
            }
            return d;
        }
        throw new Exception("too many redirects");
    }

    /** Downloads src (with headers) to a temp file, then uploads it as multipart "file" to dest with extra fields. */
    @JavascriptInterface public void transfer(final String id, final String src, final String srcHeaders,
                                              final String dest, final String fields, final String filename, final String mime) {
        new Thread(new Runnable() { public void run() {
            File tmp = null;
            String step = "download";
            try {
                tmp = File.createTempFile("ue_media_", ".bin", a.getCacheDir());
                HttpURLConnection d = openFollow(src, srcHeaders);
                int dc = d.getResponseCode();
                if (dc >= 400) {
                    InputStream es = d.getErrorStream();
                    String t = es == null ? "" : MainActivity.readAll(es);
                    d.disconnect();
                    reply(id, -dc, "DOWNLOAD " + dc + ": " + (t.length() > 400 ? t.substring(0, 400) : t));
                    return;
                }
                String ctype = d.getContentType();
                InputStream in = d.getInputStream();
                OutputStream fo = new BufferedOutputStream(new FileOutputStream(tmp));
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                fo.close(); in.close(); d.disconnect();
                if (tmp.length() == 0) { reply(id, -1, "DOWNLOAD empty file"); return; }

                step = "upload";
                String boundary = "----ue" + System.nanoTime();
                StringBuilder head = new StringBuilder();
                JSONObject f = new JSONObject(fields);
                Iterator<String> k = f.keys();
                while (k.hasNext()) {
                    String name = k.next();
                    head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(name).append("\"\r\n\r\n").append(f.getString(name)).append("\r\n");
                }
                String fn = filename == null || filename.length() == 0 ? "file" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                String mt = mime != null && mime.length() > 0 ? mime : (ctype != null ? ctype : "application/octet-stream");
                head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"").append(fn).append("\"\r\nContent-Type: ").append(mt).append("\r\n\r\n");
                byte[] hb = head.toString().getBytes("UTF-8");
                byte[] tb = ("\r\n--" + boundary + "--\r\n").getBytes("UTF-8");
                long total = hb.length + tmp.length() + tb.length;

                HttpURLConnection u = (HttpURLConnection) new URL(dest).openConnection();
                u.setDoOutput(true);
                u.setRequestMethod("POST");
                u.setConnectTimeout(20000);
                u.setReadTimeout(300000);
                u.setFixedLengthStreamingMode(total);
                u.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                OutputStream o = new BufferedOutputStream(u.getOutputStream());
                o.write(hb);
                FileInputStream fi = new FileInputStream(tmp);
                while ((n = fi.read(buf)) > 0) o.write(buf, 0, n);
                fi.close();
                o.write(tb);
                o.close();
                int code = u.getResponseCode();
                InputStream rs = code >= 400 ? u.getErrorStream() : u.getInputStream();
                String text = rs == null ? "" : MainActivity.readAll(rs);
                u.disconnect();
                reply(id, code, code >= 400 ? "UPLOAD " + code + ": " + text : text);
            } catch (Throwable e) {
                reply(id, 0, (step.equals("download") ? "DOWNLOAD" : "UPLOAD") + " error: " + e.getClass().getSimpleName() + " " + e.getMessage());
            } finally { if (tmp != null) tmp.delete(); }
        }}).start();
    }
}
