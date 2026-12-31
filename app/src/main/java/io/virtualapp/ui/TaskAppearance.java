package io.virtualapp.ui;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Icon;
import android.util.Log;

import com.lody.virtual.client.VClientImpl;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.os.VUserHandle;

import java.util.WeakHashMap;

import io.virtualapp.BuildConfig;
import io.virtualapp.R;
import io.virtualapp.home.AppNames;

/** Recents always use the host's current launcher palette, including guest-owned tasks. */
public final class TaskAppearance {
    private static final WeakHashMap<Activity, String> applied = new WeakHashMap<>();
    private static Bitmap cachedIcon;
    private static int cachedResource;
    private TaskAppearance() { }

    @SuppressWarnings("deprecation")
    private static int iconResource(Context host) {
        // Guest processes must see a theme change made by the host process, too.
        int mode = host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_MULTI_PROCESS)
                .getInt(UiKit.KEY_THEME_MODE, UiKit.MODE_DARK);
        boolean dark = mode == UiKit.MODE_DARK || (mode == UiKit.MODE_SYSTEM
                && (host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES);
        return dark ? R.mipmap.ic_launcher_dark : R.mipmap.ic_launcher_light;
    }
    private static String label(Context host) {
        String owner = "空叶定位";
        if (BuildConfig.DEBUG) {
            owner += host.getPackageName().endsWith(".debug") ? "（调试）" : "（测试）";
        }
        if (!VirtualCore.get().isVAppProcess()) return owner;
        String packageName = VClientImpl.get().getCurrentPackage();
        if (packageName == null || packageName.isEmpty()) return owner;
        String app = packageName;
        try {
            android.app.Application guest = VClientImpl.get().getCurrentApplication();
            if (guest != null) app = guest.getApplicationInfo().loadLabel(guest.getPackageManager()).toString();
        } catch (RuntimeException ignored) { }
        return AppNames.displayName(host, packageName, VUserHandle.myUserId(), app) + " · " + owner;
    }
    @SuppressWarnings("deprecation")
    public static ActivityManager.TaskDescription description(ActivityManager.TaskDescription previous) {
        Context host = VirtualCore.get().getContext();
        int resource = iconResource(host);
        if (cachedIcon == null || cachedResource != resource) {
            // Some OEM icon loaders substitute the application's default (light) mipmap.
            // Compose the same launcher layers directly so an explicit dark theme stays dark.
            boolean dark = resource == R.mipmap.ic_launcher_dark;
            Drawable background = host.getResources().getDrawable(dark ? R.drawable.ic_launcher_bg_dark : R.drawable.ic_launcher_bg_light, host.getTheme());
            Drawable foreground = host.getResources().getDrawable(dark ? R.drawable.ic_launcher_fg_dark : R.drawable.ic_launcher_fg_light, host.getTheme());
            Drawable drawable = new AdaptiveIconDrawable(background, foreground);
            Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            drawable.setBounds(0, 0, 128, 128);
            drawable.draw(new Canvas(bitmap));
            cachedIcon = bitmap;
            cachedResource = resource;
        }
        String title = label(host);
        try {
            ActivityManager.TaskDescription result = previous == null
                    ? new ActivityManager.TaskDescription() : new ActivityManager.TaskDescription(previous);
            ActivityManager.TaskDescription.class.getMethod("setLabel", String.class).invoke(result, title);
            try {
                ActivityManager.TaskDescription.class.getMethod("setIcon", Icon.class)
                        .invoke(result, Icon.createWithResource(host.getPackageName(), resource));
            } catch (NoSuchMethodException older) {
                ActivityManager.TaskDescription.class.getMethod("setIcon", Bitmap.class).invoke(result, cachedIcon);
            }
            ActivityManager.TaskDescription.class.getMethod("setIconFilename", String.class).invoke(result, (String) null);
            return result;
        } catch (ReflectiveOperationException | RuntimeException error) {
            return new ActivityManager.TaskDescription(title, cachedIcon, previous != null ? previous.getPrimaryColor() : 0);
        }
    }
    public static void apply(Activity activity) {
        try {
            Context host = VirtualCore.get().getContext();
            String key = iconResource(host) + ":" + label(host);
            if (key.equals(applied.get(activity))) return;
            ActivityManager.TaskDescription old = null;
            try {
                java.lang.reflect.Field field = Activity.class.getDeclaredField("mTaskDescription");
                field.setAccessible(true);
                old = (ActivityManager.TaskDescription) field.get(activity);
            } catch (ReflectiveOperationException ignored) { }
            activity.setTaskDescription(description(old));
            applied.put(activity, key);
            Log.i("KongyeTaskAppearance", "Applied task=" + activity.getTaskId() + " class=" + activity.getClass().getName());
        } catch (RuntimeException error) {
            Log.w("KongyeTaskAppearance", "Unable to update task appearance", error);
        }
    }
    @SuppressWarnings("deprecation")
    public static String audit(Context context) {
        StringBuilder result = new StringBuilder("TASK_ICON expectedResource=")
                .append(Integer.toHexString(iconResource(VirtualCore.get().getContext())));
        for (ActivityManager.AppTask task : context.getSystemService(ActivityManager.class).getAppTasks()) {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            result.append(" task=").append(info.id).append(':');
            try {
                int resource = (Integer) ActivityManager.TaskDescription.class.getMethod("getIconResource").invoke(info.taskDescription);
                result.append(Integer.toHexString(resource));
            } catch (ReflectiveOperationException | RuntimeException error) { result.append("unavailable"); }
        }
        return result.toString();
    }
}
