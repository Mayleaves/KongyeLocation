package io.virtualapp.clicker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Standalone JVM checks for production scheduling and geometry, with no device input. */
public final class ClickerPolicyCheck {
    private static int assertions;

    public static void main(String[] args) {
        profiles();
        positions();
        docking();
        sessions();
        completionDriven();
        perPointCompletionDelays();
        finiteAndResume();
        cancellationAndTimeout();
        staleCallbacks();
        failuresDoNotRetry();
        directTapSequence();
        System.out.println("ClickerPolicyCheck: " + assertions + " assertions passed");
    }

    private static void profiles() {
        ClickerProfile defaults = ClickerProfile.defaults();
        equal(1, defaults.pressDurationMs);
        equal(1, defaults.intervalMs);
        equal(0, defaults.clickCount);
        equal(0, defaults.offsetRadiusPx);
        check(!defaults.hasPosition(), "A fresh draft already contains a point");
        ClickerProfile minimum = defaults.withParameters(1, 0, 0);
        equal(1, minimum.intervalMs);
        equal(1, minimum.pressDurationMs);
        check(minimum.equals(defaults.withParameters(1, 0, 0)), "Configuration equality failed");
        ClickerProfile longPress = minimum.withParameters(2_000, 1, 0, 0);
        equal(2_000, longPress.pressDurationMs);
        check(longPress.withParameters(1, 0, 0).pressDurationMs == 2_000, "Legacy parameter edit reset press duration");
        check(!longPress.equals(minimum), "Press duration was omitted from profile equality");
        rejected(() -> defaults.withParameters(0, 1, 0, 0));
        rejected(() -> defaults.withParameters(2_001, 1, 0, 0));
        rejected(() -> defaults.withParameters(0, 0, 0));
        rejected(() -> defaults.withParameters(-1, 0, 0));
        rejected(() -> defaults.withParameters(86_400_001, 0, 0));
        rejected(() -> defaults.withParameters(1, -1, 0));
        rejected(() -> defaults.withParameters(1, 0, -1));
        rejected(() -> defaults.withParameters(1, 0, 10_001));
        equal(Integer.MAX_VALUE, defaults.withParameters(86_400_000, Integer.MAX_VALUE, 10_000).clickCount);
        ClickerProfile point = minimum.withPosition(200.25f, 600.5f, 1080, 2400, 0);
        check(point.fitsDisplay(1080, 2400, 0), "Saved physical point did not match its display");
        check(!point.fitsDisplay(2400, 1080, 1), "Rotation silently reused old coordinates");
        check(!point.fitsDisplay(1080, 2400, 2), "180 degree rotation silently reused a point");
        check(!point.fitsDisplay(1440, 3200, 0), "A resolution change silently reused a point");
        rejected(() -> minimum.withPosition(Float.NaN, 100, 1080, 2400, 0));
        rejected(() -> minimum.withPosition(Float.POSITIVE_INFINITY, 100, 1080, 2400, 0));
        rejected(() -> minimum.withPosition(1080, 100, 1080, 2400, 0));
        rejected(() -> minimum.withPosition(-1, 100, 1080, 2400, 0));
        rejected(() -> minimum.withPosition(100, 100, 1080, 2400, 4));
        equal("计划甲", ClickerProfile.validateName(" 计划甲 "));
        rejected(() -> ClickerProfile.validateName(" "));
        rejected(() -> ClickerProfile.validateName("bad\nname"));
        rejected(() -> point.identified("id", " padded "));
    }

