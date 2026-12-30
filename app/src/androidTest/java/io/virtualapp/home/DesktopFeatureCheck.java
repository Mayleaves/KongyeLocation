package io.virtualapp.home;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import com.lody.virtual.client.core.InstallStrategy;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.os.VUserInfo;
import com.lody.virtual.os.VUserManager;
import com.lody.virtual.remote.InstallResult;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Map;
import java.util.function.BooleanSupplier;

import io.virtualapp.SandboxActivity;
import io.virtualapp.backup.BackupManager;
import io.virtualapp.ui.UiKit;

/** Run only in the lab package on a disposable emulator; never modify a user's main installation. */
public final class DesktopFeatureCheck extends Instrumentation {
    private static final String PROBE = "com.kongye.sandboxprobe";
    private Context host;
    private ShortcutManager shortcuts;
    private int first;
    private int second;
    private int assertions;
    private boolean uiOnly;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        uiOnly = arguments != null && "true".equals(arguments.getString("uiOnly"));
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            host = getTargetContext();
            AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
            service.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(service);
            check(host.getPackageName().endsWith(".lab"), "Refusing to run outside the lab package");
            check(VirtualCore.get().isStartup(), "Virtual engine was not initialized");
            host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(UiKit.KEY_FIRST_GUIDE_SHOWN, true)
                    .putBoolean("media_permission_prompted_v1", true).apply();
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                getUiAutomation().grantRuntimePermission(host.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
            }
            getUiAutomation().grantRuntimePermission(host.getPackageName(), android.Manifest.permission.ACCESS_COARSE_LOCATION);
            getUiAutomation().grantRuntimePermission(host.getPackageName(), android.Manifest.permission.ACCESS_FINE_LOCATION);
            shortcuts = host.getSystemService(ShortcutManager.class);
            installFixture();
            checkNamesAndBackup();
            foregroundHome();
            check(shortcuts != null && shortcuts.isRequestPinShortcutSupported(), "Launcher cannot pin shortcuts");
            checkCancelledPin(first);
            foregroundHome();
            pin(first, false);
            foregroundHome();
            pin(second, true);
            foregroundHome();
            check(DesktopShortcuts.requestPin(host, PROBE, first) == DesktopShortcuts.PinResult.UPDATED,
                    "Repeated pin did not update the existing shortcut");
            check(managedShortcutCount() == 2, "Repeated pin created an extra shortcut");
            checkRenameUi();
            foregroundHome();
            screenshot("desktop-home.png");
            if (uiOnly) status("SKIP native guest startup (uiOnly=true); pinned route identities were checked");
            else checkLauncherRoutes();
            foregroundHome();
            checkThemeChange();
            foregroundHome();
            checkRestoreNameUi();
            checkRemovedShortcut();
            result.putString("stream", "\nPASS DesktopFeatureCheck: " + assertions + " assertions\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            try { screenshot("desktop-failure.png"); } catch (Exception ignored) { }
            result.putString("stream", "\nFAIL DesktopFeatureCheck after " + assertions + " assertions: " + error + "\n");
            if (shortcuts != null) {
                StringBuilder state = new StringBuilder();
                for (ShortcutInfo shortcut : shortcuts.getPinnedShortcuts()) {
                    state.append(shortcut.getId()).append(" activity=").append(shortcut.getActivity())
                            .append(" enabled=").append(shortcut.isEnabled()).append('\n');
                }
                result.putString("shortcutState", state.toString());
            }
            result.putString("stack", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void installFixture() throws Exception {
        File apk = new File(host.getCacheDir(), "desktop-check-probe.apk");
        try (InputStream input = host.getAssets().open("probe.apk"); FileOutputStream output = new FileOutputStream(apk)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        }
        if (VirtualCore.get().getInstalledAppInfo(PROBE, 0) == null) {
            InstallResult installed = VirtualCore.get().installPackage(apk.getAbsolutePath(), InstallStrategy.SKIP_DEX_OPT);
            check(installed.isSuccess, "Fixture installation failed");
        }
        VUserInfo one = VUserManager.get().createUser("桌面测试一", 0);
        VUserInfo two = VUserManager.get().createUser("桌面测试二", 0);
        check(one != null && two != null && one.id != two.id, "Could not create two independent spaces");
        first = one.id;
        second = two.id;
        check(VirtualCore.get().installPackageAsUser(first, PROBE), "Could not install first space");
        check(VirtualCore.get().installPackageAsUser(second, PROBE), "Could not install second space");
        AppNames.set(host, PROBE, first, "工作探针");
        AppNames.set(host, PROBE, second, "生活探针");
        status("fixture and two spaces created");
    }

    private void checkNamesAndBackup() throws Exception {
        Map<String, String> names = AppNames.snapshot(host);
        check("工作探针".equals(names.get(CloneNameStore.key(PROBE, first))), "First name was not persisted");
        check("生活探针".equals(names.get(CloneNameStore.key(PROBE, second))), "Second name was not persisted");
        JSONObject archive = new JSONObject(BackupManager.exportBackupJson(host));
        check(archive.getJSONObject("appNames").getString(CloneNameStore.key(PROBE, first)).equals("工作探针"),
                "Backup did not export names");
        AppNames.set(host, PROBE, first, "临时名称");
        BackupManager.importBackupJson(host, archive.toString());
        check("工作探针".equals(AppNames.snapshot(host).get(CloneNameStore.key(PROBE, first))), "Restore lost the first name");
        JSONObject legacy = new JSONObject(archive.toString());
        legacy.remove("appNames");
        AppNames.set(host, PROBE, first, "旧备份保留名称");
        BackupManager.importBackupJson(host, legacy.toString());
        check("旧备份保留名称".equals(AppNames.snapshot(host).get(CloneNameStore.key(PROBE, first))),
                "An older backup erased newer names");
        JSONObject invalid = new JSONObject(archive.toString());
        invalid.getJSONObject("appNames").put(CloneNameStore.key(PROBE, first), 123);
        try {
            BackupManager.importBackupJson(host, invalid.toString());
            throw new AssertionError("Invalid name archive was accepted");
        } catch (JSONException expected) {
            assertions++;
        }
        check("旧备份保留名称".equals(AppNames.snapshot(host).get(CloneNameStore.key(PROBE, first))),
                "Invalid backup modified saved names");
        AppNames.set(host, PROBE, first, "工作探针");
        status("persistence and compatible backup restore passed");
    }

    private void checkCancelledPin(int user) throws Exception {
        check(DesktopShortcuts.requestPin(host, PROBE, user) == DesktopShortcuts.PinResult.REQUESTED,
                "Cancelled pin request was not accepted");
        tapAny(new String[]{"Cancel", "取消"}, true);
        check(pinned(user) == null, "Cancelled request created a shortcut");
        check(shortcuts.getDynamicShortcuts().isEmpty(), "Pinning consumed the dynamic shortcut quota");
        status("cancelled pin did not add an icon");
    }

    private void pin(int user, boolean fromHomeMenu) throws Exception {
        if (fromHomeMenu) {
            press("生活探针", true);
            tapAny(new String[]{"添加到手机桌面"}, false);
        } else {
            check(DesktopShortcuts.requestPin(host, PROBE, user) == DesktopShortcuts.PinResult.REQUESTED,
                    "Pin request was not accepted");
        }
        tapAny(new String[]{"Add", "Add automatically", "Add to home screen", "添加", "添加到主屏幕", "添加到桌面"}, true);
        await(() -> pinned(user) != null, "Launcher did not confirm the pinned shortcut");
        ShortcutInfo info = pinned(user);
        check(info.isEnabled(), "Pinned shortcut was disabled");
        Intent route = info.getIntent();
        check(route != null && route.getIntExtra(DesktopShortcuts.EXTRA_USER, -1) == user,
                "Pinned shortcut has the wrong user");
        check(PROBE.equals(route.getStringExtra(DesktopShortcuts.EXTRA_PACKAGE)), "Pinned shortcut has the wrong package");
        status("shortcut confirmed for user " + user);
    }

    private void checkRenameUi() throws Exception {
        press("工作探针", true);
        tapAny(new String[]{"重命名"}, false);
        setName("");
        tapAny(new String[]{"保存名称"}, false);
        check(hasNode("分身名称", true), "Invalid input dismissed the rename sheet");
        check("工作探针".equals(AppNames.snapshot(host).get(CloneNameStore.key(PROBE, first))),
                "Empty input changed the saved name");
        setName("办公探针");
        tapAny(new String[]{"保存名称"}, false);
        await(() -> "办公探针".equals(AppNames.snapshot(host).get(CloneNameStore.key(PROBE, first))),
                "Rename UI did not save the first name");
        await(() -> pinned(first) != null && pinned(first).getShortLabel().toString().startsWith("办公探针"),
                "Rename did not update the existing pinned label");
        check(pinned(second).getShortLabel().toString().startsWith("生活探针"), "Rename changed the other clone");
        check(managedShortcutCount() == 2, "Rename duplicated a shortcut");
        status("rename UI validation and pinned-label update passed");
    }

    private void checkThemeChange() throws Exception {
        runOnMainSync(() -> UiKit.setThemeMode(host, UiKit.MODE_LIGHT));
        waitForIdleSync();
        SystemClock.sleep(500);
        check(pinned(first) != null && pinned(first).isEnabled(), "Theme switch disabled first shortcut");
        check(pinned(second) != null && pinned(second).isEnabled(), "Theme switch disabled second shortcut");
        status("launcher alias/theme change passed");
    }

    private void checkRestoreNameUi() throws Exception {
        press("办公探针", true);
        tapAny(new String[]{"重命名"}, false);
        tapAny(new String[]{"恢复原应用名称"}, false);
        await(() -> !AppNames.snapshot(host).containsKey(CloneNameStore.key(PROBE, first)),
                "Restore-original-name UI did not remove the alias");
        await(() -> pinned(first) != null && !pinned(first).getShortLabel().toString().contains("办公探针"),
                "Restore-original-name UI did not update the pinned shortcut");
        check("生活探针".equals(AppNames.snapshot(host).get(CloneNameStore.key(PROBE, second))),
                "Restoring the first name modified the second space");
        status("restore-original-name UI passed");
    }

    private void checkRemovedShortcut() throws Exception {
        check(VirtualCore.get().uninstallPackageAsUser(PROBE, second), "Could not remove the second test space");
        AppNames.remove(host, PROBE, second);
        DesktopShortcuts.disable(host, PROBE, second);
        check(!AppNames.snapshot(host).containsKey(CloneNameStore.key(PROBE, second)), "Removed clone kept its alias");
        check(pinned(second) != null && !pinned(second).isEnabled(), "Removed clone shortcut was not disabled");
        check(DesktopShortcuts.requestPin(host, PROBE, second) == DesktopShortcuts.PinResult.MISSING_APP,
                "A missing clone accepted a pin request");
        status("removed-clone shortcut disabled");
    }

    private void checkLauncherRoutes() throws Exception {
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        tapLauncherIcon(pinned(first).getShortLabel().toString());
        await(() -> VirtualCore.get().isAppRunning(PROBE, first), "First launcher icon did not start its space");
        await(() -> hasNode("空叶定位自检", false), "First space registered a process but never displayed the guest activity");
        check(!VirtualCore.get().isAppRunning(PROBE, second), "First icon started the second space");
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        tapLauncherIcon(pinned(second).getShortLabel().toString());
        await(() -> VirtualCore.get().isAppRunning(PROBE, second), "Second launcher icon did not start its space");
        await(() -> hasNode("空叶定位自检", false), "Second space registered a process but never displayed the guest activity");
        status("both phone launcher icons opened their own spaces");
    }

    private void tapLauncherIcon(String label) throws Exception {
        // Pinning may create a new home page; Home returns to the launcher's default page.
        for (int page = 0; page < 8; page++) {
            SystemClock.sleep(300);
            AccessibilityNodeInfo icon = find(label, false, false);
            // Some launchers redraw a pinned label later than ShortcutManager's metadata update.
            if (icon == null && label.startsWith("办公探针")) {
                icon = find(label.replace("办公探针", "工作探针"), false, false);
            }
            if (icon != null) {
                touch(icon, false);
                return;
            }
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root == null) continue;
            AccessibilityNodeInfo workspace;
            try { workspace = findWorkspace(root); } finally { root.recycle(); }
            if (workspace == null) break;
            boolean moved;
            try { moved = workspace.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); }
            finally { workspace.recycle(); }
            if (!moved) break;
        }
        throw new AssertionError("Pinned icon not found on launcher pages: " + label);
    }

