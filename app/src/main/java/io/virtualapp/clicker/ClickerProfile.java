package io.virtualapp.clicker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Immutable configuration. Coordinates and radius are physical pixels, never dp. */
public final class ClickerProfile {
    public static final int MIN_PRESS_MS = 1;
    public static final int MAX_PRESS_MS = 2_000;
    public static final int MIN_INTERVAL_MS = 1;
    public static final int MAX_INTERVAL_MS = 86_400_000;
    public static final int MAX_RADIUS_PX = 10_000;
    public static final int MAX_NAME_LENGTH = 40;
    public static final int MAX_POINTS = 32;

    public final String id;
    public final String name;
    /** Touch-down to touch-up duration of each tap; bounded so command/result timeouts stay finite. */
    public final int pressDurationMs;
    /** Delay AFTER the previous gesture's completion callback, not a promised click rate. */
    public final int intervalMs;
    /** Zero means unlimited. Each completed tap, not each round, consumes one count. */
    public final int clickCount;
    public final int offsetRadiusPx;
    public final List<ClickerPoint> points;
    // Legacy first-point fields remain readable for old callers and document migration.
    public final float x;
    public final float y;
    public final int screenWidth;
    public final int screenHeight;
    public final int rotation;

    ClickerProfile(String id, String name, int intervalMs, int clickCount, int radius,
                   float x, float y, int width, int height, int rotation) {
        this(id, name, MIN_PRESS_MS, intervalMs, clickCount, radius, legacyPoints(x, y, width, height, rotation));
    }

    ClickerProfile(String id, String name, int intervalMs, int clickCount, int radius, List<ClickerPoint> points) {
        this(id, name, MIN_PRESS_MS, intervalMs, clickCount, radius, points);
    }

    ClickerProfile(String id, String name, int pressDurationMs, int intervalMs, int clickCount, int radius,
                   List<ClickerPoint> points) {
        if (id == null || name == null || id.length() > 64
                || (!id.isEmpty() && !id.matches("[A-Za-z0-9-]+"))) {
            throw new IllegalArgumentException("Invalid profile identity");
        }
        if (id.isEmpty() != name.isEmpty()) throw new IllegalArgumentException("Incomplete profile identity");
        if (!id.isEmpty() && !validateName(name).equals(name)) throw new IllegalArgumentException("Untrimmed profile name");
        if (pressDurationMs < MIN_PRESS_MS || pressDurationMs > MAX_PRESS_MS) {
            throw new IllegalArgumentException("Press duration must be 1..2000 milliseconds");
        }
        if (intervalMs < MIN_INTERVAL_MS || intervalMs > MAX_INTERVAL_MS) {
            throw new IllegalArgumentException("Interval must be 1..86400000 milliseconds");
        }
        if (clickCount < 0) throw new IllegalArgumentException("Count must be nonnegative");
        if (radius < 0 || radius > MAX_RADIUS_PX) throw new IllegalArgumentException("Radius must be 0..10000 pixels");
        if (points == null || points.size() > MAX_POINTS) throw new IllegalArgumentException("At most 32 click points");
        ArrayList<ClickerPoint> copy = new ArrayList<>(points);
        for (ClickerPoint point : copy) if (point == null) throw new IllegalArgumentException("Missing click point");
        this.id = id;
        this.name = name;
        this.pressDurationMs = pressDurationMs;
        this.intervalMs = intervalMs;
        this.clickCount = clickCount;
        offsetRadiusPx = radius;
        this.points = Collections.unmodifiableList(copy);
        ClickerPoint first = copy.isEmpty() ? null : copy.get(0);
        x = first == null ? -1f : first.x;
        y = first == null ? -1f : first.y;
        screenWidth = first == null ? 0 : first.screenWidth;
        screenHeight = first == null ? 0 : first.screenHeight;
        rotation = first == null ? -1 : first.rotation;
    }

    private static List<ClickerPoint> legacyPoints(float x, float y, int width, int height, int rotation) {
        if (x == -1f && y == -1f && width == 0 && height == 0 && rotation == -1) return Collections.emptyList();
        return Collections.singletonList(new ClickerPoint(x, y, width, height, rotation));
    }

    public static ClickerProfile defaults() {
        return new ClickerProfile("", "", MIN_PRESS_MS, MIN_INTERVAL_MS, 0, 0, Collections.emptyList());
    }

