package io.virtualapp.clicker;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.ipc.VActivityManager;
import com.lody.virtual.client.ipc.VPackageManager;
import com.lody.virtual.client.stub.VASettings;
import com.lody.virtual.os.VUserHandle;
import com.lody.virtual.remote.AppTaskInfo;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only identity checks. A host package or a generic stub class is NOT sufficient authority.
 * Virtual tasks additionally need an opaque known stub, matching virtual task metadata, and an
 * OS process whose virtual UID, initial package and activity process match the requested clone.
 * OEMs hiding this metadata are unsupported rather than being given a package-only fallback.
 */
final class ClickerTargetIdentity {
    static final class Binding {
        // Null only for native targets: authority is the actual focused application window,
        // not a fabricated Activity class. The service binds its exact window ID in Session.
        final String activity;
        final int taskId;
        final int pid;

        Binding(String activity, int taskId, int pid) {
            this.activity = activity;
            this.taskId = taskId;
            this.pid = pid;
        }
    }

    private final Context context;
    private final String hostPackage;
    private final String packageName;
    private final int userId;
    private final Map<String, String> activities;
    private final Set<String> opaqueStubs;
    private volatile String failureReason = "unverified";

    String failureReason() { return failureReason; }

    private ClickerTargetIdentity(Context context, String packageName, int userId,
                                  Map<String, String> activities, Set<String> stubs) {
        this.context = context.getApplicationContext();
        this.hostPackage = context.getPackageName();
        this.packageName = packageName;
        this.userId = userId;
        this.activities = Collections.unmodifiableMap(activities);
        this.opaqueStubs = Collections.unmodifiableSet(stubs);
    }

    /** Called on the connection's single bounded metadata worker, not the UI thread. */
    static ClickerTargetIdentity resolve(Context context, String packageName, int userId) {
        if (userId < ClickerController.USER_NATIVE) return null;
        try {
            PackageInfo info;
            if (userId >= 0) {
                if (!VirtualCore.get().isStartup() || !VirtualCore.get().isMainProcess()
                        || VirtualCore.get().getLaunchIntent(packageName, userId) == null) return null;
                info = VPackageManager.get().getPackageInfo(packageName, PackageManager.GET_ACTIVITIES, userId);
            } else {
                if (context.getPackageManager().getLaunchIntentForPackage(packageName) == null) return null;
                info = context.getPackageManager().getPackageInfo(packageName, PackageManager.GET_ACTIVITIES);
            }
            if (info == null || !packageName.equals(info.packageName) || info.activities == null) return null;
            Map<String, String> activities = new HashMap<>();
            for (ActivityInfo activity : info.activities) {
                if (!activity.enabled || !packageName.equals(activity.packageName)) continue;
                String process = activity.processName != null ? activity.processName : packageName;
                activities.put(normalize(packageName, activity.name), process);
                if (activity.targetActivity != null) activities.put(normalize(packageName, activity.targetActivity), process);
            }
            if (activities.isEmpty()) return null;
            Set<String> stubs = new HashSet<>();
            // Dialog stubs are deliberately excluded: they cannot prove an unobstructed target.
            for (int i = 0; i < VASettings.STUB_COUNT; i++) {
                stubs.add(VASettings.getStubActivityName(i));
                stubs.add(VASettings.getStubExcludeFromRecentActivityName(i));
            }
            return new ClickerTargetIdentity(context, packageName, userId, activities, stubs);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return null;
        }
    }

    Binding verify(String windowPackage, String eventPackage, String eventClass) {
        if (eventClass == null || eventClass.isEmpty() || !acceptsPackage(windowPackage)
                || !acceptsPackage(eventPackage)) return null;
        if (userId == ClickerController.USER_NATIVE) {
            return packageName.equals(windowPackage) && packageName.equals(eventPackage)
                    && activities.containsKey(normalize(packageName, eventClass)) ? new Binding(null, -1, -1) : null;
        }
        return verifyVirtual(windowPackage, eventPackage, eventClass);
    }

    /**
     * Fresh foreground observation after an explicit launch, not a replayed accessibility event.
     * The caller must have a unique focused/active TYPE_APPLICATION window, its root package,
     * and no system dialog or foreign active/focused window. Native authority is window-only;
     * virtual authority still requires every OS task/stub/process/user check below.
     */
    Binding verifyForeground(String windowPackage) {
        if (!acceptsPackage(windowPackage)) return null;
        if (userId == ClickerController.USER_NATIVE) {
            return packageName.equals(windowPackage) ? new Binding(null, -1, -1) : null;
        }
        return verifyVirtual(windowPackage, null, null);
    }

    /** Shizuku supplies global focused component metadata; virtual task/process/user checks remain mandatory. */
    Binding verifyFocusedComponent(ComponentName focused, int ownerUid) {
        if (focused == null || userId < 0) { failureReason = "focused-component"; return null; }
        if (ownerUid != Process.myUid()) { failureReason = "window-owner"; return null; }
        if (!acceptsPackage(focused.getPackageName())) { failureReason = "window-package"; return null; }
        // A virtual Activity may retain its real package/class in the window title. Its
        // Linux owner must still be this host, and verifyVirtual proves the opaque OS stub,
        // virtual top/base Activity, process and virtual user before accepting either title.
        return verifyVirtual(focused.getPackageName(), focused.getPackageName(), focused.getClassName(), true);
    }

