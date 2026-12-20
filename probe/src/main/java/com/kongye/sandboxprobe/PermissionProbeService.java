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
            int nearby = android.os.Build.VERSION.SDK_INT >= 33
                    ? checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) : PackageManager.PERMISSION_GRANTED;
            boolean locationPermissionsReady = permission == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    && nearby == PackageManager.PERMISSION_GRANTED;
            int self = ops.noteProxyOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, getPackageName());
            int foreign = ops.noteProxyOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, "com.kongye.nonexistent.probe");
            int wrongUid = ops.noteProxyOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, getPackageName(), 1000, null, null);
            int denied = checkSelfPermission(Manifest.permission.READ_CALENDAR);
            int direct = ops.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, android.os.Process.myUid(), getPackageName());
            int foreignDirect = ops.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, android.os.Process.myUid(), "com.kongye.nonexistent.probe");
            int wrongDirect = ops.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION, 1000, getPackageName());
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_PERMISSIONS);
            boolean metadata = info.requestedPermissions != null && info.requestedPermissionsFlags != null
                    && info.requestedPermissions.length == info.requestedPermissionsFlags.length;
            int checked = 0;
            if (metadata) for (int i = 0; i < info.requestedPermissions.length; i++) {
                String name = info.requestedPermissions[i];
                if (!Manifest.permission.ACCESS_FINE_LOCATION.equals(name) && !Manifest.permission.INTERNET.equals(name)
                        && !Manifest.permission.READ_CALENDAR.equals(name)
                        && !Manifest.permission.NEARBY_WIFI_DEVICES.equals(name)) continue;
                boolean granted = (info.requestedPermissionsFlags[i] & android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                metadata &= granted == (checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED);
                checked++;
            }
            metadata &= checked == 4;
            boolean pass = permission == PackageManager.PERMISSION_GRANTED && self == AppOpsManager.MODE_ALLOWED
                    && foreign != AppOpsManager.MODE_ALLOWED && wrongUid != AppOpsManager.MODE_ALLOWED
                    && denied == PackageManager.PERMISSION_DENIED && direct == AppOpsManager.MODE_ALLOWED
                    && foreignDirect != AppOpsManager.MODE_ALLOWED && wrongDirect != AppOpsManager.MODE_ALLOWED && metadata;
            String result = "PERMISSION_" + (pass ? "PASS" : "FAIL") + " permission=" + permission
                    + " selfMode=" + self + " foreignMode=" + foreign + " wrongUidMode=" + wrongUid
                    + " deniedPermission=" + denied + " direct=" + direct + " foreignDirect=" + foreignDirect + " wrongDirect=" + wrongDirect
                    + " metadata=" + metadata + " metadataChecks=" + checked
                    + " nearbyPermission=" + nearby + " locationPermissionsReady=" + locationPermissionsReady;
            Log.i("KongyePermissionProbe", result);
        } catch (RuntimeException | PackageManager.NameNotFoundException error) {
            Log.e("KongyePermissionProbe", "PERMISSION_ERROR=" + error.getClass().getSimpleName());
        }
        stopSelf(startId);
        return START_NOT_STICKY;
    }
}
