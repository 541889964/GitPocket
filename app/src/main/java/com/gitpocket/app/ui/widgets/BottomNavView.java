package com.gitpocket.app.ui.widgets;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;

import androidx.core.content.ContextCompat;

import com.gitpocket.app.R;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

/** Floating glass bottom navigation: 首页 / 仓库 / 记录 / 设置 with a sliding soft-accent pill. */
public class BottomNavView extends View {
    public interface OnItemSelected {
        void onSelected(int index);
    }

    private static final int[] ICONS = {R.drawable.ic_home, R.drawable.ic_repo, R.drawable.ic_history, R.drawable.ic_settings};
    private static final String[] LABELS = {"首页", "仓库", "记录", "设置"};

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Drawable[] icons = new Drawable[ICONS.length];
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private int selected = 0;
    private float indicator = 0f;
    private ValueAnimator animator;
    private OnItemSelected listener;
    private int downIndex = -1;

    public BottomNavView(Context context) {
        this(context, null);
    }

    public BottomNavView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        setFocusable(true);
        setElevation(Ui.dp(context, 10));
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10.5f,
                context.getResources().getDisplayMetrics()));
        for (int i = 0; i < ICONS.length; i++) {
            icons[i] = ContextCompat.getDrawable(context, ICONS[i]).mutate();
        }
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            setOutlineSpotShadowColor(0x400B1220);
        }
    }

    public void setOnItemSelected(OnItemSelected listener) {
        this.listener = listener;
    }

    public int getSelected() {
        return selected;
    }

    public void setSelectedItem(int index, boolean notify) {
        if (index < 0 || index >= LABELS.length) {
            return;
        }
        boolean changed = index != selected;
        if (animator != null) {
            animator.cancel();
        }
        selected = index;
        indicator = index;
        invalidate();
        if (changed && notify && listener != null) {
            listener.onSelected(index);
        }
    }

    public void selectIndex(int index, boolean notify) {
        if (index < 0 || index >= LABELS.length || index == selected) {
            return;
        }
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(indicator, index);
        animator.setDuration(220);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            indicator = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
        selected = index;
        invalidate();
        if (notify && listener != null) {
            listener.onSelected(index);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredH = Ui.dp(getContext(), 66);
        int desiredW = Ui.dp(getContext(), 320);
        int wMode = MeasureSpec.getMode(widthMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int w = wMode == MeasureSpec.UNSPECIFIED ? desiredW : MeasureSpec.getSize(widthMeasureSpec);
        int h = hMode == MeasureSpec.UNSPECIFIED ? desiredH : MeasureSpec.getSize(heightMeasureSpec);
        if (hMode == MeasureSpec.AT_MOST) {
            h = Math.min(desiredH, h);
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        ThemeColors tc = ThemeColors.get(getContext());
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float radius = h / 2f;

        fillPaint.setColor(tc.navGlass);
        canvas.drawRoundRect(0, 0, w, h, radius, radius, fillPaint);

        strokePaint.setStrokeWidth(Math.max(1f, Ui.dpF(getContext(), 1)));
        strokePaint.setColor(tc.navStroke);
        float inset = strokePaint.getStrokeWidth() / 2f;
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, radius, radius, strokePaint);

        float itemW = w / (float) LABELS.length;
        float pad = Ui.dpF(getContext(), 6);
        float left = pad + indicator * itemW;
        float right = left + itemW - pad * 2f;
        float top = pad;
        float bottom = h - pad;
        float pillR = Math.min((bottom - top) / 2f, Ui.dpF(getContext(), 28));
        pillPaint.setColor(tc.accentSoft);
        canvas.drawRoundRect(left, top, right, bottom, pillR, pillR, pillPaint);
        strokePaint.setColor(Ui.alpha(tc.accent, 0.22f));
        canvas.drawRoundRect(left, top, right, bottom, pillR, pillR, strokePaint);

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float iconSize = Ui.dpF(getContext(), 22);
        float iconCy = h * 0.37f;
        float labelBaseline = h * 0.715f - (fm.ascent + fm.descent) / 2f;
        for (int i = 0; i < LABELS.length; i++) {
            boolean isSelected = i == selected;
            float cx = (i + 0.5f) * itemW;
            if (icons[i] != null) {
                int half = Math.round(iconSize / 2f);
                icons[i].setBounds(Math.round(cx) - half, Math.round(iconCy) - half,
                        Math.round(cx) + half, Math.round(iconCy) + half);
                icons[i].setTint(isSelected ? tc.accent : tc.textTertiary);
                icons[i].draw(canvas);
            }
            textPaint.setTypeface(isSelected ? medium : regular);
            textPaint.setColor(isSelected ? tc.accent : tc.textTertiary);
            canvas.drawText(LABELS[i], cx, labelBaseline, textPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downIndex = indexAt(event.getX());
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            int up = indexAt(event.getX());
            if (downIndex >= 0 && up == downIndex) {
                performClick();
                if (up != selected) {
                    selectIndex(up, true);
                }
            }
            downIndex = -1;
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            downIndex = -1;
            return true;
        }
        return true;
    }

    private int indexAt(float x) {
        if (getWidth() <= 0) {
            return -1;
        }
        int idx = (int) (x / (getWidth() / (float) LABELS.length));
        return Math.max(0, Math.min(LABELS.length - 1, idx));
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
        }
        super.onDetachedFromWindow();
    }
}