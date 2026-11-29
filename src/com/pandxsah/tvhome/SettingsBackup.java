package com.pandxsah.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Versioned, validated settings backup (format "tvhome-backup", version 2).
 *
 * Only preference files on an allow-list are exported or restored. Credentials, pairing tokens,
 * ADB state, and exposure switches (web server on/off) are never exported, and a backup file can
 * never write them: restore ignores every file or key that is not allowed, whatever the file says.
 * Restore validates everything first, snapshots the current settings, applies, and rolls back if a
 * write fails. Older "tvos-launcher-backup" v1 files are still read, through the same filter.
 */
final class SettingsBackup {
    private SettingsBackup() { }

    static final String FORMAT = "tvhome-backup";
    static final String LEGACY_FORMAT = "tvos-launcher-backup";
    static final int VERSION = 2;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_FILES = 64;
    private static final int MAX_ENTRIES_PER_FILE = 5000;
    private static final int MAX_STRING = 256 * 1024;
    private static final int KEEP_SNAPSHOTS = 3;

    /** Preference files that may be backed up and restored (exact names). */
    private static final Set<String> ALLOW = new LinkedHashSet<>(java.util.Arrays.asList(
            "settings", "setup", "profiles", "home", "home_default", "home_dashboard_prefs", "media_widget_last",
            "app_custom_names", "button_mapper", "control_panel", "controls", "classic_prefs", "sounds",
            "weather", "weather_store", "suggestions", "inputs", "clicks", "media_watch", "cw_dismissed", "recents",
            "cleanyourtv", "cleanyourtv_prefs", "custom_media", "screensaver"));

    /** Per-profile files: home_p2, home_dashboard_prefs_p2, ... */
    private static final Pattern ALLOW_PATTERN = Pattern.compile("^(home|home_dashboard_prefs|media_widget_last|settings|custom_media|classic_prefs)_p[0-9]{1,3}$");

    /** Never exported, never restored, even if named in a file. */
    private static final Set<String> DENY = new LinkedHashSet<>(java.util.Arrays.asList(
            "present_pairing", "adb_state", "local_adb", "stremio_cloud", "nuvio_cloud",
            "presentation", "present", "updates", "app_updater", "airplay"));

    /** Keys never exported or restored from any allowed file. */
    private static final Pattern KEY_DENY = Pattern.compile(
            "(?i)(^|_)(token|tokens|secret|password|passwd|auth_key|refresh|access|cookie|api_?key|credential|credentials)(_|$)|tmdb_token|admin_token");

    static String lastSummary = "";

    static boolean fileAllowed(String name) {
        if (name == null || name.isEmpty() || name.length() > 64) return false;
        if (DENY.contains(name)) return false;
        return ALLOW.contains(name) || ALLOW_PATTERN.matcher(name).matches();
    }

    static boolean keyAllowed(String key) {
        return key != null && !key.isEmpty() && key.length() <= 200 && !KEY_DENY.matcher(key).find();
    }

    // ------------------------------------------------------------------ export

