package dev.couchtv.ontv.extras;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Cinematic screensaver (from TV Home): a muted slideshow of this TV's own photos (the ones sent from
 * the phone for the home's scenes) and the photos and videos sent on the phone's Extras page.
 * Local files only; a stalled clip moves on after 3 minutes.
 */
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

    static File videoDir(Context c) {
        File d = new File(c.getFilesDir(), "screensaver");
        d.mkdirs();
        return d;
    }

    static List<File> files(Context c) {
        List<File> out = new ArrayList<>();
        for (File dir : new File[]{new File(c.getFilesDir(), "photos"), videoDir(c)}) {
            File[] fs = dir.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (f.isFile() && n.matches(".*\\.(jpg|jpeg|png|webp|mp4|m4v|webm|mkv|mov)$")) out.add(f);
            }
        }
        Collections.shuffle(out);
        return out;
    }

    CinematicPlayer(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);
        files = files(c);
        image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(image, new LayoutParams(-1, -1));
        video = new VideoView(c);
        addView(video, new LayoutParams(-1, -1, Gravity.CENTER));
        caption = new TextView(c);
        caption.setTextColor(0xCCFFFFFF);
        caption.setTextSize(16);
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
            caption.setText("This video can't play. Trying the next one…");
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
        final int ticket = ++generation;
        if (files.isEmpty()) {
            caption.setText("Send photos or videos from the phone (Extras page) for the screensaver.");
            return;
        }
        final File file = files.get(index++ % files.size());
        caption.setText("");
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (name.matches(".*\\.(mp4|m4v|webm|mkv|mov)$")) {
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
                opts.inSampleSize = 1;
                while (opts.outWidth / opts.inSampleSize > 1920 || opts.outHeight / opts.inSampleSize > 1080) opts.inSampleSize *= 2;
                opts.inJustDecodeBounds = false;
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            } catch (RuntimeException | OutOfMemoryError ignored) { }
            final Bitmap result = decoded;
            handler.post(() -> {
                if (stopped || ticket != generation) { if (result != null) result.recycle(); return; }
                bitmap = result;
                image.setImageBitmap(result);
                if (result != null) {
                    image.setScaleX(1f); image.setScaleY(1f);
                    image.animate().scaleX(1.06f).scaleY(1.06f).setDuration(15_000).start();   // slow Ken Burns drift
                }
                handler.postDelayed(advance, result == null ? 3000 : 15_000);
            });
        });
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
