package io.virtualapp.ui;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;

import io.virtualapp.R;

/** Match the starting window to the selected palette and avoid a second framework splash on handoff. */
public final class LaunchWindow {
    private LaunchWindow() { }

    public static void prepareHome(Activity activity) {
        UiKit.syncTheme(activity);
        activity.setTheme(UiKit.isDark() ? R.style.KongyeLauncherHomeDark : R.style.KongyeLauncherHomeLight);
        activity.getWindow().setBackgroundDrawable(new ColorDrawable(UiKit.BG));
        removeFrameworkExit(activity);
    }

    public static void prepareEntry(Activity activity) {
        UiKit.syncTheme(activity);
        activity.setTheme(UiKit.isDark() ? R.style.KongyeLauncherEntryDark : R.style.KongyeLauncherEntryLight);
        activity.getWindow().setBackgroundDrawable(new ColorDrawable(UiKit.BG));
        removeFrameworkExit(activity);
    }

    private static void removeFrameworkExit(Activity activity) {
        if (Build.VERSION.SDK_INT >= 31) {
            // The system starting surface remains until ready; only its redundant exit animation is removed.
            activity.getSplashScreen().setOnExitAnimationListener(android.window.SplashScreenView::remove);
        }
    }
}
