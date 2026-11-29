package com.pandxsah.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Support for standard Android icon packs (the ones Nova, ADW and Apex launchers use).
 * A pack is any installed app that declares one of the theme actions below and ships an
 * appfilter.xml mapping app components to drawable names. Choosing a pack swaps the icon of
 * every app that the pack covers; apps it does not cover keep their own icon or banner.
 */
final class IconPacks {
    private static final String PREFS = "icon_packs";
    private static final String K_PACK = "pack";
    private static final String[] ACTIONS = {
            "org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme", "app.lawnchair.icons.THEMED_ICON"
    };

    private static String loadedPack = "";
    private static Map<String, String> byComponent = new HashMap<>();
    private static Map<String, String> byPackage = new HashMap<>();
    private static Resources packRes;

    private IconPacks() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String selected(Context c) { return prefs(c).getString(K_PACK, ""); }

    static void select(Context c, String pkg) {
        prefs(c).edit().putString(K_PACK, pkg == null ? "" : pkg).apply();
        synchronized (IconPacks.class) { loadedPack = ""; }
    }

    /** Installed icon packs, package name to label. */
    static Map<String, String> installed(Context c) {
        PackageManager pm = c.getPackageManager();
        Map<String, String> out = new LinkedHashMap<>();
        for (String action : ACTIONS) {
            try {
                for (ResolveInfo ri : pm.queryIntentActivities(new Intent(action), 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (!out.containsKey(pkg)) out.put(pkg, ri.loadLabel(pm).toString());
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    static String selectedLabel(Context c) {
        String p = selected(c);
        if (p.isEmpty()) return "Off";
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString();
        } catch (Exception e) {
            return "Not installed";
        }
    }

    private static synchronized void ensureLoaded(Context c, String pack) {
        if (pack.equals(loadedPack)) return;
        byComponent = new HashMap<>();
        byPackage = new HashMap<>();
        packRes = null;
        loadedPack = pack;
        try {
            Resources res = c.getPackageManager().getResourcesForApplication(pack);
            packRes = res;
            XmlPullParser xp = null;
            int id = res.getIdentifier("appfilter", "xml", pack);
            if (id != 0) {
                xp = res.getXml(id);
            } else {
                try (InputStream in = res.getAssets().open("appfilter.xml")) {
                    xp = XmlPullParserFactory.newInstance().newPullParser();
                    xp.setInput(in, "UTF-8");
                    parse(xp);
                    return;
                }
            }
            parse(xp);
            if (xp instanceof XmlResourceParser) ((XmlResourceParser) xp).close();
        } catch (Exception ignored) {
            // A broken or missing pack just means no replacement icons.
        }
    }

    private static void parse(XmlPullParser xp) throws Exception {
        int ev = xp.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && "item".equals(xp.getName())) {
                String comp = xp.getAttributeValue(null, "component");
                String draw = xp.getAttributeValue(null, "drawable");
                if (comp != null && draw != null && comp.startsWith("ComponentInfo{") && comp.endsWith("}")) {
                    String inner = comp.substring(14, comp.length() - 1);
                    int slash = inner.indexOf('/');
                    if (slash > 0) {
                        String pkg = inner.substring(0, slash);
                        String cls = inner.substring(slash + 1);
                        if (cls.startsWith(".")) cls = pkg + cls;
                        byComponent.put(pkg + "/" + cls, draw);
                        if (!byPackage.containsKey(pkg)) byPackage.put(pkg, draw);
                    }
                }
            }
            ev = xp.next();
        }
    }

    /** The pack's icon for this component, or the original when no pack is chosen or it has none. */
    static Drawable apply(Context c, ComponentName cn, Drawable original) {
        String pack = selected(c);
        if (pack.isEmpty()) return original;
        ensureLoaded(c, pack);
        Resources res = packRes;
        if (res == null) return original;
        String name = byComponent.get(cn.getPackageName() + "/" + cn.getClassName());
        if (name == null) name = byPackage.get(cn.getPackageName());
        if (name == null) return original;
        try {
            int id = res.getIdentifier(name, "drawable", pack);
            if (id == 0) id = res.getIdentifier(name, "mipmap", pack);
            if (id == 0) return original;
            Drawable d = res.getDrawable(id, null);
            return d != null ? d : original;
        } catch (Exception e) {
            return original;
        }
    }

    /** True when a pack is chosen and covers this component. */
    static boolean covers(Context c, ComponentName cn) {
        String pack = selected(c);
        if (pack.isEmpty()) return false;
        ensureLoaded(c, pack);
        return byComponent.containsKey(cn.getPackageName() + "/" + cn.getClassName())
                || byPackage.containsKey(cn.getPackageName());
    }

    static void settings(Activity a, Runnable onChanged) {
        Map<String, String> packs = installed(a);
        List<String> pkgs = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        pkgs.add("");
        labels.add("Off (use each app's own icon)");
        for (Map.Entry<String, String> e : packs.entrySet()) {
            pkgs.add(e.getKey());
            labels.add(e.getValue());
        }
        if (packs.isEmpty()) {
            new AlertDialog.Builder(a)
                    .setTitle("Icon packs")
                    .setMessage("No icon pack is installed on this TV. Install a standard Android icon pack "
                            + "(one that works with Nova or ADW launcher), then come back here.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        int checked = Math.max(0, pkgs.indexOf(selected(a)));
        new AlertDialog.Builder(a)
                .setTitle("Icon pack")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    select(a, pkgs.get(which));
                    d.dismiss();
                    if (onChanged != null) onChanged.run();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
