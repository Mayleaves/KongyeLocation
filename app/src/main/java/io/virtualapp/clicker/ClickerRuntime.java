package io.virtualapp.clicker;

/** Shared host controls; execution and authorization remain backend-specific. */
interface ClickerRuntime {
    String getPackageName();
    boolean connected();
    String statusText();
    boolean requestLaunch(long token, String packageName, int userId, long launchedAt);
    void cancelLaunch(long token);
    void closeSession();
    void restoreControls();
    void hideControls();
    void hostUiResumed();
    void pauseForEdit();
    void profileChanged();
    void preferencesChanged();
}
