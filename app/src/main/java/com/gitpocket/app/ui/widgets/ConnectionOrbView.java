package com.gitpocket.app.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

/** Status orb: calm grey when idle, glowing cyan rings and rotating arc when accelerating. */
public class ConnectionOrbView extends View {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final Path boltPath = new Path();
    private Shader coreShader;
    private RadialGradient glowShader;
    private boolean active;
    private boolean looping;
    private boolean visible = true;
    private float anim;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!looping) {
                return;
            }
            anim = (anim + 0.024f) % 1f;
            invalidate();
            postDelayed(this, 33L);
        }
    };

    public ConnectionOrbView(Context context) {
        this(context, null);
    }

    public ConnectionOrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        glowPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        fillPaint.setStyle(Paint.Style.FILL);
        boltPaint.setStyle(Paint.Style.FILL);
    }

    public void setActive(boolean active) {
        if (this.active == active) {
            updateLoop();
            return;
        }
        this.active = active;
        updateLoop();
        invalidate();
    }

    public boolean isActive() {
        return active;
    }

    private void updateLoop() {
        boolean should = active && visible && isAttachedToWindow() && getWindowVisibility() == VISIBLE;
        if (should && !looping) {
            looping = true;
            postDelayed(ticker, 33L);
        } else if (!should && looping) {
            looping = false;
            removeCallbacks(ticker);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        visible = false;
        updateLoop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        visible = visibility == VISIBLE;
        updateLoop();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        ThemeColors tc = ThemeColors.get(getContext());
        float cx = w / 2f;
        float cy = h / 2f;
        coreShader = new LinearGradient(cx - w * 0.25f, cy - h * 0.25f, cx + w * 0.25f, cy + h * 0.25f,
                tc.btnStart, tc.btnEnd, Shader.TileMode.CLAMP);
        glowShader = new RadialGradient(cx, cy, w * 0.5f,
                Ui.alpha(tc.accent, 0.32f), Ui.alpha(tc.accent, 0f), Shader.TileMode.CLAMP);
        glowPaint.setShader(glowShader);
        float s = w / 72f;
        boltPath.reset();
        boltPath.moveTo(3f * s, -15f * s);
        boltPath.lineTo(-9f * s, 2f * s);
        boltPath.lineTo(-1f * s, 2f * s);
        boltPath.lineTo(-5f * s, 15f * s);
        boltPath.lineTo(9f * s, -2f * s);
        boltPath.lineTo(0f, -2f * s);
        boltPath.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        ThemeColors tc = ThemeColors.get(getContext());
        float cx = w / 2f;
        float cy = h / 2f;
        float coreR = w * 0.265f;
        float outerR = w * 0.40f;

        if (active) {
            canvas.drawCircle(cx, cy, w * 0.5f, glowPaint);

            float arcR = w * 0.365f;
            arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeWidth(Math.max(1.5f, w * 0.028f));
            strokePaint.setColor(tc.accent);
            strokePaint.setAlpha(210);
            canvas.drawArc(arcRect, anim * 360f, 78f, false, strokePaint);

            strokePaint.setStrokeCap(Paint.Cap.BUTT);
            strokePaint.setStrokeWidth(Math.max(1.2f, w * 0.02f));
            for (int i = 0; i < 2; i++) {
                float ph = (anim + i * 0.5f) % 1f;
                float pr = coreR + ph * (outerR - coreR);
                strokePaint.setColor(Ui.alpha(tc.accent, (1f - ph) * 0.42f));
                canvas.drawCircle(cx, cy, pr, strokePaint);
            }

            fillPaint.setShader(coreShader);
            canvas.drawCircle(cx, cy, coreR, fillPaint);
            fillPaint.setShader(null);
            fillPaint.setColor(0x33FFFFFF);
            canvas.drawCircle(cx - coreR * 0.25f, cy - coreR * 0.32f, coreR * 0.36f, fillPaint);

            boltPaint.setColor(0xFFFFFFFF);
        } else {
            fillPaint.setShader(null);
            fillPaint.setColor(tc.glassFillStrong);
            canvas.drawCircle(cx, cy, coreR, fillPaint);

            strokePaint.setStrokeCap(Paint.Cap.BUTT);
            strokePaint.setStrokeWidth(Math.max(1.2f, w * 0.028f));
            strokePaint.setColor(tc.glassStroke);
            canvas.drawCircle(cx, cy, coreR, strokePaint);

            // A faint dashed ring hints at "ready".
            strokePaint.setStrokeWidth(Math.max(1.1f, w * 0.02f));
            strokePaint.setColor(Ui.alpha(tc.textTertiary, 0.35f));
            arcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR);
            canvas.save();
            canvas.rotate(-30f, cx, cy);
            for (int i = 0; i < 8; i++) {
                canvas.drawArc(arcRect, i * 45f, 20f, false, strokePaint);
            }
            canvas.restore();

            boltPaint.setColor(tc.textTertiary);
        }

        canvas.save();
        canvas.translate(cx, cy);
        canvas.drawPath(boltPath, boltPaint);
        canvas.restore();
    }
}