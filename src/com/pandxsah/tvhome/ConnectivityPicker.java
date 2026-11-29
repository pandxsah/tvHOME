package com.pandxsah.tvhome;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inline Wi-Fi / Bluetooth lists for the Control Center, so a tap on the capsule shows the
 * networks or devices instead of jumping to system settings.
 *
 * Limits on Android TV 11 (documented in docs/control-center.md):
 *  - Wi-Fi: scan results need location permission (granted through local ADB if available).
 *    Joining an OPEN network and toggling Wi-Fi use the local ADB shell; secured networks open
 *    the system Wi-Fi screen because the password must be typed there.
 *  - Bluetooth: bonded devices are listed; connect/disconnect uses hidden APIs and is
 *    experimental. If it fails the system Bluetooth screen opens.
 */
final class ConnectivityPicker {
    private static WindowManager wm;
    private static FrameLayout root;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private ConnectivityPicker() {}

    static void dismiss() {
        if (root != null && wm != null) {
            try { wm.removeViewImmediate(root); } catch (Exception ignored) {}
        }
        root = null;
        wm = null;
    }

    // ------------------------------------------------------------------ Wi-Fi

    static void showWifi(final Context c) {
        final Context app = c.getApplicationContext();
        Panel p = open(c, "Wi-Fi");
        if (p == null) { ControlPanelOverlay.openWifiSettings(c); return; }
        final WifiManager wifi = app.getSystemService(WifiManager.class);
        if (wifi == null) { dismiss(); ControlPanelOverlay.openWifiSettings(c); return; }

        final boolean on = wifi.isWifiEnabled();
        p.add(p.row("wifi", on ? I18n.s(c, "Wi-Fi is on", "Wi-Fi açık") : I18n.s(c, "Wi-Fi is off", "Wi-Fi kapalı"),
                I18n.s(c, "Select to turn " + (on ? "off" : "on"), (on ? "Kapatmak" : "Açmak") + " için seçin"),
                () -> {
                    final String cmd = "svc wifi " + (on ? "disable" : "enable");
                    runAdb(app, cmd, ok -> {
                        if (ok) { dismiss(); showWifi(c); }
                        else { dismiss(); ControlPanelOverlay.openWifiSettings(c); }
                    });
                }));
        if (!on) { p.finish(c, () -> ControlPanelOverlay.openWifiSettings(c)); return; }

        final String current = stripQuotes(safeSsid(wifi));
        if (current != null) {
            p.add(p.row("wifi", current, I18n.s(c, "Connected", "Bağlı"), () -> {}));
        }

        boolean hasLoc = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        if (!hasLoc) {
            p.add(p.row("shield", I18n.s(c, "Allow network list", "Ağ listesine izin ver"),
                    I18n.s(c, "Needs location permission (granted through ADB)", "Konum izni gerekir (ADB ile verilir)"),
                    () -> runAdb(app, "pm grant " + app.getPackageName() + " android.permission.ACCESS_FINE_LOCATION",
                            ok -> { dismiss(); if (ok) showWifi(c); else ControlPanelOverlay.openWifiSettings(c); })));
        } else {
            try { wifi.startScan(); } catch (Exception ignored) {}
            List<ScanResult> res = null;
            try { res = wifi.getScanResults(); } catch (Exception ignored) {}
            Map<String, ScanResult> best = new LinkedHashMap<>();
            if (res != null) {
                for (ScanResult r : res) {
                    if (r.SSID == null || r.SSID.isEmpty()) continue;
                    ScanResult old = best.get(r.SSID);
                    if (old == null || r.level > old.level) best.put(r.SSID, r);
                }
            }
            List<ScanResult> sorted = new ArrayList<>(best.values());
            sorted.sort((a, b) -> b.level - a.level);
            for (ScanResult r : sorted) {
                if (r.SSID.equals(current)) continue;
                final boolean secured = r.capabilities != null
                        && (r.capabilities.contains("WPA") || r.capabilities.contains("WEP") || r.capabilities.contains("SAE"));
                final String ssid = r.SSID;
                String sub = secured ? I18n.s(c, "Secured · opens Wi-Fi settings", "Korumalı · Wi-Fi ayarları açılır")
                        : I18n.s(c, "Open network", "Açık ağ");
                p.add(p.row(secured ? "shield" : "wifi", ssid, sub, () -> {
                    if (secured) {
                        dismiss();
                        ControlPanelOverlay.openWifiSettings(c);
                    } else {
                        runAdb(app, "cmd wifi connect-network '" + ssid.replace("'", "") + "' open",
                                ok -> { dismiss(); if (!ok) ControlPanelOverlay.openWifiSettings(c); });
                    }
                }));
            }
            if (sorted.isEmpty()) {
                p.add(p.row("refresh", I18n.s(c, "No networks found yet", "Henüz ağ bulunamadı"),
                        I18n.s(c, "Select to scan again", "Tekrar taramak için seçin"),
                        () -> { dismiss(); showWifi(c); }));
            }
        }
        p.finish(c, () -> ControlPanelOverlay.openWifiSettings(c));
    }

