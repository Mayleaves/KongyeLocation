package io.virtualapp.clicker;

/**
 * Serial, completion-driven scheduling. All methods and result callbacks use the same thread.
 * No periodic injection timer, deadline catch-up, failure retry, or overlapping gesture exists.
 */
final class ClickerScheduler {
    static final long START_SETTLE_MS = 64L;
    static final long RESULT_TIMEOUT_MS = 2_000L;

    interface Timer {
        void postDelayed(Runnable task, long delayMs);
        void remove(Runnable task);
    }

    interface Result {
        void completed();
        /** Complete this gesture and wait the completed point's interval before the next one. */
        default void completed(long nextIntervalMs) { completed(); }
        void cancelled();
    }

    interface Dispatcher {
        boolean dispatch(Result result);
    }

    interface Listener {
        void changed();
    }

    enum Reason { READY, RUNNING, USER, UNSAFE, COMPLETE, REJECTED, CANCELLED, TIMEOUT }

    private final Timer timer;
    private final Dispatcher dispatcher;
    private final Listener listener;
    private final long resultTimeoutMs;
    private boolean running;
    private boolean inFlight;
    private long generation;
    private long progressEpoch;
    private long nextGestureId;
    private long inFlightId;
    private long completed;
    private int interval;
    private int limit;
    private Reason reason = Reason.READY;
    private Runnable queued;
    private Runnable timeout;

    ClickerScheduler(Timer timer, Dispatcher dispatcher, Listener listener) {
        this(timer, dispatcher, listener, RESULT_TIMEOUT_MS);
    }

    ClickerScheduler(Timer timer, Dispatcher dispatcher, Listener listener, long resultTimeoutMs) {
        if (resultTimeoutMs < RESULT_TIMEOUT_MS || resultTimeoutMs > 20_000L) throw new IllegalArgumentException("Invalid callback timeout");
        this.timer = timer;
        this.dispatcher = dispatcher;
        this.listener = listener;
        this.resultTimeoutMs = resultTimeoutMs;
    }

    boolean start(int intervalMs, int count, boolean resetProgress) {
        if (running || inFlight) return false;
        if (intervalMs < ClickerProfile.MIN_INTERVAL_MS || intervalMs > ClickerProfile.MAX_INTERVAL_MS
                || count < 0) throw new IllegalArgumentException("Invalid scheduling parameters");
        if (resetProgress) {
            completed = 0;
            progressEpoch++;
        }
        if (count > 0 && completed >= count) return false;
        interval = intervalMs;
        limit = count;
        generation++;
        running = true;
        reason = Reason.RUNNING;
        queue(START_SETTLE_MS, generation);
        listener.changed();
        return true;
    }

    void pause(Reason why) {
        generation++;
        running = false;
        reason = why;
        clearQueued();
        // An already submitted gesture has no public cancellation API. Keep its in-flight lock
        // until its result arrives; a later Start must not overlap or cancel it with another tap.
        listener.changed();
    }

    void reset() {
        completed = 0;
        progressEpoch++;
        pause(Reason.READY);
    }

    void release() {
        reset();
        inFlight = false;
        inFlightId = ++nextGestureId;
    }

    boolean isRunning() { return running; }
    boolean hasInFlight() { return inFlight; }
    long completedCount() { return completed; }
    Reason reason() { return reason; }

    private void queue(long delay, long expectedGeneration) {
        queued = new Runnable() {
            @Override public void run() {
                if (queued != this) return;
                queued = null;
                if (!running || generation != expectedGeneration || inFlight) return;
                send(expectedGeneration);
            }
        };
        timer.postDelayed(queued, delay);
    }

    private void send(long expectedGeneration) {
        long gestureId = ++nextGestureId;
        long expectedEpoch = progressEpoch;
        inFlightId = gestureId;
        inFlight = true;
        boolean accepted;
        try {
            accepted = dispatcher.dispatch(new Result() {
                @Override public void completed() { finish(gestureId, expectedGeneration, expectedEpoch, true, interval); }
                @Override public void completed(long nextIntervalMs) { finish(gestureId, expectedGeneration, expectedEpoch, true, nextIntervalMs); }
                @Override public void cancelled() { finish(gestureId, expectedGeneration, expectedEpoch, false, interval); }
            });
        } catch (RuntimeException uncertainSubmission) {
            // A throwing binder call does not prove the system received nothing. Fail closed
            // and retain the lock rather than sending another gesture to probe cancellation.
            pause(Reason.REJECTED);
            return;
        }
        if (!accepted && inFlight && inFlightId == gestureId) {
            inFlight = false;
            if (running) pause(Reason.REJECTED);
            else listener.changed();
            return;
        }
        if (accepted && inFlight && inFlightId == gestureId && running
                && generation == expectedGeneration) {
            timeout = new Runnable() {
                @Override public void run() {
                    if (timeout != this) return;
                    timeout = null;
                    if (inFlight && inFlightId == gestureId) pause(Reason.TIMEOUT);
                }
            };
            timer.postDelayed(timeout, resultTimeoutMs);
        }
    }

    private void finish(long gestureId, long expectedGeneration, long expectedEpoch,
                        boolean success, long nextIntervalMs) {
        if (!inFlight || inFlightId != gestureId) return;
        inFlight = false;
        if (timeout != null) timer.remove(timeout);
        timeout = null;
        if (success && progressEpoch == expectedEpoch) completed++;
        if (!running || generation != expectedGeneration) {
            listener.changed();
            return;
        }
        if (!success) {
            pause(Reason.CANCELLED);
        } else if (limit > 0 && completed >= limit) {
            pause(Reason.COMPLETE);
        } else if (nextIntervalMs < ClickerProfile.MIN_INTERVAL_MS
                || nextIntervalMs > ClickerProfile.MAX_INTERVAL_MS) {
            pause(Reason.REJECTED);
        } else {
            // Wait from the actual callback using the completed point's own interval.
            // Slow callbacks NEVER produce catch-up bursts.
            queue(nextIntervalMs, expectedGeneration);
        }
    }

    private void clearQueued() {
        if (queued != null) timer.remove(queued);
        if (timeout != null) timer.remove(timeout);
        queued = null;
        timeout = null;
    }
}
