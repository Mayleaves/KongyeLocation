package io.virtualapp.ui;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.support.design.widget.BottomSheetBehavior;
import android.support.design.widget.BottomSheetDialog;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.core.InstallStrategy;
import com.lody.virtual.remote.InstallResult;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import io.virtualapp.BuildConfig;
import io.virtualapp.SandboxActivity;
import io.virtualapp.home.AppNames;
import io.virtualapp.settings.KongyeSettingsActivity;

/** Drive the actual host menu, Settings, native IME and BottomSheetDialog on a disposable Lab only. */
public final class BottomSheetFeatureCheck extends Instrumentation {
    private static final String PROBE = "com.kongye.sandboxprobe";
    private int assertions;
    private Context host;
    private Activity owner;
    private String navigation;
    private int oldTheme;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        navigation = args == null ? "navigation" : args.getString("navigation", "navigation");
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        host = getTargetContext();
        if (!host.getPackageName().endsWith(".lab")) {
            result.putString("stream", "FAIL: use a disposable Lab emulator only\n");
            finish(Activity.RESULT_CANCELED, result);
            return;
        }
        oldTheme = UiKit.getThemeMode(host);
        int outcome = Activity.RESULT_CANCELED;
        try {
            prepareFixture();
            for (int mode : new int[]{UiKit.MODE_LIGHT, UiKit.MODE_DARK}) {
                main(() -> UiKit.setThemeMode(host, mode));
                switchGeometry();
                menuAndKeyboard(mode);
                settingsInsets(mode);
            }
            result.putString("stream", "PASS BottomSheetFeatureCheck: " + assertions + " assertions; " + navigation + "\n");
            outcome = Activity.RESULT_OK;
        } catch (Throwable failure) {
            try { screenshot(navigation + "-failure").recycle(); } catch (Throwable ignored) { }
            result.putString("stream", "FAIL BottomSheetFeatureCheck: " + failure + "\n"
                    + android.util.Log.getStackTraceString(failure));
        } finally {
            main(() -> {
                if (owner != null) finishOwner();
                UiKit.setThemeMode(host, oldTheme);
                host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(UiKit.KEY_THEME_MODE, oldTheme).commit();
            });
        }
        finish(outcome, result);
    }

    private void prepareFixture() throws Exception {
        check(host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(UiKit.KEY_FIRST_GUIDE_SHOWN, true).putBoolean(UiKit.KEY_SPLASH_ENABLED, false)
                .putBoolean("media_permission_prompted_v1", true).putBoolean("initial_notification_pending_v1", false)
                .commit(), "Fixture preferences were not saved");
        host.getSharedPreferences("kongye_update_prefs", Context.MODE_PRIVATE).edit()
                .putLong("last_attempt_ms", System.currentTimeMillis())
                .putString("announcement_version", BuildConfig.VERSION_NAME).commit();
        File apk = new File(host.getCacheDir(), "sheet-probe.apk");
        try (InputStream input = host.getAssets().open("probe.apk"); FileOutputStream output = new FileOutputStream(apk)) {
            byte[] buffer = new byte[8192]; int size;
            while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
        }
        if (VirtualCore.get().getInstalledAppInfo(PROBE, 0) == null) {
            InstallResult installed = VirtualCore.get().installPackage(apk.getAbsolutePath(), InstallStrategy.SKIP_DEX_OPT);
            check(installed.isSuccess, "Could not install the disposable menu fixture: " + installed.error);
        }
        if (!VirtualCore.get().isAppInstalledAsUser(0, PROBE)) {
            check(VirtualCore.get().installPackageAsUser(0, PROBE), "Could not enable the menu fixture in user 0");
        }
        AppNames.set(host, PROBE, 0, "菜单示例");
    }

    private void switchGeometry() {
        main(() -> {
            KSwitch control = new KSwitch(host);
            int width = UiKit.dp(host, 320), height = UiKit.dp(host, 64);
            control.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            control.layout(0, 0, width, height);
            for (boolean checked : new boolean[]{false, true}) {
                control.setChecked(checked);
                control.jumpDrawablesToCurrentState();
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                try {
                    Canvas canvas = new Canvas(bitmap); canvas.drawColor(UiKit.BG); control.draw(canvas);
                    Rect track = control.getTrackDrawable().getBounds();
                    Rect thumb = control.getThumbDrawable().getBounds();
                    int cx = thumb.centerX(), cy = thumb.centerY();
                    int firstX = -1, lastX = -1, firstY = -1, lastY = -1;
                    for (int x = track.left; x < track.right; x++) if (white(bitmap.getPixel(x, cy))) {
                        if (firstX == -1) firstX = x; lastX = x;
                    }
                    for (int y = track.top; y < track.bottom; y++) if (white(bitmap.getPixel(cx, y))) {
                        if (firstY == -1) firstY = y; lastY = y;
                    }
                    check(firstX >= 0 && firstY >= 0, "White thumb was not rendered");
                    int minimum = UiKit.dp(host, 3);
                    check(firstY - track.top >= minimum && track.bottom - 1 - lastY >= minimum,
                            "Thumb touches the top/bottom of the track");
                    boolean right = checked != (control.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
                    check((right ? track.right - 1 - lastX : firstX - track.left) >= minimum,
                            "Thumb touches the horizontal end of the track");
                    check(Math.abs((firstY - track.top) - (track.bottom - 1 - lastY)) <= 2,
                            "Thumb vertical padding is not balanced");
                    check(Math.abs(lastX - firstX + 1 - UiKit.dp(host, 24)) <= 3,
                            "Thumb is stretched or larger than its 24dp content size");
                } finally { bitmap.recycle(); }
            }
        });
    }

    private void menuAndKeyboard(int mode) throws Exception {
        String palette = mode == UiKit.MODE_LIGHT ? "light" : "dark";
        owner = startActivitySync(new Intent(host, SandboxActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra("show_probe", true).putExtra("skip_splash", true));
        await(() -> owner.hasWindowFocus() && owner.getWindow().getDecorView()
                .findViewWithTag("app-more:" + PROBE + ":0") != null, "Home menu fixture did not appear");
        main(() -> pauseScenery(owner.getWindow().getDecorView()));
        SystemClock.sleep(250);
        Bitmap before = screenshot(navigation + "-home-" + palette);
        KSheet[] action = new KSheet[1];
        main(() -> owner.getWindow().getDecorView().findViewWithTag("app-more:" + PROBE + ":0").performClick());
        await(() -> {
            action[0] = sheet("appActionSheet");
            if (action[0] == null || !action[0].isShowing()) return false;
            View bottom = dialog(action[0]).findViewById(android.support.design.R.id.design_bottom_sheet);
            return bottom != null && bottom.getHeight() > 0 && Math.abs(bottom.getTranslationY()) < 0.1f;
        }, "Actual app-action bottom sheet never settled");
        main(() -> {
            Dialog current = dialog(action[0]);
            check(current instanceof BottomSheetDialog, "Menu is still a generic floating Dialog");
            View bottom = current.findViewById(android.support.design.R.id.design_bottom_sheet);
            check(BottomSheetBehavior.from(bottom).getState() == BottomSheetBehavior.STATE_EXPANDED,
                    "Menu is not an expanded BottomSheetBehavior");
            int[] where = new int[2]; bottom.getLocationOnScreen(where);
            check(where[0] == 0 && bottom.getWidth() == before.getWidth(), "Sheet has horizontal floating margins");
            check(where[1] + bottom.getHeight() == before.getHeight(), "Sheet does not reach the physical screen bottom");
            check(current.getWindow().getNavigationBarColor() == Color.TRANSPARENT,
                    "Bottom sheet installed an opaque system-navigation strip");
            check(current.getWindow().getAttributes().dimAmount == 0f
                            || (current.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) == 0,
                    "Window-level dim can affect the status bar");
            View scrim = current.findViewById(android.support.design.R.id.touch_outside);
            int[] scrimPosition = new int[2]; scrim.getLocationOnScreen(scrimPosition);
            int status = statusHeight(current.getWindow().getDecorView().getRootWindowInsets());
            check(scrimPosition[1] >= status, "Backdrop scrim covers the system status bar");
            check(!booleanField(bottom.getBackground(), "hasStroke") && booleanField(bottom.getBackground(), "topOnly"),
                    "Sheet still has an all-corner border");
            for (int i = 0; i < action[0].getBody().getChildCount(); i++) {
                View row = action[0].getBody().getChildAt(i);
                check(row.getBackground() != null && !booleanField(row.getBackground(), "hasStroke"),
                        "Action card still has a stroke outline");
            }
        });
        Bitmap after = screenshot(navigation + "-sheet-" + palette);
        try {
            int[] statusHeight = new int[1];
            main(() -> statusHeight[0] = statusHeight(owner.getWindow().getDecorView().getRootWindowInsets()));
            int mismatch = 0;
            for (int x = before.getWidth() * 2 / 5; x < before.getWidth() * 3 / 5; x += 5) {
                for (int y = 2; y < Math.max(3, statusHeight[0] - 3); y += 5) {
                    if (distance(before.getPixel(x, y), after.getPixel(x, y)) > 3) mismatch++;
                }
            }
            check(mismatch == 0, "Menu changed/dimmed the status-bar background: " + mismatch + " samples");
        } finally { before.recycle(); after.recycle(); }
        clickText("重命名");
        KSheet[] rename = new KSheet[1];
        EditText[] input = new EditText[1];
        await(() -> {
            rename[0] = sheet("renameAppSheet");
            if (rename[0] == null || !rename[0].isShowing()) return false;
            input[0] = firstEdit(rename[0].getBody());
            View bottom = dialog(rename[0]).findViewById(android.support.design.R.id.design_bottom_sheet);
            return input[0] != null && input[0].getHeight() > 0 && bottom != null
                    && Math.abs(bottom.getTranslationY()) < 0.1f
                    && dialog(rename[0]).getWindow().getDecorView().hasWindowFocus();
        }, "Rename input did not settle and gain window focus");
        tap(input[0]);
        Dialog renameDialog = dialog(rename[0]);
        await(() -> {
            WindowInsets insets = renameDialog.getWindow().getDecorView().getRootWindowInsets();
            View root = renameDialog.findViewById(android.support.design.R.id.container);
            if (insets == null || imeHeight(renameDialog.getWindow().getDecorView()) <= 0) return false;
            return android.os.Build.VERSION.SDK_INT < 30
                    || root.getPaddingBottom() == insets.getInsets(WindowInsets.Type.ime()).bottom;
        }, "Sheet did not follow the real IME insets");
        SystemClock.sleep(350);
        main(() -> {
            int screen = screenHeight();
            int keyboard = imeHeight(renameDialog.getWindow().getDecorView());
            TextView save = findText(renameDialog.getWindow().getDecorView(), "保存名称");
            Rect visible = new Rect();
            check(save != null && save.getGlobalVisibleRect(visible) && visible.height() == save.getHeight(),
                    "Sticky Save button is clipped by IME");
            check(visible.bottom <= screen - keyboard, "Save button is covered by the keyboard");
        });
        screenshot(navigation + "-ime-" + palette).recycle();
        main(() -> rename[0].dismiss());
        await(() -> owner.hasWindowFocus(), "Home did not regain input focus after closing rename");
        main(() -> owner.getWindow().getDecorView().findViewWithTag("app-more:" + PROBE + ":0").performClick());
        await(() -> {
            action[0] = sheet("appActionSheet");
            if (action[0] == null || !action[0].isShowing()) return false;
            View bottom = dialog(action[0]).findViewById(android.support.design.R.id.design_bottom_sheet);
            return bottom != null && Math.abs(bottom.getTranslationY()) < 0.1f;
        }, "Action sheet did not reopen for the drag check");
        View bottom = dialog(action[0]).findViewById(android.support.design.R.id.design_bottom_sheet);
        dragDown(bottom);
        await(() -> sheet("appActionSheet") == null && owner.hasWindowFocus(),
                "Dragging the sheet handle down did not dismiss a real bottom sheet");
        main(() -> owner.finish());
        owner = null;
    }

    private void settingsInsets(int mode) throws Exception {
        String palette = mode == UiKit.MODE_LIGHT ? "light" : "dark";
        owner = startActivitySync(new Intent(host, KongyeSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        await(() -> owner.hasWindowFocus() && owner.getWindow().getDecorView().findViewWithTag("settings-edge-root") != null,
                "Settings did not appear");
        KSwitch[] control = new KSwitch[1];
        main(() -> control[0] = firstSwitch(owner.getWindow().getDecorView()));
        check(control[0] != null, "Settings has no native switch");
        for (boolean checked : new boolean[]{true, false}) {
            main(() -> control[0].setChecked(checked));
            SystemClock.sleep(300);
            screenshot(navigation + "-settings-" + palette + "-" + (checked ? "on" : "off")).recycle();
        }
        main(() -> {
            View root = owner.getWindow().getDecorView().findViewWithTag("settings-edge-root");
            WindowInsets insets = root.getRootWindowInsets();
            check(owner.getWindow().getNavigationBarColor() == Color.TRANSPARENT, "Settings navigation bar is opaque");
            check(root.getPaddingBottom() == navigationHeight(insets),
                    "Settings does not reserve the real navigation inset");
            View bar = root.findViewWithTag("settings-app-bar");
            int[] before = new int[2]; bar.getLocationOnScreen(before);
            ScrollView scroll = firstScroll(root); scroll.fullScroll(View.FOCUS_DOWN);
            int[] after = new int[2]; bar.getLocationOnScreen(after);
            check(before[1] == after[1], "Settings app bar scrolled with the content");
        });
        SystemClock.sleep(350);
        main(() -> {
            TextView footer = findText(owner.getWindow().getDecorView(), "空叶定位 · v" + BuildConfig.VERSION_NAME);
            Rect visible = new Rect();
            check(footer != null && footer.getGlobalVisibleRect(visible) && visible.height() == footer.getHeight(),
                    "Settings footer is hidden by navigation");
            View root = owner.getWindow().getDecorView().findViewWithTag("settings-edge-root");
            check(visible.bottom <= screenHeight() - root.getPaddingBottom(),
                    "Settings content overlaps system navigation");
        });
        screenshot(navigation + "-settings-bottom-" + palette).recycle();
        main(() -> owner.finish());
        owner = null;
    }

    private void finishOwner() {
        owner.finish();
        owner.overridePendingTransition(0, 0);
    }

    private int screenHeight() {
        android.util.DisplayMetrics display = new android.util.DisplayMetrics();
        ((android.view.WindowManager) host.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(display);
        return display.heightPixels;
    }
    private static int statusHeight(WindowInsets insets) {
        return android.os.Build.VERSION.SDK_INT >= 30 ? insets.getInsets(WindowInsets.Type.statusBars()).top
                : Math.max(insets.getStableInsetTop(), insets.getSystemWindowInsetTop());
    }
    private static int navigationHeight(WindowInsets insets) {
        return android.os.Build.VERSION.SDK_INT >= 30 ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                : insets.getStableInsetBottom();
    }
    private int imeHeight(View view) {
        WindowInsets insets = view.getRootWindowInsets();
        if (insets == null) return 0;
        if (android.os.Build.VERSION.SDK_INT >= 30) return insets.getInsets(WindowInsets.Type.ime()).bottom;
        Rect visible = new Rect(); view.getWindowVisibleDisplayFrame(visible);
        int height = screenHeight() - visible.bottom;
        return height > navigationHeight(insets) + UiKit.dp(host, 80) ? height : 0;
    }

    private Bitmap screenshot(String name) throws Exception {
        Bitmap raw = getUiAutomation().takeScreenshot();
        check(raw != null, "Screenshot failed");
        Bitmap image = raw.copy(Bitmap.Config.ARGB_8888, false); raw.recycle();
        File directory = host.getExternalFilesDir("bottom_sheet_qa");
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) throw new IllegalStateException("No screenshot directory");
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output), "Screenshot compression failed");
        }
        return image;
    }

    private void main(Runnable runnable) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> { try { runnable.run(); } catch (Throwable error) { failure.set(error); } });
        if (failure.get() != null) throw new AssertionError("UI check failed", failure.get());
    }
    private void await(BooleanSupplier condition, String failure) throws Exception {
        long end = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < end) {
            boolean[] matched = new boolean[1]; main(() -> matched[0] = condition.getAsBoolean());
            if (matched[0]) { assertions++; return; }
            SystemClock.sleep(50);
        }
        throw new AssertionError(failure);
    }
    private KSheet sheet(String name) {
        try { Field field = SandboxActivity.class.getDeclaredField(name); field.setAccessible(true); return (KSheet) field.get(owner); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private static Dialog dialog(KSheet sheet) {
        try { Field field = KSheet.class.getDeclaredField("dialog"); field.setAccessible(true); return (Dialog) field.get(sheet); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private static boolean booleanField(Object object, String name) {
        try { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.getBoolean(object); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private void dragDown(View view) {
        int[] where = new int[2]; main(() -> view.getLocationOnScreen(where));
        float x = where[0] + view.getWidth() / 2f;
        float startY = where[1] + UiKit.dp(host, 12);
        float endY = screenHeight() - UiKit.dp(host, 20);
        long time = SystemClock.uptimeMillis();
        for (int step = 0; step <= 12; step++) {
            int action = step == 0 ? MotionEvent.ACTION_DOWN : step == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            float y = startY + (endY - startY) * step / 12f;
            MotionEvent event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { check(getUiAutomation().injectInputEvent(event, true), "Sheet drag input failed"); }
            finally { event.recycle(); }
            SystemClock.sleep(15);
        }
    }

    private void tap(View view) {
        int[] where = new int[2]; main(() -> view.getLocationOnScreen(where));
        float x = where[0] + view.getWidth() / 2f, y = where[1] + view.getHeight() / 2f;
        long time = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { check(getUiAutomation().injectInputEvent(event, true), "Input tap failed"); }
            finally { event.recycle(); }
        }
    }
    private void clickText(String text) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) throw new AssertionError("No active window");
        try {
            for (AccessibilityNodeInfo found : root.findAccessibilityNodeInfosByText(text)) {
                try {
                    if (!text.contentEquals(found.getText())) continue;
                    AccessibilityNodeInfo clickable = found;
                    while (clickable != null && !clickable.isClickable()) {
                        AccessibilityNodeInfo parent = clickable.getParent();
                        if (clickable != found) clickable.recycle();
                        clickable = parent;
                    }
                    if (clickable != null) {
                        boolean clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        if (clickable != found) clickable.recycle();
                        check(clicked, "Menu action not clickable"); return;
                    }
                } finally { found.recycle(); }
            }
            throw new AssertionError("Missing action: " + text);
        } finally { root.recycle(); }
    }
    private static void pauseScenery(View view) {
        if (view instanceof WildBannerView) ((WildBannerView) view).setAnimationPaused(true);
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) pauseScenery(((ViewGroup) view).getChildAt(i));
    }
    private static KSwitch firstSwitch(View view) {
        if (view instanceof KSwitch) return (KSwitch) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            KSwitch result = firstSwitch(((ViewGroup) view).getChildAt(i)); if (result != null) return result;
        }
        return null;
    }
    private static EditText firstEdit(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            EditText result = firstEdit(((ViewGroup) view).getChildAt(i)); if (result != null) return result;
        }
        return null;
    }
    private static ScrollView firstScroll(View view) {
        if (view instanceof ScrollView) return (ScrollView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            ScrollView result = firstScroll(((ViewGroup) view).getChildAt(i)); if (result != null) return result;
        }
        return null;
    }
    private static TextView findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            TextView result = findText(((ViewGroup) view).getChildAt(i), text); if (result != null) return result;
        }
        return null;
    }
    private static boolean white(int color) { return Color.red(color) > 245 && Color.green(color) > 245 && Color.blue(color) > 245; }
    private static int distance(int a, int b) { return Math.max(Math.abs(Color.red(a) - Color.red(b)), Math.max(Math.abs(Color.green(a) - Color.green(b)), Math.abs(Color.blue(a) - Color.blue(b)))); }
    private void check(boolean success, String failure) { assertions++; if (!success) throw new AssertionError(failure); }
}
