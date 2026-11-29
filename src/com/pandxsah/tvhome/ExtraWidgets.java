package com.pandxsah.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Four small Home cards, switched on one by one from Settings:
 * photo frame (rotating pictures from a folder), bedtime countdown, rain outlook (from the cached
 * forecast, so no extra network use) and Home Assistant scene buttons.
 */
final class ExtraWidgets {
    static final String PHOTO = "photoframe", BEDTIME = "bedtime", RAIN = "rain", HASCENES = "hascenes";
    /** id, label, glyph */
    static final String[][] ALL = {
            {PHOTO, "Photo frame", "▦"}, {BEDTIME, "Bedtime", "☾"}, {RAIN, "Rain outlook", "☂"}, {HASCENES, "Home scenes", "⌂"}};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor();

    private ExtraWidgets() { }

    static SharedPreferences prefs(Context c) { return Profiles.scoped(c, "home_dashboard_prefs"); }
    static boolean enabled(Context c, String id) { return prefs(c).getBoolean("extra_" + id, false); }
    static void setEnabled(Context c, String id, boolean on) { prefs(c).edit().putBoolean("extra_" + id, on).apply(); }
    static boolean isExtra(String id) { for (String[] r : ALL) if (r[0].equals(id)) return true; return false; }
    static String label(String id) { for (String[] r : ALL) if (r[0].equals(id)) return r[1]; return id; }
    static String glyph(String id) { for (String[] r : ALL) if (r[0].equals(id)) return r[2]; return "•"; }
    private static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static View create(MainActivity host, String id) {
        switch (id) {
            case PHOTO: return photo(host);
            case BEDTIME: return bedtime(host);
            case RAIN: return rain(host);
            default: return scenes(host);
        }
    }

