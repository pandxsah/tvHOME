package com.pandxsah.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Home editor: a full-screen, D-pad-only layout editor with explicit Save / Cancel.
 *
 * Nothing is written until Save. It edits copies of the dock order, the "More apps" list and the
 * widget row of the CURRENT profile (those live in per-profile preferences), then asks the home
 * screen to reload. Cancel (or Back, then "Discard") leaves every stored value untouched.
 *
 * Controls: arrows move the cursor; OK picks an item up (arrows move it, OK drops, Back undoes);
 * hold OK opens options (move to More apps, hide, remove widget). Nothing here uses touch.
 */
final class HomeEditor {
    private static final int SEC_WIDGETS = 0, SEC_DOCK = 1, SEC_MORE = 2, SEC_ACTIONS = 3;

    /** A widget tile: id is "weather", "media" or "app:<pkg>". */
    private static final class Widget {
        String id, label, glyph, pkg;
    }

    private final MainActivity host;
    private final FrameLayout layer;
    private final LinearLayout content;
    private final ScrollView scroll;
    private final TextView hint;

    private final List<Widget> widgets = new ArrayList<>();
    private final List<MainActivity.AppEntry> dock = new ArrayList<>();
    private final List<MainActivity.AppEntry> more = new ArrayList<>();
    private final List<MainActivity.AppEntry> hiddenNow = new ArrayList<>();
    private final List<Widget> removedWidgets = new ArrayList<>();
    private final List<MainActivity.AppEntry> settingsEntries = new ArrayList<>();
    private final String originalSignature;

    private int sec = SEC_DOCK;
    private int idx = 0;
    private boolean grabbed;
    private String grabBackup;           // signature of the list before the pick-up, for undo
    private List<View> tiles = new ArrayList<>();   // tiles of the current render, by section/index
    private final List<List<View>> tilesBySec = new ArrayList<>();

    // options menu
    private LinearLayout menuPanel;
    private final List<String> menuLabels = new ArrayList<>();
    private final List<Runnable> menuActions = new ArrayList<>();
    private int menuIdx;

    private boolean okDown, okLongFired;
    private int cols = 8;

    HomeEditor(MainActivity host) {
        this.host = host;
        layer = new FrameLayout(host);
        layer.setBackgroundColor(0xF2101014);
        layer.setClickable(true);

        // model: copy the live lists, never the live objects' order
        for (MainActivity.AppEntry e : host.apps) {
            if (MainActivity.SETTINGS_KEY.equals(e.key) || MainActivity.TV_SETTINGS.equals(e.pkg)) settingsEntries.add(e);
            else dock.add(e);
        }
        for (MainActivity.AppEntry e : host.otherApps) {
            if (MainActivity.SETTINGS_KEY.equals(e.key) || MainActivity.TV_SETTINGS.equals(e.pkg)) continue;
            more.add(e);
        }
        for (String id : HomeDashboard.orderedWidgetIds(host)) widgets.add(widgetFor(id));
        originalSignature = signature();

        int w = host.getResources().getDisplayMetrics().widthPixels;
        cols = Math.max(4, Math.min(10, (w - dp(96)) / dp(108)));

        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(48), dp(28), dp(48), dp(20));

        TextView title = text(I18n.s(host, "Edit home screen", "Ana ekranı düzenle"), 26, 0xFFFFFFFF, true);
        column.addView(title);
        TextView sub = text(I18n.s(host, "Profile: ", "Profil: ") + I18n.profileName(host, Profiles.current(host).name),
                13, 0x99FFFFFF, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        column.addView(sub, slp);

        scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sclp.topMargin = dp(14);
        column.addView(scroll, sclp);

        hint = text("", 13, 0xB3FFFFFF, false);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        column.addView(hint, hlp);

        layer.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        normalizeCursor();
    }

    void show() {
        host.root.addView(layer, host.match());
        render();
    }

    private void close() {
        host.root.removeView(layer);
        host.homeEditor = null;
    }

    // ------------------------------------------------------------------ model

