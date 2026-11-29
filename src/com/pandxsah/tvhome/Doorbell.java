package com.pandxsah.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Doorbell card (idea from Couch TV's doorbell card, MIT): watches the Home Assistant doorbell entity
 * chosen on the phone's Smart home page and, when it rings, shows a still of the door camera at the top
 * right over whatever is playing, new every two seconds, for 30 seconds. It never takes focus, so the
 * remote keeps working in the app underneath. Needs the TV Home accessibility service (overlay window).
 * Stills only: no live video, no sound.
 */
final class Doorbell {
    private Doorbell() { }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static Thread watch;
    private static LinearLayout card;
    private static ImageView picture;
    private static long hideAt;

    static synchronized void ensure(Context c) {
        final Context app = c.getApplicationContext();
        if (watch != null && watch.isAlive()) return;
        if (HomeAssistant.homePrefs(app).getString("doorbell", "").isEmpty()) return;
        watch = new Thread(() -> loop(app), "tvhome-doorbell");
        watch.setDaemon(true);
        watch.start();
    }

    private static void loop(Context c) {
        String last = null;
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        while (true) {
            String bell = HomeAssistant.homePrefs(c).getString("doorbell", "");
            if (bell.isEmpty() || !HomeAssistant.configured(c)) { synchronized (Doorbell.class) { watch = null; } return; }
            try {
                if (pm == null || pm.isInteractive()) {
                    String now = HomeAssistant.bellState(c, bell);
                    boolean rang = bell.startsWith("event.")
                            ? last != null && !now.equals(last) && !now.equals("unavailable") && !now.equals("unknown")
                            : "off".equals(last) && "on".equals(now);
                    last = now;
                    if (rang) ring(c);
                }
                if (System.currentTimeMillis() < hideAt) refresh(c);
                else if (card != null) UI.post(Doorbell::hide);
            } catch (Exception ignored) {
            }
            try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
        }
    }

    private static void ring(Context c) {
        hideAt = System.currentTimeMillis() + 30_000;
        UI.post(Doorbell::show);
        refresh(c);
    }

    private static void refresh(Context c) {
        String cam = HomeAssistant.homePrefs(c).getString("camera", "");
        if (cam.isEmpty()) return;
        try {
            byte[] jpeg = HomeAssistant.snapshot(c, cam);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            final Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            if (b != null) UI.post(() -> { if (picture != null) picture.setImageBitmap(b); });
        } catch (Exception ignored) {
        }
    }

    private static void show() {
        PowerService svc = PowerService.instance;
        if (svc == null || card != null) return;
        float d = svc.getResources().getDisplayMetrics().density;
        card = new LinearLayout(svc);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * d);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6161618);
        bg.setCornerRadius(18 * d);
        card.setBackground(bg);
        TextView t = new TextView(svc);
        t.setText("Someone's at the door");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(16);
        t.setPadding(0, 0, 0, pad / 2);
        card.addView(t);
        picture = new ImageView(svc);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(picture, new LinearLayout.LayoutParams((int) (400 * d), (int) (225 * d)));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = (int) (32 * d);
        lp.y = (int) (32 * d);
        try {
            ((WindowManager) svc.getSystemService(Context.WINDOW_SERVICE)).addView(card, lp);
        } catch (Exception e) {
            card = null;
            picture = null;
        }
    }

    static void hide() {
        PowerService svc = PowerService.instance;
        if (card != null && svc != null) {
            try { ((WindowManager) svc.getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(card); } catch (Exception ignored) { }
        }
        card = null;
        picture = null;
    }
}
