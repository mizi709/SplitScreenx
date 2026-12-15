package com.splitscreenx.auto.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** Small programmatic UI kit (no XML layouts, works in both the phone and the car context). */
public final class Ui {
    public static final int BG = 0xFF0B1220;
    public static final int CARD = 0xFF162033;
    public static final int CARD_STROKE = 0xFF26344F;
    public static final int BUTTON = 0xFF22324D;
    public static final int BUTTON_ACCENT = 0xFF1F6FEB;
    public static final int ACCENT = 0xFF4FC3F7;
    public static final int TEXT = 0xFFE6EDF7;
    public static final int TEXT_DIM = 0xFF9FB0C8;
    public static final int OK = 0xFF3FB950;
    public static final int WARN = 0xFFF0B429;
    public static final int ERROR = 0xFFF85149;
    public static final int OVERLAY_BG = 0xE60B1220;
    public static final int SCRIM = 0xB3000000;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static TextView text(Context c, CharSequence s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    public static TextView title(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, TEXT);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    public static GradientDrawable rounded(int color, float radiusPx, int strokeColor, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        if (strokePx > 0) g.setStroke(strokePx, strokeColor);
        return g;
    }

    public static Button button(Context c, CharSequence label, View.OnClickListener l) {
        return button(c, label, BUTTON, l);
    }

    public static Button accentButton(Context c, CharSequence label, View.OnClickListener l) {
        return button(c, label, BUTTON_ACCENT, l);
    }

    public static Button button(Context c, CharSequence label, int color, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinimumWidth(dp(c, 64));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(c, 44));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(color, dp(c, 12), 0, 0), null));
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    public static View card(Context c, View content) {
        content.setBackground(rounded(CARD, dp(c, 16), CARD_STROKE, dp(c, 1)));
        return content;
    }
}
