package io.virtualapp.home;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.support.annotation.NonNull;
import android.support.v4.app.ActivityCompat;
import android.support.v4.content.ContextCompat;
import android.support.v7.app.AlertDialog;
import android.text.TextUtils;
import android.util.Log;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.env.Constants;
import com.lody.virtual.client.ipc.VActivityManager;
import com.lody.virtual.client.ipc.VPackageManager;
import com.lody.virtual.server.pm.parser.VPackage;

import java.util.HashSet;
import java.util.Set;

import io.virtualapp.R;
import io.virtualapp.clicker.ClickerController;
import io.virtualapp.abs.ui.VActivity;
import io.virtualapp.abs.ui.VUiKit;
import io.virtualapp.home.models.PackageAppData;
import io.virtualapp.location.AppLocationStore;
import jonathanfinerty.once.Once;

/**
 * @author Lody
 */

public class LoadingActivity extends VActivity {

    private static final String TAG = "LoadingActivity";

    private static final String EXTRA_LABEL = "desktop_label";
    private static final int REQUEST_PERMISSION_CODE = 100;
    private static final long OPEN_TIMEOUT_MS = 12_000L;

    private Intent intentToLaunch;
    private int userToLaunch;
    private String packageName;
    private String appName;
    private long start;
    private volatile boolean resumed;
    private Runnable pendingAction;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable openTimeout = this::onOpenTimeout;
    private long waitRemainingMs = -1;
    private long waitDeadline;
    private volatile long clickerLaunchToken;
    private volatile boolean dispatchAccepted;

    public static boolean launch(Context context, String packageName, int userId) {
        // Older callers expect an immediate false for a missing launcher.
        Intent intent = VirtualCore.get().getLaunchIntent(packageName, userId);
        return intent != null && showLoading(context, packageName, userId, intent, null);
    }

    public static boolean launchFromDesktop(Context context, String packageName, int userId, String label) {
        // Show feedback first. Package lookups can block on the virtual package service.
        return showLoading(context, packageName, userId, null, label);
    }

