package io.virtualapp.clicker;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.List;

import io.virtualapp.BuildConfig;

/** Fixed Lab probe bridge for real service QA without Instrumentation killing its host process. */
public final class ClickerQaReceiver extends BroadcastReceiver {
    private static final String TARGET = "com.kongye.sandboxprobe";
    @Override public void onReceive(Context context, Intent intent) {
        if (!BuildConfig.DEBUG || !context.getPackageName().endsWith(".lab")) { setResultCode(1); return; }
        JSONObject result = new JSONObject();
        try {
            String op = intent.getStringExtra("op");
            if ("use-accessibility".equals(op)) ClickerController.setBackend(context, ClickerBackend.ACCESSIBILITY);
            else if ("use-shizuku".equals(op)) ClickerController.setBackend(context, ClickerBackend.SHIZUKU);
            else if ("enable".equals(op)) ClickerController.setEnabled(context, true);
            else if ("disable".equals(op)) ClickerController.setEnabled(context, false);
            else if ("close".equals(op)) ClickerController.closeControls(context);
            else if ("launch".equals(op) || "return".equals(op)) context.startActivity(new Intent().setComponent(new ComponentName(
                    TARGET, TARGET + ".ClickerProbeActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | ("launch".equals(op) ? Intent.FLAG_ACTIVITY_CLEAR_TASK : Intent.FLAG_ACTIVITY_SINGLE_TOP)));
            else if ("settings".equals(op)) context.startActivity(ClickerController.settingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else if ("accessibility".equals(op)) context.startActivity(ClickerController.accessibilitySettingsIntent(context));
            else if ("acquire".equals(op)) result.put("token", ClickerController.beginLaunch(context, TARGET, ClickerController.USER_NATIVE));
            else if ("prepare".equals(op)) {
                WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
                manager.getDefaultDisplay().getRealMetrics(metrics);
                float density = metrics.density;
                int status = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
                int top = status == 0 ? Math.round(24 * density) : context.getResources().getDimensionPixelSize(status);
                ClickerProfile profile = ClickerController.getCurrentProfile(context).withParameters(100, 3, 0)
                        .withPosition(64 * density, top + 164 * density, metrics.widthPixels, metrics.heightPixels,
                                manager.getDefaultDisplay().getRotation());
                ClickerController.setCurrentProfile(context, profile);
            } else if (!"state".equals(op)) throw new IllegalArgumentException("Unknown fixed probe operation");
            result.put("pid", android.os.Process.myPid());
            result.put("enabled", ClickerController.isEnabled(context));
            result.put("backend", ClickerController.backend(context).name());
            result.put("shizukuRunning", ClickerShizukuBridge.running());
            result.put("shizukuGranted", ClickerShizukuBridge.granted());
            result.put("overlayGranted", android.provider.Settings.canDrawOverlays(context));
            result.put("granted", ClickerController.isBackendAuthorized(context));
            result.put("serviceLabel", ClickerController.serviceLabel(context));
            result.put("connected", ClickerController.isServiceConnected(context));
            result.put("status", ClickerController.statusText(context));
            boolean shizuku = ClickerController.backend(context) == ClickerBackend.SHIZUKU;
            Class<?> runtimeClass = shizuku ? ClickerShizukuService.class : ClickerAccessibilityService.class;
            Field field = ClickerController.class.getDeclaredField(shizuku ? "shizukuConnected" : "connected"); field.setAccessible(true);
            ClickerRuntime service = (ClickerRuntime) field.get(null);
            if (service != null) {
                field = runtimeClass.getDeclaredField("overlay"); field.setAccessible(true);
                ClickerOverlay overlay = (ClickerOverlay) field.get(service);
                result.put("visible", overlay.visible()).put("expanded", overlay.isExpanded());
                field = ClickerOverlay.class.getDeclaredField("start"); field.setAccessible(true);
                android.view.View start = (android.view.View) field.get(overlay);
                result.put("startEnabled", start != null && start.isEnabled());
                result.put("startBounds", viewBounds(start));
                field = ClickerOverlay.class.getDeclaredField("panel"); field.setAccessible(true);
                android.view.View panel = (android.view.View) field.get(overlay);
                result.put("foldBounds", ownButtonBounds(panel, context.getString(io.virtualapp.R.string.kongye_clicker_fold)));
                result.put("closeBounds", ownButtonBounds(panel, context.getString(io.virtualapp.R.string.kongye_clicker_close)));
                ClickerGeometry.Bounds controls = overlay.controlBounds();
                if (controls != null) result.put("bounds", new JSONArray(new double[]{controls.left, controls.top, controls.right, controls.bottom}));
                for (String name : new String[]{"activeToken", "requestedToken", "cancelledToken", "identity"}) {
                    field = runtimeClass.getDeclaredField(name); field.setAccessible(true);
                    result.put(name, String.valueOf(field.get(service)));
                }
                field = ClickerOverlay.class.getDeclaredField("nextWindow"); field.setAccessible(true);
                result.put("createdWindows", field.get(overlay));
                field = ClickerOverlay.class.getDeclaredField("transitioning"); field.setAccessible(true);
                result.put("transitioning", field.get(overlay));
                result.put("pointCount", ClickerController.getCurrentProfile(context).points.size());
                field = runtimeClass.getDeclaredField("lastFrame"); field.setAccessible(true);
                ClickerAccessibilityService.Frame frame = (ClickerAccessibilityService.Frame) field.get(service);
                if (frame != null) result.put("safe", new JSONArray(new double[]{frame.safe.left, frame.safe.top, frame.safe.right, frame.safe.bottom}));
                if (shizuku) {
                    field = ClickerShizukuService.class.getDeclaredField("lastSnapshot"); field.setAccessible(true);
                    ClickerShellWindowSnapshot snapshot = (ClickerShellWindowSnapshot) field.get(service);
                    result.put("keyboardVisible", snapshot != null && snapshot.keyboardVisible);
                    setResultCode(0); setResultData(result.toString()); return;
                }
                field = ClickerAccessibilityService.class.getDeclaredField("keyboardVisible"); field.setAccessible(true);
                result.put("keyboardVisible", field.get(service));
                field = ClickerAccessibilityService.class.getDeclaredField("candidate"); field.setAccessible(true);
                result.put("candidate", String.valueOf(field.get(service)));
                JSONArray windowsJson = new JSONArray();
                List<AccessibilityWindowInfo> windows = ((ClickerAccessibilityService) service).getWindows();
                for (AccessibilityWindowInfo window : windows) {
                    AccessibilityNodeInfo root = window.getRoot();
                    Rect bounds = new Rect(); window.getBoundsInScreen(bounds);
                    JSONObject info = new JSONObject().put("id", window.getId()).put("type", window.getType())
                            .put("active", window.isActive()).put("focused", window.isFocused())
                            .put("package", root == null ? "" : String.valueOf(root.getPackageName()));
                    windowsJson.put(info);
                    if (root != null) root.recycle(); window.recycle();
                }
                result.put("windows", windowsJson);
            }
            setResultCode(0); setResultData(result.toString());
        } catch (Exception failure) {
            setResultCode(1); setResultData(failure.toString());
        }
    }

    private static JSONArray viewBounds(android.view.View view) throws org.json.JSONException {
        if (view == null || !view.isAttachedToWindow() || view.getWidth() == 0 || view.getHeight() == 0) return null;
        int[] position = new int[2]; view.getLocationOnScreen(position);
        return new JSONArray(new int[]{position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight()});
    }

    /** Own panel views only; never inspect the target's view tree or text. */
    private static JSONArray ownButtonBounds(android.view.View view, String label) throws org.json.JSONException {
        if (view == null) return null;
        if (label.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return viewBounds(view);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                JSONArray bounds = ownButtonBounds(group.getChildAt(i), label);
                if (bounds != null) return bounds;
            }
        }
        return null;
    }
}