    // ---------------------------------------------------------- Home Assistant

    static void showHomeAssistant(final Context c) {
        final Context app = c.getApplicationContext();
        Panel p = open(c, "Home Assistant");
        if (p == null) return;
        p.add(p.row("refresh", "Loading\u2026", "", () -> {}));
        p.rows.get(0).requestFocus();
        new Thread(() -> {
            List<HomeAssistant.Entity> items = null;
            String err = null;
            try { items = HomeAssistant.list(app); } catch (Throwable t) { err = String.valueOf(t.getMessage()); }
            final List<HomeAssistant.Entity> fi = items;
            final String fe = err;
            UI.post(() -> {
                if (root == null) return;
                dismiss();
                Panel q = open(c, "Home Assistant");
                if (q == null) return;
                if (fi == null) q.add(q.row("info", "Could not reach Home Assistant", fe == null ? "" : fe, () -> { dismiss(); showHomeAssistant(c); }));
                else if (fi.isEmpty()) q.add(q.row("info", "No scripts, scenes, lights or switches found", "", () -> dismiss()));
                else for (HomeAssistant.Entity e : fi) {
                    q.add(q.row(e.domain.equals("light") ? "bolt" : "house", e.name,
                            e.domain.equals("script") || e.domain.equals("scene") ? "Run" : "Toggle", () -> {
                                new Thread(() -> {
                                    String m;
                                    try { HomeAssistant.trigger(app, e); m = e.name; } catch (Throwable t) { m = "Failed: " + t.getMessage(); }
                                    final String msg = m;
                                    UI.post(() -> android.widget.Toast.makeText(app, msg, 0).show());
                                }, "tvhome-ha").start();
                            }));
                }
                q.finish(c, () -> { });
            });
        }, "tvhome-ha-list").start();
    }

    // -------------------------------------------------------------- Bluetooth

    static void showBluetooth(final Context c) {
        final Context app = c.getApplicationContext();
        Panel p = open(c, "Bluetooth");
        if (p == null) { ControlPanelOverlay.openBluetoothSettings(c); return; }
        final BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        if (ba == null) { dismiss(); ControlPanelOverlay.openBluetoothSettings(c); return; }

        final boolean on = ba.isEnabled();
        p.add(p.row("bluetooth", on ? I18n.s(c, "Bluetooth is on", "Bluetooth açık") : I18n.s(c, "Bluetooth is off", "Bluetooth kapalı"),
                I18n.s(c, "Select to turn " + (on ? "off" : "on"), (on ? "Kapatmak" : "Açmak") + " için seçin"),
                () -> runAdb(app, "svc bluetooth " + (on ? "disable" : "enable"), ok -> {
                    dismiss();
                    if (ok) UI.postDelayed(() -> showBluetooth(c), 1200);
                    else ControlPanelOverlay.openBluetoothSettings(c);
                })));
        if (on) {
            Set<BluetoothDevice> bonded = null;
            try { bonded = ba.getBondedDevices(); } catch (SecurityException ignored) {}
            if (bonded != null) {
                for (final BluetoothDevice d : bonded) {
                    final boolean connected = isConnected(d);
                    String name = null;
                    try { name = d.getName(); } catch (SecurityException ignored) {}
                    if (name == null || name.isEmpty()) name = d.getAddress();
                    String sub = connected ? I18n.s(c, "Connected · select to disconnect", "Bağlı · bağlantıyı kesmek için seçin")
                            : I18n.s(c, "Paired · select to connect", "Eşleşmiş · bağlanmak için seçin");
                    p.add(p.row("bluetooth", name, sub, () -> {
                        boolean ok = invoke(d, connected ? "disconnect" : "connect");
                        dismiss();
                        if (ok) UI.postDelayed(() -> showBluetooth(c), 1500);
                        else ControlPanelOverlay.openBluetoothSettings(c);
                    }));
                }
            }
        }
        p.add(p.row("more", I18n.s(c, "Pair new device", "Yeni cihaz eşle"), I18n.s(c, "Opens the system pairing screen", "Sistem eşleştirme ekranını açar"),
                () -> { dismiss(); ControlPanelOverlay.openBluetoothSettings(c); }));
        p.finish(c, () -> ControlPanelOverlay.openBluetoothSettings(c));
    }