    private static void positions() {
        ClickerGeometry.Bounds safe = new ClickerGeometry.Bounds(0, 60, 1080, 2300);
        ClickerGeometry.Bounds controls = new ClickerGeometry.Bounds(20, 80, 240, 700);
        List<ClickerGeometry.Bounds> blocked = Collections.singletonList(controls);
        check(ClickerGeometry.allows(500, 1000, 0, safe, blocked), "A safe exact point was rejected");
        check(!ClickerGeometry.allows(100, 100, 0, safe, blocked), "A point inside controls was allowed");
        check(!ClickerGeometry.allows(240, 500, 0, safe, blocked), "A point on a controls edge was allowed");
        check(!ClickerGeometry.allows(250, 500, 20, safe, blocked), "An offset disk touching controls was allowed");
        check(!ClickerGeometry.allows(500, 40, 0, safe, blocked), "A status bar point was allowed");
        check(!ClickerGeometry.allows(500, 2320, 0, safe, blocked), "A navigation bar point was allowed");
        check(!ClickerGeometry.allows(1070, 1000, 20, safe, blocked), "An offset disk crossed the screen edge");
        check(!ClickerGeometry.allows(Float.NaN, 1000, 0, safe, blocked), "NaN coordinates were allowed");
        check(!ClickerGeometry.allows(500, 1000, 0, new ClickerGeometry.Bounds(0, 0, 0, 0), blocked), "Empty window was allowed");
        List<ClickerGeometry.Bounds> system = Arrays.asList(controls, new ClickerGeometry.Bounds(400, 900, 600, 1100));
        check(!ClickerGeometry.allows(500, 1000, 0, safe, system), "Another window's region was allowed");
        float[] exact = ClickerGeometry.sample(500.25f, 1000.5f, 0, new Random(4));
        equal(500.25f, exact[0]);
        equal(1000.5f, exact[1]);
        Random random = new Random(37);
        for (int i = 0; i < 200; i++) {
            float[] point = ClickerGeometry.sample(500, 1000, 80, random);
            double dx = point[0] - 500;
            double dy = point[1] - 1000;
            check(dx * dx + dy * dy <= 80 * 80 + 0.01, "A sampled offset exceeded its radius");
            check(ClickerGeometry.allows(point[0], point[1], 0, safe, blocked), "A sample escaped the verified disk");
        }
    }

    private static void docking() {
        ClickerGeometry.Bounds safe = new ClickerGeometry.Bounds(20, 60, 1060, 2300);
        equal(1012, ClickerDock.edgeX(true, 48, safe));
        equal(20, ClickerDock.edgeX(false, 48, safe));
        equal(60, ClickerDock.keepY(-200, 48, safe));
        equal(2252, ClickerDock.keepY(3000, 48, safe));
        check(ClickerDock.rightSide(900, 48, safe), "Right-side release did not dock right");
        check(!ClickerDock.rightSide(100, 48, safe), "Left-side release did not dock left");
        ClickerGeometry.Bounds capsule = ClickerDock.capsule(48);
        equal(18f, capsule.right - capsule.left);
        equal(36f, capsule.bottom - capsule.top);
        equal(6f, capsule.top);
        equal(42f, capsule.bottom);
        rejected(() -> ClickerDock.capsule(0));
        rejected(() -> ClickerDock.capsule(-1));
        for (boolean right : new boolean[]{false, true}) {
            int x = ClickerDock.edgeX(right, 48, safe);
            check(safe.covers(new ClickerGeometry.Bounds(x, 100, x + 48, 148)),
                    "The full capsule touch window escaped the target's safe bounds");
            float shift = ClickerDock.capsuleShift(right, 48);
            equal(right ? 27f : 3f, capsule.left + shift);
            equal(right ? 45f : 21f, capsule.right + shift);
            for (int step = 0; step <= 10; step++) {
                float current = shift * step / 10f;
                check(capsule.left + current >= 3f && capsule.right + current <= 45f,
                        "A docking frame clipped the capsule or lost its outer padding");
            }
        }
        ClickerGeometry.Bounds target = new ClickerGeometry.Bounds(400, 2100, 600, 2200);
        check(ClickerDock.overClose(500, 2150, target), "Bottom close target did not accept a release");
        check(!ClickerDock.overClose(300, 2150, target), "A release outside the close target closed controls");
        check(!ClickerDock.overClose(500, 2150, null), "Missing close target accepted a release");
    }

