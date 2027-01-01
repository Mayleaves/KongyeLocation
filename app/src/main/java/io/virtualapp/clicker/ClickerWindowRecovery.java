package io.virtualapp.clicker;

/** Short metadata gaps may retain paused controls, never permission to send input. */
final class ClickerWindowRecovery {
    static final long GRACE_MS = 1_500L;
    private boolean displayed;
    private long missingAt = -1L;
    void displayed() { displayed = true; missingAt = -1L; }
    void clear() { displayed = false; missingAt = -1L; }
    boolean keepPaused(boolean transientFailure, boolean controlsVisible, long now) {
        if (!displayed || !transientFailure || !controlsVisible || now < 0) return false;
        if (missingAt < 0) missingAt = now;
        return now >= missingAt && now - missingAt < GRACE_MS;
    }
}
