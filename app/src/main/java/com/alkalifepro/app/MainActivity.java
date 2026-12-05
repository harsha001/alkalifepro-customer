package com.alkalifepro.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;

public class MainActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.contains("wa.me") || url.contains("whatsapp")
                        || url.startsWith("mailto:") || url.startsWith("tel:")
                        || url.startsWith("intent:")) {
                    openExternal(url);
                    return true;
                }
                return false;
            }
        });
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    private void openExternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    public class Bridge {
        @JavascriptInterface
        public void openWhatsApp(final String phone, final String text) {
            runOnUiThread(new Runnable() {
                public void run() {
                    String enc;
                    try { enc = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20"); }
                    catch (Exception e) { enc = ""; }
                    String waUrl = "https://wa.me/" + phone + "?text=" + enc;
                    String[] pkgs = {"com.whatsapp", "com.whatsapp.w4b"};
                    for (String p : pkgs) {
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(waUrl));
                            i.setPackage(p);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(i);
                            return;
                        } catch (Exception ignored) {}
                    }
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(waUrl));
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    } catch (Exception ignored) {}
                }
            });
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
