package com.siyuan.giftclaim;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours and small view builders (same look as 替身计时器). */
final class Ui {
    static final int BG = 0xff111318;
    static final int PANEL = 0xff1a1e25;
    static final int OUTLINE = 0xff303744;
    static final int WHITE = 0xfff2eee9;
    static final int MUTED = 0xffb2b7c1;
    static final int AMBER = 0xffffb363;
    static final int GREEN = 0xff92e1bd;
    static final int RED = 0xffff8a80;
    static final int BLUE = 0xff9ab9f2;

    private Ui() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(Context context, int color, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        if (stroke != 0) shape.setStroke(dp(context, 1), stroke);
        return shape;
    }

    static TextView text(Context c, String label, float sp, int color) {
        TextView view = new TextView(c);
        view.setText(label);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setLineSpacing(0, 1.15f);
        return view;
    }

    static TextView bold(Context c, String label, float sp, int color) {
        TextView view = text(c, label, sp, color);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    static TextView button(Context c, String label, boolean primary, Runnable action) {
        TextView button = text(c, label, 15, primary ? BG : WHITE);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinHeight(dp(c, 46));
        button.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x36ffffff),
                shape(c, primary ? AMBER : PANEL, primary ? 0 : OUTLINE, 11),
                null));
        button.setFocusable(true);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    static LinearLayout card(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        card.setBackground(shape(c, PANEL, OUTLINE, 14));
        return card;
    }

    static LinearLayout row(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    static void add(ViewGroup parent, View child, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(parent.getContext(), topDp);
        parent.addView(child, lp);
    }

    static void addWeighted(LinearLayout row, View child, float weight, int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.leftMargin = dp(row.getContext(), leftDp);
        row.addView(child, lp);
    }
}
