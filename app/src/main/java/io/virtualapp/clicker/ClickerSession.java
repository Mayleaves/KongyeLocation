package io.virtualapp.clicker;

/** In-memory authorization only. Never encode this object in preferences, a Bundle, or an Intent. */
final class ClickerSession {
    final String hostPackage;
    final String packageName;
    final int userId;
    final long launchedAt;
    private int windowId = -1;
    private String windowPackage;
    private String activityClass;
    private int taskId = -1;
    private int pid = -1;

    ClickerSession(String hostPackage, String packageName, int userId, long launchedAt) {
        if (hostPackage == null || packageName == null || hostPackage.equals(packageName)
                || !packageName.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+") || userId < -1) {
            throw new IllegalArgumentException("Invalid launch route");
        }
        this.hostPackage = hostPackage;
        this.packageName = packageName;
        this.userId = userId;
        this.launchedAt = launchedAt;
    }

    boolean acceptsPackage(String observed) {
        return packageName.equals(observed) || (userId >= 0 && hostPackage.equals(observed));
    }

    boolean authorize(int id, String observedPackage, String verifiedActivity,
                      int verifiedTaskId, int verifiedPid, long eventTime, boolean identityVerified) {
        invalidate();
        if (!identityVerified || id < 0 || !acceptsPackage(observedPackage)
                || verifiedActivity == null || verifiedActivity.isEmpty() || eventTime < launchedAt
                || (userId >= 0 && (verifiedTaskId < 0 || verifiedPid <= 0))) return false;
        windowId = id;
        windowPackage = observedPackage;
        activityClass = verifiedActivity;
        taskId = verifiedTaskId;
        pid = verifiedPid;
        return true;
    }

    boolean matches(int id, String observedPackage, String verifiedActivity,
                    int verifiedTaskId, int verifiedPid) {
        return windowId >= 0 && windowId == id && windowPackage.equals(observedPackage)
                && activityClass.equals(verifiedActivity) && taskId == verifiedTaskId && pid == verifiedPid;
    }

    boolean authorized() { return windowId >= 0; }
    int windowId() { return windowId; }

    void invalidate() {
        windowId = -1;
        windowPackage = null;
        activityClass = null;
        taskId = -1;
        pid = -1;
    }
}
