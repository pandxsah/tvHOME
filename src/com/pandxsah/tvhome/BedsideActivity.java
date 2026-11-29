package com.pandxsah.tvhome;

import android.app.Activity;
import android.app.AlarmManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Bedside clock: a very large time on black with the date, outside temperature, next alarm and
 * a countdown to the saved bedtime. Flat black and text only, so it is light on the TV's GPU and
 * easy on the eyes in a dark room. Any key closes it.
 */
public class BedsideActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView time, date, info;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.BLACK);
        time = new TextView(this);
        time.setTextColor(0xFFCCE8F0);
        time.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        time.setTextSize(150);
        time.setIncludeFontPadding(false);
        date = new TextView(this);
        date.setTextColor(0x99FFFFFF);
        date.setTextSize(26);
        info = new TextView(this);
        info.setTextColor(0x88FFFFFF);
        info.setTextSize(20);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, 32, 0, 0);
        root.addView(time);
        root.addView(date);
        root.addView(info);
        setContentView(root);
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        Weather.refresh(getApplicationContext(), false, null);
    }

    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(tick); }

    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        finish();
        return true;
    }

    private void update() {
        Date now = new Date();
        time.setText(new SimpleDateFormat("h:mm", Locale.getDefault()).format(now));
        date.setText(new SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now));
        StringBuilder sb = new StringBuilder();
        Weather.Data w = Weather.cached(this);
        if (w != null) sb.append(w.temp).append("°  ").append(w.place);
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            AlarmManager.AlarmClockInfo next = am == null ? null : am.getNextAlarmClock();
            if (next != null) {
                if (sb.length() > 0) sb.append("    ");
                sb.append("Alarm ").append(new SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(new Date(next.getTriggerTime())));
            }
        } catch (Exception ignored) { }
        if (sb.length() > 0) sb.append("    ");
        sb.append("Bedtime in ").append(ExtraWidgets.bedtimeText(this));
        info.setText(sb.toString());
    }
}
