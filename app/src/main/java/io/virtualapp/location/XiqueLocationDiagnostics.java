package io.virtualapp.location;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import com.lody.virtual.client.hook.base.MethodProxy;
import com.lody.virtual.client.ipc.VirtualLocationManager;
import com.lody.virtual.helper.utils.LocationDiagnosticLog;
import com.lody.virtual.remote.vloc.VLocation;
import org.json.JSONObject;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.WeakHashMap;

/** Only reads teacher-side state. Never starts a client or invokes attendance/business methods. */
public final class XiqueLocationDiagnostics {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<Activity, Runnable> WATCHERS = new WeakHashMap<>();
    public static final String PACKAGE = "com.kingosoft.activity_kb_common";
    private XiqueLocationDiagnostics() { }

    public static void resumed(Activity activity) {
        if (!PACKAGE.equals(activity.getPackageName()) || !LocationDiagnosticLog.isEnabled()) return;
        stop(activity);
        snapshot(activity, "page_resumed");
        WeakReference<Activity> reference = new WeakReference<>(activity);
        Runnable watcher = new Runnable() {
            @Override public void run() {
                Activity owner = reference.get();
                if (owner == null || owner.isDestroyed() || owner.isFinishing() || !LocationDiagnosticLog.isEnabled()) return;
                snapshot(owner, "page_state");
                MAIN.postDelayed(this, 5000);
            }
        };
        WATCHERS.put(activity, watcher);
        MAIN.postDelayed(watcher, 1500);
    }

    public static void paused(Activity activity) {
        if (!PACKAGE.equals(activity.getPackageName())) return;
        snapshot(activity, "page_paused");
        stop(activity);
    }
    public static void stop(Activity activity) {
        Runnable previous = WATCHERS.remove(activity);
        if (previous != null) MAIN.removeCallbacks(previous);
    }

    private static void snapshot(Activity activity, String event) {
        if (!LocationDiagnosticLog.isEnabled()) return;
        try {
            JSONObject row = new JSONObject();
            row.put("event", event);
            row.put("package", PACKAGE);
            row.put("user", MethodProxy.getAppUserId());
            row.put("page", activity.getClass().getName());
            row.put("finePermission", activity.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION"));
            row.put("coarsePermission", activity.checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION"));
            if (Build.VERSION.SDK_INT >= 33) row.put("nearbyWifiPermission", activity.checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES"));
            int mode = VirtualLocationManager.get().getMode();
            row.put("mode", mode);
            VLocation selected = mode == VirtualLocationManager.MODE_CLOSE ? null : VirtualLocationManager.get().getLocation();
            if (selected != null) {
                row.put("selectedWgsLatitude", selected.latitude);
                row.put("selectedWgsLongitude", selected.longitude);
                double[] gcj = GeoPoint.wgs84ToGcj02(selected.latitude, selected.longitude);
                double x = gcj[1], y = gcj[0], p = Math.PI * 3000 / 180;
                double z = Math.sqrt(x*x+y*y) + .00002*Math.sin(y*p);
                double t = Math.atan2(y,x) + .000003*Math.cos(x*p);
                row.put("expectedBdLatitude", z*Math.sin(t)+.006);
                row.put("expectedBdLongitude", z*Math.cos(t)+.0065);
            }
            // Allowlisted primitive teacher fields only, never lists, names, IDs or request objects.
            if ("com.kingosoft.activity_kb_common.ui.activity.skqd.SkdmTeaActivity".equals(activity.getClass().getName())) {
                Double latitude = number(activity, "latitude"), longitude = number(activity, "longitude");
                if (latitude != null && longitude != null) {
                    row.put("teacherLatitude", latitude);
                    row.put("teacherLongitude", longitude);
                    String coordinateType = coordinateType(activity);
                    row.put("teacherCoordinateType", coordinateType != null ? coordinateType : "unknown");
                    if (selected != null && (latitude != 0 || longitude != 0)) {
                        double[] expected = null;
                        if ("wgs84".equals(coordinateType)) expected = new double[]{selected.latitude, selected.longitude};
                        if ("gcj02".equals(coordinateType)) expected = GeoPoint.wgs84ToGcj02(selected.latitude, selected.longitude);
                        if ("bd09ll".equals(coordinateType)) expected = new double[]{row.getDouble("expectedBdLatitude"), row.getDouble("expectedBdLongitude")};
                        if (expected != null) row.put("teacherVsSelectedMetres", distance(latitude, longitude, expected[0], expected[1]));
                    }
                }
            }
            LocationDiagnosticLog.record(row);
        } catch (Exception ignored) { }
    }

    private static Double number(Activity activity, String fieldName) throws ReflectiveOperationException {
        Field field = activity.getClass().getDeclaredField(fieldName);
        if (field.getType() != double.class) return null;
        field.setAccessible(true);
        double value = field.getDouble(activity);
        return Double.isFinite(value) ? value : null;
    }
    private static String coordinateType(Activity activity) {
        try {
            Field field = activity.getClass().getDeclaredField("mLocationClient");
            field.setAccessible(true);
            Object client = field.get(activity);
            if (client == null) return null;
            Object options = client.getClass().getMethod("getLocOption").invoke(client);
            return options != null ? (String) options.getClass().getMethod("getCoorType").invoke(options) : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
    }
    private static double distance(double a,double b,double c,double d) {
        double h = Math.pow(Math.sin(Math.toRadians(c-a)/2),2)
                + Math.cos(Math.toRadians(a))*Math.cos(Math.toRadians(c))*Math.pow(Math.sin(Math.toRadians(d-b)/2),2);
        return 12742017.6*Math.atan2(Math.sqrt(h),Math.sqrt(Math.max(0,1-h)));
    }
}
