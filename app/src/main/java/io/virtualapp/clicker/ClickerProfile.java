package io.virtualapp.clicker;

import java.util.Objects;

/** Immutable configuration. Coordinates and radius are physical pixels, never dp. */
public final class ClickerProfile {
    public static final int MIN_INTERVAL_MS = 1;
    public static final int MAX_INTERVAL_MS = 86_400_000;
    public static final int MAX_RADIUS_PX = 10_000;
    public static final int MAX_NAME_LENGTH = 40;

    public final String id;
    public final String name;
    /** Delay AFTER the previous gesture's completion callback, not a promised click rate. */
    public final int intervalMs;
    /** Zero means unlimited. Only completed gestures consume this limit. */
    public final int clickCount;
    public final int offsetRadiusPx;
    public final float x;
    public final float y;
    public final int screenWidth;
    public final int screenHeight;
    public final int rotation;

    ClickerProfile(String id, String name, int intervalMs, int clickCount, int radius,
                   float x, float y, int width, int height, int rotation) {
        if (id == null || name == null || id.length() > 64
                || (!id.isEmpty() && !id.matches("[A-Za-z0-9-]+"))) {
            throw new IllegalArgumentException("Invalid profile identity");
        }
        if (id.isEmpty() != name.isEmpty()) throw new IllegalArgumentException("Incomplete profile identity");
        if (!id.isEmpty() && !validateName(name).equals(name)) throw new IllegalArgumentException("Untrimmed profile name");
        if (intervalMs < MIN_INTERVAL_MS || intervalMs > MAX_INTERVAL_MS) {
            throw new IllegalArgumentException("Interval must be 1..86400000 milliseconds");
        }
        if (clickCount < 0) throw new IllegalArgumentException("Count must be nonnegative");
        if (radius < 0 || radius > MAX_RADIUS_PX) throw new IllegalArgumentException("Radius must be 0..10000 pixels");
        boolean unset = x == -1f && y == -1f && width == 0 && height == 0 && rotation == -1;
        if (!unset && (!finite(x) || !finite(y) || width <= 0 || height <= 0
                || x < 0 || y < 0 || x >= width || y >= height || rotation < 0 || rotation > 3)) {
            throw new IllegalArgumentException("Invalid physical screen position");
        }
        this.id = id;
        this.name = name;
        this.intervalMs = intervalMs;
        this.clickCount = clickCount;
        this.offsetRadiusPx = radius;
        this.x = x;
        this.y = y;
        this.screenWidth = width;
        this.screenHeight = height;
        this.rotation = rotation;
    }

    public static ClickerProfile defaults() {
        return new ClickerProfile("", "", 100, 0, 0, -1f, -1f, 0, 0, -1);
    }

    public ClickerProfile withParameters(int intervalMs, int clickCount, int offsetRadiusPx) {
        return new ClickerProfile(id, name, intervalMs, clickCount, offsetRadiusPx,
                x, y, screenWidth, screenHeight, rotation);
    }

    public ClickerProfile withPosition(float x, float y, int width, int height, int rotation) {
        return new ClickerProfile(id, name, intervalMs, clickCount, offsetRadiusPx,
                x, y, width, height, rotation);
    }

    public boolean hasPosition() {
        return screenWidth > 0;
    }

    /** A different display geometry requires the user to drag and confirm the point again. */
    public boolean fitsDisplay(int width, int height, int rotation) {
        return hasPosition() && screenWidth == width && screenHeight == height && this.rotation == rotation;
    }

    ClickerProfile identified(String id, String name) {
        return new ClickerProfile(id, name, intervalMs, clickCount, offsetRadiusPx,
                x, y, screenWidth, screenHeight, rotation);
    }

    static String validateName(String name) {
        if (name == null) throw new IllegalArgumentException("Missing profile name");
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Name must contain 1..40 characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) throw new IllegalArgumentException("Control character in name");
        }
        return trimmed;
    }

    static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof ClickerProfile)) return false;
        ClickerProfile p = (ClickerProfile) other;
        return id.equals(p.id) && name.equals(p.name) && intervalMs == p.intervalMs
                && clickCount == p.clickCount && offsetRadiusPx == p.offsetRadiusPx
                && Float.compare(x, p.x) == 0 && Float.compare(y, p.y) == 0
                && screenWidth == p.screenWidth && screenHeight == p.screenHeight && rotation == p.rotation;
    }

    @Override public int hashCode() {
        return Objects.hash(id, name, intervalMs, clickCount, offsetRadiusPx,
                x, y, screenWidth, screenHeight, rotation);
    }
}
