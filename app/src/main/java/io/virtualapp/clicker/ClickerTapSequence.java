package io.virtualapp.clicker;

/** One fixed DOWN/UP pair. An uncertain DOWN is released once, never retried. */
final class ClickerTapSequence {
    static final int DOWN = 0;
    static final int UP = 1;

    interface Clock {
        long now();
        void waitMs(int milliseconds);
    }

    interface Injector {
        boolean send(int action, long downTime, long eventTime, int x, int y, int targetUid);
    }

    private ClickerTapSequence() { }

    static boolean tap(Clock clock, Injector injector, int x, int y, int pressMs, int targetUid) {
        if (clock == null || injector == null || x < 0 || y < 0 || targetUid < 10000
                || pressMs < ClickerProfile.MIN_PRESS_MS || pressMs > ClickerProfile.MAX_PRESS_MS) return false;
        long downTime = clock.now();
        boolean downAccepted = false;
        boolean upAccepted;
        try {
            downAccepted = injector.send(DOWN, downTime, downTime, x, y, targetUid);
            if (downAccepted) clock.waitMs(pressMs);
        } finally {
            // Complete the original pointer lifecycle even after an uncertain submission.
            // This is the one UP of this pair, not another DOWN or a failed-tap retry.
            upAccepted = injector.send(UP, downTime, clock.now(), x, y, targetUid);
        }
        return downAccepted && upAccepted;
    }
}
