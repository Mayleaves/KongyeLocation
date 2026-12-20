package io.virtualapp.dev;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import com.lody.virtual.client.core.InstallStrategy;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.remote.InstallResult;
import com.lody.virtual.remote.InstalledAppInfo;

import java.util.ArrayList;
import java.util.List;

import io.virtualapp.BuildConfig;
import io.virtualapp.home.LoadingActivity;

/**
 * ADB broadcast receiver for controlling VirtualApp via shell commands.
 *
 * Usage:
 *   adb shell am broadcast -a io.va.exposed64.CMD --es cmd <command> [--es pkg <package>] [--es uid <userId>]
 *
 * Commands:
 *   clone   <pkg>  — Clone an app from host into VirtualApp
 *   launch  <pkg>  — Launch an already-cloned app (optional --es uid <userId>)
 *   run     <pkg>  — Clone (if needed) then launch
 *   update  <pkg>  — Re-install/update a cloned app from host
 *   list           — List all cloned packages
 *   kill    <pkg>  — Force-stop a cloned app
 *   killall        — Force-stop all cloned apps
 *   reboot         — Kill all virtual apps (same as killall)
 *   uninstall <pkg>— Remove a cloned app and its data
 *   check   <pkg>  — Check if a package is cloned
 *   clear   <pkg>  — Clear data for a cloned app
 *   gms            — Install Google Mobile Services from host device
 *
 * NOTE: On Android 14+ implicit broadcasts don't work. You MUST use explicit
 * component targeting with -n flag:
 *   adb shell am broadcast -n io.va.exposed64/io.virtualapp.dev.CmdReceiver -a io.va.exposed64.CMD --es cmd <command>
 *
 * Examples:
 *   adb shell am broadcast -n io.va.exposed64/io.virtualapp.dev.CmdReceiver -a io.va.exposed64.CMD --es cmd clone --es pkg com.instagram.android
 *   adb shell am broadcast -n io.va.exposed64/io.virtualapp.dev.CmdReceiver -a io.va.exposed64.CMD --es cmd run --es pkg com.twitter.android
 *   adb shell am broadcast -n io.va.exposed64/io.virtualapp.dev.CmdReceiver -a io.va.exposed64.CMD --es cmd list
 *   adb shell am broadcast -n io.va.exposed64/io.virtualapp.dev.CmdReceiver -a io.va.exposed64.CMD --es cmd kill --es pkg com.facebook.katana
 *   adb shell am broadcast -n io.va.exposed64/io.virtualapp.dev.CmdReceiver -a io.va.exposed64.CMD --es cmd gms
 */
public class CmdReceiver extends BroadcastReceiver {

