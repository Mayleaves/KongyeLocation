package io.virtualapp.update;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import io.virtualapp.BuildConfig;
import io.virtualapp.SandboxActivity;
import io.virtualapp.backup.BackupManager;
import io.virtualapp.settings.KongyeSettingsActivity;
import io.virtualapp.ui.UiKit;

/** Runs only on a disposable lab installation, never the user's production app. */
public final class StartupUpdateFeatureCheck extends Instrumentation {
    private Context host;
    private int assertions;
    private Activity owner;
    private Dialog dialog;
    private Bundle arguments;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        this.arguments = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            host = getTargetContext();
            check(host.getPackageName().endsWith(".lab"), "Refusing to touch the production installation");
            host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(UiKit.KEY_FIRST_GUIDE_SHOWN, true)
                    .putBoolean("media_permission_prompted_v1", true).apply();
            host.getSharedPreferences("kongye_update_prefs", Context.MODE_PRIVATE).edit()
                    .putLong("last_attempt_ms", System.currentTimeMillis())
                    .putString("announcement_version", BuildConfig.VERSION_NAME).apply();
            if (arguments != null && arguments.containsKey("launchTheme")) {
                int mode = "light".equals(arguments.getString("launchTheme")) ? UiKit.MODE_LIGHT : UiKit.MODE_DARK;
                runOnMainSync(() -> UiKit.setThemeMode(host, mode));
                boolean splash = "true".equals(arguments.getString("launchSplash"));
                UiKit.setSplashEnabled(host, splash);
                // Instrumentation finish may stop the process immediately; persist the recording fixture first.
                check(host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(UiKit.KEY_THEME_MODE, mode).putBoolean(UiKit.KEY_SPLASH_ENABLED, splash).commit(),
                        "Recording setup did not persist its appearance preferences");
                result.putString("stream", "PASS disposable launch-frame setup\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            splashSettingsAndTiming();
            backup();
            parsing();
            smoothDialogResize();
            updateStatesAndCancellation();
            deadlineAndActiveCallCancellation();
            themeAndPermissionDetails();
            menuEdgesAndShortcutWarning();
            launchWindowThemes();
            announcements();
            offlineCheck();
            result.putString("stream", "\nPASS StartupUpdateFeatureCheck: " + assertions + " assertions\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            try { screenshot("startup-update-failure.png"); } catch (Exception ignored) { }
            result.putString("stream", "\nFAIL StartupUpdateFeatureCheck after " + assertions + ": " + error + "\n");
            result.putString("stack", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (owner != null) runOnMainSync(() -> { UpdateDialogHelper.dismissFor(owner); owner.finish(); });
        }
    }

    private void splashSettingsAndTiming() throws Exception {
        check(UiKit.isSplashEnabled(host), "Splash preference must default to enabled");
        owner = open(KongyeSettingsActivity.class);
        AccessibilityNodeInfo toggle = waitNode("开屏动画", false);
        try { check(toggle.isChecked(), "Settings switch was not enabled by default"); }
        finally { toggle.recycle(); }
        click("开屏动画");
        await(() -> !UiKit.isSplashEnabled(host), "Settings did not save disabled splash");
        closeOwner();
        long noAnimationStart = SystemClock.uptimeMillis();
        owner = open(SandboxActivity.class);
        await(() -> has("添加应用", false), "Home was not visible with splash disabled");
        long noAnimation = SystemClock.uptimeMillis() - noAnimationStart;
        check(!has("空叶定位时空任意门启动画面", true), "Disabled splash still covered the home page");
        closeOwner();
        owner = open(KongyeSettingsActivity.class);
        toggle = waitNode("开屏动画", false);
        try { check(!toggle.isChecked(), "Disabled choice was not retained after reopening settings"); }
        finally { toggle.recycle(); }
        click("开屏动画");
        await(() -> UiKit.isSplashEnabled(host), "Splash could not be re-enabled");
        closeOwner();
        long withAnimationStart = SystemClock.uptimeMillis();
        owner = open(SandboxActivity.class);
        await(() -> has("空叶定位时空任意门启动画面", true), "Re-enabled splash did not appear");
        await(() -> !has("空叶定位时空任意门启动画面", true) && has("添加应用", false), "Splash did not finish into home");
        long withAnimation = SystemClock.uptimeMillis() - withAnimationStart;
        status("warm Activity launch: splash off=" + noAnimation + "ms; splash on=" + withAnimation + "ms (not a cold-process benchmark)");
        closeOwner();
        UiKit.setSplashEnabled(host, false);
    }

    private void backup() throws Exception {
        JSONObject archive = new JSONObject(BackupManager.exportBackupJson(host));
        check(!archive.getBoolean("splashEnabled"), "Backup lost the disabled preference");
        UiKit.setSplashEnabled(host, true);
        BackupManager.importBackupJson(host, archive.toString());
        check(!UiKit.isSplashEnabled(host), "Backup restore did not restore splash setting");
        archive.remove("splashEnabled");
        BackupManager.importBackupJson(host, archive.toString());
        check(!UiKit.isSplashEnabled(host), "An older backup erased the explicit preference");
        archive.put("splashEnabled", "wrong type");
        try {
            BackupManager.importBackupJson(host, archive.toString());
            throw new AssertionError("Malformed splash backup was accepted");
        } catch (org.json.JSONException expected) { assertions++; }
        check(!UiKit.isSplashEnabled(host), "Malformed backup changed the preference");
        status("default, settings persistence, enabled/disabled launch and compatible backup passed");
    }

    private void parsing() throws Exception {
        Method parse = AppUpdateManager.class.getDeclaredMethod("parseReleaseJson", JSONObject.class);
        parse.setAccessible(true);
        JSONObject release = new JSONObject();
        release.put("tag_name", "v99.0.0");
        release.put("name", "Fixture release");
        release.put("body", "### 新功能\n- **公告**：可阅读的说明。");
        release.put("published_at", "2027-01-01T00:00:00Z");
        release.put("html_url", AppUpdateManager.RELEASES_PAGE_URL);
        AppUpdateManager.ReleaseInfo parsed = (AppUpdateManager.ReleaseInfo) parse.invoke(null, release);
        check(parsed != null && parsed.versionName.equals("99.0.0"), "Valid GitHub release did not parse");
        check(parsed.body.contains("公告"), "GitHub release notes were discarded");
        release.put("draft", true);
        check(parse.invoke(null, release) == null, "Draft offered as an update");
        release.put("draft", false).put("prerelease", true);
        check(parse.invoke(null, release) == null, "Prerelease offered as a stable update");
        check(parse.invoke(null, new JSONObject("{\"message\":\"API rate limit\"}")) == null,
                "Error response was treated as a version");
        status("valid release, draft, prerelease and malformed-response decisions passed");
    }

    private void smoothDialogResize() throws Exception {
        owner = open(KongyeSettingsActivity.class);
        AppUpdateManager.CheckHandle[] check = new AppUpdateManager.CheckHandle[1];
        runOnMainSync(() -> dialog = UpdateDialogHelper.showDialog(owner, null, null, false,
                (context, callback) -> check[0] = new AppUpdateManager.CheckHandle(callback)));
        waitForIdleSync();
        SystemClock.sleep(300);
        java.util.List<Integer> heights = new java.util.ArrayList<>();
        java.util.concurrent.CountDownLatch sampled = new java.util.concurrent.CountDownLatch(1);
        android.view.View[] card = new android.view.View[1];
        runOnMainSync(() -> {
            card[0] = findView(dialog.getWindow().getDecorView(), "更新说明，可上下滑动").getParent() instanceof android.view.View
                    ? (android.view.View) findView(dialog.getWindow().getDecorView(), "更新说明，可上下滑动").getParent() : null;
            heights.add(card[0].getHeight());
            long started = SystemClock.uptimeMillis();
            card[0].postOnAnimation(new Runnable() {
                @Override public void run() {
                    heights.add(card[0].getHeight());
                    if (SystemClock.uptimeMillis() - started < 700) card[0].postOnAnimation(this);
                    else sampled.countDown();
                }
            });
        });
        StringBuilder longNote = new StringBuilder();
        for (int i = 0; i < 12; i++) longNote.append("版本更新说明：这是用来检查弹窗布局过渡的测试文字。\n");
        check[0].complete(info("99.0.0", longNote.toString(), true), null);
        check(sampled.await(3, java.util.concurrent.TimeUnit.SECONDS), "Dialog geometry sampling did not finish");
        int before = heights.get(0), after = heights.get(heights.size() - 1);
        java.util.Set<Integer> intermediate = new java.util.HashSet<>();
        for (int height : heights) if (height > Math.min(before, after) + 1 && height < Math.max(before, after) - 1) intermediate.add(height);
        check(Math.abs(after - before) > 20, "Resize fixture did not change dialog height");
        check(intermediate.size() >= 3, "Update dialog jumped from " + before + " to " + after
                + " without intermediate frames: " + heights);
        runOnMainSync(() -> dialog.dismiss());
        closeOwner();
        status("update dialog resize produced " + intermediate.size() + " intermediate frame heights");
    }

    private android.view.View findView(android.view.View view, String description) {
        if (description.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View found = findView(group.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void updateStatesAndCancellation() throws Exception {
        owner = open(KongyeSettingsActivity.class);
        AtomicInteger callbacks = new AtomicInteger();
        AtomicInteger requests = new AtomicInteger();
        AppUpdateManager.CheckHandle[] handle = new AppUpdateManager.CheckHandle[1];
        UpdateDialogHelper.CheckAction checker = (context, callback) -> {
            requests.incrementAndGet();
            handle[0] = new AppUpdateManager.CheckHandle(callback);
            return handle[0];
        };
        runOnMainSync(() -> dialog = UpdateDialogHelper.showDialog(owner, null,
                (latest, error) -> callbacks.incrementAndGet(), false, checker));
        await(() -> has("正在检查更新", false), "Checking state was not shown");
        runOnMainSync(() -> check(UpdateDialogHelper.showDialog(owner, null, null, false, checker) == dialog,
                "Repeated tap opened a duplicate update dialog"));
        check(requests.get() == 1, "Repeated tap started another network operation");
        handle[0].complete(null, "测试：无法连接 GitHub，请检查网络后重试");
        await(() -> has("检查更新失败", false) && has("重试", false), "Failure feedback or retry was missing");
        screenshot("update-failure-dark.png");
        click("重试");
        await(() -> requests.get() == 2 && has("正在检查更新", false), "Retry did not start a fresh check");
        AppUpdateManager.ReleaseInfo newer = info("99.0.0", "### 新功能\n- **示例**：更新说明。", true);
        handle[0].complete(newer, null);
        await(() -> has("发现新版本 v99.0.0", false) && has("查看正式版", false), "Update state or lab safety was missing");
        check(!AppUpdateManager.canInstallRelease(host), "Lab app can overwrite the production release");
        screenshot("update-available-dark.png");
        runOnMainSync(() -> UpdateDialogHelper.dismissFor(owner));
        check(callbacks.get() == 2, "Completed checks emitted duplicate callbacks");

        runOnMainSync(() -> dialog = UpdateDialogHelper.showDialog(owner, null,
                (latest, error) -> callbacks.incrementAndGet(), false, checker));
        AppUpdateManager.CheckHandle cancelled = handle[0];
        runOnMainSync(() -> dialog.dismiss());
        waitForIdleSync();
        int cancellationCallbacks = callbacks.get();
        cancelled.complete(newer, null);
        waitForIdleSync();
        check(cancelled.isFinished() && callbacks.get() == cancellationCallbacks,
                "Cancelled check delivered a late result");
        check(!has("发现新版本 v99.0.0", false), "Closing a dialog allowed it to reopen from a late response");
        closeOwner();
        UiKit.setThemeMode(host, UiKit.MODE_LIGHT);
        owner = open(KongyeSettingsActivity.class);
        runOnMainSync(() -> dialog = UpdateDialogHelper.showDialog(owner, info(BuildConfig.VERSION_NAME, "当前版本说明", true),
                null, false, checker));
        await(() -> has("当前已是最新版本", false) && has("知道了", false), "Current-version success feedback was missing");
        screenshot("update-current-light.png");
        runOnMainSync(() -> dialog.dismiss());
        runOnMainSync(() -> dialog = UpdateDialogHelper.showDialog(owner, info("0.0.1", "较旧版本说明", true),
                null, false, checker));
        await(() -> has("当前是本地测试版本", false), "Older published version was mislabeled as an update");
        runOnMainSync(() -> dialog.dismiss());
        status("checking, duplicate prevention, failure/retry, update, current, ahead and cancellation passed");
    }

    private void deadlineAndActiveCallCancellation() throws Exception {
        AtomicInteger callbacks = new AtomicInteger();
        AppUpdateManager.CheckHandle handle = new AppUpdateManager.CheckHandle((release, error) -> {
            check(release == null && error.contains("超时"), "Deadline did not report timeout feedback");
            callbacks.incrementAndGet();
        });
        okhttp3.Call call = new okhttp3.OkHttpClient().newCall(new okhttp3.Request.Builder()
                .url("http://127.0.0.1/never-executed").build());
        handle.attach(call);
        handle.begin();
        java.lang.reflect.Field timeout = AppUpdateManager.CheckHandle.class.getDeclaredField("timeout");
        timeout.setAccessible(true);
        runOnMainSync((Runnable) timeout.get(handle));
        await(() -> callbacks.get() == 1, "Deadline never completed the check");
        check(call.isCanceled() && handle.isFinished(), "Deadline did not cancel its active call");
        handle.complete(info("99.0.0", "late response", true), null);
        waitForIdleSync();
        check(callbacks.get() == 1, "A late response delivered after the deadline");
        status("deadline cancels the active call and ignores late completion; no fixture request was executed");
    }

    private void themeAndPermissionDetails() throws Exception {
        click("暗色");
        await(() -> owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) != null,
                "Theme switch did not draw an old-frame reveal overlay");
        check(!owner.isDestroyed(), "Theme switch recreated its Activity");
        screenshot("theme-reveal-dark.png");
        await(() -> owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) == null,
                "Theme reveal retained its drawing layer");
        check(UiKit.getThemeMode(host) == UiKit.MODE_DARK, "Theme preference did not commit");
        click("亮色");
        await(() -> owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) != null,
                "Reverse theme switch had no reveal");
        await(() -> owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) == null,
                "Reverse theme reveal did not finish");
        check(!owner.isDestroyed() && UiKit.getThemeMode(host) == UiKit.MODE_LIGHT, "Reverse switch changed Activity identity");
        try {
            getUiAutomation().setAnimationScale(0f);
            await(() -> !android.animation.ValueAnimator.areAnimatorsEnabled(), "System reduced-motion state did not apply");
            click("暗色");
            waitForIdleSync();
            check(owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) == null,
                    "Disabled system animations still allocated a reveal layer");
            check(UiKit.getThemeMode(host) == UiKit.MODE_DARK, "Reduced-motion switch did not save the theme");
        } finally { getUiAutomation().setAnimationScale(1f); }
        await(() -> android.animation.ValueAnimator.areAnimatorsEnabled(), "System animations did not restore");
        scrollTo("权限检测与设置");
        click("权限检测与设置");
        await(() -> has("定位", false), "Permission details were not visible");
        check(io.virtualapp.ui.PermissionPanel.status(host, io.virtualapp.ui.PermissionPanel.Kind.SHORTCUTS)
                == io.virtualapp.ui.PermissionPanel.Access.UNKNOWN, "Launcher support was confused with OEM permission grant");
        for (io.virtualapp.ui.PermissionPanel.Kind kind : io.virtualapp.ui.PermissionPanel.Kind.values()) {
            Intent route = io.virtualapp.ui.PermissionPanel.settingsIntent(host, kind);
            if (kind == io.virtualapp.ui.PermissionPanel.Kind.CLICKER) {
                check(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(route.getAction()),
                        "Clicker permission route did not use the user's accessibility settings");
            } else if (kind != io.virtualapp.ui.PermissionPanel.Kind.BATTERY && kind != io.virtualapp.ui.PermissionPanel.Kind.NOTIFICATIONS) {
                check(("package:" + host.getPackageName()).equals(route.getDataString()), "Permission route targeted another app");
            }
        }
        AccessibilityNodeInfo settings = waitNode("定位 · 去系统设置", true);
        try { check(settings.performAction(AccessibilityNodeInfo.ACTION_CLICK), "Permission settings button was not clickable"); }
        finally { settings.recycle(); }
        await(() -> activePackage().contains("settings"), "Permission control did not open system settings");
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        await(() -> has("权限检测与设置", false), "Permission panel did not survive return from system settings");
        getUiAutomation().grantRuntimePermission(host.getPackageName(), android.Manifest.permission.ACCESS_COARSE_LOCATION);
        getUiAutomation().grantRuntimePermission(host.getPackageName(), android.Manifest.permission.ACCESS_FINE_LOCATION);
        check(io.virtualapp.ui.PermissionPanel.status(host, io.virtualapp.ui.PermissionPanel.Kind.LOCATION)
                == io.virtualapp.ui.PermissionPanel.Access.ALLOWED, "Permission status did not read the real changed grant");
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        scrollTo("保活说明");
        click("保活说明");
        await(() -> findContains("最近任务锁定"), "Keep-alive explanation omitted the recent-task lock");
        check(findContains("长按卡片") && findContains("不能保证系统永不回收"), "Recent-task locking lacked instructions or limits");
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        status("same-Activity theme reveal, reduced motion, actual permission routes and recent-task lock guidance passed");
    }

