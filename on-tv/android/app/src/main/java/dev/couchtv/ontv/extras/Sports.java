package dev.couchtv.ontv.extras;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cricket and football scores (from TV Home): CricketData for cricket (India, IPL), football-data.org
 * for the Premier League and Champions League, each on the owner's own free API key, typed on the
 * phone's Extras page and kept only on this TV. Fetched at most every 15 minutes; the home shows the
 * results as cards at the end of the Keep watching row (favourites first).
 */
final class Sports {
    private Sports() { }

    private static final long INTERVAL = 15 * 60_000L;
    private static volatile boolean fetching;

    static SharedPreferences creds(Context c) { return c.getSharedPreferences("extras_sports_keys", 0); }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("extras_sports", 0); }

    static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }

    static JSONObject state(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        return new JSONObject().put("enabled", enabled(c)).put("favourites", p.getString("favourites", "India,IPL"))
                .put("cricket_key", !creds(c).getString("cricket_key", "").isEmpty())
                .put("football_key", !creds(c).getString("football_key", "").isEmpty())
                .put("status", p.getString("status", ""));
    }

    static void save(Context c, JSONObject j) {
        SharedPreferences.Editor e = prefs(c).edit();
        if (j.has("enabled")) e.putBoolean("enabled", j.optBoolean("enabled"));
        if (j.has("favourites")) {
            String f = j.optString("favourites").trim();
            if (f.length() > 200) throw new IllegalArgumentException("Favourites are too long");
            e.putString("favourites", f);
        }
        e.putLong("attempt", 0).apply();
        SharedPreferences.Editor k = creds(c).edit();
        for (String n : new String[]{"cricket_key", "football_key"}) {
            if (!j.has(n)) continue;
            String v = j.optString(n).trim();
            if (v.length() > 200) throw new IllegalArgumentException("That key is too long");
            if (v.isEmpty()) k.remove(n); else k.putString(n, v);
        }
        k.apply();
    }

    /** Cards for the home (title, subtitle, value), favourites first; refreshes in the background when due. */
    static JSONArray cards(Context c) throws Exception {
        JSONArray out = new JSONArray();
        if (!enabled(c)) return out;
        refreshAsync(c);
        SharedPreferences p = prefs(c);
        String[] favs = p.getString("favourites", "India,IPL").toLowerCase(Locale.ROOT).split(",");
        List<String[]> top = new ArrayList<>(), rest = new ArrayList<>();
        for (String sport : new String[]{"cricket", "football"}) {
            for (String row : p.getString(sport + "_rows", "").split("\n")) {
                if (row.trim().isEmpty() || row.startsWith("No fixtures")) continue;
                boolean fav = false;
                for (String t : favs) if (!t.trim().isEmpty() && row.toLowerCase(Locale.ROOT).contains(t.trim())) fav = true;
                (fav ? top : rest).add(new String[]{sport, row});
            }
        }
        top.addAll(rest);
        for (int i = 0; i < top.size() && out.length() < 3; i++) {
            String sport = top.get(i)[0];
            String[] parts = top.get(i)[1].split(" · ");
            JSONObject card = new JSONObject().put("title", (sport.equals("cricket") ? "🏏 " : "⚽ ") + parts[0]);
            if (parts.length > 1) card.put("subtitle", parts[1]);
            if (sport.equals("cricket") && parts.length > 2) card.put("value", parts[parts.length - 1]);
            if (sport.equals("football")) {
                String[] t = parts[0].split(" ");
                String last = t[t.length - 1];
                if (last.matches("\\d+:\\d+")) card.put("value", last);
            }
            out.put(card);
        }
        return out;
    }

    static void refreshAsync(final Context c) {
        SharedPreferences p = prefs(c);
        if (fetching || System.currentTimeMillis() - p.getLong("attempt", 0) < INTERVAL) return;
        fetching = true;
        p.edit().putLong("attempt", System.currentTimeMillis()).apply();
        new Thread(() -> {
            StringBuilder status = new StringBuilder();
            try {
                for (String sport : new String[]{"cricket", "football"}) {
                    String key = creds(c).getString(sport + "_key", "");
                    if (key.isEmpty()) { status.append(sport).append(": add a key. "); continue; }
                    try {
                        String url = sport.equals("cricket")
                                ? "https://api.cricapi.com/v1/currentMatches?apikey=" + java.net.URLEncoder.encode(key, "UTF-8") + "&offset=0"
                                : "https://api.football-data.org/v4/matches?competitions=PL,CL";
                        String rows = SportsFeed.parse(sport, get(url, sport.equals("football") ? key : null));
                        prefs(c).edit().putString(sport + "_rows", rows).putLong(sport + "_at", System.currentTimeMillis()).apply();
                        status.append(sport).append(": updated. ");
                    } catch (Exception e) {
                        status.append(sport).append(": unavailable, keeping the last scores. ");
                    }
                }
                prefs(c).edit().putString("status", status.toString().trim()).apply();
            } finally {
                fetching = false;
            }
        }, "extras-sports").start();
    }

    private static JSONObject get(String url, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setInstanceFollowRedirects(false);
        if (token != null) conn.setRequestProperty("X-Auth-Token", token);
        try {
            if (conn.getResponseCode() != 200) throw new Exception("Provider unavailable");
            return new JSONObject(WatchCloud.read(conn.getInputStream()));
        } finally {
            conn.disconnect();
        }
    }
}
