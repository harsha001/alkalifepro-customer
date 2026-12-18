package com.alkalifepro.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class UpdateChecker {
    static final String API_LATEST =
        "https://api.github.com/repos/harsha001/alkalifepro-customer/releases/latest";
    static final String REPO = "https://github.com/harsha001/alkalifepro-customer";
    static final long MIN_GAP_MS = 60L * 1000; // don't re-check within 1 minute
    static long lastCheck = 0;
    static boolean dialogOpen = false;

    /** Call every time the app comes to the screen (onResume). */
    public static void check(final Activity act) {
        long now = System.currentTimeMillis();
        if (dialogOpen || now - lastCheck < MIN_GAP_MS) return;
        lastCheck = now;

        new Thread(new Runnable() {
            public void run() {
                try {
                    String flavor = BuildConfig.FLAVOR; // customer / owner / supplier
                    String tag = latestTagViaRedirect();
                    String url = "";
                    if (tag.length() > 0) {
                        url = REPO + "/releases/download/" + tag + "/ALKALIFE-PRO-" + flavor + ".apk";
                    } else {
                        String[] r = latestViaApi(flavor);
                        tag = r[0]; url = r[1];
                    }
                    int latest = parseBuild(tag);
                    if (latest <= 0 || url.length() == 0) return;
                    // versions.json says which build each app last really changed in.
                    // Only prompt if THIS app changed after the installed build.
                    int needed = neededVersion(flavor);
                    if (needed < 0) needed = latest;          // older releases without versions.json
                    if (needed <= BuildConfig.VERSION_CODE) return;
                    promptUpdate(act, latest, url);
                } catch (Throwable ignored) {}
            }
        }).start();
    }

    static int neededVersion(String flavor) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(REPO + "/releases/latest/download/versions.json").openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            if (c.getResponseCode() != 200) { c.disconnect(); return -1; }
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            c.disconnect();
            JSONObject v = new JSONObject(sb.toString()).optJSONObject(flavor);
            return v == null ? -1 : v.optInt("version", -1);
        } catch (Throwable t) { return -1; }
    }

    // github.com/<repo>/releases/latest redirects to .../releases/tag/vX.Y (no API rate limit).
    static String latestTagViaRedirect() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(REPO + "/releases/latest").openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("HEAD");
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            c.disconnect();
            if (code >= 300 && code < 400 && loc != null && loc.contains("/tag/")) {
                return loc.substring(loc.lastIndexOf("/tag/") + 5).trim();
            }
        } catch (Throwable ignored) {}
        return "";
    }

    static String[] latestViaApi(String flavor) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(API_LATEST).openConnection();
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) { c.disconnect(); return new String[]{"", ""}; }
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            c.disconnect();
            JSONObject rel = new JSONObject(sb.toString());
            String tag = rel.optString("tag_name", "");
            JSONArray assets = rel.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String nm = a.optString("name", "").toLowerCase();
                    if (nm.contains(flavor) && nm.endsWith(".apk"))
                        return new String[]{tag, a.optString("browser_download_url", "")};
                }
            }
        } catch (Throwable ignored) {}
        return new String[]{"", ""};
    }

    static int parseBuild(String tag) {
        try {
            // tag like "v2.43" -> 43
            String t = tag.replace("v", "");
            int dot = t.lastIndexOf('.');
            String num = dot >= 0 ? t.substring(dot + 1) : t;
            return Integer.parseInt(num.trim());
        } catch (Exception e) { return 0; }
    }

    static void promptUpdate(final Activity act, final int latest, final String url) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() {
                try {
                    if (act.isFinishing()) return;
                    if (dialogOpen) return;
                    dialogOpen = true;
                    AlertDialog d = new AlertDialog.Builder(act)
                        .setTitle("Update available")
                        .setMessage("A new version of the ALKALIFE PRO app is ready (version 2." + latest
                            + "; you have 2." + BuildConfig.VERSION_CODE + ").\n\nUpdate now to get the latest changes.")
                        .setCancelable(false)
                        .setPositiveButton("Update", new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) { dialogOpen = false; downloadAndInstall(act, url); }
                        })
                        .setNegativeButton("Later", new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) { dialogOpen = false; }
                        })
                        .create();
                    d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                        public void onDismiss(android.content.DialogInterface x) { dialogOpen = false; }
                    });
                    d.show();
                } catch (Throwable ignored) {}
            }
        });
    }

    static void downloadAndInstall(final Activity act, final String url) {
        android.widget.Toast.makeText(act, "Downloading update…", android.widget.Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                try {
                    File dir = new File(act.getExternalFilesDir(null), "updates");
                    if (!dir.exists()) dir.mkdirs();
                    final File apk = new File(dir, "update.apk");

                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(60000);
                    InputStream in = c.getInputStream();
                    FileOutputStream out = new FileOutputStream(apk);
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                    out.close();
                    in.close();
                    c.disconnect();

                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        public void run() { install(act, apk); }
                    });
                } catch (Throwable t) {
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        public void run() {
                            android.widget.Toast.makeText(act, "Update download failed. Try again later.", android.widget.Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    static void install(Activity act, File apk) {
        try {
            Uri uri;
            if (Build.VERSION.SDK_INT >= 24) {
                uri = FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", apk);
            } else {
                uri = Uri.fromFile(apk);
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            act.startActivity(i);
        } catch (Throwable t) {
            android.widget.Toast.makeText(act, "Could not open installer.", android.widget.Toast.LENGTH_LONG).show();
        }
    }
}
