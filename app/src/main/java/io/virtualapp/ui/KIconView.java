package io.virtualapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Minimalist 24x24 geometric vector line-art icons (matching KongyeReader's round-cap stroke style).
 * Completely eliminates system color emojis for a cohesive, modern aesthetic.
 */
public final class KIconView extends View {

    public enum Type {
        PIN,
        PIN_FILLED,
        HEART,
        HEART_FILLED,
        PLUS,
        MINUS,
        SEARCH,
        BACK,
        CLOSE,
        MORE,
        CHEVRON_RIGHT,
        CHEVRON_DOWN,
        LAYERS,
        TARGET,
        CHECK,
        TRASH,
        REFRESH,
        COPY,
        EDIT,
        COMPASS,
        SETTINGS,
        PORTAL,
        BELL,
        SHIELD,
        PLAY,
        PLAY_FILLED,
        PAUSE,
        INFO,
        SPARK,
        SUN,
        MOON,
        CLOUD,
        FOLDER,
        DOWNLOAD,
        HISTORY,
        EXTERNAL_LINK,
        GITHUB
    }

    // These two 24-unit paths are immutable after construction. Only the canvas scales.
    private static final Path SETTINGS_OUTLINE = createSettingsOutline();
    private static final Path CRESCENT = createCrescent();

    private static Path createSettingsOutline() {
        Path path = new Path();
        // Sleek ColorOS / modern Chinese UI Settings icon:
        // Smooth quadratic-filleted rounded hexagon + crisp center ring (zero spiky rays!)
        float cx = 12f;
        float cy = 12f;
        float r = 8.9f;
        float[] vx = new float[6];
        float[] vy = new float[6];
        for (int i = 0; i < 6; i++) {
            double rad = Math.toRadians(-90.0 + i * 60.0);
            vx[i] = cx + (float) (r * Math.cos(rad));
            vy[i] = cy + (float) (r * Math.sin(rad));
        }
        float t = 0.23f;
        for (int i = 0; i < 6; i++) {
            int next = (i + 1) % 6;
            int next2 = (i + 2) % 6;
            float sx = vx[i] + (vx[next] - vx[i]) * t;
            float sy = vy[i] + (vy[next] - vy[i]) * t;
            float ex = vx[i] + (vx[next] - vx[i]) * (1f - t);
            float ey = vy[i] + (vy[next] - vy[i]) * (1f - t);
            float nsx = vx[next] + (vx[next2] - vx[next]) * t;
            float nsy = vy[next] + (vy[next2] - vy[next]) * t;
            if (i == 0) {
                path.moveTo(sx, sy);
            }
            path.lineTo(ex, ey);
            path.quadTo(vx[next], vy[next], nsx, nsy);
        }
        path.close();
        return path;
    }

    private static Path createCrescent() {
        // Mathematically exact geometric filled crescent + delicate 4-point sparkle star
        Path outer = new Path();
        outer.addCircle(11.3f, 12.6f, 7.1f, Path.Direction.CW);
        Path cutout = new Path();
        cutout.addCircle(15.2f, 8.9f, 5.9f, Path.Direction.CW);
        outer.op(cutout, Path.Op.DIFFERENCE);
        return outer;
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private Type type;
    private int color;
    private float strokeWidthDp = 2.0f;

    public KIconView(Context context, Type type, int color) {
        super(context);
        this.type = type;
        this.color = color;
    }

    public void setIcon(Type type, int color) {
        this.type = type;
        this.color = color;
        invalidate();
    }

    public void setStrokeWidthDp(float dp) {
        this.strokeWidthDp = dp;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || type == null) return;

        float scale = Math.min(w, h) / 24f;
        int save = canvas.save();
        canvas.translate((w - 24f * scale) / 2f, (h - 24f * scale) / 2f);
        canvas.scale(scale, scale);

        paint.reset();
        paint.setAntiAlias(true);
        paint.setColor(color);
        paint.setStrokeWidth(strokeWidthDp);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        path.reset();

        switch (type) {
            case PIN: {
                oval.set(5.5f, 3.2f, 18.5f, 16.2f);
                path.arcTo(oval, 145f, 250f, true);
                path.quadTo(15.2f, 16.5f, 12f, 20.8f);
                path.quadTo(8.8f, 16.5f,
                        12f + (float) (6.5f * Math.cos(Math.toRadians(145))),
                        9.7f + (float) (6.5f * Math.sin(Math.toRadians(145))));
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawCircle(12f, 9.7f, 2.3f, paint);
                break;
            }
            case PIN_FILLED: {
                oval.set(5.5f, 3.2f, 18.5f, 16.2f);
                path.arcTo(oval, 145f, 250f, true);
                path.quadTo(15.2f, 16.5f, 12f, 20.8f);
                path.quadTo(8.8f, 16.5f,
                        12f + (float) (6.5f * Math.cos(Math.toRadians(145))),
                        9.7f + (float) (6.5f * Math.sin(Math.toRadians(145))));
                path.close();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                paint.setColor(0xFFFFFFFF);
                canvas.drawCircle(12f, 9.5f, 2.4f, paint);
                break;
            }
            case HEART:
            case HEART_FILLED: {
                path.moveTo(12f, 20.2f);
                path.cubicTo(12f, 20.2f, 3.5f, 14.8f, 3.5f, 9.0f);
                path.cubicTo(3.5f, 5.9f, 5.9f, 3.8f, 8.6f, 3.8f);
                path.cubicTo(10.3f, 3.8f, 11.4f, 4.7f, 12f, 5.8f);
                path.cubicTo(12.6f, 4.7f, 13.7f, 3.8f, 15.4f, 3.8f);
                path.cubicTo(18.1f, 3.8f, 20.5f, 5.9f, 20.5f, 9.0f);
                path.cubicTo(20.5f, 14.8f, 12f, 20.2f, 12f, 20.2f);
                path.close();
                if (type == Type.HEART_FILLED) {
                    paint.setStyle(Paint.Style.FILL);
                }
                canvas.drawPath(path, paint);
                break;
            }
            case PLUS: {
                canvas.drawLine(12f, 5f, 12f, 19f, paint);
                canvas.drawLine(5f, 12f, 19f, 12f, paint);
                break;
            }
            case MINUS: {
                canvas.drawLine(5.5f, 12f, 18.5f, 12f, paint);
                break;
            }
            case SEARCH: {
                canvas.drawCircle(10.8f, 10.8f, 6.2f, paint);
                canvas.drawLine(15.5f, 15.5f, 20f, 20f, paint);
                break;
            }
            case BACK: {
                path.moveTo(15f, 5f);
                path.lineTo(8f, 12f);
                path.lineTo(15f, 19f);
                canvas.drawPath(path, paint);
                break;
            }
            case CHEVRON_RIGHT: {
                path.moveTo(9.5f, 6.5f);
                path.lineTo(15f, 12f);
                path.lineTo(9.5f, 17.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case CHEVRON_DOWN: {
                path.moveTo(6.5f, 9.5f);
                path.lineTo(12f, 15f);
                path.lineTo(17.5f, 9.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case CLOSE: {
                canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, paint);
                canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, paint);
                break;
            }
            case MORE: {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(6f, 12f, 1.7f, paint);
                canvas.drawCircle(12f, 12f, 1.7f, paint);
                canvas.drawCircle(18f, 12f, 1.7f, paint);
                break;
            }
            case LAYERS: {
                path.moveTo(12f, 4f);
                path.lineTo(20.5f, 8.5f);
                path.lineTo(12f, 13f);
                path.lineTo(3.5f, 8.5f);
                path.close();
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(3.5f, 13f);
                path.lineTo(12f, 17.5f);
                path.lineTo(20.5f, 13f);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(3.5f, 17f);
                path.lineTo(12f, 21f);
                path.lineTo(20.5f, 17f);
                canvas.drawPath(path, paint);
                break;
            }
            case TARGET: {
                canvas.drawCircle(12f, 12f, 6.2f, paint);
                canvas.drawLine(12f, 2.8f, 12f, 5.8f, paint);
                canvas.drawLine(12f, 18.2f, 12f, 21.2f, paint);
                canvas.drawLine(2.8f, 12f, 5.8f, 12f, paint);
                canvas.drawLine(18.2f, 12f, 21.2f, 12f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 12f, 1.8f, paint);
                break;
            }
            case CHECK: {
                paint.setStrokeWidth(2.4f);
                path.moveTo(5.2f, 12.5f);
                path.lineTo(10f, 17.2f);
                path.lineTo(19f, 7.2f);
                canvas.drawPath(path, paint);
                break;
            }
            case TRASH: {
                canvas.drawLine(4.5f, 7f, 19.5f, 7f, paint);
                path.moveTo(9.2f, 7f);
                path.lineTo(9.2f, 4.5f);
                path.lineTo(14.8f, 4.5f);
                path.lineTo(14.8f, 7f);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(6.8f, 7f);
                path.lineTo(7.8f, 19.8f);
                path.lineTo(16.2f, 19.8f);
                path.lineTo(17.2f, 7f);
                canvas.drawPath(path, paint);
                break;
            }
            case REFRESH: {
                oval.set(5f, 5f, 19f, 19f);
                path.arcTo(oval, 35f, 285f, true);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(19f, 4.8f);
                path.lineTo(19f, 9f);
                path.lineTo(14.8f, 9f);
                canvas.drawPath(path, paint);
                break;
            }
            case COPY: {
                oval.set(8.5f, 8.5f, 19.5f, 19.5f);
                canvas.drawRoundRect(oval, 2.5f, 2.5f, paint);
                path.moveTo(15.5f, 8.5f);
                path.lineTo(15.5f, 6.5f);
                path.quadTo(15.5f, 4.5f, 13.5f, 4.5f);
                path.lineTo(6.5f, 4.5f);
                path.quadTo(4.5f, 4.5f, 4.5f, 6.5f);
                path.lineTo(4.5f, 13.5f);
                path.quadTo(4.5f, 15.5f, 6.5f, 15.5f);
                path.lineTo(8.5f, 15.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case EDIT: {
                path.moveTo(4.5f, 19.5f);
                path.lineTo(8.5f, 19.5f);
                path.lineTo(19f, 9f);
                path.lineTo(15f, 5f);
                path.lineTo(4.5f, 15.5f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case COMPASS: {
                canvas.drawCircle(12f, 12f, 8.2f, paint);
                path.moveTo(15.2f, 8.8f);
                path.lineTo(13.4f, 13.4f);
                path.lineTo(8.8f, 15.2f);
                path.lineTo(10.6f, 10.6f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case SETTINGS: {
                canvas.drawPath(SETTINGS_OUTLINE, paint);
                canvas.drawCircle(12f, 12f, 2.85f, paint);
                break;
            }
            case PORTAL: {
                // Miniature ajar Anywhere Door frame + perspective open door leaf
                oval.set(5.5f, 3.5f, 18.5f, 20.5f);
                canvas.drawRoundRect(oval, 2.2f, 2.2f, paint);
                path.moveTo(6.2f, 4.2f);
                path.lineTo(12.2f, 6.4f);
                path.lineTo(12.2f, 17.6f);
                path.lineTo(6.2f, 19.8f);
                path.close();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                break;
            }
            case BELL: {
                path.moveTo(18f, 16f);
                path.lineTo(6f, 16f);
                path.quadTo(7.2f, 14.5f, 7.2f, 10.5f);
                oval.set(7.2f, 5.2f, 16.8f, 14.8f);
                path.arcTo(oval, 180f, 180f, false);
                path.quadTo(16.8f, 14.5f, 18f, 16f);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(12f, 3.6f, 12f, 5.2f, paint);
                oval.set(10.2f, 16.2f, 13.8f, 19.6f);
                canvas.drawArc(oval, 15f, 150f, false, paint);
                break;
            }
            case SHIELD: {
                path.moveTo(12f, 3.5f);
                path.lineTo(19f, 6.5f);
                path.lineTo(19f, 11.8f);
                path.quadTo(19f, 17.5f, 12f, 20.5f);
                path.quadTo(5f, 17.5f, 5f, 11.8f);
                path.lineTo(5f, 6.5f);
                path.close();
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(9.2f, 12.2f);
                path.lineTo(11.2f, 14.2f);
                path.lineTo(15.2f, 10.0f);
                canvas.drawPath(path, paint);
                break;
            }
            case PLAY: {
                path.moveTo(8.5f, 6.2f);
                path.lineTo(18.2f, 12f);
                path.lineTo(8.5f, 17.8f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case PLAY_FILLED: {
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(8.2f, 5.6f);
                path.quadTo(8.2f, 5.0f, 8.9f, 5.4f);
                path.lineTo(19.0f, 11.4f);
                path.quadTo(19.7f, 12.0f, 19.0f, 12.6f);
                path.lineTo(8.9f, 18.6f);
                path.quadTo(8.2f, 19.0f, 8.2f, 18.4f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case PAUSE: {
                paint.setStyle(Paint.Style.FILL);
                oval.set(6.2f, 5.4f, 10.6f, 18.6f);
                canvas.drawRoundRect(oval, 1.5f, 1.5f, paint);
                oval.set(13.4f, 5.4f, 17.8f, 18.6f);
                canvas.drawRoundRect(oval, 1.5f, 1.5f, paint);
                break;
            }
            case INFO: {
                canvas.drawCircle(12f, 12f, 8.5f, paint);
                canvas.drawLine(12f, 11.2f, 12f, 16.2f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 7.8f, 1.2f, paint);
                break;
            }
            case SPARK: {
                paint.setStrokeWidth(2.6f);
                canvas.drawLine(5f, 14f, 11.5f, 4f, paint);
                canvas.drawLine(11f, 19.5f, 19f, 10f, paint);
                break;
            }
            case SUN: {
                // Sleek modern solid solar core + 8 soft pill-dot rays (Apple / ColorOS style)
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 12f, 4.7f, paint);
                for (int i = 0; i < 8; i++) {
                    double rad = Math.toRadians(i * 45.0);
                    float c = (float) Math.cos(rad);
                    float s = (float) Math.sin(rad);
                    canvas.drawCircle(12f + c * 8.4f, 12f + s * 8.4f, 1.25f, paint);
                }
                break;
            }
            case MOON: {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(CRESCENT, paint);

                // Tiny 4-point north star nestled inside the crescent curve
                float sx = 17.5f, sy = 6.7f, sr = 2.25f, si = sr * 0.28f;
                path.reset();
                path.moveTo(sx, sy - sr);
                path.lineTo(sx + si, sy - si);
                path.lineTo(sx + sr, sy);
                path.lineTo(sx + si, sy + si);
                path.lineTo(sx, sy + sr);
                path.lineTo(sx - si, sy + si);
                path.lineTo(sx - sr, sy);
                path.lineTo(sx - si, sy - si);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case CLOUD: {
                path.moveTo(7.2f, 18.2f);
                path.lineTo(17.2f, 18.2f);
                path.cubicTo(19.6f, 18.2f, 21.0f, 16.5f, 21.0f, 14.4f);
                path.cubicTo(21.0f, 12.4f, 19.5f, 10.9f, 17.6f, 10.7f);
                path.cubicTo(17.0f, 7.5f, 14.2f, 5.5f, 11.2f, 5.8f);
                path.cubicTo(8.5f, 6.0f, 6.5f, 8.1f, 6.3f, 10.8f);
                path.cubicTo(4.3f, 11.2f, 3.0f, 12.9f, 3.0f, 14.8f);
                path.cubicTo(3.0f, 16.8f, 4.8f, 18.2f, 7.2f, 18.2f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case FOLDER: {
                path.moveTo(3.8f, 7.5f);
                path.lineTo(3.8f, 17.8f);
                path.quadTo(3.8f, 19.5f, 5.5f, 19.5f);
                path.lineTo(18.5f, 19.5f);
                path.quadTo(20.2f, 19.5f, 20.2f, 17.8f);
                path.lineTo(20.2f, 9.5f);
                path.quadTo(20.2f, 7.8f, 18.5f, 7.8f);
                path.lineTo(11.6f, 7.8f);
                path.lineTo(9.6f, 5.5f);
                path.lineTo(5.5f, 5.5f);
                path.quadTo(3.8f, 5.5f, 3.8f, 7.5f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case DOWNLOAD: {
                canvas.drawLine(12f, 4.2f, 12f, 15.2f, paint);
                path.moveTo(7.8f, 11.2f);
                path.lineTo(12f, 15.4f);
                path.lineTo(16.2f, 11.2f);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(4.6f, 16.5f);
                path.lineTo(4.6f, 18.2f);
                path.quadTo(4.6f, 19.6f, 6.2f, 19.6f);
                path.lineTo(17.8f, 19.6f);
                path.quadTo(19.4f, 19.6f, 19.4f, 18.2f);
                path.lineTo(19.4f, 16.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case HISTORY: {
                oval.set(4.4f, 4.4f, 19.6f, 19.6f);
                canvas.drawArc(oval, -140f, 305f, false, paint);
                path.moveTo(4.2f, 6.2f);
                path.lineTo(4.6f, 10.0f);
                path.lineTo(8.3f, 9.2f);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(12f, 8.2f);
                path.lineTo(12f, 12.2f);
                path.lineTo(15.2f, 14.0f);
                canvas.drawPath(path, paint);
                break;
            }
            case EXTERNAL_LINK: {
                path.moveTo(13.8f, 4.6f);
                path.lineTo(19.4f, 4.6f);
                path.lineTo(19.4f, 10.2f);
                canvas.drawPath(path, paint);
                canvas.drawLine(11.4f, 12.6f, 19.2f, 4.8f, paint);
                path.reset();
                path.moveTo(17.4f, 13.6f);
                path.lineTo(17.4f, 17.8f);
                path.quadTo(17.4f, 19.4f, 15.8f, 19.4f);
                path.lineTo(6.2f, 19.4f);
                path.quadTo(4.6f, 19.4f, 4.6f, 17.8f);
                path.lineTo(4.6f, 8.2f);
                path.quadTo(4.6f, 6.6f, 6.2f, 6.6f);
                path.lineTo(10.4f, 6.6f);
                canvas.drawPath(path, paint);
                break;
            }
            case GITHUB: {
                // Standard 24x24 GitHub Octocat mark
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(12.0f, 2.2f);
                path.cubicTo(6.48f, 2.2f, 2.0f, 6.72f, 2.0f, 12.28f);
                path.cubicTo(2.0f, 16.73f, 4.87f, 20.51f, 8.84f, 21.84f);
                path.cubicTo(9.34f, 21.93f, 9.52f, 21.62f, 9.52f, 21.35f);
                path.cubicTo(9.52f, 21.11f, 9.51f, 20.47f, 9.51f, 19.63f);
                path.cubicTo(6.73f, 20.24f, 6.14f, 18.28f, 6.14f, 18.28f);
                path.cubicTo(5.68f, 17.12f, 5.03f, 16.81f, 5.03f, 16.81f);
                path.cubicTo(4.12f, 16.19f, 5.10f, 16.20f, 5.10f, 16.20f);
                path.cubicTo(6.10f, 16.27f, 6.63f, 17.24f, 6.63f, 17.24f);
                path.cubicTo(7.52f, 18.78f, 8.97f, 18.33f, 9.54f, 18.08f);
                path.cubicTo(9.63f, 17.43f, 9.89f, 16.99f, 10.17f, 16.74f);
                path.cubicTo(7.95f, 16.49f, 5.62f, 15.62f, 5.62f, 11.77f);
                path.cubicTo(5.62f, 10.67f, 6.01f, 9.78f, 6.65f, 9.08f);
                path.cubicTo(6.55f, 8.83f, 6.20f, 7.80f, 6.75f, 6.42f);
                path.cubicTo(6.75f, 6.42f, 7.59f, 6.15f, 9.50f, 7.45f);
                path.cubicTo(10.30f, 7.23f, 11.15f, 7.12f, 12.00f, 7.11f);
                path.cubicTo(12.85f, 7.12f, 13.70f, 7.23f, 14.50f, 7.45f);
                path.cubicTo(16.41f, 6.15f, 17.25f, 6.42f, 17.25f, 6.42f);
                path.cubicTo(17.80f, 7.80f, 17.45f, 8.83f, 17.35f, 9.08f);
                path.cubicTo(17.99f, 9.78f, 18.38f, 10.67f, 18.38f, 11.77f);
                path.cubicTo(18.38f, 15.63f, 16.04f, 16.48f, 13.82f, 16.73f);
                path.cubicTo(14.18f, 17.04f, 14.50f, 17.65f, 14.50f, 18.59f);
                path.cubicTo(14.50f, 19.93f, 14.49f, 21.02f, 14.49f, 21.35f);
                path.cubicTo(14.49f, 21.62f, 14.67f, 21.94f, 15.18f, 21.84f);
                path.cubicTo(19.14f, 20.51f, 22.0f, 16.73f, 22.0f, 12.28f);
                path.cubicTo(22.0f, 6.72f, 17.52f, 2.2f, 12.0f, 2.2f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
        }
        canvas.restoreToCount(save);
    }
}
