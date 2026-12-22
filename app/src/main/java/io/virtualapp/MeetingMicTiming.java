package io.virtualapp;

final class MeetingMicTiming {
    static final int QUIET = 0, WAITING = 1, CHANGED = 2, TIMEOUT = 3;
    static final int TIMEOUT_MS = 3000;

    static String message(int action, boolean timeout) {
        if (action == 1) return timeout ? "静音未确认，请检查会议状态" : "等待静音确认…";
        return timeout ? "解除静音未确认，请检查会议状态" : "等待解除静音确认…";
    }

    static int action(CharSequence label) {
        if (label == null) return 0;
        if ("静音".contentEquals(label)) return 1;
        if ("解除静音".contentEquals(label) || "取消静音".contentEquals(label)) return 2;
        return 0;
    }

    static int state(int initial, int current, long elapsedMs) {
        if (initial != 0 && current != 0 && current != initial) return CHANGED;
        if (initial == 0) return QUIET;
        return elapsedMs >= TIMEOUT_MS ? TIMEOUT : WAITING;
    }
}
