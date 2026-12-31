package io.virtualapp.ui;

/** Startup presentation only; never skips engine initialization or permission handling. */
public final class StartupPolicy {
    private StartupPolicy() { }

    public static boolean shouldPlaySplash(boolean enabled, boolean restored, boolean skipOnce, boolean replay) {
        return enabled && (replay || (!restored && !skipOnce));
    }
}
