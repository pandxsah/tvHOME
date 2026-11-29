package dev.couchtv.ontv.extras;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * The fork's extras from TV Home, behind /api/extra/ (paired phones only) and the phone page /extras:
 * the Cinematic screensaver's media, cricket and football scores, and Stremio / Nuvio continue
 * watching in the home's Keep watching row. Kept apart from Couch TV's own code so upstream updates
 * merge cleanly: Server.kt, Now.kt and the manifest each call in here in one or two lines.
 */
public final class Extras {
    private Extras() { }

    public static final String CLOUD_PREFIX = "cloud:";
    public static final long MAX_MEDIA = 400L * 1024 * 1024;

    private static final Map<String, WatchCloud.QrLogin> PENDING = new HashMap<>();
    private static final Map<String, Long> FETCHED = new HashMap<>();

    private static WatchCloud cloud(Context c, String app) {
        if ("stremio".equals(app)) return new StremioCloud(c);
        if ("nuvio".equals(app)) return new NuvioCloud(c);
        throw new IllegalArgumentException("Unknown app");
    }

    /** One /api/extra/... call (not the media upload). Blocking: Server calls it on its worker thread. */
    public static JSONObject handle(Context c, String method, String path, JSONObject body) throws Exception {
        c = c.getApplicationContext();
        String op = method + " " + path;
        switch (op) {
            case "GET /api/extra/state": {
                JSONObject clouds = new JSONObject();
                for (String app : new String[]{"stremio", "nuvio"}) {
                    WatchCloud w = cloud(c, app);
                    clouds.put(app, new JSONObject().put("signed_in", w.isSignedIn()).put("on", w.popupEnabled()));
                }
                File[] media = CinematicPlayer.videoDir(c).listFiles();
                return new JSONObject().put("sports", Sports.state(c)).put("clouds", clouds)
                        .put("screensaver", new JSONObject().put("own", media == null ? 0 : media.length)
                                .put("total", CinematicPlayer.files(c).size()));
            }
            case "GET /api/extra/cards":
                return new JSONObject().put("cards", Sports.cards(c));
            case "POST /api/extra/sports":
                Sports.save(c, body);
                return Sports.state(c);
            case "POST /api/extra/cloud/start": {
                String app = body.optString("app");
                WatchCloud.QrLogin l = cloud(c, app).startQrLogin("Couch TV");
                synchronized (PENDING) { PENDING.put(app, l); }
                return new JSONObject().put("url", l.qrUrl != null && !l.qrUrl.isEmpty() ? l.qrUrl : l.verificationUrl)
                        .put("code", l.userCode == null ? "" : l.userCode);
            }
            case "POST /api/extra/cloud/poll": {
                String app = body.optString("app");
                WatchCloud.QrLogin l;
                synchronized (PENDING) { l = PENDING.get(app); }
                if (l == null) throw new IllegalArgumentException("Start the sign-in again");
                boolean done;
                try {
                    done = cloud(c, app).pollQrLogin(l);
                } catch (WatchCloud.QrExpiredException e) {
                    synchronized (PENDING) { PENDING.remove(app); }
                    throw new IllegalArgumentException("The code ran out. Start the sign-in again.");
                }
                if (done) synchronized (PENDING) { PENDING.remove(app); FETCHED.remove(app); }
                return new JSONObject().put("done", done);
            }
            case "POST /api/extra/cloud/signout": {
                String app = body.optString("app");
                cloud(c, app).signOut();
                return new JSONObject().put("done", true);
            }
            case "POST /api/extra/cloud/toggle": {
                WatchCloud w = cloud(c, body.optString("app"));
                w.setPopupEnabled(body.optBoolean("on", true));
                return new JSONObject().put("on", w.popupEnabled());
            }
            case "POST /api/extra/screensaver/preview": {
                c.startActivity(new Intent(c, CinematicActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return new JSONObject();
            }
            case "POST /api/extra/screensaver/clear": {
                File[] fs = CinematicPlayer.videoDir(c).listFiles();
                if (fs != null) for (File f : fs) f.delete();
                return new JSONObject();
            }
            default:
                throw new IllegalArgumentException("Unknown extra");
        }
    }

    /** POST /api/extra/media?name=clip.mp4: a photo or video for the screensaver, the body is the file. */
    public static JSONObject saveMedia(Context c, InputStream in, long length, String name) throws Exception {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        if (!n.matches(".+\\.(jpg|jpeg|png|webp|mp4|m4v|webm|mkv|mov)")) throw new IllegalArgumentException("Send a photo or a video (MP4, MOV, MKV, WebM)");
        if (length <= 0 || length > MAX_MEDIA) throw new IllegalArgumentException("Up to 400 MB per file");
        File dir = CinematicPlayer.videoDir(c.getApplicationContext());
        File[] existing = dir.listFiles();
        if (existing != null && existing.length >= 60) throw new IllegalArgumentException("The screensaver holds 60 files. Clear some first.");
        File out = new File(dir, System.currentTimeMillis() + "-" + (n.length() > 60 ? n.substring(n.length() - 60) : n));
        long left = length;
        FileOutputStream os = new FileOutputStream(out);
        try {
            byte[] b = new byte[65536];
            while (left > 0) {
                int r = in.read(b, 0, (int) Math.min(b.length, left));
                if (r < 0) break;
                os.write(b, 0, r);
                left -= r;
            }
        } finally {
            os.close();
        }
        if (left > 0) { out.delete(); throw new IllegalArgumentException("The upload stopped early. Try again."); }
        return new JSONObject().put("file", out.getName());
    }

    // ------------------------------------------------------------------ Keep watching

    /** A Keep watching card from a cloud app, with its time, for Now.continueItems. */
    public static final class Card {
        public final String title, pkg;
        public final long whenMs;
        public final JSONObject json;
        Card(String title, String pkg, long whenMs, JSONObject json) { this.title = title; this.pkg = pkg; this.whenMs = whenMs; this.json = json; }
    }

    /** Stremio and Nuvio continue watching (cached; refreshed in the background every 10 minutes). */
    public static List<Card> cloudCards(Context c) {
        c = c.getApplicationContext();
        List<Card> out = new ArrayList<>();
        for (String app : new String[]{"stremio", "nuvio"}) {
            final WatchCloud w = cloud(c, app);
            if (!w.isSignedIn() || !w.popupEnabled()) continue;
            refreshAsync(app, w);
            List<WatchCloud.Item> items = w.loadCache(w.profile());
            if (items == null) continue;
            String pkg = w.defaultPackage();
            for (int i = 0; i < items.size() && i < 10; i++) {
                WatchCloud.Item it = items.get(i);
                if (it.title == null || it.title.isEmpty()) continue;
                try {
                    JSONObject j = new JSONObject().put("id", CLOUD_PREFIX + app + ":" + i).put("title", it.title)
                            .put("episode_title", JSONObject.NULL)
                            .put("season", it.season > 0 ? it.season : JSONObject.NULL)
                            .put("episode", it.episode > 0 ? it.episode : JSONObject.NULL)
                            .put("app", new JSONObject().put("package", pkg).put("name", w.name()))
                            .put("service", JSONObject.NULL)
                            .put("poster", it.poster != null && it.poster.startsWith("https://") ? it.poster : JSONObject.NULL)
                            .put("backdrop", JSONObject.NULL)
                            .put("progress", it.duration > 0 && it.position > 0 ? Math.min(1.0, it.fraction()) : JSONObject.NULL)
                            .put("kind", "continue").put("last_played", iso(it.lastWatched)).put("source", app);
                    out.add(new Card(it.title, pkg, it.lastWatched, j));
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    private static void refreshAsync(final String app, final WatchCloud w) {
        synchronized (FETCHED) {
            Long at = FETCHED.get(app);
            if (at != null && System.currentTimeMillis() - at < 10 * 60_000L) return;
            FETCHED.put(app, System.currentTimeMillis());
        }
        new Thread(() -> {
            try {
                int p = w.profile();
                w.saveCache(p, w.continueWatching(p, 10));
            } catch (Exception ignored) {
                // offline or signed out elsewhere: keep the cached row
            }
        }, "extras-" + app).start();
    }

    /** Opens a cloud Keep watching card in its app. False if it is no longer there. */
    public static boolean openCloud(Context c, String id) {
        c = c.getApplicationContext();
        String[] parts = id.substring(CLOUD_PREFIX.length()).split(":");
        if (parts.length != 2) return false;
        WatchCloud w;
        try { w = cloud(c, parts[0]); } catch (IllegalArgumentException e) { return false; }
        List<WatchCloud.Item> items = w.loadCache(w.profile());
        int i;
        try { i = Integer.parseInt(parts[1]); } catch (NumberFormatException e) { return false; }
        if (items == null || i < 0 || i >= items.size()) return false;
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(w.deepLink(items.get(i)))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (installed(c, w.defaultPackage())) view.setPackage(w.defaultPackage());
        try {
            c.startActivity(view);
            return true;
        } catch (Exception e) {
            Intent launch = c.getPackageManager().getLeanbackLaunchIntentForPackage(w.defaultPackage());
            if (launch == null) return false;
            c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        }
    }

    private static boolean installed(Context c, String pkg) {
        try { c.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(ms > 0 ? ms : System.currentTimeMillis()));
    }
}
