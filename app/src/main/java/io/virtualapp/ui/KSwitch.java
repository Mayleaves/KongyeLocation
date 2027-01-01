package io.virtualapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.widget.Switch;

/** A native accessible switch with a complete, opaque track in both palettes. */
public final class KSwitch extends Switch {
    public KSwitch(Context context) {
        super(context);
        setTextColor(UiKit.INK);
        setTextSize(15f);
        setMinHeight(UiKit.dp(context, 56));
        setSwitchMinWidth(UiKit.dp(context, 54));
        setSwitchPadding(UiKit.dp(context, 14));
        setShowText(false);
        setSplitTrack(false);
        // Replace the drawable as well as tint: a tint alone keeps OEM track alpha and shape.
        setTrackTintList(null);
        setThumbTintList(null);
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, track(true));
        track.addState(new int[]{}, track(false));
        setTrackDrawable(track);
        setThumbDrawable(new ThumbDrawable(UiKit.dp(context, 26),
                Math.max(1, UiKit.dp(context, 1)), UiKit.switchOutline()));
        updateStateDescription();
    }

    private GradientDrawable track(boolean checked) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(UiKit.switchTrack(checked));
        drawable.setCornerRadius(UiKit.dp(getContext(), 16));
        drawable.setStroke(Math.max(1, UiKit.dp(getContext(), 1)), UiKit.switchOutline());
        drawable.setSize(UiKit.dp(getContext(), 54), UiKit.dp(getContext(), 30));
        return drawable;
    }

    @Override public void setChecked(boolean checked) {
        super.setChecked(checked);
        updateStateDescription();
    }

    private void updateStateDescription() {
        if (Build.VERSION.SDK_INT >= 30) setStateDescription(isChecked() ? "已开启" : "已关闭");
    }

    /** Switch supplies track-height bounds: draw a circle, not a stretched oval. */
    private static final class ThumbDrawable extends Drawable {
        private final int size;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);

        ThumbDrawable(int size, float stroke, int color) {
            this.size = size;
            fill.setColor(Color.WHITE);
            outline.setColor(color);
            outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeWidth(stroke);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float radius = Math.max(0, (Math.min(bounds.width(), bounds.height()) - outline.getStrokeWidth()) / 2f);
            canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, fill);
            canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, outline);
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); outline.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { fill.setColorFilter(filter); outline.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
