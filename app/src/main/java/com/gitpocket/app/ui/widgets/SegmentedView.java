package com.gitpocket.app.ui.widgets;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

import java.util.List;

/** Equal-width animated segmented control drawn in one view. */
public class SegmentedView extends View {
    public interface OnSelectionChanged {
        void onChanged(int index);
    }

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private String[] items = new String[0];
    private int selected = 0;
    private float position = 0f;
    private ValueAnimator animator;
    private OnSelectionChanged listener;
    private int downIndex = -1;

    public SegmentedView(Context context) {
        this(context, null);
    }

    public SegmentedView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        setFocusable(true);
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f,
                context.getResources().getDisplayMetrics()));
    }

    public void setItems(List<String> list) {
        if (list == null) {
            items = new String[0];
        } else {
            items = list.toArray(new String[0]);
        }
        if (selected >= items.length) {
            selected = 0;
        }
        position = selected;
        requestLayout();
        invalidate();
    }

    public void setOnSelectionChanged(OnSelectionChanged listener) {
        this.listener = listener;
    }

    public int getSelected() {
        return selected;
    }

    public void setSelected(int index, boolean notify) {
        if (items.length == 0) {
            selected = Math.max(0, index);
            position = selected;
            invalidate();
            return;
        }
        if (index < 0 || index >= items.length || index == selected) {
            return;
        }
        if (animator != null) {
            animator.cancel();
        }
        selected = index;
        position = index;
        invalidate();
        if (notify && listener != null) {
            listener.onChanged(index);
        }
    }

    /** Programmatic animated selection, used by tests and external jumps. */
    public void selectIndex(int index, boolean notify) {
        if (items.length == 0 || index < 0 || index >= items.length) {
            return;
        }
        if (index == selected) {
            return;
        }
        animateTo(index);
        selected = index;
        invalidate();
        if (notify && listener != null) {
            listener.onChanged(index);
        }
    }

    private void animateTo(int index) {
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(position, index);
        animator.setDuration(190);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            position = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = Ui.dp(getContext(), 260);
        int desiredH = Ui.dp(getContext(), 44);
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
        bgPaint.setColor(tc.dark ? 0x14FFFFFF : 0x66FFFFFF);
        canvas.drawRoundRect(0, 0, w, h, radius, radius, bgPaint);
        strokePaint.setStrokeWidth(Math.max(1f, Ui.dpF(getContext(), 1)));
        strokePaint.setColor(tc.dark ? 0x1FFFFFFF : 0x99FFFFFF);
        canvas.drawRoundRect(strokePaint.getStrokeWidth() / 2f, strokePaint.getStrokeWidth() / 2f,
                w - strokePaint.getStrokeWidth() / 2f, h - strokePaint.getStrokeWidth() / 2f, radius, radius, strokePaint);

        int count = items.length;
        if (count == 0) {
            return;
        }
        float segW = w / (float) count;
        float inset = Ui.dpF(getContext(), 3);
        float left = inset + position * segW;
        float right = left + segW - inset * 2f;
        float top = inset;
        float bottom = h - inset;
        float pillRadius = (bottom - top) / 2f;

        pillPaint.setColor(tc.accentSoft);
        canvas.drawRoundRect(left, top, right, bottom, pillRadius, pillRadius, pillPaint);
        strokePaint.setColor(Ui.alpha(tc.accent, 0.30f));
        canvas.drawRoundRect(left, top, right, bottom, pillRadius, pillRadius, strokePaint);

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
        for (int i = 0; i < count; i++) {
            boolean isSelected = i == selected;
            textPaint.setColor(isSelected ? tc.accent : tc.textSecondary);
            textPaint.setTypeface(isSelected ? medium : regular);
            float cx = (i + 0.5f) * segW;
            canvas.drawText(items[i], cx, baseline, textPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (items.length == 0) {
            return false;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downIndex = indexAt(event.getX());
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            int up = indexAt(event.getX());
            if (downIndex >= 0 && downIndex == up && up >= 0 && up < items.length) {
                performClick();
                if (up != selected) {
                    animateTo(up);
                    selected = up;
                    invalidate();
                    if (listener != null) {
                        listener.onChanged(up);
                    }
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
        if (items.length == 0 || getWidth() <= 0) {
            return -1;
        }
        int idx = (int) (x / (getWidth() / (float) items.length));
        return Math.max(0, Math.min(items.length - 1, idx));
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