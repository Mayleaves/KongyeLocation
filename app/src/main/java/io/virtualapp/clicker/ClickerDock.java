package io.virtualapp.clicker;

/** Small pure-pixel rules for the rounded capsule and long-press close target. */
final class ClickerDock {
    private ClickerDock() { }

    /** A full rounded capsule with uniform vertical padding inside the 48dp touch window. */
    static ClickerGeometry.Bounds capsule(int touchSize) {
        if (touchSize <= 0) throw new IllegalArgumentException("Invalid capsule touch size");
        float width = touchSize * 0.375f;
        float height = touchSize * 0.75f;
        float left = (touchSize - width) / 2f;
        float top = (touchSize - height) / 2f;
        return new ClickerGeometry.Bounds(left, top, left + width, top + height);
    }

    /** Keep the whole pill visible; at 48dp, either docked side retains a 3dp outer margin. */
    static float capsuleShift(boolean right, int touchSize) {
        return (right ? 1f : -1f) * touchSize / 4f;
    }

    static int edgeX(boolean right, int size, ClickerGeometry.Bounds safe) {
        // Keep the full touch window and the rounded capsule inside the safe area.
        return Math.round(right ? Math.max(safe.left, safe.right - size) : safe.left);
    }

    static int keepY(float y, int size, ClickerGeometry.Bounds safe) {
        return Math.round(Math.max(safe.top, Math.min(y, Math.max(safe.top, safe.bottom - size))));
    }

    static boolean rightSide(float x, int size, ClickerGeometry.Bounds safe) {
        return x + size / 2f >= (safe.left + safe.right) / 2f;
    }

    /** Re-evaluate an unchanged user anchor after a keyboard/safe-area change. */
    static int panelY(int preferred, int x, int width, int height, int margin,
                      ClickerGeometry.Bounds safe, ClickerProfile point) {
        int[] choices = {keepY(preferred, height, safe), keepY(safe.top + margin, height, safe),
                keepY(safe.bottom - height - margin, height, safe)};
        if (point != null) {
            for (int y : choices) {
                ClickerGeometry.Bounds box = new ClickerGeometry.Bounds(x, y, x + width, y + height);
                boolean clear = true;
                for (ClickerPoint member : point.points) {
                    if (!ClickerGeometry.allows(member.x, member.y, point.offsetRadiusPx, safe,
                            java.util.Collections.singletonList(box))) { clear = false; break; }
                }
                if (clear) return y;
            }
        }
        return choices[0];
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
