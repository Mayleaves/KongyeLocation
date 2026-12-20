package io.virtualapp;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.lody.virtual.client.NativeEngine;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.stub.VASettings;

import java.io.File;
import java.io.IOException;

import io.virtualapp.delegate.MyVirtualInitializer;

/**
 * @author Lody
 */
public class XApp extends Application {

    private static final String TAG = "XApp";

    public static final String XPOSED_INSTALLER_PACKAGE = "de.robv.android.xposed.installer";

    private static XApp gApp;
    public static String startupError = "";

    public static XApp getApp() {
        return gApp;
    }

    @Override
    protected void attachBaseContext(Context base) {
        gApp = this;
        super.attachBaseContext(base);
//        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
//            NativeEngine.disableJit(Build.VERSION.SDK_INT);
//        }
        VASettings.ENABLE_IO_REDIRECT = true;
        VASettings.ENABLE_INNER_SHORTCUT = false;
        try {
            VirtualCore.get().startup(base);
        } catch (Throwable e) {
            startupError = e.getClass().getSimpleName() + ": " + e.getMessage();
            e.printStackTrace();
        }
        // On Android 14+ (API 34+), auto-disable Xposed on first launch since
        // Epic/SandHook may be incompatible. Users can re-enable from Settings.
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                File disableXposedFile = base.getFileStreamPath(".disable_xposed");
                File xposedApiChecked = base.getFileStreamPath(".xposed_api34_checked");
                if (!xposedApiChecked.exists()) {
                    // First time on API 34+: disable Xposed by default
                    if (!disableXposedFile.exists()) {
                        disableXposedFile.createNewFile();
                        Log.i(TAG, "Auto-disabled Xposed on API " + Build.VERSION.SDK_INT + " (can re-enable from Settings)");
                    }
                    xposedApiChecked.createNewFile();
                }
            } catch (IOException e) {
                Log.w(TAG, "Failed to auto-configure Xposed settings", e);
            }
        }
    }

    private int startedActivityCount = 0;
    private final android.os.Handler launcherIconHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable syncLauncherIcon = () -> {
        if (startedActivityCount == 0) {
            io.virtualapp.ui.UiKit.flushPendingLauncherIconSync(getApplicationContext());
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        VirtualCore virtualCore = VirtualCore.get();
        if (virtualCore.isMainProcess()) {
            io.virtualapp.ui.UiKit.syncTheme(this);
            registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
                @Override
                public void onActivityStarted(android.app.Activity a) {
                    startedActivityCount++;
                    launcherIconHandler.removeCallbacks(syncLauncherIcon);
                }
                @Override public void onActivityResumed(android.app.Activity a) {
                    io.virtualapp.ui.TaskAppearance.apply(a);
                }
                @Override public void onActivityPaused(android.app.Activity a) {}
                @Override
                public void onActivityStopped(android.app.Activity a) {
                    startedActivityCount = Math.max(0, startedActivityCount - 1);
                    if (startedActivityCount == 0 && !a.isChangingConfigurations()) {
                        // Let the launcher finish its return animation before replacing its icon.
                        launcherIconHandler.removeCallbacks(syncLauncherIcon);
                        launcherIconHandler.postDelayed(syncLauncherIcon, 1200);
                    }
                }
                @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle out) {}
                @Override public void onActivityDestroyed(android.app.Activity a) {}
            });
        }
        if (virtualCore.isStartup()) virtualCore.initialize(new MyVirtualInitializer(this, virtualCore));
    }

}
