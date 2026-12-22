package com.lody.virtual.client.stub;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ResultReceiver;
import android.provider.Settings;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.ipc.ActivityClientRecord;
import com.lody.virtual.client.ipc.VActivityManager;
import com.lody.virtual.os.VUserHandle;

/** Ask from the host before opening a guest camera screen that otherwise closes on denial. */
public final class CameraPermissionActivity extends Activity {
    private static final String RECEIVER = "cameraRequest";
    private static final String CAMERA = Manifest.permission.CAMERA;
    private static final int REQUEST = 1;
    private static final int SETTINGS = 2;
    private ResultReceiver receiver;
    private AlertDialog explanation;
    private boolean face;
    private boolean asking;
    private static final String FACE = "facePermission";
    private static final java.util.WeakHashMap<Activity, Boolean> prompted = new java.util.WeakHashMap<>();

    // The agreement screen can be opened from a web view without a caller token.
    // Leave the agreement and the actual verification entirely to the user.
    public static void onGuestResume(Activity guest) {
        if (!"com.tencent.wework.setting.controller.IdentityRecognitionAgreementActivity"
                .equals(guest.getClass().getName()) || !"com.tencent.wework".equals(guest.getPackageName())) return;
        Context host = VirtualCore.get().getContext();
        if (host.checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED) {
            prompted.remove(guest);
            return;
        }
        if (prompted.put(guest, true) != null) return;
        guest.getWindow().getDecorView().post(() -> {
            if (guest.isFinishing() || guest.isDestroyed()) return;
            try {
                guest.startActivity(new Intent(host, CameraPermissionActivity.class).putExtra(FACE, true));
            } catch (RuntimeException unavailable) {
                android.widget.Toast.makeText(host, "请在空叶定位长按企业微信卡片，进入「相机与会议权限」开启相机",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    public static boolean deferIfNeeded(Intent intent, ActivityInfo target, IBinder token,
            Bundle options, String who, int requestCode, int user) {
        if (token == null || !"com.tencent.wework".equals(target.packageName)
                || !("com.tencent.wework.msg.controller.camerax.CustomCameraXActivity".equals(target.name)
                || "com.tencent.wework.login.controller.LoginScannerActivity".equals(target.name))) {
            return false;
        }
        Context host = VirtualCore.get().getContext();
        if (host.checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED) return false;
        VActivityManager manager = VActivityManager.get();
        ActivityClientRecord source = manager.getActivityRecord(token);
        if (source == null || source.activity == null || source.activity.isFinishing()
                || source.activity.isDestroyed() || !target.packageName.equals(source.activity.getPackageName())
                || Looper.myLooper() != Looper.getMainLooper()) return false;

        // Keep the original intent, extras and caller token in the guest process only.
        Intent pending = new Intent(intent);
        ResultReceiver reply = new ResultReceiver(new Handler(Looper.getMainLooper())) {
            private boolean received;
            @Override protected void onReceiveResult(int resultCode, Bundle data) {
                if (received) return;
                received = true;
                ActivityClientRecord current = manager.getActivityRecord(token);
                if (current == null || current.activity == null || current.activity.isFinishing()
                        || current.activity.isDestroyed() || user != VUserHandle.myUserId()) return;
                if (resultCode == RESULT_OK && host.checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED
                        && manager.startActivity(pending, target, token, options, who, requestCode, user) == 0) return;
                if (requestCode >= 0) manager.sendActivityResult(token, who, requestCode);
            }
        };
        try {
            source.activity.startActivity(new Intent(host, CameraPermissionActivity.class)
                    .putExtra(RECEIVER, reply));
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        receiver = getIntent().getParcelableExtra(RECEIVER);
        face = getIntent().getBooleanExtra(FACE, false);
        if (receiver == null && !face) { finish(); return; }
        if (saved != null) {
            if (saved.getBoolean("settingsPrompt")) showSettings();
            else if (saved.getBoolean("facePrompt")) showFacePrompt();
            return; // Android will redeliver any outstanding result.
        }
        if (checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED) {
            complete(true);
        } else if (face) {
            showFacePrompt();
        } else {
            requestPermissions(new String[]{CAMERA}, REQUEST);
        }
    }

    private void showFacePrompt() {
        asking = true;
        explanation = new AlertDialog.Builder(this)
                .setTitle("人脸识别需要相机权限")
                .setMessage("请为「空叶定位」开启相机权限。选择「仅在使用应用时允许」可避免下次重新授权。授权后请返回企业微信，自己确认是否开始验证。")
                .setNegativeButton("暂不开启", (dialog, which) -> complete(false))
                .setOnCancelListener(dialog -> complete(false))
                .setPositiveButton("申请权限", (dialog, which) -> {
                    asking = false;
                    requestPermissions(new String[]{CAMERA}, REQUEST);
                }).show();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REQUEST) return;
        if (checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED) {
            complete(true);
        } else if (face || (results.length != 0 && !shouldShowRequestPermissionRationale(CAMERA))) {
            showSettings();
        } else {
            complete(false);
        }
    }

    private void showSettings() {
        explanation = new AlertDialog.Builder(this)
                .setTitle("需要相机权限")
                .setMessage(face ? "相机尚未开启。请在空叶定位的应用权限中选择「相机」，再选择「仅在使用应用时允许」。"
                        : "拍照和扫一扫需要相机权限。可前往当前空叶应用的权限管理中开启。")
                .setNegativeButton("取消", (dialog, which) -> complete(false))
                .setOnCancelListener(dialog -> complete(false))
                .setPositiveButton("去设置", (dialog, which) -> {
                    try {
                        startActivityForResult(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null)), SETTINGS);
                    } catch (RuntimeException unavailable) { complete(false); }
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SETTINGS) complete(checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        boolean visible = explanation != null && explanation.isShowing();
        out.putBoolean("settingsPrompt", visible && !asking);
        out.putBoolean("facePrompt", visible && asking);
    }

    private void complete(boolean granted) {
        if (receiver != null) receiver.send(granted ? RESULT_OK : RESULT_CANCELED, null);
        receiver = null;
        finish();
    }

    @Override protected void onDestroy() {
        if (explanation != null) explanation.dismiss();
        if (isFinishing() && receiver != null) receiver.send(RESULT_CANCELED, null);
        super.onDestroy();
    }
}
