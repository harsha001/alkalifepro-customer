package com.alkalifepro.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class OrderWorker extends Worker {
    static final String API_KEY = "AIzaSyA6NcX9JIdzbZ03UGWjt0r-t1Ha4sGpurY";
    static final String PROJECT = "alkalife-pro";
    static final String CH_ALERT = "alk_alerts";
    static final String RUN_URL =
        "https://firestore.googleapis.com/v1/projects/" + PROJECT +
        "/databases/(default)/documents:runQuery?key=" + API_KEY;

    private final Context ctx;

    public OrderWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
        this.ctx = context;
    }

    // A one-time check scheduled 5 minutes out; each run re-schedules the next.
    public static androidx.work.OneTimeWorkRequest next() {
        return new androidx.work.OneTimeWorkRequest.Builder(OrderWorker.class)
            .setInitialDelay(5, java.util.concurrent.TimeUnit.MINUTES)
            .setConstraints(new androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build();
    }

    @NonNull
    @Override
    public Result doWork() {
        try {
            createChannel();
            String flavor = BuildConfig.FLAVOR;
            boolean first = !prefs().getBoolean("seeded", false);
            if ("owner".equals(flavor)) {
                scan("orders", "createdAt", "New order", 1);
                scan("orders", "claimedAt", "Payment reported", 2);
                scan("supplierOrders", "acceptedAt", "Supplier accepted", 3);
            } else if ("driver".equals(flavor)) {
                scan("counters", "sentAt", "New delivery trip", 13);
            } else if ("gst".equals(flavor)) {
                scan("orders", "payInfoAt", "Payment recorded", 12);
            } else if ("supplier".equals(flavor)) {
                scan("supplierOrders", "sentAt", "New order from ALKALIFE PRO", 4);
                scan("supplierOrders", "addrAt", "Delivery location updated", 8);
                scan("supplierOrders", "stickerAt", "Sticker PDF added", 9);
                scan("supplierOrders", "editedAt", "Order changed by ALKALIFE PRO", 10);
            } else {
                scan("orders", "acceptedAtOwner", "Order accepted", 6);
                scan("orders", "invoiceSentAt", "Invoice received", 5);
                scan("announcements", "sentAt", "Delivery update", 7);
                scan("orders", "editedAt", "Your order was updated", 11);
                checkReorderReminder();
            }
            if (first) prefs().edit().putBoolean("seeded", true).apply();
        } catch (Throwable ignored) {}
        // chain the next check (~5 min later)
        try {
            androidx.work.WorkManager.getInstance(ctx)
                .enqueueUniqueWork("alk_order_checks", androidx.work.ExistingWorkPolicy.REPLACE, next());
        } catch (Throwable ignored) {}
        return Result.success();
    }

    void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel alert = new NotificationChannel(CH_ALERT, "Order alerts", NotificationManager.IMPORTANCE_HIGH);
            alert.enableVibration(true);
            alert.setVibrationPattern(new long[]{0, 300, 150, 300});
            nm.createNotificationChannel(alert);
        }
    }

    void notify(String title, String text, int id) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, id, i,
            PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
            ? new Notification.Builder(ctx, CH_ALERT)
            : new Notification.Builder(ctx).setPriority(Notification.PRIORITY_HIGH);
        Notification n = b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .build();
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(id, n);
    }

    SharedPreferences prefs() { return ctx.getSharedPreferences("alk_notify", Context.MODE_PRIVATE); }

    // kind: 1 new order,2 paid,3 supplier accepted,4 supplier new,5 invoice
    void scan(String collection, String tsField, String title, int kind) {
        String key = "ls_" + collection + "_" + tsField;
        double last = Double.longBitsToDouble(prefs().getLong(key, Double.doubleToLongBits(0)));
        if (last <= 0) {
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
                if (kind == 1) {
                    JSONObject bo = f.optJSONObject("byOwner");
                    if (bo != null && bo.optBoolean("booleanValue", false)) continue; // owner created it
                }
                if (kind == 5 || kind == 6 || kind == 7 || kind == 11) {
                    String ph = str(f, "phone");
                    if (myId == null || myId.length() == 0 || ph.length() == 0 || !("," + myId + ",").contains("," + ph + ",")) continue; // myId may hold several linked numbers
                }
                notify(title, bodyFor(kind, f), (int) (System.currentTimeMillis() % 100000) + i);
            }
            if (maxTs > last) prefs().edit().putLong(key, Double.doubleToLongBits(maxTs)).apply();
        } catch (Throwable ignored) {}
    }

    void checkReorderReminder() {
        try {
            long at = prefs().getLong("reminderAt", 0);
            if (at <= 0) return;
            long done = prefs().getLong("reminderDone", 0);
            if (at == done) return;
            if (System.currentTimeMillis() >= at) {
                notify("Time to reorder", "Check your water stock — reorder from ALKALIFE PRO if you're running low.", 77001);
                prefs().edit().putLong("reminderDone", at).apply();
            }
        } catch (Throwable ignored) {}
    }

    String bodyFor(int kind, JSONObject f) {
        String co = str(f, "company");
        long boxes = (long) num(f, "boxes");
        switch (kind) {
            case 1: {
                String s = "";
                JSONObject sch = f.optJSONObject("schedule");
                if (sch != null && sch.optBoolean("booleanValue", false)) {
                    String dd = str(f, "deliverDate");
                    if (dd.length() > 0) s = " (scheduled " + dd + ")";
                }
                return co + " ordered " + boxes + " box" + (boxes == 1 ? "" : "es") + s;
            }
            case 2: return co + " reported a payment — please verify";
            case 3: return "Supplier accepted the order for " + co;
            case 4: return (str(f, "product").contains("500") ? "500 ML ORDER — " : str(f, "product").contains("250") ? "250 ML ORDER — " : "") + co + " — " + boxes + " box" + (boxes == 1 ? "" : "es") + ". Tap to accept.";
            case 5: return "Your invoice is ready. Tap to view and pay.";
            case 6: return "ALKALIFE PRO accepted your order. Thank you!";
            case 8: return co + " — new delivery location. Tap Open in Maps.";
            case 9: return co + " — sticker PDF is ready to view.";
            case 10: return (str(f, "product").contains("500") ? "500 ML ORDER — " : str(f, "product").contains("250") ? "250 ML ORDER — " : "") + co + " — now " + boxes + " box" + (boxes == 1 ? "" : "es") + ". Please check the order.";
            case 13: return "The supplier sent you a new delivery trip. Open Alkalife Driver for the stops and Google Maps directions.";
            case 12: return co + " — final payment recorded. If it went to Alkalife a/c, the invoice is now in Alkalife GST.";
            case 11: return "Your order is now " + boxes + " box" + (boxes == 1 ? "" : "es") + ". Open the app to see the details.";
            case 7: {
                String dd = str(f, "deliverDate");
                String tt = str(f, "deliverTime");
                String nt = str(f, "note");
                String s = "Delivery scheduled" + (dd.length() > 0 ? " for " + dd : "") + (tt.length() > 0 ? " at " + tt : "") + ".";
                if (nt.length() > 0) s += " " + nt;
                return s;
            }
        }
        return co;
    }

    // Turns the saved sign-in (refresh token from the app) into a short-lived ID token.
    String idToken() {
        try {
            SharedPreferences p = prefs();
            String rt = p.getString("rt", "");
            if (rt.length() == 0) return "";
            String idt = p.getString("idt", "");
            if (idt.length() > 0 && System.currentTimeMillis() < p.getLong("idtExp", 0)) return idt;
            HttpURLConnection c = (HttpURLConnection) new URL("https://securetoken.googleapis.com/v1/token?key=" + API_KEY).openConnection();
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(("grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(rt, "UTF-8")).getBytes("UTF-8"));
            os.close();
            if (c.getResponseCode() != 200) { c.disconnect(); return ""; }
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            c.disconnect();
            JSONObject j = new JSONObject(sb.toString());
            idt = j.optString("id_token", "");
            long exp = System.currentTimeMillis() + (Math.max(300, j.optLong("expires_in", 3600)) - 120) * 1000L;
            SharedPreferences.Editor e = p.edit().putString("idt", idt).putLong("idtExp", exp);
            String nrt = j.optString("refresh_token", "");
            if (nrt.length() > 0) e.putString("rt", nrt);
            e.apply();
            return idt;
        } catch (Exception e) { return ""; }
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
        String tok = idToken();
        if (tok.length() > 0) c.setRequestProperty("Authorization", "Bearer " + tok);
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
