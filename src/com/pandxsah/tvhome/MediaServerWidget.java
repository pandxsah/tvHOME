package com.pandxsah.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Home card for the user's own free, self-hosted media server.
 * Plex: "On Deck" (continue watching) from /library/onDeck, using the user's Plex token.
 * Immich: a few random photos from the library, using an Immich API key.
 * Both talk straight to the server on the user's network; nothing goes through a third party.
 * The token or key lives in a file excluded from backups.
 */
final class MediaServerWidget {
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final String PLEX = "plex", IMMICH = "immich";
    private static final long REFRESH_MS = 20 * 60_000L;
    private static boolean fetching;

    private MediaServerWidget() { }

    static SharedPreferences prefs(Context c) { return Profiles.scoped(c, "home_dashboard_prefs"); }
    static boolean enabled(Context c) { return prefs(c).getBoolean("mediaserver_enabled", false); }
    private static SharedPreferences cred(Context c) { return c.getSharedPreferences("media_credentials", 0); }
    private static SharedPreferences cache(Context c) { return c.getSharedPreferences("media_cache", 0); }
    private static String kind(Context c) { return cred(c).getString("kind", PLEX); }
    private static String base(Context c) {
        String u = cred(c).getString("url", "").trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (!u.isEmpty() && !u.startsWith("http")) u = "http://" + u;
        return u;
    }
    private static String secret(Context c) { return cred(c).getString("media_token", ""); }
    static boolean configured(Context c) { return !base(c).isEmpty() && !secret(c).isEmpty(); }
    private static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    // ------------------------------------------------------------------ card