    private Binding verifyVirtual(String windowPackage, String eventPackage, String eventClass) {
        return verifyVirtual(windowPackage, eventPackage, eventClass, false);
    }

    private Binding verifyVirtual(String windowPackage, String eventPackage, String eventClass, boolean ownedFocusedWindow) {
        if (userId < 0 || !acceptsPackage(windowPackage)) { failureReason = "window-package"; return null; }
        failureReason = "virtual-metadata";
        try {
            if (!VirtualCore.get().isStartup() || !VirtualCore.get().isMainProcess()) return null;
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return null;
            // Android limits this legacy API to the caller's own tasks. That is intentional:
            // guest stubs belong to this host; never request GET_TASKS or inspect other apps.
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> tasks = manager.getRunningTasks(1);
            if (tasks == null || tasks.size() != 1) { failureReason = "host-task-missing"; return null; }
            ActivityManager.RunningTaskInfo top = tasks.get(0);
            ComponentName hostActivity = top.topActivity;
            if (hostActivity == null || !hostPackage.equals(hostActivity.getPackageName())) { failureReason = "host-task-not-foreground"; return null; }
            ActivityInfo stubInfo = context.getPackageManager().getActivityInfo(hostActivity, 0);
            String stub = stubInfo.targetActivity != null ? stubInfo.targetActivity : hostActivity.getClassName();
            stub = normalize(hostPackage, stub);
            if (!opaqueStubs.contains(stub) || stubInfo.processName == null
                    || hostPackage.equals(stubInfo.processName)) { failureReason = "opaque-stub-missing"; return null; }
            int taskId = Build.VERSION.SDK_INT >= 29 ? top.taskId : top.id;
            if (taskId < 0) return null;
            AppTaskInfo virtualTask = VActivityManager.get().getTaskInfo(taskId);
            if (virtualTask == null || virtualTask.taskId != taskId || virtualTask.topActivity == null
                    || virtualTask.baseActivity == null
                    || !packageName.equals(virtualTask.baseActivity.getPackageName())
                    || !packageName.equals(virtualTask.topActivity.getPackageName())) { failureReason = "virtual-task-mismatch"; return null; }
            String virtualActivity = normalize(packageName, virtualTask.topActivity.getClassName());
            String virtualProcess = activities.get(virtualActivity);
            if (virtualProcess == null) return null;
            if (eventClass != null) {
                boolean observedRealActivity = virtualActivity.equals(normalize(packageName, eventClass));
                boolean observedExactStub = (hostPackage.equals(eventPackage)
                        || (ownedFocusedWindow && packageName.equals(eventPackage)))
                        && (eventClass.equals(stub) || eventClass.equals(hostActivity.getClassName()));
                if (!observedRealActivity && !observedExactStub) { failureReason = "focused-activity-mismatch"; return null; }
            }
            // No-event acquisition omits only the event witness. It does not substitute a
            // package/stub guess for the real OS task, virtual top activity or process checks.
            List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
            if (processes == null) return null;
            int pid = -1;
            for (ActivityManager.RunningAppProcessInfo process : processes) {
                if (process.uid == Process.myUid() && stubInfo.processName.equals(process.processName)) {
                    if (pid != -1) return null;
                    pid = process.pid;
                }
            }
            if (pid <= 0) { failureReason = "virtual-process-missing"; return null; }
            VActivityManager virtual = VActivityManager.get();
            int virtualUid = virtual.getUidByPid(pid);
            if (virtualUid <= 0 || VUserHandle.getUserId(virtualUid) != userId
                    || !packageName.equals(virtual.getInitialPackage(pid))
                    || !virtualProcess.equals(virtual.getAppProcessName(pid))) { failureReason = "virtual-user-or-process-mismatch"; return null; }
            List<String> packages = virtual.getProcessPkgList(pid);
            if (packages == null || packages.isEmpty()) return null;
            for (String pkg : packages) if (!packageName.equals(pkg)) return null;
            failureReason = "verified";
            return new Binding(virtualActivity, taskId, pid);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            failureReason = "metadata-unavailable";
            return null;
        }
    }

    private boolean acceptsPackage(String observed) {
        return packageName.equals(observed) || (userId >= 0 && hostPackage.equals(observed));
    }

    /** True only for a same-target TYPE_WINDOW_STATE_CHANGED class that is not a known Activity/stub. */
    boolean isNonActivityEvent(String observedPackage, String eventClass) {
        if (eventClass == null || eventClass.isEmpty() || !acceptsPackage(observedPackage)) return false;
        if (activities.containsKey(normalize(packageName, eventClass))) return false;
        if (opaqueStubs.contains(normalize(hostPackage, eventClass))
                || opaqueStubs.contains(normalize(packageName, eventClass))) return false;
        return true;
    }

    private static String normalize(String packageName, String className) {
        if (className == null) return "";
        if (className.startsWith(".")) return packageName + className;
        return className.indexOf('.') < 0 ? packageName + "." + className : className;
    }
}
