package com.lody.virtual.client.stub;

/** One picker return, confined to the relay's main thread. */
final class MeetingShareFlow {
    private boolean inResult;
    private boolean resumed;
    private boolean switched;

    void granted() {
        inResult = true;
        resumed = switched = false;
    }

    void resumed() {
        resumed = inResult;
        switched = false;
    }

    void paused() {
        // The app selector temporarily resumes the relay to deliver the grant,
        // then restores PAUSED in the same transaction. A later Home press
        // or a normal finish after a display grant must not take this path.
        switched = inResult && resumed;
        resumed = false;
    }

    void endTransaction() {
        inResult = false;
    }

    boolean takeSwitch() {
        boolean result = switched;
        switched = inResult = resumed = false;
        return result;
    }
}
