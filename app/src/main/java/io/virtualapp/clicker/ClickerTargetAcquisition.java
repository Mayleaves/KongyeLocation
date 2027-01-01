package io.virtualapp.clicker;

/** Bounded window acquisition; uncertainty can resume display, never playback. No Android dependency. */
final class ClickerTargetAcquisition {
    private boolean waiting;
    private long startedAt;

    void begin(long launchedAt) {
        waiting = true;
        startedAt = launchedAt;
    }

    /** Repeated unknown-window polls do not extend the deadline. */
    void await(long now) {
        if (!waiting) begin(now);
    }

    /** A slow metadata/window call cannot complete acquisition after its deadline. */
    boolean acquired(long now) {
        if (waiting && remainingMs(now) == 0) return false;
        waiting = false;
        return true;
    }

    void clear() {
        waiting = false;
        startedAt = 0L;
    }

    boolean waiting() { return waiting; }

    boolean shouldPoll(boolean controlsVisible) { return waiting || controlsVisible; }

    long remainingMs(long now) {
        return waiting ? ClickerLaunchRequests.remainingMs(startedAt, now) : 0L;
    }
}
