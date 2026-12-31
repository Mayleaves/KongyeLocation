package io.virtualapp.home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Render the chosen icon without adding numbers or changing the original drawable's bounds. */
public final class CloneShortcutIcon {
    public static final int SIZE = 192;

    private CloneShortcutIcon() { }

    public static Bitmap render(Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Rect originalBounds = new Rect(drawable.getBounds());
        try {
            drawable.setBounds(0, 0, SIZE, SIZE);
            drawable.draw(new Canvas(bitmap));
            return bitmap;
        } catch (RuntimeException error) {
            bitmap.recycle();
            throw error;
        } finally {
            drawable.setBounds(originalBounds);
        }
    }
}
