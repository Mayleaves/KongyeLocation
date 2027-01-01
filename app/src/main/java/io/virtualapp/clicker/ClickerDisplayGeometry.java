package io.virtualapp.clicker;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowInsets;
import android.view.WindowManager;

/** Display geometry is read from a full-area metric, not a tiny floating window's relative insets. */
final class ClickerDisplayGeometry {
    final int width, height, rotation;
    final ClickerGeometry.Bounds safe;
    private ClickerDisplayGeometry(int width, int height, int rotation, ClickerGeometry.Bounds safe) {
        this.width = width; this.height = height; this.rotation = rotation; this.safe = safe;
    }
    static ClickerDisplayGeometry read(Context context) {
        WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (manager == null) return null;
        Display display = manager.getDefaultDisplay();
        if (display == null || display.getDisplayId() != Display.DEFAULT_DISPLAY) return null;
        DisplayMetrics real = new DisplayMetrics(); display.getRealMetrics(real);
        if (real.widthPixels <= 0 || real.heightPixels <= 0) return null;
        ClickerGeometry.Bounds safe = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.view.WindowMetrics metrics = manager.getMaximumWindowMetrics();
                Rect bounds = metrics.getBounds();
                android.graphics.Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                safe = new ClickerGeometry.Bounds(bounds.left + bars.left, bounds.top + bars.top,
                        bounds.right - bars.right, bounds.bottom - bars.bottom)
                        .intersect(new ClickerGeometry.Bounds(0, 0, real.widthPixels, real.heightPixels));
            } catch (RuntimeException unsupportedContext) { }
        }
        if (safe == null || !safe.valid()) {
            int top = dimension(context, "status_bar_height", Math.round(24 * real.density));
            int bottom = real.heightPixels >= real.widthPixels ? dimension(context, "navigation_bar_height", Math.round(48 * real.density)) : 0;
            int right = real.heightPixels < real.widthPixels ? dimension(context, "navigation_bar_width", Math.round(48 * real.density)) : 0;
            safe = new ClickerGeometry.Bounds(0, top, real.widthPixels - right, real.heightPixels - bottom);
        }
        return safe.valid() ? new ClickerDisplayGeometry(real.widthPixels, real.heightPixels, display.getRotation(), safe) : null;
    }
    private static int dimension(Context context, String name, int fallback) {
        int id = context.getResources().getIdentifier(name, "dimen", "android");
        return id == 0 ? fallback : Math.max(0, context.getResources().getDimensionPixelSize(id));
    }
}
