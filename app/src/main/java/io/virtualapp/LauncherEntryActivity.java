package io.virtualapp;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

/** Launcher aliases are disposable entry points; the visible task has a stable identity. */
public final class LauncherEntryActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent home = new Intent(Intent.ACTION_MAIN).setClass(this, LauncherHomeActivity.class)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (getIntent() != null && getIntent().getSourceBounds() != null) {
            home.setSourceBounds(getIntent().getSourceBounds());
        }
        startActivity(home);
        // Retire home tasks created by older versions, whose root was a replaceable alias.
        try {
            ActivityManager manager = getSystemService(ActivityManager.class);
            for (ActivityManager.AppTask task : manager.getAppTasks()) {
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                int taskId = android.os.Build.VERSION.SDK_INT >= 29 ? info.taskId : info.id;
                if (taskId == getTaskId()) continue;
                ComponentName component = info.baseIntent == null ? null : info.baseIntent.getComponent();
                if (component != null && getPackageName().equals(component.getPackageName())
                        && ("io.virtualapp.LauncherDark".equals(component.getClassName())
                        || "io.virtualapp.LauncherLight".equals(component.getClassName())
                        || "io.virtualapp.LauncherSystem".equals(component.getClassName()))) {
                    task.finishAndRemoveTask();
                }
            }
        } catch (RuntimeException error) {
            android.util.Log.w("KongyeLauncherIcon", "Legacy task cleanup unavailable", error);
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
