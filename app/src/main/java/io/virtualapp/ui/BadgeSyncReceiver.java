package io.virtualapp.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;

import java.util.Map;

/**
 * Static manifest BroadcastReceiver that runs even when SandboxActivity is closed in the background,
 * keeping both per-app unread counts and the outer KongyeLocation launcher red dot synchronized in real time.
 */
public final class BadgeSyncReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String pkg = intent.getStringExtra("pkg");
        int userId = intent.getIntExtra("userId", 0);
        if (intent.hasExtra("directCount") && !TextUtils.isEmpty(pkg)) {
            int directCount = intent.getIntExtra("directCount", 0);
            UnreadBadgeHelper.recordDirectBadgeCount(context, pkg, userId, directCount);
        }
        Map<String, Integer> active = UnreadBadgeHelper.queryActiveCounts(context);
        UnreadBadgeHelper.syncLauncherBadge(context, active);
    }
}