    private Widget widgetFor(String id) {
        Widget w = new Widget();
        w.id = id;
        if ("weather".equals(id)) {
            w.label = I18n.t(host, "weather");
            w.glyph = "☀";
        } else if ("sports".equals(id)) {
            w.label = "Sports";
            w.glyph = "★";
        } else if ("trending".equals(id)) {
            w.label = "Trending";
            w.glyph = "▶";
        } else if ("mediaserver".equals(id)) {
            w.label = "Media server";
            w.glyph = "▣";
        } else if (ExtraWidgets.isExtra(id)) {
            w.label = ExtraWidgets.label(id);
            w.glyph = ExtraWidgets.glyph(id);
        } else if ("media".equals(id)) {
            w.label = I18n.s(host, "Now playing", "Şimdi çalıyor");
            w.glyph = "♪";
        } else {
            w.pkg = id.substring("app:".length());
            w.label = w.pkg;
            for (String[] cw : HomeDashboard.customWidgets(host)) if (cw[0].equals(w.pkg)) w.label = cw[1];
            w.glyph = "";
        }
        return w;
    }

    private String signature() {
        StringBuilder sb = new StringBuilder();
        for (Widget w : widgets) sb.append(w.id).append(',');
        sb.append('|');
        for (MainActivity.AppEntry e : dock) sb.append(e.key).append(',');
        sb.append('|');
        for (MainActivity.AppEntry e : more) sb.append(e.key).append(',');
        sb.append('|').append(hiddenNow.size()).append('|').append(removedWidgets.size());
        return sb.toString();
    }

    private boolean dirty() {
        return !signature().equals(originalSignature);
    }

    private int size(int s) {
        switch (s) {
            case SEC_WIDGETS: return widgets.size();
            case SEC_DOCK: return dock.size();
            case SEC_MORE: return more.size();
            default: return 2;
        }
    }

    private void normalizeCursor() {
        if (size(sec) == 0) {
            int[] order = {SEC_DOCK, SEC_WIDGETS, SEC_MORE, SEC_ACTIONS};
            for (int s : order) {
                if (size(s) > 0) {
                    sec = s;
                    idx = 0;
                    break;
                }
            }
        }
        idx = Math.max(0, Math.min(idx, size(sec) - 1));
    }

    // ------------------------------------------------------------------ rendering

