package io.virtualapp.clicker;

import java.util.Objects;

/** One confirmed screen-space point; display geometry belongs to this point, not the whole list. */
public final class ClickerPoint {
    public final float x;
    public final float y;
    public final int screenWidth;
    public final int screenHeight;
    public final int rotation;

    public ClickerPoint(float x, float y, int width, int height, int rotation) {
        if (!ClickerProfile.finite(x) || !ClickerProfile.finite(y) || width <= 0 || height <= 0
                || x < 0 || y < 0 || x >= width || y >= height || rotation < 0 || rotation > 3) {
            throw new IllegalArgumentException("Invalid physical click point");
        }
        this.x = x;
        this.y = y;
        screenWidth = width;
        screenHeight = height;
        this.rotation = rotation;
    }

    public boolean fitsDisplay(int width, int height, int rotation) {
        return screenWidth == width && screenHeight == height && this.rotation == rotation;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof ClickerPoint)) return false;
        ClickerPoint point = (ClickerPoint) other;
        return Float.compare(x, point.x) == 0 && Float.compare(y, point.y) == 0
                && screenWidth == point.screenWidth && screenHeight == point.screenHeight && rotation == point.rotation;
    }

    @Override public int hashCode() { return Objects.hash(x, y, screenWidth, screenHeight, rotation); }
}
