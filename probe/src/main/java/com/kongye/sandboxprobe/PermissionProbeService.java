package com.kongye.sandboxprobe;

import android.Manifest;
import android.app.Service;
import android.app.AppOpsManager;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/** Permission identity regression checks; no location requests or attendance actions. */
public final class PermissionProbeService extends Service {
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            AppOpsManager ops = getSystemService(AppOpsManager.class);
            int permission = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION);
            int self = ops.noteProxyOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, getPackageName());
            int foreign = ops.noteProxyOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, "com.kongye.nonexistent.probe");
            int wrongUid = ops.noteProxyOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, getPackageName(), 1000, null, null);
            int denied = checkSelfPermission(Manifest.permission.READ_CALENDAR);
            int direct = ops.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, android.os.Process.myUid(), getPackageName());
            int foreignDirect = ops.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, android.os.Process.myUid(), "com.kongye.nonexistent.probe");
            int wrongDirect = ops.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, 1000, getPackageName());
            boolean pass = permission == PackageManager.PERMISSION_GRANTED && self == AppOpsManager.MODE_ALLOWED
                    && foreign != AppOpsManager.MODE_ALLOWED && wrongUid != AppOpsManager.MODE_ALLOWED
                    && denied == PackageManager.PERMISSION_DENIED && direct == AppOpsManager.MODE_ALLOWED
                    && foreignDirect != AppOpsManager.MODE_ALLOWED && wrongDirect != AppOpsManager.MODE_ALLOWED;
            String result = "PERMISSION_" + (pass ? "PASS" : "FAIL") + " permission=" + permission
                    + " selfMode=" + self + " foreignMode=" + foreign + " wrongUidMode=" + wrongUid
                    + " deniedPermission=" + denied + " direct=" + direct + " foreignDirect=" + foreignDirect + " wrongDirect=" + wrongDirect;
            Log.i("KongyePermissionProbe", result);
        } catch (RuntimeException error) {
            Log.e("KongyePermissionProbe", "PERMISSION_ERROR=" + error.getClass().getSimpleName());
        }
        stopSelf(startId);
        return START_NOT_STICKY;
    }
}
