package com.pandxsah.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Opt-in provider-backed scores; credentials stay in a file excluded from all backups. */
final class SportsWidget {
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long INTERVAL = 15 * 60_000L;
    private static boolean fetching;
    static SharedPreferences prefs(Context c) { return Profiles.scoped(c, "home_dashboard_prefs"); }
    static boolean enabled(Context c) { return prefs(c).getBoolean("sports_enabled", false); }

    static View create(MainActivity host) {
        TextView card = new TextView(host);
        card.setTextColor(Color.WHITE);
        card.setTextSize(12);
        card.setPadding(20, 14, 20, 14);
        card.setBackgroundColor(0xAA10252D);
        card.setFocusable(true);
        card.setOnClickListener(v -> new android.app.AlertDialog.Builder(host, R.style.TvHomeDialog)
                .setTitle("Sports · cached scores")
                .setMessage(summary(host, true))
                .setPositiveButton("Settings", (d, w) -> settings(host))
                .setNegativeButton("Close", null).show());
        Runnable tick = new Runnable() {
            @Override public void run() {
                card.setText(summary(host, false));
                refresh(host.getApplicationContext(), () -> {
                    if (card.isAttachedToWindow()) card.setText(summary(host, false));
                });
                if (card.isAttachedToWindow()) card.postDelayed(this, 60_000);
            }
        };
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { tick.run(); }
            public void onViewDetachedFromWindow(View v) { card.removeCallbacks(tick); }
        });
        card.setText(summary(host, false));
        return card;
    }

    private static String summary(Context c, boolean full) {
        SharedPreferences cache = c.getSharedPreferences("sports_cache", 0);
        String favorites = prefs(c).getString("sports_favorites", "India,IPL").toLowerCase(Locale.ROOT);
        List<String> rows = new ArrayList<>(), others = new ArrayList<>();
        long oldest = Long.MAX_VALUE;
        for (String sport : new String[]{"cricket", "football"}) {
            String text = cache.getString(sport + "_rows", "");
            long stamp = cache.getLong(sport + "_at", 0);
            if (stamp > 0) oldest = Math.min(oldest, stamp);
            for (String row : text.split("\n")) {
                if (row.isEmpty()) continue;
                boolean favorite = false;
                for (String term : favorites.split(",")) {
                    if (!term.trim().isEmpty() && row.toLowerCase(Locale.ROOT).contains(term.trim())) favorite = true;
                }
                (favorite ? rows : others).add((favorite ? "★ " : "") + row);
            }
        }
        rows.addAll(others);
        StringBuilder out = new StringBuilder("SPORTS · IPL / India · EPL / UCL\n");
        if (rows.isEmpty()) out.append("No cached scores. Add your API keys in Sports settings.");
        else {
            int count = Math.min(rows.size(), full ? 100 : 2);
            for (int i = 0; i < count; i++) out.append(rows.get(i)).append('\n');
        }
        if (oldest != Long.MAX_VALUE) {
            long age = Math.max(0, (System.currentTimeMillis() - oldest) / 60_000);
            out.append(age >= 15 ? "Stale · " : "Updated · ").append(age).append(" min ago");
        }
        if (full) out.append("\nCricket: CricketData · Football: football-data.org\n")
                .append(cache.getString("status", "Refreshes at most every 15 minutes while visible."));
        return out.toString();
    }

    static void settings(android.app.Activity c) {
        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog).setTitle("Sports settings")
                .setItems(new String[]{"Home widget: " + (enabled(c) ? "On" : "Off"),
                        "CricketData API key", "football-data.org API key", "Favorite teams / competitions",
                        "Remove API keys"}, (d, which) -> {
                    if (which == 0) {
                        prefs(c).edit().putBoolean("sports_enabled", !enabled(c)).apply();
                        settings(c);
                    } else if (which == 4) {
                        c.getSharedPreferences("sports_credentials", 0).edit().clear().apply();
                        c.getSharedPreferences("sports_cache", 0).edit().clear().apply();
                    } else {
                        android.widget.EditText input = new android.widget.EditText(c);
                        input.setSingleLine(true);
                        if (which != 3) input.setInputType(129);
                        else input.setText(prefs(c).getString("sports_favorites", "India,IPL"));
                        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog)
                                .setTitle(which == 3 ? "Favorites, separated by commas" : "Your API key (excluded from backups)")
                                .setMessage(which == 3 ? "Favorites appear first. All available results remain visible."
                                        : "Get your own key from the provider. Coverage and quotas depend on your plan.")
                                .setView(input).setPositiveButton("Save", (dialog, w) -> {
                                    String value = input.getText().toString().trim();
                                    if (value.length() > 500) return;
                                    if (which == 3) prefs(c).edit().putString("sports_favorites", value).apply();
                                    else c.getSharedPreferences("sports_credentials", 0).edit()
                                            .putString(which == 1 ? "cricket_key" : "football_key", value).apply();
                                }).setNegativeButton("Cancel", null).show();
                    }
                }).setNegativeButton("Close", null).show();
    }

    private static synchronized void refresh(Context c, Runnable done) {
        SharedPreferences cache = c.getSharedPreferences("sports_cache", 0);
        if (fetching || System.currentTimeMillis() - cache.getLong("attempt", 0) < INTERVAL) return;
        fetching = true;
        cache.edit().putLong("attempt", System.currentTimeMillis()).apply();
        WORK.execute(() -> {
            StringBuilder status = new StringBuilder();
            for (String sport : new String[]{"cricket", "football"}) {
                String key = c.getSharedPreferences("sports_credentials", 0).getString(sport + "_key", "");
                if (key.isEmpty()) { status.append(sport).append(": API key needed. "); continue; }
                try {
                    String url = sport.equals("cricket")
                            ? "https://api.cricapi.com/v1/currentMatches?apikey=" + java.net.URLEncoder.encode(key, "UTF-8") + "&offset=0"
                            : "https://api.football-data.org/v4/matches?competitions=PL,CL";
                    JSONObject json = get(url, sport.equals("football") ? key : null);
                    String rows = SportsFeed.parse(sport, json);
                    cache.edit().putString(sport + "_rows", rows).putLong(sport + "_at", System.currentTimeMillis()).apply();
                    status.append(sport).append(": updated. ");
                } catch (Exception e) { status.append(sport).append(": unavailable; keeping cached scores. "); }
            }
            cache.edit().putString("status", status.toString()).apply();
            synchronized (SportsWidget.class) { fetching = false; }
            MAIN.post(done);
        });
    }

    private static JSONObject get(String url, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000); conn.setReadTimeout(8000); conn.setInstanceFollowRedirects(false);
        if (token != null) conn.setRequestProperty("X-Auth-Token", token);
        try {
            if (conn.getResponseCode() != 200) throw new Exception("Provider unavailable");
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
}
