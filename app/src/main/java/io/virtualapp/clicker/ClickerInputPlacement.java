package io.virtualapp.clicker;

import java.util.ArrayList;
import java.util.List;

/** Full-plan placement against the user-service's fresh window proof, not a cached host dump. */
final class ClickerInputPlacement {
    private ClickerInputPlacement() { }

    static boolean allows(float[] points, int[] radii, float[] safeAndControls,
                          ClickerGeometry.Bounds window, List<ClickerGeometry.Bounds> blocked,
                          int sampledX, int sampledY) {
        if (points == null || radii == null || safeAndControls == null || radii.length == 0
                || radii.length > ClickerProfile.MAX_POINTS || points.length != radii.length * 2
                || safeAndControls.length != 8 || window == null || !window.valid()) return false;
        ClickerGeometry.Bounds displaySafe = new ClickerGeometry.Bounds(safeAndControls[0], safeAndControls[1],
                safeAndControls[2], safeAndControls[3]);
        ClickerGeometry.Bounds controls = new ClickerGeometry.Bounds(safeAndControls[4], safeAndControls[5],
                safeAndControls[6], safeAndControls[7]);
        if (!displaySafe.valid() || !controls.valid()) return false;
        ClickerGeometry.Bounds safe = displaySafe.intersect(window);
        if (!safe.covers(controls)) return false;
        List<ClickerGeometry.Bounds> exclusions = new ArrayList<>();
        if (blocked != null) exclusions.addAll(blocked);
        exclusions.add(controls);
        for (int i = 0; i < radii.length; i++) {
            if (radii[i] < 0 || radii[i] > ClickerProfile.MAX_RADIUS_PX
                    || !ClickerGeometry.allows(points[2 * i], points[2 * i + 1], radii[i], safe, exclusions)) return false;
        }
        return ClickerGeometry.allows(sampledX, sampledY, 0, safe, exclusions);
    }
}
