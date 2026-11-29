package com.pandxsah.tvhome;

public final class CinematicDream extends android.service.dreams.DreamService {
    private CinematicPlayer player;
    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(false);
        player = new CinematicPlayer(this);
        setContentView(player);
    }
    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
        if (audio != null && audio.isMusicActive()) finish();
    }
    @Override public void onDetachedFromWindow() {
        if (player != null) { player.release(); player = null; }
        super.onDetachedFromWindow();
    }
}
