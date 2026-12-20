package io.virtualapp.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

import io.virtualapp.ui.UiKit;

/**
 * Option D Minimalist Faceted Star Pin ("星芒折角针") Emblem:
 * - Dark Mode: #151827 -> #201D2F dark navy squircle + champagne/coral pin + #181B2B hole + cream star
 * - Light Mode: Pure #FFFFFF white squircle + sunlit peach/coral pin + #FFFFFF hole + coral star
 */
public final class KongyeLogoView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Path clipPath;
    private final Path pinClip = new Path();
    private final Path starPath = new Path();

    private float sx, sy;
    private boolean lastDark = true;
    private LinearGradient bgGrad;
    private LinearGradient leftFacetGrad;

    public KongyeLogoView(Context context) {
        super(context);
    }

    public void setPulsePhase(float ignored) {
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;

        sx = w / 108f;
        sy = h / 108f;
        clipPath = UiKit.buildSmoothSquirclePath(w, h, Math.min(w, h) * 0.27f, false);
        pinClip.reset();
        pinClip.moveTo(54f * sx, 30.5f * sy);
        pinClip.cubicTo(44.2f * sx, 30.5f * sy, 36.8f * sx, 38.0f * sy, 36.8f * sx, 47.4f * sy);
        pinClip.cubicTo(36.8f * sx, 58.1f * sy, 54f * sx, 77.2f * sy, 54f * sx, 77.2f * sy);
        pinClip.cubicTo(54f * sx, 77.2f * sy, 71.2f * sx, 58.1f * sy, 71.2f * sx, 47.4f * sy);
        pinClip.cubicTo(71.2f * sx, 38.0f * sy, 63.8f * sx, 30.5f * sy, 54f * sx, 30.5f * sy);
        pinClip.close();

        starPath.reset();
        starPath.moveTo(54f * sx, 42.0f * sy);
        starPath.lineTo(55.35f * sx, 46.05f * sy);
        starPath.lineTo(59.4f * sx, 47.4f * sy);
        starPath.lineTo(55.35f * sx, 48.75f * sy);
        starPath.lineTo(54f * sx, 52.8f * sy);
        starPath.lineTo(52.65f * sx, 48.75f * sy);
        starPath.lineTo(48.6f * sx, 47.4f * sy);
        starPath.lineTo(52.65f * sx, 46.05f * sy);
        starPath.close();
        updateThemeShaders(UiKit.isDark());
    }

    private void updateThemeShaders(boolean dark) {
        lastDark = dark;
        bgGrad = dark
                ? new LinearGradient(22f * sx, 16f * sy, 86f * sx, 92f * sy,
                0xFF151827, 0xFF201D2F, Shader.TileMode.CLAMP)
                : null;
        leftFacetGrad = new LinearGradient(45f * sx, 31f * sy, 45f * sx, 77f * sy,
                dark ? 0xFFFDE8B8 : 0xFFFAC898,
                dark ? 0xFFEB8064 : 0xFFE8745A,
                Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        boolean dark = UiKit.isDark();
        if (dark != lastDark) updateThemeShaders(dark);

        int save = canvas.save();
        canvas.clipPath(clipPath);

        paint.setStyle(Paint.Style.FILL);
        if (dark) {
            paint.setShader(bgGrad);
            canvas.drawRect(0f, 0f, w, h, paint);
            paint.setShader(null);
        } else {
            paint.setColor(0xFFFFFFFF);
            canvas.drawRect(0f, 0f, w, h, paint);
        }

        int pinSave = canvas.save();
        canvas.clipPath(pinClip);
        paint.setColor(dark ? 0xFFD95F53 : 0xFFD45348);
        canvas.drawRect(34f * sx, 29f * sy, 74f * sx, 79f * sy, paint);

        paint.setShader(leftFacetGrad);
        canvas.drawRect(34f * sx, 29f * sy, 54f * sx, 79f * sy, paint);
        paint.setShader(null);
        canvas.restoreToCount(pinSave);

        paint.setColor(dark ? 0xFF181B2B : 0xFFFFFFFF);
        canvas.drawCircle(54f * sx, 47.4f * sy, 8.2f * sx, paint);

        paint.setColor(dark ? 0xFFFFF7E6 : 0xFFD45348);
        canvas.drawPath(starPath, paint);

        canvas.restoreToCount(save);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, sx * 1.5f));
        paint.setColor(dark ? 0x26FFF0E0 : 0xFFE5E8F0);
        canvas.drawPath(clipPath, paint);
    }
}