    static View create(MainActivity host) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(host, 12), dp(host, 10), dp(host, 12), dp(host, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xAA1B1B2A); bg.setCornerRadius(dp(host, 14));
        card.setBackground(bg);
        card.setFocusable(true);
        TextView head = new TextView(host);
        head.setTextColor(0xCCFFFFFF); head.setTextSize(12);
        card.addView(head);
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);
        card.setOnClickListener(v -> settings(host));
        Runnable tick = new Runnable() {
            @Override public void run() {
                render(host, head, row);
                refresh(host.getApplicationContext(), () -> { if (card.isAttachedToWindow()) render(host, head, row); });
                if (card.isAttachedToWindow()) card.postDelayed(this, 10 * 60_000L);
            }
        };
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { tick.run(); }
            public void onViewDetachedFromWindow(View v) { card.removeCallbacks(tick); }
        });
        render(host, head, row);
        return card;
    }

    private static void note(MainActivity host, LinearLayout row, String text) {
        TextView t = new TextView(host);
        t.setTextColor(Color.WHITE); t.setTextSize(12); t.setText(text);
        row.addView(t);
    }

    private static void render(MainActivity host, TextView head, LinearLayout row) {
        row.removeAllViews();
        boolean plex = PLEX.equals(kind(host));
        head.setText((plex ? "PLEX · ON DECK" : "IMMICH · PHOTOS") + "  (OK for settings)");
        if (!configured(host)) { note(host, row, "Add your server address and " + (plex ? "Plex token" : "Immich API key") + " in Settings."); return; }
        List<JSONObject> items = items(host);
        if (items.isEmpty()) { note(host, row, cache(host).getString("status", "Loading from your server…")); return; }
        for (JSONObject it : items) {
            LinearLayout cell = new LinearLayout(host);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView img = new ImageView(host);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(0x33FFFFFF);
            img.setFocusable(true);
            img.setClickable(true);
            img.setContentDescription(it.optString("title"));
            cell.addView(img, new LinearLayout.LayoutParams(plex ? dp(host, 92) : dp(host, 138), plex ? dp(host, 138) : dp(host, 92)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(host, 8);
            row.addView(cell, lp);
            img.setOnFocusChangeListener((v, has) -> { v.setScaleX(has ? 1.08f : 1f); v.setScaleY(has ? 1.08f : 1f); });
            img.setOnClickListener(v -> openApp(host, plex));
            loadImage(host, it.optString("img"), plex ? "" : secret(host), img);
        }
    }

    private static void openApp(MainActivity host, boolean plex) {
        String[] pkgs = plex ? new String[]{"com.plexapp.android"} : new String[]{"app.alextran.immich", "com.immich.tv"};
        for (String p : pkgs) {
            Intent i = host.getPackageManager().getLeanbackLaunchIntentForPackage(p);
            if (i == null) i = host.getPackageManager().getLaunchIntentForPackage(p);
            if (i != null) { host.startActivity(i); return; }
        }
        android.widget.Toast.makeText(host, (plex ? "Plex" : "Immich") + " app is not installed on this TV", 0).show();
    }

    private static List<JSONObject> items(Context c) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(cache(c).getString(kind(c), "[]"));
            for (int i = 0; i < Math.min(5, all.length()); i++) out.add(all.getJSONObject(i));
        } catch (Exception ignored) { }
        return out;
    }

    // ------------------------------------------------------------------ network

    private static HttpURLConnection open(String url, String kind, String secret, String method) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(6000); conn.setReadTimeout(10000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        if (IMMICH.equals(kind)) conn.setRequestProperty("x-api-key", secret);
        return conn;
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192]; int n; long total = 0;
            while ((n = in.read(b)) != -1) { total += n; if (total > 2_000_000) throw new Exception("response too large"); out.write(b, 0, n); }
            return out.toString("UTF-8");
        } finally { conn.disconnect(); }
    }

    private static synchronized void refresh(Context c, Runnable done) {
        SharedPreferences cache = cache(c);
        if (!configured(c) || fetching) return;
        if (System.currentTimeMillis() - cache.getLong("attempt", 0) < REFRESH_MS && cache.getString(kind(c), "").length() > 2) return;
        fetching = true;
        cache.edit().putLong("attempt", System.currentTimeMillis()).apply();
        final String kind = kind(c), base = base(c), secret = secret(c);
        WORK.execute(() -> {
            String status = "";
            JSONArray out = new JSONArray();
            try {
                if (PLEX.equals(kind)) {
                    String body = readAll(open(base + "/library/onDeck?X-Plex-Token=" + java.net.URLEncoder.encode(secret, "UTF-8"), kind, secret, "GET"));
                    JSONArray md = new JSONObject(body).getJSONObject("MediaContainer").optJSONArray("Metadata");
                    if (md != null) for (int i = 0; i < Math.min(5, md.length()); i++) {
                        JSONObject m = md.getJSONObject(i);
                        String thumb = m.optString("grandparentThumb", m.optString("thumb"));
                        if (thumb.isEmpty()) continue;
                        String title = m.optString("grandparentTitle", m.optString("title"));
                        out.put(new JSONObject().put("title", title)
                                .put("img", base + thumb + "?X-Plex-Token=" + java.net.URLEncoder.encode(secret, "UTF-8")));
                    }
                    if (out.length() == 0) status = "Nothing on deck in Plex.";
                } else {
                    HttpURLConnection conn = open(base + "/api/search/random", kind, secret, "POST");
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.getOutputStream().write("{\"size\":5,\"type\":\"IMAGE\"}".getBytes("UTF-8"));
                    String body;
                    try { body = readAll(conn); }
                    catch (Exception e) { body = readAll(open(base + "/api/assets/random?count=5", kind, secret, "GET")); }
                    JSONArray arr = body.trim().startsWith("[") ? new JSONArray(body) : new JSONArray();
                    for (int i = 0; i < arr.length(); i++) {
                        String id = arr.getJSONObject(i).optString("id");
                        if (!id.isEmpty()) out.put(new JSONObject().put("title", "Photo")
                                .put("img", base + "/api/assets/" + id + "/thumbnail?size=preview"));
                    }
                    if (out.length() == 0) status = "No photos returned by Immich.";
                }
            } catch (Exception e) {
                status = "Cannot reach your server: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            final String st = status;
            cache.edit().putString(kind, out.toString()).putString("status", st).apply();
            fetching = false;
            MAIN.post(done);
        });
    }

    private static void loadImage(Context c, String url, String apiKey, ImageView view) {
        if (url.isEmpty()) return;
        final String k = kind(c);
        final String key = secret(c);
        WORK.execute(() -> {
            try {
                HttpURLConnection conn = open(url, k, key, "GET");
                conn.setRequestProperty("Accept", "image/*");
                try (InputStream in = conn.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] b = new byte[8192]; int n; long total = 0;
                    while ((n = in.read(b)) != -1) { total += n; if (total > 3_000_000) throw new Exception("big"); out.write(b, 0, n); }
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 2;
                    final Bitmap bmp = BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size(), o);
                    if (bmp != null) MAIN.post(() -> view.setImageBitmap(bmp));
                } finally { conn.disconnect(); }
            } catch (Exception ignored) { }
        });
    }

    // ------------------------------------------------------------------ settings

    static void settings(Activity a) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0);
        final boolean[] plex = {PLEX.equals(kind(a))};
        EditText url = new EditText(a);
        url.setHint("Server address, e.g. http://192.168.1.20:32400");
        url.setText(cred(a).getString("url", ""));
        url.setSingleLine(true);
        EditText key = new EditText(a);
        key.setSingleLine(true);
        key.setText(secret(a));
        key.setHint(plex[0] ? "Plex token" : "Immich API key");
        box.addView(url);
        box.addView(key);
        new android.app.AlertDialog.Builder(a, R.style.TvHomeDialog)
                .setTitle("Media server card")
                .setView(box)
                .setPositiveButton("Save and turn on", (d, w) -> {
                    cred(a).edit().putString("kind", plex[0] ? PLEX : IMMICH)
                            .putString("url", url.getText().toString().trim())
                            .putString("media_token", key.getText().toString().trim()).apply();
                    cache(a).edit().remove("attempt").apply();
                    prefs(a).edit().putBoolean("mediaserver_enabled", true).apply();
                    android.widget.Toast.makeText(a, "Saved. Reopen Home to see the card.", 0).show();
                })
                .setNeutralButton(plex[0] ? "Use Immich" : "Use Plex", (d, w) -> {
                    cred(a).edit().putString("kind", plex[0] ? IMMICH : PLEX).apply();
                    cache(a).edit().remove("attempt").apply();
                    settings(a);
                })
                .setNegativeButton("Turn off", (d, w) -> prefs(a).edit().putBoolean("mediaserver_enabled", false).apply())
                .show();
    }
}
