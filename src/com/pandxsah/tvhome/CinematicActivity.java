package com.pandxsah.tvhome;

/** Launcher-only fallback and explicit preview. Never launches over another app. */
public final class CinematicActivity extends android.app.Activity {
    private CinematicPlayer player;
    @Override public void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(1024, 1024);
        player = new CinematicPlayer(this);
        setContentView(player);
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event.getAction() == android.view.KeyEvent.ACTION_UP) finish();
        return true;
    }
    @Override public boolean onTouchEvent(android.view.MotionEvent event) { finish(); return true; }
    @Override public void onPause() { super.onPause(); finish(); }
    @Override public void onDestroy() {
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
