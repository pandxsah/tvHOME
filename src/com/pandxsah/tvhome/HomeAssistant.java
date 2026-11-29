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
    // ------------------------------------------------------------------ phone remote: smart home page
    // Idea from Couch TV's Home Assistant cards (MIT). Locks, alarms, garage doors and gates are never
    // listed or controlled: nothing that opens the house from a TV.

    private static boolean controllable(String domain) {
        return allowed(domain) || domain.equals("fan") || domain.equals("cover") || domain.equals("climate")
                || domain.equals("sensor") || domain.equals("camera") || domain.equals("binary_sensor") || domain.equals("event");
    }

    private static boolean dangerous(JSONObject attrs) {
        String dc = attrs == null ? "" : attrs.optString("device_class");
        return dc.equals("garage") || dc.equals("gate") || dc.equals("door") || dc.equals("lock");
    }

    private static String read(HttpURLConnection conn, int cap) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream in = conn.getInputStream()) {
            byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) != -1) { if (bytes.size() + n > cap) throw new Exception("Too large"); bytes.write(b, 0, n); }
        }
        return new String(bytes.toByteArray(), "UTF-8");
    }

    private static JSONArray allStates(Context c) throws Exception {
        HttpURLConnection conn = open(c, "/api/states", "GET");
        try {
            if (conn.getResponseCode() != 200) throw new Exception("Home Assistant " + conn.getResponseCode());
            return new JSONArray(read(conn, 4 * 1024 * 1024));
        } finally { conn.disconnect(); }
    }

    private static JSONObject stateOf(Context c, String id) throws Exception {
        HttpURLConnection conn = open(c, "/api/states/" + id, "GET");
        try {
            if (conn.getResponseCode() != 200) throw new Exception("Home Assistant " + conn.getResponseCode());
            return new JSONObject(read(conn, 256 * 1024));
        } finally { conn.disconnect(); }
    }

    private static void call(Context c, String domain, String service, JSONObject body) throws Exception {
        HttpURLConnection conn = open(c, "/api/services/" + domain + "/" + service, "POST");
        conn.setDoOutput(true);
        try {
            try (OutputStream os = conn.getOutputStream()) { os.write(body.toString().getBytes("UTF-8")); }
            if (conn.getResponseCode() / 100 != 2) throw new Exception("Home Assistant " + conn.getResponseCode());
        } finally { conn.disconnect(); }
    }

    /** An entity the phone may act on: right domain, not a garage/gate/door/lock. */
    private static JSONObject checked(Context c, String id, String... domains) throws Exception {
        if (id == null || !id.matches("[a-z_]+\\.[a-z0-9_]+")) throw new IllegalArgumentException("Bad entity");
        String domain = id.substring(0, id.indexOf('.'));
        boolean ok = false;
        for (String d : domains) ok |= d.equals(domain);
        if (!ok) throw new IllegalArgumentException("Not allowed from the TV");
        JSONObject st = stateOf(c, id);
        if (dangerous(st.optJSONObject("attributes"))) throw new IllegalArgumentException("Not allowed from the TV");
        return st;
    }

    static SharedPreferences homePrefs(Context c) { return c.getSharedPreferences("ha_home", 0); }

    /** POST /home. Blocking; call from a worker thread. */
    static JSONObject op(Context c, JSONObject j) throws Exception {
        if (!configured(c)) throw new IllegalArgumentException("Connect Home Assistant in TV Home settings first");
        String op = j.optString("op");
        String id = j.optString("entity");
        switch (op) {
            case "state": {
                JSONArray all = allStates(c), out = new JSONArray();
                for (int i = 0; i < all.length() && out.length() < 120; i++) {
                    JSONObject o = all.getJSONObject(i);
                    String eid = o.optString("entity_id");
                    int dot = eid.indexOf('.');
                    if (dot < 1) continue;
                    String domain = eid.substring(0, dot);
                    JSONObject a = o.optJSONObject("attributes");
                    if (!controllable(domain) || dangerous(a)) continue;
                    if (domain.equals("sensor") && (a == null || a.optString("unit_of_measurement").isEmpty())) continue;
                    if (domain.equals("binary_sensor") && (a == null || !"occupancy motion opening window moisture smoke".contains(a.optString("device_class", "~")))) continue;
                    JSONObject e = new JSONObject().put("entity", eid).put("domain", domain).put("state", o.optString("state"))
                            .put("name", a != null ? a.optString("friendly_name", eid) : eid);
                    if (a != null) {
                        if (domain.equals("climate")) e.put("temp", a.opt("temperature")).put("current", a.opt("current_temperature"))
                                .put("modes", a.optJSONArray("hvac_modes")).put("min", a.opt("min_temp")).put("max", a.opt("max_temp"));
                        if (domain.equals("sensor")) e.put("unit", a.optString("unit_of_measurement"));
                    }
                    out.put(e);
                }
                SharedPreferences p = homePrefs(c);
                return new JSONObject().put("entities", out)
                        .put("doorbell", p.getString("doorbell", "")).put("camera", p.getString("camera", ""));
            }
            case "toggle":
                checked(c, id, "light", "switch", "input_boolean", "fan");
                call(c, id.substring(0, id.indexOf('.')), "toggle", new JSONObject().put("entity_id", id));
                return new JSONObject();
            case "run":
                checked(c, id, "scene", "script");
                call(c, id.substring(0, id.indexOf('.')), "turn_on", new JSONObject().put("entity_id", id));
                return new JSONObject();
            case "cover": {
                checked(c, id, "cover");
                String a = j.optString("action");
                if (!a.equals("open") && !a.equals("close") && !a.equals("stop")) throw new IllegalArgumentException("Bad action");
                call(c, "cover", a + "_cover", new JSONObject().put("entity_id", id));
                return new JSONObject();
            }
            case "climate": {
                checked(c, id, "climate");
                if (j.has("temp")) {
                    double t = j.getDouble("temp");
                    if (t < 10 || t > 35) throw new IllegalArgumentException("Pick 10 to 35 degrees");
                    call(c, "climate", "set_temperature", new JSONObject().put("entity_id", id).put("temperature", t));
                }
                if (j.has("mode")) {
                    String m = j.getString("mode");
                    if (!m.matches("[a-z_]{2,16}")) throw new IllegalArgumentException("Bad mode");
                    call(c, "climate", "set_hvac_mode", new JSONObject().put("entity_id", id).put("hvac_mode", m));
                }
                return new JSONObject();
            }
            case "snapshot": {
                checked(c, id, "camera");
                return new JSONObject().put("jpeg", android.util.Base64.encodeToString(snapshot(c, id), android.util.Base64.NO_WRAP));
            }
            case "doorbell": {
                String bell = j.optString("doorbell"), cam = j.optString("camera");
                if (!bell.isEmpty()) checked(c, bell, "event", "binary_sensor", "input_boolean");
                if (!cam.isEmpty()) checked(c, cam, "camera");
                homePrefs(c).edit().putString("doorbell", bell).putString("camera", cam).apply();
                Doorbell.ensure(c);
                return new JSONObject();
            }
            default: throw new IllegalArgumentException("Unknown smart home action");
        }
    }

    /** A still from a camera, at most 2 MB. Blocking. */
    static byte[] snapshot(Context c, String camera) throws Exception {
        HttpURLConnection conn = open(c, "/api/camera_proxy/" + camera, "GET");
        try {
            if (conn.getResponseCode() != 200) throw new Exception("Camera " + conn.getResponseCode());
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = conn.getInputStream()) {
                byte[] b = new byte[16384]; int n;
                while ((n = in.read(b)) != -1) { if (bytes.size() + n > 2 * 1024 * 1024) throw new Exception("Too large"); bytes.write(b, 0, n); }
            }
            return bytes.toByteArray();
        } finally { conn.disconnect(); }
    }

    /** The state the doorbell watch compares: an event's last time, or a sensor's on/off. Blocking. */
    static String bellState(Context c, String id) throws Exception {
        return stateOf(c, id).optString("state");
    }
}
