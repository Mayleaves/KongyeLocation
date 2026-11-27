package io.virtualapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Custom Geometric-Ming Display Wordmark for "空叶定位":
 * - Slender Songti horizontal bars with triangular serif terminals + architectural vertical stems
 * - Signature brand details: 4-point star-spark crown on "空" + miniature Anywhere Door portal in "叶"
 * - Smooth champagne-ivory to warm-sand vertical gradient
 */
public final class KongyeWordmarkView extends View {

    private static final float GLYPH_BOX = 100f;
    private static final float GLYPH_STEP = 104f;
    private static final float TOTAL_UNITS_W = GLYPH_STEP * 3f + GLYPH_BOX; // 412 units wide x 100 units tall

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float[] lx = new float[19];
    private final float[] ly = new float[19];
    private final float[] rx = new float[19];
    private final float[] ry = new float[19];

    private int lastH = -1;
    private boolean lastDark = true;
    private LinearGradient ivoryShader;

    public KongyeWordmarkView(Context context) {
        super(context);
        setContentDescription("空叶定位");
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int defaultH = UiKit.dp(getContext(), 31);
        int h = resolveSize(defaultH, heightMeasureSpec);
        int desiredW = Math.round(h * (TOTAL_UNITS_W / GLYPH_BOX));
        int w = resolveSize(desiredW, widthMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        drawWordmark(canvas, 0f, 0f, h, 1f);
    }

    /**
     * Static helper so BrandSplashView can also render the exact same custom wordmark centered on canvas.
     */
    public void drawCenteredAt(Canvas canvas, float centerX, float topY, float targetHeightPx, float alpha) {
        float totalW = targetHeightPx * (TOTAL_UNITS_W / GLYPH_BOX);
        drawWordmark(canvas, centerX - totalW / 2f, topY, targetHeightPx, alpha);
    }

    private void drawWordmark(Canvas canvas, float startX, float startY, float heightPx, float alpha) {
        float scale = heightPx / GLYPH_BOX;
        int iAlpha = Math.max(0, Math.min(255, Math.round(255f * alpha)));

        boolean dark = UiKit.isDark();
        int hInt = Math.round(heightPx);
        if (hInt != lastH || dark != lastDark || ivoryShader == null) {
            lastH = hInt;
            lastDark = dark;
            ivoryShader = new LinearGradient(
                    0f, 0f, 0f, heightPx,
                    dark ? 0xFFFFFDF7 : 0xFF181A22,
                    dark ? 0xFFEED7C0 : 0xFF2D3140,
                    Shader.TileMode.CLAMP);
        }

        int coralColor = dark
                ? Color.argb(iAlpha, 244, 158, 128)
                : Color.argb(iAlpha, 223, 110, 91);

        int rootSave = canvas.save();
        canvas.translate(startX, startY);
        canvas.scale(scale, scale);

        // ---------------- 1. 空 ----------------
        int s1 = canvas.save();
        drawStar4(canvas, 50f, 11f, 6.2f, 8.2f, coralColor);
        drawStem(canvas, 18f, 22f, 15f, 36f, 5.8f, iAlpha);
        drawHBar(canvas, 18f, 83f, 23f, 4.1f, 5.0f, iAlpha);
        drawTaperCurve(canvas, 83f, 23f, 81f, 31f, 73f, 37f, 6.2f, 2.0f, iAlpha);
        drawTaperCurve(canvas, 40f, 31f, 32f, 45f, 18f, 54f, 6.0f, 2.0f, iAlpha);
        drawTaperCurve(canvas, 60f, 32f, 70f, 43f, 82f, 52f, 3.4f, 6.6f, iAlpha);
        drawHBar(canvas, 29f, 71f, 58f, 4.1f, 4.6f, iAlpha);
        drawStem(canvas, 50f, 58f, 50f, 86f, 6.0f, iAlpha);
        drawHBar(canvas, 14f, 86f, 87f, 4.5f, 5.8f, iAlpha);
        canvas.restoreToCount(s1);

        // ---------------- 2. 叶 ----------------
        int s2 = canvas.save();
        canvas.translate(GLYPH_STEP, 0f);
        paint.reset();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4.9f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setShader(ivoryShader);
        paint.setAlpha(iAlpha);
        rect.set(14f, 28f, 39.5f, 67.5f);
        canvas.drawRoundRect(rect, 3.2f, 3.2f, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(coralColor);
        canvas.drawCircle(31.8f, 47.8f, 2.6f, paint);

        drawHBar(canvas, 45f, 88f, 45.5f, 4.3f, 5.6f, iAlpha);
        drawTaperCurve(canvas, 67f, 11f, 67f, 54f, 67f, 91f, 6.6f, 3.5f, iAlpha);
        canvas.restoreToCount(s2);

        // ---------------- 3. 定 ----------------
        int s3 = canvas.save();
        canvas.translate(GLYPH_STEP * 2f, 0f);
        drawTaperCurve(canvas, 48f, 9f, 51f, 15f, 52f, 20f, 4.0f, 6.3f, iAlpha);
        drawStem(canvas, 18f, 22f, 15f, 36f, 5.8f, iAlpha);
        drawHBar(canvas, 18f, 83f, 23f, 4.1f, 5.0f, iAlpha);
        drawTaperCurve(canvas, 83f, 23f, 81f, 31f, 73f, 37f, 6.2f, 2.0f, iAlpha);
        drawHBar(canvas, 27f, 73f, 41f, 4.1f, 4.8f, iAlpha);
        drawStem(canvas, 50f, 41f, 50f, 77f, 6.0f, iAlpha);
        drawHBar(canvas, 50f, 74f, 58f, 3.9f, 4.5f, iAlpha);
        drawTaperCurve(canvas, 33f, 51f, 28f, 70f, 14f, 86f, 6.0f, 2.0f, iAlpha);
        drawTaperCurve(canvas, 28f, 65f, 54f, 84f, 88f, 88f, 3.6f, 7.2f, iAlpha);
        canvas.restoreToCount(s3);

        // ---------------- 4. 位 ----------------
        int s4 = canvas.save();
        canvas.translate(GLYPH_STEP * 3f, 0f);
        drawTaperCurve(canvas, 34f, 12f, 25f, 34f, 11f, 53f, 6.4f, 2.2f, iAlpha);
        drawStem(canvas, 25f, 35f, 25f, 90f, 5.9f, iAlpha);
        drawTaperCurve(canvas, 61f, 13f, 64f, 20f, 65f, 26f, 4.0f, 6.3f, iAlpha);
        drawHBar(canvas, 39f, 87f, 33f, 4.1f, 5.0f, iAlpha);
        drawTaperCurve(canvas, 48f, 42f, 53f, 59f, 54f, 74f, 3.5f, 6.0f, iAlpha);
        drawTaperCurve(canvas, 77f, 40f, 72f, 61f, 66f, 81f, 6.2f, 2.3f, iAlpha);
        drawHBar(canvas, 35f, 90f, 86f, 4.5f, 5.8f, iAlpha);
        canvas.restoreToCount(s4);

        canvas.restoreToCount(rootSave);
    }

    private void drawStem(Canvas canvas, float x0, float y0, float x1, float y1, float width, int alpha) {
        paint.reset();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setShader(ivoryShader);
        paint.setAlpha(alpha);
        canvas.drawLine(x0, y0, x1, y1, paint);
        paint.setShader(null);
    }

    private void drawHBar(Canvas canvas, float x0, float x1, float y, float hThick, float serifSize, int alpha) {
        drawStem(canvas, x0, y, x1, y, hThick, alpha);
        if (serifSize > 0f) {
            path.reset();
            path.moveTo(x1 - serifSize * 1.3f, y);
            path.lineTo(x1 - serifSize * 0.2f, y - serifSize);
            path.lineTo(x1 + serifSize * 0.5f, y + hThick * 0.35f);
            path.close();
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(ivoryShader);
            paint.setAlpha(alpha);
            canvas.drawPath(path, paint);
            paint.setShader(null);
        }
    }

    private void drawTaperCurve(Canvas canvas, float x0, float y0, float cx1, float cy1,
                                float x1, float y1, float wStart, float wEnd, int alpha) {
        int steps = 18;
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float inv = 1f - t;
            float px = inv * inv * x0 + 2f * inv * t * cx1 + t * t * x1;
            float py = inv * inv * y0 + 2f * inv * t * cy1 + t * t * y1;
            float dx = 2f * inv * (cx1 - x0) + 2f * t * (x1 - cx1);
            float dy = 2f * inv * (cy1 - y0) + 2f * t * (y1 - cy1);
            float len = Math.max(0.001f, (float) Math.hypot(dx, dy));
            float nx = -dy / len;
            float ny = dx / len;
            float hw = (wStart + (wEnd - wStart) * t) * 0.5f;
            lx[i] = px + nx * hw;
            ly[i] = py + ny * hw;
            rx[i] = px - nx * hw;
            ry[i] = py - ny * hw;
        }
        path.reset();
        path.moveTo(lx[0], ly[0]);
        for (int i = 1; i <= steps; i++) {
            path.lineTo(lx[i], ly[i]);
        }
        for (int i = steps; i >= 0; i--) {
            path.lineTo(rx[i], ry[i]);
        }
        path.close();
        paint.reset();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(ivoryShader);
        paint.setAlpha(alpha);
        canvas.drawPath(path, paint);
        paint.setShader(null);
    }

    private void drawStar4(Canvas canvas, float cx, float cy, float rxS, float ryS, int color) {
        path.reset();
        path.moveTo(cx, cy - ryS);
        path.lineTo(cx + rxS * 0.28f, cy - ryS * 0.28f);
        path.lineTo(cx + rxS, cy);
        path.lineTo(cx + rxS * 0.28f, cy + ryS * 0.28f);
        path.lineTo(cx, cy + ryS);
        path.lineTo(cx - rxS * 0.28f, cy + ryS * 0.28f);
        path.lineTo(cx - rxS, cy);
        path.lineTo(cx - rxS * 0.28f, cy - ryS * 0.28f);
        path.close();
        paint.reset();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }
}