    /** Legacy three-argument edit keeps the existing press duration (1ms by default). */
    public ClickerProfile withParameters(int intervalMs, int clickCount, int offsetRadiusPx) {
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, points);
    }

    public ClickerProfile withParameters(int pressDurationMs, int intervalMs, int clickCount, int offsetRadiusPx) {
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, points);
    }

    /** Explicit all-point edit: preserve geometry, replace defaults, and make every point inherit them. */
    public ClickerProfile withParametersForAllPoints(int pressDurationMs, int intervalMs, int clickCount, int offsetRadiusPx) {
        ArrayList<ClickerPoint> inherited = new ArrayList<>(points.size());
        for (ClickerPoint point : points) {
            inherited.add(new ClickerPoint(point.x, point.y, point.screenWidth, point.screenHeight, point.rotation));
        }
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, inherited);
    }

    /** Update only the global finite click-count limit; point overrides and global defaults stay intact. */
    public ClickerProfile withClickCount(int clickCount) {
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, points);
    }

    /** Effective values for a point: its own configured values, otherwise the profile's global defaults. */
    public int effectivePressDurationMs(ClickerPoint point) {
        return point != null && point.pressDurationMs != null ? point.pressDurationMs : pressDurationMs;
    }

    public int effectiveIntervalMs(ClickerPoint point) {
        return point != null && point.intervalMs != null ? point.intervalMs : intervalMs;
    }

    public int effectiveOffsetRadiusPx(ClickerPoint point) {
        return point != null && point.offsetRadiusPx != null ? point.offsetRadiusPx : offsetRadiusPx;
    }

    /** Replace only one point's own press/interval/offset without changing other points or global defaults. */
    public ClickerProfile withPointParameters(int index, int pressDurationMs, int intervalMs, int offsetRadiusPx) {
        if (index < 0 || index >= points.size()) throw new IllegalArgumentException("Missing selected click point");
        ArrayList<ClickerPoint> copy = new ArrayList<>(points);
        copy.set(index, copy.get(index).withParameters(pressDurationMs, intervalMs, offsetRadiusPx));
        return new ClickerProfile(id, name, this.pressDurationMs, this.intervalMs, clickCount, this.offsetRadiusPx, copy);
    }

    /** Legacy single-point replacement. Editing one member of a multi-point plan uses withPointPosition. */
    public ClickerProfile withPosition(float x, float y, int width, int height, int rotation) {
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx,
                Collections.singletonList(new ClickerPoint(x, y, width, height, rotation)));
    }

    public ClickerProfile withPointPosition(int index, float x, float y, int width, int height, int rotation) {
        ArrayList<ClickerPoint> copy = new ArrayList<>(points);
        ClickerPoint moved = copy.isEmpty() && index == 0
                ? new ClickerPoint(x, y, width, height, rotation)
                : copy.get(index).withPosition(x, y, width, height, rotation);
        if (copy.isEmpty() && index == 0) copy.add(moved);
        else copy.set(index, moved);
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, copy);
    }

    public ClickerProfile withAddedPoint(float x, float y, int width, int height, int rotation) {
        if (points.size() >= MAX_POINTS) throw new IllegalStateException("At most 32 click points");
        ArrayList<ClickerPoint> copy = new ArrayList<>(points);
        copy.add(new ClickerPoint(x, y, width, height, rotation));
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, copy);
    }

    public ClickerProfile withoutPoint(int index) {
        if (points.size() <= 1) throw new IllegalStateException("Keep at least one click point");
        ArrayList<ClickerPoint> copy = new ArrayList<>(points);
        copy.remove(index);
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, copy);
    }

    public ClickerPoint pointForCompleted(long completed) {
        if (completed < 0 || points.isEmpty()) throw new IllegalStateException("No runnable click points");
        return points.get((int) (completed % points.size()));
    }

    public boolean hasPosition() { return !points.isEmpty(); }

    /** A changed display must be confirmed separately for every point, without deleting other points. */
    public boolean fitsDisplay(int width, int height, int rotation) {
        if (points.isEmpty()) return false;
        for (ClickerPoint point : points) if (!point.fitsDisplay(width, height, rotation)) return false;
        return true;
    }

    ClickerProfile identified(String id, String name) {
        return new ClickerProfile(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, points);
    }

    static String validateName(String name) {
        if (name == null) throw new IllegalArgumentException("Missing profile name");
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) throw new IllegalArgumentException("Name must contain 1..40 characters");
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) throw new IllegalArgumentException("Control character in name");
        }
        return trimmed;
    }

    static boolean finite(float value) { return !Float.isNaN(value) && !Float.isInfinite(value); }

    @Override public boolean equals(Object other) {
        if (!(other instanceof ClickerProfile)) return false;
        ClickerProfile profile = (ClickerProfile) other;
        return id.equals(profile.id) && name.equals(profile.name) && pressDurationMs == profile.pressDurationMs
                && intervalMs == profile.intervalMs
                && clickCount == profile.clickCount && offsetRadiusPx == profile.offsetRadiusPx && points.equals(profile.points);
    }

    @Override public int hashCode() { return Objects.hash(id, name, pressDurationMs, intervalMs, clickCount, offsetRadiusPx, points); }
}
