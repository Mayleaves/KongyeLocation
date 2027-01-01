package io.virtualapp.home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.virtualapp.ui.UiKit;

/** Local Canvas artwork only: no SVG parser, downloaded assets, bitmap cache or icon library. */
public final class BuiltInIcons {
    public static final class Swatch {
        public final String label;
        public final int color;

        private Swatch(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    private static final List<Swatch> PALETTE = Collections.unmodifiableList(Arrays.asList(
            new Swatch("珊瑚", 0xFFDF6E5B), new Swatch("琥珀", 0xFFD89532),
            new Swatch("绿色", 0xFF38845B), new Swatch("青色", 0xFF287E86),
            new Swatch("蓝色", 0xFF426DB4), new Swatch("紫色", 0xFF8560AD),
            new Swatch("墨色", 0xFF242834), new Swatch("白色", 0xFFFFFFFF)));
    private static final float INSET = 36f;
    private static final float CONTENT_SIZE = AppIcons.SIZE - INSET * 2f;

    private BuiltInIcons() { }

    public static List<Swatch> palette() {
        return PALETTE;
    }

    /** The caller owns and must recycle the returned software bitmap after saving it. */
    public static Bitmap render(IconStyle style) {
        style.validateForSave();
        Bitmap bitmap = Bitmap.createBitmap(AppIcons.SIZE, AppIcons.SIZE, Bitmap.Config.ARGB_8888);
        try {
            draw(new Canvas(bitmap), style, new RectF(0, 0, AppIcons.SIZE, AppIcons.SIZE));
            return bitmap;
        } catch (RuntimeException error) {
            bitmap.recycle();
            throw error;
        }
    }

    /** Preview and persisted PNG share precisely the same 256-unit drawing, without bitmap caching. */
    public static void draw(Canvas canvas, IconStyle style, RectF bounds) {
        if (style == null || bounds.width() <= 0 || bounds.height() <= 0) return;
        int save = canvas.save();
        try {
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(bounds.width() / AppIcons.SIZE, bounds.height() / AppIcons.SIZE);
            canvas.clipRect(0, 0, AppIcons.SIZE, AppIcons.SIZE);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(style.backgroundColor);
            if ((style.backgroundColor >>> 24) != 0) {
                canvas.drawPath(UiKit.buildSmoothSquirclePath(AppIcons.SIZE, AppIcons.SIZE, 56f, false), paint);
            }
            if (style.mode == IconStyle.Mode.TEXT) {
                drawText(canvas, style);
            } else if (style.mode == IconStyle.Mode.PATTERN) {
                canvas.translate(28f, 28f);
                canvas.scale(200f / 24f, 200f / 24f);
                drawPattern(canvas, style.pattern, style.foregroundColor);
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private static void drawText(Canvas canvas, IconStyle style) {
        if (style.text.isEmpty()) return;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        paint.setColor(style.foregroundColor);
        // Apply the foreground tint to color-font glyphs as well as ordinary outline glyphs.
        paint.setColorFilter(new PorterDuffColorFilter(style.foregroundColor, PorterDuff.Mode.SRC_IN));
        paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        Rect glyphs = new Rect();
        float fontSize = 128f;
        float left = 0, right = 0, top = 0, bottom = 0;
        // Ink bounds include overhangs and fallback glyphs; advances preserve internal whitespace.
        // Re-measuring also accounts for rounding/hinting after the first reduction.
        for (int attempt = 0; attempt < 5; attempt++) {
            paint.setTextSize(fontSize);
            paint.getTextBounds(style.text, 0, style.text.length(), glyphs);
            Paint.FontMetrics metrics = paint.getFontMetrics();
            left = Math.min(0f, glyphs.left);
            right = Math.max(paint.measureText(style.text), glyphs.right);
            top = Math.min(metrics.top, glyphs.top);
            bottom = Math.max(metrics.bottom, glyphs.bottom);
            float fit = Math.min(CONTENT_SIZE / Math.max(1f, right - left),
                    CONTENT_SIZE / Math.max(1f, bottom - top));
            if (fit >= 1f || attempt == 4) break;
            fontSize *= fit * 0.96f;
        }
        int save = canvas.save();
        try {
            // A final clip prevents even font-specific emoji/combining marks from crossing the inset.
            canvas.clipRect(INSET, INSET, AppIcons.SIZE - INSET, AppIcons.SIZE - INSET);
            canvas.drawText(style.text, AppIcons.SIZE / 2f - (left + right) / 2f,
                    AppIcons.SIZE / 2f - (top + bottom) / 2f, paint);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private static void drawPattern(Canvas canvas, IconStyle.Pattern pattern, int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        Path path = new Path();
        switch (pattern) {
            case STAR:
                for (int i = 0; i < 10; i++) {
                    double angle = Math.toRadians(-90 + i * 36);
                    float radius = i % 2 == 0 ? 8.7f : 4.1f;
                    float x = 12f + radius * (float) Math.cos(angle);
                    float y = 12f + radius * (float) Math.sin(angle);
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                break;
            case HEART:
                path.moveTo(12f, 20.2f);
                path.cubicTo(10f, 18.8f, 3.5f, 14.8f, 3.5f, 9f);
                path.cubicTo(3.5f, 3.8f, 9.3f, 2.8f, 12f, 6f);
                path.cubicTo(14.7f, 2.8f, 20.5f, 3.8f, 20.5f, 9f);
                path.cubicTo(20.5f, 14.8f, 14f, 18.8f, 12f, 20.2f);
                path.close();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                break;
            case PIN:
                path.moveTo(12f, 21f);
                path.cubicTo(10f, 18.4f, 5f, 13.5f, 5f, 9.5f);
                path.cubicTo(5f, 0.5f, 19f, 0.5f, 19f, 9.5f);
                path.cubicTo(19f, 13.5f, 14f, 18.4f, 12f, 21f);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawCircle(12f, 9.5f, 2.5f, paint);
                break;
            case SHIELD:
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
                path.lineTo(15.2f, 10f);
                canvas.drawPath(path, paint);
                break;
            case SUN:
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 12f, 4.7f, paint);
                for (int i = 0; i < 8; i++) {
                    double angle = Math.toRadians(i * 45);
                    canvas.drawCircle(12f + 8.4f * (float) Math.cos(angle),
                            12f + 8.4f * (float) Math.sin(angle), 1.25f, paint);
                }
                break;
            case MOON:
                path.addCircle(11.3f, 12.6f, 7.1f, Path.Direction.CW);
                Path cutout = new Path();
                cutout.addCircle(15.2f, 8.9f, 5.9f, Path.Direction.CW);
                path.op(cutout, Path.Op.DIFFERENCE);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(17.5f, 4.5f);
                path.lineTo(18.2f, 6f);
                path.lineTo(19.7f, 6.7f);
                path.lineTo(18.2f, 7.4f);
                path.lineTo(17.5f, 8.9f);
                path.lineTo(16.8f, 7.4f);
                path.lineTo(15.3f, 6.7f);
                path.lineTo(16.8f, 6f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            case LEAF:
                path.moveTo(4f, 19.5f);
                path.cubicTo(2.3f, 8f, 10f, 3f, 20f, 3.5f);
                path.cubicTo(20.5f, 14f, 16f, 21f, 4f, 19.5f);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(4f, 19.5f, 15.5f, 8f, paint);
                break;
            case CLOUD:
                path.moveTo(7.2f, 18.2f);
                path.lineTo(17.2f, 18.2f);
                path.cubicTo(22.3f, 18.2f, 22.2f, 11.2f, 17.6f, 10.7f);
                path.cubicTo(17f, 7.5f, 14.2f, 5.5f, 11.2f, 5.8f);
                path.cubicTo(8.5f, 6f, 6.5f, 8.1f, 6.3f, 10.8f);
                path.cubicTo(1.3f, 12f, 2.4f, 18.2f, 7.2f, 18.2f);
                path.close();
                canvas.drawPath(path, paint);
                break;
        }
    }
}
