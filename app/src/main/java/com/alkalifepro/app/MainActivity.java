package com.alkalifepro.app;

import android.app.Activity;
import android.content.Context;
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
    private WebView shareWeb;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQ = 10001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 21) { try { WebView.enableSlowWholeDocumentDraw(); } catch (Throwable ignored) {} }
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

    public class Bridge {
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

        @JavascriptInterface
        public void sharePdf(final String html, final String name, final String caption) {
            runOnUiThread(new Runnable() {
                public void run() { shareJid = null; startSharePdf(html, name, caption); }
            });
        }

        // Same, but opens WhatsApp straight into this number's chat (e.g. "919876543210").
        @JavascriptInterface
        public void sharePdfTo(final String html, final String name, final String caption, final String phone) {
            runOnUiThread(new Runnable() {
                public void run() {
                    String p = phone == null ? "" : phone.replaceAll("[^0-9]", "");
                    shareJid = p.length() >= 10 ? p + "@s.whatsapp.net" : null;
                    startSharePdf(html, name, caption);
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

    private boolean shareDone = true;
    private String shareJid = null;

    private void startSharePdf(String html, final String name, final String caption) {
        if (!shareDone) { toast("Already preparing the invoice PDF…"); return; }
        shareDone = false;
        toast("Preparing invoice PDF…");
        removeShareWeb();
        shareWeb = new WebView(MainActivity.this);
        shareWeb.setBackgroundColor(android.graphics.Color.WHITE);
        // Attach it BEHIND the app (index 0) so Android actually renders it.
        android.view.ViewGroup root = (android.view.ViewGroup) findViewById(android.R.id.content);
        root.addView(shareWeb, 0, new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        final WebView view = shareWeb;
        view.setWebViewClient(new WebViewClient() {
            boolean started = false;
            @Override
            public void onPageFinished(WebView v, String url) {
                if (started) return;
                started = true;
                view.postDelayed(new Runnable() { public void run() { makePdfAndShare(view, name, caption); } }, 700);
            }
        });
        view.loadDataWithBaseURL("https://alkalife-pro.web.app/", html, "text/html", "utf-8", null);
        // Safety net: if nothing finished in 15s, draw the page instead.
        view.postDelayed(new Runnable() { public void run() {
            if (!shareDone) drawPdfAndShare(view, invoiceFile(name), caption);
        }}, 15000);
    }

    private java.io.File invoiceFile(String name) {
        String fn = (name == null || name.isEmpty()) ? "Invoice" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        java.io.File dir = new java.io.File(getExternalFilesDir(null), "invoices");
        if (!dir.exists()) dir.mkdirs();
        return new java.io.File(dir, "ALKALIFE_PRO_" + fn + ".pdf");
    }

    private void removeShareWeb() {
        try {
            if (shareWeb != null && shareWeb.getParent() != null)
                ((android.view.ViewGroup) shareWeb.getParent()).removeView(shareWeb);
        } catch (Throwable ignored) {}
    }

    private void finishShare(java.io.File f, String caption) {
        if (shareDone) return;
        shareDone = true;
        sendPdf(f, caption);
        final WebView old = shareWeb;
        web.postDelayed(new Runnable() { public void run() {
            try { if (old != null && old.getParent() != null) ((android.view.ViewGroup) old.getParent()).removeView(old); } catch (Throwable ignored) {}
        }}, 3000);
    }

    private void makePdfAndShare(final WebView view, String name, final String caption) {
        if (shareDone) return;
        final java.io.File out = invoiceFile(name);
        // Step 1 (8s budget): print engine -> real PDF with clickable Pay link.
        view.postDelayed(new Runnable() { public void run() {
            if (!shareDone) drawPdfAndShare(view, out, caption);
        }}, 8000);
        try {
            PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 600, 600))
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build();
            PrintDocumentAdapter adapter = view.createPrintDocumentAdapter("ALKALIFE_PRO_Invoice");
            new android.print.PdfPrint(attrs).print(adapter, out, new android.print.PdfPrint.Callback() {
                public void onSuccess(java.io.File f) {
                    runOnUiThread(new Runnable() { public void run() {
                        if (out.length() > 0) finishShare(out, caption); else drawPdfAndShare(view, out, caption);
                    }});
                }
                public void onFailure(String reason) {
                    runOnUiThread(new Runnable() { public void run() { drawPdfAndShare(view, out, caption); }});
                }
            });
        } catch (Throwable t) {
            drawPdfAndShare(view, out, caption);
        }
    }

    // Fallback: draw the rendered invoice onto A4 PDF pages.
    private void drawPdfAndShare(WebView view, java.io.File out, String caption) {
        if (shareDone) return;
        try {
            int w = view.getWidth();
            if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
            int contentH = (int) (view.getContentHeight() * getResources().getDisplayMetrics().density);
            if (contentH <= 0) contentH = view.getHeight();
            final int pageW = 595, pageH = 842;           // A4 in points
            float scale = pageW / (float) w;
            int pages = Math.max(1, (int) Math.ceil(contentH * scale / pageH));
            // Lay the view out to its full height so the whole invoice is drawn.
            view.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(contentH, android.view.View.MeasureSpec.EXACTLY));
            view.layout(0, 0, w, contentH);
            android.graphics.pdf.PdfDocument doc = new android.graphics.pdf.PdfDocument();
            for (int p = 0; p < pages; p++) {
                android.graphics.pdf.PdfDocument.Page page = doc.startPage(
                    new android.graphics.pdf.PdfDocument.PageInfo.Builder(pageW, pageH, p + 1).create());
                android.graphics.Canvas c = page.getCanvas();
                c.drawColor(android.graphics.Color.WHITE);
                c.scale(scale, scale);
                c.translate(0, -p * pageH / scale);
                view.draw(c);
                doc.finishPage(page);
            }
            java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
            doc.writeTo(fos);
            fos.close();
            doc.close();
            finishShare(out, caption);
        } catch (Throwable t) {
            shareDone = true;
            removeShareWeb();
            toast("Could not create the invoice PDF.");
        }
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
