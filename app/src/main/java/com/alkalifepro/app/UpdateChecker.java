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
    static final long CHECK_EVERY_MS = 3L * 60 * 60 * 1000; // at most every 3h

    public static void check(final Activity act) {
        try {
            SharedPreferences p = act.getSharedPreferences("alk_update", Context.MODE_PRIVATE);
            long last = p.getLong("lastCheck", 0);
            if (System.currentTimeMillis() - last < CHECK_EVERY_MS) return;
            p.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}

        new Thread(new Runnable() {
            public void run() {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(API_LATEST).openConnection();
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    if (c.getResponseCode() != 200) { c.disconnect(); return; }
                    BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    c.disconnect();

                    JSONObject rel = new JSONObject(sb.toString());
                    String tag = rel.optString("tag_name", ""); // e.g. v2.43
                    int latest = parseBuild(tag);
                    if (latest <= 0 || latest <= BuildConfig.VERSION_CODE) return;

                    String flavor = BuildConfig.FLAVOR; // customer / owner / supplier
                    String url = "";
                    JSONArray assets = rel.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.optJSONObject(i);
                            if (a == null) continue;
                            String nm = a.optString("name", "").toLowerCase();
                            if (nm.contains(flavor) && nm.endsWith(".apk")) {
                                url = a.optString("browser_download_url", "");
                                break;
                            }
                        }
                    }
                    if (url.length() == 0) return;
                    promptUpdate(act, latest, url);
                } catch (Throwable ignored) {}
            }
        }).start();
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
                    new AlertDialog.Builder(act)
                        .setTitle("Update available")
                        .setMessage("A newer version of the ALKALIFE PRO app is available. Update now?")
                        .setCancelable(true)
                        .setPositiveButton("Update", new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) { downloadAndInstall(act, url); }
                        })
                        .setNegativeButton("Later", null)
                        .show();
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
