package io.virtualapp.location;

/** Times are from the monotonic clock. None of these limits is an attendance radius. */
final class ClassroomFix {
    private final long startNanos;
    private long measuredNanos;
    private float accuracy;

    ClassroomFix(long startNanos) {
        this.startNanos = startNanos;
    }

    boolean accept(long measured, long now, float radius, boolean mock) {
        if (mock || measured <= 0 || measured < startNanos || measured > now
                || !Float.isFinite(radius) || radius <= 0) return false;
        if (measuredNanos != 0 && radius > accuracy) return false;
        measuredNanos = measured;
        accuracy = radius;
        return true;
    }

    boolean fresh(long now) {
        return measuredNanos > 0 && now >= measuredNanos && now - measuredNanos <= 30_000_000_000L;
    }

    int metres() { return Math.max(1, Math.round(accuracy)); }
    long ageMs(long now) { return (now - measuredNanos) / 1_000_000L; }
}
