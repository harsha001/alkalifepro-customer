package com.alkalifepro.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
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
                if (u.startsWith("http://") || u.startsWith("https://")) { openExternal(u); return true; }
                return false;
            }
        });
        setContentView(web);
        String html = readAsset("index.html");
        web.loadDataWithBaseURL("https://alkalife-pro.web.app/", html, "text/html", "utf-8", null);
        requestNotifPermission();
        scheduleOrderChecks();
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
        public void sharePdf(final String html, final String jobName) {
            runOnUiThread(new Runnable() {
                public void run() {
                    shareWeb = new WebView(MainActivity.this);
                    shareWeb.setWebViewClient(new WebViewClient() {
                        @Override
                        public void onPageFinished(WebView view, String url) {
                            view.postDelayed(new Runnable() {
                                public void run() { exportAndShare(view, jobName); }
                            }, 350);
                        }
                    });
                    shareWeb.loadDataWithBaseURL("https://alkalife-pro.web.app/", html, "text/html", "utf-8", null);
                }
            });
        }
    }

    private void exportAndShare(final WebView view, final String jobName) {
        try {
            final String name = (jobName == null || jobName.isEmpty())
                ? "ALKALIFE_PRO_Invoice" : jobName.replaceAll("[^A-Za-z0-9._-]", "_");
            final PrintDocumentAdapter adapter = view.createPrintDocumentAdapter(name);
            final PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build();
            final java.io.File dir = new java.io.File(getExternalFilesDir(null), "invoices");
            if (!dir.exists()) dir.mkdirs();
            final java.io.File outFile = new java.io.File(dir, name + ".pdf");
            adapter.onLayout(null, attrs, null, new PrintDocumentAdapter.LayoutResultCallback() {
                @Override
                public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                    try {
                        final ParcelFileDescriptor pfd = ParcelFileDescriptor.open(outFile,
                            ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE);
                        adapter.onWrite(new PageRange[]{PageRange.ALL_PAGES}, pfd, new CancellationSignal(),
                            new PrintDocumentAdapter.WriteResultCallback() {
                                @Override
                                public void onWriteFinished(PageRange[] pages) {
                                    try { pfd.close(); } catch (Exception ignored) {}
                                    shareFile(outFile);
                                }
                                @Override
                                public void onWriteFailed(CharSequence error) {
                                    try { pfd.close(); } catch (Exception ignored) {}
                                    toast("Could not create the invoice PDF.");
                                }
                            });
                    } catch (Exception e) { toast("Could not create the invoice PDF."); }
                }
                @Override
                public void onLayoutFailed(CharSequence error) { toast("Could not create the invoice PDF."); }
            }, null);
        } catch (Throwable t) { toast("Could not create the invoice PDF."); }
    }

    private void shareFile(java.io.File f) {
        try {
            Uri uri = (Build.VERSION.SDK_INT >= 24)
                ? androidx.core.content.FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", f)
                : Uri.fromFile(f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/pdf");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_TEXT, "Invoice from ALKALIFE PRO. Tap the Pay button in the PDF to pay via UPI.");
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            try { Intent wa = new Intent(send); wa.setPackage("com.whatsapp"); startActivity(wa); return; } catch (Exception e) {}
            try { Intent wab = new Intent(send); wab.setPackage("com.whatsapp.w4b"); startActivity(wab); return; } catch (Exception e) {}
            Intent chooser = Intent.createChooser(send, "Share invoice");
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(chooser);
        } catch (Throwable t) { toast("Could not share the invoice."); }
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
