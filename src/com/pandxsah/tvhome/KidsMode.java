package com.pandxsah.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;

/**
 * Kids mode (idea from Couch TV's kids mode, MIT): one profile is marked as the kids profile, with a
 * PIN of 4 to 8 digits and a short list of apps. While that profile is current, other apps don't open
 * (from Home, from the phone remote, or from anywhere else while the TV Home accessibility service is
 * on), and switching profile or opening TV Home settings asks for the PIN. Set up from the phone
 * remote (admin). The PIN keeps a child out; it is not a password, so it is stored as a salted hash.
 * Inside an allowed app the child can browse that app: set up the app's own kids profile too.
 */
final class KidsMode {
    private KidsMode() { }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("kids_mode", 0); }

    static String kidProfile(Context c) { return prefs(c).getString("profile", ""); }

    static boolean active(Context c) {
        String kid = kidProfile(c);
        return !kid.isEmpty() && kid.equals(Profiles.current(c).id);
    }

    static Set<String> apps(Context c) {
        Set<String> out = new HashSet<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("apps", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Packages that must keep working in kids mode: TV Home itself and the system's own screens. */
    private static boolean system(Context c, String pkg) {
        return pkg.equals(c.getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui")
                || pkg.startsWith("com.google.android.inputmethod") || pkg.contains(".ime") || pkg.contains("keyboard");
    }

    static boolean allowed(Context c, String pkg) {
        if (pkg == null || !active(c)) return true;
        return system(c, pkg) || apps(c).contains(pkg);
    }

    private static String hash(String salt, String pin) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    static boolean checkPin(Context c, String pin) {
        SharedPreferences p = prefs(c);
        String want = p.getString("pin", "");
        return !want.isEmpty() && MessageDigest.isEqual(want.getBytes(StandardCharsets.UTF_8),
                hash(p.getString("salt", ""), pin == null ? "" : pin).getBytes(StandardCharsets.UTF_8));
    }

    /** Runs {@code then} at once outside kids mode, or after the right PIN inside it. */
    static void askPin(final Activity a, final Runnable then, final Runnable cancelled) {
        if (!active(a)) { then.run(); return; }
        final EditText in = new EditText(a);
        in.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        in.setSingleLine(true);
        new android.app.AlertDialog.Builder(a, R.style.TvHomeDialog)
                .setTitle("Kids mode")
                .setMessage("Enter the PIN to leave kids mode")
                .setView(in)
                .setPositiveButton("OK", (d, w) -> {
                    if (checkPin(a, in.getText().toString().trim())) then.run();
                    else {
                        Toast.makeText(a, "Wrong PIN", Toast.LENGTH_SHORT).show();
                        if (cancelled != null) cancelled.run();
                    }
                })
                .setNegativeButton("Cancel", (d, w) -> { if (cancelled != null) cancelled.run(); })
                .setOnCancelListener(d -> { if (cancelled != null) cancelled.run(); })
                .show();
        in.requestFocus();
    }

    static void blocked(Context c) {
        Toast.makeText(c.getApplicationContext(), "Not in kids mode. Ask a grown-up.", Toast.LENGTH_SHORT).show();
    }

    /** POST /kids (admin): state, set, off. */
    static JSONObject op(Context c, JSONObject j) throws Exception {
        String op = j.optString("op", "state");
        SharedPreferences p = prefs(c);
        if (op.equals("set")) {
            String profile = j.optString("profile");
            boolean known = false;
            for (Profiles.Profile pr : Profiles.list(c)) known |= pr.id.equals(profile);
            if (!known) throw new IllegalArgumentException("Pick a profile");
            String pin = j.optString("pin");
            boolean hasPin = !p.getString("pin", "").isEmpty();
            if (!pin.isEmpty() && !pin.matches("[0-9]{4,8}")) throw new IllegalArgumentException("The PIN is 4 to 8 digits");
            if (pin.isEmpty() && !hasPin) throw new IllegalArgumentException("Choose a PIN of 4 to 8 digits");
            JSONArray apps = j.optJSONArray("apps");
            JSONArray clean = new JSONArray();
            for (int i = 0; apps != null && i < apps.length() && clean.length() < 12; i++) {
                String pkg = apps.optString(i);
                if (pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") && Suggestions.installed(c, pkg)) clean.put(pkg);
            }
            SharedPreferences.Editor e = p.edit().putString("profile", profile).putString("apps", clean.toString());
            if (!pin.isEmpty()) {
                byte[] s = new byte[12];
                new java.security.SecureRandom().nextBytes(s);
                String salt = android.util.Base64.encodeToString(s, android.util.Base64.NO_WRAP);
                e.putString("salt", salt).putString("pin", hash(salt, pin));
            }
            e.apply();
        } else if (op.equals("off")) {
            p.edit().clear().apply();
        }
        JSONArray profiles = new JSONArray();
        for (Profiles.Profile pr : Profiles.list(c)) profiles.put(new JSONObject().put("id", pr.id).put("name", pr.name));
        JSONArray installed = new JSONArray();
        PackageManager pm = c.getPackageManager();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(c.getPackageName()) || installed.length() >= 200) continue;
            installed.put(new JSONObject().put("package", pkg).put("name", r.loadLabel(pm).toString()));
        }
        return new JSONObject().put("profile", kidProfile(c)).put("apps", new JSONArray(apps(c)))
                .put("hasPin", !p.getString("pin", "").isEmpty()).put("profiles", profiles).put("installed", installed)
                .put("active", active(c));
    }
}
