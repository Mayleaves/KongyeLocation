package io.virtualapp.clicker;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

import io.virtualapp.R;

/** Optional explicit-launch runtime. No accessibility grant, boot receiver or sticky restart. */
public final class ClickerShizukuService extends Service implements ClickerRuntime {
    private static final String STOP = "io.virtualapp.clicker.STOP_SHIZUKU";
    private static final String CHANNEL = "kongye_clicker_shizuku";
    private static final int NOTIFICATION_ID = 7103;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler ticks = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final ClickerTargetAcquisition acquisition = new ClickerTargetAcquisition();
    private volatile boolean connected;
    private volatile boolean destroyed;
    private volatile long requestedToken;
    private volatile long cancelledToken;
    private volatile long activeToken;
    private volatile String publishedStatus;
    private ClickerStore store;
    private ClickerOverlay overlay;
    private ClickerScheduler scheduler;
    private ClickerSession session;
    private ClickerProfile profile;
    private ClickerProfile runProfile;
    private ClickerTargetIdentity identity;
    private ClickerAccessibilityService.Frame lastFrame;
    private ClickerShellWindowSnapshot lastSnapshot;
    private ClickerDisplayGeometry initialDisplay;
    private ThreadPoolExecutor worker;
    private boolean checking;
    private boolean inputPending;
    private volatile String checkedFailure = "window-metadata";
    private String notice;

