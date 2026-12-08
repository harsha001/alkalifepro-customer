package com.alkalifepro.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class NotifyService extends Service {
    static final String API_KEY = "AIzaSyA6NcX9JIdzbZ03UGWjt0r-t1Ha4sGpurY";
    static final String PROJECT = "alkalife-pro";
    static final String CH_ALERT = "alk_alerts";
    static final String CH_SVC = "alk_service";
    static final long POLL_MS = 60000; // 60s
    static final String RUN_URL =
        "https://firestore.googleapis.com/v1/projects/" + PROJECT +
        "/databases/(default)/documents:runQuery?key=" + API_KEY;

    Handler handler;
    Runnable tick;
    boolean seeded = false;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        createChannels();
        startForeground(1, buildPersistent());
        handler = new Handler(Looper.getMainLooper());
        tick = new Runnable() {
            @Override public void run() {
                new Thread(new Runnable() { public void run() { try { poll(); } catch (Throwable ignored) {} } }).start();
                handler.postDelayed(tick, POLL_MS);
            }
        };
        handler.postDelayed(tick, 3000);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (handler != null && tick != null) handler.removeCallbacks(tick);
        super.onDestroy();
    }

    void createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel alert = new NotificationChannel(CH_ALERT, "Order alerts", NotificationManager.IMPORTANCE_HIGH);
            alert.enableVibration(true);
            alert.setVibrationPattern(new long[]{0, 300, 150, 300});
            nm.createNotificationChannel(alert);
            NotificationChannel svc = new NotificationChannel(CH_SVC, "Background service", NotificationManager.IMPORTANCE_MIN);
            svc.setShowBadge(false);
            nm.createNotificationChannel(svc);
        }
    }

    Notification buildPersistent() {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
            ? new Notification.Builder(this, CH_SVC) : new Notification.Builder(this);
        return b.setContentTitle("ALKALIFE PRO")
                .setContentText("Watching for new orders")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    void notify(String title, String text, int id) {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, id, i,
            PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
            ? new Notification.Builder(this, CH_ALERT) : new Notification.Builder(this).setPriority(Notification.PRIORITY_HIGH);
        Notification n = b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .build();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(id, n);
    }

    SharedPreferences prefs() { return getSharedPreferences("alk_notify", MODE_PRIVATE); }

    void poll() throws Exception {
        String flavor = BuildConfig.FLAVOR;
        boolean first = !prefs().getBoolean("seeded", false);
        if ("owner".equals(flavor)) {
            scan("orders", "createdAt", first, "New order", 1);
            scan("orders", "claimedAt", first, "Payment reported", 2);
            scan("supplierOrders", "acceptedAt", first, "Supplier accepted", 3);
        } else if ("supplier".equals(flavor)) {
            scan("supplierOrders", "sentAt", first, "New order from ALKALIFE PRO", 4);
        } else {
            scan("orders", "invoiceSentAt", first, "Invoice received", 5);
        }
        if (first) prefs().edit().putBoolean("seeded", true).apply();
    }

    // kind: 1 new order,2 paid,3 supplier accepted,4 supplier new,5 invoice
    void scan(String collection, String tsField, boolean first, String title, int kind) {
        String key = "ls_" + collection + "_" + tsField;
        double last = Double.longBitsToDouble(prefs().getLong(key, Double.doubleToLongBits(0)));
        if (first || last <= 0) {
            // seed to now so we don't notify for historical records
            double now = (double) System.currentTimeMillis();
            prefs().edit().putLong(key, Double.doubleToLongBits(now)).apply();
            return;
        }
        try {
            JSONArray docs = runQuery(collection, tsField, last);
            double maxTs = last;
            String myId = prefs().getString("myId", "");
            for (int i = 0; i < docs.length(); i++) {
                JSONObject doc = docs.optJSONObject(i);
                if (doc == null) continue;
                JSONObject d = doc.optJSONObject("document");
                if (d == null) continue;
                JSONObject f = d.optJSONObject("fields");
                if (f == null) continue;
                double ts = num(f, tsField);
                if (ts > maxTs) maxTs = ts;
                if (kind == 5) {
                    // customer: only notify for my own orders
                    String ph = str(f, "phone");
                    if (myId == null || myId.length() == 0 || !myId.equals(ph)) continue;
                }
                String body = bodyFor(kind, f);
                notify(title, body, (int) (System.currentTimeMillis() % 100000) + i);
            }
            if (maxTs > last) prefs().edit().putLong(key, Double.doubleToLongBits(maxTs)).apply();
        } catch (Throwable ignored) {}
    }

    String bodyFor(int kind, JSONObject f) {
        String co = str(f, "company");
        long boxes = (long) num(f, "boxes");
        switch (kind) {
            case 1: return co + " ordered " + boxes + " box" + (boxes == 1 ? "" : "es");
            case 2: return co + " reported a payment — please verify";
            case 3: return "Supplier accepted the order for " + co;
            case 4: return co + " — " + boxes + " box" + (boxes == 1 ? "" : "es") + ". Tap to accept.";
            case 5: return "Your invoice is ready. Tap to view and pay.";
        }
        return co;
    }

    JSONArray runQuery(String collection, String tsField, double afterTs) throws Exception {
        JSONObject fieldFilter = new JSONObject()
            .put("field", new JSONObject().put("fieldPath", tsField))
            .put("op", "GREATER_THAN")
            .put("value", new JSONObject().put("doubleValue", afterTs));
        JSONObject sq = new JSONObject()
            .put("from", new JSONArray().put(new JSONObject().put("collectionId", collection)))
            .put("where", new JSONObject().put("fieldFilter", fieldFilter))
            .put("orderBy", new JSONArray().put(new JSONObject()
                .put("field", new JSONObject().put("fieldPath", tsField))
                .put("direction", "ASCENDING")))
            .put("limit", 50);
        JSONObject body = new JSONObject().put("structuredQuery", sq);

        HttpURLConnection c = (HttpURLConnection) new URL(RUN_URL).openConnection();
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setDoOutput(true);
        OutputStream os = c.getOutputStream();
        os.write(body.toString().getBytes("UTF-8"));
        os.close();
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) { c.disconnect(); return new JSONArray(); }
        BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        c.disconnect();
        return new JSONArray(sb.toString());
    }

    static double num(JSONObject fields, String name) {
        JSONObject v = fields.optJSONObject(name);
        if (v == null) return 0;
        if (v.has("doubleValue")) return v.optDouble("doubleValue", 0);
        if (v.has("integerValue")) {
            try { return Double.parseDouble(v.optString("integerValue", "0")); } catch (Exception e) { return 0; }
        }
        return 0;
    }

    static String str(JSONObject fields, String name) {
        JSONObject v = fields.optJSONObject(name);
        if (v == null) return "";
        return v.optString("stringValue", "");
    }
}