    private static boolean showLoading(Context context, String packageName, int userId, Intent target, String label) {
        Intent loading = new Intent(context, LoadingActivity.class);
        loading.putExtra(Constants.PASS_PKG_NAME_ARGUMENT, packageName);
        loading.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (target != null) loading.putExtra(Constants.PASS_KEY_INTENT, target);
        loading.putExtra(Constants.PASS_KEY_USER, userId);
        loading.putExtra(EXTRA_LABEL, label);
        try {
            context.startActivity(loading);
            return true;
        } catch (RuntimeException error) {
            Log.e(TAG, "Unable to open loading page", error);
            return false;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        io.virtualapp.ui.UiKit.syncTheme(this);
        start = SystemClock.elapsedRealtime();
        userToLaunch = getIntent().getIntExtra(Constants.PASS_KEY_USER, -1);
        packageName = getIntent().getStringExtra(Constants.PASS_PKG_NAME_ARGUMENT);
        if (TextUtils.isEmpty(packageName) || userToLaunch < 0) {
            finish();
            return;
        }
        setContentView(R.layout.activity_loading);
        TextView nameView = (TextView) findViewById(R.id.app_name);
        appName = getIntent().getStringExtra(EXTRA_LABEL);
        if (TextUtils.isEmpty(appName)) {
            appName = packageName;
        } else {
            nameView.setText("正在打开 " + appName);
        }
        nameView.setTextColor(io.virtualapp.ui.UiKit.INK);
        android.view.View cardView = findViewById(R.id.loading_card);
        if (cardView != null) {
            int r = io.virtualapp.ui.UiKit.dp(this, 22);
            cardView.setBackground(io.virtualapp.ui.UiKit.squircleBorder(
                    io.virtualapp.ui.UiKit.CARD_GRAY, io.virtualapp.ui.UiKit.LINE, 1f, r));
            io.virtualapp.ui.UiKit.applySoftShadow(cardView, r, io.virtualapp.ui.UiKit.dp(this, 12));
        }
        Intent supplied = getIntent().getParcelableExtra(Constants.PASS_KEY_INTENT);
        VUiKit.defer().when(() -> {
            try {
                prepareLaunch(supplied);
            } catch (RuntimeException error) {
                Log.e(TAG, "Unable to prepare launch", error);
                runOnUiThread(this::launchFailed);
            }
        });
    }

    private void prepareLaunch(Intent supplied) {
        Context context = getApplicationContext();
        Intent intent = supplied != null ? supplied : VirtualCore.get().getLaunchIntent(packageName, userToLaunch);
        ApplicationInfo info = VPackageManager.get().getApplicationInfo(packageName, 0, userToLaunch);
        if (intent == null || info == null) {
            runOnUiThread(this::launchFailed);
            return;
        }
        PackageAppData model = new PackageAppData(context, info);
        Set<String> missing = missingLegacyPermissions(context, info.targetSdkVersion);
        AppLocationStore.syncToEngine(context, packageName, userToLaunch);
        AppLocationStore.LocationConfig config = AppLocationStore.getAppConfig(context, packageName, userToLaunch);
        AppLocationStore.LocationConfig global = AppLocationStore.getGlobalConfig(context);
        String displayName = AppNames.displayName(context, packageName, userToLaunch,
                !TextUtils.isEmpty(model.name) ? model.name : packageName);
        android.graphics.drawable.Drawable icon = AppIcons.load(context, packageName, userToLaunch, model.icon);
        runOnUiThread(() -> whenResumed(() -> {
            appName = displayName;
            ((TextView) findViewById(R.id.app_name)).setText("正在打开 " + appName);
            ((ImageView) findViewById(R.id.app_icon)).setImageDrawable(icon);
            TextView badge = (TextView) findViewById(R.id.loading_loc_badge);
            if (config.isVirtualActive(global)) {
                badge.setText("虚拟位置 · " + config.displayLabel(global));
                badge.setTextColor(io.virtualapp.ui.UiKit.ROSE_DARK);
            } else {
                badge.setText("真实位置");
                badge.setTextColor(io.virtualapp.ui.UiKit.TEXT_2);
            }
            intentToLaunch = intent;
            VirtualCore.get().setUiCallback(intent, mUiCallback);
            if (missing.isEmpty()) {
                launchActivity();
            } else {
                requestLegacyPermissions(missing);
            }
        }));
    }

    private Set<String> missingLegacyPermissions(Context context, int targetSdk) {
        Set<String> missing = new HashSet<>();
        // Only legacy apps need the running-state check. Query exactly this space once.
        if (android.os.Build.VERSION.SDK_INT < 23 || targetSdk >= 23
                || VirtualCore.get().isAppRunning(packageName, userToLaunch)) {
            return missing;
        }
        PackageInfo info = VPackageManager.get().getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userToLaunch);
        if (info != null && info.requestedPermissions != null) {
            for (String permission : info.requestedPermissions) {
                if (VPackage.PermissionComponent.DANGEROUS_PERMISSION.contains(permission)
                        && ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(permission);
                }
            }
        }
        return missing;
    }

    private void requestLegacyPermissions(Set<String> missing) {
        try {
            new AlertDialog.Builder(this, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                    .setTitle(R.string.permission_tip_title)
                    .setMessage(getString(R.string.permission_tips_content, appName))
                    .setOnCancelListener(dialog -> finish())
                    .setPositiveButton(R.string.permission_tips_confirm, (dialog, which) -> {
                        try {
                            ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQUEST_PERMISSION_CODE);
                        } catch (RuntimeException error) {
                            Log.e(TAG, "Permission request failed", error);
                            launchFailed();
                        }
                    }).show();
        } catch (RuntimeException error) {
            Log.e(TAG, "Unable to show permission prompt", error);
            launchFailed();
        }
    }

    private void launchActivity() {
        if (intentToLaunch == null) {
            launchFailed();
            return;
        }
        VUiKit.defer().when(() -> {
            if (!resumed) {
                runOnUiThread(() -> whenResumed(this::launchActivity));
                return;
            }
            long dispatchStart = SystemClock.elapsedRealtime();
            try {
                try {
                    // This private host launch path authorizes controls, never automatic playback.
                    clickerLaunchToken = ClickerController.beginLaunch(getApplicationContext(), packageName, userToLaunch);
                } catch (RuntimeException toolError) {
                    // An optional tool must not prevent the existing guest launch.
                    Log.w(TAG, "Clicker unavailable for this launch", toolError);
                }
                if (isFinishing() || isDestroyed()) {
                    cancelClickerLaunch();
                    return;
                }
                int result = VActivityManager.get().startActivity(intentToLaunch, userToLaunch);
                Log.i(TAG, "Launch dispatched pkg=" + packageName + " user=" + userToLaunch
                        + " elapsedMs=" + (SystemClock.elapsedRealtime() - start)
                        + " dispatchMs=" + (SystemClock.elapsedRealtime() - dispatchStart) + " result=" + result);
                if (result < 0) {
                    cancelClickerLaunch();
                    runOnUiThread(this::launchFailed);
                } else {
                    dispatchAccepted = true;
                    runOnUiThread(() -> {
                        waitRemainingMs = OPEN_TIMEOUT_MS;
                        resumeOpenTimeout();
                    });
                }
            } catch (RuntimeException error) {
                cancelClickerLaunch();
                Log.e(TAG, "Start activity failed", error);
                runOnUiThread(this::launchFailed);
            }
        });
    }