    private AccessibilityNodeInfo findWorkspace(AccessibilityNodeInfo node) {
        String id = node.getViewIdResourceName();
        if (id != null && id.endsWith(":id/workspace")) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findWorkspace(child);
                if (found != null) return found;
            } finally { child.recycle(); }
        }
        return null;
    }

    private void foregroundHome() throws Exception {
        Intent home = new Intent(host, SandboxActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("skip_splash", true).putExtra("show_probe", true);
        host.startActivity(home);
        waitForIdleSync();
        SystemClock.sleep(300);
        await(() -> hasNode("工作探针", false) || hasNode("办公探针", false),
                "Home did not display the named clone");
        waitForIdleSync();
    }

    private ShortcutInfo pinned(int user) {
        String id = CloneNameStore.shortcutId(PROBE, user);
        for (ShortcutInfo info : shortcuts.getPinnedShortcuts()) if (id.equals(info.getId())) return info;
        return null;
    }

    private int managedShortcutCount() {
        int count = 0;
        for (ShortcutInfo info : shortcuts.getPinnedShortcuts()) {
            if (info.getId().equals(CloneNameStore.shortcutId(PROBE, first))
                    || info.getId().equals(CloneNameStore.shortcutId(PROBE, second))) count++;
        }
        return count;
    }

    private void setName(String value) throws Exception {
        AccessibilityNodeInfo node = waitNode("分身名称", true, false);
        try {
            Bundle arguments = new Bundle();
            arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
            check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments), "Could not edit the name");
        } finally {
            node.recycle();
        }
    }

    private void tapAny(String[] labels, boolean button) throws Exception {
        for (int attempt = 0; attempt < 100; attempt++) {
            for (String label : labels) {
                AccessibilityNodeInfo node = find(label, false, button);
                if (node != null) {
                    touch(node, false);
                    return;
                }
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("Required button was not visible: " + labels[0]);
    }

    private void press(String text, boolean longPress) throws Exception {
        touch(waitNode(text, false, false), longPress);
    }

    private AccessibilityNodeInfo waitNode(String text, boolean description, boolean button) throws Exception {
        for (int i = 0; i < 100; i++) {
            AccessibilityNodeInfo node = find(text, description, button);
            if (node != null) return node;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Expected UI label not found: " + text);
    }

    private boolean hasNode(String text, boolean description) {
        AccessibilityNodeInfo node = find(text, description, false);
        if (node == null) return false;
        node.recycle();
        return true;
    }

    private AccessibilityNodeInfo find(String text, boolean description, boolean button) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        try {
            root.refresh();
            return findIn(root, text, description, button);
        } finally {
            root.recycle();
        }
    }

    private AccessibilityNodeInfo findIn(AccessibilityNodeInfo node, String text, boolean description, boolean button) {
        CharSequence value = description ? node.getContentDescription() : node.getText();
        if (value != null && text.equalsIgnoreCase(value.toString()) && node.isVisibleToUser()
                && (!button || "android.widget.Button".contentEquals(node.getClassName()))) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findIn(child, text, description, button);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    private void touch(AccessibilityNodeInfo node, boolean longPress) {
        // Dialogs animate from below the navigation bar. Use semantic actions, not stale coordinates.
        try {
            while (node != null) {
                if (longPress ? node.isLongClickable() : node.isClickable()) {
                    int action = longPress ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
                    check(node.performAction(action), "UI click action failed");
                    return;
                }
                AccessibilityNodeInfo parent = node.getParent();
                node.recycle();
                node = parent;
            }
            throw new AssertionError("No clickable UI ancestor");
        } finally {
            if (node != null) node.recycle();
        }
    }

    private void await(BooleanSupplier condition, String failure) throws Exception {
        for (int i = 0; i < 150; i++) {
            if (condition.getAsBoolean()) {
                assertions++;
                return;
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError(failure);
    }

    private void screenshot(String name) throws Exception {
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        check(bitmap != null, "Screenshot was empty");
        try (FileOutputStream output = new FileOutputStream(new File(host.getExternalFilesDir(null), name))) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "Could not save screenshot");
        } finally {
            bitmap.recycle();
        }
    }

    private void check(boolean passed, String message) {
        assertions++;
        if (!passed) throw new AssertionError(message);
    }

    private void status(String message) {
        Bundle progress = new Bundle();
        progress.putString("stream", "DesktopFeatureCheck: " + message + "\n");
        sendStatus(0, progress);
    }
}
