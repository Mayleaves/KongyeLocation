package io.virtualapp.clicker;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import io.virtualapp.R;

/**
 * Host launch interface. Never writes secure settings or starts clicking. Only the explicitly
 * selected Shizuku backend starts its user-visible runtime after an authorized target launch.
 *
 * UI mutations (enabled/visibility/profile methods) must be called on the main thread. Queries,
 * beginLaunch, cancelLaunch and onAppLaunch may be called on any thread. Register the service
 * in the HOST MAIN PROCESS (no android:process). Debug/release identities use Context's package.
 *
 * Preferred launch hook: keep the long returned by beginLaunch immediately BEFORE the existing
 * VActivityManager.startActivity call, after permission/preparation branches. Cancel that token
 * on negative result, exception, failure callback, user-aborted preparation, or launch timeout.
 * The successful onAppOpened callback must NOT call beginLaunch again. External system share
 * and installer routes, boot and recents must not issue tokens. An explicit Open action inside
 * this host that reuses its private LoadingActivity flow is an authorized user launch route.
 */
public final class ClickerController {
    /** Explicitly launched, nonvirtual app; nonnegative IDs identify virtual users. */
    public static final int USER_NATIVE = -1;
    private static final AtomicLong NEXT_LAUNCH = new AtomicLong();
    // This lock serializes acceptance/handoff with UI close/disable and token cancellation.
    private static final ClickerLaunchRequests LAUNCHES = new ClickerLaunchRequests();
    private static final Handler LAUNCH_UI = new Handler(Looper.getMainLooper());
    private static final String ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS";
    private static volatile ClickerAccessibilityService connected;
    private static volatile ClickerShizukuService shizukuConnected;
    private static Runnable pendingExpiry;

    private ClickerController() { }

    public static boolean isEnabled(Context context) { return new ClickerStore(context).enabled(); }
    public static ClickerBackend backend(Context context) { return new ClickerStore(context).backend(); }

    public static void setBackend(Context context, ClickerBackend backend) {
        requireMainThread();
        synchronized (LAUNCHES) {
            clearPending(context);
            if (connected != null) connected.closeSession();
            if (shizukuConnected != null) shizukuConnected.closeSession();
            new ClickerStore(context).backend(backend);
            if (connected != null) connected.preferencesChanged();
            context.stopService(new Intent(context, ClickerShizukuService.class));
            ClickerDiagnostics.record(context, "backend=" + backend.key);
        }
    }

    public static boolean isBackendAuthorized(Context context) {
        if (backend(context) == ClickerBackend.ACCESSIBILITY) return isServiceEnabled(context);
        return ClickerShizukuBridge.running() && ClickerShizukuBridge.supported() && ClickerShizukuBridge.granted()
                && Settings.canDrawOverlays(context);
    }

    public static void setEnabled(Context context, boolean enabled) {
        requireMainThread();
        synchronized (LAUNCHES) {
            clearPending(context);
            if (connected != null) connected.closeSession();
            if (shizukuConnected != null) shizukuConnected.closeSession();
            new ClickerStore(context).enabled(enabled);
            if (connected != null) connected.preferencesChanged();
            if (!enabled) context.stopService(new Intent(context, ClickerShizukuService.class));
            ClickerDiagnostics.record(context, "enabled=" + enabled);
        }
    }

