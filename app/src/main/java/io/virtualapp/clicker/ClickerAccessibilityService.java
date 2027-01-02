package io.virtualapp.clicker;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import io.virtualapp.R;
import io.virtualapp.ui.UiKit;

/**
 * System-bound only, in the host main process. No startService, foreground service, boot receiver,
 * network, root/shell, text retrieval, node traversal, or saved running session is used.
 *
 * Manifest integration (owned by the host): exported service with BIND_ACCESSIBILITY_SERVICE,
 * AccessibilityService intent filter and android.accessibilityservice metadata referencing
 * @xml/kongye_clicker_service. Keep it in the default process. Do NOT add SYSTEM_ALERT_WINDOW.
 */
public final class ClickerAccessibilityService extends AccessibilityService implements ClickerRuntime {
    private static final long TARGET_CHECK_MS = 250L;
    private static final long CONNECTION_READY_TIMEOUT_MS = 5_000L;
    private static final long CONNECTION_READY_CHECK_MS = 100L;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler ticks = new Handler(Looper.getMainLooper());
    // System results remain deliverable after pause so an old in-flight lock can be released.
    private final Handler results = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final int[] insets = new int[4];
    private final ClickerTargetAcquisition acquisition = new ClickerTargetAcquisition();
    private final ClickerWindowRecovery recovery = new ClickerWindowRecovery();
    private boolean transientWindowFailure;
    private boolean keyboardVisible;
    private String windowFailure = "";
    private volatile boolean connected;
    private boolean awaitingConnection;
    private long connectionStartedAt;
    private volatile String publishedStatus;
    private volatile long requestedToken;
    private volatile long cancelledToken;
    private long activeToken;
    private ClickerStore store;
    private ClickerOverlay overlay;
    private ClickerScheduler scheduler;
    private ClickerSession session;
    private ClickerTargetIdentity identity;
    private ClickerProfile profile;
    private ClickerProfile runProfile;
    private Candidate candidate;
    private Frame lastFrame;
    private boolean observingSession;
    private boolean observingScreen;
    private boolean observingDisplay;
    private DisplayManager observedDisplays;
    private boolean observingPermission;
    private boolean tearingDown;
    private int initialWidth;
    private int initialHeight;
    private int initialRotation;
    private String notice;
    // One worker per service connection. A stuck Binder call cannot spawn a replacement thread
    // for each launch; only the latest request may occupy the one waiting queue slot.
    private ThreadPoolExecutor metadataWorker;
    private Future<?> metadataTask;

