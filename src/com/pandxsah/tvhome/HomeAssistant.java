package com.pandxsah.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** Home Assistant buttons: scripts, scenes, lights, switches. Locks and alarms are never listed. */
final class HomeAssistant {
    static final class Entity {
        final String id, name, domain;
        Entity(String id, String name) { this.id = id; this.name = name; this.domain = id.substring(0, id.indexOf('.')); }
    }

    private HomeAssistant() { }

    private static SharedPreferences cred(Context c) { return c.getSharedPreferences("ha_credentials", 0); }
    static boolean configured(Context c) { return !cred(c).getString("url", "").isEmpty() && !cred(c).getString("ha_token", "").isEmpty(); }
    static boolean enabled(Context c) { return configured(c) && ControlPanelOverlay.cpPrefs(c).getBoolean("ha_enabled", true); }

    private static boolean allowed(String domain) {
        return domain.equals("script") || domain.equals("scene") || domain.equals("light")
                || domain.equals("switch") || domain.equals("input_boolean");
    }

    private static HttpURLConnection open(Context c, String path, String method) throws Exception {
        String base = cred(c).getString("url", "");
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setConnectTimeout(5000); conn.setReadTimeout(8000); conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + cred(c).getString("ha_token", ""));
        conn.setRequestProperty("Content-Type", "application/json");
        return conn;
    }

    /** Blocking; call from a worker thread. */
    static List<Entity> list(Context c) throws Exception {
        HttpURLConnection conn = open(c, "/api/states", "GET");
        try {
            if (conn.getResponseCode() != 200) throw new Exception("Home Assistant " + conn.getResponseCode());
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = conn.getInputStream()) {
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) != -1) { if (bytes.size() + n > 4 * 1024 * 1024) throw new Exception("Too large"); bytes.write(b, 0, n); }
            }
            JSONArray all = new JSONArray(new String(bytes.toByteArray(), "UTF-8"));
            List<Entity> out = new ArrayList<>();
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                String id = o.optString("entity_id");
                int dot = id.indexOf('.');
                if (dot < 1 || !allowed(id.substring(0, dot))) continue;
                String name = o.optJSONObject("attributes") != null ? o.getJSONObject("attributes").optString("friendly_name", id) : id;
                out.add(new Entity(id, name));
            }
            out.sort((a, b) -> a.domain.equals(b.domain) ? a.name.compareToIgnoreCase(b.name) : a.domain.compareTo(b.domain));
            return out;
        } finally { conn.disconnect(); }
    }

    /** Blocking; scripts and scenes run, lights and switches toggle. */
    static void trigger(Context c, Entity e) throws Exception {
        String service = e.domain.equals("script") ? "turn_on" : e.domain.equals("scene") ? "turn_on" : "toggle";
        HttpURLConnection conn = open(c, "/api/services/" + e.domain + "/" + service, "POST");
        conn.setDoOutput(true);
        try {
            try (OutputStream os = conn.getOutputStream()) { os.write(new JSONObject().put("entity_id", e.id).toString().getBytes("UTF-8")); }
            if (conn.getResponseCode() / 100 != 2) throw new Exception("Home Assistant " + conn.getResponseCode());
        } finally { conn.disconnect(); }
    }

    static void settings(Activity c) {
        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog).setTitle("Home Assistant")
                .setItems(new String[]{"Server address: " + (cred(c).getString("url", "").isEmpty() ? "not set" : cred(c).getString("url", "")),
                        "Access token: " + (cred(c).getString("ha_token", "").isEmpty() ? "not set" : "saved"),
                        "Show in Control Center: " + (ControlPanelOverlay.cpPrefs(c).getBoolean("ha_enabled", true) ? "On" : "Off"),
                        "Remove connection"}, (d, w) -> {
                    if (w == 2) {
                        ControlPanelOverlay.cpPrefs(c).edit().putBoolean("ha_enabled", !ControlPanelOverlay.cpPrefs(c).getBoolean("ha_enabled", true)).apply();
                        settings(c);
                    } else if (w == 3) cred(c).edit().clear().apply();
                    else {
                        android.widget.EditText input = new android.widget.EditText(c);
                        input.setSingleLine(true);
                        if (w == 0) input.setText(cred(c).getString("url", "http://homeassistant.local:8123")); else input.setInputType(129);
                        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog)
                                .setTitle(w == 0 ? "Server address" : "Long-lived access token")
                                .setMessage(w == 0 ? "For example http://192.168.1.20:8123"
                                        : "Home Assistant > your profile > Security > Long-lived access tokens. Excluded from backups.")
                                .setView(input).setPositiveButton("Save", (dd, ww) -> {
                                    String v = input.getText().toString().trim();
                                    if (v.length() > 2000) return;
                                    if (w == 0 && !(v.startsWith("http://") || v.startsWith("https://"))) return;
                                    cred(c).edit().putString(w == 0 ? "url" : "ha_token", v).apply();
                                }).setNegativeButton("Cancel", null).show();
                    }
                }).setNegativeButton("Close", null).show();
    }
}