    static String build(Context c) throws Exception {
        JSONObject prefs = new JSONObject();
        for (String name : existingFiles(c)) {
            if (!fileAllowed(name)) continue;
            JSONObject entries = exportFile(c.getSharedPreferences(name, Context.MODE_PRIVATE));
            if (entries.length() > 0) prefs.put(name, entries);
        }
        JSONObject root = new JSONObject();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        root.put("createdAt", System.currentTimeMillis());
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            root.put("app", new JSONObject().put("package", c.getPackageName()).put("versionName", pi.versionName));
        } catch (Throwable ignored) {
        }
        root.put("note", "Settings only. Sign-in tokens, pairing codes and ADB keys are never included.");
        String prefsText = prefs.toString();
        root.put("prefs", prefs);
        root.put("checksum", sha256(prefsText));
        return root.toString(2);
    }

    private static Set<String> existingFiles(Context c) {
        Set<String> names = new LinkedHashSet<>(ALLOW);
        try {
            File[] files = new File(c.getApplicationInfo().dataDir, "shared_prefs").listFiles();
            if (files != null) {
                for (File f : files) {
                    String n = f.getName();
                    if (n.endsWith(".xml")) names.add(n.substring(0, n.length() - 4));
                }
            }
        } catch (Throwable ignored) {
        }
        return names;
    }

    private static JSONObject exportFile(SharedPreferences sp) throws Exception {
        JSONObject entries = new JSONObject();
        Map<String, ?> all = sp.getAll();
        if (all == null) return entries;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (!keyAllowed(k) || v == null) continue;
            JSONObject item = new JSONObject();
            if (v instanceof Boolean) {
                item.put("t", "bool").put("v", (Boolean) v);
            } else if (v instanceof Integer) {
                item.put("t", "int").put("v", (Integer) v);
            } else if (v instanceof Long) {
                item.put("t", "long").put("v", (Long) v);
            } else if (v instanceof Float) {
                item.put("t", "float").put("v", ((Float) v).doubleValue());
            } else if (v instanceof String) {
                if (((String) v).length() > MAX_STRING) continue;
                item.put("t", "string").put("v", (String) v);
            } else if (v instanceof Set) {
                JSONArray arr = new JSONArray();
                for (Object o : (Set<?>) v) if (o != null) arr.put(o.toString());
                item.put("t", "set").put("v", arr);
            } else {
                continue;
            }
            entries.put(k, item);
        }
        return entries;
    }

    // ------------------------------------------------------------------ restore

    /** A fully validated, filtered restore plan. Nothing has been written yet. */
    static final class Plan {
        final Map<String, Map<String, Object>> files = new LinkedHashMap<>();
        final List<String> skippedFiles = new ArrayList<>();
        int skippedKeys;
        int version;
    }

    /** Parses and validates a backup. Throws with a human-readable reason; never writes anything. */
    static Plan validate(String text) throws Exception {
        if (text == null || text.trim().isEmpty()) throw new Exception("The backup file is empty.");
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw new Exception("The backup file is too large.");
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (Exception e) {
            throw new Exception("This is not a valid backup file.");
        }
        String format = root.optString("format", "");
        int version = root.optInt("version", 0);
        if (!FORMAT.equals(format) && !LEGACY_FORMAT.equals(format)) throw new Exception("This is not a TV Home backup.");
        if (version < 1 || version > VERSION) {
            throw new Exception("This backup was made by a newer version (format " + version + "). Update TV Home first.");
        }
        JSONObject prefs = root.optJSONObject("prefs");
        if (prefs == null) throw new Exception("The backup has no settings.");
        if (version >= 2) {
            if (!sha256(prefs.toString()).equals(root.optString("checksum"))) {
                throw new Exception("The backup is damaged (checksum mismatch).");
            }
        }
        Plan plan = new Plan();
        plan.version = version;
        if (prefs.length() > MAX_FILES) throw new Exception("The backup has too many settings files.");
        Iterator<String> names = prefs.keys();
        while (names.hasNext()) {
            String name = names.next();
            JSONObject entries = prefs.optJSONObject(name);
            if (entries == null) throw new Exception("Settings file \"" + name + "\" is malformed.");
            if (!fileAllowed(name)) {
                plan.skippedFiles.add(name);
                continue;
            }
            if (entries.length() > MAX_ENTRIES_PER_FILE) throw new Exception("Settings file \"" + name + "\" is too large.");
            Map<String, Object> parsed = new LinkedHashMap<>();
            Iterator<String> keys = entries.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!keyAllowed(k)) {
                    plan.skippedKeys++;
                    continue;
                }
                JSONObject item = entries.optJSONObject(k);
                if (item == null) throw new Exception("Setting \"" + name + "/" + k + "\" is malformed.");
                parsed.put(k, parseValue(name, k, item));
            }
            plan.files.put(name, parsed);
        }
        if (plan.files.isEmpty()) throw new Exception("The backup has no restorable settings.");
        return plan;
    }

    private static Object parseValue(String file, String key, JSONObject item) throws Exception {
        String t = item.optString("t", "");
        String where = file + "/" + key;
        if ("bool".equals(t)) {
            if (!(item.opt("v") instanceof Boolean)) throw new Exception("Setting \"" + where + "\" has a bad value.");
            return item.getBoolean("v");
        } else if ("int".equals(t)) {
            Object v = item.opt("v");
            if (!(v instanceof Integer) && !(v instanceof Long)) throw new Exception("Invalid integer: " + where);
            long n = ((Number) v).longValue();
            if (n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) throw new Exception("Integer out of range: " + where);
            return (int) n;
        } else if ("long".equals(t)) {
            Object v = item.opt("v");
            if (!(v instanceof Integer) && !(v instanceof Long)) throw new Exception("Invalid number: " + where);
            return ((Number) v).longValue();
        } else if ("float".equals(t)) {
            if (!(item.opt("v") instanceof Number)) throw new Exception("Invalid number: " + where);
            float n = (float) item.getDouble("v");
            if (Float.isInfinite(n) || Float.isNaN(n)) throw new Exception("Number out of range: " + where);
            return n;
        } else if ("string".equals(t)) {
            if (!(item.opt("v") instanceof String)) throw new Exception("Invalid text: " + where);
            String s = item.getString("v");
            if (s.length() > MAX_STRING) throw new Exception("Setting \"" + where + "\" is too long.");
            return s;
        } else if ("set".equals(t)) {
            JSONArray arr = item.optJSONArray("v");
            Set<String> set = new LinkedHashSet<>();
            if (arr == null) throw new Exception("Invalid list: " + where);
            if (arr != null) {
                if (arr.length() > MAX_ENTRIES_PER_FILE) throw new Exception("Setting \"" + where + "\" is too large.");
                for (int i = 0; i < arr.length(); i++) {
                    Object v = arr.get(i);
                    if (!(v instanceof String) || ((String) v).length() > MAX_STRING)
                        throw new Exception("Invalid list item: " + where);
                    set.add((String) v);
                }
            }
            return set;
        }
        throw new Exception("Setting \"" + where + "\" has an unknown type.");
    }

    /** Validates, snapshots current settings, applies, and rolls back on failure. */
    @SuppressWarnings("unchecked")
    static synchronized boolean restore(Context c, String text) throws Exception {
        recoverPending(c);
        Plan plan = validate(text);
        // Snapshot of exactly the files this restore will touch, taken before any write.
        JSONObject snap = new JSONObject();
        for (String name : plan.files.keySet()) {
            snap.put(name, exportFile(c.getSharedPreferences(name, Context.MODE_PRIVATE)));
        }
        writeSnapshot(c, snap);
        android.util.AtomicFile journal = journal(c);
        FileOutputStream journalOut = journal.startWrite();
        try {
            journalOut.write(snap.toString().getBytes(StandardCharsets.UTF_8));
            journal.finishWrite(journalOut);
        } catch (Exception e) {
            journal.failWrite(journalOut);
            throw new Exception("Could not save restore recovery data. No settings were changed.", e);
        }
        List<String> done = new ArrayList<>();
        try {
            for (Map.Entry<String, Map<String, Object>> f : plan.files.entrySet()) {
                SharedPreferences sp = c.getSharedPreferences(f.getKey(), Context.MODE_PRIVATE);
                SharedPreferences.Editor ed = sp.edit();
                // Replace the allowed keys only; denied keys (tokens etc.) are left exactly as they are.
                for (String existing : new ArrayList<>(sp.getAll().keySet())) {
                    if (keyAllowed(existing)) ed.remove(existing);
                }
                for (Map.Entry<String, Object> e : f.getValue().entrySet()) put(ed, e.getKey(), e.getValue());
                done.add(f.getKey());
                if (!ed.commit()) throw new Exception("Could not write settings file \"" + f.getKey() + "\".");
            }
        } catch (Exception failure) {
            boolean recovered = rollback(c, new ArrayList<>(plan.files.keySet()), snap);
            if (recovered) journal.delete();
            throw new Exception(recovered ? "Restore failed. Your previous settings were recovered."
                    : "Restore failed. Recovery will be retried when TV Home starts.", failure);
        }
        journal.delete();
        lastSummary = plan.files.size() + " settings files restored"
                + (plan.skippedFiles.isEmpty() && plan.skippedKeys == 0 ? "" : "; skipped "
                + (plan.skippedFiles.size() + plan.skippedKeys) + " protected or unknown items");
        I18n.resetCache();
        if (PowerService.instance != null) PowerService.instance.syncVolumeHoldFix();
        return true;
    }

    @SuppressWarnings("unchecked")
    private static void put(SharedPreferences.Editor ed, String k, Object v) {
        if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
        else if (v instanceof Integer) ed.putInt(k, (Integer) v);
        else if (v instanceof Long) ed.putLong(k, (Long) v);
        else if (v instanceof Float) ed.putFloat(k, (Float) v);
        else if (v instanceof String) ed.putString(k, (String) v);
        else if (v instanceof Set) ed.putStringSet(k, (Set<String>) v);
    }

    private static boolean rollback(Context c, List<String> done, JSONObject snap) {
        boolean ok = true;
        for (String name : done) {
            try {
                JSONObject entries = snap.optJSONObject(name);
                SharedPreferences sp = c.getSharedPreferences(name, Context.MODE_PRIVATE);
                SharedPreferences.Editor ed = sp.edit();
                for (String existing : new ArrayList<>(sp.getAll().keySet())) if (keyAllowed(existing)) ed.remove(existing);
                if (entries != null) {
                    Iterator<String> keys = entries.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        put(ed, k, parseValue(name, k, entries.getJSONObject(k)));
                    }
                }
                if (!ed.commit()) ok = false;
            } catch (Exception ignored) {
                ok = false;
            }
        }
        return ok;
    }

    private static android.util.AtomicFile journal(Context c) {
        return new android.util.AtomicFile(new File(c.getFilesDir(), "restore-pending.json"));
    }

    static synchronized void beginHomeEdit(Context c, String homeFile, String widgetsFile) throws Exception {
        recoverPending(c);
        JSONObject snap = new JSONObject();
        for (String name : new String[]{homeFile, widgetsFile}) {
            if (!fileAllowed(name)) throw new Exception("Invalid profile settings file");
            snap.put(name, exportFile(c.getSharedPreferences(name, 0)));
        }
        android.util.AtomicFile journal = journal(c);
        FileOutputStream out = journal.startWrite();
        try { out.write(snap.toString().getBytes(StandardCharsets.UTF_8)); journal.finishWrite(out); }
        catch (Exception e) { journal.failWrite(out); throw e; }
    }

    static synchronized void finishHomeEdit(Context c, boolean success) throws Exception {
        if (success) journal(c).delete(); else recoverPending(c);
    }

    /** Durable undo journal: a killed process must never leave a half-restored profile. */
    static synchronized void recoverPending(Context c) throws Exception {
        android.util.AtomicFile journal = journal(c);
        if (!journal.getBaseFile().exists() && !new File(journal.getBaseFile() + ".bak").exists()) return;
        JSONObject snap = new JSONObject(new String(journal.readFully(), StandardCharsets.UTF_8));
        List<String> names = new ArrayList<>();
        Iterator<String> it = snap.keys();
        while (it.hasNext()) {
            String name = it.next();
            if (!fileAllowed(name)) throw new Exception("Invalid recovery settings file");
            names.add(name);
        }
        if (!rollback(c, names, snap)) throw new Exception("Settings recovery could not finish");
        journal.delete();
    }

    private static void writeSnapshot(Context c, JSONObject snap) {
        try {
            File dir = new File(c.getFilesDir(), "backup-snapshots");
            if (!dir.exists() && !dir.mkdirs()) return;
            File out = new File(dir, "pre-restore-" + System.currentTimeMillis() + ".json");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(snap.toString().getBytes(StandardCharsets.UTF_8));
            }
            File[] all = dir.listFiles();
            if (all != null && all.length > KEEP_SNAPSHOTS) {
                java.util.Arrays.sort(all, (a, b) -> a.getName().compareTo(b.getName()));
                for (int i = 0; i < all.length - KEEP_SNAPSHOTS; i++) all[i].delete();
            }
        } catch (Throwable ignored) {
            // snapshot is a safety net, not a gate
        }
    }

    private static String sha256(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
