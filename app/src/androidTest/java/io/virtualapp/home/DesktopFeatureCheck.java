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
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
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
            checkIconBadges();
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
            checkOptionalNumberingUi();
            checkCustomIcon();
            checkImagePickerUi();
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

    private void checkIconBadges() throws Exception {
        ColorDrawable original = new ColorDrawable(Color.BLUE);
        original.setBounds(5, 6, 7, 8);
        Rect bounds = new Rect(original.getBounds());
        Bitmap normal = CloneShortcutIcon.render(original);
        Bitmap repeated = CloneShortcutIcon.render(original);
        try {
            check(normal.getWidth() == 192 && normal.getHeight() == 192, "Icon allocation was not bounded");
            check(bounds.equals(original.getBounds()), "Icon rendering changed the original drawable bounds");
            check(normal.sameAs(repeated), "Original icon was not deterministic");
            for (int y = 0; y < 192; y += 8) for (int x = 0; x < 192; x += 8) {
                if (normal.getPixel(x, y) != Color.BLUE) throw new AssertionError("Icon added an unsolicited badge");
            }
            assertions++;
        } finally {
            normal.recycle(); repeated.recycle();
        }
        Intent settings = DesktopShortcuts.permissionSettings(host);
        check(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(settings.getAction()),
                "Permission guidance did not open app settings");
        check(("package:" + host.getPackageName()).equals(settings.getDataString()),
                "Permission guidance targeted a different app");
        check(!DesktopShortcuts.recordPinConfirmation(host, new Intent(DesktopShortcuts.PINNED_ACTION)),
                "Invalid pin callback was treated as success");
        Intent picker = AppIcons.pickIntent();
        check(Intent.ACTION_OPEN_DOCUMENT.equals(picker.getAction()) && "image/*".equals(picker.getType()),
                "Custom icon did not use the system image picker");
        check(picker.hasCategory(Intent.CATEGORY_OPENABLE), "Picker did not request an openable image");
        status("unbadged icon rendering and own-app permission route passed");
    }

    private void installFixture() throws Exception {
        // Failed earlier runs can leave duplicate fixture cards outside the small viewport.
        // Only this Lab check's named virtual users are disposable; never touch user 0.
        for (VUserInfo user : VUserManager.get().getUsers()) {
            if (user.id <= 0 || !("桌面测试一".equals(user.name) || "桌面测试二".equals(user.name))) continue;
            if (VirtualCore.get().isAppInstalledAsUser(user.id, PROBE)) {
                check(VirtualCore.get().uninstallPackageAsUser(PROBE, user.id), "Could not remove an old Lab probe fixture");
            }
            AppNames.remove(host, PROBE, user.id);
            DesktopShortcuts.disable(host, PROBE, user.id);
            check(VUserManager.get().removeUser(user.id), "Could not remove an old disposable test user");
        }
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
        VUserInfo one = unusedShortcutUser("桌面测试一");
        VUserInfo two = unusedShortcutUser("桌面测试二");
        check(one != null && two != null && one.id != two.id, "Could not create two independent spaces");
        first = one.id;
        second = two.id;
        check(VirtualCore.get().installPackageAsUser(first, PROBE), "Could not install first space");
        check(VirtualCore.get().installPackageAsUser(second, PROBE), "Could not install second space");
        AppNames.set(host, PROBE, first, "工作探针");
        AppNames.set(host, PROBE, second, "生活探针");
        status("fixture and two spaces created");
    }

    private VUserInfo unusedShortcutUser(String name) {
        // The launcher retains disabled pinned entries when a virtual user is removed.
        // A new fixture must not accidentally exercise the existing-shortcut update route.
        for (int attempt = 0; attempt < 32; attempt++) {
            VUserInfo user = VUserManager.get().createUser(name, 0);
            if (user == null) return null;
            if (pinned(user.id) == null) return user;
        }
        throw new AssertionError("No unused disposable shortcut identity remains");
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
        legacy.remove("appNumbered");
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
        press("工作探针", true);
        tapAny(new String[]{"添加到手机桌面"}, false);
        await(() -> hasNode("开启桌面快捷方式权限", false), "Permission settings entry was missing before pinning");
        tapAny(new String[]{"请求添加"}, false);
        tapAny(new String[]{"Cancel", "取消"}, true);
        await(() -> hasNode("尚未收到桌面确认", false), "Unconfirmed pin did not show permission/retry guidance");
        await(() -> hasNode("开启桌面快捷方式权限", false), "Unconfirmed pin lost its settings entry");
        check(pinned(user) == null, "Cancelled request created a shortcut");
        check(!DesktopShortcuts.wasPinConfirmed(host, PROBE, user), "Cancelled pin was reported as confirmed");
        check(shortcuts.getDynamicShortcuts().isEmpty(), "Pinning consumed the dynamic shortcut quota");
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        status("unconfirmed pin showed permission guidance without reporting success");
    }

    private void pin(int user, boolean fromHomeMenu) throws Exception {
        if (fromHomeMenu) {
            press("生活探针", true);
            tapAny(new String[]{"添加到手机桌面"}, false);
            await(() -> hasNode("开启桌面快捷方式权限", false), "Shortcut permission guidance was missing");
            await(() -> hasNode("桌面分身图标预览", true), "Numbered shortcut preview was missing");
            tapAny(new String[]{"请求添加"}, false);
        } else {
            check(DesktopShortcuts.requestPin(host, PROBE, user) == DesktopShortcuts.PinResult.REQUESTED,
                    "Pin request was not accepted");
        }
        tapAny(new String[]{"Add", "Add automatically", "Add to home screen", "添加", "添加到主屏幕", "添加到桌面"}, true);
        await(() -> pinned(user) != null, "Launcher did not confirm the pinned shortcut");
        await(() -> DesktopShortcuts.wasPinConfirmed(host, PROBE, user), "Pin success callback was not recorded");
        ShortcutInfo info = pinned(user);
        check(info.isEnabled(), "Pinned shortcut was disabled");
        check(info.getShortLabel().toString().equals(user == first ? "工作探针" : "生活探针"),
                "Shortcut displayed a clone number without opting in");
        Intent route = info.getIntent();
        check(route != null && route.getIntExtra(DesktopShortcuts.EXTRA_USER, -1) == user,
                "Pinned shortcut has the wrong user");
        check(PROBE.equals(route.getStringExtra(DesktopShortcuts.EXTRA_PACKAGE)), "Pinned shortcut has the wrong package");
        status("shortcut confirmed for user " + user);
    }

    private void checkRenameUi() throws Exception {
        press("工作探针", true);
        tapAny(new String[]{"重命名"}, false);
        AccessibilityNodeInfo number = waitNode("显示分身编号", false, false);
        try { check(!number.isChecked(), "Numbering checkbox was enabled by default"); }
        finally { number.recycle(); }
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

    private void checkOptionalNumberingUi() throws Exception {
        foregroundHome(); // Reconnect accessibility to the application window after the input dialog.
        press("办公探针", true);
        tapAny(new String[]{"重命名"}, false);
        tapAny(new String[]{"显示分身编号"}, false);
        tapAny(new String[]{"保存名称"}, false);
        await(() -> AppNames.appearance(host).showsNumber(PROBE, first), "Checkbox choice was not saved");
        await(() -> pinned(first).getShortLabel().toString().equals("办公探针 · 分身" + first),
                "Opt-in number did not update the desktop label");
        check(pinned(second).getShortLabel().toString().equals("生活探针"), "Numbering affected another clone");
        JSONObject archive = new JSONObject(BackupManager.exportBackupJson(host));
        check(archive.getJSONArray("appNumbered").length() == 1, "Backup lost the explicit numbering choice");
        foregroundHome();
        press("办公探针", true);
        tapAny(new String[]{"重命名"}, false);
        AccessibilityNodeInfo number = waitNode("显示分身编号", false, false);
        try { check(number.isChecked(), "Saved checkbox choice was not displayed"); } finally { number.recycle(); }
        tapAny(new String[]{"显示分身编号"}, false);
        tapAny(new String[]{"保存名称"}, false);
        await(() -> !AppNames.appearance(host).showsNumber(PROBE, first), "Numbering could not be turned off");
        await(() -> pinned(first).getShortLabel().toString().equals("办公探针"), "Opt-out did not remove the number");
        status("numbering is off by default and independently opt-in");
    }

    private void checkCustomIcon() throws Exception {
        ColorDrawable original = new ColorDrawable(Color.BLUE);
        Bitmap source = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.GREEN);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try { source.compress(Bitmap.CompressFormat.PNG, 100, output); } finally { source.recycle(); }
        AppIcons.saveFromStream(host, PROBE, first, new ByteArrayInputStream(output.toByteArray()));
        android.graphics.drawable.Drawable selected = AppIcons.load(host, PROBE, first, original);
        check(selected instanceof android.graphics.drawable.BitmapDrawable, "Custom icon was not persisted");
        Bitmap icon = ((android.graphics.drawable.BitmapDrawable) selected).getBitmap();
        check(icon.getWidth() == 256 && icon.getHeight() == 256, "Custom image was not bounded and square");
        check(icon.getPixel(128, 128) == Color.GREEN, "Saved icon lost its image");
        check(AppIcons.load(host, PROBE, second, original) == original, "Custom icon affected another clone");
        try {
            AppIcons.saveFromStream(host, PROBE, first, new ByteArrayInputStream(new byte[]{1, 2, 3}));
            throw new AssertionError("Invalid picture was accepted");
        } catch (IOException | IllegalArgumentException expected) { assertions++; }
        check(((android.graphics.drawable.BitmapDrawable) AppIcons.load(host, PROBE, first, original))
                .getBitmap().getPixel(128, 128) == Color.GREEN, "Invalid picture erased the existing icon");
        check(DesktopShortcuts.updateName(host, PROBE, first, "定位探针"), "Custom icon could not update the desktop");
        foregroundHome();
        press("办公探针", true);
        tapAny(new String[]{"自定义图标"}, false);
        await(() -> hasNode("选择图片", false), "Custom icon picture selector was missing");
        await(() -> hasNode("恢复原应用图标", false), "Custom icon restore control was missing");
        tapAny(new String[]{"恢复原应用图标"}, false);
        await(() -> AppIcons.load(host, PROBE, first, original) == original, "Restore UI did not remove the custom icon");
        status("custom images are isolated, bounded, validated, and restorable");
    }

    private void checkImagePickerUi() throws Exception {
        // A shell-created synthetic file exercises DocumentsUI, not access to the user's media library.
        String filename = "kongye-icon-check-" + SystemClock.uptimeMillis() + ".png";
        String document = "/sdcard/Download/" + filename;
        File fixture = new File(host.getExternalFilesDir(null), filename);
        Bitmap source = Bitmap.createBitmap(512, 320, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.MAGENTA);
        try (FileOutputStream output = new FileOutputStream(fixture)) {
            check(source.compress(Bitmap.CompressFormat.PNG, 100, output), "Could not write the synthetic picker fixture");
        } finally { source.recycle(); }
        // executeShellCommand does not parse shell quoting or compound statements.
        shell("mkdir -p /sdcard/Download");
        shell("cp " + fixture.getAbsolutePath() + " " + document);
        check(shell("ls " + document).contains(filename), "Synthetic document was not copied into Downloads");
        try {
            foregroundHome();
            press("办公探针", true);
            tapAny(new String[]{"自定义图标"}, false);
            tapAny(new String[]{"选择图片"}, false);
            touch(waitNode("Show roots", true, false), false);
            tapAny(new String[]{"Downloads", "下载"}, false);
            SystemClock.sleep(300);
            AccessibilityNodeInfo listView = find("List view", true, false);
            if (listView != null) {
                touch(listView, false);
                // DocumentsUI moves the row when switching from grid to list; old bounds
                // can remain visible while the layout transition is still completing.
                SystemClock.sleep(500);
            }
            AccessibilityNodeInfo image = null;
            for (int i = 0; i < 100 && image == null; i++) {
                image = find(filename, false, false);
                if (image == null) image = find(filename, true, false);
                if (image == null) SystemClock.sleep(100);
            }
            if (image == null) screenshot("picker-before-cleanup.png");
            check(image != null, "System picker did not show the synthetic image");
            tapPickerImage(image);
            await(() -> customIconColor() == Color.MAGENTA, "System image selection did not update the clone icon");
            check(host.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED, "Picker required broad photo permission");
        } finally {
            shell("rm " + document);
            fixture.delete();
        }
        check(customIconColor() == Color.MAGENTA, "Removing the selected source erased the copied icon");
        foregroundHome();
        press("办公探针", true);
        tapAny(new String[]{"自定义图标"}, false);
        tapAny(new String[]{"选择图片"}, false);
        AccessibilityNodeInfo roots = waitNode("Show roots", true, false);
        roots.recycle();
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        await(() -> hasNode("办公探针", false), "Cancelled picker did not return to the app");
        check(customIconColor() == Color.MAGENTA, "Cancelling selection modified the current icon");
        status("system picker saved a private icon without broad photo permission; cancellation preserved it");
    }

    private String shell(String command) throws Exception {
        try (android.os.ParcelFileDescriptor descriptor = getUiAutomation().executeShellCommand(command);
             FileInputStream input = new FileInputStream(descriptor.getFileDescriptor())) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toString("UTF-8");
        }
    }

    private int customIconColor() {
        android.graphics.drawable.Drawable icon = AppIcons.load(host, PROBE, first, null);
        return icon instanceof android.graphics.drawable.BitmapDrawable
                ? ((android.graphics.drawable.BitmapDrawable) icon).getBitmap().getPixel(128, 128) : Color.TRANSPARENT;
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
        Intent home = new Intent(host, SandboxActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra("skip_splash", true).putExtra("show_probe", true);
        android.app.Activity homeActivity = startActivitySync(home);
        runOnMainSync(() -> homeActivity.overridePendingTransition(0, 0));
        await(homeActivity::hasWindowFocus, "Home did not regain its input window after the dialog");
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
                AccessibilityNodeInfo node = find(label, false, button, true);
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
        return find(text, description, button, false);
    }

    private AccessibilityNodeInfo find(String text, boolean description, boolean button, boolean clickable) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        try {
            root.refresh();
            return findIn(root, text, description, button, clickable);
        } finally {
            root.recycle();
        }
    }

    private AccessibilityNodeInfo findIn(AccessibilityNodeInfo node, String text, boolean description, boolean button, boolean clickable) {
        // Older accessibility caches can retain a removed card's text after the UI has redrawn.
        // Refresh each descendant, not only the root, without relaxing visibility or label checks.
        if (!node.refresh()) return null;
        CharSequence value = description ? node.getContentDescription() : node.getText();
        if (value != null && text.equalsIgnoreCase(value.toString()) && node.isVisibleToUser()
                && (!button || "android.widget.Button".contentEquals(node.getClassName()))
                && (!clickable || clickableAncestor(node))) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findIn(child, text, description, button, clickable);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    private static boolean clickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = AccessibilityNodeInfo.obtain(node);
        try {
            while (current != null) {
                if (current.isClickable()) return true;
                AccessibilityNodeInfo parent = current.getParent();
                current.recycle();
                current = parent;
            }
            return false;
        } finally { if (current != null) current.recycle(); }
    }

    private void tapPickerImage(AccessibilityNodeInfo image) {
        Rect bounds = new Rect();
        try {
            check(image.refresh(), "Synthetic document node detached before the touch");
            String pkg = image.getPackageName() == null ? "" : image.getPackageName().toString();
            check("com.android.documentsui".equals(pkg) || "com.google.android.documentsui".equals(pkg),
                    "Image selection left the system document picker");
            image.getBoundsInScreen(bounds);
            check(image.isVisibleToUser() && !bounds.isEmpty(), "Synthetic document is not visible");
        } finally { image.recycle(); }
        // Android 9's file label does not expose a clickable ancestor. Exercise the real
        // document-row touch; the caller still requires the selected pixels to be persisted.
        status("system picker document touch at " + bounds.toShortString());
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
            android.view.MotionEvent event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            try { check(getUiAutomation().injectInputEvent(event, true), "System document touch failed"); }
            finally { event.recycle(); }
            SystemClock.sleep(50);
        }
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
