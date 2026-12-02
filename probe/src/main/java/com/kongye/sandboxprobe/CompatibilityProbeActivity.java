package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.TextView;

/** Uses only synthetic data to exercise private, package-targeted guest broadcasts. */
public final class CompatibilityProbeActivity extends Activity {
    private static final String TAG = "KongyeCompatProbe";
    private static final String ACTION = "com.kongye.sandboxprobe.PRIVATE_CALLBACK";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private int received;
    private int asyncReceived;
    private int orderedResult;
    private boolean registered;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (ACTION.equals(intent.getAction()) && "synthetic-only".equals(intent.getStringExtra("value"))) {
                received++;
                Log.i(TAG, "PRIVATE_CALLBACK_RECEIVED=" + received);
            }
        }
    };
    private final BroadcastReceiver asyncReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            asyncReceived++;
            PendingResult result = goAsync();
            handler.postDelayed(() -> {
                result.setResultCode(73);
                result.finish();
            }, 100);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        status = new TextView(this);
        status.setTextSize(20);
        status.setPadding(24, 64, 24, 24);
        status.setText("正在检查应用内部页面回调…");
        setContentView(status);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(receiver, new IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED);
                registerReceiver(asyncReceiver, new IntentFilter(ACTION + ".ASYNC"), Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(receiver, new IntentFilter(ACTION));
                registerReceiver(asyncReceiver, new IntentFilter(ACTION + ".ASYNC"));
            }
            registered = true;
            sendBroadcast(new Intent(ACTION).setPackage(getPackageName())
                    .putExtra("value", "synthetic-only"));
            // A different recipient must never be delivered to this receiver.
            sendBroadcast(new Intent(ACTION).setPackage("com.kongye.nonexistent.probe")
                    .putExtra("value", "synthetic-only"));
            // Permission requirements must remain effective after redirection.
            sendBroadcast(new Intent(ACTION).setPackage(getPackageName())
                    .putExtra("value", "synthetic-only"), "com.kongye.sandboxprobe.NONEXISTENT_PERMISSION");
            sendOrderedBroadcast(new Intent(ACTION + ".ASYNC").setPackage(getPackageName()), null,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context context, Intent intent) {
                            orderedResult = getResultCode();
                            Log.i(TAG, "ASYNC_ORDERED_RESULT=" + orderedResult);
                        }
                    }, handler, 0, null, null);
            handler.postDelayed(() -> {
                boolean pass = received == 1 && asyncReceived == 1 && orderedResult == 73;
                String result = "PRIVATE_CALLBACK_" + (pass ? "PASS" : "FAIL") + ": received=" + received
                        + " async=" + asyncReceived + " orderedResult=" + orderedResult;
                Log.i(TAG, result);
                status.setText("应用内部回调：" + (pass ? "通过" : "失败") + "\n接收次数：" + received);
            }, 2000);
        } catch (Throwable error) {
            Log.e(TAG, "PRIVATE_CALLBACK_ERROR", error);
            status.setText("应用内部回调异常：" + error.getClass().getSimpleName());
        }
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (registered) {
            unregisterReceiver(receiver);
            unregisterReceiver(asyncReceiver);
        }
        super.onDestroy();
    }
}
