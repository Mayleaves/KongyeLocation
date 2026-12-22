package io.virtualapp;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

/** The system request belongs to the host and leaves the meeting mute state alone. */
public final class MeetingMicrophoneActivity extends Activity {
    private static final int REQUEST = 1;
    private boolean requesting;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            finish();
            return;
        }
        requesting = state != null && state.getBoolean("requesting");
        if (requesting) return;
        new AlertDialog.Builder(this)
                .setTitle("会议麦克风权限")
                .setMessage("会议发言需要允许空叶定位使用麦克风。授权后请在会议中手动解除静音，也可以跳过并只收听。")
                .setNegativeButton("暂不授权", (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish())
                .setPositiveButton("申请权限", (dialog, which) -> {
                    requesting = true;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST);
                }).show();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("requesting", requesting);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQUEST) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "麦克风未授权。可长按空叶中的企业微信卡片，进入「相机与会议权限」设置。",
                    Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
