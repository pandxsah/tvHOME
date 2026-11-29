package com.pandxsah.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Canvas Home: the top area of Home becomes a 24 x 12 grid where each widget sits at a saved
 * position and size. The layout is a small JSON document the phone designer (Design tab of the
 * phone web remote) edits and sends to the TV; the app icons below are untouched. Only widgets
 * named in the layout are shown. The grid keeps everything simple and light on a weak GPU.
 */
final class CanvasHome {
    static final int COLS = 24, ROWS = 12, MAX_ITEMS = 16;
    static final String CLOCK = "clock", DATE = "date";

    private CanvasHome() { }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("canvas_home", 0); }
    static boolean enabled(Context c) { return prefs(c).getBoolean("on", false); }
    static void setEnabled(Context c, boolean on) { prefs(c).edit().putBoolean("on", on).apply(); }
    static void reset(Context c) { prefs(c).edit().remove("layout").apply(); }

    /** Saved layout, or a sensible starting layout built from the widgets that are switched on. */
    static JSONArray layout(MainActivity host) {
        try {
            String saved = prefs(host).getString("layout", "");
            if (!saved.isEmpty()) return new JSONArray(saved);
        } catch (Exception ignored) { }
        return defaultLayout(host);
    }

    private static JSONArray defaultLayout(MainActivity host) {
        JSONArray out = new JSONArray();
        try {
            out.put(item(CLOCK, 0, 0, 8, 4));
            out.put(item(DATE, 0, 4, 8, 1));
            List<String> ids = available(host, true);
            int x = 0;
            for (String id : ids) {
                if (CLOCK.equals(id) || DATE.equals(id)) continue;
                if (x + 8 > COLS) break;
                out.put(item(id, x, 6, 8, 6));
                x += 8;
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static JSONObject item(String id, int x, int y, int w, int h) throws Exception {
        return new JSONObject().put("id", id).put("x", x).put("y", y).put("w", w).put("h", h);
    }

    /** Ids the designer may place: clock, date and every widget currently switched on. */
    static List<String> available(MainActivity host, boolean idsOnly) {
        List<String> ids = new ArrayList<>();
        ids.add(CLOCK); ids.add(DATE);
        HomeDashboard.buildDashboardView(host, null, 0, 0, 0f, new ArrayList<View>());
        ids.addAll(HomeDashboard.lastIds);
        return ids;
    }

    static JSONArray availableJson(MainActivity host) throws Exception {
        JSONArray arr = new JSONArray();
        arr.put(new JSONObject().put("id", CLOCK).put("name", "Clock"));
        arr.put(new JSONObject().put("id", DATE).put("name", "Date"));
        HomeDashboard.buildDashboardView(host, null, 0, 0, 0f, new ArrayList<View>());
        for (int i = 0; i < HomeDashboard.lastIds.size(); i++)
            arr.put(new JSONObject().put("id", HomeDashboard.lastIds.get(i)).put("name", HomeDashboard.lastNames.get(i)));
        return arr;
    }

    /** Validates a layout from the phone and saves it. Returns an error message, or null when saved. */
    static String save(Context c, JSONArray items) {
        if (items.length() > MAX_ITEMS) return "Too many widgets (max " + MAX_ITEMS + ")";
        JSONArray clean = new JSONArray();
        List<String> seen = new ArrayList<>();
        try {
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.getJSONObject(i);
                String id = o.getString("id");
                if (id.length() > 80 || seen.contains(id)) return "Bad widget id";
                int x = o.getInt("x"), y = o.getInt("y"), w = o.getInt("w"), h = o.getInt("h");
                if (w < 2 || h < 1 || x < 0 || y < 0 || x + w > COLS || y + h > ROWS) return "A widget is outside the grid";
                seen.add(id);
                clean.put(item(id, x, y, w, h));
            }
        } catch (Exception e) { return "Bad layout"; }
        prefs(c).edit().putString("layout", clean.toString()).apply();
        return null;
    }

    /**
     * Builds the canvas. The returned view fills the shelf area. {@code outCards} receives the widget
     * views so Home's focus handling can reach them.
     */
    static FrameLayout build(MainActivity host, int width, int height, List<View> outCards) {
        FrameLayout canvas = new FrameLayout(host);
        canvas.setClipChildren(false);
        canvas.setClipToPadding(false);
        float cw = width / (float) COLS, ch = height / (float) ROWS;

        List<View> cards = new ArrayList<>();
        HomeDashboard.buildDashboardView(host, null, 0, 0, 0f, cards);
        Map<String, View> byId = new HashMap<>();
        for (int i = 0; i < cards.size() && i < HomeDashboard.lastIds.size(); i++) byId.put(HomeDashboard.lastIds.get(i), cards.get(i));

        JSONArray items = layout(host);
        for (int i = 0; i < items.length(); i++) {
            try {
                JSONObject o = items.getJSONObject(i);
                String id = o.getString("id");
                int w = Math.round(o.getInt("w") * cw), h = Math.round(o.getInt("h") * ch);
                View v;
                if (CLOCK.equals(id)) v = text(host, "h:mm", h * 0.78f, Typeface.create("sans-serif-light", Typeface.NORMAL), Color.WHITE);
                else if (DATE.equals(id)) v = text(host, "EEEE d MMMM", h * 0.5f, Typeface.create("sans-serif", Typeface.NORMAL), 0xCCFFFFFF);
                else {
                    v = byId.get(id);
                    if (v == null) continue; // widget no longer switched on
                    if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
                    if (outCards != null) outCards.add(v);
                }
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.START);
                lp.leftMargin = Math.round(o.getInt("x") * cw);
                lp.topMargin = Math.round(o.getInt("y") * ch);
                canvas.addView(v, lp);
            } catch (Exception ignored) { }
        }
        return canvas;
    }

    private static View text(Context c, String format, float px, Typeface tf, int color) {
        TextClock t = new TextClock(c);
        t.setFormat12Hour(format);
        t.setFormat24Hour(format.replace("h:mm", "HH:mm"));
        t.setTypeface(tf);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        return t;
    }
}
