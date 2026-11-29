package com.pandxsah.tvhome;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Find and play" for the phone remote (idea from Couch TV's Finder, MIT): the phone sends a show's name,
 * the TV looks it up with the same JustWatch search as the TV's own Search panel (Search.titles), and
 * opens it in an installed app with Search.open (the title page in the app, JustWatch's Android TV link,
 * the app's own search, or the app). Network calls block: never call from the UI thread.
 */
final class PhoneFinder {
    private PhoneFinder() { }

    /** Last results per paired phone, so "play" opens exactly what the phone was shown. */
    private static final Map<String, List<Search.Title>> LAST = new ConcurrentHashMap<>();

    /** Search.Apps without the launcher's app map: every TV launcher entry by name, plus the browsers. */
    static Search.Apps apps(Context c) {
        Search.RESOLVED.clear();
        Search.Apps a = new Search.Apps();
        PackageManager pm = c.getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(c.getPackageName())) continue;
            a.byLabel.put(Search.norm(r.loadLabel(pm).toString()), pkg);
        }
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com/")), 0)) {
            a.browsers.add(r.activityInfo.packageName);
        }
        return a;
    }

    /** POST /find {q}: up to 8 titles with where each streams. */
    static JSONObject find(Context c, String session, String q) throws Exception {
        q = q == null ? "" : q.trim();
        if (q.length() < 2) throw new IllegalArgumentException("Type at least two letters");
        if (q.length() > 80) q = q.substring(0, 80);
        List<Search.Title> titles = Search.titles(c, q, apps(c));
        if (titles.size() > 8) titles = titles.subList(0, 8);
        LAST.put(session, titles);
        if (LAST.size() > 16) LAST.keySet().removeIf(k -> !k.equals(session) && LAST.size() > 16);
        JSONArray out = new JSONArray();
        for (int i = 0; i < titles.size(); i++) {
            Search.Title t = titles.get(i);
            JSONArray offers = new JSONArray();
            for (int j = 0; j < t.offers.size() && j < 6; j++) {
                Search.Offer o = t.offers.get(j);
                offers.put(new JSONObject().put("i", j).put("service", o.service).put("kind", o.label())
                        .put("installed", o.installed()));
            }
            out.put(new JSONObject().put("i", i).put("title", t.title).put("year", t.year).put("type", t.type)
                    .put("poster", t.poster).put("overview", t.overview).put("offers", offers));
        }
        return new JSONObject().put("titles", out);
    }

    /**
     * POST /play {title, offer}: opens result {@code title} of this phone's last search in offer
     * {@code offer} (-1 = the best installed one). Returns a short line for the phone.
     */
    static String play(Context c, String session, int title, int offer) {
        List<Search.Title> titles = LAST.get(session);
        if (titles == null || title < 0 || title >= titles.size()) throw new IllegalArgumentException("Search again");
        Search.Title t = titles.get(title);
        Search.Offer o = null;
        if (offer >= 0 && offer < t.offers.size()) o = t.offers.get(offer);
        else for (Search.Offer x : t.offers) if (x.installed()) { o = x; break; }
        if (o == null) {
            String where = t.offers.isEmpty() ? "no streaming app in India right now" : t.offers.get(0).service;
            throw new IllegalArgumentException(t.title + " isn't on an app on this TV (streams on " + where + ")");
        }
        if (!o.installed() && !"STREMIO".equals(o.monetization)) {
            Search.get(c, o);
            return o.service + " isn't installed: opened it in the Play Store";
        }
        Search.open(c, t, o);
        return "Opening " + t.title + " in " + o.service;
    }

    /** Plays the best match for a name in one step (used by the assistant). */
    static String playByName(Context c, String session, String q, String service) throws Exception {
        find(c, session, q);
        List<Search.Title> titles = LAST.get(session);
        if (titles == null || titles.isEmpty()) return "Couldn't find " + q;
        String want = Search.norm(q);
        int pick = 0;
        for (int i = 0; i < titles.size(); i++) if (Search.norm(titles.get(i).title).equals(want)) { pick = i; break; }
        int offer = -1;
        if (service != null && !service.isEmpty()) {
            String s = Search.norm(service);
            List<Search.Offer> os = titles.get(pick).offers;
            for (int j = 0; j < os.size(); j++) if (Search.norm(os.get(j).service).contains(s)) { offer = j; break; }
        }
        return play(c, session, pick, offer);
    }
}
