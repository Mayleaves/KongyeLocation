package com.lody.virtual.client.hook.proxies.appops;

public final class MeetingAppOpsCheck {
    private static final String W = "com.tencent.wework";
    private static final String H = "com.kongye.sandbox.meetinglab";

    private static void verify(boolean expected, int op, int uid, String pkg, String guest) {
        if (MeetingAppOps.isSelfQuery(op, uid, pkg, guest, H, 10543, 110012, 10012) != expected) {
            throw new AssertionError(op + " " + uid + " " + pkg);
        }
    }

    public static void main(String[] args) {
        for (int op : new int[]{24, 26, 27}) {
            for (int uid : new int[]{10543, 110012, 10012}) {
                verify(true, op, uid, W, W);
                verify(true, op, uid, H, W);
                verify(false, op, uid, "com.tencent.mm", W);
                verify(false, op, uid, W, "com.tencent.mm");
            }
            verify(false, op, 210012, W, W);
            verify(false, op, 0, W, W);
        }
        for (int op : new int[]{0, 1, 25, 28, 59, 60, 81, 82, 83, 85}) {
            verify(false, op, 110012, W, W);
        }
        System.out.println("PASS: 52 identity and operation checks");
    }
}
