package com.pandxsah.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Icon styles for TV Home's own tiles (Settings, More apps, Inputs, Apps, Search), from Couch TV's
 * Studio icon sets (MIT): Line, Solid, Two tone, Colour tile, Glass and Playful, drawn from Couch TV's
 * SVG paths into assets/iconstyles at build time. "Standard" keeps TV Home's own glyphs.
 * Also the Glass app icons switch: each app icon in light glass, its colours back when focused.
 */
final class IconStyle {
    private IconStyle() { }

    static final String STANDARD = "standard";
    static final String[] STYLES = {STANDARD, "line", "solid", "duotone", "tile", "glass", "playful"};

    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    private static android.content.SharedPreferences prefs(Context c) { return Profiles.scoped(c, "settings"); }

    static String get(Context c) {
        String v = prefs(c).getString("icon_style", STANDARD);
        for (String s : STYLES) if (s.equals(v)) return v;
        return STANDARD;
    }

    static void set(Context c, String style) { prefs(c).edit().putString("icon_style", style).apply(); }

    static String label(Context c, String s) {
        switch (s) {
            case "line": return I18n.s(c, "Line", "Çizgi");
            case "solid": return I18n.s(c, "Solid", "Dolu");
            case "duotone": return I18n.s(c, "Two tone", "Çift ton");
            case "tile": return I18n.s(c, "Colour tile", "Renkli karo");
            case "glass": return I18n.s(c, "Glass", "Cam");
            case "playful": return I18n.s(c, "Playful", "Eğlenceli");
            default: return I18n.s(c, "Standard", "Standart");
        }
    }

    /** True for styles whose picture is a whole tile (its own squircle), so the dock tile's own background steps aside. */
    static boolean fullTile(String style) { return "tile".equals(style) || "glass".equals(style); }

    /** The concept ("settings", "more", "input", "apps", "search") in the chosen style, or null for Standard. */
    static Bitmap bitmap(Context c, String concept) {
        String style = get(c);
        if (STANDARD.equals(style)) return null;
        String key = style + "-" + concept;
        synchronized (CACHE) {
            Bitmap b = CACHE.get(key);
            if (b != null && !b.isRecycled()) return b;
            try {
                InputStream in = c.getAssets().open("iconstyles/" + key + ".png");
                try { b = BitmapFactory.decodeStream(in); } finally { in.close(); }
            } catch (Exception e) {
                return null;
            }
            if (b != null) CACHE.put(key, b);
            return b;
        }
    }

    // ------------------------------------------------------------------ Glass app icons

    static boolean glassApps(Context c) { return prefs(c).getBoolean("glass_app_icons", false); }

    static void setGlassApps(Context c, boolean on) { prefs(c).edit().putBoolean("glass_app_icons", on).apply(); }

    private static ColorMatrixColorFilter glassFilter;

    /** Light glass: no colour, lifted towards white, a little see-through. */
    static ColorMatrixColorFilter glassFilter() {
        if (glassFilter == null) {
            ColorMatrix m = new ColorMatrix();
            m.setSaturation(0f);
            ColorMatrix lift = new ColorMatrix(new float[]{
                    0.55f, 0, 0, 0, 115,
                    0, 0.55f, 0, 0, 115,
                    0, 0, 0.55f, 0, 120,
                    0, 0, 0, 0.82f, 0});
            m.postConcat(lift);
            glassFilter = new ColorMatrixColorFilter(m);
        }
        return glassFilter;
    }
}
