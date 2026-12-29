package com.siyuan.giftclaim;

import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The small strip on the right edge during a run: what it is doing and a 停止 button.
 * On the RedMagic tablet in landscape the gift apps sit in a portrait window in the
 * middle, so the right edge is empty. While a tap is sent the strip lets touches through,
 * so it can never swallow a tap meant for an app.
 */
final class Overlay {
    private final GiftService service;
    private final WindowManager wm;
    private LinearLayout view;
    private TextView label;
    /** The screen stays on during a run: waiting for a slow page is no touch. */
    private static final int FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;

    private WindowManager.LayoutParams lp;
    private volatile android.graphics.Rect where;

    /** Where the strip is on screen (OCR ignores text there), or null. */
    android.graphics.Rect rect() { return where; }

    Overlay(GiftService service) {
        this.service = service;
        this.wm = service.getSystemService(WindowManager.class);
    }

    void show(Runnable onStop) {
        service.main.post(() -> {
            if (view != null) return;
            view = new LinearLayout(service);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(Ui.dp(service, 10), Ui.dp(service, 8), Ui.dp(service, 10), Ui.dp(service, 8));
            view.setBackground(Ui.shape(service, 0xe6111318, Ui.AMBER, 12));
            label = Ui.text(service, "准备中", 12, Ui.WHITE);
            label.setMaxWidth(Ui.dp(service, 120));
            view.addView(label);
            TextView stop = Ui.button(service, "■ 停止", true, onStop);
            stop.setMinHeight(Ui.dp(service, 36));
            stop.setTextSize(13);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(service, 6);
            view.addView(stop, sp);
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    FLAGS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            lp.x = Ui.dp(service, 6);
            try {
                wm.addView(view, lp);
                view.postDelayed(() -> {
                    if (view == null) return;
                    measure();
                    int[] at = new int[2];
                    stop.getLocationOnScreen(at);
                    Log.app(service, "停止按钮位置 " + (at[0] + stop.getWidth() / 2) + "," + (at[1] + stop.getHeight() / 2));
                }, 800);
            } catch (RuntimeException e) {
                view = null;
                Log.app(service, "悬浮停止条显示失败：" + e);
            }
        });
    }

    void status(String text) {
        service.main.post(() -> {
            if (label == null) return;
            label.setText(text);
            view.post(this::measure);
        });
    }

    /** Large and red: the user has to do something on the screen. null: back to normal. */
    void alert(String text) {
        service.main.post(() -> {
            if (label == null) return;
            boolean on = text != null;
            if (on) label.setText(text);
            label.setTextSize(on ? 17 : 12);
            label.setMaxWidth(Ui.dp(service, on ? 170 : 120));
            view.setBackground(Ui.shape(service, on ? 0xf0b3261e : 0xe6111318, Ui.AMBER, 12));
            view.post(this::measure);
        });
    }

    private void measure() {
        if (view == null) return;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        int pad = Ui.dp(service, 8);
        where = new android.graphics.Rect(at[0] - pad, at[1] - pad, at[0] + view.getWidth() + pad, at[1] + view.getHeight() + pad);
    }

    /** Takes the strip out of the picture for a moment, to read what is under it. */
    void visible(boolean on) {
        service.main.post(() -> {
            if (view == null) return;
            view.setVisibility(on ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
            if (on) measure();
            else where = null;
        });
    }

    /** true while a gesture is sent: touches go to the app below. */
    void passThrough(boolean through) {
        if (view == null || lp == null) return;
        int flags = FLAGS;
        if (through) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (lp.flags == flags) return;
        lp.flags = flags;
        view.setAlpha(through ? 0.55f : 1f);
        try {
            wm.updateViewLayout(view, lp);
        } catch (RuntimeException ignored) {
        }
    }

    void hide() {
        service.main.post(() -> {
            if (view == null) return;
            try {
                wm.removeView(view);
            } catch (RuntimeException ignored) {
            }
            view = null;
            label = null;
            where = null;
        });
    }
}
