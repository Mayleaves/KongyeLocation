package io.virtualapp.ui;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import io.virtualapp.clicker.ClickerController;

/** Reads real system grants and opens settings for this host, never for another build or guest package. */
public final class PermissionPanel {
    public enum Kind { LOCATION, NOTIFICATIONS, MEDIA, CAMERA, MICROPHONE, NEARBY, OVERLAY, INSTALL, SHORTCUTS, BATTERY, CLICKER }
    public enum Access { ALLOWED, DENIED, PARTIAL, UNKNOWN, NOT_REQUIRED }
    private final Activity host;
    private KSheet sheet;
    private LinearLayout rows;

    public PermissionPanel(Activity host) { this.host = host; }

    public static Access status(Context host, Kind kind) {
        switch (kind) {
            case LOCATION:
                if (granted(host, Manifest.permission.ACCESS_FINE_LOCATION)) return Access.ALLOWED;
                return granted(host, Manifest.permission.ACCESS_COARSE_LOCATION) ? Access.PARTIAL : Access.DENIED;
            case NOTIFICATIONS:
                NotificationManager notifications = host.getSystemService(NotificationManager.class);
                boolean runtime = Build.VERSION.SDK_INT < 33 || granted(host, Manifest.permission.POST_NOTIFICATIONS);
                return runtime && notifications != null && notifications.areNotificationsEnabled() ? Access.ALLOWED : Access.DENIED;
            case MEDIA:
                if (!MediaPermissions.hasAnyAccess(host)) return Access.DENIED;
                return Build.VERSION.SDK_INT >= 33 && !(granted(host, Manifest.permission.READ_MEDIA_IMAGES)
                        && granted(host, Manifest.permission.READ_MEDIA_VIDEO)) ? Access.PARTIAL : Access.ALLOWED;
            case CAMERA: return granted(host, Manifest.permission.CAMERA) ? Access.ALLOWED : Access.DENIED;
            case MICROPHONE: return granted(host, Manifest.permission.RECORD_AUDIO) ? Access.ALLOWED : Access.DENIED;
            case NEARBY:
                return Build.VERSION.SDK_INT < 33 ? Access.NOT_REQUIRED
                        : granted(host, Manifest.permission.NEARBY_WIFI_DEVICES) ? Access.ALLOWED : Access.DENIED;
            case OVERLAY: return Settings.canDrawOverlays(host) ? Access.ALLOWED : Access.DENIED;
            case INSTALL: return host.getPackageManager().canRequestPackageInstalls() ? Access.ALLOWED : Access.DENIED;
            case CLICKER: return ClickerController.isBackendAuthorized(host) ? Access.ALLOWED : Access.DENIED;
            case SHORTCUTS:
                // Support is not the manufacturer's permission grant. No portable API exposes that grant.
                return Access.UNKNOWN;
            case BATTERY:
                PowerManager power = host.getSystemService(PowerManager.class);
                return power != null && power.isIgnoringBatteryOptimizations(host.getPackageName()) ? Access.ALLOWED : Access.DENIED;
            default: throw new IllegalArgumentException("Unknown permission kind");
        }
    }

