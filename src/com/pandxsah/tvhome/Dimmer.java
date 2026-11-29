package com.pandxsah.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

import java.util.Calendar;

/**
 * Screen dimming for TVs without a backlight control: a black overlay over everything, drawn by the
 * accessibility service. Off, Low, Medium, High, or Auto (a little in the evening, more at night).
 */
final class Dimmer {
    static final int OFF = 0, LOW = 1, MEDIUM = 2, HIGH = 3, AUTO = 4;
    private static final float[] ALPHA = {0f, 0.20f, 0.40f, 0.60f};
    private static final long AUTO_TICK_MS = 5 * 60 * 1000L;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static View view;
    private static WindowManager wm;
    private static final Runnable TICK = () -> { if (Dimmer.pendingCtx != null) apply(Dimmer.pendingCtx); };
    private static Context pendingCtx;

    private Dimmer() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("dimmer", Context.MODE_PRIVATE);
    }

    static int level(Context c) {
        int l = prefs(c).getInt("level", OFF);
        return l < OFF || l > AUTO ? OFF : l;
    }

    static String label(int level) {
        switch (level) {
            case LOW: return "Low";
            case MEDIUM: return "Medium";
            case HIGH: return "High";
            case AUTO: return "Auto";
            default: return "Off";
        }
    }

    /** Auto: low from 8 pm, medium from 10 pm until 6 am, off in the daytime. */
    private static float autoAlpha() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 22 || h < 6) return ALPHA[MEDIUM];
        if (h >= 20) return ALPHA[LOW];
        return 0f;
    }

    /** Saves the level and applies it. Returns false when the accessibility service is not running. */
    static boolean setLevel(Context c, int level) {
        if (level < OFF || level > AUTO) return false;
        prefs(c).edit().putInt("level", level).apply();
        return apply(c);
    }

    /** Shows, updates or removes the overlay for the saved level. Safe to call from any thread. */
    static boolean apply(Context c) {
        final Context app = c.getApplicationContext();
        pendingCtx = app;
        final int lvl = level(app);
        final float alpha = lvl == AUTO ? autoAlpha() : ALPHA[lvl];
        UI.post(() -> show(alpha, lvl == AUTO));
        return alpha == 0f || PowerService.instance != null;
    }

    private static void show(float alpha, boolean auto) {
        UI.removeCallbacks(TICK);
        if (auto) UI.postDelayed(TICK, AUTO_TICK_MS);
        PowerService svc = PowerService.instance;
        if (alpha <= 0f) { remove(); return; }
        if (svc == null) return;
        try {
            if (view == null) {
                wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
                view = new View(svc);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                view.setBackgroundColor(((int) (alpha * 255) << 24));
                wm.addView(view, lp);
            } else {
                view.setBackgroundColor(((int) (alpha * 255) << 24));
            }
        } catch (Exception e) {
            view = null;
        }
    }

    private static void remove() {
        if (view != null && wm != null) {
            try { wm.removeViewImmediate(view); } catch (Exception ignored) { }
        }
        view = null;
    }

    /** Call when the accessibility service connects, so the dimming returns after a restart. */
    static void restore(Context c) {
        view = null;   // any old window died with the previous service instance
        apply(c);
    }
}
