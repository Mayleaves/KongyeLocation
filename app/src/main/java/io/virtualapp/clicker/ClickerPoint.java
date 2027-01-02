package io.virtualapp.clicker;

import java.util.Objects;

/** One confirmed screen-space point; display geometry and optional per-point timing belong to it. */
public final class ClickerPoint {
    public final float x;
    public final float y;
    public final int screenWidth;
    public final int screenHeight;
    public final int rotation;
    /** Null means inherit the profile's global press duration / interval / offset radius. */
    public final Integer pressDurationMs;
    public final Integer intervalMs;
    public final Integer offsetRadiusPx;

    public ClickerPoint(float x, float y, int width, int height, int rotation) {
        this(x, y, width, height, rotation, null, null, null);
    }

    public ClickerPoint(float x, float y, int width, int height, int rotation,
                        Integer pressDurationMs, Integer intervalMs, Integer offsetRadiusPx) {
        if (!ClickerProfile.finite(x) || !ClickerProfile.finite(y) || width <= 0 || height <= 0
                || x < 0 || y < 0 || x >= width || y >= height || rotation < 0 || rotation > 3) {
            throw new IllegalArgumentException("Invalid physical click point");
        }
        if (pressDurationMs != null && (pressDurationMs < ClickerProfile.MIN_PRESS_MS
                || pressDurationMs > ClickerProfile.MAX_PRESS_MS)) {
            throw new IllegalArgumentException("Point press duration must be 1..2000 milliseconds");
        }
        if (intervalMs != null && (intervalMs < ClickerProfile.MIN_INTERVAL_MS
                || intervalMs > ClickerProfile.MAX_INTERVAL_MS)) {
            throw new IllegalArgumentException("Point interval must be 1..86400000 milliseconds");
        }
        if (offsetRadiusPx != null && (offsetRadiusPx < 0 || offsetRadiusPx > ClickerProfile.MAX_RADIUS_PX)) {
            throw new IllegalArgumentException("Point radius must be 0..10000 pixels");
        }
        this.x = x;
        this.y = y;
        screenWidth = width;
        screenHeight = height;
        this.rotation = rotation;
        this.pressDurationMs = pressDurationMs;
        this.intervalMs = intervalMs;
        this.offsetRadiusPx = offsetRadiusPx;
    }

    public boolean fitsDisplay(int width, int height, int rotation) {
        return screenWidth == width && screenHeight == height && this.rotation == rotation;
    }

    public boolean hasOwnParameters() {
        return pressDurationMs != null || intervalMs != null || offsetRadiusPx != null;
    }

    public ClickerPoint withPosition(float x, float y, int width, int height, int rotation) {
        return new ClickerPoint(x, y, width, height, rotation, pressDurationMs, intervalMs, offsetRadiusPx);
    }

    public ClickerPoint withParameters(int pressDurationMs, int intervalMs, int offsetRadiusPx) {
        return new ClickerPoint(x, y, screenWidth, screenHeight, rotation,
                pressDurationMs, intervalMs, offsetRadiusPx);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof ClickerPoint)) return false;
        ClickerPoint point = (ClickerPoint) other;
        return Float.compare(x, point.x) == 0 && Float.compare(y, point.y) == 0
                && screenWidth == point.screenWidth && screenHeight == point.screenHeight && rotation == point.rotation
                && Objects.equals(pressDurationMs, point.pressDurationMs)
                && Objects.equals(intervalMs, point.intervalMs)
                && Objects.equals(offsetRadiusPx, point.offsetRadiusPx);
    }

    @Override public int hashCode() {
        return Objects.hash(x, y, screenWidth, screenHeight, rotation,
                pressDurationMs, intervalMs, offsetRadiusPx);
    }
}