    private static boolean granted(Context host, String permission) {
        return host.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    public static Intent settingsIntent(Context host, Kind kind) {
        Uri packageUri = Uri.fromParts("package", host.getPackageName(), null);
        if (kind == Kind.NOTIFICATIONS) return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, host.getPackageName());
        if (kind == Kind.OVERLAY) return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri);
        if (kind == Kind.INSTALL) return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri);
        if (kind == Kind.BATTERY) return new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        if (kind == Kind.CLICKER) return ClickerController.backend(host) == io.virtualapp.clicker.ClickerBackend.SHIZUKU
                ? ClickerController.settingsIntent(host) : ClickerController.accessibilitySettingsIntent(host);
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri);
    }

    public void show() {
        if (sheet != null || host.isFinishing() || host.isDestroyed()) return;
        KSheet current = new KSheet(host, "权限检测与设置", "只按需开启；调试版与正式版的权限分别管理");
        sheet = current;
        rows = new LinearLayout(host);
        rows.setOrientation(LinearLayout.VERTICAL);
        current.getBody().addView(rows, new LinearLayout.LayoutParams(-1, -2));
        current.setOnDismissListener(() -> {
            if (sheet == current) { sheet = null; rows = null; }
        });
        refresh();
        current.addPrimaryButton("完成", null);
        current.show();
    }

    public void refresh() {
        if (rows == null || host.isFinishing() || host.isDestroyed()) return;
        UiTransitions.begin(rows);
        rows.removeAllViews();
        add(Kind.LOCATION, "定位", "为需要位置的分身提供系统定位权限；不会自动发起定位。");
        add(Kind.NOTIFICATIONS, "通知", "新消息提醒和桌面红点；后台静默通知不会被强制开启。");
        add(Kind.MEDIA, "照片和视频", "供分身选择相册内容；自定义图标仅需系统选图，可只允许选定图片。");
        add(Kind.CAMERA, "相机", "供分身拍照、扫码或视频；不会自动开启摄像头。");
        add(Kind.MICROPHONE, "麦克风", "供分身语音或会议使用；不会自动录音或解除静音。");
        add(Kind.NEARBY, "附近设备", "部分应用检查 Wi-Fi 或附近设备时需要，按应用需求开启。");
        add(Kind.OVERLAY, "悬浮窗", "供需要小窗的分身使用，不是后台保活保证。");
        add(Kind.INSTALL, "安装更新包", "下载更新后调起系统安装器；安装仍需你确认。");
        add(Kind.SHORTCUTS, "桌面快捷方式", "到本应用的「权限」或「其他权限」中查找此项；部分系统没有单独开关。");
        add(Kind.BATTERY, "电池优化", "豁免优化可能减少后台限制，但不能防止低内存、崩溃或强行停止。");
        add(Kind.CLICKER, "连点器执行权限", "仅在主动打开的目标中执行手动开始的点击，不记录页面文字。默认无障碍方式无需普通悬浮窗权限；可选 Shizuku 方式需 Shizuku 授权与普通悬浮窗权限。选择的方式在连点器设置中管理。");
    }

    private void add(Kind kind, String title, String purpose) {
        Access access = status(host, kind);
        String state = access == Access.ALLOWED ? (kind == Kind.BATTERY ? "已豁免优化" : "已允许")
                : access == Access.PARTIAL ? "部分允许" : access == Access.NOT_REQUIRED ? "无需单独授权"
                : access == Access.UNKNOWN ? "需到系统中确认" : "未允许";
        if (kind == Kind.SHORTCUTS) {
            ShortcutManager manager = host.getSystemService(ShortcutManager.class);
            if (manager == null || !manager.isRequestPinShortcutSupported()) state = "当前桌面不支持请求";
        }
        LinearLayout row = new LinearLayout(host);
        row.setTag("permission:" + kind.name());
        row.setOrientation(LinearLayout.VERTICAL);
        int padding = UiKit.dp(host, 14);
        row.setPadding(padding, padding, padding, padding);
        row.setBackground(UiKit.squircle(UiKit.sheetRowSurface(!UiKit.isDark()), UiKit.dp(host, 14)));
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(title, 15, UiKit.INK);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView status = text(state, 12, access == Access.DENIED ? UiKit.warningText() : UiKit.TEXT_2);
        header.addView(status);
        row.addView(header);
        TextView description = text(purpose, 12.5f, UiKit.TEXT_2);
        description.setPadding(0, UiKit.dp(host, 5), 0, UiKit.dp(host, 9));
        row.addView(description);
        TextView action = text("去系统设置 →", 13.5f, UiKit.ROSE_DARK);
        action.setTypeface(null, android.graphics.Typeface.BOLD);
        action.setContentDescription(title + " · 去系统设置");
        action.setPadding(UiKit.dp(host, 12), UiKit.dp(host, 10), UiKit.dp(host, 12), UiKit.dp(host, 10));
        action.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, UiKit.dp(host, 10)));
        UiKit.bindPressScale(action, 0.97f, () -> {
            if (kind == Kind.CLICKER) {
                if (ClickerController.backend(host) == io.virtualapp.clicker.ClickerBackend.SHIZUKU) {
                    host.startActivity(ClickerController.settingsIntent(host));
                    return;
                }
                if (!ClickerController.openAccessibilitySettings(host)) Toast.makeText(host,
                        "请在系统无障碍中选择「" + ClickerController.serviceLabel(host) + "」", Toast.LENGTH_LONG).show();
                return;
            }
            try { host.startActivity(settingsIntent(host, kind)); }
            catch (RuntimeException unavailable) {
                try { host.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", host.getPackageName(), null))); }
                catch (RuntimeException absent) { Toast.makeText(host, "请在系统应用管理中查看本应用权限", Toast.LENGTH_LONG).show(); }
            }
        }, null);
        row.addView(action, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (rows.getChildCount() > 0) lp.topMargin = UiKit.dp(host, 10);
        rows.addView(row, lp);
    }

    private TextView text(String label, float size, int color) {
        TextView view = new TextView(host);
        view.setText(label); view.setTextSize(size); view.setTextColor(color);
        return view;
    }

    public void dismiss() {
        if (sheet != null) sheet.dismiss();
        sheet = null; rows = null;
    }
}
