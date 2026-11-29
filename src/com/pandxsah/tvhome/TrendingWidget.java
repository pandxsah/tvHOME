package com.pandxsah.tvhome;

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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Trending picks: three trending movies or shows an hour from TMDB, limited to streaming apps that are installed.
 * Needs the user's own free TMDB key (stored in a file excluded from backups). OK opens the title's app.
 */
final class TrendingWidget {
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long REFRESH_MS = 3 * 3600_000L;
    private static boolean fetching;

    /** TMDB watch-provider id -> candidate TV app packages (the first installed one is used). */
    private static final int[] PROVIDER_IDS = {8, 9, 119, 122, 220, 237, 232, 192, 350, 337, 15, 1899, 384, 531, 386};
    private static final String[][] PROVIDER_PKGS = {
            {"com.netflix.ninja"},
            {"com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"},
            {"com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"},
            {"in.startv.hotstar.dplus", "in.startv.hotstar"},
            {"com.jio.media.ondemand"},
            {"com.sonyliv"},
            {"com.graymatrix.did"},
            {"com.google.android.youtube.tv"},
            {"com.apple.atve.androidtv.appletv"},
            {"com.disney.disneyplus"},
            {"com.hulu.livingroomplus"},
            {"com.wbd.stream", "com.hbo.hbonow"},
            {"com.wbd.stream", "com.hbo.hbonow"},
            {"com.cbs.ott"},
            {"com.peacocktv.peacockandroid"},
    };

    private TrendingWidget() { }

    static SharedPreferences prefs(Context c) { return Profiles.scoped(c, "home_dashboard_prefs"); }
    static boolean enabled(Context c) { return prefs(c).getBoolean("trending_enabled", false); }
    private static SharedPreferences cred(Context c) { return c.getSharedPreferences("trending_credentials", 0); }
    private static SharedPreferences cache(Context c) { return c.getSharedPreferences("trending_cache", 0); }
    private static String region(Context c) {
        String r = prefs(c).getString("trending_region", "");
        if (r.length() == 2) return r.toUpperCase(Locale.ROOT);
        String l = Locale.getDefault().getCountry();
        return l.length() == 2 ? l : "IN";
    }
    private static boolean installedOnly(Context c) { return prefs(c).getBoolean("trending_installed_only", true); }
    private static boolean shows(Context c) { return prefs(c).getBoolean("trending_shows", false); }

    private static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    // ------------------------------------------------------------------ widget view

