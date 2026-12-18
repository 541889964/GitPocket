package com.gitpocket.app.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import com.gitpocket.app.core.ThemeColors;

import java.util.ArrayList;
import java.util.List;

/** Slow drifting aurora blobs behind the glass surfaces. Pauses when detached or hidden. */
public class AuroraBackgroundView extends View {
    private static final class Blob {
        float fx;
        float fy;
        float phase;
        float scale;
        int color;
        float radius;
        RadialGradient shader;
        final Matrix matrix = new Matrix();
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    }

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader baseShader;
    private final List<Blob> blobs = new ArrayList<>();
    private boolean darkMode;
    private boolean ticking;
    private boolean visible = true;
    private float time;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!ticking) {
                return;
            }
            time += 0.012f;
            invalidate();
            postDelayed(this, 48L);
        }
    };

    public AuroraBackgroundView(Context context) {
        this(context, null);
    }

    public AuroraBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuild(w, h);
    }

    private void rebuild(int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        darkMode = ThemeColors.isDark(getContext());
        int top = darkMode ? 0xFF070B14 : 0xFFF7FAFF;
        int bottom = darkMode ? 0xFF0B1020 : 0xFFEEF3FE;
        baseShader = new LinearGradient(0, 0, 0, h, top, bottom, Shader.TileMode.CLAMP);
        basePaint.setShader(baseShader);

        blobs.clear();
        float max = Math.max(w, h);
        if (!darkMode) {
            addBlob(-0.08f, 0.02f, 0f, 0.76f, 0x668FBEFF, max);
            addBlob(0.86f, 0.10f, 1.7f, 0.68f, 0x66C4B5FD, max);
            addBlob(0.02f, 0.62f, 3.1f, 0.62f, 0x66A7F3D0, max);
            addBlob(0.82f, 0.82f, 4.4f, 0.58f, 0x55FBCFE8, max);
        } else {
            addBlob(-0.10f, 0.00f, 0f, 0.80f, 0x552F5BD0, max);
            addBlob(0.88f, 0.12f, 1.7f, 0.72f, 0x553B2A8C, max);
            addBlob(0.00f, 0.64f, 3.1f, 0.66f, 0x55115E59, max);
            addBlob(0.86f, 0.86f, 4.4f, 0.60f, 0x553B1D4E, max);
        }
    }

    private void addBlob(float fx, float fy, float phase, float scale, int color, float max) {
        Blob b = new Blob();
        b.fx = fx;
        b.fy = fy;
        b.phase = phase;
        b.scale = scale;
        b.color = color;
        b.radius = max * scale * 0.72f;
        int edge = color & 0x00FFFFFF;
        b.shader = new RadialGradient(0, 0, b.radius, color, edge, Shader.TileMode.CLAMP);
        b.paint.setShader(b.shader);
        blobs.add(b);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (baseShader == null || darkMode != ThemeColors.isDark(getContext())) {
            rebuild(getWidth(), getHeight());
        }
        canvas.drawRect(0, 0, w, h, basePaint);
        for (Blob b : blobs) {
            float cx = w * b.fx + (float) Math.sin(time + b.phase) * w * 0.10f;
            float cy = h * b.fy + (float) Math.cos(time * 0.8f + b.phase) * h * 0.055f;
            b.matrix.setTranslate(cx, cy);
            b.shader.setLocalMatrix(b.matrix);
            canvas.drawCircle(cx, cy, b.radius, b.paint);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        visible = getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE;
        updateTicking();
    }

    @Override
    protected void onDetachedFromWindow() {
        visible = false;
        updateTicking();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == this) {
            visible = visibility == VISIBLE && getWindowVisibility() == VISIBLE;
            updateTicking();
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        visible = visibility == VISIBLE && getVisibility() == VISIBLE;
        updateTicking();
    }

    private void updateTicking() {
        boolean shouldRun = visible && isAttachedToWindow() && getVisibility() == VISIBLE
                && getWindowVisibility() == VISIBLE;
        if (shouldRun && !ticking) {
            ticking = true;
            postDelayed(ticker, 48L);
        } else if (!shouldRun && ticking) {
            ticking = false;
            removeCallbacks(ticker);
        }
    }
}