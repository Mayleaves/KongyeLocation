package io.virtualapp.clicker;

/** One pointer sequence: ordinary dragging works; only an unmoved UP can be a tap. */
final class ClickerPointerGesture {
    private float downX, downY;
    private boolean pressed;
    private boolean dragging;

    void down(float x, float y) { downX = x; downY = y; pressed = true; dragging = false; }
    boolean move(float x, float y, int slop) {
        if (!pressed || dragging || Math.hypot(x - downX, y - downY) <= Math.max(0, slop)) return false;
        dragging = true;
        return true;
    }
    boolean longPress() {
        if (!pressed || dragging) return false;
        dragging = true;
        return true;
    }
    boolean dragging() { return pressed && dragging; }
    boolean finish(boolean cancelled) {
        boolean tap = pressed && !dragging && !cancelled;
        pressed = false;
        dragging = false;
        return tap;
    }
}
