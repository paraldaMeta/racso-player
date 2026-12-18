package com.racso.player;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Programmatic dark theater styling helpers (zero XML resources).
 */
final class UiStyle {

    static final int BG_CANVAS = 0xFF0A0C10;
    static final int BG_SURFACE = 0xFF131823;
    static final int BG_SURFACE_ALT = 0xFF1B2231;
    static final int BG_HUD = 0xE810141C;
    static final int BG_PILL = 0xFF1E2636;
    static final int BG_PILL_ACTIVE = 0xFF1D3A5F;
    static final int BG_AI_ACTIVE = 0xFF4A1D24;
    static final int BORDER_SUBTLE = 0x29FFFFFF;
    static final int BORDER_ACCENT = 0x6660A5FA;
    static final int BORDER_DANGER = 0x88F87171;

    static final int TEXT_PRIMARY = 0xFFF8FAFC;
    static final int TEXT_SECONDARY = 0xFF94A3B8;
    static final int TEXT_MUTED = 0xFF64748B;
    static final int ACCENT = 0xFF60A5FA;
    static final int EMERALD = 0xFF34D399;
    static final int WARN = 0xFFFBBF24;
    static final int DANGER = 0xFFF87171;

    private UiStyle() {
    }

    static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    static Drawable roundedRect(Context ctx, int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(dp(ctx, radiusDp));
        gd.setColor(fillColor);
        if (strokeColor != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        }
        return gd;
    }

    static Drawable rippleRounded(Context ctx, int fillColor, int strokeColor, int radiusDp) {
        Drawable content = roundedRect(ctx, fillColor, strokeColor, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null);
    }

    static TextView makePillButton(Context ctx, String text, boolean primary) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextColor(primary ? 0xFF07111F : TEXT_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setTypeface(Typeface.SANS_SERIF, primary ? Typeface.BOLD : Typeface.NORMAL);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        int ph = dp(ctx, 14);
        int pv = dp(ctx, 9);
        btn.setPadding(ph, pv, ph, pv);
        btn.setBackground(rippleRounded(
                ctx,
                primary ? ACCENT : BG_PILL,
                primary ? Color.TRANSPARENT : BORDER_SUBTLE,
                18
        ));
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    static TextView makeHudChip(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(TEXT_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.SANS_SERIF, Typeface.NORMAL);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        int ph = dp(ctx, 11);
        int pv = dp(ctx, 7);
        tv.setPadding(ph, pv, ph, pv);
        tv.setBackground(rippleRounded(ctx, BG_PILL, BORDER_SUBTLE, 14));
        tv.setClickable(true);
        tv.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(ctx, 6));
        tv.setLayoutParams(lp);
        return tv;
    }

    static void styleHudChipState(Context ctx, TextView chip, boolean active, boolean danger) {
        int fill = danger ? BG_AI_ACTIVE : (active ? BG_PILL_ACTIVE : BG_PILL);
        int border = danger ? BORDER_DANGER : (active ? BORDER_ACCENT : BORDER_SUBTLE);
        chip.setBackground(rippleRounded(ctx, fill, border, 14));
        chip.setTextColor(danger ? 0xFFFECACA : (active ? 0xFFBFDBFE : TEXT_PRIMARY));
    }

    static EditText makeInput(Context ctx, String hint) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setHintTextColor(TEXT_MUTED);
        et.setTextColor(TEXT_PRIMARY);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setSingleLine(true);
        et.setBackground(roundedRect(ctx, BG_SURFACE_ALT, BORDER_SUBTLE, 12));
        int ph = dp(ctx, 12);
        int pv = dp(ctx, 10);
        et.setPadding(ph, pv, ph, pv);
        return et;
    }
}
