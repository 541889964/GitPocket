package com.gitpocket.app.core;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.gitpocket.app.R;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/** Factory + drawing helpers so screens can stay compact and visually consistent. */
public final class Ui {
    private static final String FONT_REGULAR = "sans-serif";
    private static final String FONT_MEDIUM = "sans-serif-medium";
    private static final int[] BADGE_COLORS = {
            0xFF2563EB, 0xFF0891B2, 0xFF7C3AED, 0xFF059669, 0xFFEA580C, 0xFFDB2777
    };

    private Ui() {
    }

    public static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    public static float dpF(Context context, float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics());
    }

    public static TextView text(Context context, CharSequence value, float sizeSp, int color, boolean medium) {
        TextView tv = new TextView(context);
        tv.setText(value);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        tv.setFontFeatureSettings("kern");
        tv.setTypeface(Typeface.create(medium ? FONT_MEDIUM : FONT_REGULAR, Typeface.NORMAL));
        return tv;
    }

    public static TextView bold(Context context, CharSequence value, float sizeSp, int color) {
        TextView tv = text(context, value, sizeSp, color, true);
        tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        return tv;
    }

    public static LinearLayout column(Context context) {
        LinearLayout ll = new LinearLayout(context);
        ll.setOrientation(LinearLayout.VERTICAL);
        return ll;
    }

    public static LinearLayout row(Context context) {
        LinearLayout ll = new LinearLayout(context);
        ll.setOrientation(LinearLayout.HORIZONTAL);
        ll.setGravity(Gravity.CENTER_VERTICAL);
        return ll;
    }

    public static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    public static LinearLayout.LayoutParams lp(int width, int height, float weight) {
        return new LinearLayout.LayoutParams(width, height, weight);
    }

    public static LinearLayout.LayoutParams lpMargin(int width, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
        p.setMargins(left, top, right, bottom);
        return p;
    }

    public static FrameLayout.LayoutParams flp(int width, int height) {
        return new FrameLayout.LayoutParams(width, height);
    }

    public static FrameLayout.LayoutParams flpGravity(int width, int height, int gravity) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(width, height);
        p.gravity = gravity;
        return p;
    }

    public static GradientDrawable round(int fill, float radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            d.setStroke(strokeWidthPx, strokeColor);
        }
        return d;
    }

    public static GradientDrawable roundGradient(int start, int end, float radiusPx) {
        return roundGradient(start, end, radiusPx, GradientDrawable.Orientation.LEFT_RIGHT);
    }

    public static GradientDrawable roundGradient(int start, int end, float radiusPx, GradientDrawable.Orientation orientation) {
        GradientDrawable d = new GradientDrawable(orientation, new int[]{start, end});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable roundRadii(int fill, float[] radii, int strokeWidthPx, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadii(radii);
        if (strokeWidthPx > 0) {
            d.setStroke(strokeWidthPx, strokeColor);
        }
        return d;
    }

    public static RippleDrawable rippleRound(int fill, float radiusPx, int strokeWidthPx, int strokeColor, int rippleColor) {
        Drawable content = round(fill, radiusPx, strokeWidthPx, strokeColor);
        Drawable mask = round(0xFFFFFFFF, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static RippleDrawable rippleMask(float radiusPx, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null, round(0xFFFFFFFF, radiusPx, 0, 0));
    }

    public static Drawable rippleDrawable(Drawable content, float radiusPx, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content,
                round(0xFFFFFFFF, radiusPx, 0, 0));
    }

    public static ImageView icon(Context context, int res, int sizeDp, int tint) {
        ImageView iv = new ImageView(context);
        iv.setImageResource(res);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setImageTintList(ColorStateList.valueOf(tint));
        iv.setLayoutParams(new ViewGroup.LayoutParams(dp(context, sizeDp), dp(context, sizeDp)));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return iv;
    }

    public static ImageView iconButton(Context context, int res, int buttonDp, int iconDp, int tint, int rippleColor, String description) {
        ImageView iv = new ImageView(context);
        iv.setImageResource(res);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setImageTintList(ColorStateList.valueOf(tint));
        iv.setPadding(dp(context, (buttonDp - iconDp) / 2f), dp(context, (buttonDp - iconDp) / 2f),
                dp(context, (buttonDp - iconDp) / 2f), dp(context, (buttonDp - iconDp) / 2f));
        iv.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), null,
                round(0xFFFFFFFF, dp(context, buttonDp / 2f), 0, 0)));
        iv.setContentDescription(description);
        iv.setClickable(true);
        iv.setFocusable(true);
        iv.setLayoutParams(new ViewGroup.LayoutParams(dp(context, buttonDp), dp(context, buttonDp)));
        return iv;
    }

    public static void setIconTint(ImageView iv, int tint) {
        iv.setImageTintList(ColorStateList.valueOf(tint));
    }

    public static void pressScale(View view) {
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
            }
            return false;
        });
    }

    public static void setMargins(View view, int left, int top, int right, int bottom) {
        ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (raw instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) raw;
            lp.setMargins(left, top, right, bottom);
            view.setLayoutParams(lp);
        }
    }

    public static void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    public static int alpha(int color, float factor) {
        int a = Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, factor)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    public static int blend(int from, int to, float t) {
        float f = Math.max(0f, Math.min(1f, t));
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * f);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * f);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f);
        return Color.argb(a, r, g, b);
    }

    public static int badgeColor(ThemeColors tc, String seed, int offset) {
        int hash = seed == null ? 0 : Math.abs(seed.hashCode() + offset * 31);
        int base = BADGE_COLORS[hash % BADGE_COLORS.length];
        return tc.dark ? blend(base, 0xFFFFFFFF, 0.18f) : base;
    }

    public static GradientDrawable badgeGradient(ThemeColors tc, String seed, float radiusPx) {
        int start = badgeColor(tc, seed, 0);
        int end = badgeColor(tc, seed, 3);
        return roundGradient(start, end, radiusPx);
    }

    /** Opaque top-rounded sheet surface; gives the liquid-glass sheets a readable base. */
    public static GradientDrawable sheetBackground(Context context) {
        ThemeColors tc = ThemeColors.get(context);
        int top = tc.dark ? 0xFF182133 : 0xFFFCFDFF;
        int bottom = tc.dark ? 0xFF101724 : 0xFFF5F8FE;
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        float r = dpF(context, 28);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        d.setStroke(dp(context, 1), tc.dark ? 0x30FFFFFF : 0xE6FFFFFF);
        return d;
    }

    public static LinearLayout sheetRoot(Context context) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(sheetBackground(context));
        root.setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 24));
        View handle = new View(context);
        handle.setBackground(round(ThemeColors.get(context).textTertiary, dp(context, 2), 0, 0));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(context, 38), dp(context, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(context, 14);
        handle.setAlpha(0.45f);
        root.addView(handle, hp);
        return root;
    }

    public static void styleSheet(BottomSheetDialog dialog, boolean expand) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            ThemeColors tc = ThemeColors.get(dialog.getContext());
            dialog.getWindow().setDimAmount(tc.dark ? 0.62f : 0.36f);
        }
        int sheetId = dialog.getContext().getResources().getIdentifier(
                "design_bottom_sheet", "id", dialog.getContext().getPackageName());
        if (sheetId != 0) {
            View sheet = dialog.findViewById(sheetId);
            if (sheet != null) {
                sheet.setBackgroundColor(Color.TRANSPARENT);
            }
        }
        try {
            BottomSheetBehavior<FrameLayout> behavior = dialog.getBehavior();
            behavior.setSkipCollapsed(true);
            if (expand) {
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        } catch (Exception ignored) {
        }
    }

    public static Drawable appIcon(Context context) {
        Drawable d = ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground);
        return d;
    }
}