    private void render() {
        content.removeAllViews();
        tilesBySec.clear();
        for (int i = 0; i < 4; i++) tilesBySec.add(new ArrayList<View>());
        normalizeCursor();

        if (!widgets.isEmpty()) {
            addHeader(I18n.s(host, "WIDGETS", "WIDGET'LAR"));
            addGrid(SEC_WIDGETS);
        }
        addHeader(I18n.s(host, "DOCK", "DOCK"));
        if (dock.isEmpty()) {
            content.addView(text(I18n.s(host, "No apps on the dock", "Dock'ta uygulama yok"), 13, 0x80FFFFFF, false));
        } else {
            addGrid(SEC_DOCK);
        }
        if (!more.isEmpty()) {
            addHeader(I18n.s(host, "MORE APPS", "DİĞER UYGULAMALAR"));
            addGrid(SEC_MORE);
        }
        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_HORIZONTAL);
        actions.addView(actionButton(SEC_ACTIONS, 0, I18n.s(host, "Cancel", "İptal")));
        View save = actionButton(SEC_ACTIONS, 1, I18n.s(host, "Save", "Kaydet"));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(16);
        actions.addView(save, slp);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(22);
        content.addView(actions, alp);
        if (!widgets.isEmpty() || true) {
            TextView note = text(I18n.s(host,
                    "Add or bring back widgets in Settings › Customize home screen.",
                    "Widget eklemek veya geri getirmek için Ayarlar › Ana ekranı özelleştir."), 12, 0x80FFFFFF, false);
            note.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = dp(10);
            content.addView(note, nlp);
        }
        hint.setText(grabbed
                ? I18n.s(host, "Arrows move · OK drop · Back undo", "Oklar taşır · OK bırak · Geri al")
                : I18n.s(host, "Arrows select · OK pick up · Hold OK for options · Back to leave",
                        "Oklar seçer · OK tutar · Seçenekler için OK'e basılı tutun · Çıkış: Geri"));
        highlight();
    }

    private void addHeader(String label) {
        TextView h = text(label, 12, 0x99FFFFFF, true);
        h.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        lp.bottomMargin = dp(6);
        content.addView(h, lp);
    }

    private void addGrid(int s) {
        int n = size(s);
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(host);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                content.addView(row, rlp);
            }
            View t = s == SEC_WIDGETS ? widgetTile(widgets.get(i)) : appTile(s == SEC_DOCK ? dock.get(i) : more.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(100), dp(96));
            lp.rightMargin = dp(8);
            row.addView(t, lp);
            tilesBySec.get(s).add(t);
        }
    }

    private View appTile(MainActivity.AppEntry e) {
        LinearLayout t = baseTile();
        ImageView iv = new ImageView(host);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Drawable d = e.icon != null ? e.icon : e.banner;
        if (d != null) iv.setImageDrawable(d);
        t.addView(iv, new LinearLayout.LayoutParams(dp(52), dp(52)));
        TextView l = text(e.label == null ? "" : e.label, 11, 0xFFFFFFFF, false);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(4);
        t.addView(l, llp);
        return t;
    }

    private View widgetTile(Widget w) {
        LinearLayout t = baseTile();
        View icon;
        if (w.pkg != null) {
            ImageView iv = new ImageView(host);
            try {
                iv.setImageDrawable(host.getPackageManager().getApplicationIcon(w.pkg));
            } catch (Throwable ignored) {
            }
            icon = iv;
        } else {
            TextView g = text(w.glyph, 28, 0xFFFFFFFF, false);
            g.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(0x33FFFFFF);
            g.setBackground(bg);
            icon = g;
        }
        t.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));
        TextView l = text(w.label, 11, 0xFFFFFFFF, false);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(4);
        t.addView(l, llp);
        return t;
    }

    private View actionButton(int s, int i, String label) {
        TextView b = text(label, 16, 0xFFFFFFFF, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(34), dp(10), dp(34), dp(10));
        tilesBySec.get(s).add(b);
        return b;
    }

    private LinearLayout baseTile() {
        LinearLayout t = new LinearLayout(host);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(4), dp(8), dp(4), dp(4));
        return t;
    }

    /** Draws the cursor: a ring on the selected tile, brighter and larger while it is picked up. */
    private void highlight() {
        for (int s = 0; s < tilesBySec.size(); s++) {
            List<View> list = tilesBySec.get(s);
            for (int i = 0; i < list.size(); i++) {
                View v = list.get(i);
                boolean sel = s == sec && i == idx && menuPanel == null;
                boolean lifted = sel && grabbed;
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(s == SEC_ACTIONS ? 22 : 16));
                if (s == SEC_ACTIONS) {
                    bg.setColor(sel ? 0xFFFFFFFF : (i == 1 ? 0x40FFFFFF : 0x22FFFFFF));
                    if (v instanceof TextView) ((TextView) v).setTextColor(sel ? 0xFF111111 : 0xFFFFFFFF);
                } else {
                    bg.setColor(lifted ? 0x66FFFFFF : (sel ? 0x2EFFFFFF : 0x00000000));
                    if (sel) bg.setStroke(dp(2), 0xFFFFFFFF);
                }
                v.setBackground(bg);
                float sc = lifted ? 1.12f : 1f;
                v.setScaleX(sc);
                v.setScaleY(sc);
            }
        }
        final List<View> cur = tilesBySec.get(sec);
        if (idx >= 0 && idx < cur.size()) {
            final View v = cur.get(idx);
            scroll.post(new Runnable() {
                @Override
                public void run() {
                    int top = 0;
                    View p = v;
                    while (p != null && p != content) {
                        top += p.getTop();
                        p = p.getParent() instanceof View ? (View) p.getParent() : null;
                    }
                    int viewH = scroll.getHeight();
                    int y = scroll.getScrollY();
                    if (top < y + dp(8)) scroll.smoothScrollTo(0, Math.max(0, top - dp(40)));
                    else if (top + v.getHeight() > y + viewH - dp(8)) scroll.smoothScrollTo(0, top + v.getHeight() - viewH + dp(40));
                }
            });
        }
    }

    // ------------------------------------------------------------------ keys

    boolean dispatch(KeyEvent ev) {
        int k = ev.getKeyCode();
        boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;

        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down) {
                if (ev.getRepeatCount() == 0) {
                    okDown = true;
                    okLongFired = false;
                } else if (okDown && !okLongFired && (ev.isLongPress() || ev.getRepeatCount() >= 2)) {
                    okLongFired = true;
                    onOkLong();
                }
            } else {
                boolean fire = okDown && !okLongFired;
                okDown = false;
                okLongFired = false;
                if (fire) onOk();
            }
            return true;
        }
        if (!down) {
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) onBack();
            return true;
        }
        if (menuPanel != null) {
            if (k == KeyEvent.KEYCODE_DPAD_UP) menuMove(-1);
            else if (k == KeyEvent.KEYCODE_DPAD_DOWN) menuMove(1);
            return true;
        }
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (grabbed) moveGrabbed(-1); else cursorLeftRight(-1);
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (grabbed) moveGrabbed(1); else cursorLeftRight(1);
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (grabbed) moveGrabbed(-cols); else cursorUpDown(-1);
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (grabbed) moveGrabbed(cols); else cursorUpDown(1);
                break;
            default:
                break;
        }
        return true;
    }

    private void cursorLeftRight(int d) {
        int n = size(sec);
        int ni = idx + d;
        if (ni < 0 || ni >= n) return;
        idx = ni;
        highlight();
    }

    private void cursorUpDown(int d) {
        int[] order = {SEC_WIDGETS, SEC_DOCK, SEC_MORE, SEC_ACTIONS};
        int n = size(sec);
        if (sec == SEC_ACTIONS) {
            if (d < 0) {
                int target = lastNonEmptyBefore(SEC_ACTIONS);
                if (target >= 0) {
                    sec = target;
                    idx = Math.max(0, size(target) - 1);
                    idx = Math.min(idx, ((size(target) - 1) / cols) * cols);
                }
            }
            highlight();
            return;
        }
        int col = idx % cols;
        int row = idx / cols;
        int lastRow = (n - 1) / cols;
        if (d > 0) {
            if (row < lastRow) {
                idx = Math.min(n - 1, idx + cols);
            } else {
                int next = nextNonEmptyAfter(sec, order);
                if (next >= 0) {
                    sec = next;
                    idx = next == SEC_ACTIONS ? 1 : Math.min(col, size(next) - 1);
                }
            }
        } else {
            if (row > 0) {
                idx = idx - cols;
            } else {
                int prev = lastNonEmptyBefore(sec);
                if (prev >= 0) {
                    sec = prev;
                    int pn = size(prev);
                    int prevLast = ((pn - 1) / cols) * cols;
                    idx = Math.min(pn - 1, prevLast + col);
                }
            }
        }
        highlight();
    }

    private int nextNonEmptyAfter(int s, int[] order) {
        for (int i = s + 1; i < order.length; i++) if (size(order[i]) > 0) return order[i];
        return -1;
    }

    private int lastNonEmptyBefore(int s) {
        for (int i = s - 1; i >= 0; i--) if (size(i) > 0 && i != SEC_ACTIONS) return i;
        return -1;
    }

    private void onOk() {
        if (menuPanel != null) {
            menuChoose();
            return;
        }
        if (sec == SEC_ACTIONS) {
            if (idx == 1) save(); else cancel();
            return;
        }
        if (grabbed) {
            grabbed = false;
            grabBackup = null;
            render();
            return;
        }
        if (sec == SEC_MORE) {
            openOptions();      // More apps are alphabetical: options only
            return;
        }
        startGrab();
    }

    private void onOkLong() {
        if (menuPanel != null || sec == SEC_ACTIONS || grabbed) return;
        openOptions();
    }

    private void onBack() {
        if (menuPanel != null) {
            closeMenu();
            return;
        }
        if (grabbed) {
            undoGrab();
            return;
        }
        cancel();
    }

    // ------------------------------------------------------------------ pick up / move

    private void startGrab() {
        grabbed = true;
        grabBackup = signature();
        // remember the exact order to undo
        undoDock = new ArrayList<>(dock);
        undoWidgets = new ArrayList<>(widgets);
        undoIdx = idx;
        undoSec = sec;
        render();
    }

    private List<MainActivity.AppEntry> undoDock;
    private List<Widget> undoWidgets;
    private int undoIdx, undoSec;

    private void undoGrab() {
        if (undoDock != null) {
            dock.clear();
            dock.addAll(undoDock);
        }
        if (undoWidgets != null) {
            widgets.clear();
            widgets.addAll(undoWidgets);
        }
        sec = undoSec;
        idx = undoIdx;
        grabbed = false;
        grabBackup = null;
        render();
    }

    private void moveGrabbed(int delta) {
        if (sec == SEC_WIDGETS) {
            if (Math.abs(delta) != 1) return;          // widgets sit in one row
            int to = idx + delta;
            if (to < 0 || to >= widgets.size()) return;
            Collections.swap(widgets, idx, to);
            idx = to;
        } else if (sec == SEC_DOCK) {
            int to = idx + delta;
            if (to < 0 || to >= dock.size()) return;
            MainActivity.AppEntry e = dock.remove(idx);
            dock.add(to, e);
            idx = to;
        } else {
            return;
        }
        render();
    }

    // ------------------------------------------------------------------ options menu

    private void openOptions() {
        menuLabels.clear();
        menuActions.clear();
        if (sec == SEC_WIDGETS) {
            final Widget w = widgets.get(idx);
            addMenu(I18n.s(host, "Move", "Taşı"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    startGrab();
                }
            });
            addMenu(I18n.s(host, "Remove widget", "Widget'ı kaldır"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    widgets.remove(w);
                    removedWidgets.add(w);
                    render();
                }
            });
        } else if (sec == SEC_DOCK) {
            final MainActivity.AppEntry e = dock.get(idx);
            addMenu(I18n.s(host, "Move", "Taşı"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    startGrab();
                }
            });
            addMenu(I18n.s(host, "Move to More apps", "Diğer uygulamalara taşı"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    dock.remove(e);
                    more.add(e);
                    sortMore();
                    render();
                }
            });
            addMenu(I18n.s(host, "Hide from home", "Ana ekrandan gizle"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    dock.remove(e);
                    hiddenNow.add(e);
                    render();
                }
            });
        } else if (sec == SEC_MORE) {
            final MainActivity.AppEntry e = more.get(idx);
            addMenu(I18n.s(host, "Move to dock", "Dock'a taşı"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    more.remove(e);
                    dock.add(e);
                    sec = SEC_DOCK;
                    idx = dock.size() - 1;
                    render();
                }
            });
            addMenu(I18n.s(host, "Hide from home", "Ana ekrandan gizle"), new Runnable() {
                @Override
                public void run() {
                    closeMenu();
                    more.remove(e);
                    hiddenNow.add(e);
                    render();
                }
            });
        }
        showMenu(null);
    }

    private void sortMore() {
        Collections.sort(more, new java.util.Comparator<MainActivity.AppEntry>() {
            @Override
            public int compare(MainActivity.AppEntry a, MainActivity.AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
    }

    private void addMenu(String label, Runnable action) {
        menuLabels.add(label);
        menuActions.add(action);
    }

    private void showMenu(String title) {
        menuIdx = 0;
        menuPanel = new LinearLayout(host);
        menuPanel.setOrientation(LinearLayout.VERTICAL);
        menuPanel.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(0xFF2A2830);
        bg.setStroke(dp(1), 0x33FFFFFF);
        menuPanel.setBackground(bg);
        if (title != null) {
            TextView t = text(title, 15, 0xFFFFFFFF, true);
            t.setPadding(dp(14), dp(4), dp(14), dp(8));
            menuPanel.addView(t);
        }
        for (String label : menuLabels) {
            TextView r = text(label, 17, 0xFFFFFFFF, false);
            r.setPadding(dp(18), dp(10), dp(18), dp(10));
            menuPanel.addView(r);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        layer.addView(menuPanel, lp);
        paintMenu();
        highlight();
    }

    private void paintMenu() {
        int offset = menuPanel.getChildCount() - menuLabels.size();
        for (int i = 0; i < menuLabels.size(); i++) {
            TextView r = (TextView) menuPanel.getChildAt(offset + i);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(i == menuIdx ? 0xFFFFFFFF : 0x00000000);
            r.setBackground(bg);
            r.setTextColor(i == menuIdx ? 0xFF111111 : 0xFFFFFFFF);
        }
    }

    private void menuMove(int d) {
        int n = menuLabels.size();
        menuIdx = Math.max(0, Math.min(n - 1, menuIdx + d));
        paintMenu();
    }

    private void menuChoose() {
        if (menuIdx >= 0 && menuIdx < menuActions.size()) menuActions.get(menuIdx).run();
    }

    private void closeMenu() {
        if (menuPanel != null) layer.removeView(menuPanel);
        menuPanel = null;
        menuLabels.clear();
        menuActions.clear();
        highlight();
    }

    // ------------------------------------------------------------------ save / cancel

    private void cancel() {
        if (!dirty()) {
            close();
            return;
        }
        menuLabels.clear();
        menuActions.clear();
        addMenu(I18n.s(host, "Keep editing", "Düzenlemeye devam"), new Runnable() {
            @Override
            public void run() {
                closeMenu();
            }
        });
        addMenu(I18n.s(host, "Save changes", "Değişiklikleri kaydet"), new Runnable() {
            @Override
            public void run() {
                closeMenu();
                save();
            }
        });
        addMenu(I18n.s(host, "Discard changes", "Değişiklikleri at"), new Runnable() {
            @Override
            public void run() {
                close();
            }
        });
        showMenu(I18n.s(host, "Leave without saving?", "Kaydetmeden çıkılsın mı?"));
    }

    private void save() {
        try {
            SettingsBackup.beginHomeEdit(host, Profiles.prefsName(Profiles.currentId(host)),
                    Profiles.scopedName("home_dashboard_prefs", Profiles.currentId(host)));
        } catch (Exception e) {
            host.toast("Could not save recovery data. No changes were saved.");
            return;
        }
        SharedPreferences p = host.prefs;
        Set<String> other = new HashSet<>(p.getStringSet(MainActivity.PREF_OTHER, java.util.Collections.<String>emptySet()));
        Set<String> hid = new HashSet<>(p.getStringSet(MainActivity.PREF_HIDDEN, java.util.Collections.<String>emptySet()));
        List<MainActivity.AppEntry> touched = new ArrayList<>(dock);
        touched.addAll(more);
        touched.addAll(hiddenNow);
        for (MainActivity.AppEntry e : touched) {
            other.remove(e.key);
            hid.remove(e.key);
            if (e.pkg != null) {
                other.remove(e.pkg);
                hid.remove(e.pkg);
            }
        }
        for (MainActivity.AppEntry e : more) other.add(e.key);
        for (MainActivity.AppEntry e : hiddenNow) hid.add(e.key);
        StringBuilder order = new StringBuilder();
        for (MainActivity.AppEntry e : dock) {
            if (order.length() > 0) order.append(',');
            order.append(e.key);
        }
        for (MainActivity.AppEntry e : settingsEntries) {
            if (order.length() > 0) order.append(',');
            order.append(e.key);
        }
        boolean ok = p.edit()
                .putString(MainActivity.PREF_ORDER, order.toString())
                .putStringSet(MainActivity.PREF_OTHER, other)
                .putStringSet(MainActivity.PREF_HIDDEN, hid)
                .commit();

        for (Widget w : removedWidgets) {
            if ("weather".equals(w.id)) HomeDashboard.setWidgetWeatherEnabled(host, false);
            else if ("media".equals(w.id)) HomeDashboard.setWidgetMediaEnabled(host, false);
            else if ("sports".equals(w.id)) SportsWidget.prefs(host).edit().putBoolean("sports_enabled", false).apply();
            else if ("trending".equals(w.id)) TrendingWidget.prefs(host).edit().putBoolean("trending_enabled", false).apply();
            else if ("mediaserver".equals(w.id)) MediaServerWidget.prefs(host).edit().putBoolean("mediaserver_enabled", false).apply();
            else if (ExtraWidgets.isExtra(w.id)) ExtraWidgets.setEnabled(host, w.id, false);
            else if (w.pkg != null) HomeDashboard.removeCustomWidget(host, w.pkg);
        }
        List<String> ids = new ArrayList<>();
        for (Widget w : widgets) ids.add(w.id);
        ok &= HomeDashboard.saveWidgetOrder(host, ids);
        try { SettingsBackup.finishHomeEdit(host, ok); }
        catch (Exception e) { host.toast("Save recovery is pending. Free storage and restart TV Home."); return; }
        if (!ok) { host.toast("Could not save. Previous layout restored."); return; }

        close();
        host.reload(null);
        if (Scenes.isScenesLook(host)) host.refreshSceneDashboard();
        else host.refreshClassicDashboard();
        host.toast(ok ? I18n.s(host, "Home screen saved", "Ana ekran kaydedildi")
                : I18n.s(host, "Could not save every change", "Bazı değişiklikler kaydedilemedi"));
    }

    // ------------------------------------------------------------------ helpers

    private int dp(float v) {
        return host.dp(v);
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(host);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Ui.font(host, bold ? "semibold" : "regular"));
        return t;
    }
}
