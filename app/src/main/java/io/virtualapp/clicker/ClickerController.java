package io.virtualapp.clicker;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import io.virtualapp.R;

/**
 * Integration interface. Never starts/binds a service, writes secure settings, or starts clicking.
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
    private static volatile ClickerAccessibilityService connected;

    private ClickerController() { }

    public static boolean isEnabled(Context context) { return new ClickerStore(context).enabled(); }

    public static void setEnabled(Context context, boolean enabled) {
        requireMainThread();
        ClickerAccessibilityService service = service(context);
        if (service != null) service.closeSession();
        new ClickerStore(context).enabled(enabled);
        if (service != null) service.preferencesChanged();
    }

    /** Actual system authorization, distinct from the module preference and live connection. */
    public static boolean isServiceEnabled(Context context) {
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
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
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
     * Returns a positive in-memory token, or 0 when disabled/unconnected/invalid. Acceptance
     * is not proof of a foreground target: the service still needs a fresh verified window.
     */
    public static long beginLaunch(Context context, String packageName, int userId) {
        ClickerAccessibilityService service = service(context);
        if (service == null || !isEnabled(context) || !isServiceEnabled(context)) return 0L;
        long now = SystemClock.uptimeMillis();
        try { new ClickerSession(context.getPackageName(), packageName, userId, now); }
        catch (IllegalArgumentException invalidRoute) { return 0L; }
        long token = NEXT_LAUNCH.incrementAndGet();
        service.requestLaunch(token, packageName, userId, now);
        return token;
    }

    /** Cancels only that launch. A delayed failure from an older launch cannot cancel a newer one. */
    public static void cancelLaunch(Context context, long token) {
        ClickerAccessibilityService service = service(context);
        if (service != null && token > 0) service.cancelLaunch(token);
    }

    /** Convenience hook when the caller does not need a per-launch cancellation token. */
    public static boolean onAppLaunch(Context context, String packageName, int userId) {
        return beginLaunch(context, packageName, userId) != 0;
    }

    /** Restore the visibility preference; display only upon verified target foreground, never here in Settings. */
    public static void showControls(Context context) {
        requireMainThread();
        new ClickerStore(context).hidden(false);
        ClickerAccessibilityService service = service(context);
        if (service != null) service.restoreControls();
    }

    /** Persistently hide and pause. Returning to Settings can restore it without granting a new target. */
    public static void hideControls(Context context) {
        requireMainThread();
        ClickerAccessibilityService service = service(context);
        if (service != null) service.hideControls();
        new ClickerStore(context).hidden(true);
    }

    /** End the target session and persist hidden controls until Settings explicitly restores them. */
    public static void closeControls(Context context) {
        requireMainThread();
        ClickerAccessibilityService service = service(context);
        if (service != null) service.closeSession();
        new ClickerStore(context).hidden(true);
        if (service != null) service.preferencesChanged();
    }

    /** Optional immediate hook for the host's Home/Settings onResume; does not erase saved plans. */
    public static void onHostUiResumed(Context context) {
        requireMainThread();
        ClickerAccessibilityService service = service(context);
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
        if (!isServiceEnabled(context)) return context.getString(R.string.kongye_clicker_permission_needed);
        ClickerAccessibilityService service = service(context);
        return service == null ? context.getString(R.string.kongye_clicker_disconnected) : service.statusText();
    }

    static void attach(ClickerAccessibilityService service) { connected = service; }
    static void detach(ClickerAccessibilityService service) {
        if (connected == service) connected = null;
    }

    private static ClickerAccessibilityService service(Context context) {
        ClickerAccessibilityService service = connected;
        return service != null && service.connected() && service.getPackageName().equals(context.getPackageName())
                ? service : null;
    }

    private static void pauseForEdit(Context context) {
        ClickerAccessibilityService service = service(context);
        if (service != null) service.pauseForEdit();
    }

    private static void refreshProfile(Context context) {
        ClickerAccessibilityService service = service(context);
        if (service != null) service.profileChanged();
    }

    private static void requireMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Clicker UI mutations require the main thread");
    }
}
