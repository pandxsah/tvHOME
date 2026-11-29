package com.pandxsah.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.File;
import java.util.List;
import java.util.Locale;

/** Bounded local-only, muted slideshow shared by the Dream and launcher preview. */
final class CinematicPlayer extends FrameLayout {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService decoder = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final List<File> files;
    private final ImageView image;
    private final VideoView video;
    private final TextView caption;
    private int index, generation;
    private boolean stopped;
    private Bitmap bitmap;
    private final Runnable advance = this::next;

    CinematicPlayer(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);
        files = com.pandxsah.tvhome.present.Presenter.screensaverFiles(c);
        image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(image, new LayoutParams(-1, -1));
        video = new VideoView(c);
        LayoutParams vlp = new LayoutParams(-1, -1, Gravity.CENTER);
        addView(video, vlp);
        caption = new TextView(c);
        caption.setTextColor(Color.WHITE);
        caption.setTextSize(18);
        caption.setPadding(48, 24, 48, 32);
        addView(caption, new LayoutParams(-1, -2, Gravity.BOTTOM));
        video.setOnPreparedListener(mp -> {
            mp.setVolume(0, 0);
            mp.setLooping(false);
            video.start();
        });
        video.setOnCompletionListener(mp -> next());
        video.setOnErrorListener((mp, what, extra) -> {
            video.setVisibility(GONE);
            caption.setText("This video cannot play. Trying the next item…");
            handler.removeCallbacks(advance);
            handler.postDelayed(advance, 3000);
            return true;
        });
        next();
    }

    private void next() {
        if (stopped) return;
        handler.removeCallbacks(advance);
        video.stopPlayback();
        video.setVisibility(GONE);
        image.setImageDrawable(null);
        if (bitmap != null) { bitmap.recycle(); bitmap = null; }
        int ticket = ++generation;
        if (files.isEmpty()) {
            caption.setText("Add your photos and videos in Presentation. Press any key to return.");
            return;
        }
        File file = files.get(index++ % files.size());
        caption.setText("Press any key to return");
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (name.matches(".*\\.(mp4|m4v|webm|mkv|mov|3gp|3gpp|avi)$")) {
            // A decoder error or a stalled clip cannot trap the user indefinitely.
            video.setVisibility(VISIBLE);
            video.setVideoPath(file.getAbsolutePath());
            handler.postDelayed(advance, 180_000);
            return;
        }
        decoder.execute(() -> {
            Bitmap decoded = null;
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
                int maxWidth = 1920, maxHeight = 1080;
                android.app.ActivityManager am = cActivityManager();
                if (am != null && am.isLowRamDevice()) { maxWidth = 1280; maxHeight = 720; }
                opts.inSampleSize = 1;
                while (opts.outWidth / opts.inSampleSize > maxWidth || opts.outHeight / opts.inSampleSize > maxHeight)
                    opts.inSampleSize *= 2;
                opts.inJustDecodeBounds = false;
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            } catch (RuntimeException | OutOfMemoryError ignored) { }
            final Bitmap result = decoded;
            handler.post(() -> {
                if (stopped || ticket != generation) { if (result != null) result.recycle(); return; }
                bitmap = result;
                image.setImageBitmap(result);
                if (result == null) caption.setText("Photo unavailable. Trying the next item…");
                handler.postDelayed(advance, result == null ? 3000 : 15_000);
            });
        });
    }

    private android.app.ActivityManager cActivityManager() {
        return getContext().getSystemService(android.app.ActivityManager.class);
    }

    void release() {
        stopped = true;
        generation++;
        handler.removeCallbacksAndMessages(null);
        decoder.shutdownNow();
        video.stopPlayback();
        image.setImageDrawable(null);
        if (bitmap != null) { bitmap.recycle(); bitmap = null; }
    }
}
