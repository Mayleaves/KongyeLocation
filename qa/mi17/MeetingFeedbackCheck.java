package io.virtualapp;

public final class MeetingFeedbackCheck {
    private static int checks;
    private static void expect(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
        checks++;
    }
    public static void main(String[] args) {
        int mute = MeetingMicTiming.action("静音");
        int unmute = MeetingMicTiming.action("解除静音");
        expect(1, mute);
        expect(2, unmute);
        expect(unmute, MeetingMicTiming.action("取消静音"));
        for (String other : new String[]{null, "", "静音全部", "共享", "开启视频", "麦克风"}) {
            expect(0, MeetingMicTiming.action(other));
        }
        for (int old : new int[]{mute, unmute}) {
            int next = old == mute ? unmute : mute;
            expect(MeetingMicTiming.QUIET, MeetingMicTiming.state(0, old, 0));
            expect(MeetingMicTiming.WAITING, MeetingMicTiming.state(old, old, 0));
            expect(MeetingMicTiming.WAITING, MeetingMicTiming.state(old, old, 16));
            expect(MeetingMicTiming.CHANGED, MeetingMicTiming.state(old, next, 0));
            if (!MeetingMicTiming.message(old, true).contains("未确认")
                    || !MeetingMicTiming.message(old, false).startsWith("等待"))
                throw new AssertionError("Do not announce unconfirmed mic state");
            expect(MeetingMicTiming.WAITING, MeetingMicTiming.state(old, old, 240));
            expect(MeetingMicTiming.WAITING, MeetingMicTiming.state(old, 0, 1000));
            expect(MeetingMicTiming.WAITING, MeetingMicTiming.state(old, old, 2999));
            expect(MeetingMicTiming.TIMEOUT, MeetingMicTiming.state(old, old, 3000));
            expect(MeetingMicTiming.CHANGED, MeetingMicTiming.state(old, next, 80));
            expect(MeetingMicTiming.CHANGED, MeetingMicTiming.state(old, next, 2999));
        }
        System.out.println("PASS: " + checks + " meeting action and timing checks");
    }
}