    static ThreadPoolExecutor newMetadataWorker() {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), task -> new Thread(task, "clicker-metadata"),
                new ThreadPoolExecutor.AbortPolicy()); // Never run Binder work on the caller/UI thread.
    }

    static final class Frame {
        final int id;
        final String packageName;
        final int width;
        final int height;
        final int rotation;
        final ClickerGeometry.Bounds safe;
        final List<ClickerGeometry.Bounds> excluded;

        Frame(int id, String packageName, int width, int height, int rotation,
              ClickerGeometry.Bounds safe, List<ClickerGeometry.Bounds> excluded) {
            this.id = id;
            this.packageName = packageName;
            this.width = width;
            this.height = height;
            this.rotation = rotation;
            this.safe = safe;
            this.excluded = excluded;
        }
    }

    private static final class Candidate {
        final int windowId;
        final String packageName;
        final String activityClass;
        final long time;
        final boolean fromWindow;

        Candidate(AccessibilityEvent event) {
            windowId = event.getWindowId();
            packageName = event.getPackageName() == null ? "" : event.getPackageName().toString();
            activityClass = event.getClassName() == null ? "" : event.getClassName().toString();
            time = event.getEventTime();
            fromWindow = false;
        }

        Candidate(Frame frame, long observedAt) {
            windowId = frame.id;
            packageName = frame.packageName;
            activityClass = ""; // A current application window is not an Activity-class event.
            time = observedAt;
            fromWindow = true;
        }

        boolean same(Candidate other) {
            return other != null && windowId == other.windowId && packageName.equals(other.packageName)
                    && (fromWindow || other.fromWindow || activityClass.equals(other.activityClass));
        }
    }

    private final Runnable pendingTimeout = () -> {
        if (session != null && acquisition.waiting()) {
            endSession(false);
            notice = getString(R.string.kongye_clicker_unsafe);
            publishStatus();
        }
    };

    private final Runnable targetCheck = new Runnable() {
        @Override public void run() {
            if (!connected || session == null || overlay == null) return;
            if (!acquisition.shouldPoll(overlay.visible())) {
                // This last queued visible check can notice an unexpected window removal
                // with no event. Pause before bounded reacquisition; close/hide already
                // cleared session and cannot reach this branch or resurrect their target.
                suspend(getString(R.string.kongye_clicker_unsafe), false);
            }
            // Missing/early events cannot strand a pending launch. reconcile keeps just one
            // next check, and a bounded deadline ends acquisition while nothing is visible.
            reconcile(acquisition.waiting());
        }
    };

    private final Runnable connectionCheck = this::finishConnectionWhenReady;

    private final Runnable insetsRefresh = () -> {
        if (session != null && connected) reconcile(true);
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!connected || session == null) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())
                    || Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(intent.getAction())) {
                suspend(getString(R.string.kongye_clicker_unsafe), true);
            }
        }
    };

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) {
            if (id == Display.DEFAULT_DISPLAY) displayChanged();
        }
        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY || session == null) return;
            int[] current = displayGeometry();
            if (current == null || current[0] != initialWidth || current[1] != initialHeight
                    || current[2] != initialRotation) displayChanged();
        }
    };

    private final ContentObserver permissionObserver = new ContentObserver(ui) {
        @Override public void onChange(boolean selfChange) {
            if (connected && !ClickerController.isServiceEnabled(ClickerAccessibilityService.this)) disconnect();
        }
    };

    @Override protected void onServiceConnected() {
        try {
            super.onServiceConnected();
            if (connected || awaitingConnection || metadataWorker != null || observingPermission || observingSession
                    || observingScreen || observingDisplay) disconnect();
            if (observingPermission || observingScreen || observingDisplay) return;
            tearingDown = false;
            awaitingConnection = true;
            connectionStartedAt = SystemClock.uptimeMillis();
            finishConnectionWhenReady();
        } catch (RuntimeException denied) {
            // This optional service must not crash the host if registration is refused by a ROM.
            disconnect();
        }
    }

    /** Retry SDK readiness only inside a real system connection, never by starting/binding a service. */
    private void finishConnectionWhenReady() {
        if (!awaitingConnection || tearingDown) return;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            long elapsed = SystemClock.uptimeMillis() - connectionStartedAt;
            if (elapsed < 0 || elapsed >= CONNECTION_READY_TIMEOUT_MS) {
                disconnect();
                return;
            }
            if (info == null) {
                ui.removeCallbacks(connectionCheck);
                ui.postDelayed(connectionCheck, CONNECTION_READY_CHECK_MS);
                return;
            }
            awaitingConnection = false;
            initializeConnection(info);
        } catch (RuntimeException deniedOrRevoked) { disconnect(); }
    }

    private void initializeConnection(AccessibilityServiceInfo initialInfo) {
        tearingDown = false;
        store = new ClickerStore(this);
        metadataWorker = newMetadataWorker();
        overlay = new ClickerOverlay(this, store, new ClickerOverlay.Listener() {
            @Override public void start() { startFromControl(); }
            @Override public void pause() {
                if (scheduler != null) scheduler.pause(ClickerScheduler.Reason.USER);
                notice = getString(R.string.kongye_clicker_paused);
                updateOverlayState();
            }
            @Override public void hide() {
                try { ClickerController.hideControls(ClickerAccessibilityService.this); }
                catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            }
            @Override public void close() {
                try { ClickerController.closeControls(ClickerAccessibilityService.this); }
                catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            }
            @Override public void pointMoved(int index, float x, float y) { acceptPoint(index, x, y); }
            @Override public void addPoint() { addClickPoint(); }
            @Override public void removePoint(int index) { removeClickPoint(index); }
            @Override public void panelMoved(int x, int y) {
                if (lastFrame == null) return;
                try { store.panel(x, y, lastFrame.width, lastFrame.height, lastFrame.rotation); }
                catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
                reconcile(false);
            }
            @Override public void insetsChanged(int left, int top, int right, int bottom) {
                // Floating windows have local insets, not display insets. Never rebuild the
                // entry from that callback; full-area geometry is read in readForeground().
            }
        });
        scheduler = new ClickerScheduler(new ClickerScheduler.Timer() {
            @Override public void postDelayed(Runnable task, long delayMs) { ticks.postDelayed(task, delayMs); }
            @Override public void remove(Runnable task) { ticks.removeCallbacks(task); }
        }, this::dispatchOne, this::updateOverlayState, 5_000L);
        connected = true;
        ClickerDiagnostics.record(this, "accessibility connected; savedGrant=" + ClickerController.isServiceEnabled(this));
        // Mark before registration: cleanup also handles an uncertain/partly successful call.
        // unregisterContentObserver removes both URI registrations for this same observer.
        observingPermission = true;
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false, permissionObserver);
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                false, permissionObserver);
        applySubscription(initialInfo);
        if (!connected) return;
        ClickerController.attach(this);
        publishStatus();
        // No disconnected target/progress is restored. attach may hand off ONE still-fresh
        // explicit launch made while unconnected; it must acquire a new window, never playback.
    }

    @Override public boolean connected() { return connected; }
    @Override public String statusText() {
        String status = publishedStatus;
        return status != null ? status : getString(R.string.kongye_clicker_wait_launch);
    }

    @Override public synchronized boolean requestLaunch(long token, String packageName, int userId, long launchedAt) {
        if (!connected || token <= requestedToken) return false;
        requestedToken = token;
        return ui.post(() -> {
            if (connected && requestedToken == token && cancelledToken != token) {
                beginOnMain(token, packageName, userId, launchedAt);
            }
        });
    }

    @Override public synchronized void cancelLaunch(long token) {
        if (requestedToken == token) cancelledToken = token;
        ui.post(() -> {
            // A newer request can already be queued while the old target is still active.
            // End only the old session; never mark that newer request as cancelled.
            if (activeToken == token) endSession(false);
        });
    }

    private void beginOnMain(long token, String packageName, int userId, long launchedAt) {
        if (!connected || requestedToken != token || cancelledToken == token) return;
        endSession(false);
        if (!connected || requestedToken != token || cancelledToken == token
                || !store.enabled() || store.backend() != ClickerBackend.ACCESSIBILITY || store.hidden() || !ClickerController.isServiceEnabled(this)) return;
        if (ClickerLaunchRequests.remainingMs(launchedAt, SystemClock.uptimeMillis()) == 0) {
            notice = getString(R.string.kongye_clicker_unsafe);
            publishStatus();
            return;
        }
        try {
            session = new ClickerSession(getPackageName(), packageName, userId, launchedAt);
            profile = store.current();
            int[] display = displayGeometry();
            if (display == null) throw new IllegalStateException("Missing default display");
            initialWidth = display[0];
            initialHeight = display[1];
            initialRotation = display[2];
            activeToken = token;
            acquisition.begin(launchedAt);
            notice = null;
            observeSession(true);
            refreshSubscription();
            if (!connected || session == null) return;
            scheduleAcquisitionTimeout();
            scheduleTargetCheck();
            metadataTask = metadataWorker.submit(() -> {
                ClickerTargetIdentity resolved = ClickerTargetIdentity.resolve(getApplicationContext(), packageName, userId);
                ui.post(() -> {
                    if (!connected || activeToken != token || requestedToken != token || cancelledToken == token) return;
                    if (resolved == null) {
                        endSession(false);
                        notice = getString(R.string.kongye_clicker_unsafe);
                        publishStatus();
                        return;
                    }
                    identity = resolved;
                    // Keep the connection's one executor alive for subsequent target switches.
                    // A target event may have arrived while manifest metadata was being read.
                    reconcile(true);
                });
            });
            publishStatus();
        } catch (RejectedExecutionException fullOrDisconnected) {
            // AbortPolicy is deliberate: never block the UI/original app launch or create a
            // second worker when the old Binder request has not returned.
            endSession(false);
            notice = getString(R.string.kongye_clicker_metadata_busy);
            publishStatus();
        } catch (RuntimeException unavailable) {
            endSession(false);
            notice = getString(R.string.kongye_clicker_store_error);
            publishStatus();
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!connected || session == null || event == null) return;
        if (!store.enabled() || store.backend() != ClickerBackend.ACCESSIBILITY || !ClickerController.isServiceEnabled(this)) {
            closeSession();
            return;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            Candidate next = stateCandidate(event); // No getSource, text, content description, or descendants.
            if (next == null) {
                // A just-added/retired own overlay can emit an event before its View window ID
                // or the event window is queryable. It is not a target/foreign-app witness.
                // Check the actual foreground windows instead of discarding target authority.
                reconcile(acquisition.waiting());
                return;
            }
            if (next.time < session.launchedAt) return;
            // Re-evaluate the new verified Activity below; do not tear down controls simply
            // because a window event/class changed inside the same requested clone.
            if (!session.acceptsPackage(next.packageName) || next.windowId < 0) {
                suspend(getString(R.string.kongye_clicker_unsafe), true);
                return;
            }
            // Keep an explicit unknown Activity-class event: no-event acquisition must not
            // silently replace that witness for the same window and click through a dialog.
            candidate = next;
            reconcile(true);
        } else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            reconcile(acquisition.waiting());
        }
    }

    private Candidate stateCandidate(AccessibilityEvent event) {
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            if (windows == null) return null;
            for (AccessibilityWindowInfo window : windows) {
                if (window.getId() != event.getWindowId()) continue;
                if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && overlay.ownsWindow(window)) return null;
                if (Build.VERSION.SDK_INT >= 30 && window.getDisplayId() != Display.DEFAULT_DISPLAY) return null;
                return window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && (window.isActive() || window.isFocused())
                        ? new Candidate(event) : null;
            }
        } catch (RuntimeException unavailable) { return null; }
        finally {
            if (windows != null) for (AccessibilityWindowInfo window : windows) window.recycle();
        }
        return null;
    }

    /** A missing event may be replaced only by a fresh, fully verified current-window observation. */
    private void reconcile(boolean mayAuthorize) {
        if (session == null || !connected) return;
        if (activeToken != requestedToken || activeToken == cancelledToken) {
            endSession(false);
            return;
        }
        if (!store.enabled() || store.backend() != ClickerBackend.ACCESSIBILITY || !ClickerController.isServiceEnabled(this)) {
            closeSession();
            return;
        }
        if (store.hidden()) {
            closeSession();
            notice = getString(R.string.kongye_clicker_hidden);
            publishStatus();
            return;
        }
        if (stopExpiredAcquisition()) return;
        if (identity == null) {
            publishStatus();
            scheduleTargetCheck();
            return;
        }
        Frame frame = readForeground();
        Candidate observed = candidate;
        ClickerTargetIdentity.Binding binding = null;
        if (frame != null) {
            if (observed == null || observed.windowId != frame.id) {
                // The target can already be foreground or can beat the subscription/metadata.
                // Never manufacture an Activity event: verify the actual focused application
                // window against the requested package and (for virtual users) OS/virtual data.
                binding = identity.verifyForeground(frame.packageName);
                if (binding != null) observed = new Candidate(frame, SystemClock.uptimeMillis());
            } else if (identity.isNonActivityEvent(observed.packageName, observed.activityClass)) {
                // A same-target widget/non-Activity event is not a foreign window. Ignore its
                // class only after a fresh foreground window and full virtual identity check;
                // foreign apps/dialogs still fail above and any failed check suspends below.
                binding = identity.verifyForeground(frame.packageName);
                if (binding != null) observed = new Candidate(frame, SystemClock.uptimeMillis());
            } else {
                binding = currentBinding(frame, observed);
            }
        }
        // Binder/task metadata may return after a queued timeout was due. Recheck elapsed
        // time before granting authority, not just at the start of this main-thread call.
        if (stopExpiredAcquisition()) return;
        if (frame == null || binding == null) {
            // A brief window-tree/layout gap may keep an already displayed entry interactive,
            // but always invalidates input authority and pauses scheduling immediately.
            if (frame == null && recovery.keepPaused(transientWindowFailure, overlay.visible(), SystemClock.uptimeMillis())) {
                session.invalidate();
                acquisition.await(SystemClock.uptimeMillis());
                scheduler.pause(ClickerScheduler.Reason.UNSAFE);
                lastFrame = null;
                notice = getString(R.string.kongye_clicker_window_wait);
                updateOverlayState();
                scheduleAcquisitionTimeout();
                scheduleTargetCheck();
            } else suspend(getString(R.string.kongye_clicker_unsafe), false);
            return;
        }
        if (session.authorized() && !matchesBinding(frame, binding)) {
            scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            session.invalidate();
            acquisition.await(SystemClock.uptimeMillis());
            mayAuthorize = true; // This binding was fully verified for the same requested clone.
        }
        candidate = observed;
        if (!session.authorized()) {
            if (!mayAuthorize) {
                scheduleTargetCheck();
                return;
            }
            boolean authorized = binding.activity == null
                    ? session.authorizeWindow(frame.id, frame.packageName, observed.time, true)
                    : session.authorize(frame.id, frame.packageName, binding.activity,
                            binding.taskId, binding.pid, observed.time, true);
            if (!authorized) {
                suspend(getString(R.string.kongye_clicker_unsafe), false);
                return;
            }
            notice = null;
        }
        try {
            if (!profile.hasPosition()) {
                profile = profile.withPosition((frame.safe.left + frame.safe.right) / 2f,
                        (frame.safe.top + frame.safe.bottom) / 2f, frame.width, frame.height, frame.rotation);
                store.current(profile);
            }
            lastFrame = frame;
            if (keyboardVisible) {
                if (scheduler.isRunning()) scheduler.pause(ClickerScheduler.Reason.UNSAFE);
                notice = getString(R.string.kongye_clicker_keyboard_paused);
            } else if (getString(R.string.kongye_clicker_keyboard_paused).equals(notice)) notice = null;
            if (!overlay.show(frame, profile, stateText())) {
                suspend(getString(R.string.kongye_clicker_unsafe), true);
                return;
            }
            // Identity alone is not a completed display acquisition. Keep the original
            // deadline/poll if addView has not attached yet; repeated show failures must
            // not authorize/invalidate in a loop that starts a fresh timeout every time.
            if (stopExpiredAcquisition()) return;
            if (overlay.visible()) {
                if (!acquisition.acquired(SystemClock.uptimeMillis())) {
                    stopExpiredAcquisition();
                    return;
                }
                ui.removeCallbacks(pendingTimeout);
                recovery.displayed();
            }
            updateOverlayState();
            scheduleTargetCheck();
        } catch (RuntimeException failed) {
            suspend(getString(R.string.kongye_clicker_store_error), true);
        }
    }

    private boolean stopExpiredAcquisition() {
        if (!acquisition.waiting() || acquisition.remainingMs(SystemClock.uptimeMillis()) > 0) return false;
        endSession(false);
        notice = getString(R.string.kongye_clicker_unsafe);
        publishStatus();
        return true;
    }

    private ClickerTargetIdentity.Binding currentBinding(Frame frame, Candidate observed) {
        return observed.fromWindow ? identity.verifyForeground(frame.packageName)
                : identity.verify(frame.packageName, observed.packageName, observed.activityClass);
    }

    private boolean matchesBinding(Frame frame, ClickerTargetIdentity.Binding binding) {
        return binding.activity == null ? session.matchesWindow(frame.id, frame.packageName)
                : session.matches(frame.id, frame.packageName, binding.activity, binding.taskId, binding.pid);
    }

    private void scheduleAcquisitionTimeout() {
        ui.removeCallbacks(pendingTimeout);
        if (connected && session != null && acquisition.waiting()) {
            ui.postDelayed(pendingTimeout, acquisition.remainingMs(SystemClock.uptimeMillis()));
        }
    }

    private void scheduleTargetCheck() {
        ui.removeCallbacks(targetCheck);
        if (connected && session != null && overlay != null && store != null && store.enabled()
                && store.backend() == ClickerBackend.ACCESSIBILITY && !store.hidden() && acquisition.shouldPoll(overlay.visible())) {
            ui.postDelayed(targetCheck, TARGET_CHECK_MS);
        }
    }

    private void startFromControl() {
        if (!overlay.visible() || !overlay.isExpanded() || acquisition.waiting()) return;
        if (scheduler.hasInFlight()) {
            notice = getString(R.string.kongye_clicker_pending_gesture);
            updateOverlayState();
            return;
        }
        Frame frame = verifiedFrame();
        if (frame == null) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return;
        }
        if (keyboardVisible) { notice = getString(R.string.kongye_clicker_keyboard_paused); updateOverlayState(); return; }
        if (!canPlace(frame, profile) || !overlay.markerAligned(profile)) {
            notice = getString(R.string.kongye_clicker_position_invalid);
            updateOverlayState();
            return;
        }
        boolean reset = runProfile == null || !sameParameters(runProfile, profile)
                || scheduler.reason() == ClickerScheduler.Reason.COMPLETE;
        runProfile = profile;
        lastFrame = frame;
        notice = null;
        scheduler.start(profile.intervalMs, profile.clickCount, reset);
        // Scheduler waits for the overlay input-window replacement before its first dispatch.
    }

    private boolean dispatchOne(ClickerScheduler.Result result) {
        Frame frame = verifiedFrame();
        if (frame == null) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return false;
        }
        if (keyboardVisible) { notice = getString(R.string.kongye_clicker_keyboard_paused); scheduler.pause(ClickerScheduler.Reason.UNSAFE); return false; }
        if (!overlay.visible() || !overlay.markerAligned(profile) || !canPlace(frame, profile)) {
            notice = getString(R.string.kongye_clicker_position_invalid);
            scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            return false;
        }
        ClickerPoint member = profile.pointForCompleted(scheduler.completedCount());
        final int pressDurationMs = profile.effectivePressDurationMs(member);
        final int nextIntervalMs = profile.effectiveIntervalMs(member);
        float[] point = ClickerGeometry.sample(member.x, member.y, profile.effectiveOffsetRadiusPx(member), random);
        Path path = new Path();
        path.moveTo(point[0], point[1]);
        GestureDescription.Builder builder = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, pressDurationMs));
        if (Build.VERSION.SDK_INT >= 30) builder.setDisplayId(Display.DEFAULT_DISPLAY);
        GestureDescription gesture = builder.build();
        // Check once more immediately before submitting: never use a cached active package.
        Frame finalFrame = verifiedFrame();
        if (finalFrame == null) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return false;
        }
        if (keyboardVisible) { notice = getString(R.string.kongye_clicker_keyboard_paused); scheduler.pause(ClickerScheduler.Reason.UNSAFE); return false; }
        if (!canPlace(finalFrame, profile)
                || !ClickerGeometry.allows(point[0], point[1], 0, finalFrame.safe, finalFrame.excluded)) {
            notice = getString(R.string.kongye_clicker_position_invalid);
            scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            return false;
        }
        lastFrame = finalFrame;
        return dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription description) { result.completed(nextIntervalMs); }
            @Override public void onCancelled(GestureDescription description) { result.cancelled(); }
        }, results);
    }

    private Frame verifiedFrame() {
        if (!connected || session == null || !session.authorized() || acquisition.waiting() || identity == null || candidate == null
                || activeToken != requestedToken || activeToken == cancelledToken
                || !store.enabled() || store.backend() != ClickerBackend.ACCESSIBILITY || store.hidden() || !ClickerController.isServiceEnabled(this)) return null;
        Frame frame = readForeground();
        if (frame == null || candidate.windowId != frame.id) return null;
        ClickerTargetIdentity.Binding binding = currentBinding(frame, candidate);
        return binding != null && matchesBinding(frame, binding) ? frame : null;
    }

    private Frame readForeground() {
        transientWindowFailure = false;
        keyboardVisible = false;
        windowFailure = "";
        ClickerDisplayGeometry display = ClickerDisplayGeometry.read(this);
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (display == null) return windowUnavailable("display-unavailable", false);
        if (power == null || !power.isInteractive() || keyguard == null || keyguard.isKeyguardLocked()) return windowUnavailable("screen-locked-or-off", false);
        if (display.width != initialWidth || display.height != initialHeight || display.rotation != initialRotation) return windowUnavailable("display-changed", false);
        List<AccessibilityWindowInfo> windows = null;
        AccessibilityNodeInfo root = null;
        try {
            windows = getWindows();
            if (windows == null || windows.isEmpty()) return windowUnavailable("windows-not-ready", true);
            AccessibilityWindowInfo application = null;
            boolean activeOwnOverlay = false;
            for (AccessibilityWindowInfo window : windows) {
                if (Build.VERSION.SDK_INT >= 30 && window.getDisplayId() != Display.DEFAULT_DISPLAY) {
                    if (window.isActive() || window.isFocused()) return windowUnavailable("other-display-active", false);
                    continue;
                }
                if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    keyboardVisible = true;
                    continue; // The IME can be active without becoming a different target application.
                }
                boolean own = window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && overlay.ownsWindow(window);
                if (own && window.isActive()) activeOwnOverlay = true;
                if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && (window.isFocused() || window.isActive())) {
                    if (application != null) return windowUnavailable("multiple-active-applications", false);
                    application = window;
                } else if (!own && (window.isActive() || window.isFocused())) {
                    return windowUnavailable("foreign-active-window", window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY);
                }
            }
            // A ROM may move active/focused to our own pointer window while the only
            // application remains underneath. This omits no virtual identity checks.
            if (application == null && activeOwnOverlay) {
                for (AccessibilityWindowInfo window : windows) {
                    if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    if (Build.VERSION.SDK_INT >= 30 && window.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                    if (application != null) return windowUnavailable("ambiguous-underlying-application", false);
                    application = window;
                }
            }
            if (application == null) return windowUnavailable("application-not-ready", true);
            root = application.getRoot();
            if (root == null || root.getPackageName() == null) return windowUnavailable("application-root-not-ready", true);
            String pkg = root.getPackageName().toString(); // No target text or descendants are read.
            if (session == null || !session.acceptsPackage(pkg)) return windowUnavailable("target-package-left", false);
            Rect applicationRect = new Rect(); application.getBoundsInScreen(applicationRect);
            ClickerGeometry.Bounds safe = display.safe.intersect(bounds(applicationRect));
            if (!safe.valid()) return windowUnavailable("application-bounds-not-ready", true);
            List<ClickerGeometry.Bounds> excluded = new ArrayList<>();
            for (AccessibilityWindowInfo window : windows) {
                if (window.getId() == application.getId()) continue;
                if (Build.VERSION.SDK_INT >= 30 && window.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                boolean own = window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && overlay.ownsWindow(window);
                if (own && overlay.ownsLiveWindow(window)) continue;
                Rect rect = new Rect(); window.getBoundsInScreen(rect);
                ClickerGeometry.Bounds block = bounds(rect);
                if (!block.valid()) continue;
                if (own) { excluded.add(block); continue; }
                if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    keyboardVisible = true;
                    excluded.add(block);
                    if (block.right - block.left >= (safe.right - safe.left) * 0.7f
                            && block.top > safe.top + UiKit.dp(this, 48) && block.top < safe.bottom) {
                        safe = new ClickerGeometry.Bounds(safe.left, safe.top, safe.right, block.top);
                    }
                    continue; // Pause input below, but keep and reposition the user controls.
                }
                if (window.getLayer() > application.getLayer()) {
                    boolean bar = window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM && systemBar(rect, display.width, display.height);
                    if (!bar && safe.intersects(block)) return windowUnavailable("target-occluded", false);
                    excluded.add(block);
                }
            }
            ClickerGeometry.Bounds controls = overlay.controlBounds();
            if (controls != null) {
                // A changing target/IME safe area must first reach overlay.show(), which
                // clamps the existing controls. Placement remains blocked until layout settles.
                excluded.add(controls);
            }
            return new Frame(application.getId(), pkg, display.width, display.height, display.rotation, safe, excluded);
        } catch (RuntimeException unavailable) { return windowUnavailable("window-query-failed", true); }
        finally {
            if (root != null) root.recycle();
            if (windows != null) for (AccessibilityWindowInfo window : windows) window.recycle();
        }
    }

    private Frame windowUnavailable(String reason, boolean transientFailure) {
        windowFailure = reason;
        transientWindowFailure = transientFailure;
        ClickerDiagnostics.record(this, "accessibility window=" + reason);
        return null;
    }

    private boolean canPlace(Frame frame, ClickerProfile profile) {
        if (frame == null || profile == null || !profile.fitsDisplay(frame.width, frame.height, frame.rotation)) return false;
        for (ClickerPoint point : profile.points) {
            if (!pointPlaceable(frame, point, profile.effectiveOffsetRadiusPx(point))) return false;
        }
        return true;
    }

    private boolean pointPlaceable(Frame frame, ClickerPoint point, int radius) {
        if (frame == null || !point.fitsDisplay(frame.width, frame.height, frame.rotation)) return false;
        List<ClickerGeometry.Bounds> blocked = new ArrayList<>(frame.excluded);
        ClickerGeometry.Bounds controls = overlay.controlBounds();
        if (controls == null || !frame.safe.covers(controls)) return false;
        blocked.add(controls);
        return ClickerGeometry.allows(point.x, point.y, radius, frame.safe, blocked);
    }

    private void acceptPoint(int index, float x, float y) {
        Frame frame = verifiedFrame();
        if (frame == null) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return;
        }
        if (profile == null || index < 0 || index >= profile.points.size()) return;
        ClickerProfile moved = profile.withPointPosition(index, x, y, frame.width, frame.height, frame.rotation);
        if (!pointPlaceable(frame, moved.points.get(index), moved.effectiveOffsetRadiusPx(moved.points.get(index)))) {
            notice = getString(R.string.kongye_clicker_position_invalid);
            reconcile(false); // Restore the last saved point, not the invalid drag position.
            return;
        }
        try {
            scheduler.reset();
            runProfile = null;
            store.current(moved);
            profile = moved;
            notice = null;
            reconcile(false);
        } catch (RuntimeException failed) {
            notice = getString(R.string.kongye_clicker_store_error);
            reconcile(false);
        }
    }

    private void addClickPoint() {
        if (profile == null || scheduler.hasInFlight()) return;
        Frame frame = verifiedFrame();
        if (frame == null) { suspend(getString(R.string.kongye_clicker_unsafe), true); return; }
        if (profile.points.size() >= ClickerProfile.MAX_POINTS) { notice = getString(R.string.kongye_clicker_point_limit); updateOverlayState(); return; }
        List<ClickerGeometry.Bounds> blocked = new ArrayList<>(frame.excluded);
        ClickerGeometry.Bounds controls = overlay.controlBounds(); if (controls != null) blocked.add(controls);
        float[] point = ClickerPointPlacement.next(profile, frame.width, frame.height, frame.rotation, frame.safe, blocked, UiKit.dp(this, 44));
        if (point == null) { notice = getString(R.string.kongye_clicker_position_invalid); updateOverlayState(); return; }
        applyEditedProfile(profile.withAddedPoint(point[0], point[1], frame.width, frame.height, frame.rotation));
    }

    private void removeClickPoint(int index) {
        if (profile == null || scheduler.hasInFlight() || index < 0 || index >= profile.points.size() || profile.points.size() <= 1) return;
        applyEditedProfile(profile.withoutPoint(index));
    }

    private void applyEditedProfile(ClickerProfile edited) {
        try {
            scheduler.reset(); runProfile = null; store.current(edited); profile = edited; notice = null;
            reconcile(false);
        } catch (RuntimeException failed) { notice = getString(R.string.kongye_clicker_store_error); updateOverlayState(); }
    }

    @Override public void restoreControls() {
        notice = null;
        reconcile(true);
        publishStatus();
    }

    @Override public void hideControls() {
        endSession(true);
        notice = getString(R.string.kongye_clicker_hidden);
        publishStatus();
    }

    @Override public void hostUiResumed() {
        if (session == null) {
            notice = null;
            publishStatus();
            return;
        }
        // Returning from configuration can recover display only. Do not carry its previous
        // playback count into the restored controls or credit a late pre-configuration result.
        scheduler.reset();
        runProfile = null;
        suspend(getString(store.hidden() ? R.string.kongye_clicker_hidden : R.string.kongye_clicker_paused), true);
    }

    @Override public void pauseForEdit() {
        scheduler.reset();
        runProfile = null;
        notice = getString(R.string.kongye_clicker_paused);
        updateOverlayState();
    }

    @Override public void profileChanged() {
        try {
            profile = store.current();
            notice = null;
            reconcile(false);
        } catch (RuntimeException failed) {
            suspend(getString(R.string.kongye_clicker_store_error), true);
        }
    }

    @Override public void closeSession() { endSession(true); }

    private void endSession(boolean cancelRequested) {
        if (cancelRequested) synchronized (this) { cancelledToken = requestedToken; }
        activeToken = 0;
        session = null;
        identity = null;
        candidate = null;
        lastFrame = null;
        runProfile = null;
        profile = null;
        acquisition.clear();
        recovery.clear();
        notice = null;
        ui.removeCallbacks(pendingTimeout);
        ui.removeCallbacks(targetCheck);
        ui.removeCallbacks(insetsRefresh);
        if (scheduler != null) scheduler.reset();
        ticks.removeCallbacksAndMessages(null);
        if (overlay != null) overlay.hide();
        cancelMetadataTask();
        observeSession(false);
        if (connected && !tearingDown) refreshSubscription();
        publishStatus();
    }

    private void cancelMetadataTask() {
        Future<?> old = metadataTask;
        metadataTask = null;
        try { if (old != null) old.cancel(true); }
        catch (RuntimeException interruptDenied) { /* Never treat cancellation as proof Binder returned. */ }
        try { if (metadataWorker != null) metadataWorker.purge(); }
        catch (RuntimeException cleanupDenied) { /* The queue remains bounded even if cleanup is refused. */ }
    }

    private void suspend(String message, boolean clearCandidate) {
        if (session != null) {
            session.invalidate();
            acquisition.await(SystemClock.uptimeMillis());
        }
        if (clearCandidate) candidate = null;
        lastFrame = null;
        notice = message;
        if (scheduler != null) scheduler.pause(ClickerScheduler.Reason.UNSAFE);
        ui.removeCallbacks(targetCheck);
        ui.removeCallbacks(insetsRefresh);
        if (overlay != null) overlay.hide();
        // Acquisition can recover missed return-to-target events, but only within one bounded
        // interval; repeated polls/unknown windows never extend it or resume the scheduler.
        scheduleAcquisitionTimeout();
        scheduleTargetCheck();
        publishStatus();
    }

    private void updateOverlayState() {
        if (tearingDown) {
            publishStatus();
            return;
        }
        if (store == null || scheduler == null || overlay == null) return;
        boolean placement = session != null && session.authorized() && !acquisition.waiting() && !keyboardVisible && canPlace(lastFrame, profile)
                && overlay.markerAligned(profile);
        String text = stateText();
        if (!scheduler.isRunning() && !scheduler.hasInFlight() && overlay.visible() && overlay.isExpanded() && !placement
                && notice == null) text = getString(R.string.kongye_clicker_position_invalid);
        overlay.state(text, scheduler.isRunning(), scheduler.hasInFlight(), placement,
                scheduler.completedCount() > 0 && scheduler.reason() != ClickerScheduler.Reason.COMPLETE,
                scheduler.completedCount());
        publishedStatus = text;
    }

    private String stateText() {
        if (scheduler != null && scheduler.isRunning()) return getString(R.string.kongye_clicker_progress, scheduler.completedCount());
        if (notice != null) return notice;
        if (store != null && !store.enabled()) return getString(R.string.kongye_clicker_disabled);
        if (store != null && store.hidden()) return getString(R.string.kongye_clicker_hidden);
        if (session == null) return getString(R.string.kongye_clicker_wait_launch);
        if (acquisition.waiting()) return getString(R.string.kongye_clicker_wait_target);
        if (scheduler.hasInFlight() && scheduler.reason() != ClickerScheduler.Reason.TIMEOUT
                && scheduler.reason() != ClickerScheduler.Reason.REJECTED) {
            return getString(R.string.kongye_clicker_pending_gesture);
        }
        switch (scheduler.reason()) {
            case COMPLETE: return getString(R.string.kongye_clicker_complete, scheduler.completedCount());
            case REJECTED: return getString(R.string.kongye_clicker_rejected);
            case CANCELLED: return getString(R.string.kongye_clicker_cancelled);
            case TIMEOUT: return getString(R.string.kongye_clicker_timeout);
            case UNSAFE: return getString(R.string.kongye_clicker_unsafe);
            case USER: return getString(R.string.kongye_clicker_paused);
            default: return getString(R.string.kongye_clicker_ready);
        }
    }

    private void publishStatus() {
        try { publishedStatus = stateText(); }
        catch (RuntimeException unavailable) { publishedStatus = getString(R.string.kongye_clicker_disconnected); }
    }

    @Override public void preferencesChanged() {
        if (store != null && store.backend() != ClickerBackend.ACCESSIBILITY) endSession(true);
        refreshSubscription();
        publishStatus();
    }

    void refreshSubscription() {
        if (!connected || tearingDown) return;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) {
                disconnect();
                return;
            }
            applySubscription(info);
        } catch (RuntimeException deniedOrRevoked) { disconnect(); }
    }

    private void applySubscription(AccessibilityServiceInfo info) {
        if (!connected || tearingDown) return;
        try {
            boolean listen = session != null && store != null && store.enabled() && store.backend() == ClickerBackend.ACCESSIBILITY;
            info.eventTypes = listen ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED | AccessibilityEvent.TYPE_WINDOWS_CHANGED : 0;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 0;
            info.packageNames = null; // Leaving for ANY package must be observable; never read its text.
            info.flags = listen ? AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS : 0;
            setServiceInfo(info);
        } catch (RuntimeException deniedOrRevoked) {
            // Local disconnection stops gestures and detaches Controller; system authorization
            // remains the user's choice. Do not retry a refused subscription or crash the host.
            disconnect();
        }
    }

    private void observeSession(boolean observe) {
        if (!observe) {
            cleanupSessionObservers();
            return;
        }
        if (observingSession) return;
        cleanupSessionObservers();
        if (observingScreen || observingDisplay) throw new IllegalStateException("Previous observers could not be removed");
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            observingScreen = true;
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screenReceiver, filter);
            observedDisplays = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (observedDisplays == null) throw new IllegalStateException("Display observation unavailable");
            observingDisplay = true;
            observedDisplays.registerDisplayListener(displayListener, ui);
            observingSession = true;
        } catch (RuntimeException denied) {
            // A receiver may already be registered when display observation fails.
            cleanupSessionObservers();
            throw denied; // beginOnMain catches this and ends only its optional session.
        }
    }

    private void cleanupSessionObservers() {
        observingSession = false;
        if (observingDisplay) {
            try {
                if (observedDisplays != null) observedDisplays.unregisterDisplayListener(displayListener);
                observingDisplay = false;
                observedDisplays = null;
            } catch (IllegalArgumentException alreadyRemoved) {
                observingDisplay = false;
                observedDisplays = null;
            } catch (RuntimeException denied) {
                // Retain the registration for another cleanup attempt, never register over it.
            }
        }
        if (observingScreen) {
            try {
                unregisterReceiver(screenReceiver);
                observingScreen = false;
            } catch (IllegalArgumentException alreadyRemoved) {
                observingScreen = false;
            } catch (RuntimeException denied) {
                // A failed cleanup must not be reported internally as a removed receiver.
            }
        }
    }

    private void cleanupPermissionObserver() {
        if (!observingPermission) return;
        try {
            getContentResolver().unregisterContentObserver(permissionObserver);
            observingPermission = false;
        } catch (IllegalArgumentException alreadyRemoved) {
            observingPermission = false;
        } catch (RuntimeException denied) {
            // Keep the flag so an actual unbind/destroy can try again. Its callback is inert
            // while connected=false, even if the system refuses to release its registration.
        }
    }

    private int[] displayGeometry() {
        WindowManager manager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (manager == null) return null;
        Display display = manager.getDefaultDisplay();
        if (display == null || display.getDisplayId() != Display.DEFAULT_DISPLAY) return null;
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        return metrics.widthPixels > 0 && metrics.heightPixels > 0
                ? new int[]{metrics.widthPixels, metrics.heightPixels, display.getRotation()} : null;
    }

    private void displayChanged() {
        if (session == null) return;
        endSession(false);
        for (int i = 0; i < insets.length; i++) insets[i] = 0;
        notice = getString(R.string.kongye_clicker_display_changed);
        publishStatus();
    }

    private boolean systemBar(Rect rect, int width, int height) {
        int maximumThickness = UiKit.dp(this, 96);
        return (rect.height() <= maximumThickness && rect.width() >= width / 2
                && (rect.top <= 0 || rect.bottom >= height))
                || (rect.width() <= maximumThickness && rect.height() >= height / 2
                && (rect.left <= 0 || rect.right >= width));
    }

    private int dimension(String name, int fallback) {
        int id = getResources().getIdentifier(name, "dimen", "android");
        return id == 0 ? fallback : Math.max(fallback, getResources().getDimensionPixelSize(id));
    }

    private static ClickerGeometry.Bounds bounds(Rect rect) {
        return new ClickerGeometry.Bounds(rect.left, rect.top, rect.right, rect.bottom);
    }

    private static boolean sameParameters(ClickerProfile a, ClickerProfile b) {
        return a.identified("", "").equals(b.identified("", ""));
    }

    private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    @Override public void onInterrupt() { suspend(getString(R.string.kongye_clicker_paused), true); }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (session != null) {
            int[] display = displayGeometry();
            if (display == null || display[0] != initialWidth || display[1] != initialHeight || display[2] != initialRotation) {
                displayChanged();
            } else {
                suspend(getString(R.string.kongye_clicker_paused), true);
            }
        }
    }

    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    private void disconnect() {
        ClickerDiagnostics.record(this, "accessibility disconnected; savedGrant=" + ClickerController.isServiceEnabled(this));
        tearingDown = true;
        awaitingConnection = false;
        connected = false;
        ClickerController.detach(this);
        try { endSession(true); }
        catch (RuntimeException cleanupDenied) {
            // The session is invalidated before any SDK cleanup; finish every other cleanup
            // even when a ROM refuses one operation. No callback may regain authorization.
        } finally {
            cancelMetadataTask();
            ThreadPoolExecutor worker = metadataWorker;
            metadataWorker = null;
            try { if (worker != null) worker.shutdownNow(); }
            catch (RuntimeException shutdownDenied) { }
            cleanupSessionObservers();
            cleanupPermissionObserver();
            try { if (scheduler != null) scheduler.release(); }
            catch (RuntimeException cleanupDenied) { }
            try { if (overlay != null) overlay.destroy(); }
            catch (RuntimeException cleanupDenied) { }
            ui.removeCallbacksAndMessages(null);
            ticks.removeCallbacksAndMessages(null);
            results.removeCallbacksAndMessages(null);
        }
    }
}