    private static LinearLayout card(Context c, String title) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xAA14202A); bg.setCornerRadius(dp(c, 14));
        card.setBackground(bg);
        card.setFocusable(true);
        TextView head = new TextView(c);
        head.setTextColor(0xCCFFFFFF); head.setTextSize(12); head.setText(title);
        card.addView(head);
        return card;
    }

    private static TextView text(Context c, String s, int sp, int color) {
        TextView t = new TextView(c);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        return t;
    }

    /** Re-runs {@code r} now and every {@code ms} while the card is on screen. */
    private static void every(View card, long ms, Runnable r) {
        Runnable tick = new Runnable() {
            @Override public void run() {
                r.run();
                if (card.isAttachedToWindow()) card.postDelayed(this, ms);
            }
        };
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { tick.run(); }
            public void onViewDetachedFromWindow(View v) { card.removeCallbacks(tick); }
        });
        r.run();
    }

    // ------------------------------------------------------------------ photo frame

    static String photoFolder(Context c) { return prefs(c).getString("photo_folder", "/sdcard/Pictures"); }

    private static List<File> photos(Context c) {
        List<File> out = new ArrayList<>();
        File[] kids = new File(photoFolder(c)).listFiles();
        if (kids == null) return out;
        for (File f : kids) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))) out.add(f);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    private static View photo(MainActivity host) {
        LinearLayout card = card(host, "PHOTOS  (OK to choose folder)");
        ImageView img = new ImageView(host);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackgroundColor(0x33FFFFFF);
        card.addView(img, new LinearLayout.LayoutParams(dp(host, 220), dp(host, 124)));
        TextView cap = text(host, "", 11, 0xCCFFFFFF);
        card.addView(cap);
        card.setOnClickListener(v -> {
            EditText in = new EditText(host);
            in.setSingleLine(true); in.setText(photoFolder(host));
            new android.app.AlertDialog.Builder(host, R.style.TvHomeDialog).setTitle("Photo folder")
                    .setMessage("Pictures from this folder rotate every minute.").setView(in)
                    .setPositiveButton("Save", (d, w) -> prefs(host).edit().putString("photo_folder", in.getText().toString().trim()).apply())
                    .setNegativeButton("Cancel", null).show();
        });
        every(card, 60_000L, () -> {
            final String dir = photoFolder(host);
            WORK.execute(() -> {
                List<File> all = photos(host);
                if (all.isEmpty()) { MAIN.post(() -> { img.setImageDrawable(null); cap.setText("No pictures found in " + dir); }); return; }
                File f = all.get((int) ((System.currentTimeMillis() / 60_000L) % all.size()));
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                    int s = 1;
                    while (o.outWidth / (s * 2) >= 600) s *= 2;
                    o = new BitmapFactory.Options();
                    o.inSampleSize = s;
                    final Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                    final String c = f.getParentFile().getName() + " · " + new SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(new Date(f.lastModified()));
                    MAIN.post(() -> { if (b != null) img.setImageBitmap(b); cap.setText(c); });
                } catch (Throwable ignored) { }
            });
        });
        return card;
    }

    // ------------------------------------------------------------------ bedtime

    static int bedtimeMinutes(Context c) { return prefs(c).getInt("bedtime_min", 22 * 60); }

    static String bedtimeText(Context c) {
        Calendar now = Calendar.getInstance();
        int cur = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int left = bedtimeMinutes(c) - cur;
        if (left < 0) left += 24 * 60;
        return (left / 60) + "h " + (left % 60) + "m";
    }

    private static View bedtime(MainActivity host) {
        LinearLayout card = card(host, "BEDTIME  (OK to change)");
        TextView big = text(host, "", 26, Color.WHITE);
        TextView sub = text(host, "", 11, 0xCCFFFFFF);
        card.addView(big); card.addView(sub);
        card.setOnClickListener(v -> {
            int m = bedtimeMinutes(host);
            new android.app.TimePickerDialog(host, (tp, h, min) ->
                    prefs(host).edit().putInt("bedtime_min", h * 60 + min).apply(), m / 60, m % 60, false).show();
        });
        every(card, 30_000L, () -> {
            int m = bedtimeMinutes(host);
            big.setText(bedtimeText(host));
            sub.setText("until bedtime at " + String.format(Locale.getDefault(), "%d:%02d", m / 60, m % 60));
        });
        return card;
    }

    // ------------------------------------------------------------------ rain outlook

    /** Text like "Rain from 3 PM" from the cached hourly forecast. */
    static String rainOutlook(Context c) {
        Weather.Data d = Weather.cached(c);
        if (d == null || d.hours.isEmpty()) return "Waiting for the forecast…";
        long now = System.currentTimeMillis();
        SimpleDateFormat f = new SimpleDateFormat("h a", Locale.getDefault());
        for (Weather.Hour h : d.hours) {
            if (h.time + 3600_000L < now) continue;
            boolean wet = (h.code >= 51 && h.code <= 67) || (h.code >= 80 && h.code <= 82) || h.code >= 95;
            if (wet) {
                long mins = (h.time - now) / 60_000L;
                return mins <= 0 ? "Raining now" : "Rain from " + f.format(new Date(h.time));
            }
        }
        return "No rain in the next " + d.hours.size() + " hours";
    }

    private static View rain(MainActivity host) {
        LinearLayout card = card(host, "RAIN OUTLOOK");
        TextView big = text(host, "", 16, Color.WHITE);
        TextView sub = text(host, "", 11, 0xCCFFFFFF);
        card.addView(big); card.addView(sub);
        every(card, 5 * 60_000L, () -> {
            big.setText(rainOutlook(host));
            Weather.Data d = Weather.cached(host);
            sub.setText(d == null ? "" : d.place + " · " + d.temp + "°");
            if (d == null || Weather.stale(host)) Weather.refresh(host.getApplicationContext(), false, null);
        });
        return card;
    }

    // ------------------------------------------------------------------ Home Assistant scenes

    private static View scenes(MainActivity host) {
        LinearLayout card = card(host, "HOME SCENES");
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);
        if (!HomeAssistant.configured(host)) {
            row.addView(text(host, "Add Home Assistant in Settings first.", 12, Color.WHITE));
            return card;
        }
        row.addView(text(host, "Loading scenes…", 12, Color.WHITE));
        every(card, 30 * 60_000L, () -> WORK.execute(() -> {
            try {
                List<HomeAssistant.Entity> all = HomeAssistant.list(host);
                final List<HomeAssistant.Entity> pick = new ArrayList<>();
                for (HomeAssistant.Entity e : all) if (e.domain.equals("scene") || e.domain.equals("script")) pick.add(e);
                MAIN.post(() -> {
                    row.removeAllViews();
                    if (pick.isEmpty()) { row.addView(text(host, "No scenes or scripts in Home Assistant.", 12, Color.WHITE)); return; }
                    for (int i = 0; i < Math.min(4, pick.size()); i++) {
                        final HomeAssistant.Entity e = pick.get(i);
                        TextView b = text(host, e.name, 12, Color.WHITE);
                        b.setGravity(Gravity.CENTER);
                        b.setFocusable(true); b.setClickable(true);
                        b.setPadding(dp(host, 12), dp(host, 10), dp(host, 12), dp(host, 10));
                        GradientDrawable g = new GradientDrawable();
                        g.setColor(0x33FFFFFF); g.setCornerRadius(dp(host, 10));
                        b.setBackground(g);
                        b.setOnFocusChangeListener((v, has) -> { v.setScaleX(has ? 1.08f : 1f); v.setScaleY(has ? 1.08f : 1f); });
                        b.setOnClickListener(v -> WORK.execute(() -> {
                            String msg;
                            try { HomeAssistant.trigger(host, e); msg = e.name + " done"; }
                            catch (Exception ex) { msg = "Failed: " + ex.getMessage(); }
                            final String m = msg;
                            MAIN.post(() -> android.widget.Toast.makeText(host, m, 0).show());
                        }));
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                        lp.rightMargin = dp(host, 8);
                        row.addView(b, lp);
                    }
                });
            } catch (Exception ex) {
                MAIN.post(() -> { row.removeAllViews(); row.addView(text(host, "Cannot reach Home Assistant", 12, Color.WHITE)); });
            }
        }));
        return card;
    }

    // ------------------------------------------------------------------ settings

    static void settings(Activity a) {
        final String[] labels = new String[ALL.length];
        final boolean[] on = new boolean[ALL.length];
        for (int i = 0; i < ALL.length; i++) { labels[i] = ALL[i][1]; on[i] = enabled(a, ALL[i][0]); }
        new android.app.AlertDialog.Builder(a, R.style.TvHomeDialog).setTitle("Home cards")
                .setMultiChoiceItems(labels, on, (d, w, checked) -> on[w] = checked)
                .setPositiveButton("Save", (d, w) -> {
                    for (int i = 0; i < ALL.length; i++) setEnabled(a, ALL[i][0], on[i]);
                    android.widget.Toast.makeText(a, "Saved. Reopen Home to see the cards.", 0).show();
                })
                .setNegativeButton("Cancel", null).show();
    }
}