    private static boolean isConnected(BluetoothDevice d) {
        try {
            Object r = BluetoothDevice.class.getMethod("isConnected").invoke(d);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean invoke(BluetoothDevice d, String method) {
        try {
            BluetoothDevice.class.getMethod(method).invoke(d);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- helpers

    private interface OkCallback { void done(boolean ok); }

    private static void runAdb(final Context app, final String cmd, final OkCallback cb) {
        new Thread(() -> {
            boolean ok;
            try {
                String out = LocalAdb.execShellOutput(app, cmd);
                ok = out == null || !out.toLowerCase().contains("error");
            } catch (Throwable t) {
                ok = false;
            }
            final boolean r = ok;
            UI.post(() -> cb.done(r));
        }, "tvhome-conn-adb").start();
    }

    private static String safeSsid(WifiManager w) {
        try { return w.getConnectionInfo().getSSID(); } catch (Exception e) { return null; }
    }

    private static String stripQuotes(String s) {
        if (s == null || s.contains("unknown ssid")) return null;
        return s.replace("\"", "");
    }

    /** Overlay card with a scrollable list of rows and a final "Open system settings" row. */
    private static final class Panel {
        final Context svc;
        final float u;
        final LinearLayout list;
        final List<View> rows = new ArrayList<>();

        Panel(Context svc, float u, LinearLayout list) { this.svc = svc; this.u = u; this.list = list; }

        View row(String glyph, String title, String sub, Runnable click) {
            return ControlPanelOverlay.makeOverlayGearOptionRow(svc, u, glyph, title, sub, click);
        }

        void add(View v) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = ControlPanelOverlay.dp(u, 2);
            list.addView(v, lp);
            rows.add(v);
        }

        void finish(Context c, Runnable openSettings) {
            add(row("sliders", I18n.s(c, "Open system settings", "Sistem ayarlarını aç"), "",
                    () -> { dismiss(); openSettings.run(); }));
            for (int i = 0; i < rows.size(); i++) {
                final int idx = i;
                rows.get(i).setOnKeyListener((v, kc, ev) -> {
                    if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (kc == KeyEvent.KEYCODE_DPAD_UP) { rows.get((idx - 1 + rows.size()) % rows.size()).requestFocus(); return true; }
                    if (kc == KeyEvent.KEYCODE_DPAD_DOWN) { rows.get((idx + 1) % rows.size()).requestFocus(); return true; }
                    return false;
                });
            }
            rows.get(0).requestFocus();
        }
    }

    private static Panel open(Context c, String title) {
        dismiss();
        final Context svc = PowerService.instance != null ? PowerService.instance : c;
        final WindowManager w = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
        if (w == null || PowerService.instance == null) return null;
        final float u = Ui.unit(svc);

        FrameLayout backdrop = new FrameLayout(svc) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent ev) {
                int kc = ev.getKeyCode();
                if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE) {
                    if (ev.getAction() == KeyEvent.ACTION_UP) dismiss();
                    return true;
                }
                return super.dispatchKeyEvent(ev);
            }
        };
        backdrop.setBackgroundColor(0x66000000);
        backdrop.setClickable(true);
        backdrop.setOnClickListener(v -> dismiss());

        LinearLayout card = new LinearLayout(svc);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = ControlPanelOverlay.dp(u, 8);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xED242028, 0xE61A171E});
        bg.setCornerRadius(ControlPanelOverlay.dp(u, 18));
        bg.setStroke(Math.max(1, ControlPanelOverlay.dp(u, 1)), 0x38FFFFFF);
        card.setBackground(bg);

        TextView t = new TextView(svc);
        Ui.textSize(t, 15f);
        t.setTypeface(Ui.font(svc, "semibold"));
        t.setTextColor(Color.WHITE);
        t.setText(title);
        t.setPadding(ControlPanelOverlay.dp(u, 8), ControlPanelOverlay.dp(u, 4), 0, ControlPanelOverlay.dp(u, 6));
        card.addView(t);

        ScrollView sv = new ScrollView(svc);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(svc);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int maxH = (int) (svc.getResources().getDisplayMetrics().heightPixels * 0.78f);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ControlPanelOverlay.dp(u, 360), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        backdrop.addView(card, clp);
        sv.setMinimumHeight(0);
        card.setMinimumHeight(0);

        WindowManager.LayoutParams wlp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        try { w.addView(backdrop, wlp); } catch (Exception e) { return null; }
        wm = w;
        root = backdrop;
        // keep long lists inside the screen
        sv.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            ViewGroup.LayoutParams lp = sv.getLayoutParams();
            if (list.getHeight() > maxH && lp.height != maxH) { lp.height = maxH; sv.setLayoutParams(lp); }
        });
        return new Panel(svc, u, list);
    }
}
