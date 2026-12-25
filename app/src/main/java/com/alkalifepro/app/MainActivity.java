package com.alkalifepro.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebSettings;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.ValueCallback;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

public class MainActivity extends Activity {
    private WebView web;
    private WebView printWeb;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQ = 10001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback callback) {
                // ask Android for location the first time a page wants it (delivery route / share location)
                if (Build.VERSION.SDK_INT >= 23
                        && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED
                        && checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
                    geoOrigin = origin; geoCallback = callback;
                    try { requestPermissions(new String[]{"android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"}, 20003); }
                    catch (Exception e) { callback.invoke(origin, false, false); geoCallback = null; }
                    return;
                }
                callback.invoke(origin, true, false);
            }
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams params) {
                if (filePathCallback != null) { filePathCallback.onReceiveValue(null); }
                filePathCallback = cb;
                Intent intent;
                try { intent = params.createIntent(); }
                catch (Exception e) {
                    intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("image/*");
                }
                try {
                    startActivityForResult(Intent.createChooser(intent, "Select payment screenshot"), FILE_CHOOSER_REQ);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (u.startsWith("tel:")) { openDial(u); return true; }
                if (u.startsWith("upi:")) { openUpi(u); return true; }
                if (u.startsWith("whatsapp:") || u.contains("wa.me/") || u.contains("api.whatsapp.com")) { openWhatsApp(u); return true; }
                if (u.startsWith("http://") || u.startsWith("https://")) { openExternal(u); return true; }
                return false;
            }
        });
        setContentView(web);
        String html = readAsset("index.html");
        web.loadDataWithBaseURL("https://alkalife-pro.web.app/", html, "text/html", "utf-8", null);
        requestNotifPermission();
        scheduleOrderChecks();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Check GitHub for a newer version every time the app is opened / brought back.
        UpdateChecker.check(this);
    }

    private void scheduleOrderChecks() {
        try {
            androidx.work.WorkManager.getInstance(getApplicationContext())
                .enqueueUniqueWork("alk_order_checks",
                    androidx.work.ExistingWorkPolicy.KEEP, OrderWorker.next());
        } catch (Throwable ignored) {}
    }

    private void requestNotifPermission() {
        java.util.ArrayList<String> req = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.POST_NOTIFICATIONS");
        }
        if ("customer".equals(BuildConfig.FLAVOR) && Build.VERSION.SDK_INT >= 23
                && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.ACCESS_FINE_LOCATION");
        }
        if (!req.isEmpty()) {
            try { requestPermissions(req.toArray(new String[0]), 20002); } catch (Exception ignored) {}
        }
    }


    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQ) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                String dataString = data.getDataString();
                if (dataString != null) {
                    results = new Uri[]{ Uri.parse(dataString) };
                } else if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    private void openDial(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private void openExternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private void openWhatsApp(String url) {
        // Pull out digits (phone) and any ?text= so we can open WhatsApp directly.
        String phone = "";
        String text = "";
        try {
            Uri uri = Uri.parse(url);
            String t = uri.getQueryParameter("text");
            if (t != null) text = t;
            String path = uri.getPath();
            if (path != null) path = path.replaceAll("[^0-9]", "");
            String qPhone = uri.getQueryParameter("phone");
            if (qPhone != null) qPhone = qPhone.replaceAll("[^0-9]", "");
            phone = (qPhone != null && !qPhone.isEmpty()) ? qPhone : (path == null ? "" : path);
        } catch (Exception ignored) {}
        Intent in = new Intent(Intent.ACTION_VIEW);
        String deep = "https://wa.me/" + phone;
        if (!text.isEmpty()) {
            try { deep += "?text=" + java.net.URLEncoder.encode(text, "UTF-8"); } catch (Exception ignored) {}
        }
        in.setData(Uri.parse(deep));
        in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (startInWhatsApp(in)) return;
        try { startActivity(in); } catch (Exception e) { toast("WhatsApp is not installed."); }
    }

    private void openUpi(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            Intent chooser = Intent.createChooser(i, "Pay with");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(chooser);
        } catch (Exception e) {
            runOnUiThread(new Runnable() {
                public void run() {
                    android.widget.Toast.makeText(MainActivity.this,
                        "No UPI app found. Install GPay, PhonePe or Paytm.",
                        android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private String geoOrigin = null;
    private android.webkit.GeolocationPermissions.Callback geoCallback = null;

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 20003 && geoCallback != null) {
            boolean ok = false;
            for (int r : grantResults) if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            try { geoCallback.invoke(geoOrigin, ok, false); } catch (Throwable t) { }
            geoCallback = null;
        }
    }

    static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private void deliverGeo(String id, String url, String lat, String lng) {
        final String js = "window.__linkResolved&&window.__linkResolved(" + q(id) + "," + q(url) + "," + q(lat) + "," + q(lng) + ")";
        runOnUiThread(new Runnable() { public void run() { try { web.evaluateJavascript(js, null); } catch (Throwable t) { } } });
    }

    // One hidden browser at a time loads a map link; Google Maps puts the pin's @lat,lng into the address once loaded.
    private final java.util.ArrayDeque<String[]> geoQueue = new java.util.ArrayDeque<>();
    private boolean geoBusy = false;

    private void queueWebResolve(String id, String url, String original) {
        geoQueue.add(new String[]{id, url, original});
        pumpGeo();
    }

    private void pumpGeo() {
        if (geoBusy) return;
        final String[] job = geoQueue.poll();
        if (job == null) return;
        geoBusy = true;
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final long start = android.os.SystemClock.uptimeMillis();
        final String[][] pageLL = new String[1][];
        final WebView g;
        try {
            g = new WebView(this);
            WebSettings gs = g.getSettings();
            gs.setJavaScriptEnabled(true);
            gs.setDomStorageEnabled(true);
            gs.setUserAgentString(DESKTOP_UA);
            g.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    String u = r.getUrl().toString();
                    return !(u.startsWith("http://") || u.startsWith("https://")); // never jump to another app
                }
                @Override
                public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                    // the hidden map page crashed: drop it without taking the app down
                    try { ((android.view.ViewGroup) v.getParent()).removeView(v); } catch (Throwable t) { }
                    try { v.destroy(); } catch (Throwable t) { }
                    return true;
                }
            });
            android.view.ViewGroup root = (android.view.ViewGroup) web.getParent();
            root.addView(g, 0, new android.view.ViewGroup.LayoutParams(800, 800)); // behind the app, never visible
            g.loadUrl(job[1]);
        } catch (Throwable t) {
            geoBusy = false;
            deliverGeo(job[0], job[1], "", "");
            pumpGeo();
            return;
        }
        h.postDelayed(new Runnable() {
            public void run() {
                String u = null;
                try { u = g.getUrl(); } catch (Throwable t) { }
                String[] ll = findLatLng(u);
                if (ll == null && pageLL[0] != null) ll = pageLL[0];
                long waited = android.os.SystemClock.uptimeMillis() - start;
                if (ll == null && waited > 4000) {
                    try {
                        g.evaluateJavascript("(function(){try{var a=window.APP_INITIALIZATION_STATE;if(a&&a[0]&&a[0][0])return a[0][0].join(',');}catch(e){}"
                            + "try{var m=document.querySelector('meta[property=\"og:image\"],meta[itemprop=\"image\"]');if(m)return 'IMG '+m.content;}catch(e){}return '';})()",
                            new ValueCallback<String>() {
                                public void onReceiveValue(String v) {
                                    if (v == null) return;
                                    v = v.replace("\"", "");
                                    if (v.startsWith("IMG ")) { String[] r = findLatLng(v); if (r != null) pageLL[0] = r; return; }
                                    String[] p = v.split(",");
                                    if (p.length >= 3) {
                                        try {
                                            double lo = Double.parseDouble(p[1]), la = Double.parseDouble(p[2]);
                                            if (inIndia(la, lo)) pageLL[0] = new String[]{p[2], p[1]};
                                        } catch (Throwable t) { }
                                    }
                                }
                            });
                    } catch (Throwable t) { }
                }
                if (ll == null && waited < 35000) { h.postDelayed(this, 900); return; }
                try { ((android.view.ViewGroup) g.getParent()).removeView(g); } catch (Throwable t) { }
                try { g.stopLoading(); g.destroy(); } catch (Throwable t) { }
                geoBusy = false;
                deliverGeo(job[0], u == null ? job[1] : u, ll == null ? "" : ll[0], ll == null ? "" : ll[1]);
                pumpGeo();
            }
        }, 1500);
    }

    private static String q(String v) {
        if (v == null) v = "";
        return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ").replace("<", "\\u003c") + "\"";
    }

    // Finds a pin's latitude/longitude in a Google Maps address or page (India only, to avoid false matches).
    private static boolean inIndia(double la, double lo) { return la > 6 && la < 37 && lo > 68 && lo < 98; }

    private static String[] findLatLng(String s) {
        if (s == null) return null;
        if (s.length() > 800000) s = s.substring(0, 800000);
        s = s.replace("%2C", ",").replace("%2c", ",").replace("%40", "@").replace("%21", "!").replace("\\u0026", "&").replace("&amp;", "&");
        String[] pats = {
            "!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)",
            "[?&](?:q|query|ll|destination|daddr|center|sll|markers)=(?:[^&\\d-]{0,20})?(-?\\d+\\.\\d+)\\s*,\\s*(-?\\d+\\.\\d+)",
            "@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)",
            "\\[null,null,(-?\\d+\\.\\d{4,}),(-?\\d+\\.\\d{4,})\\]"
        };
        for (String p : pats) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(p).matcher(s);
            while (m.find()) {
                try {
                    double la = Double.parseDouble(m.group(1)), lo = Double.parseDouble(m.group(2));
                    if (inIndia(la, lo)) return new String[]{m.group(1), m.group(2)};
                } catch (Throwable t) { }
            }
        }
        // Google Maps page: APP_INITIALIZATION_STATE=[[[distance,lng,lat]  (note: longitude first)
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("APP_INITIALIZATION_STATE=\\[\\[\\[(-?\\d+\\.?\\d*),(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)\\]").matcher(s);
        if (m.find()) {
            try {
                double lo = Double.parseDouble(m.group(2)), la = Double.parseDouble(m.group(3));
                if (inIndia(la, lo)) return new String[]{m.group(3), m.group(2)};
            } catch (Throwable t) { }
        }
        return null;
    }

    public class Bridge {
        // Follows a short Google Maps link (maps.app.goo.gl) to find the pin's coordinates.
        // Answers in JS: window.__linkResolved(id, finalUrl, lat, lng) — lat/lng are "" when not found.
        @JavascriptInterface
        public void resolveLink(final String id, final String link) {
            new Thread(new Runnable() {
                public void run() {
                    String url = link, lat = "", lng = "";
                    try {
                        for (int hop = 0; hop < 8; hop++) {
                            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                            c.setInstanceFollowRedirects(false);
                            c.setConnectTimeout(10000);
                            c.setReadTimeout(10000);
                            c.setRequestProperty("User-Agent", DESKTOP_UA);
                            c.setRequestProperty("Accept-Language", "en-IN,en");
                            int code = c.getResponseCode();
                            String loc = c.getHeaderField("Location");
                            if (code >= 300 && code < 400 && loc != null) {
                                url = new java.net.URL(new java.net.URL(url), loc).toString();
                                c.disconnect();
                                String[] ll = findLatLng(url);
                                if (ll != null) { lat = ll[0]; lng = ll[1]; break; }
                                continue;
                            }
                            String[] ll = findLatLng(url);
                            if (ll == null && code == 200) {
                                InputStream in = c.getInputStream();
                                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                                byte[] buf = new byte[8192]; int n;
                                while ((n = in.read(buf)) > 0 && bo.size() < 600000) bo.write(buf, 0, n);
                                in.close();
                                ll = findLatLng(bo.toString("UTF-8"));
                            }
                            c.disconnect();
                            if (ll != null) { lat = ll[0]; lng = ll[1]; }
                            break;
                        }
                    } catch (Throwable t) { }
                    if (lat.length() == 0) {
                        // Not in the address or page: open it like a browser and wait for Google Maps to show the pin.
                        final String startUrl = (url != null && url.startsWith("http")) ? url : link;
                        runOnUiThread(new Runnable() { public void run() { queueWebResolve(id, startUrl, link); } });
                        return;
                    }
                    deliverGeo(id, url, lat, lng);
                }
            }).start();
        }

        @JavascriptInterface
        public void savePdf(final String html, final String jobName) {
            runOnUiThread(new Runnable() {
                public void run() {
                    printWeb = new WebView(MainActivity.this);
                    printWeb.setWebViewClient(new WebViewClient() {
                        @Override
                        public void onPageFinished(WebView view, String url) {
                            try {
                                PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                                String name = (jobName == null || jobName.isEmpty()) ? "ALKALIFE PRO Invoice" : jobName;
                                PrintDocumentAdapter adapter = view.createPrintDocumentAdapter(name);
                                pm.print(name, adapter, new PrintAttributes.Builder().build());
                            } catch (Exception ignored) {}
                        }
                    });
                    printWeb.loadDataWithBaseURL("https://alkalife-pro.web.app/", html, "text/html", "utf-8", null);
                }
            });
        }

        @JavascriptInterface
        public void dial(final String number) {
            runOnUiThread(new Runnable() {
                public void run() { openDial("tel:" + number); }
            });
        }

        @JavascriptInterface
        public void setMyId(final String phone) {
            try { getSharedPreferences("alk_notify", MODE_PRIVATE).edit().putString("myId", phone == null ? "" : phone).apply(); } catch (Exception ignored) {}
        }

        // Sign-in token for the background order checks (database now needs a login).
        @JavascriptInterface
        public void setAuth(final String refreshToken) {
            try {
                String rt = refreshToken == null ? "" : refreshToken;
                SharedPreferences.Editor e = getSharedPreferences("alk_notify", MODE_PRIVATE).edit();
                if (!rt.equals(getSharedPreferences("alk_notify", MODE_PRIVATE).getString("rt", ""))) e.putString("idt", "").putLong("idtExp", 0);
                e.putString("rt", rt).apply();
            } catch (Exception ignored) {}
        }

        // Any file (e.g. the GST Excel sheet): write it, then share with the normal share sheet.
        @JavascriptInterface
        public void shareFile(final String base64, final String filename, final String mime, final String caption) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        java.io.File out = writeFile(base64, filename);
                        Uri uri = fileUri(out);
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType(mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        if (caption != null && !caption.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, caption);
                        send.setClipData(android.content.ClipData.newRawUri("file", uri));
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        Intent chooser = Intent.createChooser(send, "Share " + out.getName());
                        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(chooser);
                    } catch (Throwable t) { toast("Could not share the file."); }
                }
            });
        }

        // Open a file in an app that can show it (Excel, Google Sheets, WPS...); share sheet if none.
        @JavascriptInterface
        public void openFile(final String base64, final String filename, final String mime) {
            runOnUiThread(new Runnable() {
                public void run() {
                    java.io.File out;
                    try { out = writeFile(base64, filename); } catch (Throwable t) { toast("Could not save the file."); return; }
                    Uri uri = fileUri(out);
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri, mime);
                        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(i);
                    } catch (android.content.ActivityNotFoundException e) {
                        toast("No app to open Excel files — choose where to send it.");
                        shareFile(base64, filename, mime, "");
                    } catch (Throwable t) { toast("Could not open the file."); }
                }
            });
        }

        // Share a PDF we already have (e.g. the sticker) to WhatsApp, falling back to the share sheet.
        @JavascriptInterface
        public void sharePdfFile(final String base64, final String filename, final String caption) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
                        java.io.File dir = new java.io.File(getExternalFilesDir(null), "updates");
                        if (!dir.exists()) dir.mkdirs();
                        String fn = (filename == null || filename.isEmpty()) ? "sticker.pdf" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                        if (!fn.toLowerCase().endsWith(".pdf")) fn = fn + ".pdf";
                        java.io.File out = new java.io.File(dir, fn);
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
                        fos.write(bytes);
                        fos.close();
                        shareJid = null;
                        sendPdf(out, caption);
                    } catch (Throwable t) {
                        android.widget.Toast.makeText(MainActivity.this, "Could not share the PDF.", android.widget.Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void savePdfFile(final String base64, final String filename) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
                        java.io.File dir = new java.io.File(getExternalFilesDir(null), "updates");
                        if (!dir.exists()) dir.mkdirs();
                        String fn = (filename == null || filename.isEmpty()) ? "sticker.pdf" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                        if (!fn.toLowerCase().endsWith(".pdf")) fn = fn + ".pdf";
                        java.io.File out = new java.io.File(dir, fn);
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
                        fos.write(bytes);
                        fos.close();
                        Uri uri = (Build.VERSION.SDK_INT >= 24)
                            ? androidx.core.content.FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", out)
                            : Uri.fromFile(out);
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri, "application/pdf");
                        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(i);
                    } catch (Throwable t) {
                        android.widget.Toast.makeText(MainActivity.this, "Could not open the PDF.", android.widget.Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void setReminderAt(final String millis) {
            try {
                long v = 0;
                try { v = (long) Double.parseDouble(millis); } catch (Exception e) { v = 0; }
                getSharedPreferences("alk_notify", MODE_PRIVATE).edit().putLong("reminderAt", v).apply();
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void pay(final String upiUrl) {
            runOnUiThread(new Runnable() {
                public void run() { openUpi(upiUrl); }
            });
        }

        // Share a ready-made PDF (built in the page) straight into one WhatsApp chat.
        @JavascriptInterface
        public void sharePdfFileTo(final String base64, final String filename, final String caption, final String phone) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
                        java.io.File dir = new java.io.File(getExternalFilesDir(null), "updates");
                        if (!dir.exists()) dir.mkdirs();
                        String fn = (filename == null || filename.isEmpty()) ? "invoice.pdf" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                        if (!fn.toLowerCase().endsWith(".pdf")) fn = fn + ".pdf";
                        java.io.File out = new java.io.File(dir, fn);
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
                        fos.write(bytes);
                        fos.close();
                        String p = phone == null ? "" : phone.replaceAll("[^0-9]", "");
                        shareJid = p.length() >= 10 ? p + "@s.whatsapp.net" : null;
                        sendPdf(out, caption);
                    } catch (Throwable t) {
                        android.widget.Toast.makeText(MainActivity.this, "Could not share the PDF.", android.widget.Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void shareText(final String text) {
            runOnUiThread(new Runnable() {
                public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
                    send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (startInWhatsApp(send)) return;
                    try {
                        Intent chooser = Intent.createChooser(send, "Share invoice");
                        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(chooser);
                    } catch (Throwable t) { toast("Could not open share."); }
                }
            });
        }
    }

    private String shareJid = null;

    private java.io.File writeFile(String base64, String filename) throws java.io.IOException {
        byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
        java.io.File dir = new java.io.File(getExternalFilesDir(null), "invoices");
        if (!dir.exists()) dir.mkdirs();
        String fn = (filename == null || filename.isEmpty()) ? "file.bin" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
        java.io.File out = new java.io.File(dir, fn);
        java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
        fos.write(bytes);
        fos.close();
        return out;
    }

    private Uri fileUri(java.io.File f) {
        return (Build.VERSION.SDK_INT >= 24)
            ? androidx.core.content.FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", f)
            : Uri.fromFile(f);
    }

    private void sendPdf(java.io.File f, String caption) {
        try {
            Uri uri = (Build.VERSION.SDK_INT >= 24)
                ? androidx.core.content.FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", f)
                : Uri.fromFile(f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/pdf");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            if (caption != null && !caption.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, caption);
            send.setClipData(android.content.ClipData.newRawUri("invoice", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            if (shareJid != null) { send.putExtra("jid", shareJid); shareJid = null; }
            if (startInWhatsApp(send)) return;
            Intent chooser = Intent.createChooser(send, "Share invoice");
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(chooser);
        } catch (Throwable t) { toast("Could not share the invoice."); }
    }

    // Launch WhatsApp by exact component so Android doesn't ask which WhatsApp
    // (Dual Messenger / work profile) to use.
    private boolean startInWhatsApp(Intent base) {
        String[] pkgs = {"com.whatsapp", "com.whatsapp.w4b"};
        for (String pkg : pkgs) {
            try {
                Intent i = new Intent(base);
                i.setPackage(pkg);
                java.util.List<android.content.pm.ResolveInfo> l = getPackageManager().queryIntentActivities(i, 0);
                for (android.content.pm.ResolveInfo r : l) {
                    if (r.activityInfo != null && pkg.equals(r.activityInfo.packageName)) {
                        i.setClassName(pkg, r.activityInfo.name);
                        startActivity(i);
                        return true;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            public void run() { android.widget.Toast.makeText(MainActivity.this, msg, android.widget.Toast.LENGTH_LONG).show(); }
        });
    }

    private String readAsset(String name) {
        try {
            InputStream is = getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            return bo.toString("UTF-8");
        } catch (Exception e) {
            return "<h1>Error loading app</h1>";
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
