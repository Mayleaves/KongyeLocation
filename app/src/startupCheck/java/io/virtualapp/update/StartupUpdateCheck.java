package io.virtualapp.update;

import io.virtualapp.ui.StartupPolicy;

/** Exercise production decisions without mocking Android or making network requests. */
public final class StartupUpdateCheck {
    private static int assertions;

    public static void main(String[] args) {
        splash();
        versions();
        silentChecks();
        announcements();
        System.out.println("StartupUpdateCheck: " + assertions + " assertions passed");
    }

    private static void splash() {
        check(StartupPolicy.shouldPlaySplash(true, false, false, false), "Default cold launch lost its animation");
        check(!StartupPolicy.shouldPlaySplash(false, false, false, false), "Disabled animation still played");
        for (boolean restored : new boolean[]{false, true}) for (boolean skip : new boolean[]{false, true}) {
            check(!StartupPolicy.shouldPlaySplash(false, restored, skip, true), "A replay overrode user preference");
        }
        check(!StartupPolicy.shouldPlaySplash(true, true, false, false), "Activity restore replayed the animation");
        check(!StartupPolicy.shouldPlaySplash(true, false, true, false), "One-time skip was ignored");
        check(StartupPolicy.shouldPlaySplash(true, true, true, true), "Explicit enabled replay was ignored");
        check(StartupPolicy.shouldPlaySplash(true, false, false, false), "Re-enabling did not restore cold-launch behavior");
    }

    private static void versions() {
        equal("1.0.29", UpdatePolicy.normalizeVersion(" v1.0.29 "));
        equal("1.0.29", UpdatePolicy.normalizeVersion("V1.0.29-lab"));
        equal("0.0.0", UpdatePolicy.normalizeVersion(null));
        equal("0.0.0", UpdatePolicy.normalizeVersion(""));
        equal(0, UpdatePolicy.compareVersions("v1.0.29", "1.0.29"));
        equal(0, UpdatePolicy.compareVersions("1.0", "1.0.0"));
        equal(1, UpdatePolicy.compareVersions("1.0.30", "1.0.29"));
        equal(-1, UpdatePolicy.compareVersions("1.0.9", "1.0.29"));
        equal(1, UpdatePolicy.compareVersions("2.0.0", "1.99.99"));
        equal(UpdatePolicy.Status.AVAILABLE, UpdatePolicy.status("1.0.29", "1.0.30"));
        equal(UpdatePolicy.Status.CURRENT, UpdatePolicy.status("1.0.29", "v1.0.29"));
        equal(UpdatePolicy.Status.AHEAD, UpdatePolicy.status("1.0.30", "1.0.29"));
        equal(UpdatePolicy.Status.FAILED, UpdatePolicy.status("1.0.29", null));
        for (String tag : new String[]{"v1.0.29", "1.0.29", "V2.0", "v1.0.29.1"}) {
            check(UpdatePolicy.isReleaseTag(tag), "Valid release tag rejected");
        }
        for (String tag : new String[]{"", "main", "v1.0.30-beta", "v1", "1.0.29/evil", "../1.0.29", "1.0.0.0.1"}) {
            check(!UpdatePolicy.isReleaseTag(tag), "Invalid or prerelease tag accepted");
        }
    }

    private static void silentChecks() {
        long now = 2L * UpdatePolicy.SILENT_INTERVAL_MS;
        check(UpdatePolicy.silentCheckDue(now, 0, 0, false), "First launch failed to check");
        check(!UpdatePolicy.silentCheckDue(now, now - 100, now - 100, true), "Valid cache triggered duplicate network work");
        check(UpdatePolicy.silentCheckDue(now, now - UpdatePolicy.SILENT_INTERVAL_MS, 0, true), "Expired cache was not refreshed");
        check(!UpdatePolicy.silentCheckDue(now, 0, now - 100, false), "Offline launch immediately retried");
        check(UpdatePolicy.silentCheckDue(now, 0, now - UpdatePolicy.FAILURE_RETRY_MS, false), "Failure retry never became due");
        check(!UpdatePolicy.silentCheckDue(now, now - UpdatePolicy.SILENT_INTERVAL_MS, now - 100, true), "Repeated failed launches retried network work");
        check(UpdatePolicy.silentCheckDue(now, now + 100, now + 100, true), "Clock adjustment suppressed checks forever");
        check(UpdatePolicy.silentCheckDue(now, now - 100, 0, false), "Missing cache was treated as a usable result");
    }

    private static void announcements() {
        check(!UpdatePolicy.announcementDue("1.0.29", null), "First install got an upgrade notice");
        check(!UpdatePolicy.announcementDue("1.0.29", ""), "Uninitialized notice state prompted");
        check(!UpdatePolicy.announcementDue("1.0.29", "1.0.29"), "The same version prompted twice");
        check(UpdatePolicy.announcementDue("1.0.30", "1.0.29"), "An upgrade lost its announcement");
        check(!UpdatePolicy.announcementDue("1.0.30", "1.0.30"), "Acknowledged upgrade prompted again");
    }

    private static void equal(Object expected, Object actual) {
        check(expected.equals(actual), "Expected " + expected + ", got " + actual);
    }

    private static void check(boolean value, String message) {
        assertions++;
        if (!value) throw new AssertionError(message);
    }
}
