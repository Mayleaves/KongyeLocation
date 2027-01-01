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
public final class ClickerAccessibilityService extends AccessibilityService {
    private static final long PENDING_TIMEOUT_MS = 20_000L;
    private static final long VISIBLE_CHECK_MS = 250L;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler ticks = new Handler(Looper.getMainLooper());
    // System results remain deliverable after pause so an old in-flight lock can be released.
    private final Handler results = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final int[] insets = new int[4];
    private volatile boolean connected;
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
    private boolean pending;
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

        Candidate(AccessibilityEvent event) {
            windowId = event.getWindowId();
            packageName = event.getPackageName() == null ? "" : event.getPackageName().toString();
            activityClass = event.getClassName() == null ? "" : event.getClassName().toString();
            time = event.getEventTime();
        }

        boolean same(Candidate other) {
            return other != null && windowId == other.windowId && packageName.equals(other.packageName)
                    && activityClass.equals(other.activityClass);
        }
    }

    private final Runnable pendingTimeout = () -> {
        if (session != null && pending) {
            endSession(false);
            notice = getString(R.string.kongye_clicker_unsafe);
            publishStatus();
        }
    };

    private final Runnable visibleCheck = new Runnable() {
        @Override public void run() {
            if (!connected || session == null || overlay == null || !overlay.visible()) return;
            // reconcile posts exactly one next visible check, or stops it on uncertainty.
            reconcile(false);
        }
    };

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
            if (connected || metadataWorker != null || observingPermission || observingSession
                    || observingScreen || observingDisplay) disconnect();
            if (observingPermission || observingScreen || observingDisplay) return;
            initializeConnection();
        } catch (RuntimeException denied) {
            // This optional service must not crash the host if registration is refused by a ROM.
            disconnect();
        }
    }

    private void initializeConnection() {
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
            @Override public void configure() { openConfiguration(); }
            @Override public void hide() {
                try { ClickerController.hideControls(ClickerAccessibilityService.this); }
                catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            }
            @Override public void close() {
                try { ClickerController.closeControls(ClickerAccessibilityService.this); }
                catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            }
            @Override public void pointMoved(float x, float y) { acceptPoint(x, y); }
            @Override public void panelMoved(int x, int y) {
                if (lastFrame == null) return;
                try { store.panel(x, y, lastFrame.width, lastFrame.height, lastFrame.rotation); }
                catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
                reconcile(false);
            }
            @Override public void insetsChanged(int left, int top, int right, int bottom) {
                if (insets[0] == left && insets[1] == top && insets[2] == right && insets[3] == bottom) return;
                insets[0] = left;
                insets[1] = top;
                insets[2] = right;
                insets[3] = bottom;
                if (session != null) {
                    if (scheduler.isRunning() || scheduler.hasInFlight()) scheduler.pause(ClickerScheduler.Reason.UNSAFE);
                    overlay.hide();
                    ui.removeCallbacks(visibleCheck);
                    ui.removeCallbacks(insetsRefresh);
                    ui.post(insetsRefresh);
                }
            }
        });
        scheduler = new ClickerScheduler(new ClickerScheduler.Timer() {
            @Override public void postDelayed(Runnable task, long delayMs) { ticks.postDelayed(task, delayMs); }
            @Override public void remove(Runnable task) { ticks.removeCallbacks(task); }
        }, this::dispatchOne, this::updateOverlayState);
        connected = true;
        // Mark before registration: cleanup also handles an uncertain/partly successful call.
        // unregisterContentObserver removes both URI registrations for this same observer.
        observingPermission = true;
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false, permissionObserver);
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                false, permissionObserver);
        refreshSubscription();
        if (!connected) return;
        ClickerController.attach(this);
        publishStatus();
        // Enabling/reconnecting this service NEVER restores a target or starts playback.
    }

    boolean connected() { return connected; }
    String statusText() {
        String status = publishedStatus;
        return status != null ? status : getString(R.string.kongye_clicker_wait_launch);
    }

    synchronized void requestLaunch(long token, String packageName, int userId, long launchedAt) {
        if (!connected || token <= requestedToken) return;
        requestedToken = token;
        ui.post(() -> {
            if (connected && requestedToken == token && cancelledToken != token) {
                beginOnMain(token, packageName, userId, launchedAt);
            }
        });
    }

    synchronized void cancelLaunch(long token) {
        if (requestedToken == token) cancelledToken = token;
        ui.post(() -> {
            // A newer request can already be queued while the old target is still active.
            // End only the old session; never mark that newer request as cancelled.
            if (activeToken == token) endSession(false);
        });
    }

    private void beginOnMain(long token, String packageName, int userId, long launchedAt) {
        endSession(false);
        if (!connected || requestedToken != token || cancelledToken == token
                || !store.enabled() || !ClickerController.isServiceEnabled(this)) return;
        try {
            session = new ClickerSession(getPackageName(), packageName, userId, launchedAt);
            profile = store.current();
            int[] display = displayGeometry();
            if (display == null) throw new IllegalStateException("Missing default display");
            initialWidth = display[0];
            initialHeight = display[1];
            initialRotation = display[2];
            activeToken = token;
            pending = true;
            notice = null;
            observeSession(true);
            refreshSubscription();
            if (!connected || session == null) return;
            ui.postDelayed(pendingTimeout, PENDING_TIMEOUT_MS);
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
        if (!store.enabled() || !ClickerController.isServiceEnabled(this)) {
            closeSession();
            return;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (overlay.ownsWindow(event.getWindowId())) {
                reconcile(false);
                return;
            }
            Candidate next = new Candidate(event); // No getSource, getText, content description, or descendants.
            if (next.time < session.launchedAt) return;
            if (!pending && !next.same(candidate)) suspend(getString(R.string.kongye_clicker_unsafe), false);
            if (!session.acceptsPackage(next.packageName) || next.windowId < 0 || next.activityClass.isEmpty()) {
                suspend(getString(R.string.kongye_clicker_unsafe), true);
                return;
            }
            candidate = next;
            reconcile(true);
        } else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            reconcile(pending);
        }
    }

    /** Never promotes an unknown window to a target solely because it has the host package. */
    private void reconcile(boolean mayAuthorize) {
        if (session == null || !connected) return;
        if (activeToken != requestedToken || activeToken == cancelledToken) {
            endSession(false);
            return;
        }
        if (!store.enabled() || !ClickerController.isServiceEnabled(this)) {
            closeSession();
            return;
        }
        if (identity == null || candidate == null) {
            publishStatus();
            return;
        }
        Frame frame = readForeground();
        ClickerTargetIdentity.Binding binding = frame == null ? null
                : identity.verify(frame.packageName, candidate.packageName, candidate.activityClass);
        if (frame == null || binding == null || candidate.windowId != frame.id) {
            // Preparing/permission/loading pages may emit host events. Keep only the pending
            // launch request, never its authority, until a real target appears or it times out.
            suspend(getString(R.string.kongye_clicker_unsafe), !pending);
            return;
        }
        if (session.authorized() && !session.matches(frame.id, frame.packageName, binding.activity, binding.taskId, binding.pid)) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return;
        }
        if (!session.authorized()) {
            if (!mayAuthorize || !session.authorize(frame.id, frame.packageName, binding.activity,
                    binding.taskId, binding.pid, candidate.time, true)) return;
            pending = false;
            notice = null;
            ui.removeCallbacks(pendingTimeout);
        }
        if (store.hidden()) {
            ui.removeCallbacks(visibleCheck);
            overlay.hide();
            publishStatus();
            return;
        }
        try {
            if (!profile.hasPosition()) {
                profile = profile.withPosition((frame.safe.left + frame.safe.right) / 2f,
                        (frame.safe.top + frame.safe.bottom) / 2f, frame.width, frame.height, frame.rotation);
                store.current(profile);
            }
            lastFrame = frame;
            if (!overlay.show(frame, profile, stateText())) {
                suspend(getString(R.string.kongye_clicker_unsafe), true);
                return;
            }
            updateOverlayState();
            ui.removeCallbacks(visibleCheck);
            ui.postDelayed(visibleCheck, VISIBLE_CHECK_MS);
        } catch (RuntimeException failed) {
            suspend(getString(R.string.kongye_clicker_store_error), true);
        }
    }

    private void startFromControl() {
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
        if (!overlay.visible() || !overlay.markerAligned(profile) || !canPlace(frame, profile)) {
            notice = getString(R.string.kongye_clicker_position_invalid);
            scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            return false;
        }
        float[] point = ClickerGeometry.sample(profile.x, profile.y, profile.offsetRadiusPx, random);
        Path path = new Path();
        path.moveTo(point[0], point[1]);
        GestureDescription.Builder builder = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, 1L));
        if (Build.VERSION.SDK_INT >= 30) builder.setDisplayId(Display.DEFAULT_DISPLAY);
        GestureDescription gesture = builder.build();
        // Check once more immediately before submitting: never use a cached active package.
        Frame finalFrame = verifiedFrame();
        if (finalFrame == null) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return false;
        }
        if (!canPlace(finalFrame, profile)
                || !ClickerGeometry.allows(point[0], point[1], 0, finalFrame.safe, finalFrame.excluded)) {
            notice = getString(R.string.kongye_clicker_position_invalid);
            scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            return false;
        }
        lastFrame = finalFrame;
        return dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription description) { result.completed(); }
            @Override public void onCancelled(GestureDescription description) { result.cancelled(); }
        }, results);
    }

    private Frame verifiedFrame() {
        if (!connected || session == null || !session.authorized() || identity == null || candidate == null
                || activeToken != requestedToken || activeToken == cancelledToken
                || !store.enabled() || store.hidden() || !ClickerController.isServiceEnabled(this)) return null;
        Frame frame = readForeground();
        if (frame == null || candidate.windowId != frame.id) return null;
        ClickerTargetIdentity.Binding binding = identity.verify(frame.packageName, candidate.packageName, candidate.activityClass);
        return binding != null && session.matches(frame.id, frame.packageName, binding.activity, binding.taskId, binding.pid)
                ? frame : null;
    }

    private Frame readForeground() {
        int[] display = displayGeometry();
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (display == null || power == null || !power.isInteractive() || keyguard == null || keyguard.isKeyguardLocked()) return null;
        if (display[0] != initialWidth || display[1] != initialHeight || display[2] != initialRotation) return null;
        List<AccessibilityWindowInfo> windows = null;
        AccessibilityNodeInfo root = null;
        try {
            windows = getWindows();
            if (windows == null || windows.isEmpty()) return null;
            AccessibilityWindowInfo application = null;
            boolean activeOwnOverlay = false;
            for (AccessibilityWindowInfo window : windows) {
                if (Build.VERSION.SDK_INT >= 30 && window.getDisplayId() != Display.DEFAULT_DISPLAY) {
                    if (window.isActive() || window.isFocused()) return null;
                    continue;
                }
                boolean own = window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && overlay.ownsWindow(window.getId());
                if (own && window.isActive()) activeOwnOverlay = true;
                if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && window.isFocused()) {
                    if (application != null) return null;
                    application = window;
                } else if (!own && (window.isActive() || window.isFocused())) return null;
            }
            if (application == null || (!application.isActive() && !activeOwnOverlay)) return null;
            root = application.getRoot();
            if (root == null || root.getPackageName() == null) return null;
            String pkg = root.getPackageName().toString(); // The ONLY root-node property we read.
            if (session == null || !session.acceptsPackage(pkg)) return null;
            Rect applicationRect = new Rect();
            application.getBoundsInScreen(applicationRect);
            int top = Math.max(insets[1], dimension("status_bar_height", UiKit.dp(this, 24)));
            int left = insets[0];
            int right = insets[2];
            int bottom = insets[3];
            if (display[0] > display[1]) right = Math.max(right, dimension("navigation_bar_width", UiKit.dp(this, 48)));
            else bottom = Math.max(bottom, dimension("navigation_bar_height", UiKit.dp(this, 48)));
            ClickerGeometry.Bounds safe = new ClickerGeometry.Bounds(left, top, display[0] - right, display[1] - bottom)
                    .intersect(bounds(applicationRect));
            if (!safe.valid()) return null;
            List<ClickerGeometry.Bounds> excluded = new ArrayList<>();
            for (AccessibilityWindowInfo window : windows) {
                if (window.getId() == application.getId()) continue;
                if (Build.VERSION.SDK_INT >= 30 && window.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                boolean own = window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && overlay.ownsWindow(window.getId());
                if (own && overlay.ownsLiveWindow(window.getId())) continue;
                Rect rect = new Rect();
                window.getBoundsInScreen(rect);
                ClickerGeometry.Bounds block = bounds(rect);
                if (!block.valid()) continue;
                if (own) {
                    // If WindowManager still reports an input window just removed/replaced,
                    // never tap through its old bounds before its removal is observable.
                    excluded.add(block);
                    continue;
                }
                if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return null;
                if (window.getLayer() > application.getLayer()) {
                    boolean bar = window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM && systemBar(rect, display[0], display[1]);
                    if (!bar && safe.intersects(block)) return null;
                    excluded.add(block);
                }
            }
            ClickerGeometry.Bounds controls = overlay.controlBounds();
            if (controls != null) {
                if (!safe.covers(controls)) return null; // Stop/Pause must remain inside reachable content.
                excluded.add(controls);
            }
            return new Frame(application.getId(), pkg, display[0], display[1], display[2], safe, excluded);
        } catch (RuntimeException unavailable) {
            return null;
        } finally {
            if (root != null) root.recycle();
            if (windows != null) for (AccessibilityWindowInfo window : windows) window.recycle();
        }
    }

    private boolean canPlace(Frame frame, ClickerProfile profile) {
        if (frame == null || profile == null || !profile.fitsDisplay(frame.width, frame.height, frame.rotation)) return false;
        List<ClickerGeometry.Bounds> blocked = new ArrayList<>(frame.excluded);
        ClickerGeometry.Bounds controls = overlay.controlBounds();
        if (controls == null || !frame.safe.covers(controls)) return false;
        blocked.add(controls);
        return ClickerGeometry.allows(profile.x, profile.y, profile.offsetRadiusPx, frame.safe, blocked);
    }

    private void acceptPoint(float x, float y) {
        Frame frame = verifiedFrame();
        if (frame == null) {
            suspend(getString(R.string.kongye_clicker_unsafe), true);
            return;
        }
        ClickerProfile moved = profile.withPosition(x, y, frame.width, frame.height, frame.rotation);
        if (!canPlace(frame, moved)) {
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

    void restoreControls() {
        notice = null;
        reconcile(true);
        publishStatus();
    }

    void hideControls() {
        scheduler.pause(ClickerScheduler.Reason.USER);
        ui.removeCallbacks(visibleCheck);
        ui.removeCallbacks(insetsRefresh);
        overlay.hide();
        lastFrame = null;
        notice = getString(R.string.kongye_clicker_hidden);
        publishStatus();
    }

    void hostUiResumed() {
        if (session == null) {
            notice = null;
            publishStatus();
            return;
        }
        suspend(getString(store.hidden() ? R.string.kongye_clicker_hidden : R.string.kongye_clicker_paused), true);
    }

    void pauseForEdit() {
        scheduler.reset();
        runProfile = null;
        notice = getString(R.string.kongye_clicker_paused);
        updateOverlayState();
    }

    void profileChanged() {
        try {
            profile = store.current();
            notice = null;
            reconcile(false);
        } catch (RuntimeException failed) {
            suspend(getString(R.string.kongye_clicker_store_error), true);
        }
    }

    void closeSession() { endSession(true); }

    private void endSession(boolean cancelRequested) {
        if (cancelRequested) synchronized (this) { cancelledToken = requestedToken; }
        activeToken = 0;
        session = null;
        identity = null;
        candidate = null;
        lastFrame = null;
        runProfile = null;
        profile = null;
        pending = false;
        notice = null;
        ui.removeCallbacks(pendingTimeout);
        ui.removeCallbacks(visibleCheck);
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
        if (session != null) session.invalidate();
        if (clearCandidate) candidate = null;
        lastFrame = null;
        notice = message;
        if (scheduler != null) scheduler.pause(ClickerScheduler.Reason.UNSAFE);
        ui.removeCallbacks(visibleCheck);
        ui.removeCallbacks(insetsRefresh);
        if (overlay != null) overlay.hide();
        publishStatus();
    }

    private void updateOverlayState() {
        if (tearingDown) {
            publishStatus();
            return;
        }
        if (store == null || scheduler == null || overlay == null) return;
        boolean placement = session != null && session.authorized() && canPlace(lastFrame, profile)
                && overlay.markerAligned(profile);
        String text = stateText();
        if (!scheduler.isRunning() && !scheduler.hasInFlight() && overlay.visible() && !placement
                && notice == null) text = getString(R.string.kongye_clicker_position_invalid);
        overlay.state(text, scheduler.isRunning(), scheduler.hasInFlight(), placement,
                scheduler.completedCount() > 0 && scheduler.reason() != ClickerScheduler.Reason.COMPLETE);
        publishedStatus = text;
    }

    private String stateText() {
        if (scheduler != null && scheduler.isRunning()) return getString(R.string.kongye_clicker_progress, scheduler.completedCount());
        if (notice != null) return notice;
        if (store != null && !store.enabled()) return getString(R.string.kongye_clicker_disabled);
        if (store != null && store.hidden()) return getString(R.string.kongye_clicker_hidden);
        if (session == null) return getString(R.string.kongye_clicker_wait_launch);
        if (pending) return getString(R.string.kongye_clicker_wait_target);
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

    void preferencesChanged() {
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
            boolean listen = session != null && store != null && store.enabled();
            info.eventTypes = listen ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED | AccessibilityEvent.TYPE_WINDOWS_CHANGED : 0;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 0;
            info.packageNames = null; // Leaving for ANY package must be observable; never read its text.
            info.flags = listen ? AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS : 0;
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

    private void openConfiguration() {
        hostUiResumed();
        try {
            Intent intent = ClickerController.settingsIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (RuntimeException unavailable) { toast(R.string.kongye_clicker_settings_missing); }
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
        tearingDown = true;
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