    private static void sessions() {
        ClickerSession clone = new ClickerSession("host.debug", "target.app", 3, 100);
        check(!clone.authorized(), "A new launch automatically authorized a window");
        check(clone.acceptsPackage("host.debug"), "Host metadata could not be examined");
        check(!clone.acceptsPackage("other.app"), "A foreign package was allowed");
        check(!clone.authorize(4, "host.debug", "Stub", 80, 1000, 101, false), "An unverified host stub granted authority");
        check(!clone.authorize(4, "host.debug", "TargetActivity", 80, -1, 101, true), "A clone without process identity was allowed");
        check(!clone.authorize(4, "host.debug", "TargetActivity", 80, 1000, 99, true), "A prelaunch event granted authority");
        check(clone.authorize(4, "host.debug", "TargetActivity", 80, 1000, 101, true), "Verified target did not authorize");
        check(clone.matches(4, "host.debug", "TargetActivity", 80, 1000), "A locked window did not match");
        check(!clone.matches(5, "host.debug", "TargetActivity", 80, 1000), "Window replacement retained authority");
        check(!clone.matches(4, "host.debug", "SettingsActivity", 80, 1000), "Host Settings retained authority");
        check(!clone.matches(4, "host.debug", "TargetActivity", 81, 1000), "Another task retained authority");
        check(!clone.matches(4, "host.debug", "TargetActivity", 80, 1001), "A process restart retained authority");
        clone.invalidate();
        check(!clone.authorized(), "Leaving the target did not invalidate its window");
        check(!clone.matches(4, "host.debug", "TargetActivity", 80, 1000), "Invalidated authority could still dispatch");
        ClickerSession nativeApp = new ClickerSession("host.debug", "target.app", -1, 100);
        check(!nativeApp.acceptsPackage("host.debug"), "A native target authorized the host home");
        check(nativeApp.authorize(7, "target.app", "TargetActivity", -1, -1, 100, true), "Verified native target was rejected");
        rejected(() -> new ClickerSession("host.debug", "host.debug", 0, 100));
        rejected(() -> new ClickerSession("host.debug", "target.app", -2, 100));
        check(!new ClickerSession("host.debug", "target.app", 3, 100).authorized(), "A process-new session resumed authority");
    }

    private static void completionDriven() {
        Fixture f = new Fixture();
        check(f.scheduler.start(1, 0, true), "The 1ms configuration was rejected");
        f.timer.advance(ClickerScheduler.START_SETTLE_MS - 1);
        equal(0, f.dispatcher.sent);
        f.timer.advance(1);
        equal(1, f.dispatcher.sent);
        f.timer.advance(700);
        equal(1, f.dispatcher.sent);
        check(f.scheduler.hasInFlight(), "The current gesture lost its lock");
        f.dispatcher.complete();
        equal(1L, f.scheduler.completedCount());
        equal(1, f.dispatcher.sent);
        f.timer.advance(1);
        equal(2, f.dispatcher.sent);
        for (int i = 0; i < 20; i++) {
            f.dispatcher.complete();
            f.timer.advance(1);
        }
        check(f.scheduler.isRunning(), "Zero limit did not remain unlimited");
        f.scheduler.pause(ClickerScheduler.Reason.USER);
        equal(0, f.timer.tasks.size());
        check(!f.scheduler.start(1, 0, false), "Start overlapped the previous in-flight gesture");
        f.dispatcher.complete();
        f.timer.advance(10000);
        equal(22, f.dispatcher.sent);
    }

    private static void perPointCompletionDelays() {
        Fixture f = new Fixture();
        check(f.scheduler.start(100, 4, true), "Per-point schedule did not start");
        f.timer.advance(ClickerScheduler.START_SETTLE_MS);
        equal(1, f.dispatcher.sent);
        f.dispatcher.completeWith(120); // completed point A waits its own 120ms interval
        f.timer.advance(119);
        equal(1, f.dispatcher.sent);
        f.timer.advance(1);
        equal(2, f.dispatcher.sent);
        f.dispatcher.completeWith(300); // completed point B waits its own 300ms interval
        f.timer.advance(299);
        equal(2, f.dispatcher.sent);
        f.timer.advance(1);
        equal(3, f.dispatcher.sent);
        f.dispatcher.completeWith(120);
        f.timer.advance(120);
        equal(4, f.dispatcher.sent);
        check(f.scheduler.hasInFlight(), "The fourth gesture lost its lock");
        f.dispatcher.completeWith(300);
        equal(4L, f.scheduler.completedCount());
        equal(ClickerScheduler.Reason.COMPLETE, f.scheduler.reason());
        equal(0, f.timer.tasks.size());

        Fixture legacy = new Fixture();
        legacy.scheduler.start(7, 0, true);
        legacy.timer.advance(ClickerScheduler.START_SETTLE_MS);
        legacy.dispatcher.complete(); // old callback keeps fixed start interval
        legacy.timer.advance(6);
        equal(1, legacy.dispatcher.sent);
        legacy.timer.advance(1);
        equal(2, legacy.dispatcher.sent);

        Fixture invalid = new Fixture();
        invalid.scheduler.start(100, 0, true);
        invalid.timer.advance(ClickerScheduler.START_SETTLE_MS);
        invalid.dispatcher.completeWith(0);
        equal(ClickerScheduler.Reason.REJECTED, invalid.scheduler.reason());
        equal(0, invalid.timer.tasks.size());
        invalid.timer.advance(10000);
        equal(1, invalid.dispatcher.sent);

        Fixture paused = new Fixture();
        paused.scheduler.start(100, 0, true);
        paused.timer.advance(ClickerScheduler.START_SETTLE_MS);
        paused.dispatcher.completeWith(500);
        paused.scheduler.pause(ClickerScheduler.Reason.USER);
        paused.timer.advance(1000);
        equal(1, paused.dispatcher.sent);
        check(paused.scheduler.start(100, 0, false), "Explicit resume did not accept after pause released the completed gesture");
        paused.scheduler.pause(ClickerScheduler.Reason.USER);
    }

