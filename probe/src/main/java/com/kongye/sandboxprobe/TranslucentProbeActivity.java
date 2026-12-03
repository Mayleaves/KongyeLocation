package com.kongye.sandboxprobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

public final class TranslucentProbeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        new AlertDialog.Builder(this).setTitle("透明窗口自检")
                .setMessage("背景应为浅绿色，最近任务不应增加。")
                .setPositiveButton("返回", (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish()).show();
        android.util.Log.i("KongyePresentationProbe", "DIALOG task=" + getTaskId()
                + " sameTask=" + (getIntent().getIntExtra("originTask", -1) == getTaskId()));
    }
}
