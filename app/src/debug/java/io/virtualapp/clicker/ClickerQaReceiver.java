package io.virtualapp.clicker;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.TextView;

import com.lody.virtual.client.core.InstallStrategy;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.os.VUserInfo;
import com.lody.virtual.os.VUserManager;
import com.lody.virtual.remote.InstallResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.List;

import io.virtualapp.BuildConfig;

/** Fixed Lab probe bridge for real service QA without Instrumentation killing its host process. */
public final class ClickerQaReceiver extends BroadcastReceiver {
    private static final String TARGET = "com.kongye.sandboxprobe";
    @Override public void onReceive(Context context, Intent intent) {
        if (!BuildConfig.DEBUG || !context.getPackageName().endsWith(".lab")) { setResultCode(1); return; }
        final String requestedOp = intent.getStringExtra("op");
        if ("prepare-guest".equals(requestedOp)) {
            final PendingResult pending = goAsync();
            final Context host = context.getApplicationContext();
            new Thread(() -> {
                JSONObject guest = new JSONObject();
                try {
                    prepareGuest(host, guest);
                    pending.setResultCode(0);
                    pending.setResultData(guest.toString());
                } catch (Throwable failure) {
                    pending.setResultCode(1);
                    try { guest.put("error", failure.toString()); } catch (Exception ignored) { }
                    pending.setResultData(guest.toString());
                } finally { pending.finish(); }
            }, "clicker-guest-fixture").start();
            return;
        }
        JSONObject result = new JSONObject();
        try {
            String op = requestedOp;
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
                ClickerProfile profile = ClickerProfile.defaults().withParameters(1, 100, 3, 0)
                        .withPosition(64 * density, top + 164 * density, metrics.widthPixels, metrics.heightPixels,
                                manager.getDefaultDisplay().getRotation());
                ClickerController.setCurrentProfile(context, profile);
            } else if ("prepare-two".equals(op)) {
                WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
                manager.getDefaultDisplay().getRealMetrics(metrics);
                float density = metrics.density;
                int status = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
                int top = status == 0 ? Math.round(24 * density) : context.getResources().getDimensionPixelSize(status);
                int rotation = manager.getDefaultDisplay().getRotation();
                ClickerProfile profile = ClickerProfile.defaults().withParameters(1, 100, 4, 0)
                        .withPosition(64 * density, top + 164 * density, metrics.widthPixels, metrics.heightPixels, rotation)
                        .withAddedPoint(224 * density, top + 164 * density, metrics.widthPixels, metrics.heightPixels, rotation);
                ClickerController.setCurrentProfile(context, profile);
            } else if ("prepare-speed".equals(op) || "prepare-speed-baseline".equals(op)
                    || "prepare-speed-unlimited".equals(op)) {
                WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
                manager.getDefaultDisplay().getRealMetrics(metrics);
                float density = metrics.density;
                int status = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
                int top = status == 0 ? Math.round(24 * density) : context.getResources().getDimensionPixelSize(status);
                ClickerProfile profile = ClickerProfile.defaults().withClickCount("prepare-speed-unlimited".equals(op) ? 0 : 40)
                        .withPosition(64 * density, top + 164 * density, metrics.widthPixels, metrics.heightPixels,
                                manager.getDefaultDisplay().getRotation());
                if ("prepare-speed-baseline".equals(op)) profile = profile.withParameters(1, 100, 40, 0);
                ClickerController.setCurrentProfile(context, profile);
            } else if (!"state".equals(op)) throw new IllegalArgumentException("Unknown fixed probe operation");
            result.put("pid", android.os.Process.myPid());
            result.put("enabled", ClickerController.isEnabled(context));
            result.put("backend", ClickerController.backend(context).name());
            result.put("shizukuRunning", ClickerShizukuBridge.running());
            result.put("shizukuGranted", ClickerShizukuBridge.granted());
            result.put("inputCapabilities", ClickerShizukuBridge.inputCapabilities());
            result.put("metadataDirect", ClickerShizukuBridge.metadataDirect());
            result.put("overlayGranted", android.provider.Settings.canDrawOverlays(context));
            result.put("granted", ClickerController.isBackendAuthorized(context));
            result.put("serviceLabel", ClickerController.serviceLabel(context));
            result.put("connected", ClickerController.isServiceConnected(context));
            result.put("status", ClickerController.statusText(context));
            ClickerAppearance appearance = new ClickerStore(context).appearance();
            result.put("appearanceSurface", appearance.surface.key).put("appearanceAccent", appearance.accent.key);
            collectSettingsActivity(result);
            boolean shizuku = ClickerController.backend(context) == ClickerBackend.SHIZUKU;
            Class<?> runtimeClass = shizuku ? ClickerShizukuService.class : ClickerAccessibilityService.class;
            Field field = ClickerController.class.getDeclaredField(shizuku ? "shizukuConnected" : "connected"); field.setAccessible(true);
            ClickerRuntime service = (ClickerRuntime) field.get(null);
            if (service != null) {
                field = runtimeClass.getDeclaredField("overlay"); field.setAccessible(true);
                ClickerOverlay overlay = (ClickerOverlay) field.get(service);
                result.put("visible", overlay.visible()).put("expanded", overlay.isExpanded());
                field = ClickerOverlay.class.getDeclaredField("settingsOpen"); field.setAccessible(true);
                result.put("settingsOpen", field.getBoolean(overlay));
                field = ClickerOverlay.class.getDeclaredField("selectedPoint"); field.setAccessible(true);
                result.put("selectedPoint", field.getInt(overlay));
                field = ClickerOverlay.class.getDeclaredField("markerWindowTransitions"); field.setAccessible(true);
                result.put("markerWindowTransitions", field.getInt(overlay));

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
                ClickerProfile currentProfile = ClickerController.getCurrentProfile(context);
                JSONArray pointsJson = new JSONArray();
                for (ClickerPoint point : currentProfile.points) {
                    pointsJson.put(new JSONObject().put("x", point.x).put("y", point.y)
                            .put("pressDurationMs", currentProfile.effectivePressDurationMs(point))
                            .put("intervalMs", currentProfile.effectiveIntervalMs(point))
                            .put("offsetRadiusPx", currentProfile.effectiveOffsetRadiusPx(point))
                            .put("ownParameters", point.hasOwnParameters())
                            .put("ownPressDurationMs", point.pressDurationMs == null ? JSONObject.NULL : point.pressDurationMs)
                            .put("ownIntervalMs", point.intervalMs == null ? JSONObject.NULL : point.intervalMs)
                            .put("ownOffsetRadiusPx", point.offsetRadiusPx == null ? JSONObject.NULL : point.offsetRadiusPx));
                }
                result.put("points", pointsJson);
                result.put("pressDurationMs", currentProfile.pressDurationMs);
                result.put("intervalMs", currentProfile.intervalMs);
                result.put("offsetRadiusPx", currentProfile.offsetRadiusPx);
                result.put("clickCount", currentProfile.clickCount);
                result.put("profileName", currentProfile.name);
                result.put("profileId", currentProfile.id);
                JSONArray profilesJson = new JSONArray();
                for (ClickerProfile savedProfile : ClickerController.getProfiles(context)) {
                    JSONArray savedPoints = new JSONArray();
                    for (ClickerPoint point : savedProfile.points) {
                        savedPoints.put(new JSONObject().put("x", point.x).put("y", point.y)
                                .put("pressDurationMs", savedProfile.effectivePressDurationMs(point))
                                .put("intervalMs", savedProfile.effectiveIntervalMs(point))
                                .put("offsetRadiusPx", savedProfile.effectiveOffsetRadiusPx(point))
                                .put("ownParameters", point.hasOwnParameters()));
                    }
                    profilesJson.put(new JSONObject().put("id", savedProfile.id).put("name", savedProfile.name)
                            .put("pressDurationMs", savedProfile.pressDurationMs).put("intervalMs", savedProfile.intervalMs)
                            .put("clickCount", savedProfile.clickCount).put("offsetRadiusPx", savedProfile.offsetRadiusPx)
                            .put("points", savedPoints));
                }
                result.put("profiles", profilesJson);
                result.put("addBounds", ownButtonBounds(panel, context.getString(io.virtualapp.R.string.kongye_clicker_add_point)));
                result.put("removeBounds", ownButtonBounds(panel, context.getString(io.virtualapp.R.string.kongye_clicker_remove_point)));
                result.put("settingsBounds", ownButtonBounds(panel, context.getString(io.virtualapp.R.string.kongye_clicker_configure)));
                JSONArray panelViews = new JSONArray();
                collectOwnViews(panel, panelViews);
                result.put("panelViews", panelViews);
                field = ClickerOverlay.class.getDeclaredField("addPoint"); field.setAccessible(true);
                View addPoint = (View) field.get(overlay);
                result.put("addEnabled", addPoint != null && addPoint.isEnabled());
                field = ClickerOverlay.class.getDeclaredField("removePoint"); field.setAccessible(true);
                View removePoint = (View) field.get(overlay);
                result.put("removeEnabled", removePoint != null && removePoint.isEnabled());
                result.put("panelPose", pose(panel));
                field = ClickerOverlay.class.getDeclaredField("bubble"); field.setAccessible(true);
                View bubble = (View) field.get(overlay);
                result.put("bubblePose", pose(bubble));
                field = ClickerOverlay.class.getDeclaredField("bubbleGlyph"); field.setAccessible(true);
                View capsuleGlyph = (View) field.get(overlay);
                if (capsuleGlyph != null && capsuleGlyph.isAttachedToWindow() && capsuleGlyph.getWidth() > 0) {
                    int[] position = new int[2]; capsuleGlyph.getLocationOnScreen(position);
                    ClickerGeometry.Bounds capsule = ClickerDock.capsule(capsuleGlyph.getWidth());
                    result.put("capsuleBounds", new JSONArray(new double[]{position[0] + capsule.left,
                            position[1] + capsule.top, position[0] + capsule.right, position[1] + capsule.bottom}));
                }
                field = ClickerOverlay.class.getDeclaredField("markers"); field.setAccessible(true);
                List<?> markerList = (List<?>) field.get(overlay);
                JSONArray markersJson = new JSONArray();
                JSONArray markerStatesJson = new JSONArray();
                boolean anyMarkerAnimating = false;
                for (Object marker : markerList) {
                    Field rootField = marker.getClass().getDeclaredField("root"); rootField.setAccessible(true);
                    View markerRoot = (View) rootField.get(marker);
                    markersJson.put(viewBounds(markerRoot));
                    Field interceptedField = marker.getClass().getDeclaredField("interceptedInputs"); interceptedField.setAccessible(true);
                    Field glyphField = marker.getClass().getDeclaredField("glyph"); glyphField.setAccessible(true);
                    Object glyph = glyphField.get(marker);
                    Field selectionField = glyph.getClass().getDeclaredField("selection"); selectionField.setAccessible(true);
                    Field appearField = glyph.getClass().getDeclaredField("appear"); appearField.setAccessible(true);
                    Field exitField = glyph.getClass().getDeclaredField("exitProgress"); exitField.setAccessible(true);
                    Field numberField = glyph.getClass().getDeclaredField("number"); numberField.setAccessible(true);
                    java.lang.reflect.Method animating = glyph.getClass().getDeclaredMethod("isAnimating"); animating.setAccessible(true);
                    boolean markerAnimating = (Boolean) animating.invoke(glyph);
                    anyMarkerAnimating |= markerAnimating;
                    markerStatesJson.put(new JSONObject().put("bounds", viewBounds(markerRoot))
                            .put("interceptedInputs", interceptedField.getInt(marker))
                            .put("selection", selectionField.getFloat(glyph)).put("appear", appearField.getFloat(glyph))
                            .put("exit", exitField.getFloat(glyph)).put("number", numberField.getInt(glyph))
                            .put("animating", markerAnimating));
                }
                result.put("markers", markersJson);
                result.put("markerStates", markerStatesJson);
                result.put("markerAnimating", anyMarkerAnimating);
                field = ClickerOverlay.class.getDeclaredField("settings"); field.setAccessible(true);
                View settingsView = (View) field.get(overlay);
                result.put("settingsWindowBounds", viewBounds(settingsView));
                JSONArray settingsViews = new JSONArray();
                collectOwnViews(settingsView, settingsViews);
                result.put("settingsViews", settingsViews);
                try {
                    field = runtimeClass.getDeclaredField("scheduler"); field.setAccessible(true);
                    ClickerScheduler scheduler = (ClickerScheduler) field.get(service);
                    if (scheduler != null) {
                        result.put("running", scheduler.isRunning()).put("inFlight", scheduler.hasInFlight())
                                .put("completed", scheduler.completedCount());
                    }
                } catch (NoSuchFieldException ignored) { }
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

    /** Debug-only observation of this host's own settings Activity and sheet, never the target UI. */
    private static void collectSettingsActivity(JSONObject result) {
        try {
            Class<?> threadClass = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method current = threadClass.getDeclaredMethod("currentActivityThread");
            current.setAccessible(true);
            Object thread = current.invoke(null);
            Field activitiesField = threadClass.getDeclaredField("mActivities");
            activitiesField.setAccessible(true);
            Object records = activitiesField.get(thread);
            if (!(records instanceof java.util.Map)) return;
            for (Object record : ((java.util.Map<?, ?>) records).values()) {
                Field activityField = record.getClass().getDeclaredField("activity");
                activityField.setAccessible(true);
                Object activity = activityField.get(record);
                if (!(activity instanceof ClickerSettingsActivity)) continue;
                ClickerSettingsActivity settings = (ClickerSettingsActivity) activity;
                if (settings.isFinishing() || settings.isDestroyed() || !settings.getWindow().getDecorView().isShown()) continue;
                Field transition = ClickerSettingsActivity.class.getDeclaredField("pageTransitioning");
                transition.setAccessible(true);
                Field progress = ClickerSettingsActivity.class.getDeclaredField("pageTransitionProgress");
                progress.setAccessible(true);
                result.put("settingsActivityVisible", true).put("settingsPageTransitioning", transition.getBoolean(settings))
                        .put("settingsPageTransitionProgress", progress.getFloat(settings));
                JSONArray views = new JSONArray();
                collectOwnViews(settings.getWindow().getDecorView(), views, true);
                Field sheetField = ClickerSettingsActivity.class.getDeclaredField("activeSheet");
                sheetField.setAccessible(true);
                Object sheet = sheetField.get(settings);
                if (sheet instanceof io.virtualapp.ui.KSheet) {
                    View body = ((io.virtualapp.ui.KSheet) sheet).getBody();
                    if (body != null) collectOwnViews(body.getRootView(), views, true);
                }
                result.put("settingsActivityViews", views);
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException | org.json.JSONException unavailable) {
            try { result.put("settingsActivityProbeError", unavailable.getClass().getSimpleName()); }
            catch (org.json.JSONException ignored) { }
        }
    }

    private static JSONObject pose(View view) throws org.json.JSONException {
        if (view == null || !view.isAttachedToWindow()) return null;
        return new JSONObject().put("alpha", view.getAlpha()).put("scale", view.getScaleX())
                .put("translationY", view.getTranslationY()).put("width", view.getWidth()).put("height", view.getHeight());
    }

    private static void prepareGuest(Context context, JSONObject result) throws Exception {
        if (!VirtualCore.get().isStartup()) throw new IllegalStateException("VirtualCore not started");
        if (!context.getPackageName().endsWith(".lab")) throw new IllegalStateException("Not lab build");
        String dedicated = "连点器测试";
        List<VUserInfo> users = VUserManager.get().getUsers();
        if (users != null) {
            for (VUserInfo user : users) {
                if (user.id <= 0 || !dedicated.equals(user.name)) continue;
                if (VirtualCore.get().isAppInstalledAsUser(user.id, TARGET)
                        && !VirtualCore.get().uninstallPackageAsUser(TARGET, user.id)) {
                    throw new IllegalStateException("Could not remove old dedicated guest fixture");
                }
                if (!VUserManager.get().removeUser(user.id)) {
                    throw new IllegalStateException("Could not remove old dedicated guest user");
                }
            }
        }
        VUserInfo created = VUserManager.get().createUser(dedicated, 0);
        if (created == null || created.id <= 0) throw new IllegalStateException("Could not create dedicated guest user");
        File apk = new File(context.getCacheDir(), "clicker-guest-probe.apk");
        try (InputStream input = context.getAssets().open("probe.apk");
             FileOutputStream output = new FileOutputStream(apk)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        }
        try {
            InstallResult installed = VirtualCore.get().installPackage(apk.getAbsolutePath(),
                    InstallStrategy.UPDATE_IF_EXIST | InstallStrategy.SKIP_DEX_OPT);
            if (installed == null || !installed.isSuccess) {
                throw new IllegalStateException("Probe install failed: " + (installed == null ? "null" : installed.error));
            }
        } finally {
            if (!apk.delete()) apk.deleteOnExit();
        }
        if (!VirtualCore.get().installPackageAsUser(created.id, TARGET)) {
            throw new IllegalStateException("Could not install fixed probe into dedicated guest user");
        }
        result.put("guestUserId", created.id).put("guestUser", created.name);
    }

    private static void collectOwnViews(View view, JSONArray out) throws org.json.JSONException {
        collectOwnViews(view, out, false);
    }

    private static void collectOwnViews(View view, JSONArray out, boolean includeText) throws org.json.JSONException {
        if (view == null || !view.isShown()) return;
        CharSequence description = view.getContentDescription();
        if (includeText && (description == null || description.length() == 0) && view instanceof TextView) {
            description = ((TextView) view).getText();
        }
        if (description != null && description.length() > 0) {
            JSONObject item = new JSONObject().put("desc", description.toString())
                    .put("bounds", viewBounds(view)).put("enabled", view.isEnabled())
                    .put("selected", view.isSelected());
            if (view instanceof TextView) item.put("text", ((TextView) view).getText().toString());
            out.put(item);
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectOwnViews(group.getChildAt(i), out, includeText);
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
