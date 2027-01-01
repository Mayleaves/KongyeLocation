package io.virtualapp.clicker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Prepared source regression for ordered points, immutable edits and display reconfirmation. */
public final class ClickerMultiPointCheck {
    private static int assertions;

    public static void main(String[] args) {
        ClickerProfile empty = ClickerProfile.defaults();
        check(empty.points.isEmpty() && !empty.hasPosition(), "Fresh profile contained a click point");
        ClickerProfile profile = empty.withParameters(100, 6, 0).withPosition(40, 100, 320, 640, 0)
                .withAddedPoint(260, 100, 320, 640, 0);
        check(profile.points.size() == 2 && profile.fitsDisplay(320, 640, 0), "Added point was lost");
        for (int completed = 0; completed < 6; completed++) {
            check(profile.pointForCompleted(completed).x == (completed % 2 == 0 ? 40 : 260), "Tap order did not advance only by completed taps");
        }
        check(profile.pointForCompleted(2).equals(profile.points.get(0)), "Next round did not start at point one");
        ClickerProfile moved = profile.withPointPosition(1, 240, 120, 320, 640, 0);
        check(moved.points.get(0).equals(profile.points.get(0)) && moved.points.get(1).x == 240, "Editing one point changed another point");
        check(profile.points.get(1).x == 260, "An immutable profile was modified");
        check(moved.withParameters(200, 0, 12).points.equals(moved.points), "Changing parameters discarded points");
        check(moved.identified("plan-1", "多点").points.equals(moved.points), "Saving a named plan discarded points");
        check(moved.withoutPoint(1).points.size() == 1 && moved.withoutPoint(1).x == 40, "Deleting a selected point changed the remaining point");
        try { moved.points.clear(); throw new AssertionError("Mutable point list"); }
        catch (UnsupportedOperationException expected) { assertions++; }
        ClickerProfile changed = moved.withPointPosition(0, 80, 100, 640, 320, 1);
        check(changed.points.size() == 2 && !changed.fitsDisplay(640, 320, 1), "One drag silently confirmed all points on a new display");
        check(changed.points.get(1).screenWidth == 320, "Display change deleted the other point's geometry");
        check(changed.withPointPosition(1, 240, 100, 640, 320, 1).fitsDisplay(640, 320, 1), "Reconfirming every point did not restore placement");
        check(profile.withPosition(80, 100, 320, 640, 0).points.size() == 1, "Legacy single-point replacement retained unknown points");
        ClickerProfile maximum = empty;
        for (int i = 0; i < ClickerProfile.MAX_POINTS; i++) maximum = maximum.withAddedPoint(10 + i * 20, 100, 1000, 640, 0);
        check(maximum.points.size() == 32, "Point capacity was wrong");
        try { maximum.withAddedPoint(800, 100, 1000, 640, 0); throw new AssertionError("Exceeded capacity"); }
        catch (IllegalStateException expected) { assertions++; }
        try { moved.withoutPoint(1).withoutPoint(0); throw new AssertionError("Deleted final point"); }
        catch (IllegalStateException expected) { assertions++; }
        List<ClickerPoint> input = new ArrayList<>(profile.points);
        ClickerProfile copied = new ClickerProfile("", "", 100, 6, 0, input);
        input.clear();
        check(copied.points.size() == 2, "Profile retained the caller's mutable list");
        ClickerGeometry.Bounds safe = new ClickerGeometry.Bounds(0, 24, 320, 592);
        List<ClickerGeometry.Bounds> blocked = Collections.singletonList(new ClickerGeometry.Bounds(0, 24, 196, 330));
        float[] added = ClickerPointPlacement.next(profile, 320, 640, 0, safe, blocked, 44);
        check(added != null && ClickerGeometry.allows(added[0], added[1], 0, safe, blocked), "Added point covered controls");
        check(ClickerPointPlacement.next(profile, 320, 640, 0, safe, Collections.singletonList(safe), 44) == null, "Blocked target still received a point");
        System.out.println("ClickerMultiPointCheck: " + assertions + " assertions passed");
    }

    private static void check(boolean ok, String message) { assertions++; if (!ok) throw new AssertionError(message); }
}
