package io.virtualapp.ui;

import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Writes only this application's launcher badge through Xperia's normal app permission. */
final class SonyLauncherBadge {
    private static final String AUTHORITY = "com.sonymobile.home.resourceprovider";
    private static final ExecutorService updates = Executors.newSingleThreadExecutor();

    static boolean publish(Context context, ComponentName launcher, int count) {
        if (context.getPackageManager().resolveContentProvider(AUTHORITY, 0) == null) return false;
        Context app = context.getApplicationContext();
        // Serialize updates so a delayed unread write cannot arrive after a read-all write.
        updates.execute(() -> {
            ContentValues row = new ContentValues();
            row.put("package_name", app.getPackageName());
            row.put("activity_name", launcher.getClassName());
            row.put("badge_count", Math.max(0, count));
            try {
                Uri result = app.getContentResolver().insert(Uri.parse("content://" + AUTHORITY + "/badge"), row);
                Log.i("KongyeBadgeAudit", "Sony launcher unread=" + count + " accepted=" + (result != null));
            } catch (RuntimeException error) {
                Log.w("KongyeBadgeAudit", "Sony launcher badge update failed", error);
            }
        });
        return true;
    }
    private SonyLauncherBadge() { }
}
