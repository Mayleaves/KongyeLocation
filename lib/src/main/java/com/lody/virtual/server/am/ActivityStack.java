package com.lody.virtual.server.am;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.SparseArray;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.env.VirtualRuntime;
import com.lody.virtual.client.stub.VASettings;
import com.lody.virtual.helper.utils.ArrayUtils;
import com.lody.virtual.helper.utils.ClassUtils;
import com.lody.virtual.helper.utils.ComponentUtils;
import com.lody.virtual.remote.AppTaskInfo;
import com.lody.virtual.remote.StubActivityRecord;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;

import mirror.android.app.ActivityManagerNative;
import mirror.android.app.ActivityThread;
import mirror.android.app.IActivityManager;
import mirror.android.app.IApplicationThread;
import mirror.com.android.internal.R_Hide;

import static android.content.pm.ActivityInfo.LAUNCH_SINGLE_INSTANCE;
import static android.content.pm.ActivityInfo.LAUNCH_SINGLE_TASK;
import static android.content.pm.ActivityInfo.LAUNCH_SINGLE_TOP;

/**
 * @author Lody
 */

/* package */ class ActivityStack {

    private static final String WECOM = "com.tencent.wework";
    private static final ComponentName MEETING = new ComponentName(WECOM,
            "com.tencent.wemeet.sdk.meeting.inmeeting.InMeetingActivity");
    private static final ComponentName MEETING_RELAY = new ComponentName(WECOM,
            "com.tencent.mm.api.ActivityTransitionUtil");
    private static final ComponentName WECOM_PERMISSION = new ComponentName(WECOM,
            "com.tencent.wework.permissionutil.PermissionActivity");

    private final ActivityManager mAM;
    private final VActivityManagerService mService;

    /**
     * [Key] = TaskId [Value] = TaskRecord
     */
    private final SparseArray<TaskRecord> mHistory = new SparseArray<>();


    ActivityStack(VActivityManagerService mService) {
        this.mService = mService;
        mAM = (ActivityManager) VirtualCore.get().getContext().getSystemService(Context.ACTIVITY_SERVICE);
    }

    private static void removeFlags(Intent intent, int flags) {
        intent.setFlags(intent.getFlags() & ~flags);
    }

    private static boolean containFlags(Intent intent, int flags) {
        return (intent.getFlags() & flags) != 0;
    }

    private static ActivityRecord topActivityInTask(TaskRecord task) {
        synchronized (task.activities) {
            for (int size = task.activities.size() - 1; size >= 0; size--) {
                ActivityRecord r = task.activities.get(size);
                if (!r.marked) {
                    return r;
                }
            }
            return null;
        }
    }


    private boolean deliverNewIntentLocked(ActivityRecord sourceRecord, ActivityRecord targetRecord, Intent intent) {
        if (targetRecord == null) {
            return false;
        }
        String creator = sourceRecord != null ? sourceRecord.component.getPackageName() : "android";
        try {
            targetRecord.process.client.scheduleNewIntent(creator, targetRecord.token, intent);
            return true;
        } catch (RemoteException | NullPointerException unavailable) {
            return false;
        }
    }

    private TaskRecord findTaskByAffinityLocked(int userId, String affinity) {
        synchronized (mHistory) {
            for (int i = 0; i < this.mHistory.size(); i++) {
                TaskRecord r = this.mHistory.valueAt(i);
                if (userId == r.userId && affinity.equals(r.affinity) && !r.isFinishing()) {
                    return r;
                }
            }
            return null;
        }
    }

    private TaskRecord findTaskByIntentLocked(int userId, Intent intent) {
        synchronized (mHistory) {
            for (int i = 0; i < this.mHistory.size(); i++) {
                TaskRecord r = this.mHistory.valueAt(i);
                if (userId == r.userId && r.taskRoot != null && intent.getComponent().equals(r.taskRoot.getComponent())
                        && !r.isFinishing()) {
                    return r;
                }
            }
            return null;
        }
    }

    private static boolean isLauncherIntent(Intent intent) {
        return Intent.ACTION_MAIN.equals(intent.getAction())
                && (intent.hasCategory(Intent.CATEGORY_LAUNCHER) || intent.hasCategory(Intent.CATEGORY_INFO));
    }

    private TaskRecord findLauncherTaskLocked(int userId, String packageName) {
        synchronized (mHistory) {
            TaskRecord result = null;
            for (int i = 0; i < mHistory.size(); i++) {
                TaskRecord task = mHistory.valueAt(i);
                Intent root = task.taskRoot;
                if (task.userId == userId && root != null && isLauncherIntent(root)
                        && root.getComponent() != null && packageName.equals(root.getComponent().getPackageName())
                        && !task.isFinishing() && (result == null || task.taskId > result.taskId)) result = task;
            }
            return result;
        }
    }

    private ActivityRecord findActivityByToken(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord target = null;
            if (token != null) {
                for (int i = 0; i < this.mHistory.size(); i++) {
                    TaskRecord task = this.mHistory.valueAt(i);
                    if (task.userId != userId) {
                        continue;
                    }
                    synchronized (task.activities) {
                        for (ActivityRecord r : task.activities) {
                            if (r.token == token) {
                                target = r;
                            }
                        }
                    }
                }
            }
            return target;
        }
    }

    // The WeCom relay is in the main process but is started on top of the meeting.
    // A permission launch from its application context has no activity token. Falling
    // back to the permission activity's default affinity would foreground the chat task.
    static boolean canAttachMeetingPermission(int flags) {
        int separate = Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NEW_TASK;
        int incompatible = Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_CLEAR_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT;
        return (flags & separate) != separate && (flags & incompatible) == 0;
    }

    private ActivityRecord findMeetingRelay(int userId, int callingPid) {
        ActivityRecord match = null;
        synchronized (mHistory) {
            for (int i = 0; i < mHistory.size(); i++) {
                TaskRecord task = mHistory.valueAt(i);
                if (task.userId != userId) continue;
                synchronized (task.activities) {
                    ActivityRecord relay = topActivityInTask(task);
                    if (relay == null || relay.process.pid != callingPid
                            || !MEETING_RELAY.equals(relay.component)
                            || (relay.caller != null && !MEETING.equals(relay.caller))) {
                        continue;
                    }
                    for (int j = task.activities.size() - 1; j >= 0; j--) {
                        ActivityRecord below = task.activities.get(j);
                        if (below == relay || below.marked) continue;
                        if (MEETING.equals(below.component) && (WECOM + ":wemeet").equals(below.process.processName)) {
                            if (match != null) return null; // No unique caller.
                            match = relay;
                        }
                        break;
                    }
                }
            }
        }
        return match;
    }

    private boolean markTaskByClearTarget(TaskRecord task, ClearTarget clearTarget, ComponentName component) {
        boolean marked = false;
        synchronized (task.activities) {
            switch (clearTarget) {
                case TASK: {
                    for (ActivityRecord r : task.activities) {
                        r.marked = true;
                        marked = true;
                    }
                }
                break;
                case SPEC_ACTIVITY: {
                    for (ActivityRecord r : task.activities) {
                        if (r.component.equals(component)) {
                            r.marked = true;
                            marked = true;
                        }
                    }
                }
                break;
                case TOP: {
                    int N = task.activities.size();
                    while (N-- > 0) {
                        ActivityRecord r = task.activities.get(N);
                        if (r.component.equals(component)) {
                            marked = true;
                            break;
                        }
                    }
                    if (marked) {
                        while (N++ < task.activities.size() - 1) {
                            task.activities.get(N).marked = true;
                        }
                    }
                }
                break;
            }
        }
        return marked;
    }

    /**
     * App started in VA may be removed in OverView screen, then AMS.removeTask
     * will be invoked, all data struct about the task in AMS are released,
     * while the client's process is still alive. So remove related data in VA
     * as well. A new TaskRecord will be recreated in `onActivityCreated`
     */
    private void optimizeTasksLocked() {
        // Do not hold mHistory across a system call, or prune tasks created during it.
        TaskRecord[] snapshot;
        synchronized (mHistory) {
            if (mHistory.size() == 0) return;
            snapshot = new TaskRecord[mHistory.size()];
            for (int i = 0; i < snapshot.length; i++) snapshot[i] = mHistory.valueAt(i);
        }
        List<ActivityManager.RecentTaskInfo> recent;
        try {
            recent = mAM.getRecentTasks(Integer.MAX_VALUE,
                    ActivityManager.RECENT_WITH_EXCLUDED | ActivityManager.RECENT_IGNORE_UNAVAILABLE);
        } catch (RuntimeException unavailable) {
            return;
        }
        if (recent == null || recent.isEmpty()) return;
        HashSet<Integer> live = new HashSet<>();
        for (ActivityManager.RecentTaskInfo info : recent) live.add(info.id);
        synchronized (mHistory) {
            for (TaskRecord task : snapshot) {
                if (!live.contains(task.taskId) && mHistory.get(task.taskId) == task) mHistory.remove(task.taskId);
            }
        }
    }


    int startActivitiesLocked(int userId, Intent[] intents, ActivityInfo[] infos, String[] resolvedTypes, IBinder token, Bundle options) {
        optimizeTasksLocked();
        ReuseTarget reuseTarget = ReuseTarget.CURRENT;
        Intent intent = intents[0];
        ActivityInfo info = infos[0];
        ActivityRecord resultTo = findActivityByToken(userId, token);
        if (resultTo != null && resultTo.launchMode == LAUNCH_SINGLE_INSTANCE) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (containFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TOP)) {
            removeFlags(intent, Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        }
        if (containFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TASK) && !containFlags(intent, Intent.FLAG_ACTIVITY_NEW_TASK)) {
            removeFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TASK);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            switch (info.documentLaunchMode) {
                case ActivityInfo.DOCUMENT_LAUNCH_INTO_EXISTING:
                    reuseTarget = ReuseTarget.DOCUMENT;
                    break;
                case ActivityInfo.DOCUMENT_LAUNCH_ALWAYS:
                    reuseTarget = ReuseTarget.MULTIPLE;
                    break;
            }
        }
        if (containFlags(intent, Intent.FLAG_ACTIVITY_NEW_TASK)) {
            reuseTarget = containFlags(intent, Intent.FLAG_ACTIVITY_MULTIPLE_TASK) ? ReuseTarget.MULTIPLE : ReuseTarget.AFFINITY;
        } else if (info.launchMode == LAUNCH_SINGLE_TASK) {
            reuseTarget = containFlags(intent, Intent.FLAG_ACTIVITY_MULTIPLE_TASK) ? ReuseTarget.MULTIPLE : ReuseTarget.AFFINITY;
        }
        if (resultTo == null && reuseTarget == ReuseTarget.CURRENT) {
            reuseTarget = ReuseTarget.AFFINITY;
        }
        String affinity = ComponentUtils.getTaskAffinity(info);
        TaskRecord reuseTask = null;
        if (reuseTarget == ReuseTarget.AFFINITY) {
            reuseTask = findTaskByAffinityLocked(userId, affinity);
        } else if (reuseTarget == ReuseTarget.CURRENT) {
            reuseTask = resultTo.task;
        } else if (reuseTarget == ReuseTarget.DOCUMENT) {
            reuseTask = findTaskByIntentLocked(userId, intent);
        }
        Intent[] destIntents = startActivitiesProcess(userId, intents, infos, resultTo);
        if (reuseTask == null) {
            realStartActivitiesLocked(null, destIntents, resolvedTypes, options);
        } else {
            ActivityRecord top = topActivityInTask(reuseTask);
            if (top != null) {
                realStartActivitiesLocked(top.token, destIntents, resolvedTypes, options);
            }
        }
        return 0;
    }

    private Intent[] startActivitiesProcess(int userId, Intent[] intents, ActivityInfo[] infos, ActivityRecord resultTo) {
        Intent[] destIntents = new Intent[intents.length];
        for (int i = 0; i < intents.length; i++) {
            destIntents[i] = startActivityProcess(userId, resultTo, intents[i], infos[i]);
        }
        return destIntents;
    }


    int startActivityLocked(int userId, Intent intent, ActivityInfo info, IBinder resultTo, Bundle options,
                            String resultWho, int requestCode) {
        optimizeTasksLocked();

        Intent destIntent;
        ActivityRecord sourceRecord = findActivityByToken(userId, resultTo);
        if ((sourceRecord == null || (requestCode < 0 && WECOM.equals(sourceRecord.component.getPackageName())
                && sourceRecord.process.pid == Binder.getCallingPid()))
                && WECOM_PERMISSION.getClassName().equals(info.name)
                && WECOM.equals(info.packageName) && info.launchMode == ActivityInfo.LAUNCH_MULTIPLE
                && info.documentLaunchMode == ActivityInfo.DOCUMENT_LAUNCH_NONE
                && (intent.getComponent() == null || WECOM_PERMISSION.equals(intent.getComponent()))
                // 0x08800000 from WeCom includes MULTIPLE_TASK without NEW_TASK.
                // It does not request a separate task in that combination.
                && canAttachMeetingPermission(intent.getFlags())) {
            ActivityRecord relay = findMeetingRelay(userId, Binder.getCallingPid());
            if (relay != null) sourceRecord = relay;
            android.util.Log.i("KongyeTaskRoute", "Permission relay task="
                    + (relay == null ? -1 : relay.task.taskId));
        }
        TaskRecord sourceTask = sourceRecord != null ? sourceRecord.task : null;

        ReuseTarget reuseTarget = ReuseTarget.CURRENT;
        ClearTarget clearTarget = ClearTarget.NOTHING;
        boolean clearTop = containFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TOP);
        boolean clearTask = containFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TASK);

        if (intent.getComponent() == null) {
            intent.setComponent(new ComponentName(info.packageName, info.name));
        }
        if (sourceRecord != null && sourceRecord.launchMode == LAUNCH_SINGLE_INSTANCE) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (clearTop) {
            removeFlags(intent, Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            clearTarget = ClearTarget.TOP;
        }
        if (clearTask) {
            if (containFlags(intent, Intent.FLAG_ACTIVITY_NEW_TASK)) {
                clearTarget = ClearTarget.TASK;
            } else {
                removeFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TASK);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            switch (info.documentLaunchMode) {
                case ActivityInfo.DOCUMENT_LAUNCH_INTO_EXISTING:
                    clearTarget = ClearTarget.TASK;
                    reuseTarget = ReuseTarget.DOCUMENT;
                    break;
                case ActivityInfo.DOCUMENT_LAUNCH_ALWAYS:
                    reuseTarget = ReuseTarget.MULTIPLE;
                    break;
            }
        }
        boolean singleTop = false;

        switch (info.launchMode) {
            case LAUNCH_SINGLE_TOP: {
                singleTop = true;
                if (containFlags(intent, Intent.FLAG_ACTIVITY_NEW_TASK)) {
                    reuseTarget = containFlags(intent, Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                            ? ReuseTarget.MULTIPLE
                            : ReuseTarget.AFFINITY;
                }
            }
            break;
            case LAUNCH_SINGLE_TASK: {
                clearTop = false;
                clearTarget = ClearTarget.TOP;
                reuseTarget = containFlags(intent, Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                        ? ReuseTarget.MULTIPLE
                        : ReuseTarget.AFFINITY;
            }
            break;
            case LAUNCH_SINGLE_INSTANCE: {
                clearTop = false;
                clearTarget = ClearTarget.TOP;
                reuseTarget = ReuseTarget.AFFINITY;
            }
            break;
            default: {
                if (containFlags(intent, Intent.FLAG_ACTIVITY_SINGLE_TOP)) {
                    singleTop = true;
                }
            }
            break;
        }
        if (clearTarget == ClearTarget.NOTHING) {
            if (containFlags(intent, Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) {
                clearTarget = ClearTarget.SPEC_ACTIVITY;
            }
        }
        if (sourceTask == null && reuseTarget == ReuseTarget.CURRENT) {
            reuseTarget = ReuseTarget.AFFINITY;
        }

        String affinity = ComponentUtils.getTaskAffinity(info);
        TaskRecord reuseTask = null;
        switch (reuseTarget) {
            case AFFINITY:
                reuseTask = findTaskByAffinityLocked(userId, affinity);
                break;
            case DOCUMENT:
                reuseTask = findTaskByIntentLocked(userId, intent);
                break;
            case CURRENT:
                reuseTask = sourceTask;
                break;
            default:
                break;
        }

        // External sharing belongs to the existing app space, even if its relay declares
        // another affinity. Do not merge documents, explicit multiple tasks or single instances.
        boolean launcher = sourceTask == null && isLauncherIntent(intent);
        boolean incomingShare = sourceTask == null && (Intent.ACTION_SEND.equals(intent.getAction())
                || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction()));
        boolean mainTaskReused = false;
        if ((launcher || incomingShare) && info.launchMode != LAUNCH_SINGLE_INSTANCE
                && !containFlags(intent, Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                && !containFlags(intent, Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                && info.documentLaunchMode == ActivityInfo.DOCUMENT_LAUNCH_NONE) {
            TaskRecord mainTask = findLauncherTaskLocked(userId, info.packageName);
            if (mainTask != null && (incomingShare || intent.getComponent().equals(mainTask.taskRoot.getComponent()))) {
                reuseTask = mainTask;
                mainTaskReused = launcher;
                android.util.Log.i("KongyeTaskRoute", "Reused task=" + mainTask.taskId + " pkg=" + info.packageName
                        + " user=" + userId + " share=" + incomingShare);
            }
        }

        boolean taskMarked = false;
        if (reuseTask == null || reuseTask.isFinishing()) {
            return startActivityInNewTaskLocked(userId, intent, info, options);
        } else {
            boolean delivered = false;
            if (reuseTask != sourceTask) {
                mAM.moveTaskToFront(reuseTask.taskId, 0);
            }
            // Only the launcher can restore a task without dispatching a new request.
            // Two previews or shares can differ solely in their extras / ClipData.
            if (launcher && intent.getData() == null && intent.getClipData() == null
                    && !containFlags(intent, Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    && (mainTaskReused || ComponentUtils.isSameIntent(intent, reuseTask.taskRoot))) {
                Bundle extras = intent.getExtras();
                // Restore without clearing the foreground chat when the root uses singleTask.
                if (extras == null || extras.isEmpty() || (extras.size() == 1 && extras.containsKey("_VA_|_sender_"))) {
                    com.lody.virtual.server.interfaces.IUiCallback callback = VirtualCore.getUiCallback(intent);
                    if (callback != null) {
                        VirtualRuntime.getUIHandler().post(() -> {
                            try { callback.onAppOpened(info.packageName, userId); }
                            catch (RemoteException ignored) { }
                        });
                    }
                    return 0;
                }
            }

            if (clearTarget.deliverIntent || singleTop) {
                taskMarked = markTaskByClearTarget(reuseTask, clearTarget, intent.getComponent());
                ActivityRecord topRecord = topActivityInTask(reuseTask);
                if (clearTop && !singleTop && topRecord != null && taskMarked) {
                    topRecord.marked = true;
                }
                // Target activity is on top
                if (topRecord != null && !topRecord.marked && topRecord.component.equals(intent.getComponent())) {
                    delivered = deliverNewIntentLocked(sourceRecord, topRecord, intent);
                }
            }
            if (taskMarked) {
                synchronized (mHistory) {
                    scheduleFinishMarkedActivityLocked();
                }
            }
            if (!delivered) {
                // Snapshot the caller before starting a process. A concurrent destroy can
                // otherwise empty the list between size() and get() and drop the launch.
                ActivityRecord caller;
                synchronized (reuseTask.activities) {
                    caller = sourceRecord != null && !sourceRecord.marked && sourceTask == reuseTask
                            && reuseTask.activities.contains(sourceRecord) ? sourceRecord : topActivityInTask(reuseTask);
                }
                if (caller == null) {
                    return startActivityInNewTaskLocked(userId, intent, info, options);
                }
                destIntent = startActivityProcess(userId, sourceRecord, intent, info);
                if (destIntent == null) return com.lody.virtual.helper.compat.ActivityManagerCompat.START_INTENT_NOT_RESOLVED;
                return realStartActivityLocked(caller.token, destIntent, resultWho, requestCode, options);
            }
        }
        return 0;
    }

    private int startActivityInNewTaskLocked(int userId, Intent intent, ActivityInfo info, Bundle options) {
        Intent destIntent = startActivityProcess(userId, null, intent, info);
        if (destIntent != null) {
            destIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            destIntent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            destIntent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                // noinspection deprecation
                destIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_WHEN_TASK_RESET);
            } else {
                destIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                VirtualCore.get().getContext().startActivity(destIntent, options);
            } else {
                VirtualCore.get().getContext().startActivity(destIntent);
            }
            return 0;
        }
        return com.lody.virtual.helper.compat.ActivityManagerCompat.START_INTENT_NOT_RESOLVED;
    }

    private void scheduleFinishMarkedActivityLocked() {
        int N = mHistory.size();
        while (N-- > 0) {
            final TaskRecord task = mHistory.valueAt(N);
            for (final ActivityRecord r : task.activities) {
                if (!r.marked) {
                    continue;
                }
                VirtualRuntime.getUIHandler().post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            r.process.client.finishActivity(r.token);
                        } catch (RemoteException e) {
                            e.printStackTrace();
                        }
                    }
                });
            }
        }
    }

    private void realStartActivitiesLocked(IBinder resultTo, Intent[] intents, String[] resolvedTypes, Bundle options) {
        Class<?>[] types = IActivityManager.startActivities.paramList();
        Object[] args = new Object[types.length];
        if (types[0] == IApplicationThread.TYPE) {
            args[0] = ActivityThread.getApplicationThread.call(VirtualCore.mainThread());
        }
        int pkgIndex = ArrayUtils.protoIndexOf(types, String.class);
        int intentsIndex = ArrayUtils.protoIndexOf(types, Intent[].class);
        int resultToIndex = ArrayUtils.protoIndexOf(types, IBinder.class, 2);
        int optionsIndex = ArrayUtils.protoIndexOf(types, Bundle.class);
        int resolvedTypesIndex = intentsIndex + 1;
        if (pkgIndex != -1) {
            args[pkgIndex] = VirtualCore.get().getHostPkg();
        }
        args[intentsIndex] = intents;
        args[resultToIndex] = resultTo;
        args[resolvedTypesIndex] = resolvedTypes;
        args[optionsIndex] = options;
        ClassUtils.fixArgs(types, args);
        IActivityManager.startActivities.call(ActivityManagerNative.getDefault.call(),
                (Object[]) args);
    }

    private int realStartActivityLocked(IBinder resultTo, Intent intent, String resultWho, int requestCode,
                                         Bundle options) {
        Class<?>[] types = mirror.android.app.IActivityManager.startActivity.paramList();
        Object[] args = new Object[types.length];
        if (types[0] == IApplicationThread.TYPE) {
            args[0] = ActivityThread.getApplicationThread.call(VirtualCore.mainThread());
        }
        int intentIndex = ArrayUtils.protoIndexOf(types, Intent.class);
        int resultToIndex = ArrayUtils.protoIndexOf(types, IBinder.class, 2);
        int optionsIndex = ArrayUtils.protoIndexOf(types, Bundle.class);
        int resolvedTypeIndex = intentIndex + 1;
        int resultWhoIndex = resultToIndex + 1;
        int requestCodeIndex = resultToIndex + 2;

        args[intentIndex] = intent;
        args[resultToIndex] = resultTo;
        args[resultWhoIndex] = resultWho;
        args[requestCodeIndex] = requestCode;
        if (optionsIndex != -1) {
            args[optionsIndex] = options;
        }
        args[resolvedTypeIndex] = intent.getType();
        int packageIndex = ArrayUtils.protoIndexOf(types, String.class);
        if (packageIndex >= 0 && packageIndex < intentIndex) args[packageIndex] = VirtualCore.get().getHostPkg();
        ClassUtils.fixArgs(types, args);

        Integer result = mirror.android.app.IActivityManager.startActivity.call(ActivityManagerNative.getDefault.call(),
                (Object[]) args);
        return result == null ? com.lody.virtual.helper.compat.ActivityManagerCompat.START_INTENT_NOT_RESOLVED
                : Math.min(result, 0);
    }

    private String fetchStubActivity(int vpid, ActivityInfo targetInfo) {

        boolean isFloating = false;
        boolean isTranslucent = false;
        boolean showWallpaper = false;
        try {
            int[] R_Styleable_Window = R_Hide.styleable.Window.get();
            int R_Styleable_Window_windowIsTranslucent = R_Hide.styleable.Window_windowIsTranslucent.get();
            int R_Styleable_Window_windowIsFloating = R_Hide.styleable.Window_windowIsFloating.get();
            int R_Styleable_Window_windowShowWallpaper = R_Hide.styleable.Window_windowShowWallpaper.get();

            int themeId = targetInfo.getThemeResource();
            AttributeCache.Entry ent = AttributeCache.instance().get(targetInfo.packageName, themeId,
                    R_Styleable_Window);
            if (ent != null && ent.array != null) {
                showWallpaper = ent.array.getBoolean(R_Styleable_Window_windowShowWallpaper, false);
                isTranslucent = ent.array.getBoolean(R_Styleable_Window_windowIsTranslucent, false);
                isFloating = ent.array.getBoolean(R_Styleable_Window_windowIsFloating, false);
            }else{
                Resources resources=VirtualCore.get().getResources(targetInfo.packageName);
                if(resources!=null) {
                    Resources.Theme theme = resources.newTheme();
                    if (themeId != 0) theme.applyStyle(themeId, true);
                    TypedArray typedArray = theme.obtainStyledAttributes(R_Styleable_Window);
                    if(typedArray!=null){
                        showWallpaper = typedArray.getBoolean(R_Styleable_Window_windowShowWallpaper, false);
                        isTranslucent = typedArray.getBoolean(R_Styleable_Window_windowIsTranslucent, false);
                        isFloating = typedArray.getBoolean(R_Styleable_Window_windowIsFloating, false);
                        typedArray.recycle();
                    }
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }

        // deal with manifest Activity style android:excludeFromRecents="true", becasue Mobile Legends has two recent task
        boolean isExcludeFromRecents = ((targetInfo.flags & ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS) != 0);
        boolean isDialogStyle = isFloating || isTranslucent || showWallpaper;
        if (isExcludeFromRecents && isDialogStyle) {
            return withTaskIcon(VASettings.getStubExcludeDialogName(vpid));
        }
        if (isExcludeFromRecents) {
            return withTaskIcon(VASettings.getStubExcludeFromRecentActivityName(vpid));
        }

        if (isDialogStyle) {
            return withTaskIcon(VASettings.getStubDialogName(vpid));
        } else {
            return withTaskIcon(VASettings.getStubActivityName(vpid));
        }
    }

    @SuppressWarnings("deprecation")
    private String withTaskIcon(String stub) {
        Context host = VirtualCore.get().getContext();
        int mode = host.getSharedPreferences("kongye_ui_prefs", Context.MODE_MULTI_PROCESS).getInt("theme_mode", 0);
        boolean dark = mode == 0 || (mode == 2 && (host.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        String alias = stub + (dark ? ".Dark" : ".Light");
        try {
            VirtualCore.get().getUnHookPackageManager().getActivityInfo(new ComponentName(host.getPackageName(), alias), 0);
            return alias;
        } catch (android.content.pm.PackageManager.NameNotFoundException absent) { return stub; }
    }

    private Intent startActivityProcess(int userId, ActivityRecord sourceRecord, Intent intent, ActivityInfo info) {
        intent = new Intent(intent);
        ProcessRecord targetApp = mService.startProcessIfNeedLocked(info.processName, userId, info.packageName);
        if (targetApp == null) {
            return null;
        }
        Intent targetIntent = new Intent();
        targetIntent.setClassName(VirtualCore.get().getHostPkg(), fetchStubActivity(targetApp.vpid, info));
        ComponentName component = intent.getComponent();
        if (component == null) {
            component = ComponentUtils.toComponentName(info);
        }
        targetIntent.setType(component.flattenToString());
        StubActivityRecord saveInstance = new StubActivityRecord(intent, info,
                sourceRecord != null ? sourceRecord.component : null, userId);
        saveInstance.saveToIntent(targetIntent);
        return targetIntent;
    }

    void onActivityCreated(ProcessRecord targetApp, ComponentName component, ComponentName caller, IBinder token,
                           Intent taskRoot, String affinity, int taskId, int launchMode, int flags) {
        synchronized (mHistory) {
            TaskRecord task = mHistory.get(taskId);
            if (task == null || task.userId != targetApp.userId) {
                task = new TaskRecord(taskId, targetApp.userId, affinity, taskRoot);
                if (MEETING.equals(component) && (WECOM + ":wemeet").equals(targetApp.processName)) {
                    // Sharing can reorder Recents. Remember the existing clone, not the
                    // most recent task at exit (which may be a completely different app).
                    TaskRecord main = findLauncherTaskLocked(targetApp.userId, WECOM);
                    if (main != null && main.taskId != taskId) task.meetingReturnTaskId = main.taskId;
                }
                mHistory.put(taskId, task);
            }
            ActivityRecord record = new ActivityRecord(task, component, caller, token, targetApp.userId, targetApp,
                    launchMode, flags, affinity);
            synchronized (task.activities) {
                for (int i = task.activities.size() - 1; i >= 0; --i) {
                    if (task.activities.get(i).token == token) task.activities.remove(i);
                }
                task.activities.add(record);
            }
        }
    }

    void onActivityResumed(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord r = findActivityByToken(userId, token);
            if (r != null) {
                synchronized (r.task.activities) {
                    r.task.activities.remove(r);
                    r.task.activities.add(r);
                }
            }
        }
    }

    void onMeetingClosing(int userId, IBinder token, int callingPid) {
        final int returnId;
        synchronized (mHistory) {
            ActivityRecord meeting = findActivityByToken(userId, token);
            if (meeting == null || meeting.process.pid != callingPid || meeting.marked
                    || !MEETING.equals(meeting.component) || !(WECOM + ":wemeet").equals(meeting.process.processName)
                    || topActivityInTask(meeting.task) != meeting) return;
            returnId = meeting.task.meetingReturnTaskId;
            if (returnId < 0) return;
            meeting.task.meetingReturnTaskId = -1;
            TaskRecord main = mHistory.get(returnId);
            if (main == null || main.userId != userId || main == meeting.task
                    || main != findLauncherTaskLocked(userId, WECOM)) return;
            ActivityRecord top = topActivityInTask(main);
            if (top == null || !WECOM.equals(top.component.getPackageName())
                    || MEETING.equals(top.component) || top.process.vuid != meeting.process.vuid) return;
        }
        // Only move a live, host-owned task. Do not relaunch the app or send
        // another launcher intent, which can clear the user's previous page.
        try {
            for (ActivityManager.AppTask candidate : mAM.getAppTasks()) {
                ActivityManager.RecentTaskInfo info = candidate.getTaskInfo();
                if (info == null || info.id != returnId) continue;
                candidate.moveToFront();
                android.util.Log.i("KongyeTaskRoute", "Meeting return requested task=" + returnId);
                return;
            }
        } catch (RuntimeException unavailable) {
            android.util.Log.w("KongyeTaskRoute", "Meeting return unavailable: "
                    + unavailable.getClass().getSimpleName());
        }
    }

    ActivityRecord onActivityDestroyed(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord r = findActivityByToken(userId, token);
            if (r != null) {
                synchronized (r.task.activities) {
                    r.task.activities.remove(r);
                    // We shouldn't remove task at this point,
                    // it will be removed by optimizeTasksLocked().
                }
            }
            return r;
        }
    }

    void processDied(ProcessRecord record) {
        synchronized (mHistory) {
            int N = mHistory.size();
            while (N-- > 0) {
                TaskRecord task = mHistory.valueAt(N);
                synchronized (task.activities) {
                    Iterator<ActivityRecord> iterator = task.activities.iterator();
                    while (iterator.hasNext()) {
                        ActivityRecord r = iterator.next();
                        if (r.process.pid == record.pid) {
                            iterator.remove();
                            if (task.activities.isEmpty()) {
                                mHistory.remove(task.taskId);
                            }
                        }
                    }
                }
            }

        }
    }

    String getPackageForToken(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord r = findActivityByToken(userId, token);
            if (r != null) {
                return r.component.getPackageName();
            }
            return null;
        }
    }

    ComponentName getCallingActivity(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord r = findActivityByToken(userId, token);
            if (r != null) {
                return r.caller != null ? r.caller : r.component;
            }
            return null;
        }
    }

    public String getCallingPackage(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord r = findActivityByToken(userId, token);
            if (r != null) {
                return r.caller != null ? r.caller.getPackageName() : "android";
            }
            return "android";
        }
    }

    AppTaskInfo getTaskInfo(int taskId) {
        synchronized (mHistory) {
            TaskRecord task = mHistory.get(taskId);
            if (task != null) {
                return task.getAppTaskInfo();
            }
            return null;
        }
    }

    ComponentName getActivityClassForToken(int userId, IBinder token) {
        synchronized (mHistory) {
            ActivityRecord r = findActivityByToken(userId, token);
            if (r != null) {
                return r.component;
            }
            return null;
        }
    }

    private enum ClearTarget {
        NOTHING,
        SPEC_ACTIVITY,
        TASK(true),
        TOP(true);

        boolean deliverIntent;

        ClearTarget() {
            this(false);
        }

        ClearTarget(boolean deliverIntent) {
            this.deliverIntent = deliverIntent;
        }
    }

    private enum ReuseTarget {
        CURRENT, AFFINITY, DOCUMENT, MULTIPLE
    }
}
