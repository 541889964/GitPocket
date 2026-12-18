package com.gitpocket.app.ui.widgets;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

/** Button-less quick entry tile with a tinted glyph badge, title and English caption. */
public class QuickTileView extends GlassCardView {
    public QuickTileView(Context context, int iconRes, String title, String caption, int accentColor) {
        super(context);
        ThemeColors tc = ThemeColors.get(context);
        setCornerRadiusDp(22);
        setGravity(Gravity.CENTER);
        setPadding(Ui.dp(context, 8), Ui.dp(context, 12), Ui.dp(context, 8), Ui.dp(context, 10));
        setClickable(true);
        setFocusable(true);
        setMinimumHeight(Ui.dp(context, 104));
        setForeground(Ui.rippleMask(Ui.dpF(context, 22), Ui.alpha(accentColor, 0.18f)));
        Ui.pressScale(this);

        FrameLayout badge = new FrameLayout(context);
        badge.setBackground(Ui.round(Ui.alpha(accentColor, tc.dark ? 0.20f : 0.12f), Ui.dpF(context, 13), 0, 0));
        ImageView icon = Ui.icon(context, iconRes, 21, accentColor);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(Ui.dp(context, 21), Ui.dp(context, 21));
        iconLp.gravity = Gravity.CENTER;
        badge.addView(icon, iconLp);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(Ui.dp(context, 40), Ui.dp(context, 40));
        badgeLp.bottomMargin = Ui.dp(context, 8);
        addView(badge, badgeLp);

        TextView tv = Ui.text(context, title, 13.5f, tc.textPrimary, true);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        addView(tv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView sub = Ui.text(context, caption, 9.5f, tc.textTertiary, false);
        sub.setGravity(Gravity.CENTER);
        sub.setSingleLine(true);
        sub.setLetterSpacing(0.04f);
        sub.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(context, 3);
        addView(sub, subLp);
    }
}