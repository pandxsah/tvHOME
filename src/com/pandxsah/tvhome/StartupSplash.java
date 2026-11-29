package com.pandxsah.tvhome;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

/**
 * Startup animation that plays once when the launcher starts from scratch (after boot, or after
 * the system stopped it). Black screen, a thin ring that opens outwards, the word mark fading in
 * with a soft light sweeping across it, then the whole thing fades into Home.
 * Drawn with a few paints on a plain canvas: no blur and no bitmaps, so it stays smooth on a weak GPU.
 */
final class StartupSplash {
    private static final long DURATION_MS = 2600L, FADE_MS = 450L;
    private static boolean playedThisProcess;

    private StartupSplash() { }

    static boolean enabled(Context c) { return c.getSharedPreferences("startup_anim", 0).getBoolean("on", true); }
    static void setEnabled(Context c, boolean on) { c.getSharedPreferences("startup_anim", 0).edit().putBoolean("on", on).apply(); }

    /** Called by Home after its layout is set; plays only on a cold start and only when switched on. */
    static void maybePlay(Activity a, FrameLayout root) {
        if (playedThisProcess || !enabled(a)) return;
        playedThisProcess = true;
        final SplashView v = new SplashView(a);
        root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        v.setClickable(true); // swallow presses while it plays so nothing underneath is triggered
        v.start(() -> root.removeView(v));
    }

    /** Settings preview: plays the same animation in a full-screen dialog. */
    static void preview(Activity a) {
        final Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final SplashView v = new SplashView(a);
        d.setContentView(v);
        d.getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        d.show();
        v.start(d::dismiss);
    }

    private static final class SplashView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint word = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sweep = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float t; // 0..1 over the main animation

        SplashView(Context c) {
            super(c);
            setBackgroundColor(Color.BLACK);
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(0xFFCFE6F2);
            word.setColor(Color.WHITE);
            word.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            word.setTextAlign(Paint.Align.CENTER);
            word.setLetterSpacing(0.32f);
            tag.setColor(0x99FFFFFF);
            tag.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            tag.setTextAlign(Paint.Align.CENTER);
            tag.setLetterSpacing(0.5f);
        }

        void start(Runnable done) {
            ValueAnimator main = ValueAnimator.ofFloat(0f, 1f);
            main.setDuration(DURATION_MS);
            main.setInterpolator(new DecelerateInterpolator(1.2f));
            main.addUpdateListener(a -> { t = (float) a.getAnimatedValue(); invalidate(); });
            main.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    animate().alpha(0f).setDuration(FADE_MS).withEndAction(done).start();
                }
            });
            main.start();
        }

        private static float seg(float t, float a, float b) {
            return Math.max(0f, Math.min(1f, (t - a) / (b - a)));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
            float unit = Math.min(w, h);

            // Ring opens outwards and fades while the word mark arrives.
            float r = seg(t, 0f, 0.55f);
            ring.setStrokeWidth(unit * 0.004f);
            ring.setAlpha((int) (255 * (1f - seg(t, 0.35f, 0.7f)) * Math.min(1f, r * 4f)));
            c.drawCircle(cx, cy, unit * (0.04f + 0.42f * r), ring);

            // Word mark.
            float a = seg(t, 0.3f, 0.65f);
            word.setTextSize(unit * 0.085f);
            word.setAlpha((int) (255 * a));
            float rise = (1f - a) * unit * 0.02f;
            c.drawText("TV HOME", cx, cy + unit * 0.03f + rise, word);

            // Soft light sweep over the word mark.
            float s = seg(t, 0.55f, 0.95f);
            if (s > 0f && s < 1f) {
                float x = -unit * 0.3f + (w + unit * 0.6f) * s;
                sweep.setShader(new LinearGradient(x - unit * 0.18f, 0, x + unit * 0.18f, 0,
                        new int[]{0x00FFFFFF, 0x55CFE6F2, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(0, cy - unit * 0.09f, w, cy + unit * 0.09f, sweep);
            }

            // Small line under the word mark.
            float g = seg(t, 0.6f, 0.9f);
            tag.setTextSize(unit * 0.022f);
            tag.setAlpha((int) (200 * g));
            c.drawText("WELCOME", cx, cy + unit * 0.12f, tag);
        }
    }
}
