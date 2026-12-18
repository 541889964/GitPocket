package com.gitpocket.app.ui.widgets;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

/** Custom pill switch so toggles match the glass palette instead of relying on theme defaults. */
public class ToggleView extends View {
    public interface OnCheckedChanged {
        void onChanged(boolean checked);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean checked;
    private float thumb = 0f;
    private ValueAnimator animator;
    private OnCheckedChanged listener;

    public ToggleView(Context context) {
        this(context, null);
    }

    public ToggleView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        setFocusable(true);
    }

    public void setOnCheckedChanged(OnCheckedChanged listener) {
        this.listener = listener;
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean checked, boolean notify) {
        if (this.checked == checked) {
            thumb = checked ? 1f : 0f;
            invalidate();
            return;
        }
        this.checked = checked;
        animateThumb(checked ? 1f : 0f);
        invalidate();
        if (notify && listener != null) {
            listener.onChanged(checked);
        }
    }

    private void animateThumb(float target) {
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(thumb, target);
        animator.setDuration(160);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            thumb = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize(Ui.dp(getContext(), 46), widthMeasureSpec);
        int h = resolveSize(Ui.dp(getContext(), 28), heightMeasureSpec);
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
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.blend(tc.trackOff, tc.accent, thumb));
        canvas.drawRoundRect(0, 0, w, h, radius, radius, paint);

        float thumbR = radius - Ui.dpF(getContext(), 3);
        float left = Ui.dpF(getContext(), 3) + thumbR;
        float right = w - Ui.dpF(getContext(), 3) - thumbR;
        float cx = left + (right - left) * thumb;
        float cy = h / 2f;

        paint.setColor(0x26000000);
        canvas.drawCircle(cx, cy + Ui.dpF(getContext(), 1), thumbR, paint);
        paint.setColor(tc.dark ? 0xFFF8FAFC : 0xFFFFFFFF);
        canvas.drawCircle(cx, cy, thumbR, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            performClick();
            setChecked(!checked, true);
            return true;
        }
        return action == MotionEvent.ACTION_CANCEL || super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
        }
        super.onDetachedFromWindow();
    }
}