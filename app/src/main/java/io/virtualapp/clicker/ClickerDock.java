package io.virtualapp.clicker;

/** Small pure-pixel rules for the visible half-bubble and long-press close target. */
final class ClickerDock {
    private ClickerDock() { }

    static int edgeX(boolean right, int size, ClickerGeometry.Bounds safe) {
        // Keep a full-size touch window inside the safe area; its glyph supplies the visual half.
        return Math.round(right ? Math.max(safe.left, safe.right - size) : safe.left);
    }

    static int keepY(float y, int size, ClickerGeometry.Bounds safe) {
        return Math.round(Math.max(safe.top, Math.min(y, Math.max(safe.top, safe.bottom - size))));
    }

    static boolean rightSide(float x, int size, ClickerGeometry.Bounds safe) {
        return x + size / 2f >= (safe.left + safe.right) / 2f;
    }

    static ClickerGeometry.Bounds visible(float x, float y, int width, int height,
                                           ClickerGeometry.Bounds safe) {
        return new ClickerGeometry.Bounds(x, y, x + width, y + height).intersect(safe);
    }

    static boolean overClose(float x, float y, ClickerGeometry.Bounds target) {
        return target != null && target.valid() && x >= target.left && x < target.right
                && y >= target.top && y < target.bottom;
    }
}
