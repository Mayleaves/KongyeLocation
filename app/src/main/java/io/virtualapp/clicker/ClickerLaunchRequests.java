package io.virtualapp.clicker;

/** One short-lived explicit launch, never a saved target or playback state. No Android dependency. */
final class ClickerLaunchRequests {
    static final long TIMEOUT_MS = 20_000L;

    static final class Request {
        final long token;
        final String hostPackage;
        final String packageName;
        final int userId;
        final long launchedAt;

        Request(long token, String hostPackage, String packageName, int userId, long launchedAt) {
            if (token <= 0 || launchedAt < 0) throw new IllegalArgumentException("Invalid launch token/time");
            new ClickerSession(hostPackage, packageName, userId, launchedAt);
            this.token = token;
            this.hostPackage = hostPackage;
            this.packageName = packageName;
            this.userId = userId;
            this.launchedAt = launchedAt;
        }

        long remainingMs(long now) { return ClickerLaunchRequests.remainingMs(launchedAt, now); }
    }

    private long newestToken;
    private Request pending;

    /** A delayed older caller cannot replace a newer request, including one already handed off. */
    synchronized boolean offer(Request request) {
        if (request.token <= newestToken) return false;
        newestToken = request.token;
        pending = request;
        return true;
    }

    synchronized Request pending(String hostPackage, long now) {
        if (pending != null && pending.remainingMs(now) == 0) pending = null;
        return pending != null && pending.hostPackage.equals(hostPackage) ? pending : null;
    }

    /** Remove only after the live service has accepted the handoff. Reconnection cannot replay it. */
    synchronized void delivered(long token) {
        if (pending != null && pending.token == token) pending = null;
    }

    synchronized void cancel(long token) {
        if (pending != null && pending.token == token) pending = null;
    }

    synchronized void clear(String hostPackage) {
        if (pending != null && pending.hostPackage.equals(hostPackage)) pending = null;
    }

    /** A queued expiration callback must not remove a newer launch. */
    synchronized void expire(long token, long now) {
        if (pending != null && pending.token == token && pending.remainingMs(now) == 0) pending = null;
    }

    static long remainingMs(long startedAt, long now) {
        if (startedAt < 0 || now < startedAt) return 0L;
        long elapsed = now - startedAt;
        return elapsed < TIMEOUT_MS ? TIMEOUT_MS - elapsed : 0L;
    }
}