    private static void finiteAndResume() {
        Fixture f = new Fixture();
        f.scheduler.start(5, 3, true);
        f.timer.advance(ClickerScheduler.START_SETTLE_MS);
        f.dispatcher.complete();
        f.scheduler.pause(ClickerScheduler.Reason.USER);
        equal(0, f.timer.tasks.size());
        check(f.scheduler.start(5, 3, false), "Explicit resume was rejected");
        f.timer.advance(ClickerScheduler.START_SETTLE_MS);
        f.dispatcher.complete();
        equal(2L, f.scheduler.completedCount());
        f.timer.advance(5);
        f.dispatcher.complete();
        equal(3L, f.scheduler.completedCount());
        equal(ClickerScheduler.Reason.COMPLETE, f.scheduler.reason());
        equal(0, f.timer.tasks.size());
        f.timer.advance(100000);
        equal(3, f.dispatcher.sent);
        check(!f.scheduler.start(5, 3, false), "A completed finite run resumed past its limit");
        check(f.scheduler.start(5, 3, true), "A new explicit run after completion was rejected");
        equal(0L, f.scheduler.completedCount());
        f.scheduler.reset();
        equal(0, f.timer.tasks.size());
    }

    private static void cancellationAndTimeout() {
        Fixture cancelled = new Fixture();
        cancelled.scheduler.start(1, 0, true);
        cancelled.timer.advance(ClickerScheduler.START_SETTLE_MS);
        cancelled.dispatcher.cancel();
        equal(ClickerScheduler.Reason.CANCELLED, cancelled.scheduler.reason());
        equal(0L, cancelled.scheduler.completedCount());
        equal(0, cancelled.timer.tasks.size());
        cancelled.timer.advance(10000);
        equal(1, cancelled.dispatcher.sent);

        Fixture timedOut = new Fixture();
        timedOut.scheduler.start(1, 0, true);
        timedOut.timer.advance(ClickerScheduler.START_SETTLE_MS + ClickerScheduler.RESULT_TIMEOUT_MS);
        equal(ClickerScheduler.Reason.TIMEOUT, timedOut.scheduler.reason());
        check(timedOut.scheduler.hasInFlight(), "A timeout released an unconfirmed gesture");
        check(!timedOut.scheduler.start(1, 0, false), "Timeout caused an overlapping retry");
        equal(0, timedOut.timer.tasks.size());
        timedOut.dispatcher.complete();
        check(!timedOut.scheduler.hasInFlight(), "A late result did not release the old lock");
        check(!timedOut.scheduler.isRunning(), "A late result automatically resumed a timed-out run");
        equal(0, timedOut.timer.tasks.size());
    }

