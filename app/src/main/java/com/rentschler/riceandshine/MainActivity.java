package com.rentschler.riceandshine;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private static final int BG = 0xFFFBF8F3;
    private static final String BASE_URL = "file:///android_asset/index.html";
    private static final String RAW = "https://raw.githubusercontent.com/rentschlerm/rice-and-shine/main/app/src/main/assets/";
    private static final String APK_URL = "https://github.com/rentschlerm/rice-and-shine/releases/latest/download/RiceAndShine.apk";
    private static final String[] WEB_FILES = {"index.html", "recipes.js"};

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean ready = false;
    private volatile boolean usingCache = false;
    private volatile boolean webReady = false;
    private volatile boolean nativeAvailable = false;
    private volatile boolean installing = false;
    private long lastCheck = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        if (Build.VERSION.SDK_INT >= 23) {
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        }

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient());
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setBackgroundColor(BG);
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        loadBest();
        checkForUpdates();
    }

    /* ---------------- content loading ---------------- */

    private File webDir() { return new File(getFilesDir(), "web"); }

    private int versionOf(String json, String key) {
        try { return new JSONObject(json).optInt(key, 0); } catch (Exception e) { return 0; }
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) { return readAll(in); } catch (Exception e) { return null; }
    }

    private String readFile(File f) {
        try (InputStream in = new FileInputStream(f)) { return readAll(in); } catch (Exception e) { return null; }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private int bundledWeb() { String v = readAsset("version.json"); return v == null ? 0 : versionOf(v, "web"); }

    private int cachedWeb() {
        String v = readFile(new File(webDir(), "version.json"));
        if (v == null) return 0;
        if (versionOf(v, "native") > installedVersion()) return 0; // needs a newer app shell
        for (String f : WEB_FILES) if (!new File(webDir(), f).exists()) return 0;
        return versionOf(v, "web");
    }

    private int installedVersion() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) { return 0; }
    }

    private int currentWeb() { return Math.max(bundledWeb(), cachedWeb()); }

    /** Loads downloaded content if it is newer than the built-in copy, otherwise the built-in copy. */
    private void loadBest() {
        ready = false;
        webReady = false;
        if (cachedWeb() > bundledWeb()) {
            String html = readFile(new File(webDir(), "index.html"));
            String js = readFile(new File(webDir(), "recipes.js"));
            if (html != null && js != null) {
                usingCache = true;
                // Inline the recipes so the page keeps the same address (and the same saved data).
                html = html.replace("<script src=\"recipes.js\"></script>", "<script>" + js + "\n</script>");
                web.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", BASE_URL);
                ui.postDelayed(watchdog, 8000);
                return;
            }
        }
        usingCache = false;
        web.loadUrl(BASE_URL);
    }

    /** If downloaded content never says it's ready, throw it away and use the built-in app. */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!ready && usingCache) {
                deleteDir(webDir());
                usingCache = false;
                web.loadUrl(BASE_URL);
            }
        }
    };

    private static void deleteDir(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) { if (f.isDirectory()) deleteDir(f); else f.delete(); }
        d.delete();
    }

    /* ---------------- update check ---------------- */

    private static String fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        try (InputStream in = c.getInputStream()) {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            return readAll(in);
        } finally { c.disconnect(); }
    }

    private void checkForUpdates() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 20 * 60 * 1000) return;
        lastCheck = now;
        new Thread(() -> {
            try {
                String t = "?t=" + System.currentTimeMillis();
                String vjson = fetch(RAW + "version.json" + t);
                int remoteWeb = versionOf(vjson, "web");
                int remoteNative = versionOf(vjson, "native");
                if (remoteNative > installedVersion()) {
                    nativeAvailable = true;
                    notifyPage();
                    return; // new web content may need the new app shell
                }
                if (remoteWeb > currentWeb()) {
                    String html = fetch(RAW + "index.html" + t);
                    String js = fetch(RAW + "recipes.js" + t);
                    if (html.length() < 10000 || !html.contains("Rice &amp; Shine") || !js.contains("const R")) return;
                    File tmp = new File(getFilesDir(), "web_tmp");
                    deleteDir(tmp);
                    tmp.mkdirs();
                    write(new File(tmp, "index.html"), html);
                    write(new File(tmp, "recipes.js"), js);
                    write(new File(tmp, "version.json"), vjson);
                    deleteDir(webDir());
                    if (tmp.renameTo(webDir())) { webReady = true; notifyPage(); }
                }
            } catch (Exception ignored) { /* offline or GitHub unreachable: try again later */ }
        }).start();
    }

    private static void write(File f, String s) throws Exception {
        try (OutputStream o = new FileOutputStream(f)) { o.write(s.getBytes(StandardCharsets.UTF_8)); }
    }

    private void notifyPage() {
        ui.post(() -> web.evaluateJavascript("window.onUpdateState&&window.onUpdateState()", null));
    }

    /* ---------------- in-app APK install ---------------- */

    private void installApk() {
        if (installing) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
            startActivity(i);
            ui.post(() -> web.evaluateJavascript("toast('Allow installs for Rice & Shine, then tap Update again')", null));
            return;
        }
        installing = true;
        new Thread(() -> {
            PackageInstaller.Session session = null;
            try {
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int id = pi.createSession(params);
                session = pi.openSession(id);
                HttpURLConnection c = (HttpURLConnection) new URL(APK_URL).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("app.apk", 0, -1)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    session.fsync(out);
                } finally { c.disconnect(); }
                Intent cb = new Intent(this, InstallReceiver.class);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                PendingIntent pend = PendingIntent.getBroadcast(this, id, cb, flags);
                session.commit(pend.getIntentSender());
                session.close();
            } catch (Exception e) {
                if (session != null) session.abandon();
                ui.post(() -> web.evaluateJavascript("toast('Update failed — check your internet and try again')", null));
            } finally {
                installing = false;
            }
        }).start();
    }

    /* ---------------- JS bridge ---------------- */

    /** Android.vibrate(ms|"a,b,c"), keepAwake(bool), ready(), updateInfo(), installUpdate(), reloadApp() */
    class Bridge {
        @JavascriptInterface
        public void vibrate(String pattern) {
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v == null) return;
                String[] parts = pattern.replaceAll("[\\[\\]\\s]", "").split(",");
                if (parts.length == 1) {
                    long ms = Long.parseLong(parts[0]);
                    if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
                    else v.vibrate(ms);
                } else {
                    long[] t = new long[parts.length + 1];
                    for (int i = 0; i < parts.length; i++) t[i + 1] = Long.parseLong(parts[i]);
                    if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(t, -1));
                    else v.vibrate(t, -1);
                }
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void keepAwake(final boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public void ready() { ready = true; }

        @JavascriptInterface
        public String updateInfo() {
            return "{\"nativeAvailable\":" + nativeAvailable + ",\"webReady\":" + webReady
                    + ",\"web\":" + currentWeb() + ",\"native\":" + installedVersion() + "}";
        }

        @JavascriptInterface
        public void installUpdate() { runOnUiThread(MainActivity.this::installApk); }

        @JavascriptInterface
        public void reloadApp() { runOnUiThread(MainActivity.this::loadBest); }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onResume() { super.onResume(); web.onResume(); checkForUpdates(); }
}
