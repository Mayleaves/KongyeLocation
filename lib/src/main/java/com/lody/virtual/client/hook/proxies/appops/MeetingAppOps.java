package com.lody.virtual.client.hook.proxies.appops;

/** Only translate the identity of the calling guest. The system decides access. */
final class MeetingAppOps {
    private static final int SYSTEM_ALERT_WINDOW = 24;
    private static final int CAMERA = 26;
    private static final int RECORD_AUDIO = 27;

    private MeetingAppOps() {}

    static boolean isSelfQuery(int op, int uid, String pkg, String guest, String host,
                               int realUid, int virtualUid, int appId) {
        if (op != SYSTEM_ALERT_WINDOW && op != CAMERA && op != RECORD_AUDIO) return false;
        if (!"com.tencent.wework".equals(guest)) return false;
        if (!guest.equals(pkg) && !host.equals(pkg)) return false;
        return uid == realUid || uid == virtualUid || uid == appId;
    }
}
