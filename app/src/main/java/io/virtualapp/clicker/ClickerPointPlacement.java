package io.virtualapp.clicker;

import java.util.List;

/** Deterministic initial placement for an added point. It does not authorize or send input. */
final class ClickerPointPlacement {
    private ClickerPointPlacement() { }

    static float[] next(ClickerProfile profile, int width, int height, int rotation,
                        ClickerGeometry.Bounds safe, List<ClickerGeometry.Bounds> blocked, float spacing) {
        if (profile == null || profile.points.size() >= ClickerProfile.MAX_POINTS || safe == null || !safe.valid()) return null;
        float x = (safe.left + safe.right) / 2f, y = (safe.top + safe.bottom) / 2f;
        if (free(profile, width, height, rotation, x, y, safe, blocked, spacing)) return new float[]{x, y};
        for (int row = 0; row < 6; row++) for (int column = 0; column < 6; column++) {
            x = safe.left + (safe.right - safe.left) * (column + 0.5f) / 6f;
            y = safe.top + (safe.bottom - safe.top) * (row + 0.5f) / 6f;
            if (free(profile, width, height, rotation, x, y, safe, blocked, spacing)) return new float[]{x, y};
        }
        return null;
    }

    private static boolean free(ClickerProfile profile, int width, int height, int rotation, float x, float y,
                                ClickerGeometry.Bounds safe, List<ClickerGeometry.Bounds> blocked, float spacing) {
        if (!ClickerGeometry.allows(x, y, profile.offsetRadiusPx, safe, blocked)) return false;
        for (ClickerPoint point : profile.points) {
            if (point.fitsDisplay(width, height, rotation) && Math.hypot(point.x - x, point.y - y) < spacing) return false;
        }
        return true;
    }
}