    /** Saved system authorization, distinct from the module preference and live connection. */
    public static boolean isServiceEnabled(Context context) {
        try {
            // Enabled-service queries can omit an unbound/suppressed service. Read the saved
            // system choice instead, without writing settings or attempting to bind the service.
            return ClickerServiceAuthorization.isGranted(
                    Settings.Secure.getInt(context.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1,
                    Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    context.getPackageName(), ClickerAccessibilityService.class.getName());
        } catch (RuntimeException unreadableOnThisSystem) {
            // Some systems restrict these reads; retain the public API as a best-effort fallback.
        }
        try {
            AccessibilityManager manager = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (manager == null || !manager.isEnabled()) return false;
            ComponentName expected = new ComponentName(context.getPackageName(), ClickerAccessibilityService.class.getName());
            List<AccessibilityServiceInfo> enabled = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (enabled == null) return false;
            for (AccessibilityServiceInfo info : enabled) {
                if (info.getResolveInfo() == null || info.getResolveInfo().serviceInfo == null) continue;
                ComponentName actual = new ComponentName(info.getResolveInfo().serviceInfo.packageName,
                        info.getResolveInfo().serviceInfo.name);
                if (expected.equals(actual)) return true;
            }
        } catch (RuntimeException unavailable) { return false; }
        return false;
    }

    public static boolean isServiceConnected(Context context) { return service(context) != null; }

    /** User must open and enable the named service themselves. No silent authorization. */
    public static Intent accessibilitySettingsIntent(Context context) {
        Intent details = accessibilityPage(context, ACCESSIBILITY_DETAILS);
        // This action is not a public Settings constant. Some versions also protect it with a
        // signature/installer permission: resolve and check it, never request or bypass it.
        return canOpenPage(context, details) ? details : accessibilityPage(context, Settings.ACTION_ACCESSIBILITY_SETTINGS);
    }

    /** Call only from an explicit user action. An unsupported/protected details page falls back. */
    public static boolean openAccessibilitySettings(Activity activity) {
        requireMainThread();
        Intent intent = accessibilitySettingsIntent(activity);
        try {
            activity.startActivity(intent);
            return true;
        } catch (RuntimeException unavailableOrProtected) {
            if (Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(intent.getAction())) return false;
        }
        try {
            activity.startActivity(accessibilityPage(activity, Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    /** The installed service label includes the current host variant, not a hard-coded package. */
    public static String serviceLabel(Context context) {
        try {
            PackageManager manager = context.getPackageManager();
            CharSequence label = manager.getServiceInfo(serviceComponent(context), 0).loadLabel(manager);
            if (label != null && label.length() > 0) return label.toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) { }
        return context.getString(R.string.kongye_clicker_title);
    }

    private static ComponentName serviceComponent(Context context) {
        return new ComponentName(context.getPackageName(), ClickerAccessibilityService.class.getName());
    }

    private static Intent accessibilityPage(Context context, String action) {
        return new Intent(action).putExtra(Intent.EXTRA_COMPONENT_NAME, serviceComponent(context).flattenToString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static boolean canOpenPage(Context context, Intent intent) {
        try {
            ResolveInfo resolved = context.getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            ActivityInfo activity = resolved == null ? null : resolved.activityInfo;
            return activity != null && activity.exported && (activity.permission == null || activity.permission.isEmpty()
                    || context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED);
        } catch (RuntimeException unavailable) { return false; }
    }

    /** Only an explanatory system page; never authorizes restricted settings for the user. */
    public static Intent applicationDetailsIntent(Context context) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + context.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    public static Intent settingsIntent(Context context) {
        return new Intent(context, ClickerSettingsActivity.class);
    }

    /**
     * Returns a positive in-memory token, or 0 when disabled/unauthorized/invalid. An authorized
     * but unconnected launch waits in memory for at most 20 seconds; only the newest survives.
     * Acceptance is not proof of a foreground target and never starts playback.
     */
    public static long beginLaunch(Context context, String packageName, int userId) {
        synchronized (LAUNCHES) {
            if (!isEnabled(context) || !isBackendAuthorized(context)) {
                clearPending(context);
                return 0L;
            }
            long now = SystemClock.uptimeMillis();
            try { new ClickerSession(context.getPackageName(), packageName, userId, now); }
            catch (IllegalArgumentException invalidRoute) { return 0L; }
            long token = NEXT_LAUNCH.incrementAndGet();
            ClickerLaunchRequests.Request request = new ClickerLaunchRequests.Request(token,
                    context.getPackageName(), packageName, userId, now);
            // Hidden is a mark for the previous session, including preferences written by older
            // versions. A NEW accepted explicit launch restores display, not running state.
            new ClickerStore(context).hidden(false);
            LAUNCHES.offer(request);
            ClickerDiagnostics.record(context, "launch=" + token + " backend=" + backend(context).key);
            deliverPending(context);
            if (backend(context) == ClickerBackend.SHIZUKU && service(context) == null) startShizukuRuntime(context, token);
            return token;
        }
    }

    private static void startShizukuRuntime(Context context, long token) {
        Context host = context.getApplicationContext();
        ClickerDiagnostics.record(context, "shizuku start-queued token=" + token);
        LAUNCH_UI.post(() -> {
            synchronized (LAUNCHES) {
                ClickerLaunchRequests.Request pending = LAUNCHES.pending(host.getPackageName(), SystemClock.uptimeMillis());
                if (pending == null || pending.token != token || backend(host) != ClickerBackend.SHIZUKU || !isEnabled(host) || !isBackendAuthorized(host)) {
                    ClickerDiagnostics.record(host, "shizuku start-not-ready pending=" + (pending == null ? 0 : pending.token)
                            + " token=" + token + " backend=" + backend(host).key + " enabled=" + isEnabled(host) + " authorized=" + isBackendAuthorized(host));
                    return;
                }
                ClickerDiagnostics.record(host, "shizuku foreground-start token=" + token);
                try {
                    ComponentName started = host.startForegroundService(new Intent(host, ClickerShizukuService.class));
                    ClickerDiagnostics.record(host, "shizuku foreground-result=" + started + " context=" + host.getClass().getSimpleName());
                }
                catch (RuntimeException refused) {
                    LAUNCHES.cancel(token);
                    refreshPendingExpiry(host);
                    ClickerDiagnostics.record(host, "shizuku foreground-start-refused");
                }
            }
        });
    }

    /** Cancels only that launch. A delayed failure from an older launch cannot cancel a newer one. */
    public static void cancelLaunch(Context context, long token) {
        if (token <= 0) return;
        synchronized (LAUNCHES) {
            LAUNCHES.cancel(token);
            refreshPendingExpiry(context);
            ClickerRuntime service = service(context);
            if (service != null) service.cancelLaunch(token);
        }
    }

    /** Convenience hook when the caller does not need a per-launch cancellation token. */
    public static boolean onAppLaunch(Context context, String packageName, int userId) {
        return beginLaunch(context, packageName, userId) != 0;
    }

    /** Clears the visibility mark, but grants no target and never resurrects a closed session. */
    public static void showControls(Context context) {
        requireMainThread();
        synchronized (LAUNCHES) {
            new ClickerStore(context).hidden(false);
            ClickerRuntime service = service(context);
            if (service != null) service.restoreControls();
        }
    }

    /** End this session and hide. Only a new explicit launch can acquire a target again. */
    public static void hideControls(Context context) {
        requireMainThread();
        synchronized (LAUNCHES) {
            clearPending(context);
            ClickerRuntime service = service(context);
            if (service != null) service.hideControls();
            new ClickerStore(context).hidden(true);
        }
    }

    /** Close/trash stops this session; the next accepted explicit launch clears the hidden mark. */
    public static void closeControls(Context context) {
        requireMainThread();
        synchronized (LAUNCHES) {
            clearPending(context);
            ClickerRuntime service = service(context);
            if (service != null) service.closeSession();
            new ClickerStore(context).hidden(true);
            if (service != null) service.preferencesChanged();
        }
    }

    /** Optional immediate hook for the host's Home/Settings onResume; does not erase saved plans. */
    public static void onHostUiResumed(Context context) {
        requireMainThread();
        ClickerRuntime service = service(context);
        if (service != null) service.hostUiResumed();
    }

    public static boolean areControlsHidden(Context context) { return new ClickerStore(context).hidden(); }

    public static ClickerProfile getCurrentProfile(Context context) { return new ClickerStore(context).current(); }
    public static List<ClickerProfile> getProfiles(Context context) { return new ClickerStore(context).profiles(); }

    /** Parameter/point edits always pause first. They never implicitly restart playback. */
    public static void setCurrentProfile(Context context, ClickerProfile profile) {
        requireMainThread();
        pauseForEdit(context);
        new ClickerStore(context).current(profile);
        refreshProfile(context);
    }

    /** Save as a NEW plan. Names are unique (case-insensitive); at most 32 plans. */
    public static ClickerProfile saveProfile(Context context, String name) {
        requireMainThread();
        pauseForEdit(context);
        ClickerProfile result = new ClickerStore(context).save(name);
        refreshProfile(context);
        return result;
    }

    /** Atomic edit + update-current / save-as-new from the floating settings window. */
    public static ClickerProfile applyAndSaveProfile(Context context, ClickerProfile edited, String name, boolean saveAsNew) {
        requireMainThread();
        pauseForEdit(context);
        ClickerProfile result = new ClickerStore(context).applyAndSave(edited, name, saveAsNew);
        refreshProfile(context);
        return result;
    }

    public static boolean loadProfile(Context context, String id) {
        requireMainThread();
        pauseForEdit(context);
        boolean loaded = new ClickerStore(context).load(id);
        refreshProfile(context);
        return loaded;
    }

    public static boolean renameProfile(Context context, String id, String newName) {
        requireMainThread();
        pauseForEdit(context);
        boolean renamed = new ClickerStore(context).rename(id, newName);
        refreshProfile(context);
        return renamed;
    }

    public static boolean deleteProfile(Context context, String id) {
        requireMainThread();
        pauseForEdit(context);
        boolean deleted = new ClickerStore(context).delete(id);
        refreshProfile(context);
        return deleted;
    }

    public static String statusText(Context context) {
        if (!isEnabled(context)) return context.getString(R.string.kongye_clicker_disabled);
        if (backend(context) == ClickerBackend.SHIZUKU) {
            if (!ClickerShizukuBridge.installed(context)) return context.getString(R.string.kongye_clicker_shizuku_missing);
            if (!ClickerShizukuBridge.running()) return context.getString(R.string.kongye_clicker_shizuku_stopped);
            if (!ClickerShizukuBridge.supported()) return context.getString(R.string.kongye_clicker_shizuku_unsupported);
            if (!ClickerShizukuBridge.granted()) return context.getString(R.string.kongye_clicker_shizuku_permission);
            if (!Settings.canDrawOverlays(context)) return context.getString(R.string.kongye_clicker_overlay_permission);
            ClickerRuntime runtime = service(context);
            return runtime == null ? context.getString(R.string.kongye_clicker_wait_launch) : runtime.statusText();
        }
        if (!isServiceEnabled(context)) return context.getString(R.string.kongye_clicker_permission_needed);
        ClickerRuntime service = service(context);
        return service == null ? context.getString(R.string.kongye_clicker_disconnected) : service.statusText();
    }

    public static String diagnostics(Context context) {
        return "backend=" + backend(context).key + " enabled=" + isEnabled(context)
                + " savedAccessibility=" + isServiceEnabled(context) + " connected=" + isServiceConnected(context)
                + " shizukuRunning=" + ClickerShizukuBridge.running() + " shizukuGranted=" + ClickerShizukuBridge.granted()
                + " overlayGranted=" + Settings.canDrawOverlays(context) + "\n" + statusText(context)
                + "\n" + ClickerDiagnostics.history(context);
    }

    static void attach(ClickerAccessibilityService service) {
        synchronized (LAUNCHES) {
            connected = service;
            if (backend(service) == ClickerBackend.ACCESSIBILITY) deliverPending(service);
        }
    }

    static void detach(ClickerAccessibilityService service) {
        synchronized (LAUNCHES) {
            if (connected == service) connected = null;
            // Do not copy the disconnected service's target/progress into pending. A different,
            // still-fresh explicit launch made while disconnected is allowed to wait here.
            // An actual authorization loss, unlike connection loss, cancels pending authority.
            if (backend(service) == ClickerBackend.ACCESSIBILITY && !isServiceEnabled(service)) clearPending(service);
        }
    }

    static void attach(ClickerShizukuService service) {
        synchronized (LAUNCHES) {
            shizukuConnected = service;
            if (backend(service) == ClickerBackend.SHIZUKU) deliverPending(service);
        }
    }
    static void detach(ClickerShizukuService service) {
        synchronized (LAUNCHES) {
            if (shizukuConnected == service) shizukuConnected = null;
            if (backend(service) == ClickerBackend.SHIZUKU && !isBackendAuthorized(service)) clearPending(service);
        }
    }

    /** Call with LAUNCHES held; the service's acceptance/removal is one handoff operation. */
    private static void deliverPending(Context context) {
        ClickerLaunchRequests.Request request = LAUNCHES.pending(context.getPackageName(), SystemClock.uptimeMillis());
        if (request != null) {
            if (!isEnabled(context) || !isBackendAuthorized(context)) {
                clearPending(context);
                return;
            }
            ClickerRuntime service = service(context);
            if (service != null && service.requestLaunch(request.token, request.packageName, request.userId, request.launchedAt)) {
                LAUNCHES.delivered(request.token);
            }
        }
        refreshPendingExpiry(context);
    }

    private static void clearPending(Context context) {
        LAUNCHES.clear(context.getPackageName());
        refreshPendingExpiry(context);
    }

    private static void refreshPendingExpiry(Context context) {
        if (pendingExpiry != null) LAUNCH_UI.removeCallbacks(pendingExpiry);
        pendingExpiry = null;
        long now = SystemClock.uptimeMillis();
        ClickerLaunchRequests.Request request = LAUNCHES.pending(context.getPackageName(), now);
        if (request == null) return;
        pendingExpiry = new Runnable() {
            @Override public void run() {
                synchronized (LAUNCHES) {
                    LAUNCHES.expire(request.token, SystemClock.uptimeMillis());
                    if (pendingExpiry == this) pendingExpiry = null;
                }
            }
        };
        LAUNCH_UI.postDelayed(pendingExpiry, request.remainingMs(now));
    }

    private static ClickerRuntime service(Context context) {
        ClickerRuntime service = backend(context) == ClickerBackend.SHIZUKU ? shizukuConnected : connected;
        return service != null && service.connected() && service.getPackageName().equals(context.getPackageName()) ? service : null;
    }

    private static void pauseForEdit(Context context) {
        ClickerRuntime service = service(context);
        if (service != null) service.pauseForEdit();
    }

    private static void refreshProfile(Context context) {
        ClickerRuntime service = service(context);
        if (service != null) service.profileChanged();
    }

    private static void requireMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Clicker UI mutations require the main thread");
    }
}