    private static void staleCallbacks() {
        Fixture f = new Fixture();
        f.scheduler.start(1, 0, true);
        Runnable oldTick = f.timer.tasks.get(0).runnable;
        f.scheduler.pause(ClickerScheduler.Reason.UNSAFE);
        f.scheduler.start(1, 0, true);
        oldTick.run();
        f.scheduler.pause(ClickerScheduler.Reason.UNSAFE);
        equal(0, f.timer.tasks.size());
        equal(0, f.dispatcher.sent);
        f.scheduler.start(1, 0, true);
        f.timer.advance(ClickerScheduler.START_SETTLE_MS);
        Runnable oldTimeout = f.timer.tasks.get(0).runnable;
        ClickerScheduler.Result oldResult = f.dispatcher.current;
        f.scheduler.pause(ClickerScheduler.Reason.USER);
        f.dispatcher.complete();
        f.scheduler.start(1, 0, true);
        f.timer.advance(ClickerScheduler.START_SETTLE_MS);
        oldResult.completed();
        oldTimeout.run();
        check(f.scheduler.isRunning(), "An old callback paused a new run");
        equal(0L, f.scheduler.completedCount());
        f.scheduler.pause(ClickerScheduler.Reason.USER);
        equal(0, f.timer.tasks.size());
        f.scheduler.reset();
        f.dispatcher.complete();
        equal(0L, f.scheduler.completedCount());
        check(!f.scheduler.isRunning(), "An old callback resumed a reset configuration");
    }

    private static void failuresDoNotRetry() {
        Fixture rejected = new Fixture();
        rejected.dispatcher.reject = true;
        rejected.scheduler.start(1, 0, true);
        rejected.timer.advance(100000);
        equal(1, rejected.dispatcher.sent);
        equal(ClickerScheduler.Reason.REJECTED, rejected.scheduler.reason());
        equal(0, rejected.timer.tasks.size());
        check(!rejected.scheduler.hasInFlight(), "A false dispatch return retained a nonexistent gesture");
        Fixture uncertain = new Fixture();
        uncertain.dispatcher.throwOnSend = true;
        uncertain.scheduler.start(1, 0, true);
        uncertain.timer.advance(100000);
        equal(1, uncertain.dispatcher.sent);
        check(uncertain.scheduler.hasInFlight(), "A throwing submission was treated as certainly absent");
        check(!uncertain.scheduler.start(1, 0, true), "A throwing dispatch led to an overlapping retry");
        uncertain.scheduler.release();
        equal(0, uncertain.timer.tasks.size());
        check(!uncertain.scheduler.hasInFlight(), "Service release retained local queued state");
    }

    private static void directTapSequence() {
        long[] now = {100L};
        ClickerTapSequence.Clock clock = new ClickerTapSequence.Clock() {
            @Override public long now() { return now[0]; }
            @Override public void waitMs(int milliseconds) { now[0] += milliseconds; }
        };
        List<String> events = new ArrayList<>();
        ClickerTapSequence.Injector accepted = (action, down, event, x, y, uid) -> {
            equal(64, x); equal(188, y); equal(10042, uid);
            events.add(action + ":" + down + ":" + event);
            return true;
        };
        check(ClickerTapSequence.tap(clock, accepted, 64, 188, 25, 10042), "Direct tap did not complete");
        equal(Arrays.asList("0:100:100", "1:100:125"), events);
        events.clear();
        check(!ClickerTapSequence.tap(clock, (action, down, event, x, y, uid) -> {
            events.add(Integer.toString(action));
            return action == ClickerTapSequence.UP;
        }, 64, 188, 1, 10042), "Rejected DOWN was counted as complete");
        equal(Arrays.asList("0", "1"), events);
        equal(125L, now[0]);
        events.clear();
        check(!ClickerTapSequence.tap(clock, (action, down, event, x, y, uid) -> {
            events.add(Integer.toString(action));
            return action == ClickerTapSequence.DOWN;
        }, 64, 188, 1, 10042), "Rejected UP was counted as complete");
        equal(Arrays.asList("0", "1"), events);
        equal(126L, now[0]);
        events.clear();
        try {
            ClickerTapSequence.tap(clock, (action, down, event, x, y, uid) -> {
                events.add(Integer.toString(action));
                if (action == ClickerTapSequence.DOWN) throw new IllegalStateException("Uncertain DOWN");
                return true;
            }, 64, 188, 1, 10042);
            throw new AssertionError("Throwing DOWN was hidden");
        } catch (IllegalStateException expected) { assertions++; }
        equal(Arrays.asList("0", "1"), events);
        events.clear();
        ClickerTapSequence.Injector invalid = (action, down, event, x, y, uid) -> {
            events.add(Integer.toString(action)); return true;
        };
        check(!ClickerTapSequence.tap(clock, invalid, -1, 188, 1, 10042), "Negative x accepted");
        check(!ClickerTapSequence.tap(clock, invalid, 64, -1, 1, 10042), "Negative y accepted");
        check(!ClickerTapSequence.tap(clock, invalid, 64, 188, 0, 10042), "Zero press accepted");
        check(!ClickerTapSequence.tap(clock, invalid, 64, 188, 2001, 10042), "Unbounded press accepted");
        check(!ClickerTapSequence.tap(clock, invalid, 64, 188, 1, 2000), "Shell UID accepted as target");
        check(events.isEmpty(), "Invalid tap submitted an event");

        float[] points = {64, 188, 224, 188};
        int[] radii = {0, 6};
        float[] bounds = {0, 24, 320, 592, 260, 260, 316, 580};
        ClickerGeometry.Bounds window = new ClickerGeometry.Bounds(0, 24, 320, 592);
        check(ClickerInputPlacement.allows(points, radii, bounds, window, Collections.emptyList(), 64, 188),
                "Fresh full-plan placement rejected safe points");
        check(!ClickerInputPlacement.allows(points, radii, bounds, window,
                Collections.singletonList(new ClickerGeometry.Bounds(200, 150, 250, 230)), 64, 188),
                "A safe current tap ignored another blocked point");
        check(!ClickerInputPlacement.allows(points, radii, bounds, window, Collections.emptyList(), 280, 300),
                "Current tap was allowed inside own controls");
        check(!ClickerInputPlacement.allows(new float[]{Float.NaN, 188}, new int[]{0}, bounds, window,
                Collections.emptyList(), 64, 188), "Non-finite point accepted by user-service placement");
        check(!ClickerInputPlacement.allows(points, new int[]{0}, bounds, window,
                Collections.emptyList(), 64, 188), "Mismatched point arrays accepted");
        check(!ClickerInputPlacement.allows(points, new int[]{0, -1}, bounds, window,
                Collections.emptyList(), 64, 188), "Negative point radius accepted");
        check(!ClickerInputPlacement.allows(points, radii, bounds, new ClickerGeometry.Bounds(0, 24, 200, 592),
                Collections.emptyList(), 64, 188), "Fresh smaller window reused old full-plan geometry");
    }

