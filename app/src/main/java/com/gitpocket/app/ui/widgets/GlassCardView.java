package com.gitpocket.app.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;

import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;

/**
 * Translucent rounded card with a top sheen and hairline rim. It fakes frosted
 * glass the reliable way: layered translucency + edge light on top of the aurora.
 */
public class GlassCardView extends LinearLayout {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader sheenShader;
    private float radiusPx;
    private boolean strong;

    public GlassCardView(Context context) {
        this(context, null);
    }

    public GlassCardView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        radiusPx = Ui.dpF(context, 26);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Ui.dpF(context, 1));
        setElevation(Ui.dp(context, 5));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        setClipToOutline(false);
    }

    public void setStrong(boolean strong) {
        this.strong = strong;
        invalidate();
    }

    public void setCornerRadiusDp(float radiusDp) {
        radiusPx = Ui.dpF(getContext(), radiusDp);
        invalidateOutline();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        ThemeColors tc = ThemeColors.get(getContext());
        sheenShader = new LinearGradient(0, 0, 0, Math.max(1f, Math.min(h, Ui.dpF(getContext(), 120))),
                tc.dark ? 0x22FFFFFF : 0x70FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        ThemeColors tc = ThemeColors.get(getContext());
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        fillPaint.setShader(null);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(strong ? tc.glassFillStrong : tc.glassFill);
        canvas.drawRoundRect(0, 0, w, h, radiusPx, radiusPx, fillPaint);

        if (sheenShader != null) {
            sheenPaint.setShader(sheenShader);
            canvas.drawRoundRect(0, 0, w, h, radiusPx, radiusPx, sheenPaint);
            sheenPaint.setShader(null);
        }

        strokePaint.setColor(tc.glassStroke);
        float inset = strokePaint.getStrokeWidth() / 2f;
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, radiusPx, radiusPx, strokePaint);
    }
}