    private final Runnable check = () -> checkTarget();
    private final ClickerShizukuBridge.Listener bridgeListener = new ClickerShizukuBridge.Listener() {
        @Override public void onConnected() {
            if (destroyed || !eligible()) { stopSelf(); return; }
            connected = true;
            ClickerDiagnostics.record(ClickerShizukuService.this, "shizuku connected");
            ClickerController.attach(ClickerShizukuService.this);
            publish();
        }
        @Override public void onDisconnected() {
            if (destroyed) return;
            connected = false;
            endSession(false);
            notice = getString(R.string.kongye_clicker_shizuku_stopped);
            publish();
            ClickerDiagnostics.record(ClickerShizukuService.this, "shizuku binder-disconnected");
            ClickerController.detach(ClickerShizukuService.this);
            stopSelf();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        ClickerDiagnostics.record(this, "shizuku onCreate");
        store = new ClickerStore(this);
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) throw new IllegalStateException("No notification manager");
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "连点器 · Shizuku", NotificationManager.IMPORTANCE_LOW));
            PendingIntent settings = PendingIntent.getActivity(this, 0, ClickerController.settingsIntent(this), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, ClickerShizukuService.class).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(this, CHANNEL).setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("连点器 · Shizuku").setContentText("仅在本次主动打开的目标中运行，点击仍需手动开始")
                    .setContentIntent(settings).setOngoing(true).addAction(new Notification.Action.Builder(null, "关闭控制", stop).build()).build();
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NOTIFICATION_ID, notification);
            if (!eligible()) {
                ClickerDiagnostics.record(this, "shizuku init-not-eligible enabled=" + store.enabled() + " backend=" + store.backend().key + " authorized=" + ClickerController.isBackendAuthorized(this));
                stopSelf(); return;
            }
            worker = ClickerAccessibilityService.newMetadataWorker();
            overlay = new ClickerOverlay(this, store, new ClickerOverlay.Listener() {
                @Override public void start() { startFromControl(); }
                @Override public void pause() { if (scheduler != null) scheduler.pause(ClickerScheduler.Reason.USER); notice = getString(R.string.kongye_clicker_paused); publish(); }
                @Override public void hide() { ClickerController.hideControls(ClickerShizukuService.this); }
                @Override public void close() { ClickerController.closeControls(ClickerShizukuService.this); }
                @Override public void pointMoved(int index, float x, float y) { acceptPoint(index, x, y); }
                @Override public void addPoint() { addClickPoint(); }
                @Override public void removePoint(int index) { removeClickPoint(index); }
                @Override public void panelMoved(int x, int y) {
                    if (lastFrame != null) store.panel(x, y, lastFrame.width, lastFrame.height, lastFrame.rotation);
                    publish();
                }
                @Override public void insetsChanged(int l, int t, int r, int b) { }
            }, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            scheduler = new ClickerScheduler(new ClickerScheduler.Timer() {
                @Override public void postDelayed(Runnable task, long delayMs) { ticks.postDelayed(task, delayMs); }
                @Override public void remove(Runnable task) { ticks.removeCallbacks(task); }
            }, this::dispatchOne, this::publish, 10_000L);
            if (!ClickerShizukuBridge.bind(this, bridgeListener)) {
                ClickerDiagnostics.record(this, "shizuku bind-request-refused");
                notice = getString(R.string.kongye_clicker_shizuku_stopped); publish(); stopSelf();
            }
        } catch (RuntimeException denied) {
            ClickerDiagnostics.record(this, "shizuku runtime-init-refused");
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) ClickerController.closeControls(this);
        else if (!destroyed && eligible() && !connected && worker != null && overlay != null) {
            // A fresh explicit launch can arrive while a previous stop is still queued.
            // Reuse the existing instance/binding instead of losing that launch.
            ClickerShizukuBridge.bind(this, bridgeListener);
        }
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public boolean connected() { return connected && !destroyed && ClickerShizukuBridge.connected(); }
    @Override public String statusText() { return publishedStatus == null ? getString(R.string.kongye_clicker_wait_launch) : publishedStatus; }
    private boolean eligible() { return store != null && store.enabled() && store.backend() == ClickerBackend.SHIZUKU && ClickerController.isBackendAuthorized(this); }

    @Override public synchronized boolean requestLaunch(long token, String pkg, int userId, long launchedAt) {
        if (!connected() || token <= requestedToken || (userId < 0 && !nativeQaTarget(pkg, userId))) return false;
        requestedToken = token;
        return ui.post(() -> begin(token, pkg, userId, launchedAt));
    }
    @Override public synchronized void cancelLaunch(long token) {
        if (requestedToken == token) cancelledToken = token;
        ui.post(() -> { if (activeToken == token) endSession(false); });
    }
    private void begin(long token, String pkg, int userId, long launchedAt) {
        if (!connected() || requestedToken != token || cancelledToken == token || !eligible() || store.hidden()) return;
        endSession(false);
        if (ClickerLaunchRequests.remainingMs(launchedAt, SystemClock.uptimeMillis()) == 0) return;
        try {
            session = new ClickerSession(getPackageName(), pkg, userId, launchedAt);
            profile = store.current();
            initialDisplay = ClickerDisplayGeometry.read(this);
            if (initialDisplay == null) throw new IllegalStateException("No display geometry");
            activeToken = token; acquisition.begin(launchedAt); notice = null;
            // Resolve from the poll once an old bounded operation finishes; do not discard
            // a fresh launch merely because the previous input is occupying the queue.
            publish(); scheduleCheck();
        } catch (RuntimeException unavailable) { park(getString(R.string.kongye_clicker_shizuku_unsupported)); }
    }
    private boolean nativeQaTarget(String pkg, int userId) {
        return io.virtualapp.BuildConfig.DEBUG && getPackageName().endsWith(".lab") && userId == -1
                && "com.kongye.sandboxprobe".equals(pkg);
    }
    private boolean current(long token) { return connected() && eligible() && activeToken == token && requestedToken == token && cancelledToken != token && session != null && !store.hidden(); }
    private void scheduleCheck() {
        ui.removeCallbacks(check);
        if (!destroyed && connected() && session != null) ui.postDelayed(check, 250L);
    }
    private void checkTarget() {
        if (destroyed || session == null) return;
        if (!connected() || !eligible()) { closeSession(); return; }
        if (acquisition.waiting() && acquisition.remainingMs(SystemClock.uptimeMillis()) == 0) {
            ClickerDiagnostics.record(this, "shizuku target-acquisition-timeout"); closeSession(); return;
        }
        if (checking || inputPending) { scheduleCheck(); return; }
        final long token = activeToken;
        final ClickerTargetIdentity target = identity;
        final String requestedPackage = session.packageName;
        final int requestedUser = session.userId;
        checking = true;
        try {
            worker.execute(() -> {
                ClickerTargetIdentity resolved = target == null ? ClickerTargetIdentity.resolve(getApplicationContext(), requestedPackage, requestedUser) : target;
                Checked checked = resolved == null ? null : readChecked(resolved);
                ui.post(() -> {
                    checking = false;
                    if (current(token)) {
                        identity = resolved;
                        if (resolved == null) checkedFailure = "target-metadata";
                        acceptChecked(checked);
                    }
                    scheduleCheck();
                });
            });
        } catch (RejectedExecutionException busy) { checking = false; scheduleCheck(); }
    }

    private static final class Checked {
        final ClickerShellWindowSnapshot snapshot;
        final ClickerTargetIdentity.Binding binding;
        final ClickerAccessibilityService.Frame frame;
        Checked(ClickerShellWindowSnapshot snapshot, ClickerTargetIdentity.Binding binding, ClickerAccessibilityService.Frame frame) {
            this.snapshot = snapshot; this.binding = binding; this.frame = frame;
        }
    }
    private Checked readChecked(ClickerTargetIdentity target) {
        try {
            checkedFailure = "service-or-permission";
            if (destroyed || !eligible() || !connected()) return null;
            PowerManager power = getSystemService(PowerManager.class);
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            checkedFailure = "screen-locked";
            if (power == null || !power.isInteractive() || keyguard == null || keyguard.isKeyguardLocked()) return null;
            checkedFailure = "display-changed";
            ClickerDisplayGeometry display = ClickerDisplayGeometry.read(this);
            if (display == null || initialDisplay == null || display.width != initialDisplay.width || display.height != initialDisplay.height || display.rotation != initialDisplay.rotation) return null;
            checkedFailure = "window-metadata";
            ClickerShellWindowSnapshot snapshot = ClickerShizukuBridge.snapshot(overlay.ownerPrefix());
            if (snapshot == null || !snapshot.valid()) return null;
            ComponentName component = ComponentName.unflattenFromString(snapshot.component);
            ClickerSession requested = session;
            ClickerTargetIdentity.Binding binding = requested != null && nativeQaTarget(requested.packageName, requested.userId) && component != null
                    ? target.verify(component.getPackageName(), component.getPackageName(), component.getClassName())
                    : target.verifyFocusedComponent(component, snapshot.ownerUid);
            if (binding == null) { checkedFailure = target.failureReason(); return null; }
            checkedFailure = "window-bounds"; // All virtual task/process/user checks above remain mandatory.
            ClickerGeometry.Bounds safe = display.safe.intersect(new ClickerGeometry.Bounds(snapshot.left, snapshot.top, snapshot.right, snapshot.bottom));
            if (!safe.valid()) return null;
            if (snapshot.keyboardVisible && snapshot.keyboardTop > safe.top + io.virtualapp.ui.UiKit.dp(this, 48)
                    && snapshot.keyboardTop < safe.bottom) {
                safe = new ClickerGeometry.Bounds(safe.left, safe.top, safe.right, snapshot.keyboardTop);
            }
            List<ClickerGeometry.Bounds> blocked = new ArrayList<>();
            for (ClickerShellWindowSnapshot.Bounds b : snapshot.blockers) blocked.add(new ClickerGeometry.Bounds(b.left, b.top, b.right, b.bottom));
            int id = snapshot.token.hashCode() & Integer.MAX_VALUE;
            checkedFailure = null;
            return new Checked(snapshot, binding, new ClickerAccessibilityService.Frame(id, component.getPackageName(), display.width, display.height, display.rotation, safe, blocked));
        } catch (RuntimeException unavailable) { checkedFailure = "metadata-exception"; return null; }
    }
    private void acceptChecked(Checked checked) {
        if (checked == null) { park(unverifiedMessage()); return; }
        boolean matching = checked.binding.activity == null ? session.matchesWindow(checked.frame.id, checked.frame.packageName)
                : session.matches(checked.frame.id, checked.frame.packageName, checked.binding.activity, checked.binding.taskId, checked.binding.pid);
        boolean same = session.authorized() && matching && lastSnapshot != null && lastSnapshot.token.equals(checked.snapshot.token);
        if (!same) {
            scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            boolean authorized = checked.binding.activity == null
                    ? session.authorizeWindow(checked.frame.id, checked.frame.packageName, SystemClock.uptimeMillis(), true)
                    : session.authorize(checked.frame.id, checked.frame.packageName, checked.binding.activity, checked.binding.taskId, checked.binding.pid, SystemClock.uptimeMillis(), true);
            if (!authorized) { park(getString(R.string.kongye_clicker_unsafe)); return; }
        }
        lastFrame = checked.frame; lastSnapshot = checked.snapshot;
        if (checked.snapshot.keyboardVisible) {
            if (scheduler.isRunning()) scheduler.pause(ClickerScheduler.Reason.UNSAFE);
            notice = getString(R.string.kongye_clicker_keyboard_paused);
        } else if (getString(R.string.kongye_clicker_keyboard_paused).equals(notice)) notice = null;
        try {
            if (!profile.hasPosition()) {
                profile = profile.withPosition((checked.frame.safe.left + checked.frame.safe.right) / 2f,
                        (checked.frame.safe.top + checked.frame.safe.bottom) / 2f, checked.frame.width, checked.frame.height, checked.frame.rotation);
                store.current(profile);
            }
            if (!overlay.show(lastFrame, profile, stateText())) { park(getString(R.string.kongye_clicker_overlay_permission)); return; }
            if (overlay.visible()) {
                if (!acquisition.acquired(SystemClock.uptimeMillis())) { closeSession(); return; }
                if (!checked.snapshot.keyboardVisible) notice = null;
            }
            publish();
        } catch (RuntimeException refused) { park(getString(R.string.kongye_clicker_store_error)); }
    }
    private boolean placeable(ClickerAccessibilityService.Frame frame, ClickerProfile point) {
        if (frame == null || point == null || (lastSnapshot != null && lastSnapshot.keyboardVisible)
                || !point.fitsDisplay(frame.width, frame.height, frame.rotation)) return false;
        ClickerGeometry.Bounds controls = overlay.controlBounds();
        if (controls == null || !frame.safe.covers(controls)) return false;
        for (ClickerPoint member : point.points) {
            if (!pointPlaceable(frame, member, point.effectiveOffsetRadiusPx(member))) return false;
        }
        return true;
    }
    private boolean pointPlaceable(ClickerAccessibilityService.Frame frame, ClickerPoint point, int radius) {
        if (frame == null || !point.fitsDisplay(frame.width, frame.height, frame.rotation)) return false;
        ClickerGeometry.Bounds controls = overlay.controlBounds();
        if (controls == null || !frame.safe.covers(controls)) return false;
        List<ClickerGeometry.Bounds> blocked = new ArrayList<>(frame.excluded); blocked.add(controls);
        return ClickerGeometry.allows(point.x, point.y, radius, frame.safe, blocked);
    }

    private void startFromControl() {
        if (lastSnapshot != null && lastSnapshot.keyboardVisible) {
            notice = getString(R.string.kongye_clicker_keyboard_paused); publish(); return;
        }
        if (!connected() || session == null || !session.authorized() || acquisition.waiting() || !overlay.isExpanded() || !overlay.markerAligned(profile) || !placeable(lastFrame, profile)) {
            notice = getString(R.string.kongye_clicker_position_invalid); publish(); return;
        }
        if (scheduler.hasInFlight()) { notice = getString(R.string.kongye_clicker_pending_gesture); publish(); return; }
        boolean reset = runProfile == null || !runProfile.identified("", "").equals(profile.identified("", "")) || scheduler.reason() == ClickerScheduler.Reason.COMPLETE;
        runProfile = profile; notice = null; scheduler.start(profile.intervalMs, profile.clickCount, reset);
    }
    /** Fresh host-only task/process/user proof; the user-service supplies fresh window proof. */
    private ClickerDisplayGeometry identityBeforeInput(ClickerTargetIdentity target, ClickerShellWindowSnapshot bound) {
        try {
            if (destroyed || !eligible() || !connected() || bound == null || !bound.valid() || session == null) return null;
            PowerManager power = getSystemService(PowerManager.class);
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            if (power == null || !power.isInteractive() || keyguard == null || keyguard.isKeyguardLocked()) return null;
            ClickerDisplayGeometry display = ClickerDisplayGeometry.read(this);
            if (display == null || initialDisplay == null || display.width != initialDisplay.width
                    || display.height != initialDisplay.height || display.rotation != initialDisplay.rotation
                    || profile == null || !profile.fitsDisplay(display.width, display.height, display.rotation)) return null;
            ComponentName component = ComponentName.unflattenFromString(bound.component);
            ClickerTargetIdentity.Binding binding = nativeQaTarget(session.packageName, session.userId) && component != null
                    ? target.verify(component.getPackageName(), component.getPackageName(), component.getClassName())
                    : target.verifyFocusedComponent(component, bound.ownerUid);
            if (binding == null) { checkedFailure = target.failureReason(); return null; }
            int id = bound.token.hashCode() & Integer.MAX_VALUE;
            boolean matching = binding.activity == null ? session.matchesWindow(id, component.getPackageName())
                    : session.matches(id, component.getPackageName(), binding.activity, binding.taskId, binding.pid);
            return matching ? display : null;
        } catch (RuntimeException unavailable) { return null; }
    }

    private boolean dispatchOne(ClickerScheduler.Result result) {
        if (!current(activeToken) || identity == null || !placeable(lastFrame, profile) || inputPending) return false;
        final long token = activeToken;
        final ClickerTargetIdentity target = identity;
        final ClickerProfile point = profile;
        final ClickerShellWindowSnapshot boundSnapshot = lastSnapshot;
        final String boundToken = boundSnapshot == null ? "" : boundSnapshot.token;
        final float[] pointCoordinates = new float[point.points.size() * 2];
        final int[] radii = new int[point.points.size()];
        for (int i = 0; i < point.points.size(); i++) {
            ClickerPoint item = point.points.get(i);
            pointCoordinates[2 * i] = item.x;
            pointCoordinates[2 * i + 1] = item.y;
            radii[i] = point.effectiveOffsetRadiusPx(item);
        }
        final ClickerPoint member = point.pointForCompleted(scheduler.completedCount());
        final int pressDurationMs = point.effectivePressDurationMs(member);
        final int nextIntervalMs = point.effectiveIntervalMs(member);
        final float[] sampled = ClickerGeometry.sample(member.x, member.y, point.effectiveOffsetRadiusPx(member), random);
        final int x = Math.round(sampled[0]), y = Math.round(sampled[1]);
        final ClickerGeometry.Bounds controls = overlay.controlBounds();
        inputPending = true;
        try {
            worker.execute(() -> {
                boolean completed = false;
                Checked fresh = null;
                try {
                    ClickerDisplayGeometry display = identityBeforeInput(target, boundSnapshot);
                    if (current(token) && display != null && controls != null && display.safe.covers(controls)) {
                        float[] safeAndControls = {display.safe.left, display.safe.top, display.safe.right, display.safe.bottom,
                                controls.left, controls.top, controls.right, controls.bottom};
                        // The host just proved task/process/virtual user. The user-service now
                        // takes the only fresh window dump and validates every point and blocker,
                        // plus the exact bound component/token/owner, before this one input.
                        completed = ClickerShizukuBridge.tapProfile(boundSnapshot, x, y, pressDurationMs,
                                overlay.ownerPrefix(), pointCoordinates, radii, safeAndControls);
                    }
                    // Diagnostic refresh after failure only. Never submit the input a second time.
                    if (!completed && current(token)) fresh = readChecked(target);
                } catch (RuntimeException permissionOrWindowChanged) {
                    // Still release this result's in-flight lock on the host Looper below.
                }
                final boolean success = completed;
                final Checked observed = fresh;
                ui.post(() -> {
                    inputPending = false;
                    if (success) result.completed(nextIntervalMs); else result.cancelled();
                    if (current(token) && !success) {
                        if (observed != null && observed.snapshot.keyboardVisible && observed.snapshot.token.equals(boundToken)) acceptChecked(observed);
                        else park(unverifiedMessage());
                    }
                    scheduleCheck();
                });
            });
            return true;
        } catch (RejectedExecutionException busy) { inputPending = false; return false; }
    }
    private void acceptPoint(int index, float x, float y) {
        if (lastFrame == null || session == null || !session.authorized() || index < 0 || index >= profile.points.size()) return;
        if (lastSnapshot != null && lastSnapshot.keyboardVisible) {
            notice = getString(R.string.kongye_clicker_keyboard_paused); overlay.show(lastFrame, profile, stateText()); publish(); return;
        }
        ClickerProfile moved = profile.withPointPosition(index, x, y, lastFrame.width, lastFrame.height, lastFrame.rotation);
        if (!pointPlaceable(lastFrame, moved.points.get(index), moved.effectiveOffsetRadiusPx(moved.points.get(index)))) {
            notice = getString(R.string.kongye_clicker_position_invalid); overlay.show(lastFrame, profile, stateText()); publish(); return;
        }
        applyEditedProfile(moved);
    }

    private void addClickPoint() {
        if (lastFrame == null || profile == null || session == null || !session.authorized() || scheduler.hasInFlight()) return;
        if (profile.points.size() >= ClickerProfile.MAX_POINTS) { notice = getString(R.string.kongye_clicker_point_limit); publish(); return; }
        List<ClickerGeometry.Bounds> blocked = new ArrayList<>(lastFrame.excluded);
        ClickerGeometry.Bounds controls = overlay.controlBounds(); if (controls != null) blocked.add(controls);
        float[] point = ClickerPointPlacement.next(profile, lastFrame.width, lastFrame.height, lastFrame.rotation,
                lastFrame.safe, blocked, io.virtualapp.ui.UiKit.dp(this, 44));
        if (point == null) { notice = getString(R.string.kongye_clicker_position_invalid); publish(); return; }
        applyEditedProfile(profile.withAddedPoint(point[0], point[1], lastFrame.width, lastFrame.height, lastFrame.rotation));
    }

    private void removeClickPoint(int index) {
        if (lastFrame == null || profile == null || index < 0 || index >= profile.points.size() || scheduler.hasInFlight()) return;
        if (profile.points.size() <= 1) return;
        applyEditedProfile(profile.withoutPoint(index));
    }

    private void applyEditedProfile(ClickerProfile edited) {
        try {
            scheduler.reset(); runProfile = null; store.current(edited); profile = edited; notice = null;
            overlay.show(lastFrame, profile, stateText()); publish();
        } catch (RuntimeException failed) { notice = getString(R.string.kongye_clicker_store_error); publish(); }
    }

    private String unverifiedMessage() {
        String reason = checkedFailure == null ? "window-changed" : checkedFailure;
        ClickerDiagnostics.record(this, "shizuku target=" + reason);
        return getString(R.string.kongye_clicker_shizuku_window_reason, verificationReason(reason));
    }

    private static String verificationReason(String reason) {
        switch (reason) {
            case "window-owner": return "窗口所属应用与宿主不一致";
            case "window-package": return "当前窗口不是本次目标";
            case "focused-activity-mismatch": return "窗口活动与分身任务不一致";
            case "host-task-missing": return "未取得宿主任务";
            case "host-task-not-foreground": return "当前宿主任务不是目标分身";
            case "opaque-stub-missing": return "未确认分身占位窗口";
            case "virtual-task-mismatch": return "分身任务不一致";
            case "virtual-process-missing": return "未确认分身进程";
            case "virtual-user-or-process-mismatch": return "分身用户或进程不一致";
            case "screen-locked": return "屏幕未解锁或已关闭";
            case "display-changed": return "显示方向或尺寸改变";
            case "window-bounds": return "窗口边界不完整";
            case "service-or-permission": return "服务连接或授权不可用";
            case "target-metadata": return "未取得目标应用元数据";
            case "metadata-exception": return "系统元数据读取失败";
            case "window-changed": return "窗口切换或点按未获系统接受";
            default: return "系统窗口或虚拟分身元数据未能完整核实";
        }
    }

    private void park(String message) {
        if (session != null) { session.invalidate(); acquisition.await(SystemClock.uptimeMillis()); }
        if (scheduler != null) scheduler.pause(ClickerScheduler.Reason.UNSAFE);
        lastFrame = null; lastSnapshot = null; notice = message;
        if (overlay != null) overlay.hide();
        ClickerDiagnostics.record(this, "shizuku window-unverified");
        publish(); scheduleCheck();
    }
    @Override public void hostUiResumed() { if (session != null) { scheduler.reset(); runProfile = null; park(getString(R.string.kongye_clicker_paused)); } }
    @Override public void pauseForEdit() { if (scheduler != null) scheduler.reset(); runProfile = null; publish(); }
    @Override public void profileChanged() { profile = store.current(); if (lastFrame != null) overlay.show(lastFrame, profile, stateText()); publish(); }
    @Override public void preferencesChanged() { if (!eligible()) closeSession(); else publish(); }
    @Override public void restoreControls() { scheduleCheck(); }
    @Override public void hideControls() { closeSession(); }
    @Override public void closeSession() {
        cancelledToken = requestedToken;
        endSession(false); connected = false;
        ClickerController.detach(this); ClickerShizukuBridge.release(); stopSelf();
    }
    private void endSession(boolean release) {
        activeToken = 0; session = null; identity = null; profile = null; runProfile = null; initialDisplay = null;
        lastFrame = null; lastSnapshot = null; acquisition.clear(); ui.removeCallbacks(check);
        if (scheduler != null) scheduler.reset();
        if (overlay != null) overlay.hide();
        if (release && scheduler != null) scheduler.release();
    }
    private String stateText() {
        if (notice != null) return notice;
        if (session == null) return getString(R.string.kongye_clicker_wait_launch);
        if (acquisition.waiting()) return getString(R.string.kongye_clicker_wait_target);
        if (scheduler.isRunning()) return getString(R.string.kongye_clicker_progress, scheduler.completedCount());
        switch (scheduler.reason()) {
            case COMPLETE: return getString(R.string.kongye_clicker_complete, scheduler.completedCount());
            case TIMEOUT: return getString(R.string.kongye_clicker_shizuku_input_timeout);
            case USER: return getString(R.string.kongye_clicker_paused);
            case UNSAFE: return getString(R.string.kongye_clicker_unsafe);
            case REJECTED: return getString(R.string.kongye_clicker_rejected);
            case CANCELLED: return getString(R.string.kongye_clicker_cancelled);
            default: return getString(R.string.kongye_clicker_ready);
        }
    }
    private void publish() {
        if (destroyed || store == null) return;
        String text = stateText(); publishedStatus = text;
        if (overlay != null && scheduler != null) overlay.state(text, scheduler.isRunning(), scheduler.hasInFlight(),
                session != null && session.authorized() && !acquisition.waiting() && !inputPending
                        && overlay.markerAligned(profile) && placeable(lastFrame, profile),
                scheduler.completedCount() > 0 && scheduler.reason() != ClickerScheduler.Reason.COMPLETE);
    }
    @Override public void onDestroy() {
        destroyed = true; connected = false; ClickerController.detach(this);
        endSession(true); ClickerShizukuBridge.release();
        if (worker != null) worker.shutdownNow();
        if (overlay != null) overlay.destroy();
        ui.removeCallbacksAndMessages(null); ticks.removeCallbacksAndMessages(null);
        stopForeground(true); super.onDestroy();
    }
}