    private static final class Fixture {
        final FakeTimer timer = new FakeTimer();
        final FakeDispatcher dispatcher = new FakeDispatcher();
        final ClickerScheduler scheduler = new ClickerScheduler(timer, dispatcher, () -> { });
    }

    private static final class FakeDispatcher implements ClickerScheduler.Dispatcher {
        int sent;
        boolean reject;
        boolean throwOnSend;
        ClickerScheduler.Result current;

        @Override public boolean dispatch(ClickerScheduler.Result result) {
            check(current == null, "Gestures overlapped");
            sent++;
            if (throwOnSend) throw new IllegalStateException("Uncertain binder submission");
            if (reject) return false;
            current = result;
            return true;
        }

        void complete() {
            ClickerScheduler.Result result = current;
            check(result != null, "No current gesture");
            current = null;
            result.completed();
        }

        void completeWith(long nextIntervalMs) {
            ClickerScheduler.Result result = current;
            check(result != null, "No current gesture");
            current = null;
            result.completed(nextIntervalMs);
        }

        void cancel() {
            ClickerScheduler.Result result = current;
            current = null;
            result.cancelled();
        }
    }

    private static final class FakeTimer implements ClickerScheduler.Timer {
        long now;
        final List<Task> tasks = new ArrayList<>();

        @Override public void postDelayed(Runnable runnable, long delay) { tasks.add(new Task(now + delay, runnable)); }
        @Override public void remove(Runnable runnable) { tasks.removeIf(task -> task.runnable == runnable); }

        void advance(long milliseconds) {
            long end = now + milliseconds;
            int executed = 0;
            while (true) {
                Task next = null;
                for (Task task : tasks) if (task.due <= end && (next == null || task.due < next.due)) next = task;
                if (next == null) break;
                check(++executed < 1000, "A busy loop appeared in the scheduler");
                tasks.remove(next);
                now = next.due;
                next.runnable.run();
            }
            now = end;
        }
    }

    private static final class Task {
        final long due;
        final Runnable runnable;
        Task(long due, Runnable runnable) { this.due = due; this.runnable = runnable; }
    }

    private static void equal(Object expected, Object actual) {
        check(expected.equals(actual), "Expected " + expected + ", got " + actual);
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
