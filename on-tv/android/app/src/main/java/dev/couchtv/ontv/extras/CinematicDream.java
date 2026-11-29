package dev.couchtv.ontv.extras;

/** The Cinematic screensaver as an Android screensaver (Settings, Screen saver, Couch TV Cinematic). */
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
        android.media.AudioManager audio = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio != null && audio.isMusicActive()) finish();
    }

    @Override public void onDetachedFromWindow() {
        if (player != null) { player.release(); player = null; }
        super.onDetachedFromWindow();
    }
}
