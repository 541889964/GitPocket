package com.gitpocket.app.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Vector-drawn brand mark: a git branch with three nodes on a violet-blue-cyan tile. */
public class BrandMarkView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path branchPath = new Path();
    private Shader tileShader;

    public BrandMarkView(Context context) {
        this(context, null);
    }

    public BrandMarkView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        tileShader = new LinearGradient(0, 0, w, h,
                new int[]{0xFF7C3AED, 0xFF2563EB, 0xFF06B6D4},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        float s = w / 44f;
        branchPath.reset();
        branchPath.moveTo(14.5f * s, 13.5f * s);
        branchPath.lineTo(14.5f * s, 30.5f * s);
        branchPath.moveTo(14.5f * s, 24f * s);
        branchPath.cubicTo(14.5f * s, 18.5f * s, 29.5f * s, 22.5f * s, 29.5f * s, 16.8f * s);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float s = w / 44f;
        float radius = w * 0.30f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(tileShader);
        canvas.drawRoundRect(0, 0, w, h, radius, radius, paint);
        paint.setShader(null);

        // Subtle glossy highlight along the top-left corner.
        paint.setColor(0x26FFFFFF);
        canvas.drawCircle(w * 0.24f, h * 0.16f, w * 0.34f, paint);

        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f * s);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(branchPath, paint);

        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(14.5f * s, 10.5f * s, 3.3f * s, paint);
        canvas.drawCircle(14.5f * s, 33.5f * s, 3.3f * s, paint);
        canvas.drawCircle(29.5f * s, 13.5f * s, 3.3f * s, paint);
    }
}