package io.virtualapp;

import android.os.Bundle;
import io.virtualapp.ui.UiKit;

/** Stable visible home task, unaffected when a launcher icon alias is disabled. */
public final class LauncherHomeActivity extends SandboxActivity {
    @Override public void onCreate(Bundle state) {
        UiKit.syncTheme(this);
        setTheme(UiKit.isDark() ? R.style.KongyeSplashDark : R.style.KongyeSplashLight);
        super.onCreate(state);
    }
}
