package io.virtualapp.clicker;

/** Standalone JVM checks for the production launch/acquisition state, with an explicit fake clock. */
public final class ClickerLaunchLifecycleCheck {
    private static final String HOST = "host.debug";
    private static final String TARGET = "target.app";
    private static int assertions;

    public static void main(String[] args) {
        savedAuthorizationDoesNotRequireBinding();
        disconnectedLaunchAndSingleHandoff();
        newestLaunchAndStaleCancellation();
        expirationUsesTheExplicitLaunchTime();
        closeDisableAndHostIsolation();
        acquisitionWithoutAnEvent();
        nativeWindowOnlyIdentity();
        virtualIdentityIsNotWindowOnly();
        System.out.println("ClickerLaunchLifecycleCheck: " + assertions + " assertions passed");
    }

    private static void savedAuthorizationDoesNotRequireBinding() {
        String service = "io.virtualapp.clicker.ClickerAccessibilityService";
        String own = HOST + "/" + service;
        check(ClickerServiceAuthorization.isGranted(true, own, HOST, service), "Saved authorization depended on a bound service");
        check(ClickerServiceAuthorization.isGranted(true, "other.app/other.Service:" + own, HOST, service), "Other authorized services hid the host grant");
        check(ClickerServiceAuthorization.isGranted(true, own + ":other.app/other.Service", HOST, service), "A following service hid the host grant");
        check(!ClickerServiceAuthorization.isGranted(false, own, HOST, service), "The system-wide accessibility switch was ignored");
        check(!ClickerServiceAuthorization.isGranted(true, null, HOST, service), "Missing saved authorization was accepted");
        check(!ClickerServiceAuthorization.isGranted(true, "", HOST, service), "Empty saved authorization was accepted");
        check(!ClickerServiceAuthorization.isGranted(true, "host.release/" + service, HOST, service), "Release consent authorized the debug host");
        check(!ClickerServiceAuthorization.isGranted(true, HOST + "/other.Service", HOST, service), "Another service authorized the clicker");
        check(!ClickerServiceAuthorization.isGranted(true, HOST + "/.ClickerAccessibilityService", HOST, service), "A different package-relative class was accepted");
        check(ClickerServiceAuthorization.isGranted(true, HOST + "/.OwnService", HOST, HOST + ".OwnService"), "A valid short component name was rejected");
        check(!ClickerServiceAuthorization.isGranted(true, ":invalid:/service:" + HOST + "/", HOST, service), "Malformed saved components were accepted");
    }

    private static ClickerLaunchRequests.Request request(long token, long launchedAt) {
        return new ClickerLaunchRequests.Request(token, HOST, TARGET, 3, launchedAt);
    }

    private static void disconnectedLaunchAndSingleHandoff() {
        ClickerLaunchRequests launches = new ClickerLaunchRequests();
        check(launches.offer(request(1, 100)), "An explicit disconnected launch could not wait");
        ClickerLaunchRequests.Request pending = launches.pending(HOST, 500);
        check(pending != null && pending.token == 1, "Launch was lost before service attachment");
        equal(19_600L, pending.remainingMs(500));
        // Service rejection must not consume it; Controller removes only after acceptance.
        equal(1L, launches.pending(HOST, 501).token);
        launches.delivered(1);
        check(launches.pending(HOST, 502) == null, "An accepted handoff remained queued");
        check(launches.pending(HOST, 600) == null, "A reconnection replayed an old target");
        check(!launches.offer(request(1, 600)), "An old handed-off token was replayed");
    }

    private static void newestLaunchAndStaleCancellation() {
        ClickerLaunchRequests launches = new ClickerLaunchRequests();
        launches.offer(request(1, 100));
        launches.offer(request(2, 200));
        check(!launches.offer(request(1, 300)), "An older request overwrote the newest one");
        launches.cancel(1);
        launches.delivered(1);
        launches.expire(1, 20_100);
        equal(2L, launches.pending(HOST, 20_100).token);
        launches.cancel(2);
        check(launches.pending(HOST, 20_101) == null, "Cancel did not clear the pending launch");
        launches.offer(request(3, 21_000));
        launches.cancel(2);
        equal(3L, launches.pending(HOST, 21_001).token);
        launches.delivered(3);
        launches.cancel(2);
        check(launches.pending(HOST, 21_002) == null, "Cancellation recreated a consumed request");
    }

    private static void expirationUsesTheExplicitLaunchTime() {
        ClickerLaunchRequests launches = new ClickerLaunchRequests();
        launches.offer(request(1, 100));
        ClickerLaunchRequests.Request pending = launches.pending(HOST, 20_099);
        check(pending != null, "The request expired before its 20-second limit");
        equal(1L, pending.remainingMs(20_099));
        ClickerTargetAcquisition acquisition = new ClickerTargetAcquisition();
        acquisition.begin(pending.launchedAt); // Attachment does not start another 20 seconds.
        equal(1L, acquisition.remainingMs(20_099));
        equal(0L, acquisition.remainingMs(20_100));
        launches.expire(1, 20_100);
        check(launches.pending(HOST, 20_100) == null, "An expired request reached the service");
        launches.offer(request(2, 21_000));
        check(launches.pending(HOST, 41_000) == null, "Lazy expiration retained a request");
        equal(0L, ClickerLaunchRequests.remainingMs(100, 99));
        equal(0L, ClickerLaunchRequests.remainingMs(100, Long.MAX_VALUE));
        rejected(() -> request(3, -1));
        rejected(() -> request(0, 100));
        rejected(() -> new ClickerLaunchRequests.Request(3, HOST, HOST, 0, 100));
        rejected(() -> new ClickerLaunchRequests.Request(3, HOST, TARGET, -2, 100));
    }

