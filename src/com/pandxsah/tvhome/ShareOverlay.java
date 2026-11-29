package com.pandxsah.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.File;

/**
 * Full-screen viewer for media sent from the phone (photo, video file or video link).
 * Shown as an accessibility overlay so it works over any app. Back closes it.
 */
final class ShareOverlay {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static WindowManager wm;
    private static FrameLayout root;
    private static VideoView video;

    private ShareOverlay() { }

    static boolean isShowing() { return root != null; }

    static void toggle() { if (video != null) { if (video.isPlaying()) video.pause(); else video.start(); } }

    static void seek(int deltaMs) { if (video != null) video.seekTo(Math.max(0, video.getCurrentPosition() + deltaMs)); }

    static void dismiss() {
        if (video != null) { try { video.stopPlayback(); } catch (Exception ignored) { } video = null; }
        if (root != null && wm != null) { try { wm.removeViewImmediate(root); } catch (Exception ignored) { } }
        root = null;
    }

    /** Exactly one of file or url is set. Returns an error message or null. */
    static String show(final File file, final String url) {
        final PowerService svc = PowerService.instance;
        if (svc == null) return "Turn on the TV Home accessibility service to show media over other apps";
        dismiss();
        try {
            wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
            final TextView hint = new TextView(svc);
            final FrameLayout box = new FrameLayout(svc) {
                @Override public boolean dispatchKeyEvent(KeyEvent ev) {
                    int kc = ev.getKeyCode();
                    if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE) {
                        if (ev.getAction() == KeyEvent.ACTION_UP) dismiss();
                        return true;
                    }
                    if (ev.getAction() == KeyEvent.ACTION_DOWN && video != null) {
                        if (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER
                                || kc == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                            if (video.isPlaying()) video.pause(); else video.start();
                            return true;
                        }
                        if (kc == KeyEvent.KEYCODE_DPAD_RIGHT) { video.seekTo(video.getCurrentPosition() + 10_000); return true; }
                        if (kc == KeyEvent.KEYCODE_DPAD_LEFT) { video.seekTo(Math.max(0, video.getCurrentPosition() - 10_000)); return true; }
                    }
                    return super.dispatchKeyEvent(ev);
                }
            };
            box.setBackgroundColor(Color.BLACK);
            box.setFocusable(true);

            hint.setTextColor(Color.WHITE);
            hint.setTextSize(16);
            hint.setPadding(40, 20, 40, 28);
            hint.setGravity(Gravity.CENTER);
            hint.setText(url != null ? "Loading…" : "Back to close");

            boolean isVideo = url != null || file.getName().toLowerCase().matches(".*\\.(mp4|m4v|webm|mkv|mov|3gp|3gpp)$");
            if (isVideo) {
                VideoView v = new VideoView(svc);
                video = v;
                v.setOnPreparedListener(mp -> { hint.setText("OK pause · ← → seek · Back close"); v.start(); UI.postDelayed(() -> hint.setText(""), 3500); });
                v.setOnCompletionListener(mp -> hint.setText("Finished. Back to close"));
                v.setOnErrorListener((mp, what, extra) -> { hint.setText("This video cannot play on the TV. Back to close"); return true; });
                if (url != null) v.setVideoURI(Uri.parse(url)); else v.setVideoPath(file.getAbsolutePath());
                box.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            } else {
                final ImageView iv = new ImageView(svc);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                new Thread(() -> {
                    Bitmap bmp = null;
                    try {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(file.getAbsolutePath(), o);
                        int s = 1;
                        while (o.outWidth / s > 2560 || o.outHeight / s > 1440) s *= 2;
                        o.inJustDecodeBounds = false; o.inSampleSize = s;
                        bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), o);
                    } catch (RuntimeException | OutOfMemoryError ignored) { }
                    final Bitmap b = bmp;
                    UI.post(() -> {
                        if (root != box) { if (b != null) b.recycle(); return; }
                        if (b == null) hint.setText("This photo cannot be shown. Back to close");
                        else { iv.setImageBitmap(b); UI.postDelayed(() -> hint.setText(""), 3500); }
                    });
                }, "tvhome-share-decode").start();
            }
            box.addView(hint, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.OPAQUE);
            root = box;
            wm.addView(box, lp);
            box.requestFocus();
            return null;
        } catch (Exception e) {
            root = null;
            return "Could not show media on the TV";
        }
    }
}