    // A guest splash can finish before onResume, leaving the launch callback undelivered.
    // Count only time spent back on this loading page after a successful dispatch.
    private void resumeOpenTimeout() {
        if (waitRemainingMs < 0 || !resumed || isFinishing() || isDestroyed()) return;
        waitDeadline = SystemClock.uptimeMillis() + waitRemainingMs;
        main.postAtTime(openTimeout, waitDeadline);
    }

    private void onOpenTimeout() {
        if (!resumed || isFinishing() || isDestroyed()) return;
        cancelClickerLaunch();
        Log.w(TAG, "Guest open timeout pkg=" + packageName + " user=" + userToLaunch);
        Toast.makeText(getApplicationContext(), "打开「" + appName + "」超时，请重试", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void cancelClickerLaunch() {
        long token = clickerLaunchToken;
        clickerLaunchToken = 0;
        try { ClickerController.cancelLaunch(getApplicationContext(), token); }
        catch (RuntimeException error) { Log.w(TAG, "Unable to cancel optional clicker controls", error); }
    }

    private void launchFailed() {
        cancelClickerLaunch();
        if (isFinishing() || isDestroyed()) return;
        Toast.makeText(getApplicationContext(), getString(R.string.start_app_failed, appName), Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSION_CODE) return;
        if (grantResults.length == 0) {
            finish();
            return;
        }
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                whenResumed(this::showPermissionWarning);
                return;
            }
        }
        whenResumed(this::launchActivity);
    }

    private void showPermissionWarning() {
        String tag = "permission_tips_" + packageName.replace('.', '_');
        if (Once.beenDone(tag)) {
            launchActivity();
            return;
        }
        try {
            new AlertDialog.Builder(this, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                    .setTitle(android.R.string.dialog_alert_title)
                    .setMessage(getString(R.string.permission_denied_tips_content, appName))
                    .setOnCancelListener(dialog -> finish())
                    .setPositiveButton(R.string.permission_tips_confirm, (dialog, which) -> {
                        Once.markDone(tag);
                        launchActivity();
                    }).show();
        } catch (RuntimeException error) {
            Log.e(TAG, "Unable to show permission warning", error);
            launchFailed();
        }
    }

    private final VirtualCore.UiCallback mUiCallback = new VirtualCore.UiCallback() {
        @Override
        public void onAppOpened(String packageName, int userId) throws RemoteException {
            Log.i(TAG, "Guest opened pkg=" + packageName + " user=" + userId
                    + " elapsedMs=" + (SystemClock.elapsedRealtime() - start));
            runOnUiThread(() -> {
                dispatchAccepted = true;
                clickerLaunchToken = 0; // The service keeps its verified session; do not reset it here.
                finish();
            });
        }

        @Override
        public void onOpenFailed(String packageName, int userId) throws RemoteException {
            runOnUiThread(LoadingActivity.this::launchFailed);
        }
    };

    // Never bring a guest to the foreground after Home, Back, or a screen lock during preparation.
    private void whenResumed(Runnable action) {
        if (isFinishing() || isDestroyed()) return;
        if (resumed) action.run();
        else pendingAction = action;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        resumeOpenTimeout();
        Runnable action = pendingAction;
        pendingAction = null;
        if (action != null) whenResumed(action);
    }

    @Override
    protected void onPause() {
        resumed = false;
        main.removeCallbacks(openTimeout);
        if (waitRemainingMs >= 0) {
            waitRemainingMs = Math.max(0L, waitDeadline - SystemClock.uptimeMillis());
        }
        super.onPause();
    }

    @Override public void onBackPressed() {
        cancelClickerLaunch();
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (!dispatchAccepted) cancelClickerLaunch();
        main.removeCallbacks(openTimeout);
        pendingAction = null;
        super.onDestroy();
    }
}