    private static void closeDisableAndHostIsolation() {
        ClickerLaunchRequests launches = new ClickerLaunchRequests();
        launches.offer(request(1, 100));
        check(launches.pending("host.release", 101) == null, "A different host consumed debug identity");
        launches.clear("host.release");
        equal(1L, launches.pending(HOST, 102).token);
        launches.clear(HOST); // Shared close/hide/disable cleanup.
        check(launches.pending(HOST, 103) == null, "Close/disable retained a disconnected launch");
        check(!launches.offer(request(1, 104)), "A closed old token was accepted again");
        check(launches.offer(request(2, 105)), "A fresh explicit launch could not follow close");
        equal(2L, launches.pending(HOST, 106).token);
        launches.clear(HOST);
        check(launches.pending(HOST, 107) == null, "A second close failed to clean up");
    }

    private static void acquisitionWithoutAnEvent() {
        ClickerTargetAcquisition acquisition = new ClickerTargetAcquisition();
        acquisition.begin(100);
        check(acquisition.waiting(), "A launch skipped target acquisition");
        check(acquisition.shouldPoll(false), "No visible overlay/event left acquisition without a poll");
        acquisition.await(5_000); // Missing metadata/event must not reset the pending deadline.
        equal(15_100L, acquisition.remainingMs(5_000));
        acquisition.await(15_000); // Identity ready but show/addView still failed: retain the SAME deadline.
        equal(5_100L, acquisition.remainingMs(15_000));
        check(acquisition.shouldPoll(false), "An unattached control lost its pending poll");
        acquisition.await(20_099);
        equal(1L, acquisition.remainingMs(20_099));
        equal(0L, acquisition.remainingMs(20_100));
        check(!acquisition.acquired(20_100), "A late metadata/window result bypassed the deadline");
        acquisition.clear();
        acquisition.begin(21_000);
        check(acquisition.acquired(21_100), "A visible verified target did not complete acquisition");
        check(!acquisition.waiting(), "A verified target remained pending");
        check(acquisition.shouldPoll(true), "Visible controls lost their safety checks");
        check(!acquisition.shouldPoll(false), "Invisible nonpending state kept polling");
        acquisition.await(30_000); // A return from configuration can acquire display, not playback.
        check(acquisition.shouldPoll(false), "Return-to-target acquisition depended on another event");
        acquisition.await(31_000);
        equal(19_000L, acquisition.remainingMs(31_000));
        acquisition.clear();
        check(!acquisition.waiting() && !acquisition.shouldPoll(false), "End/disable left acquisition active");
        equal(0L, acquisition.remainingMs(31_001));
    }

    private static void nativeWindowOnlyIdentity() {
        ClickerSession session = new ClickerSession(HOST, TARGET, -1, 100);
        check(!session.authorizeWindow(7, HOST, 101, true), "Native identity authorized host UI");
        check(!session.authorizeWindow(7, "other.app", 101, true), "Native identity authorized another app");
        check(!session.authorizeWindow(7, TARGET, 99, true), "A prelaunch window was accepted as fresh");
        check(!session.authorizeWindow(7, TARGET, 101, false), "An unverified window acquired authority");
        check(!session.authorizeWindow(-1, TARGET, 101, true), "An unknown window ID acquired authority");
        check(session.authorizeWindow(7, TARGET, 101, true), "The exact verified native window was rejected");
        check(session.matchesWindow(7, TARGET), "A bound native window did not match");
        check(!session.matchesWindow(8, TARGET), "A replacement/dialog window retained authority");
        check(!session.matchesWindow(7, "other.app"), "Another package retained native authority");
        check(!session.matches(7, TARGET, "InventedActivity", -1, -1), "Window-only identity fabricated an Activity");
        session.invalidate();
        check(!session.authorized() && !session.matchesWindow(7, TARGET), "Invalidation retained native authority");
        check(!session.authorizeWindow(8, TARGET, 102, true), "A dialog/replacement rebound a native launch");
        check(session.authorizeWindow(7, TARGET, 103, true), "The same verified window could not recover display");
        session.invalidate();
        check(!session.authorize(8, TARGET, "TargetActivity", -1, -1, 104, true), "Activity verification bypassed the native window lock");
        ClickerSession fresh = new ClickerSession(HOST, TARGET, -1, 105);
        check(fresh.authorizeWindow(8, TARGET, 106, true), "A NEW explicit launch could not bind a new window");
    }

    private static void virtualIdentityIsNotWindowOnly() {
        ClickerSession session = new ClickerSession(HOST, TARGET, 3, 100);
        check(!session.authorizeWindow(7, HOST, 101, true), "A virtual user bypassed task/process verification");
        check(!session.authorizeWindow(7, TARGET, 101, true), "A virtual target acquired native window-only identity");
        check(!session.authorize(7, HOST, "TargetActivity", -1, 1_000, 101, true), "A virtual target without a task was accepted");
        check(!session.authorize(7, HOST, "TargetActivity", 80, -1, 101, true), "A virtual target without a PID was accepted");
        check(session.authorize(7, HOST, "TargetActivity", 80, 1_000, 101, true), "The verified virtual binding was rejected");
        check(!session.matches(7, HOST, "TargetActivity", 81, 1_000), "A different virtual task retained authority");
        check(!session.matches(7, HOST, "TargetActivity", 80, 1_001), "A different virtual process retained authority");
        check(!session.matchesWindow(7, HOST), "A virtual binding matched the native-only interface");
    }

    private static void equal(long expected, long actual) {
        check(expected == actual, "Expected " + expected + ", got " + actual);
    }

    private static void rejected(Runnable operation) {
        try {
            operation.run();
            throw new AssertionError("Invalid input was accepted");
        } catch (IllegalArgumentException expected) { assertions++; }
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
