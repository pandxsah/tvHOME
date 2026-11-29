package dev.couchtv.ontv.extras;

/** A preview of the Cinematic screensaver (from the phone's Extras page). Any key returns. */
public final class CinematicActivity extends android.app.Activity {
    private CinematicPlayer player;

    @Override public void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN | android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        player = new CinematicPlayer(this);
        setContentView(player);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event.getAction() == android.view.KeyEvent.ACTION_UP) finish();
        return true;
    }

    @Override public void onPause() { super.onPause(); finish(); }

    @Override public void onDestroy() {
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
