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

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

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
            splashSettingsAndTiming();
            backup();
            parsing();
            updateStatesAndCancellation();
            deadlineAndActiveCallCancellation();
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
        check(has("重试", false), "Offline request had no retry action");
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
