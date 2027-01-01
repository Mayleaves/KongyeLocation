package io.virtualapp.clicker;

import java.util.List;
import java.util.Random;

/** Screen-space rules shared by placement and dispatch. No Android dependency. */
final class ClickerGeometry {
    static final class Bounds {
        final float left;
        final float top;
        final float right;
        final float bottom;

        Bounds(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        boolean valid() {
            return ClickerProfile.finite(left) && ClickerProfile.finite(top)
                    && ClickerProfile.finite(right) && ClickerProfile.finite(bottom)
                    && right > left && bottom > top;
        }

        boolean intersects(Bounds other) {
            return other != null && valid() && other.valid() && left < other.right
                    && right > other.left && top < other.bottom && bottom > other.top;
        }

        Bounds intersect(Bounds other) {
            return new Bounds(Math.max(left, other.left), Math.max(top, other.top),
                    Math.min(right, other.right), Math.min(bottom, other.bottom));
        }

        boolean covers(Bounds other) {
            return valid() && other != null && other.valid() && left <= other.left
                    && top <= other.top && right >= other.right && bottom >= other.bottom;
        }
    }

    private ClickerGeometry() { }

    /** Require the WHOLE offset disk to be safe; never retry random samples until one fits. */
    static boolean allows(float x, float y, int radius, Bounds safe, List<Bounds> excluded) {
        if (!ClickerProfile.finite(x) || !ClickerProfile.finite(y) || radius < 0
                || safe == null || !safe.valid()) return false;
        // One physical pixel of clearance also avoids rounding a tap onto a protected edge.
        if (x - radius < safe.left + 1f || y - radius < safe.top + 1f
                || x + radius >= safe.right - 1f || y + radius >= safe.bottom - 1f) return false;
        if (excluded != null) for (Bounds block : excluded) {
            if (block == null || !block.valid()) continue;
            double nearestX = Math.max(block.left, Math.min(x, block.right));
            double nearestY = Math.max(block.top, Math.min(y, block.bottom));
            double dx = x - nearestX;
            double dy = y - nearestY;
            double clearance = (double) radius + 1d;
            if (dx * dx + dy * dy <= clearance * clearance) return false;
        }
        return true;
    }

    static float[] sample(float x, float y, int radius, Random random) {
        if (radius == 0) return new float[]{x, y};
        double distance = Math.sqrt(random.nextDouble()) * radius;
        double angle = random.nextDouble() * Math.PI * 2d;
        return new float[]{(float) (x + Math.cos(angle) * distance),
                (float) (y + Math.sin(angle) * distance)};
    }
}