    private String activePackage() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return "";
        try { return root.getPackageName() == null ? "" : root.getPackageName().toString(); }
        finally { root.recycle(); }
    }

    private void menuEdgesAndShortcutWarning() throws Exception {
        closeOwner();
        String probe = "com.kongye.sandboxprobe";
        File apk = new File(host.getCacheDir(), "menu-check-probe.apk");
        try (java.io.InputStream input = host.getAssets().open("probe.apk"); FileOutputStream output = new FileOutputStream(apk)) {
            byte[] buffer = new byte[8192]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        com.lody.virtual.remote.InstallResult installed = com.lody.virtual.client.core.VirtualCore.get()
                .installPackage(apk.getAbsolutePath(), com.lody.virtual.client.core.InstallStrategy.SKIP_DEX_OPT);
        check(installed.isSuccess, "Could not prepare the menu fixture");
        io.virtualapp.home.AppNames.set(host, probe, 0, "菜单测试");
        Intent home = new Intent(host, SandboxActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("show_probe", true).putExtra("skip_splash", true);
        owner = startActivitySync(home);
        await(() -> has("菜单测试", false), "Menu fixture card was not visible");
        AccessibilityNodeInfo themeControl = waitNode("切换为亮色模式", true);
        try { check(themeControl.performAction(AccessibilityNodeInfo.ACTION_CLICK), "Home theme control was not clickable"); }
        finally { themeControl.recycle(); }
        await(() -> owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) != null,
                "Home theme switch did not reveal the new palette");
        await(() -> owner.getWindow().getDecorView().findViewWithTag(io.virtualapp.ui.ThemeTransition.OVERLAY_TAG) == null,
                "Home theme layer did not finish");
        check(!owner.isDestroyed() && UiKit.getThemeMode(host) == UiKit.MODE_LIGHT, "Home theme switch recreated the Activity");
        android.view.View more = owner.getWindow().getDecorView().findViewWithTag("app-more:" + probe + ":0");
        check(more != null, "App card has no distinct action view");
        float density = host.getResources().getDisplayMetrics().density;
        check(more.getWidth() >= 48 * density && more.getHeight() >= 48 * density, "More-actions target is below 48dp");
        check(more.getBackground() != null && more.getForeground() instanceof android.graphics.drawable.RippleDrawable,
                "More-actions bounds or press feedback are not visible");
        for (boolean right : new boolean[]{false, true}) {
            await(() -> owner.hasWindowFocus() && activePackage().equals(host.getPackageName()),
                    "Home had not regained input focus after closing the menu");
            waitForIdleSync();
            more = owner.getWindow().getDecorView().findViewWithTag("app-more:" + probe + ":0");
            check(more != null && more.isAttachedToWindow(), "Fresh card action was not attached");
            int[] location = new int[2]; more.getLocationOnScreen(location);
            float x = right ? location[0] + more.getWidth() - 3 : location[0] + 3;
            float y = location[1] + more.getHeight() / 2f;
            long time = SystemClock.uptimeMillis();
            injectTouch(time, time, android.view.MotionEvent.ACTION_DOWN, x, y);
            SystemClock.sleep(70);
            // Scroll containers may defer isPressed; the explicit scale/alpha feedback starts on DOWN.
            check(more.isPressed() || more.getAlpha() < 0.99f || more.getScaleX() < 0.99f,
                    "Action-area edge did not receive visible press feedback");
            injectTouch(time, SystemClock.uptimeMillis(), android.view.MotionEvent.ACTION_UP, x, y);
            await(() -> has("重命名", false), "Touching the action edge launched the app instead of its menu");
            check(!com.lody.virtual.client.core.VirtualCore.get().isAppRunning(probe, 0), "Menu edge started a guest process");
            if (!right) getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        }
        click("添加到手机桌面");
        click("请求添加");
        AccessibilityNodeInfo cancel = find("CANCEL", false, false);
        if (cancel == null) cancel = waitNode("CANCEL", false);
        try { check(cancel.performAction(AccessibilityNodeInfo.ACTION_CLICK), "Launcher cancel button failed"); }
        finally { cancel.recycle(); }
        await(() -> has("尚未收到桌面确认", false), "Unconfirmed shortcut did not show feedback");
        await(() -> has("去设置开启权限", false), "Unconfirmed shortcut has no prominent settings action");
        java.lang.reflect.Field sheetField = SandboxActivity.class.getDeclaredField("shortcutSheet");
        sheetField.setAccessible(true);
        io.virtualapp.ui.KSheet sheet = (io.virtualapp.ui.KSheet) sheetField.get(owner);
        android.widget.TextView warning = findText(sheet.getBody(), "添加尚未完成，请先检查桌面快捷方式权限");
        check(warning != null && warning.getCurrentTextColor() == UiKit.warningText(), "Unconfirmed feedback was not highlighted in red");
        android.view.View sheetRoot = sheet.getBody();
        while (sheetRoot.getParent() instanceof android.view.View) sheetRoot = (android.view.View) sheetRoot.getParent();
        android.widget.TextView primary = findText(sheetRoot, "去设置开启权限");
        android.graphics.Rect visible = new android.graphics.Rect();
        await(() -> primary != null && primary.getGlobalVisibleRect(visible) && visible.height() == primary.getHeight(),
                "The primary settings action stayed clipped after the sheet entered");
        screenshot("shortcut-warning-action.png");
        click("去设置开启权限");
        await(() -> activePackage().contains("settings"), "Prominent shortcut action did not open permission settings");
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        await(() -> activePackage().equals(host.getPackageName()), "Shortcut settings had not returned to the app");
        closeOwner();
        owner = open(KongyeSettingsActivity.class);
        await(() -> owner.hasWindowFocus() && activePackage().equals(host.getPackageName()),
                "Settings did not become the foreground input window");
        status("48dp menu edges, press feedback, no guest launch and red shortcut settings action passed");
    }

    private android.widget.TextView findText(android.view.View root, String text) {
        if (root instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView) root).getText())) {
            return (android.widget.TextView) root;
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.TextView found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void injectTouch(long down, long time, int action, float x, float y) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(down, time, action, x, y, 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { check(getUiAutomation().injectInputEvent(event, true), "Touch injection failed"); }
        finally { event.recycle(); }
    }

    private void launchWindowThemes() throws Exception {
        android.content.pm.PackageManager packages = host.getPackageManager();
        for (String mode : new String[]{"Dark", "Light", "System"}) {
            android.content.pm.ActivityInfo entry = packages.getActivityInfo(new android.content.ComponentName(
                    host.getPackageName(), "io.virtualapp.Launcher" + mode), android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
            check(("io.virtualapp.LauncherEntryActivity$" + mode).equals(entry.targetActivity),
                    "Launcher alias has no matching starting-theme entry");
            android.content.res.Resources.Theme theme = host.getResources().newTheme();
            theme.applyStyle(entry.getThemeResource(), true);
            android.content.res.TypedArray values = theme.obtainStyledAttributes(new int[]{android.R.attr.windowBackground});
            try {
                android.graphics.drawable.Drawable background = values.getDrawable(0);
                if (!mode.equals("System")) check(background instanceof android.graphics.drawable.ColorDrawable
                        && ((android.graphics.drawable.ColorDrawable) background).getColor()
                        == (mode.equals("Dark") ? 0xFF13151C : 0xFFFFFFFF), "Starting window palette mismatches its launcher entry");
            } finally { values.recycle(); }
        }
        android.content.res.Resources.Theme home = host.getResources().newTheme();
        home.applyStyle(io.virtualapp.R.style.KongyeLauncherHomeDark, true);
        android.content.res.TypedArray values = home.obtainStyledAttributes(new int[]{android.R.attr.windowDisablePreview});
        try { check(values.getBoolean(0, false), "Home handoff can create a second framework preview"); }
        finally { values.recycle(); }
        status("launcher themes match dark/light palettes and home suppresses a duplicate starting preview");
    }

    private void announcements() throws Exception {
        runOnMainSync(() -> dialog = UpdateDialogHelper.showCurrentAnnouncement(owner));
        await(() -> has("本次更新 v" + BuildConfig.VERSION_NAME, false), "Current-version announcement did not show");
        check(findContains("内置版本公告") || findContains("GitHub Releases"), "Announcement source was not identified");
        runOnMainSync(() -> dialog.dismiss());
        check(!AppUpdateManager.shouldShowCurrentAnnouncement(host), "Acknowledged version prompted again");
        host.getSharedPreferences("kongye_update_prefs", Context.MODE_PRIVATE).edit()
                .putString("announcement_version", "0.0.1").apply();
        check(AppUpdateManager.shouldShowCurrentAnnouncement(host), "Upgrade announcement was not due");
        AppUpdateManager.markCurrentAnnouncementShown(host);
        check(!AppUpdateManager.shouldShowCurrentAnnouncement(host), "Upgrade acknowledgment did not persist");
        status("current-release announcement source and one-time upgrade acknowledgment passed");
    }

    private void offlineCheck() throws Exception {
        closeOwner();
        owner = open(KongyeSettingsActivity.class);
        scrollTo("检查更新");
        click("检查更新");
        await(() -> has("正在检查更新", false) || has("检查更新失败", false), "Settings did not open the actual update check");
        awaitLong(() -> has("检查更新失败", false), "Offline request never reported failure");
        await(() -> has("重试", false), "Offline request had no retry action after its transition");
        runOnMainSync(() -> UpdateDialogHelper.dismissFor(owner));
        await(() -> has("检查失败，点此重试", false), "Settings row did not retain failure feedback");
        status("real offline GitHub request and settings failure feedback passed");
    }

    private AppUpdateManager.ReleaseInfo info(String version, String body, boolean github) {
        return new AppUpdateManager.ReleaseInfo("v" + version, version, "Fixture release", body,
                "2027-01-01", AppUpdateManager.RELEASES_PAGE_URL, "fixture.apk",
                AppUpdateManager.RELEASES_PAGE_URL + "/fixture.apk", 100L, github);
    }

    private Activity open(Class<? extends Activity> type) {
        Intent request = new Intent(host, type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return startActivitySync(request);
    }

    private void closeOwner() {
        if (owner == null) return;
        runOnMainSync(() -> { UpdateDialogHelper.dismissFor(owner); owner.finish(); });
        waitForIdleSync();
        owner = null;
    }

    private void scrollTo(String text) throws Exception {
        for (int attempt = 0; attempt < 8; attempt++) {
            if (has(text, false)) return;
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root == null) { SystemClock.sleep(100); continue; }
            AccessibilityNodeInfo scroll;
            try { scroll = findScrollable(root); } finally { root.recycle(); }
            if (scroll == null) break;
            try { scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); } finally { scroll.recycle(); }
            SystemClock.sleep(200);
        }
        throw new AssertionError("Settings item not found: " + text);
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node.isScrollable()) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { AccessibilityNodeInfo found = findScrollable(child); if (found != null) return found; }
            finally { child.recycle(); }
        }
        return null;
    }

    private void click(String text) throws Exception {
        AccessibilityNodeInfo node = waitNode(text, false);
        try {
            while (node != null) {
                if (node.isClickable()) {
                    check(node.performAction(AccessibilityNodeInfo.ACTION_CLICK), "Click failed: " + text);
                    return;
                }
                AccessibilityNodeInfo parent = node.getParent();
                node.recycle(); node = parent;
            }
            throw new AssertionError("No clickable ancestor: " + text);
        } finally { if (node != null) node.recycle(); }
    }

    private boolean has(String text, boolean description) {
        AccessibilityNodeInfo found = find(text, description, false);
        if (found == null) return false;
        found.recycle(); return true;
    }

    private boolean findContains(String text) {
        AccessibilityNodeInfo found = find(text, false, true);
        if (found == null) return false;
        found.recycle(); return true;
    }

    private AccessibilityNodeInfo waitNode(String text, boolean description) throws Exception {
        for (int i = 0; i < 120; i++) {
            AccessibilityNodeInfo node = find(text, description, false);
            if (node != null) return node;
            SystemClock.sleep(100);
        }
        throw new AssertionError("UI label not found: " + text);
    }

    private AccessibilityNodeInfo find(String text, boolean description, boolean contains) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        try { root.refresh(); return findIn(root, text, description, contains); }
        finally { root.recycle(); }
    }

    private AccessibilityNodeInfo findIn(AccessibilityNodeInfo node, String text, boolean description, boolean contains) {
        CharSequence value = description ? node.getContentDescription() : node.getText();
        if (value != null && (contains ? value.toString().contains(text) : text.equals(value.toString())) && node.isVisibleToUser()) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { AccessibilityNodeInfo found = findIn(child, text, description, contains); if (found != null) return found; }
            finally { child.recycle(); }
        }
        return null;
    }

    private void await(BooleanSupplier condition, String failure) throws Exception { waitFor(condition, failure, 150); }
    private void awaitLong(BooleanSupplier condition, String failure) throws Exception { waitFor(condition, failure, 400); }
    private void waitFor(BooleanSupplier condition, String failure, int attempts) throws Exception {
        for (int i = 0; i < attempts; i++) {
            if (condition.getAsBoolean()) { assertions++; return; }
            SystemClock.sleep(100);
        }
        throw new AssertionError(failure);
    }

    private void screenshot(String name) throws Exception {
        SystemClock.sleep(350); // Capture the settled window rather than its enter-animation alpha.
        Bitmap image = getUiAutomation().takeScreenshot();
        check(image != null, "Screenshot was empty");
        try (FileOutputStream output = new FileOutputStream(new File(host.getExternalFilesDir(null), name))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, output);
        } finally { image.recycle(); }
    }

    private void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
    private void status(String message) { Bundle status = new Bundle(); status.putString("stream", message + "\n"); sendStatus(0, status); }
}
