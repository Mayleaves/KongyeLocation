package io.virtualapp.home;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.provider.Settings;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.remote.InstalledAppInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.virtualapp.BuildConfig;

/** Pinned shortcuts only: adding many clones must not consume the dynamic-shortcut quota. */
public final class DesktopShortcuts {
    public static final String EXTRA_PACKAGE = "shortcut_package";
    public static final String EXTRA_USER = "shortcut_user";
    public static final String PINNED_ACTION = BuildConfig.APPLICATION_ID + ".shortcut.PINNED";
    public static final String CONFIRMATION_ACTION = BuildConfig.APPLICATION_ID + ".shortcut.CONFIRMED";
    private static final String REMOVED_MESSAGE = "这个分身已被移除，请在空叶定位中重新添加";
    private static final String PREFS = "kongye_shortcut_confirmations";

    public static Intent permissionSettings(Context host) {
        // OEM shortcut grants have no portable runtime-permission request. Open this host's settings.
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", host.getPackageName(), null));
    }

    public static boolean wasPinConfirmed(Context host, String packageName, int userId) {
        return host.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(CloneNameStore.shortcutId(packageName, userId), false);
    }

    static boolean recordPinConfirmation(Context host, Intent callback) {
        if (callback == null || !PINNED_ACTION.equals(callback.getAction())) return false;
        Uri data = callback.getData();
        if (data == null || !"kongye-shortcut".equals(data.getScheme()) || !"launch".equals(data.getAuthority())
                || data.getPathSegments().size() != 2) return false;
        try {
            int userId = Integer.parseInt(data.getPathSegments().get(0));
            String packageName = data.getPathSegments().get(1);
            host.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(CloneNameStore.shortcutId(packageName, userId), true).apply();
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public enum PinResult { REQUESTED, UPDATED, UNSUPPORTED, UPDATE_FAILED, MISSING_APP }

    private DesktopShortcuts() { }

    public static Intent launchIntent(Context host, String packageName, int userId) {
        CloneNameStore.key(packageName, userId);
        return new Intent(host, ShortcutLaunchActivity.class)
                .setAction(Intent.ACTION_VIEW)
                .setData(new Uri.Builder().scheme("kongye-shortcut").authority("launch")
                        .appendPath(Integer.toString(userId)).appendPath(packageName).build())
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_USER, userId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Call on a worker while the host activity is foreground; true is not user confirmation. */
    public static PinResult requestPin(Context host, String packageName, int userId) {
        ShortcutManager manager = host.getSystemService(ShortcutManager.class);
        if (manager == null || !manager.isRequestPinShortcutSupported()) return PinResult.UNSUPPORTED;
        InstalledAppInfo installed = VirtualCore.get().getInstalledAppInfo(packageName, 0);
        if (installed == null || !VirtualCore.get().isAppInstalledAsUser(userId, packageName)) {
            return PinResult.MISSING_APP;
        }
        ApplicationInfo app = installed.getApplicationInfo(userId);
        String originalName = app.loadLabel(host.getPackageManager()).toString();
        String name = AppNames.displayName(host, packageName, userId, originalName);
        String id = CloneNameStore.shortcutId(packageName, userId);
        Intent launch = launchIntent(host, packageName, userId);
        ShortcutInfo shortcut = new ShortcutInfo.Builder(host, id)
                .setShortLabel(name)
                .setLongLabel(name)
                .setIcon(Icon.createWithBitmap(CloneShortcutIcon.render(
                        AppIcons.load(host, packageName, userId, app.loadIcon(host.getPackageManager())))))
                .setIntent(launch)
                .build();
        for (ShortcutInfo pinned : manager.getPinnedShortcuts()) {
            if (id.equals(pinned.getId())) {
                if (!pinned.isEnabled()) manager.enableShortcuts(Collections.singletonList(id));
                return manager.updateShortcuts(Collections.singletonList(shortcut))
                        ? PinResult.UPDATED : PinResult.UPDATE_FAILED;
            }
        }
        host.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(id).apply();
        Intent confirmed = new Intent(host, ShortcutPinReceiver.class)
                .setAction(PINNED_ACTION).setData(launch.getData());
        PendingIntent callback = PendingIntent.getBroadcast(host, 0, confirmed,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        return manager.requestPinShortcut(shortcut, callback.getIntentSender())
                ? PinResult.REQUESTED : PinResult.UNSUPPORTED;
    }

    /** Returns false only if the launcher rate-limits an existing shortcut's update. */
    public static boolean updateName(Context host, String packageName, int userId, String originalName) {
        ShortcutManager manager = host.getSystemService(ShortcutManager.class);
        if (manager == null) return true;
        String id = CloneNameStore.shortcutId(packageName, userId);
        for (ShortcutInfo pinned : manager.getPinnedShortcuts()) {
            if (!id.equals(pinned.getId())) continue;
            String name = AppNames.displayName(host, packageName, userId, originalName);
            InstalledAppInfo installed = VirtualCore.get().getInstalledAppInfo(packageName, 0);
            if (installed == null || !VirtualCore.get().isAppInstalledAsUser(userId, packageName)) return true;
            ApplicationInfo app = installed.getApplicationInfo(userId);
            ShortcutInfo updated = new ShortcutInfo.Builder(host, id)
                    .setShortLabel(name).setLongLabel(name)
                    .setIcon(Icon.createWithBitmap(CloneShortcutIcon.render(
                            AppIcons.load(host, packageName, userId, app.loadIcon(host.getPackageManager())))))
                    .setIntent(launchIntent(host, packageName, userId)).build();
            return manager.updateShortcuts(Collections.singletonList(updated));
        }
        return true;
    }

    public static void disable(Context host, String packageName, int userId) {
        host.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(CloneNameStore.shortcutId(packageName, userId)).apply();
        ShortcutManager manager = host.getSystemService(ShortcutManager.class);
        if (manager != null) manager.disableShortcuts(
                Collections.singletonList(CloneNameStore.shortcutId(packageName, userId)), REMOVED_MESSAGE);
    }

    /** Used after restoring names; an archive never creates launcher icons without consent. */
    public static boolean refreshPinnedNames(Context host) {
        ShortcutManager manager = host.getSystemService(ShortcutManager.class);
        if (manager == null) return true;
        CloneNameStore.Snapshot names = AppNames.appearance(host);
        List<ShortcutInfo> updates = new ArrayList<>();
        for (ShortcutInfo pinned : manager.getPinnedShortcuts()) {
            Intent launch = pinned.getIntent();
            if (launch == null || launch.getComponent() == null
                    || !ShortcutLaunchActivity.class.getName().equals(launch.getComponent().getClassName())) continue;
            String pkg = launch.getStringExtra(EXTRA_PACKAGE);
            int userId = launch.getIntExtra(EXTRA_USER, -1);
            if (pkg == null || userId < 0 || !pinned.getId().equals(CloneNameStore.shortcutId(pkg, userId))) continue;
            InstalledAppInfo installed = VirtualCore.get().getInstalledAppInfo(pkg, 0);
            if (installed == null || !VirtualCore.get().isAppInstalledAsUser(userId, pkg)) {
                disable(host, pkg, userId);
                continue;
            }
            String originalName = installed.getApplicationInfo(userId).loadLabel(host.getPackageManager()).toString();
            String name = names.displayName(pkg, userId, originalName);
            updates.add(new ShortcutInfo.Builder(host, pinned.getId())
                    .setShortLabel(name).setLongLabel(name)
                    .setIcon(Icon.createWithBitmap(CloneShortcutIcon.render(AppIcons.load(host, pkg, userId,
                            installed.getApplicationInfo(userId).loadIcon(host.getPackageManager()))))).build());
        }
        return updates.isEmpty() || manager.updateShortcuts(updates);
    }

}
