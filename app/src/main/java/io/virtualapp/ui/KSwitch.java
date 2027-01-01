package io.virtualapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.widget.Switch;

/** Native switch: 56×32dp track, 24dp thumb and a uniform 4dp inside margin. */
public final class KSwitch extends Switch {
    private static final int THUMB_DP = 24;
    private static final int MARGIN_DP = 4;

    public KSwitch(Context context) {
        super(context);
        setTextColor(UiKit.INK);
        setTextSize(15f);
        setMinHeight(UiKit.dp(context, 56));
        setSwitchMinWidth(UiKit.dp(context, 56));
        setSwitchPadding(UiKit.dp(context, 14));
        setShowText(false);
        setSplitTrack(false);
        setTrackTintList(null);
        setThumbTintList(null);
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, new Track(context, UiKit.switchTrack(true)));
        track.addState(new int[]{}, new Track(context, UiKit.switchTrack(false)));
        setTrackDrawable(track);
        setThumbDrawable(new Thumb(context));
        updateStateDescription();
    }

    @Override public void setChecked(boolean checked) {
        super.setChecked(checked);
        updateStateDescription();
    }

    private void updateStateDescription() {
        if (Build.VERSION.SDK_INT >= 30) setStateDescription(isChecked() ? "已开启" : "已关闭");
    }

    private abstract static class Part extends Drawable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class Track extends Part {
        private final int width, height, margin;
        private final RectF drawing = new RectF();
        Track(Context context, int color) {
            width = UiKit.dp(context, 56);
            height = UiKit.dp(context, 32);
            margin = UiKit.dp(context, MARGIN_DP);
            paint.setColor(color);
        }
        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }
        @Override public boolean getPadding(Rect padding) { padding.set(margin, 0, margin, 0); return true; }
        @Override public void draw(Canvas canvas) {
            drawing.set(getBounds());
            canvas.drawRoundRect(drawing, drawing.height() / 2f, drawing.height() / 2f, paint);
        }
    }

    private static final class Thumb extends Part {
        private final int size, margin;
        Thumb(Context context) {
            size = UiKit.dp(context, THUMB_DP + MARGIN_DP * 2);
            margin = UiKit.dp(context, MARGIN_DP);
            paint.setColor(Color.WHITE);
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        // Switch subtracts this padding when computing travel, then restores it in the draw bounds.
        @Override public boolean getPadding(Rect padding) { padding.set(margin, margin, margin, margin); return true; }
        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float radius = Math.max(0, Math.min(bounds.width(), bounds.height()) / 2f - margin);
            canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, paint);
        }
    }
}
