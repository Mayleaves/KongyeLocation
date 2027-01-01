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
        String normalized = normalize(packageName, eventClass);
        if (userId == ClickerController.USER_NATIVE) {
            return packageName.equals(windowPackage) && packageName.equals(eventPackage)
                    && activities.containsKey(normalized) ? new Binding(normalized, -1, -1) : null;
        }
        try {
            if (!VirtualCore.get().isStartup() || !VirtualCore.get().isMainProcess()) return null;
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return null;
            // Android limits this legacy API to the caller's own tasks. That is intentional:
            // guest stubs belong to this host; never request GET_TASKS or inspect other apps.
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> tasks = manager.getRunningTasks(1);
            if (tasks == null || tasks.size() != 1) return null;
            ActivityManager.RunningTaskInfo top = tasks.get(0);
            ComponentName hostActivity = top.topActivity;
            if (hostActivity == null || !hostPackage.equals(hostActivity.getPackageName())) return null;
            ActivityInfo stubInfo = context.getPackageManager().getActivityInfo(hostActivity, 0);
            String stub = stubInfo.targetActivity != null ? stubInfo.targetActivity : hostActivity.getClassName();
            stub = normalize(hostPackage, stub);
            if (!opaqueStubs.contains(stub) || stubInfo.processName == null
                    || hostPackage.equals(stubInfo.processName)) return null;
            int taskId = Build.VERSION.SDK_INT >= 29 ? top.taskId : top.id;
            AppTaskInfo virtualTask = VActivityManager.get().getTaskInfo(taskId);
            if (virtualTask == null || virtualTask.taskId != taskId || virtualTask.topActivity == null
                    || virtualTask.baseActivity == null
                    || !packageName.equals(virtualTask.baseActivity.getPackageName())
                    || !packageName.equals(virtualTask.topActivity.getPackageName())) return null;
            String virtualActivity = normalize(packageName, virtualTask.topActivity.getClassName());
            String virtualProcess = activities.get(virtualActivity);
            if (virtualProcess == null) return null;
            boolean observedRealActivity = virtualActivity.equals(normalized);
            boolean observedExactStub = hostPackage.equals(eventPackage)
                    && (eventClass.equals(stub) || eventClass.equals(hostActivity.getClassName()));
            if (!observedRealActivity && !observedExactStub) return null;
            List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
            if (processes == null) return null;
            int pid = -1;
            for (ActivityManager.RunningAppProcessInfo process : processes) {
                if (process.uid == Process.myUid() && stubInfo.processName.equals(process.processName)) {
                    if (pid != -1) return null;
                    pid = process.pid;
                }
            }
            if (pid <= 0) return null;
            VActivityManager virtual = VActivityManager.get();
            int virtualUid = virtual.getUidByPid(pid);
            if (virtualUid <= 0 || VUserHandle.getUserId(virtualUid) != userId
                    || !packageName.equals(virtual.getInitialPackage(pid))
                    || !virtualProcess.equals(virtual.getAppProcessName(pid))) return null;
            List<String> packages = virtual.getProcessPkgList(pid);
            if (packages == null || packages.isEmpty()) return null;
            for (String pkg : packages) if (!packageName.equals(pkg)) return null;
            return new Binding(virtualActivity, taskId, pid);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return null;
        }
    }

    private boolean acceptsPackage(String observed) {
        return packageName.equals(observed) || (userId >= 0 && hostPackage.equals(observed));
    }

    private static String normalize(String packageName, String className) {
        if (className == null) return "";
        if (className.startsWith(".")) return packageName + className;
        return className.indexOf('.') < 0 ? packageName + "." + className : className;
    }
}
