package com.pandxsah.tvhome;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 2.5 button mapper: a virtual remote on the TV. Press any button on the real remote and the
 * settings for that button open (what 1, 2 or 3 presses do). The only way out is Back three times.
 */
public class ButtonMapActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private RemoteView remote;
    private TextView last, hint, mapped;
    private int backCount;
    private long lastBackMs;
    private boolean armed = true;
    private int lastCode;
    private long lastCodeMs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF0B0C10);
        root.setPadding((int) (48 * d), (int) (28 * d), (int) (48 * d), (int) (28 * d));
        remote = new RemoteView(this);
        root.addView(remote, new LinearLayout.LayoutParams((int) (230 * d), LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL);
        col.setPadding((int) (44 * d), 0, 0, 0);
        TextView title = text(I18n.s(this, "Button mapper", "Düğme eşleyici"), 34, 0xFFFFFFFF, true);
        TextView how = text(I18n.s(this, "Press any button on your remote to set it up.",
                "Ayarlamak için kumandanızdaki herhangi bir tuşa basın."), 20, 0xCCFFFFFF, false);
        how.setPadding(0, (int) (10 * d), 0, (int) (22 * d));
        last = text("", 22, 0xFF8FD3FF, true);
        mapped = text("", 16, 0x99FFFFFF, false);
        mapped.setPadding(0, (int) (22 * d), 0, 0);
        hint = text("", 17, 0xFFFFC857, false);
        hint.setPadding(0, (int) (26 * d), 0, 0);
        col.addView(title);
        col.addView(how);
        col.addView(last);
        col.addView(mapped);
        col.addView(hint);
        root.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        setContentView(root);
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        setHint();
        refreshMapped();

        // Buttons the TV hands to the accessibility service (Home, the app buttons) arrive here.
        ButtonMapper.screenOpen = true;
        ButtonMapper.screenArmed = true;
        ButtonMapper.screenListener = code -> runOnUiThread(() -> onButton(code));
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void setHint() {
        int left = 3 - backCount;
        hint.setText(backCount == 0
                ? I18n.s(this, "Press Back 3 times to exit.", "Çıkmak için Geri tuşuna 3 kez basın.")
                : I18n.s(this, "Press Back " + left + " more time" + (left == 1 ? "" : "s") + " to exit.",
                        "Çıkmak için Geri tuşuna " + left + " kez daha basın."));
    }

    private void refreshMapped() {
        List<Integer> keys = ButtonMapper.getMappedKeys(this);
        if (keys.isEmpty()) {
            mapped.setText(I18n.s(this, "No buttons set up yet.", "Henüz ayarlanmış tuş yok."));
            return;
        }
        StringBuilder sb = new StringBuilder(I18n.s(this, "Already set up:", "Ayarlananlar:"));
        for (int k : keys) sb.append("\n  ").append(ButtonMapper.keyLabel(this, k)).append("  ·  ").append(ButtonMapper.keySummaryLabel(this, k));
        mapped.setText(sb.toString());
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent ev) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (ev.getRepeatCount() == 0) {
                long now = SystemClock.uptimeMillis();
                if (now - lastBackMs > 2500L) backCount = 0;
                lastBackMs = now;
                backCount++;
                remote.light(keyCode);
                if (backCount >= 3) { finish(); return true; }
                setHint();
                handler.removeCallbacks(resetBack);
                handler.postDelayed(resetBack, 2600L);
            }
            return true;
        }
        if (ev.getRepeatCount() == 0) onButton(keyCode);
        return true;
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent ev) { return true; }

    @Override public void onBackPressed() { /* only three presses of Back leave (onKeyDown) */ }

    private final Runnable resetBack = () -> { backCount = 0; setHint(); };

    private void onButton(int code) {
        if (!armed) return;
        long now = SystemClock.uptimeMillis();
        if (code == lastCode && now - lastCodeMs < 350L) return;
        lastCode = code;
        lastCodeMs = now;
        remote.light(code);
        String name = ButtonMapper.keyLabel(this, code);
        if (!ButtonMapper.isCapturableKey(code)) {
            last.setText(name + "  (" + I18n.s(this, "keeps its normal job", "normal işlevini korur") + ")");
            return;
        }
        last.setText(name);
        armed = false;
        ButtonMapper.screenArmed = false;
        ButtonMapper.showConfigureKeyDialog(this, code, this::refreshMapped);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            armed = false;
            ButtonMapper.screenArmed = false;
        } else {
            // Wait a moment: chained dialogs hand focus back and forth.
            handler.postDelayed(() -> {
                if (hasWindowFocus() && !isFinishing()) {
                    armed = true;
                    ButtonMapper.screenArmed = true;
                    refreshMapped();
                }
            }, 700L);
        }
    }

    @Override protected void onDestroy() {
        ButtonMapper.screenOpen = false;
        ButtonMapper.screenArmed = false;
        ButtonMapper.screenListener = null;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** A simple drawn remote; the pressed button lights up for a moment. */
    static final class RemoteView extends View {
        private static final class Btn {
            final String label; final float x, y, w, h; final int[] keys; final boolean round;
            Btn(String label, float x, float y, float w, float h, boolean round, int... keys) {
                this.label = label; this.x = x; this.y = y; this.w = w; this.h = h; this.round = round; this.keys = keys;
            }
        }
        private final Btn[] btns = {
                new Btn("POWER", .22f, .06f, .16f, .05f, true, KeyEvent.KEYCODE_POWER),
                new Btn("MIC", .78f, .06f, .16f, .05f, true, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_SEARCH),
                new Btn("▲", .50f, .17f, .14f, .045f, true, KeyEvent.KEYCODE_DPAD_UP),
                new Btn("▼", .50f, .35f, .14f, .045f, true, KeyEvent.KEYCODE_DPAD_DOWN),
                new Btn("◀", .27f, .26f, .12f, .05f, true, KeyEvent.KEYCODE_DPAD_LEFT),
                new Btn("▶", .73f, .26f, .12f, .05f, true, KeyEvent.KEYCODE_DPAD_RIGHT),
                new Btn("OK", .50f, .26f, .20f, .07f, true, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER),
                new Btn("BACK", .24f, .46f, .20f, .05f, true, KeyEvent.KEYCODE_BACK),
                new Btn("HOME", .50f, .46f, .20f, .05f, true, KeyEvent.KEYCODE_HOME),
                new Btn("MENU", .76f, .46f, .20f, .05f, true, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_APP_SWITCH),
                new Btn("VOL +", .24f, .58f, .22f, .05f, false, KeyEvent.KEYCODE_VOLUME_UP),
                new Btn("VOL −", .24f, .68f, .22f, .05f, false, KeyEvent.KEYCODE_VOLUME_DOWN),
                new Btn("MUTE", .50f, .63f, .20f, .05f, false, KeyEvent.KEYCODE_VOLUME_MUTE),
                new Btn("CH +", .76f, .58f, .22f, .05f, false, KeyEvent.KEYCODE_CHANNEL_UP),
                new Btn("CH −", .76f, .68f, .22f, .05f, false, KeyEvent.KEYCODE_CHANNEL_DOWN),
                new Btn("APP & OTHER BUTTONS", .50f, .86f, .80f, .06f, false /* lit by any other key */),
        };
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int litIdx = -1;
        private final Runnable off = () -> { litIdx = -1; invalidate(); };

        RemoteView(Context c) { super(c); }

        void light(int code) {
            int idx = btns.length - 1;
            outer:
            for (int i = 0; i < btns.length - 1; i++) for (int k : btns[i].keys) if (k == code) { idx = i; break outer; }
            litIdx = idx;
            invalidate();
            removeCallbacks(off);
            postDelayed(off, 1400L);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF1A1C22);
            c.drawRoundRect(new RectF(0, 0, w, h), 34 * d, 34 * d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * d);
            p.setColor(0x33FFFFFF);
            c.drawRoundRect(new RectF(1, 1, w - 1, h - 1), 34 * d, 34 * d, p);
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < btns.length; i++) {
                Btn b = btns[i];
                float cx = b.x * w, cy = b.y * h, bw = b.w * w, bh = b.h * h;
                RectF r = new RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2);
                boolean lit = i == litIdx;
                p.setStyle(Paint.Style.FILL);
                p.setColor(lit ? 0xFFFFFFFF : 0xFF2A2D36);
                c.drawRoundRect(r, bh / 2, bh / 2, p);
                p.setColor(lit ? 0xFF111114 : 0xCCFFFFFF);
                p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setTextSize((b.label.length() > 4 ? 9 : 12) * d);
                c.drawText(b.label, cx, cy + p.getTextSize() * 0.35f, p);
            }
        }
    }
}
