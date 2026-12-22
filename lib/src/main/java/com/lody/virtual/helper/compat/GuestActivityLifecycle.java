package com.lody.virtual.helper.compat;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import com.lody.virtual.client.ipc.ActivityClientRecord;
import com.lody.virtual.client.ipc.VActivityManager;

/** Keeps virtual task records current when guests wrap the framework Instrumentation. */
public final class GuestActivityLifecycle implements Application.ActivityLifecycleCallbacks {
    public static void install(Application application) {
        application.registerActivityLifecycleCallbacks(new GuestActivityLifecycle());
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {
        ActivityClientRecord record = VActivityManager.get().getActivityRecord(token(activity));
        if (record != null) record.activity = activity;
        if (usesGuestInstrumentation()) {
            com.lody.virtual.client.core.VirtualCore.get().getComponentDelegate().afterActivityCreate(activity);
        }
    }

    @Override public void onActivityResumed(Activity activity) {
        // Our Instrumentation already reports resumes. Guest replacements may bypass it.
        if (usesGuestInstrumentation()) {
            VActivityManager.get().onActivityResumed(activity);
            com.lody.virtual.client.core.VirtualCore.get().getComponentDelegate().afterActivityResume(activity);
        }
    }

    private static boolean usesGuestInstrumentation() {
        return !(mirror.android.app.ActivityThread.mInstrumentation.get(
                com.lody.virtual.client.core.VirtualCore.mainThread())
                instanceof com.lody.virtual.client.hook.delegate.AppInstrumentation);
    }

    @Override public void onActivityDestroyed(Activity activity) {
        if (activity.isChangingConfigurations()) return;
        IBinder token = token(activity);
        if (VActivityManager.get().getActivityRecord(token) != null) {
            VActivityManager.get().onActivityDestroy(token);
            Log.i("KongyeActivityLifecycle", "Removed destroyed activity " + activity.getClass().getName());
        }
    }

    private static IBinder token(Activity activity) {
        return mirror.android.app.Activity.mToken.get(activity);
    }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) {
        // A foreground finish is already marked when Android calls onPause.
        // onDestroy also runs for background cleanup and must never steal focus.
        if (!activity.isFinishing() || activity.isChangingConfigurations()
                || !"com.tencent.wemeet.sdk.meeting.inmeeting.InMeetingActivity".equals(activity.getClass().getName())
                || !"com.tencent.wework".equals(activity.getPackageName())
                || activity.isInPictureInPictureMode() || activity.isInMultiWindowMode()) return;
        try {
            VActivityManager.get().getService().onMeetingClosing(
                    com.lody.virtual.os.VUserHandle.myUserId(), token(activity));
        } catch (android.os.RemoteException | RuntimeException unavailable) {
            Log.w("KongyeTaskRoute", "Meeting return skipped: " + unavailable.getClass().getSimpleName());
        }
    }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
}
