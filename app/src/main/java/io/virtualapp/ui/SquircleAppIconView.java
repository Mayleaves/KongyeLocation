package io.virtualapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * Renders any app icon Drawable clipped smoothly inside a continuous-curvature iOS/Kongye squircle
 * with a clean white backing and an ultra-subtle hairline rim so square/irregular icons look uniform.
 */
public final class SquircleAppIconView extends View {

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Path clipPath;
    private int lastW = -1;
    private int lastH = -1;
    private Drawable iconDrawable;
    private float cornerRadiusDp = 13.5f;

    public SquircleAppIconView(Context context) {
        super(context);
        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(0xFFFFFFFF);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setColor(0x10000000);
        rimPaint.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density * 0.6f));
    }

    public void setCornerRadiusDp(float dp) {
        this.cornerRadiusDp = dp;
        lastW = -1;
        invalidate();
    }

    public void setAppIcon(Drawable drawable) {
        this.iconDrawable = drawable;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (clipPath == null || w != lastW || h != lastH) {
            float rPx = UiKit.dp(getContext(), cornerRadiusDp);
            clipPath = UiKit.buildSmoothSquirclePath(w, h, rPx, false);
            lastW = w;
            lastH = h;
        }

        canvas.drawPath(clipPath, bgPaint);

        if (iconDrawable != null) {
            int save = canvas.save();
            canvas.clipPath(clipPath);
            iconDrawable.setBounds(0, 0, w, h);
            iconDrawable.draw(canvas);
            canvas.restoreToCount(save);
        }

        canvas.drawPath(clipPath, rimPaint);
    }
}