    static View create(MainActivity host) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(host, 12), dp(host, 10), dp(host, 12), dp(host, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xAA10252D); bg.setCornerRadius(dp(host, 14));
        card.setBackground(bg);
        card.setFocusable(true);
        TextView head = new TextView(host);
        head.setTextColor(0xCCFFFFFF); head.setTextSize(12);
        card.addView(head);
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);
        card.setOnClickListener(v -> new android.app.AlertDialog.Builder(host, R.style.TvHomeDialog)
                .setTitle("Trending picks")
                .setItems(new String[]{shows(host) ? "Show movies" : "Show TV shows", "Settings"}, (d, w) -> {
                    if (w == 0) { prefs(host).edit().putBoolean("trending_shows", !shows(host)).apply(); render(host, head, row); }
                    else settings(host);
                }).setNegativeButton("Close", null).show());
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

    private static void render(MainActivity host, TextView head, LinearLayout row) {
        row.removeAllViews();
        String type = shows(host) ? "tv" : "movie";
        head.setText("TRENDING · " + (shows(host) ? "Shows" : "Movies") + "  (OK for options)");
        if (cred(host).getString("tmdb_token", "").isEmpty()) {
            TextView t = new TextView(host); t.setTextColor(Color.WHITE); t.setTextSize(12);
            t.setText("Add your free TMDB key in Settings › Trending picks.");
            row.addView(t); return;
        }
        List<JSONObject> picks = current(host, type);
        if (picks.isEmpty()) {
            TextView t = new TextView(host); t.setTextColor(Color.WHITE); t.setTextSize(12);
            t.setText(cache(host).getString("status", "Loading trending titles…"));
            row.addView(t); return;
        }
        for (JSONObject p : picks) {
            ImageView poster = new ImageView(host);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            poster.setBackgroundColor(0x33FFFFFF);
            poster.setFocusable(true);
            poster.setClickable(true);
            poster.setContentDescription(p.optString("title"));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(host, 92), dp(host, 138));
            lp.rightMargin = dp(host, 8);
            row.addView(poster, lp);
            poster.setOnFocusChangeListener((v, has) -> { v.setScaleX(has ? 1.08f : 1f); v.setScaleY(has ? 1.08f : 1f); });
            final String pkg = p.optString("pkg");
            poster.setOnClickListener(v -> {
                Intent i = pkg.isEmpty() ? null : host.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
                if (i != null) host.startActivity(i);
                else android.widget.Toast.makeText(host, p.optString("title") + " · no installed app for this title", 0).show();
            });
            loadPoster(host, p.optString("poster"), poster);
        }
    }

    private static void loadPoster(Context c, String path, ImageView view) {
        if (path.isEmpty()) return;
        final File f = new File(new File(c.getCacheDir(), "trending"), path.replaceAll("[^A-Za-z0-9._-]", "_"));
        WORK.execute(() -> {
            try {
                if (!f.exists()) {
                    f.getParentFile().mkdirs();
                    HttpURLConnection conn = (HttpURLConnection) new URL("https://image.tmdb.org/t/p/w342" + path).openConnection();
                    conn.setConnectTimeout(8000); conn.setReadTimeout(8000);
                    try (java.io.InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(f)) {
                        byte[] b = new byte[8192]; int n; long total = 0;
                        while ((n = in.read(b)) != -1) { total += n; if (total > 2_000_000) throw new Exception("big"); out.write(b, 0, n); }
                    } finally { conn.disconnect(); }
                }
                final Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (bmp != null) MAIN.post(() -> view.setImageBitmap(bmp));
            } catch (Exception e) { f.delete(); }
        });
    }

    /** Three picks for this hour from the cached list, rotating through it. */
    private static List<JSONObject> current(Context c, String type) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(cache(c).getString(type, "[]"));
            List<JSONObject> usable = new ArrayList<>();
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                if (installedOnly(c) && o.optString("pkg").isEmpty()) continue;
                usable.add(o);
            }
            if (usable.isEmpty()) return out;
            int hour = (int) (System.currentTimeMillis() / 3600_000L);
            int start = (hour * 3) % usable.size();
            for (int i = 0; i < Math.min(3, usable.size()); i++) out.add(usable.get((start + i) % usable.size()));
        } catch (Exception ignored) { }
        return out;
    }

    // ------------------------------------------------------------------ TMDB

    private static synchronized void refresh(Context c, Runnable done) {
        SharedPreferences cache = cache(c);
        String key = cred(c).getString("tmdb_token", "");
        if (key.isEmpty() || fetching || System.currentTimeMillis() - cache.getLong("attempt", 0) < REFRESH_MS
                && cache.getString("movie", "").length() > 2) return;
        fetching = true;
        cache.edit().putLong("attempt", System.currentTimeMillis()).apply();
        WORK.execute(() -> {
            String status = "";
            try {
                for (String type : new String[]{"movie", "tv"}) {
                    JSONObject trending = get("https://api.themoviedb.org/3/trending/" + type + "/week", key);
                    JSONArray results = trending.getJSONArray("results");
                    JSONArray out = new JSONArray();
                    for (int i = 0; i < Math.min(results.length(), 18); i++) {
                        JSONObject r = results.getJSONObject(i);
                        String poster = r.optString("poster_path", "");
                        if (poster.isEmpty() || "null".equals(poster)) continue;
                        String pkg = "";
                        try {
                            JSONObject prov = get("https://api.themoviedb.org/3/" + type + "/" + r.getInt("id") + "/watch/providers", key);
                            JSONObject reg = prov.getJSONObject("results").optJSONObject(region(c));
                            if (reg != null) pkg = installedPackage(c, reg);
                        } catch (Exception ignored) { }
                        out.put(new JSONObject().put("title", r.optString("title", r.optString("name", "")))
                                .put("poster", poster).put("pkg", pkg));
                    }
                    cache.edit().putString(type, out.toString()).apply();
                }
                status = "Updated";
            } catch (Exception e) {
                status = "Could not reach TMDB. Check the key and network.";
            }
            cache.edit().putString("status", status).apply();
            synchronized (TrendingWidget.class) { fetching = false; }
            MAIN.post(done);
        });
    }

    private static String installedPackage(Context c, JSONObject region) {
        Set<Integer> ids = new LinkedHashSet<>();
        for (String list : new String[]{"flatrate", "free", "ads"}) {
            JSONArray a = region.optJSONArray(list);
            if (a != null) for (int i = 0; i < a.length(); i++) ids.add(a.optJSONObject(i).optInt("provider_id"));
        }
        for (int id : ids) {
            for (int k = 0; k < PROVIDER_IDS.length; k++) {
                if (PROVIDER_IDS[k] != id) continue;
                for (String pkg : PROVIDER_PKGS[k])
                    if (c.getPackageManager().getLeanbackLaunchIntentForPackage(pkg) != null) return pkg;
            }
        }
        return "";
    }

    private static JSONObject get(String url, String key) throws Exception {
        boolean bearer = key.length() > 40;   // TMDB "API Read Access Token" vs the short v3 key
        HttpURLConnection conn = (HttpURLConnection) new URL(bearer ? url : url + (url.contains("?") ? "&" : "?")
                + "api_key=" + java.net.URLEncoder.encode(key, "UTF-8")).openConnection();
        conn.setConnectTimeout(8000); conn.setReadTimeout(8000); conn.setInstanceFollowRedirects(false);
        if (bearer) conn.setRequestProperty("Authorization", "Bearer " + key);
        try {
            if (conn.getResponseCode() != 200) throw new Exception("TMDB " + conn.getResponseCode());
            try (java.io.InputStream in = conn.getInputStream(); java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int n;
                while ((n = in.read(buffer)) != -1) {
                    if (bytes.size() + n > 1024 * 1024) throw new Exception("Response too large");
                    bytes.write(buffer, 0, n);
                }
                return new JSONObject(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            }
        } finally { conn.disconnect(); }
    }

    // ------------------------------------------------------------------ settings

    static void settings(android.app.Activity c) {
        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog).setTitle("Trending picks")
                .setItems(new String[]{"Home widget: " + (enabled(c) ? "On" : "Off"),
                        "TMDB key: " + (cred(c).getString("tmdb_token", "").isEmpty() ? "not set" : "saved"),
                        "Country: " + region(c),
                        "Only apps I have installed: " + (installedOnly(c) ? "On" : "Off"),
                        "Refresh now", "Remove key"}, (d, which) -> {
                    if (which == 0) { prefs(c).edit().putBoolean("trending_enabled", !enabled(c)).apply(); settings(c); }
                    else if (which == 3) { prefs(c).edit().putBoolean("trending_installed_only", !installedOnly(c)).apply(); settings(c); }
                    else if (which == 4) { cache(c).edit().clear().apply(); refresh(c.getApplicationContext(), () -> { }); }
                    else if (which == 5) { cred(c).edit().clear().apply(); cache(c).edit().clear().apply(); }
                    else {
                        android.widget.EditText input = new android.widget.EditText(c);
                        input.setSingleLine(true);
                        if (which == 2) input.setText(region(c)); else input.setInputType(129);
                        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog)
                                .setTitle(which == 2 ? "Country code (for example IN, US, GB)" : "Your free TMDB key (excluded from backups)")
                                .setMessage(which == 2 ? "Decides which streaming apps carry each title."
                                        : "Create a free account at themoviedb.org, then copy the API key from Settings > API.")
                                .setView(input).setPositiveButton("Save", (dialog, w) -> {
                                    String v = input.getText().toString().trim();
                                    if (v.length() > 400) return;
                                    if (which == 2) prefs(c).edit().putString("trending_region", v).apply();
                                    else cred(c).edit().putString("tmdb_token", v).apply();
                                    cache(c).edit().clear().apply();
                                }).setNegativeButton("Cancel", null).show();
                    }
                }).setNegativeButton("Close", null).show();
    }
}
