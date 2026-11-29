package com.pandxsah.tvhome;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

/**
 * The Loop look's video (Couch TV's code-drawn ambient loops, MIT): one muted, seamless 10 s loop
 * from assets played behind the scene view, which then leaves its picture out so the video shows
 * through the glass clock. One player for the whole app; nothing runs while no loop scene is up.
 */
final class LoopVideo implements TextureView.SurfaceTextureListener {
    private static LoopVideo instance;
    private static int generation;

    private final TextureView view;
    private Surface surface;
    private MediaPlayer player;
    private String wanted;
    private String playing;
    private boolean rendering;

    private LoopVideo(Context c) {
        view = new TextureView(c);
        view.setOpaque(false);
        view.setSurfaceTextureListener(this);
        view.setVisibility(View.INVISIBLE);
    }

    /** The view to put under the scene view. */
    static View create(Context c) {
        if (instance != null) instance.release();
        instance = new LoopVideo(c);
        return instance.view;
    }

    /** Changes whenever the video starts or stops showing, so the scene redraws its cached frame. */
    static int generation() { return generation; }

    static boolean isShowing(String asset) {
        return instance != null && asset != null && asset.equals(instance.playing) && instance.rendering;
    }

    /** Plays {@code asset} (null stops). Call on the UI thread. */
    static void sync(String asset) {
        if (instance == null) return;
        instance.wanted = asset;
        instance.apply();
    }

    private void apply() {
        if (wanted == null) {
            stopPlayer();
            return;
        }
        if (wanted.equals(playing) && player != null) return;
        if (surface == null) { view.setVisibility(View.VISIBLE); return; } // starts once the surface exists
        stopPlayer();
        try {
            MediaPlayer mp = new MediaPlayer();
            AssetFileDescriptor fd = view.getContext().getAssets().openFd(wanted);
            mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            fd.close();
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            final String asset = wanted;
            mp.setOnInfoListener((m, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && asset.equals(playing)) {
                    rendering = true;
                    generation++;
                    Scenes.invalidateAllSceneViews();
                }
                return false;
            });
            mp.setOnErrorListener((m, what, extra) -> { stopPlayer(); return true; });
            mp.setOnPreparedListener(MediaPlayer::start);
            playing = wanted;
            player = mp;
            view.setVisibility(View.VISIBLE);
            mp.prepareAsync();
        } catch (Exception e) {
            stopPlayer();
        }
    }

    private void stopPlayer() {
        boolean was = rendering;
        rendering = false;
        playing = null;
        if (player != null) {
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        view.setVisibility(wanted == null ? View.INVISIBLE : View.VISIBLE);
        if (was) {
            generation++;
            Scenes.invalidateAllSceneViews();
        }
    }

    private void release() {
        wanted = null;
        stopPlayer();
        if (surface != null) { surface.release(); surface = null; }
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        surface = new Surface(st);
        apply();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        stopPlayer();
        if (surface != null) { surface.release(); surface = null; }
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
}
