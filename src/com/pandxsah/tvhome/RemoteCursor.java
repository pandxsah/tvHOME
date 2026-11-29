package com.pandxsah.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** On-screen pointer for the phone trackpad. Taps and swipes are sent as accessibility gestures. UI thread only. */
final class RemoteCursor {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static WindowManager wm;
    private static View view;
    private static WindowManager.LayoutParams lp;
    private static float x = -1, y = -1;
    private static int size, screenW, screenH;
    private static final Runnable HIDE = RemoteCursor::hide;

    private RemoteCursor() { }

    private static boolean ensure() {
        PowerService svc = PowerService.instance;
        if (svc == null) return false;
        if (view != null) return true;
        try {
            wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = svc.getResources().getDisplayMetrics();
            screenW = dm.widthPixels; screenH = dm.heightPixels;
            size = Math.round(34 * dm.density);
            if (x < 0) { x = screenW / 2f; y = screenH / 2f; }
            final float d = dm.density;
            view = new View(svc) {
                final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
                { fill.setColor(0xF2FFFFFF); ring.setColor(0xCC111114); ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(2.5f * d); }
                @Override protected void onDraw(Canvas c) {
                    float r = Math.min(getWidth(), getHeight()) / 2f - 3 * d;
                    c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, fill);
                    c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, ring);
                }
            };
            lp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            place();
            wm.addView(view, lp);
            return true;
        } catch (Exception e) {
            view = null;
            return false;
        }
    }

    private static void place() {
        lp.x = Math.round(x - size / 2f);
        lp.y = Math.round(y - size / 2f);
    }

    private static void touch() {
        UI.removeCallbacks(HIDE);
        UI.postDelayed(HIDE, 8000);
    }

    static void hide() {
        UI.removeCallbacks(HIDE);
        if (view != null && wm != null) {
            try { wm.removeViewImmediate(view); } catch (Exception ignored) { }
        }
        view = null;
    }

    static float[] position() { return new float[]{Math.max(0, x), Math.max(0, y)}; }

    static String move(float dx, float dy) {
        if (!ensure()) return "Turn on the TV Home accessibility service for the trackpad";
        x = Math.max(0, Math.min(screenW - 1, x + dx));
        y = Math.max(0, Math.min(screenH - 1, y + dy));
        place();
        try { wm.updateViewLayout(view, lp); } catch (Exception e) { hide(); }
        touch();
        return null;
    }

    static String tap(boolean longPress) {
        if (!ensure()) return "Turn on the TV Home accessibility service for the trackpad";
        touch();
        if (PowerService.clickAt(x, y, longPress)) return null;
        return PowerService.gesture(x, y, 0, 0, longPress ? 700 : 60);
    }

    /** Finger moves (dx,dy) on the pad: swipe the content the same way. */
    static String scroll(float dx, float dy) {
        if (!ensure()) return "Turn on the TV Home accessibility service for the trackpad";
        touch();
        float sx = Math.max(10, Math.min(screenW - 10, x)), sy = Math.max(10, Math.min(screenH - 10, y));
        float ex = Math.max(-screenW / 2f, Math.min(screenW / 2f, dx)), ey = Math.max(-screenH / 2f, Math.min(screenH / 2f, dy));
        return PowerService.gesture(sx, sy, ex, ey, 260);
    }
}