    private static final String TAG = "VA.CmdReceiver";
    private static final String ACTION = BuildConfig.APPLICATION_ID + ".CMD";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!ACTION.equalsIgnoreCase(action)) return;

        String cmd = intent.getStringExtra("cmd");
        if (TextUtils.isEmpty(cmd)) {
            report(context, "ERROR: No 'cmd' specified. Available: clone|launch|run|update|list|kill|killall|reboot|uninstall|check|clear");
            return;
        }
        cmd = cmd.trim().toLowerCase(java.util.Locale.ROOT);

        String pkg = intent.getStringExtra("pkg");
        if (pkg != null) pkg = pkg.trim();

        int userId = 0;
        String uid = intent.getStringExtra("uid");
        if (!TextUtils.isEmpty(uid)) {
            try { userId = Integer.parseInt(uid); } catch (NumberFormatException ignored) {}
        }

        Log.i(TAG, "CMD=" + cmd + " PKG=" + pkg + " UID=" + userId);

        switch (cmd) {
            case "exit_trace":
                try {
                    report(context, ExitTraceExporter.export(context, intent.getIntExtra("pid", -1)));
                } catch (Exception error) {
                    report(context, "EXIT_TRACE_ERROR: " + error.getClass().getSimpleName());
                }
                break;
            case "task_icon_audit":
                try { report(context, io.virtualapp.ui.TaskAppearance.audit(context)); }
                catch (RuntimeException error) { report(context, "TASK_ICON_AUDIT_FAILED=" + error.getClass().getSimpleName()); }
                break;
            case "location":
                try {
                    double latitude = Double.parseDouble(intent.getStringExtra("lat"));
                    double longitude = Double.parseDouble(intent.getStringExtra("lon"));
                    if (TextUtils.isEmpty(pkg) || !Double.isFinite(latitude) || !Double.isFinite(longitude) || Math.abs(latitude) > 90 || Math.abs(longitude) > 180)
                        throw new IllegalArgumentException("Invalid coordinate or package");
                    com.lody.virtual.remote.vloc.VLocation location = new com.lody.virtual.remote.vloc.VLocation();
                    location.latitude = latitude; location.longitude = longitude;
                    com.lody.virtual.client.ipc.VirtualLocationManager.get().setLocation(userId, pkg, location);
                    com.lody.virtual.client.ipc.VirtualLocationManager.get().setMode(userId, pkg, com.lody.virtual.client.ipc.VirtualLocationManager.MODE_USE_SELF);
                    report(context, "LOCATION_CONFIGURED: " + pkg);
                } catch (RuntimeException e) { report(context, "LOCATION_FAILED: " + e.getMessage()); }
                break;
            case "clone":
                cmdClone(context, pkg);
                break;
            case "launch":
                cmdLaunch(context, pkg, userId);
                break;
            case "run":
                cmdRun(context, pkg, userId);
                break;
            case "update":
                cmdUpdate(context, pkg);
                break;
            case "list":
                cmdList(context);
                break;
            case "kill":
                cmdKill(context, pkg);
                break;
            case "killall":
            case "reboot":
                cmdReboot(context);
                break;
            case "uninstall":
                cmdUninstall(context, pkg);
                break;
            case "check":
                cmdCheck(context, pkg);
                break;
            case "clear":
                cmdClear(context, pkg);
                break;
            case "gms":
                cmdGms(context);
                break;
            case "notify":
                cmdTestNotify(context, pkg, userId);
                break;
            case "probe":
                cmdProbeGuestNotify(context, false);
                break;
            case "probe_notify":
                cmdProbeGuestNotify(context, true);
                break;
            case "probe_badge":
                cmdProbeGuestNotify(context, false, Math.max(0, intent.getIntExtra("count", 0)));
                break;
            case "probe_compat":
                cmdProbeGuestNotify(context, false, null, true);
                break;
            case "probe_permissions":
                cmdProbeGuestNotify(context, false, null, false, "com.kongye.sandboxprobe.PermissionProbeService");
                break;
            case "probe_service":
                cmdProbeGuestNotify(context, false, null, false, "com.kongye.sandboxprobe.ServiceProbeActivity");
                break;
            case "probe_saved_media":
                cmdProbeGuestNotify(context, false, null, false, "com.kongye.sandboxprobe.SavedMediaProbeActivity");
                break;
            case "probe_repeat":
                cmdProbeGuestNotify(context, false, null, false, "com.kongye.sandboxprobe.RepeatPreviewActivity");
                break;
            case "probe_outgoing_zip":
                cmdProbeGuestNotify(context, false, null, false, "com.kongye.sandboxprobe.OutgoingZipProbeActivity");
                break;
            case "probe_presentation":
            case "probe_task_share":
                try {
                    boolean share = "probe_task_share".equals(cmd);
                    Intent test = new Intent().setClassName("com.kongye.sandboxprobe", "com.kongye.sandboxprobe."
                            + (share ? "ShareReceiverActivity" : "PresentationProbeActivity"));
                    test.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (share) test.setAction(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "空叶分享文字自检");
                    int result = com.lody.virtual.client.ipc.VActivityManager.get().startActivity(test, 0);
                    report(context, "PROBE_PRESENTATION_RESULT=" + result);
                } catch (RuntimeException error) { report(context, "PROBE_PRESENTATION_FAILED=" + error.getClass().getSimpleName()); }
                break;
            case "probe_remove_tasks":
                try {
                    int removed = 0;
                    android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
                    for (android.app.ActivityManager.AppTask task : am.getAppTasks()) {
                        Intent base = task.getTaskInfo().baseIntent;
                        if (base != null && base.getType() != null && base.getType().startsWith("com.kongye.sandboxprobe/")) {
                            task.finishAndRemoveTask();
                            removed++;
                        }
                    }
                    report(context, "PROBE_TASKS_REMOVED=" + removed);
                } catch (RuntimeException error) { report(context, "PROBE_CLEANUP_FAILED=" + error.getClass().getSimpleName()); }
                break;
            default:
                report(context, "ERROR: Unknown command '" + cmd + "'");
                break;
        }
    }

    // ── clone ──────────────────────────────────────────────────
    private void cmdClone(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: clone requires --es pkg <package>");
            return;
        }
        if (VirtualCore.get().isAppInstalled(pkg)) {
            report(context, "ALREADY_CLONED: " + pkg);
            return;
        }
        try {
            ApplicationInfo hostInfo = context.getPackageManager().getApplicationInfo(pkg, 0);
            // Use the APK's parent directory when split APKs exist, so PackageParser
            // discovers and parses all splits (base + split_config.*.apk) together.
            String installPath = hostInfo.sourceDir;
            if (hostInfo.splitSourceDirs != null && hostInfo.splitSourceDirs.length > 0) {
                installPath = new java.io.File(hostInfo.sourceDir).getParent();
                Log.i(TAG, "App has " + hostInfo.splitSourceDirs.length + " split APKs, installing from directory: " + installPath);
            }
            InstallResult result = VirtualCore.get().installPackage(
                    installPath,
                    InstallStrategy.COMPARE_VERSION | InstallStrategy.SKIP_DEX_OPT);
            if (result.isSuccess) {
                report(context, "CLONED: " + pkg);
            } else {
                report(context, "CLONE_FAILED: " + pkg + " error=" + result.error);
            }
        } catch (PackageManager.NameNotFoundException e) {
            report(context, "NOT_FOUND: " + pkg + " is not installed on host");
        }
    }

    // ── launch ─────────────────────────────────────────────────
    private void cmdLaunch(Context context, String pkg, int userId) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: launch requires --es pkg <package>");
            return;
        }
        if (!VirtualCore.get().isAppInstalled(pkg)) {
            report(context, "NOT_CLONED: " + pkg);
            return;
        }
        LoadingActivity.launch(context, pkg, userId);
        report(context, "LAUNCHING: " + pkg + " (user=" + userId + ")");
    }

    // ── run (clone if needed + launch) ─────────────────────────
    private void cmdRun(Context context, String pkg, int userId) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: run requires --es pkg <package>");
            return;
        }
        if (!VirtualCore.get().isAppInstalled(pkg)) {
            cmdClone(context, pkg);
            if (!VirtualCore.get().isAppInstalled(pkg)) {
                return; // clone already reported the error
            }
        }
        cmdLaunch(context, pkg, userId);
    }

    // ── update ─────────────────────────────────────────────────
    private void cmdUpdate(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: update requires --es pkg <package>");
            return;
        }
        try {
            ApplicationInfo hostInfo = context.getPackageManager().getApplicationInfo(pkg, 0);
            InstallResult result = VirtualCore.get().installPackage(
                    hostInfo.sourceDir,
                    InstallStrategy.UPDATE_IF_EXIST | InstallStrategy.SKIP_DEX_OPT);
            if (result.isSuccess) {
                installSplitApks(context, pkg);
                report(context, "UPDATED: " + pkg);
            } else {
                report(context, "UPDATE_FAILED: " + pkg + " error=" + result.error);
            }
        } catch (PackageManager.NameNotFoundException e) {
            report(context, "NOT_FOUND: " + pkg + " is not installed on host");
        }
    }

    // ── list ───────────────────────────────────────────────────
    private void cmdList(Context context) {
        List<InstalledAppInfo> apps = VirtualCore.get().getInstalledApps(0);
        if (apps == null || apps.isEmpty()) {
            report(context, "EMPTY: No cloned apps");
            return;
        }
        PackageManager pm = context.getPackageManager();
        List<String> entries = new ArrayList<>();
        for (InstalledAppInfo app : apps) {
            String label = app.packageName;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(app.packageName, 0);
                CharSequence cs = pm.getApplicationLabel(ai);
                if (cs != null) label = cs + " (" + app.packageName + ")";
            } catch (Exception ignored) {}
            entries.add(label);
        }
        report(context, "APPS[" + apps.size() + "]: " + TextUtils.join(", ", entries));
    }

    // ── kill ───────────────────────────────────────────────────
    private void cmdKill(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: kill requires --es pkg <package>");
            return;
        }
        if (!VirtualCore.get().isAppInstalled(pkg)) {
            report(context, "NOT_CLONED: " + pkg);
            return;
        }
        VirtualCore.get().killApp(pkg, 0);
        report(context, "KILLED: " + pkg);
    }

    // ── reboot / killall ───────────────────────────────────────
    private void cmdReboot(Context context) {
        VirtualCore.get().killAllApps();
        report(context, "REBOOTED: All virtual apps killed");
    }

    // ── uninstall ──────────────────────────────────────────────
    private void cmdUninstall(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: uninstall requires --es pkg <package>");
            return;
        }
        if (!VirtualCore.get().isAppInstalled(pkg)) {
            report(context, "NOT_CLONED: " + pkg);
            return;
        }
        boolean ok = VirtualCore.get().uninstallPackage(pkg);
        report(context, ok ? "UNINSTALLED: " + pkg : "UNINSTALL_FAILED: " + pkg);
    }

    // ── check ──────────────────────────────────────────────────
    private void cmdCheck(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: check requires --es pkg <package>");
            return;
        }
        boolean installed = VirtualCore.get().isAppInstalled(pkg);
        report(context, installed ? "INSTALLED: " + pkg : "NOT_INSTALLED: " + pkg);
    }

    // ── clear ──────────────────────────────────────────────────
    private void cmdClear(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: clear requires --es pkg <package>");
            return;
        }
        if (!VirtualCore.get().isAppInstalled(pkg)) {
            report(context, "NOT_CLONED: " + pkg);
            return;
        }
        boolean ok = VirtualCore.get().clearPackage(pkg);
        report(context, ok ? "CLEARED: " + pkg : "CLEAR_FAILED: " + pkg);
    }

    // ── gms ─────────────────────────────────────────────────────
    private void cmdGms(Context context) {
        try {
            com.lody.virtual.GmsSupport.installGApps(0);
            report(context, "GMS_INSTALLING: Google services are being installed from host device");
        } catch (Exception e) {
            report(context, "GMS_ERROR: " + e.getMessage());
        }
    }

    private void cmdTestNotify(Context context, String pkg, int userId) {
        if (TextUtils.isEmpty(pkg)) {
            report(context, "ERROR: notify requires --es pkg <package>");
            return;
        }
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                report(context, "NOTIFY_ERROR: no NotificationManager");
                return;
            }
            String chId = "kongye_guest_msg";
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        chId, "空间应用通知", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setShowBadge(true);
                nm.createNotificationChannel(ch);
            }
            String appLabel = pkg;
            try {
                ApplicationInfo ai = context.getPackageManager().getApplicationInfo(pkg, 0);
                CharSequence cs = context.getPackageManager().getApplicationLabel(ai);
                if (cs != null) appLabel = cs.toString();
            } catch (Throwable ignored) {
            }
            android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(context, chId)
                    : new android.app.Notification.Builder(context);
            Bundle extras = new Bundle();
            extras.putString("kongye.guest.pkg", pkg);
            b.setSmallIcon(io.virtualapp.R.mipmap.ic_launcher)
                    .setSubText(appLabel)
                    .setContentTitle(appLabel + " · 新消息提醒")
                    .setContentText("你收到一条来自空间应用的新通知")
                    .setNumber(1)
                    .setExtras(extras)
                    .setAutoCancel(true);
            String tag = pkg + "@" + userId;
            nm.notify(tag, 2026, b.build());
            Intent badgeBroadcast = new Intent(io.virtualapp.ui.UnreadBadgeHelper.ACTION_BADGE_CHANGED);
            badgeBroadcast.setPackage(context.getPackageName());
            context.sendBroadcast(badgeBroadcast);
            Log.i(TAG, "NOTIFIED: " + tag);
            setResultCode(0);
            setResultData("NOTIFIED: " + tag);
        } catch (Throwable t) {
            report(context, "NOTIFY_FAILED: " + t.getMessage());
        }
    }

    private void cmdProbeGuestNotify(Context context, boolean testNotification) {
        cmdProbeGuestNotify(context, testNotification, null);
    }

    private void cmdProbeGuestNotify(Context context, boolean testNotification, Integer badgeCount) {
        cmdProbeGuestNotify(context, testNotification, badgeCount, false);
    }

    private void cmdProbeGuestNotify(Context context, boolean testNotification, Integer badgeCount,
                                     boolean compatibility) {
        cmdProbeGuestNotify(context, testNotification, badgeCount, compatibility,
                compatibility ? "com.kongye.sandboxprobe.CompatibilityProbeActivity" : null);
    }

    private static final java.util.concurrent.Executor PROBE_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "KongyeProbe"));

    private void cmdProbeGuestNotify(Context context, boolean testNotification, Integer badgeCount,
                                     boolean compatibility, String activityName) {
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        PROBE_WORKER.execute(() -> {
            try {
                String result = launchProbe(app, testNotification, badgeCount, compatibility, activityName);
                Log.i(TAG, result);
                pending.setResultCode(0);
                pending.setResultData(result);
            } catch (Exception error) {
                Log.e(TAG, "Probe launch failed", error);
                pending.setResultData("PROBE_NOTIFY_ERR: " + error.getClass().getSimpleName());
            } finally {
                pending.finish();
            }
        });
    }

    private String launchProbe(Context context, boolean testNotification, Integer badgeCount,
                               boolean compatibility, String activityName) throws java.io.IOException {
        java.io.File apk = java.io.File.createTempFile("self-check-", ".apk", context.getCacheDir());
        try {
            try (java.io.InputStream in = context.getAssets().open("probe.apk")) {
                java.nio.file.Files.copy(in, apk.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            // Reinstalling a running probe kills its service and UI processes during handoff.
            VirtualCore core = VirtualCore.get();
            InstalledAppInfo info = core.getInstalledAppInfo("com.kongye.sandboxprobe", 0);
            java.io.File existing = info == null || info.apkPath == null ? null : new java.io.File(info.apkPath);
            boolean reuse = existing != null && existing.isFile() && existing.length() == apk.length()
                    && core.isAppInstalledAsUser(0, "com.kongye.sandboxprobe")
                    && java.util.Arrays.equals(java.nio.file.Files.readAllBytes(existing.toPath()),
                                               java.nio.file.Files.readAllBytes(apk.toPath()));
            if (!reuse) {
                InstallResult res = core.installPackage(apk.getAbsolutePath(),
                        InstallStrategy.UPDATE_IF_EXIST | InstallStrategy.SKIP_DEX_OPT);
                if (res == null || !res.isSuccess) return "PROBE_INSTALL_FAILED: " + (res != null ? res.error : "null");
            }
            if ("com.kongye.sandboxprobe.PermissionProbeService".equals(activityName)) {
                Intent service = new Intent().setClassName("com.kongye.sandboxprobe", activityName);
                android.content.ComponentName started = com.lody.virtual.client.ipc.VActivityManager.get()
                        .startService(null, service, null, 0);
                return started != null ? "PERMISSION_PROBE_STARTED" : "PERMISSION_PROBE_START_FAILED";
            }
            Intent launch = activityName == null ? core.getLaunchIntent("com.kongye.sandboxprobe", 0)
                    : new Intent().setClassName("com.kongye.sandboxprobe", activityName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (launch != null) {
                launch.putExtra("post_test_notification", testNotification);
                if (badgeCount != null) launch.putExtra("test_badge_count", badgeCount);
                int result = com.lody.virtual.client.ipc.VActivityManager.get().startActivity(launch, 0);
                if (result < 0) return "PROBE_START_FAILED: " + result;
                if (compatibility) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                            () -> sendProbeIsolationChecks(context.getApplicationContext()), 800);
                }
                return "PROBE_GUEST_LAUNCHED";
            }
            return "PROBE_START_FAILED: no launch intent";
        } finally {
            if (!apk.delete()) Log.w(TAG, "Could not clean up temporary self-check APK");
        }
    }

    // ── Helpers ────────────────────────────────────────────────

    private void sendProbeIsolationChecks(Context context) {
        String pkg = "com.kongye.sandboxprobe";
        Intent original = new Intent(pkg + ".PRIVATE_CALLBACK").setPackage(pkg)
                .putExtra("value", "synthetic-only");
        for (int check = 0; check < 4; check++) {
            Intent wrapper = com.lody.virtual.helper.utils.ComponentUtils.redirectBroadcastIntent(original, 0);
            wrapper.setPackage(context.getPackageName());
            if (check == 0) wrapper.putExtra("_VA_|_creator_", "com.kongye.nonexistent.probe");
            if (check == 1) wrapper.putExtra("_VA_|_user_id_", 1);
            if (check == 2) wrapper.putExtra("_VA_|_uid_", Integer.MAX_VALUE);
            if (check == 3) wrapper.putExtra("_VA_|_component_", new android.content.ComponentName(
                    "com.kongye.nonexistent.probe", "com.kongye.nonexistent.probe.Receiver"));
            final int checkId = check;
            context.sendOrderedBroadcast(wrapper, null, new BroadcastReceiver() {
                @Override public void onReceive(Context ignored, Intent intent) {
                    Log.i(TAG, "PROBE_ISOLATION_COMPLETED=" + checkId);
                }
            }, null, 0, null, null);
        }
        Log.i(TAG, "PROBE_ISOLATION_NEGATIVES_SENT=4");
    }

    private void installSplitApks(Context context, String pkg) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(pkg, 0);
            ApplicationInfo ai = pi.applicationInfo;
            if (ai.splitSourceDirs != null) {
                for (String splitPath : ai.splitSourceDirs) {
                    VirtualCore.get().installPackage(splitPath,
                            InstallStrategy.COMPARE_VERSION | InstallStrategy.SKIP_DEX_OPT);
                }
                Log.i(TAG, "Installed " + ai.splitSourceDirs.length + " split APKs for " + pkg);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to install splits for " + pkg, e);
        }
    }

    private void report(Context context, String message) {
        Log.i(TAG, message);
        try {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
        setResultCode(0);
        setResultData(message);
    }
}
