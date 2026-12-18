package com.gitpocket.app.ui.widgets;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;

import androidx.appcompat.widget.AppCompatTextView;

import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

/** Pill button with either a vivid gradient fill or a quiet glass fill. */
public class GradientPillButton extends AppCompatTextView {
    private boolean primary = true;

    public GradientPillButton(Context context) {
        this(context, null);
    }

    public GradientPillButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setGravity(Gravity.CENTER);
        // Do not combine singleLine + ellipsize here: when a pill is measured with a
        // weighted 0dp width, TextView can keep a VERY_WIDE layout and push centred text
        // outside the button bounds. Short labels stay on one line via maxLines instead.
        setMaxLines(1);
        setIncludeFontPadding(false);
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        int padH = Ui.dp(getContext(), 20);
        setPadding(padH, 0, padH, 0);
        setMinHeight(Ui.dp(getContext(), 52));
        setClickable(true);
        setFocusable(true);
        Ui.pressScale(this);
        applyStyle();
    }

    public void setPrimary(boolean primary) {
        this.primary = primary;
        applyStyle();
    }

    public boolean isPrimary() {
        return primary;
    }

    private void applyStyle() {
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        float r = Ui.dpF(c, 26);
        if (primary) {
            GradientDrawable g = Ui.roundGradient(tc.btnStart, tc.btnEnd, r);
            RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), g,
                    Ui.round(0xFFFFFFFF, r, 0, 0));
            setBackground(ripple);
            setTextColor(Color.WHITE);
        } else {
            int fill = tc.dark ? 0x1FFFFFFF : 0xCCFFFFFF;
            int rippleColor = tc.dark ? 0x33FFFFFF : 0x1F2563EB;
            setBackground(Ui.rippleRound(fill, r, Ui.dp(c, 1), tc.glassStroke, rippleColor));
            setTextColor(tc.textPrimary);
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.45f);
    }
}