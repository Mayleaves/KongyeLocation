package io.virtualapp.settings;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.virtualapp.BuildConfig;
import io.virtualapp.clicker.ClickerController;
import io.virtualapp.ui.KSwitch;
import io.virtualapp.backup.BackupManager;
import io.virtualapp.location.AppLocationStore;
import io.virtualapp.location.LocationPickerActivity;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.KSheet;
import io.virtualapp.ui.UiKit;
import io.virtualapp.ui.ThemeTransition;
import io.virtualapp.ui.UiTransitions;
import io.virtualapp.ui.PermissionPanel;
import io.virtualapp.ui.UsageGuideSheet;
import io.virtualapp.update.AppUpdateManager;
import io.virtualapp.update.UpdateDialogHelper;
import io.virtualapp.update.UpdateHistoryActivity;

/**
 * Clean Unified Horizontal-Card Settings Screen (v0.9.0):
 * - Day / Night / System Appearance Mode (with dynamic Option D Dark #151827 / Pure White #FFFFFF launcher icon)
 * - Local SAF File Backup & Restore + WebDAV Cloud Backup & Restore
 * - Default Virtual Location, Saved Places, Notification Red Dots, Keep-Alive, Cleanup & Concise Guide
 */
public final class KongyeSettingsActivity extends Activity {

    private static final int REQ_PICK_GLOBAL_LOC = 301;
    private static final int REQ_LOCAL_BACKUP_EXPORT = 302;
    private static final int REQ_LOCAL_BACKUP_IMPORT = 303;
    private static final int REQ_LOCAL_BACKUP_DELETE = 304;
    private static final int REQ_LOCATION_DIAGNOSTIC_EXPORT = 305;
    private static final int REQ_MEDIA_PERMISSION = 306;
    private static final int REQ_BATTERY_WHITELIST = 307;

    private final ExecutorService bgWorker = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable batteryRecheck = this::refreshBatteryStatus;

    private TextView defaultLocValueView;
    private TextView favCountValueView;
    private TextView localBackupValueView;
    private TextView webdavValueView;
    private TextView notifyValueView;
    private TextView batteryValueView;
    private TextView updateValueView;
    private TextView mediaPermissionValueView;
    private TextView clickerValueView;
    private Dialog updateDialog;
    private boolean checkingUpdates;
    private String updateStatus;
    private KSheet keepAliveSheet;
    private ScrollView settingsScroll;
    private boolean renderedDark;
    private final ThemeTransition themeTransition = new ThemeTransition(this);
    private final PermissionPanel permissionPanel = new PermissionPanel(this);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildSettings();
    }

    private void buildSettings() {
        UiKit.syncTheme(this);
        UiKit.applySystemBars(this, false);
        final boolean dark = UiKit.isDark();
        renderedDark = dark;
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(UiKit.BG));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG);

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        // The pinned bar has its own opaque surface and a boundary above the scroll region.
        FrameLayout appBar = new FrameLayout(this);
        appBar.setTag("settings-app-bar");
        appBar.setBackgroundColor(UiKit.BG);
        UiKit.applySoftShadow(appBar, 0f, dp(1));
        root.addView(appBar, new LinearLayout.LayoutParams(-1, dp(54)));
        FrameLayout navBar = new FrameLayout(this);
        navBar.setPadding(dp(20), dp(10), dp(20), dp(8));
        appBar.addView(navBar, new FrameLayout.LayoutParams(-1, -1));
        View barBoundary = new View(this);
        barBoundary.setBackgroundColor(UiKit.appBarDivider());
        barBoundary.setAlpha(0.55f);
        appBar.addView(barBoundary, new FrameLayout.LayoutParams(-1, Math.max(1, dp(1)), Gravity.BOTTOM));

        FrameLayout backBtn = new FrameLayout(this);
        backBtn.setContentDescription("返回");
        backBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(13)));
        KIconView backIco = new KIconView(this, KIconView.Type.BACK, UiKit.INK);
        backBtn.addView(backIco, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(backBtn, 0.92f, this::finish, null);
        navBar.addView(backBtn, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.START | Gravity.CENTER_VERTICAL));

        TextView navTitle = new TextView(this);
        navTitle.setText("设置");
        navTitle.setTextSize(17.5f);
        navTitle.setTypeface(null, Typeface.BOLD);
        navTitle.setLetterSpacing(0.04f);
        navTitle.setTextColor(UiKit.INK);
        navBar.addView(navTitle, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // The fade lives above scrolling content, without moving the bar or intercepting input.
        FrameLayout scrollRegion = new FrameLayout(this);
        root.addView(scrollRegion, new LinearLayout.LayoutParams(-1, 0, 1f));
        ScrollView scroll = new ScrollView(this);
        settingsScroll = scroll;
        scroll.setVerticalScrollBarEnabled(false);
        scrollRegion.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        View scrollEdge = new View(this);
        scrollEdge.setTag("settings-scroll-edge");
        scrollEdge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrollEdge.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{UiKit.BG, UiKit.BG & 0x00FFFFFF}));
        scrollEdge.setAlpha(0f);
        scrollRegion.addView(scrollEdge, new FrameLayout.LayoutParams(-1, dp(18), Gravity.TOP));
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            float strength = Math.min(1f, Math.max(0, y) / (float) Math.max(1, dp(18)));
            appBar.setElevation(dp(1) + dp(5) * strength);
            barBoundary.setAlpha(0.55f + 0.45f * strength);
            scrollEdge.setAlpha(strength);
        });

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(6), dp(18), dp(32));
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));

        // Section 0: Inline 3-Segment Appearance Switcher (Zero extra click!)
        addSectionHeader(body, "外观", false);
        body.addView(buildThemeSegmentedControl(dark), new LinearLayout.LayoutParams(-1, -2));

        TextView themeHint = new TextView(this);
        themeHint.setText("切换主题即时生效，桌面图标随外观同步更新");
        themeHint.setTextSize(11.5f);
        themeHint.setTextColor(UiKit.TEXT_3);
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(-1, -2);
        thLp.topMargin = dp(7);
        thLp.leftMargin = dp(6);
        body.addView(themeHint, thLp);
        LinearLayout startupGroup = createGroupContainer(dark);
        KSwitch splashSwitch = new KSwitch(this);
        splashSwitch.setText("开屏动画");
        splashSwitch.setTextSize(15f);
        splashSwitch.setTextColor(UiKit.INK);
        splashSwitch.setContentDescription("开屏动画开关，关闭后直接进入首页");
        splashSwitch.setPadding(dp(16), dp(14), dp(16), dp(14));
        splashSwitch.setChecked(UiKit.isSplashEnabled(this));
        splashSwitch.setOnCheckedChangeListener((button, enabled) -> UiKit.setSplashEnabled(this, enabled));
        startupGroup.addView(splashSwitch, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams startupLp = new LinearLayout.LayoutParams(-1, -2);
        startupLp.topMargin = dp(12);
        body.addView(startupGroup, startupLp);
        TextView startupHint = new TextView(this);
        startupHint.setText("默认开启。关闭后跳过任意门动画，不影响应用分身、数据和定位。");
        startupHint.setTextSize(11.5f);
        startupHint.setTextColor(UiKit.TEXT_2);
        startupHint.setPadding(dp(6), dp(7), dp(6), 0);
        body.addView(startupHint, new LinearLayout.LayoutParams(-1, -2));

        // Section 1: 定位与收藏
        addSectionHeader(body, "定位与收藏", true);
        LinearLayout locGroup = createGroupContainer(dark);
        defaultLocValueView = addGroupRow(locGroup, KIconView.Type.PORTAL, "默认虚拟位置",
                "未设置", true, this::openGlobalLocationPicker);
        favCountValueView = addGroupRow(locGroup, KIconView.Type.HEART, "常用地址收藏",
                "0 处", false, this::showFavoritesSheet);
        body.addView(locGroup, new LinearLayout.LayoutParams(-1, -2));

        // Section 2: 备份与同步
        addSectionHeader(body, "备份与同步", true);
        LinearLayout backupGroup = createGroupContainer(dark);
        localBackupValueView = addGroupRow(backupGroup, KIconView.Type.FOLDER, "本地备份",
                "导出 / 恢复", true, this::showLocalBackupSheet);
        webdavValueView = addGroupRow(backupGroup, KIconView.Type.CLOUD, "WebDAV 云备份",
                "未配置", false, this::showWebDavSheet);
        body.addView(backupGroup, new LinearLayout.LayoutParams(-1, -2));

        // Section 3: 通知与运行
        addSectionHeader(body, "通知与运行", true);
        LinearLayout runtimeGroup = createGroupContainer(dark);
        addGroupRow(runtimeGroup, KIconView.Type.SHIELD, "权限检测与设置", "状态 / 用途 / 去开启", true,
                permissionPanel::show);
        clickerValueView = addGroupRow(runtimeGroup, KIconView.Type.TARGET, "连点器", "默认关闭", true,
                () -> startActivity(ClickerController.settingsIntent(this)));
        mediaPermissionValueView = addGroupRow(runtimeGroup, KIconView.Type.FOLDER, "照片和视频",
                "检查中", true, this::showMediaPermissions);
        notifyValueView = addGroupRow(runtimeGroup, KIconView.Type.BELL, "消息通知与红点",
                "仅新消息", true, this::openNotificationSettings);
        batteryValueView = addGroupRow(runtimeGroup, KIconView.Type.SHIELD, "后台运行设置",
                "检查中", true, this::requestBatteryWhitelist);
        addGroupRow(runtimeGroup, KIconView.Type.INFO, "保活说明", "方案与限制", true, this::showKeepAliveOptions);
        addGroupRow(runtimeGroup, KIconView.Type.REFRESH, "清理空间后台",
                "释放内存", true, () -> {
                    if (VirtualCore.get().isStartup()) {
                        VirtualCore.get().killAllApps();
                        Toast.makeText(this, "已清理空间内后台进程", Toast.LENGTH_SHORT).show();
                    }
                });
        addGroupRow(runtimeGroup, KIconView.Type.INFO, "喜鹊定位诊断",
                "记录 / 标记 / 导出", false, this::showLocationDiagnostics);
        body.addView(runtimeGroup, new LinearLayout.LayoutParams(-1, -2));

        // Section 4: 关于与更新
        addSectionHeader(body, "关于与更新", true);
        LinearLayout aboutGroup = createGroupContainer(dark);
        updateValueView = addGroupRow(aboutGroup, KIconView.Type.DOWNLOAD, "检查更新",
                "v" + BuildConfig.VERSION_NAME, true,
                this::checkForUpdates);
        addGroupRow(aboutGroup, KIconView.Type.INFO, "更新公告", "v" + BuildConfig.VERSION_NAME, true,
                () -> updateDialog = UpdateDialogHelper.showCurrentAnnouncement(this));
        addGroupRow(aboutGroup, KIconView.Type.HISTORY, "更新历史",
                "", true,
                () -> startActivity(new Intent(this, UpdateHistoryActivity.class)));
        addGroupRow(aboutGroup, KIconView.Type.INFO, "使用说明",
                "", false, () -> UsageGuideSheet.show(this, false, null));
        body.addView(aboutGroup, new LinearLayout.LayoutParams(-1, -2));

        // Subtle Brand Footer with clickable GitHub Octocat Icon
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(12), dp(22), dp(12), dp(6));

        TextView footVer = new TextView(this);
        footVer.setText("空叶定位 · v" + BuildConfig.VERSION_NAME);
        footVer.setTextSize(12f);
        footVer.setTextColor(UiKit.TEXT_3);
        footer.addView(footVer);

        View footDot = new View(this);
        footDot.setBackground(UiKit.squircle(UiKit.TEXT_3, dp(2)));
        LinearLayout.LayoutParams fdLp = new LinearLayout.LayoutParams(dp(3), dp(3));
        fdLp.leftMargin = dp(10);
        fdLp.rightMargin = dp(10);
        footer.addView(footDot, fdLp);

        LinearLayout footGh = new LinearLayout(this);
        footGh.setOrientation(LinearLayout.HORIZONTAL);
        footGh.setGravity(Gravity.CENTER_VERTICAL);
        footGh.setContentDescription("GitHub 仓库");
        footGh.setPadding(dp(6), dp(4), dp(6), dp(4));
        KIconView footGhIco = new KIconView(this, KIconView.Type.GITHUB, UiKit.TEXT_2);
        footGh.addView(footGhIco, new LinearLayout.LayoutParams(dp(16), dp(16)));
        UiKit.bindPressScale(footGh, 0.90f, () ->
                AppUpdateManager.openUrl(this, AppUpdateManager.REPO_URL), null);
        footer.addView(footGh);

        body.addView(footer, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        refreshValues();
        // Home already checks silently. Opening settings must not duplicate that request.
    }

    private View buildThemeSegmentedControl(boolean dark) {
        int curMode = UiKit.getThemeMode(this);
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setPadding(dp(4), dp(4), dp(4), dp(4));
        int trackBg = dark ? 0xFF1A1D28 : 0xFFF2F4F8;
        track.setBackground(UiKit.squircle(trackBg, dp(16)));

        addThemeSegment(track, KIconView.Type.MOON, "暗色", UiKit.MODE_DARK, curMode == UiKit.MODE_DARK, dark);
        addThemeSegment(track, KIconView.Type.SUN, "亮色", UiKit.MODE_LIGHT, curMode == UiKit.MODE_LIGHT, dark);
        addThemeSegment(track, KIconView.Type.SPARK, "跟随系统", UiKit.MODE_SYSTEM, curMode == UiKit.MODE_SYSTEM, dark);
        return track;
    }

    private void addThemeSegment(LinearLayout track, KIconView.Type icon, String label,
                                 final int mode, boolean selected, boolean dark) {
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setGravity(Gravity.CENTER);
        seg.setPadding(dp(8), dp(11), dp(8), dp(11));

        if (selected) {
            int activeBg = dark ? 0xFF282D3F : 0xFFFFFFFF;
            int activeBorder = dark ? 0xFF394058 : 0xFFE5E8F0;
            seg.setBackground(UiKit.squircleBorder(activeBg, activeBorder, 1f, dp(12.5f)));
            if (!dark) {
                UiKit.applySoftShadow(seg, dp(12.5f), dp(2));
            }
        }

        int icoTint;
        if (selected) {
            if (mode == UiKit.MODE_LIGHT) icoTint = 0xFFE68A2E;
            else if (mode == UiKit.MODE_DARK) icoTint = dark ? 0xFFFFDF9E : UiKit.INK;
            else icoTint = UiKit.ROSE;
        } else {
            icoTint = UiKit.TEXT_2;
        }
        KIconView ico = new KIconView(this, icon, icoTint);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        iLp.rightMargin = dp(6);
        seg.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(13.5f);
        tv.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(selected ? UiKit.INK : UiKit.TEXT_2);
        seg.addView(tv);

        UiKit.bindPressScale(seg, 0.96f, () -> {
            if (UiKit.getThemeMode(this) != mode) {
                applyThemeChoice(mode, seg);
            }
        }, null);
        track.addView(seg, new LinearLayout.LayoutParams(0, -2, 1f));
    }

    private LinearLayout createGroupContainer(boolean dark) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        int groupBg = dark ? 0xFF1B1E2A : 0xFFF7F8FA;
        int groupBorder = dark ? 0xFF282D3E : 0xFFECEFF5;
        group.setBackground(UiKit.squircleBorder(groupBg, groupBorder, 0.8f, dp(18)));
        return group;
    }

    private void addSectionHeader(LinearLayout parent, String text, boolean topMargin) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(12f);
        label.setTypeface(null, Typeface.BOLD);
        label.setLetterSpacing(0.06f);
        label.setTextColor(UiKit.TEXT_3);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (topMargin) lp.topMargin = dp(20);
        lp.bottomMargin = dp(8);
        lp.leftMargin = dp(6);
        parent.addView(label, lp);
    }

    private TextView addGroupRow(LinearLayout group, KIconView.Type icon, String title,
                                 String initialValue, boolean showDivider, Runnable onClick) {
        return addGroupRowInternal(group, icon, title, initialValue, null, showDivider, onClick);
    }

    private void addGroupRowWithTrailingIcon(LinearLayout group, KIconView.Type icon, String title,
                                             KIconView.Type trailingIcon, boolean showDivider, Runnable onClick) {
        addGroupRowInternal(group, icon, title, "", trailingIcon, showDivider, onClick);
    }

    private TextView addGroupRowInternal(LinearLayout group, KIconView.Type icon, String title,
                                         String initialValue, KIconView.Type trailingIcon,
                                         boolean showDivider, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14.5f), dp(14), dp(14.5f));

        KIconView ico = new KIconView(this, icon, UiKit.isDark() ? 0xFFDAD5CE : 0xFF3E4350);
        ico.setStrokeWidthDp(1.9f);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(19), dp(19));
        iLp.rightMargin = dp(14);
        row.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(15f);
        tv.setTextColor(UiKit.INK);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView valView = new TextView(this);
        valView.setText(initialValue != null ? initialValue : "");
        valView.setTextSize(13f);
        valView.setTextColor(UiKit.TEXT_2);
        valView.setMaxWidth(dp(145));
        valView.setSingleLine(true);
        valView.setEllipsize(TextUtils.TruncateAt.END);
        valView.setVisibility(TextUtils.isEmpty(initialValue) ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(-2, -2);
        vLp.leftMargin = dp(8);
        row.addView(valView, vLp);

        if (trailingIcon != null) {
            KIconView tIco = new KIconView(this, trailingIcon, UiKit.TEXT_2);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(17), dp(17));
            tLp.leftMargin = dp(8);
            row.addView(tIco, tLp);
        }

        KIconView chev = new KIconView(this, KIconView.Type.CHEVRON_RIGHT, UiKit.TEXT_3);
        chev.setStrokeWidthDp(1.8f);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        cLp.leftMargin = dp(6);
        row.addView(chev, cLp);

        UiKit.bindPressScale(row, 0.985f, onClick, null);
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));

        if (showDivider) {
            View div = new View(this);
            div.setBackgroundColor(UiKit.isDark() ? 0xFF262A3A : 0xFFEAEDF4);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.6f)));
            dLp.leftMargin = dp(49);
            dLp.rightMargin = dp(14);
            group.addView(div, dLp);
        }
        return valView;
    }

    @Override
    protected void onResume() {
        super.onResume();
        try { ClickerController.onHostUiResumed(this); }
        catch (RuntimeException error) { android.util.Log.w("KongyeClicker", "Unable to pause host tools", error); }
        UiKit.syncTheme(this);
        if (renderedDark != UiKit.isDark()) buildSettings();
        refreshValues();
        permissionPanel.refresh();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Some system confirmation dialogs only return window focus.
        if (hasFocus && batteryValueView != null) refreshBatteryStatus();
        if (hasFocus) {
            permissionPanel.refresh();
            refreshClickerStatus();
        }
    }

    @Override
    protected void onPause() {
        themeTransition.finish();
        mainHandler.removeCallbacks(batteryRecheck);
        super.onPause();
    }

    private void refreshValues() {
        mediaPermissionValueView.setText(io.virtualapp.ui.MediaPermissions.description(this));
        AppLocationStore.LocationConfig globalCfg = AppLocationStore.getGlobalConfig(this);
        if (globalCfg.mode == AppLocationStore.MODE_GLOBAL && globalCfg.point != null) {
            String label = !globalCfg.name.isEmpty() ? globalCfg.name : globalCfg.point.formatShort();
            defaultLocValueView.setText(label);
            defaultLocValueView.setTextColor(UiKit.TEXT_2);
            defaultLocValueView.setVisibility(View.VISIBLE);
        } else {
            defaultLocValueView.setText("未设置");
            defaultLocValueView.setTextColor(UiKit.TEXT_2);
            defaultLocValueView.setVisibility(View.VISIBLE);
        }

        int favCount = AppLocationStore.getFavorites(this).size();
        favCountValueView.setText(favCount > 0 ? (favCount + " 处") : "未添加");
        favCountValueView.setTextColor(UiKit.TEXT_2);
        favCountValueView.setVisibility(View.VISIBLE);

        String lastLocal = BackupManager.getLastLocalBackupStatus(this);
        localBackupValueView.setText(lastLocal.isEmpty() ? "导出 / 恢复" : lastLocal);
        localBackupValueView.setTextColor(UiKit.TEXT_2);
        localBackupValueView.setVisibility(View.VISIBLE);

        BackupManager.WebDavConfig dav = BackupManager.getWebDavConfig(this);
        String lastDav = BackupManager.getLastWebDavSyncStatus(this);
        if (dav.isConfigured()) {
            webdavValueView.setText(lastDav.isEmpty() ? "已配置" : lastDav);
        } else {
            webdavValueView.setText("未配置");
        }
        webdavValueView.setTextColor(UiKit.TEXT_2);
        webdavValueView.setVisibility(View.VISIBLE);

        boolean notifyOk = areNotificationsAllowed();
        notifyValueView.setText(notifyOk ? "仅新消息" : "去开启");
        notifyValueView.setTextColor(notifyOk ? UiKit.TEXT_2 : UiKit.ROSE_DARK);
        notifyValueView.setVisibility(View.VISIBLE);

        refreshBatteryStatus();
        refreshUpdateCard();
        refreshClickerStatus();
    }

    private void refreshClickerStatus() {
        if (clickerValueView == null) return;
        try {
            clickerValueView.setText(ClickerController.statusText(this));
            clickerValueView.setTextColor(ClickerController.isEnabled(this)
                    && !ClickerController.isServiceEnabled(this) ? UiKit.warningText() : UiKit.TEXT_2);
        } catch (RuntimeException unavailable) {
            clickerValueView.setText("暂不可用");
            clickerValueView.setTextColor(UiKit.warningText());
        }
        clickerValueView.setVisibility(View.VISIBLE);
    }

    private void checkForUpdates() {
        if (updateDialog != null && updateDialog.isShowing()) return;
        checkingUpdates = true;
        updateStatus = null;
        refreshUpdateCard();
        updateDialog = UpdateDialogHelper.showCheckUpdateDialog(this, null, (latest, error) -> {
            if (isFinishing() || isDestroyed()) return;
            checkingUpdates = false;
            if (latest == null) updateStatus = "已取消检查".equals(error) ? "已取消" : "检查失败，点此重试";
            else updateStatus = latest.isNewerThanCurrent() ? "有新版 v" + latest.versionName
                    : latest.isCurrentVersion() ? "已是最新" : "本地版本较新";
            refreshUpdateCard();
        });
    }

    private void refreshUpdateCard() {
        if (updateValueView == null) return;
        if (updateValueView.getParent() instanceof ViewGroup) {
            ViewGroup row = (ViewGroup) updateValueView.getParent();
            if (row.getParent() instanceof ViewGroup) UiTransitions.begin((ViewGroup) row.getParent());
        }
        if (checkingUpdates || updateStatus != null) {
            updateValueView.setText(checkingUpdates ? "检查中…" : updateStatus);
            updateValueView.setTextSize(12f);
            updateValueView.setTypeface(null, Typeface.NORMAL);
            updateValueView.setTextColor(updateStatus != null && updateStatus.startsWith("检查失败") ? UiKit.ROSE_DARK : UiKit.TEXT_2);
            updateValueView.setPadding(0, 0, 0, 0);
            updateValueView.setBackground(null);
            updateValueView.setVisibility(View.VISIBLE);
            return;
        }
        AppUpdateManager.ReleaseInfo cached = AppUpdateManager.getCachedLatest(this);
        if (cached != null && cached.isNewerThanCurrent()) {
            updateValueView.setText("有新版 v" + cached.versionName);
            updateValueView.setTextSize(11.5f);
            updateValueView.setTypeface(null, Typeface.BOLD);
            updateValueView.setTextColor(0xFFFAF4EC);
            updateValueView.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
            updateValueView.setBackground(UiKit.squircle(UiKit.ROSE, dp(9)));
        } else {
            updateValueView.setText("v" + BuildConfig.VERSION_NAME);
            updateValueView.setTextSize(13f);
            updateValueView.setTypeface(null, Typeface.NORMAL);
            updateValueView.setTextColor(UiKit.TEXT_2);
            updateValueView.setPadding(0, 0, 0, 0);
            updateValueView.setBackground(null);
        }
        updateValueView.setVisibility(View.VISIBLE);
    }

    private void showThemeModeSheet() {
        int cur = UiKit.getThemeMode(this);
        KSheet sheet = new KSheet(this, "日夜外观模式", "应用界面与桌面图标底色将同步切换");
        sheet.addOption(
                KIconView.Type.MOON,
                cur == UiKit.MODE_DARK ? "暗色模式（当前）" : "暗色模式",
                "深暮石板底界面 + 深色星芒折角针图标",
                false,
                () -> applyThemeChoice(UiKit.MODE_DARK));
        sheet.addOption(
                KIconView.Type.SUN,
                cur == UiKit.MODE_LIGHT ? "亮色模式（当前）" : "亮色模式",
                "纯白背景界面 (#FFFFFF) + 纯白底星芒折角针图标",
                false,
                () -> applyThemeChoice(UiKit.MODE_LIGHT));
        sheet.addOption(
                KIconView.Type.SPARK,
                cur == UiKit.MODE_SYSTEM ? "跟随系统（当前）" : "跟随系统",
                "随手机系统日夜设置自动切换界面与图标",
                false,
                () -> applyThemeChoice(UiKit.MODE_SYSTEM));
        sheet.show();
    }

    private void applyThemeChoice(int mode) { applyThemeChoice(mode, null); }

    private void applyThemeChoice(int mode, View origin) {
        if (themeTransition.isRunning()) return;
        int scrollY = settingsScroll == null ? 0 : settingsScroll.getScrollY();
        themeTransition.change(origin, () -> {
            UiKit.setThemeMode(this, mode);
            setResult(RESULT_OK);
            buildSettings();
            settingsScroll.post(() -> settingsScroll.scrollTo(0, scrollY));
        });
    }

    private void showLocalBackupSheet() {
        final KSheet sheet = new KSheet(
                this,
                "本地备份与恢复",
                "包含全部应用的独立定位配置、默认位置与收藏地址");
        sheet.addOption(
                KIconView.Type.FOLDER,
                "导出备份到本地文件",
                "生成 JSON 备份文件，可保存到手机下载或文档目录",
                false,
                () -> {
                    try {
                        startActivityForResult(BackupManager.createLocalExportIntent(), REQ_LOCAL_BACKUP_EXPORT);
                    } catch (Throwable e) {
                        Toast.makeText(this, "无法打开系统文件保存器", Toast.LENGTH_SHORT).show();
                    }
                });
        sheet.addOption(
                KIconView.Type.REFRESH,
                "从本地文件导入恢复",
                "选择之前导出的空叶定位 JSON 备份文件立即还原",
                false,
                () -> {
                    try {
                        startActivityForResult(BackupManager.createLocalImportIntent(), REQ_LOCAL_BACKUP_IMPORT);
                    } catch (Throwable e) {
                        Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
                    }
                });

        List<BackupManager.LocalBackupRecord> localRecords = BackupManager.listLocalBackups(this);
        if (!localRecords.isEmpty()) {
            TextView recHeader = new TextView(this);
            recHeader.setText("已导出的本地备份（点击可恢复或删除）");
            recHeader.setTextSize(12f);
            recHeader.setTypeface(null, Typeface.BOLD);
            recHeader.setTextColor(UiKit.TEXT_2);
            LinearLayout.LayoutParams rhLp = new LinearLayout.LayoutParams(-1, -2);
            rhLp.topMargin = dp(8);
            rhLp.bottomMargin = dp(8);
            rhLp.leftMargin = dp(4);
            sheet.getBody().addView(recHeader, rhLp);

            for (final BackupManager.LocalBackupRecord rec : localRecords) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(13), dp(11), dp(10), dp(11));
                row.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(15)));

                LinearLayout infoCol = new LinearLayout(this);
                infoCol.setOrientation(LinearLayout.VERTICAL);

                TextView nameTv = new TextView(this);
                nameTv.setText(rec.displayName);
                nameTv.setTextSize(13.5f);
                nameTv.setTypeface(null, Typeface.BOLD);
                nameTv.setTextColor(UiKit.INK);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                infoCol.addView(nameTv);

                String meta = rec.exportedAt
                        + (rec.sizeBytes > 0L ? (" · " + AppUpdateManager.formatBytes(rec.sizeBytes)) : "");
                TextView metaTv = new TextView(this);
                metaTv.setText(meta);
                metaTv.setTextSize(11f);
                metaTv.setTextColor(UiKit.TEXT_2);
                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(-2, -2);
                mLp.topMargin = dp(2);
                infoCol.addView(metaTv, mLp);

                row.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));

                TextView restorePill = new TextView(this);
                restorePill.setText("恢复");
                restorePill.setTextSize(11.5f);
                restorePill.setTypeface(null, Typeface.BOLD);
                restorePill.setTextColor(UiKit.ROSE_DARK);
                restorePill.setPadding(dp(10), dp(5.5f), dp(10), dp(5.5f));
                restorePill.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(9)));
                LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(-2, -2);
                rpLp.leftMargin = dp(8);
                row.addView(restorePill, rpLp);

                FrameLayout delBtn = new FrameLayout(this);
                delBtn.setContentDescription("删除此本地备份");
                delBtn.setBackground(UiKit.squircle(UiKit.isDark() ? 0xFF332025 : 0xFFFFECEE, dp(9)));
                KIconView trashIco = new KIconView(this, KIconView.Type.TRASH, 0xFFD94850);
                delBtn.addView(trashIco, new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
                LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(dp(30), dp(28));
                dbLp.leftMargin = dp(6);
                row.addView(delBtn, dbLp);

                UiKit.bindPressScale(restorePill, 0.94f, () -> {
                    sheet.dismiss();
                    restoreLocalBackupUri(Uri.parse(rec.uriString));
                }, null);
                UiKit.bindPressScale(delBtn, 0.92f, () -> {
                    sheet.dismiss();
                    confirmDeleteLocalBackup(Uri.parse(rec.uriString), rec.displayName);
                }, null);

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
                rLp.bottomMargin = dp(8);
                sheet.getBody().addView(row, rLp);
            }
        }

        sheet.addOption(
                KIconView.Type.TRASH,
                "删除本地备份文件",
                "从手机存储中选择要删除的 JSON 备份文件",
                true,
                () -> {
                    try {
                        startActivityForResult(BackupManager.createLocalDeleteIntent(), REQ_LOCAL_BACKUP_DELETE);
                    } catch (Throwable e) {
                        Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
                    }
                });
        sheet.show();
    }

    private void confirmDeleteLocalBackup(final Uri targetUri, final String displayName) {
        KSheet confirm = new KSheet(
                this,
                "删除本地备份？",
                "将从手机存储中删除「" + displayName + "」，删除后无法恢复");
        confirm.addOption(KIconView.Type.TRASH, "确认删除该本地备份", null, true, () -> {
            bgWorker.execute(() -> {
                try {
                    final String msg = BackupManager.deleteLocalBackup(getApplicationContext(), targetUri);
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        refreshValues();
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    final String err = e.getMessage() != null ? e.getMessage() : "删除失败";
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        refreshValues();
                        Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                    });
                }
            });
        });
        confirm.show();
    }

    private void restoreLocalBackupUri(final Uri srcUri) {
        final boolean wasDark = UiKit.isDark();
        bgWorker.execute(() -> {
            try {
                final BackupManager.RestoreSummary sum =
                        BackupManager.restoreBackupFromUri(getApplicationContext(), srcUri);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setResult(RESULT_OK);
                    refreshValues();
                    Toast.makeText(this, sum.toDisplayMessage(), Toast.LENGTH_LONG).show();
                    if (UiKit.isDark() != wasDark) {
                        recreate();
                    }
                });
            } catch (Throwable e) {
                mainHandler.post(() -> Toast.makeText(
                        this, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showWebDavSheet() {
        final BackupManager.WebDavConfig cur = BackupManager.getWebDavConfig(this);
        final KSheet sheet = new KSheet(
                this,
                "WebDAV 云备份",
                "如使用坚果云，请填入 https://dav.jianguoyun.com/dav/ 与应用密码");
        LinearLayout body = sheet.getBody();

        final EditText urlEdit = buildStyledInput(
                "服务器地址 (如 https://dav.jianguoyun.com/dav/)",
                cur.serverUrl,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        body.addView(urlEdit, new LinearLayout.LayoutParams(-1, -2));

        final EditText userEdit = buildStyledInput(
                "账号 / 用户名",
                cur.username,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(-1, -2);
        uLp.topMargin = dp(8);
        body.addView(userEdit, uLp);

        final EditText passEdit = buildStyledInput(
                "应用密码 / 授权码",
                cur.password,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(-1, -2);
        pLp.topMargin = dp(8);
        body.addView(passEdit, pLp);

        final EditText dirEdit = buildStyledInput(
                "远程目录 (默认 /KongyeLocation/)",
                cur.remoteDir,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, -2);
        dLp.topMargin = dp(8);
        body.addView(dirEdit, dLp);

        final TextView statusView = new TextView(this);
        String lastSync = BackupManager.getLastWebDavSyncStatus(this);
        statusView.setText(lastSync.isEmpty() ? "提示：保存后可一键上传或从云端恢复" : ("上次同步：" + lastSync));
        statusView.setTextSize(12f);
        statusView.setTextColor(UiKit.TEXT_2);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, -2);
        stLp.topMargin = dp(8);
        stLp.leftMargin = dp(4);
        body.addView(statusView, stLp);

        // Action Row: Test Connection & Restore from Cloud
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(-1, dp(44));
        arLp.topMargin = dp(12);
        body.addView(actionRow, arLp);

        final TextView testBtn = buildSecondaryActionBtn("测试连接并保存");
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(0, -1, 1f);
        tbLp.rightMargin = dp(6);
        actionRow.addView(testBtn, tbLp);

        final TextView restoreBtn = buildSecondaryActionBtn("从云端恢复");
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(0, -1, 1f);
        rbLp.leftMargin = dp(6);
        actionRow.addView(restoreBtn, rbLp);

        final TextView uploadBtn = new TextView(this);
        uploadBtn.setText("立即上传备份到 WebDAV");
        uploadBtn.setTextSize(15f);
        uploadBtn.setTypeface(null, Typeface.BOLD);
        uploadBtn.setTextColor(Color.WHITE);
        uploadBtn.setGravity(Gravity.CENTER);
        uploadBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(15)));
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(-1, dp(48));
        upLp.topMargin = dp(10);
        body.addView(uploadBtn, upLp);

        // Destructive Row: Delete Remote Cloud Backup & Clear Saved WebDAV Config
        LinearLayout dangerRow = new LinearLayout(this);
        dangerRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(-1, dp(42));
        drLp.topMargin = dp(10);
        body.addView(dangerRow, drLp);

        final TextView deleteCloudBtn = buildDestructiveActionBtn("删除云端备份");
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(0, -1, 1f);
        dcLp.rightMargin = dp(6);
        dangerRow.addView(deleteCloudBtn, dcLp);

        final TextView clearCfgBtn = buildDestructiveActionBtn("清除云端配置");
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(0, -1, 1f);
        ccLp.leftMargin = dp(6);
        dangerRow.addView(clearCfgBtn, ccLp);

        UiKit.bindPressScale(testBtn, 0.96f, () -> {
            final BackupManager.WebDavConfig cfg = readWebDavInputs(urlEdit, userEdit, passEdit, dirEdit);
            BackupManager.saveWebDavConfig(this, cfg);
            refreshValues();
            statusView.setText("正在连接验证 WebDAV 服务器…");
            statusView.setTextColor(UiKit.TEXT_2);
            bgWorker.execute(() -> {
                try {
                    final String ok = BackupManager.testWebDavConnection(cfg);
                    mainHandler.post(() -> {
                        statusView.setText(ok);
                        statusView.setTextColor(UiKit.isDark() ? 0xFF8CD4C4 : 0xFF1F9A7E);
                        Toast.makeText(this, ok, Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    final String err = e.getMessage() != null ? e.getMessage() : "连接失败";
                    mainHandler.post(() -> {
                        statusView.setText(err);
                        statusView.setTextColor(0xFFD94850);
                    });
                }
            });
        }, null);

        UiKit.bindPressScale(uploadBtn, 0.97f, () -> {
            final BackupManager.WebDavConfig cfg = readWebDavInputs(urlEdit, userEdit, passEdit, dirEdit);
            BackupManager.saveWebDavConfig(this, cfg);
            statusView.setText("正在上传备份至 WebDAV…");
            statusView.setTextColor(UiKit.TEXT_2);
            bgWorker.execute(() -> {
                try {
                    final String msg = BackupManager.uploadToWebDav(getApplicationContext(), cfg);
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        statusView.setText(msg);
                        statusView.setTextColor(UiKit.isDark() ? 0xFF8CD4C4 : 0xFF1F9A7E);
                        refreshValues();
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    final String err = e.getMessage() != null ? e.getMessage() : "上传失败";
                    mainHandler.post(() -> {
                        statusView.setText(err);
                        statusView.setTextColor(0xFFD94850);
                    });
                }
            });
        }, null);

        UiKit.bindPressScale(restoreBtn, 0.96f, () -> {
            final BackupManager.WebDavConfig cfg = readWebDavInputs(urlEdit, userEdit, passEdit, dirEdit);
            BackupManager.saveWebDavConfig(this, cfg);
            statusView.setText("正在从 WebDAV 下载备份并恢复…");
            statusView.setTextColor(UiKit.TEXT_2);
            final boolean wasDark = UiKit.isDark();
            bgWorker.execute(() -> {
                try {
                    final BackupManager.RestoreSummary sum =
                            BackupManager.restoreFromWebDav(getApplicationContext(), cfg);
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        setResult(RESULT_OK);
                        Toast.makeText(this, sum.toDisplayMessage(), Toast.LENGTH_LONG).show();
                        statusView.setText(sum.toDisplayMessage());
                        statusView.setTextColor(UiKit.isDark() ? 0xFF8CD4C4 : 0xFF1F9A7E);
                        refreshValues();
                        if (UiKit.isDark() != wasDark) {
                            recreate();
                        }
                    });
                } catch (Throwable e) {
                    final String err = e.getMessage() != null ? e.getMessage() : "恢复失败";
                    mainHandler.post(() -> {
                        statusView.setText(err);
                        statusView.setTextColor(0xFFD94850);
                    });
                }
            });
        }, null);

        UiKit.bindPressScale(deleteCloudBtn, 0.96f, () -> {
            final BackupManager.WebDavConfig cfg = readWebDavInputs(urlEdit, userEdit, passEdit, dirEdit);
            KSheet confirm = new KSheet(
                    this,
                    "删除云端备份？",
                    "将删除 WebDAV 服务器上的 " + cfg.remoteDir + "kongye_location_backup.json 文件");
            confirm.addOption(KIconView.Type.TRASH, "确认删除云端备份", null, true, () -> {
                statusView.setText("正在删除 WebDAV 云端备份…");
                statusView.setTextColor(UiKit.TEXT_2);
                bgWorker.execute(() -> {
                    try {
                        final String msg = BackupManager.deleteFromWebDav(getApplicationContext(), cfg);
                        mainHandler.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            statusView.setText(msg);
                            statusView.setTextColor(UiKit.isDark() ? 0xFF8CD4C4 : 0xFF1F9A7E);
                            refreshValues();
                            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                        });
                    } catch (Throwable e) {
                        final String err = e.getMessage() != null ? e.getMessage() : "删除失败";
                        mainHandler.post(() -> {
                            statusView.setText(err);
                            statusView.setTextColor(0xFFD94850);
                        });
                    }
                });
            });
            confirm.show();
        }, null);

        UiKit.bindPressScale(clearCfgBtn, 0.96f, () -> {
            KSheet confirm = new KSheet(
                    this,
                    "清除 WebDAV 配置？",
                    "仅清除本机保存的服务器地址与账号密码，不影响云端已有文件");
            confirm.addOption(KIconView.Type.TRASH, "确认清除本机配置", null, true, () -> {
                BackupManager.clearWebDavConfig(this);
                urlEdit.setText("");
                userEdit.setText("");
                passEdit.setText("");
                dirEdit.setText("/KongyeLocation/");
                statusView.setText("已清除本机 WebDAV 配置");
                statusView.setTextColor(UiKit.TEXT_2);
                refreshValues();
                Toast.makeText(this, "已清除 WebDAV 配置", Toast.LENGTH_SHORT).show();
            });
            confirm.show();
        }, null);

        sheet.show();
    }

    private BackupManager.WebDavConfig readWebDavInputs(EditText url, EditText user, EditText pass, EditText dir) {
        return new BackupManager.WebDavConfig(
                url.getText().toString(),
                user.getText().toString(),
                pass.getText().toString(),
                dir.getText().toString());
    }

    private EditText buildStyledInput(String hint, String initialText, int inputType) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(inputType);
        edit.setHint(hint);
        edit.setText(initialText != null ? initialText : "");
        edit.setTextSize(14f);
        edit.setTextColor(UiKit.INK);
        edit.setHintTextColor(UiKit.TEXT_3);
        edit.setPadding(dp(14), dp(11), dp(14), dp(11));
        edit.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(13)));
        return edit;
    }

    private TextView buildSecondaryActionBtn(String text) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(13.5f);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setTextColor(UiKit.INK);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(13)));
        return btn;
    }

    private TextView buildDestructiveActionBtn(String text) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(13f);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setTextColor(0xFFD94850);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(UiKit.squircleBorder(
                UiKit.isDark() ? 0xFF2D1D23 : 0xFFFFF2F3,
                UiKit.isDark() ? 0xFF512D35 : 0xFFF6CFD3,
                1f,
                dp(13)));
        return btn;
    }

    private boolean areNotificationsAllowed() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        return nm == null || nm.areNotificationsEnabled();
    }

    private void openGlobalLocationPicker() {
        Intent intent = new Intent(this, LocationPickerActivity.class);
        intent.putExtra(LocationPickerActivity.EXTRA_IS_GLOBAL, true);
        intent.putExtra(LocationPickerActivity.EXTRA_APP_LABEL, "默认位置");
        startActivityForResult(intent, REQ_PICK_GLOBAL_LOC);
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Throwable e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(fallback);
            } catch (Throwable ignored) {
            }
        }
    }

    private void showKeepAliveOptions() {
        if (keepAliveSheet != null) keepAliveSheet.dismiss();
        KSheet sheet = new KSheet(this, "后台保活方案", "电池优化豁免不等于进程永不退出");
        keepAliveSheet = sheet;
        sheet.setOnDismissListener(() -> { if (keepAliveSheet == sheet) keepAliveSheet = null; });
        TextView explanation = new TextView(this);
        explanation.setText("1. 系统后台设置：按需允许后台运行或自启动。电池优化豁免可以减少限制，但低内存、崩溃或强行停止仍会结束进程。\n\n"
                + "2. 最近任务锁定：用导航栏的最近任务按钮，或手势打开最近任务，找到空叶定位或分身卡片。部分系统可长按卡片、点卡片菜单或下拉卡片，选择锁形图标或「锁定」。它通常防止一键清理，不能保证系统永不回收；没有这项入口时不需要操作。\n\n"
                + "3. 恢复已有任务：如果进程仍在，正确返回原页面比重新启动更合适。要确认是否存在问题，需要切换前后的进程与任务记录；本次不改底层任务管理。\n\n"
                + "4. 可选前台服务：需要常驻通知并适配系统限制，会增加耗电，也不能保证所有分身一直存活。当前未启用此方案。\n\n"
                + "本次没有自动重拉分身、隐藏常驻通知或强制保活，不会改变账号、定位和现有分身行为。");
        explanation.setTextSize(14f);
        explanation.setTextColor(UiKit.INK);
        explanation.setLineSpacing(dp(3), 1f);
        sheet.getBody().addView(explanation, new LinearLayout.LayoutParams(-1, -2));
        sheet.addOption(KIconView.Type.SHIELD, "检查电池优化设置", "只调整系统允许的后台选项", false, this::requestBatteryWhitelist);
        sheet.addPrimaryButton("知道了", null);
        sheet.show();
    }

    private boolean refreshBatteryStatus() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean allowed = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        batteryValueView.setText(allowed ? "已豁免优化" : "去开启");
        batteryValueView.setTextColor(allowed ? UiKit.TEXT_2 : UiKit.ROSE_DARK);
        if (allowed) mainHandler.removeCallbacks(batteryRecheck);
        return allowed;
    }

    private void requestBatteryWhitelist() {
        if (refreshBatteryStatus()) {
            Toast.makeText(this, "已豁免电池优化，但系统仍可能回收进程", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQ_BATTERY_WHITELIST);
        } catch (RuntimeException e) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                        REQ_BATTERY_WHITELIST);
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, "无法打开电池优化设置，请在系统设置中查看", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showFavoritesSheet() {
        final List<AppLocationStore.SavedPlace> favs = AppLocationStore.getFavorites(this);
        KSheet sheet = new KSheet(
                this,
                "常去地址收藏夹",
                favs.isEmpty() ? "暂无收藏地点，可在地图选点时收藏" : ("共收藏 " + favs.size() + " 个地点，点击可编辑或删除"));
        for (int i = 0; i < favs.size(); i++) {
            final int idx = i;
            final AppLocationStore.SavedPlace sp = favs.get(i);
            sheet.addOption(KIconView.Type.HEART_FILLED, sp.name, sp.address, false, () -> {
                KSheet sub = new KSheet(this, sp.name, sp.address);
                sub.addOption(KIconView.Type.PIN_FILLED, "设为默认虚拟位置", null, false, () -> {
                    AppLocationStore.setGlobalLocation(this, sp.point, sp.name, sp.address);
                    AppLocationStore.syncAll(this);
                    refreshValues();
                    setResult(RESULT_OK);
                    Toast.makeText(this, "默认位置已设为：" + sp.name, Toast.LENGTH_SHORT).show();
                });
                sub.addOption(KIconView.Type.EDIT, "修改备注名称", null, false, () -> {
                    KSheet editSheet = new KSheet(this, "修改名称", sp.address);
                    final EditText edit = buildStyledInput("备注名称", sp.name, InputType.TYPE_CLASS_TEXT);
                    edit.setSelection(edit.getText().length());
                    editSheet.getBody().addView(edit, new LinearLayout.LayoutParams(-1, -2));
                    editSheet.addPrimaryButton("保存", () -> {
                        String n = edit.getText().toString().trim();
                        if (!n.isEmpty()) {
                            AppLocationStore.renameFavorite(this, idx, n);
                            refreshValues();
                            setResult(RESULT_OK);
                        }
                    });
                    editSheet.show();
                });
                sub.addOption(KIconView.Type.TRASH, "删除此收藏", null, true, () -> {
                    AppLocationStore.removeFavorite(this, idx);
                    refreshValues();
                    setResult(RESULT_OK);
                });
                sub.show();
            });
        }
        sheet.addPrimaryButton("在地图中新增收藏", () -> {
            Intent intent = new Intent(this, LocationPickerActivity.class);
            intent.putExtra(LocationPickerActivity.EXTRA_IS_GLOBAL, true);
            intent.putExtra(LocationPickerActivity.EXTRA_APP_LABEL, "收藏选点");
            startActivityForResult(intent, REQ_PICK_GLOBAL_LOC);
        });
        sheet.show();
    }

    private void showMediaPermissions() {
        KSheet sheet = new KSheet(this, "照片和视频", "当前：" + io.virtualapp.ui.MediaPermissions.description(this)
                + "\n空间内应用只能读取你允许空叶访问的照片和视频。选择全部即可显示完整相册，也可以只允许需要的照片。");
        sheet.addOption(KIconView.Type.FOLDER, "授权或重新选择照片", "由系统显示可用的授权选项", false,
                () -> io.virtualapp.ui.MediaPermissions.request(this, REQ_MEDIA_PERMISSION));
        sheet.addOption(KIconView.Type.SHIELD, "打开系统权限设置", "修改照片访问范围或恢复已拒绝的权限", false,
                () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        sheet.show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA_PERMISSION) {
            refreshValues();
            Toast.makeText(this, "照片和视频：" + io.virtualapp.ui.MediaPermissions.description(this), Toast.LENGTH_LONG).show();
        }
    }

    private void showLocationDiagnostics() {
        boolean enabled = com.lody.virtual.helper.utils.LocationDiagnosticLog.isEnabled();
        String status = enabled ? "正在记录，" + new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date(com.lody.virtual.helper.utils.LocationDiagnosticLog.enabledUntil())) + " 自动停止" : "当前未记录";
        KSheet sheet = new KSheet(this, "喜鹊定位诊断", status
                + "\n只在本机保存时间、权限、教师页面和定位坐标，最多约 2 MB。不会读取学生名单、聊天或自动签到。导出文件含位置，请仅发给需要排查的人。");
        sheet.addOption(KIconView.Type.PIN_FILLED, enabled ? "停止记录" : "开启 24 小时记录",
                enabled ? "保留已有记录，仍可导出" : "开启后重新打开喜鹊；不需要连接电脑", false, () -> {
                    bgWorker.execute(() -> {
                        try {
                            com.lody.virtual.helper.utils.LocationDiagnosticLog.setEnabled(!enabled);
                            if (!enabled) {
                                org.json.JSONObject event = new org.json.JSONObject();
                                event.put("event", "recording_started");
                                event.put("version", BuildConfig.VERSION_NAME);
                                com.lody.virtual.helper.utils.LocationDiagnosticLog.record(event);
                            }
                            mainHandler.post(() -> Toast.makeText(this, enabled ? "已停止记录" : "已开启，请重新打开喜鹊", Toast.LENGTH_LONG).show());
                        } catch (Exception error) {
                            mainHandler.post(() -> Toast.makeText(this, "无法更改记录状态", Toast.LENGTH_LONG).show());
                        }
                    });
                });
        sheet.addOption(KIconView.Type.HISTORY, "标记刚才的问题",
                "遇到定位或距离提示后点一次，再保留提示截图", false, () -> {
                    if (!com.lody.virtual.helper.utils.LocationDiagnosticLog.isEnabled()) {
                        Toast.makeText(this, "请先开启记录", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        org.json.JSONObject event = new org.json.JSONObject();
                        event.put("event", "user_problem_marker");
                        event.put("version", BuildConfig.VERSION_NAME);
                        com.lody.virtual.helper.utils.LocationDiagnosticLog.record(event);
                        Toast.makeText(this, "已标记当前时间，请保留提示截图", Toast.LENGTH_LONG).show();
                    } catch (org.json.JSONException ignored) { }
                });
        sheet.addOption(KIconView.Type.DOWNLOAD, "导出诊断记录",
                "保存为 TXT 文件，回家后可直接提供", false, () -> {
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    create.addCategory(Intent.CATEGORY_OPENABLE);
                    create.setType("text/plain");
                    create.putExtra(Intent.EXTRA_TITLE, "空叶喜鹊诊断-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.CHINA)
                            .format(new java.util.Date()) + ".txt");
                    startActivityForResult(create, REQ_LOCATION_DIAGNOSTIC_EXPORT);
                });
        sheet.addOption(KIconView.Type.TRASH, "清空诊断记录",
                "停止记录并删除手机内已有诊断文件", true, () -> {
                    bgWorker.execute(() -> {
                        try {
                            com.lody.virtual.helper.utils.LocationDiagnosticLog.clear();
                            mainHandler.post(() -> Toast.makeText(this, "诊断记录已清空", Toast.LENGTH_SHORT).show());
                        } catch (java.io.IOException error) {
                            mainHandler.post(() -> Toast.makeText(this, "清空失败，请重试", Toast.LENGTH_LONG).show());
                        }
                    });
                });
        sheet.show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_BATTERY_WHITELIST) {
            // Settings may return RESULT_CANCELED even after granting the exemption.
            // Only trust PowerManager, allowing for a short delay in applying the change.
            mainHandler.removeCallbacks(batteryRecheck);
            if (!refreshBatteryStatus()) {
                for (long delay : new long[]{150, 500, 1500, 3000}) {
                    mainHandler.postDelayed(batteryRecheck, delay);
                }
            }
            return;
        }
        if (requestCode == REQ_LOCATION_DIAGNOSTIC_EXPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            bgWorker.execute(() -> {
                try (java.io.OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new java.io.IOException("无法打开目标文件");
                    String header = "空叶定位喜鹊诊断 v" + BuildConfig.VERSION_NAME + "\n"
                            + "导出时间：" + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.CHINA).format(new java.util.Date()) + "\n"
                            + "设备：" + Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE + "\n"
                            + "仅本机权限、页面与定位数据；不含学生名单、聊天或服务器签到记录。\n"
                            + "坐标一致不能单独证明服务器范围或学生端定位正常。\n\n";
                    com.lody.virtual.helper.utils.LocationDiagnosticLog.exportTo(output, header);
                    mainHandler.post(() -> Toast.makeText(this, "诊断记录已导出", Toast.LENGTH_SHORT).show());
                } catch (Exception error) {
                    mainHandler.post(() -> Toast.makeText(this, "导出失败，请重新选择文件位置", Toast.LENGTH_LONG).show());
                }
            });
        } else if (requestCode == REQ_PICK_GLOBAL_LOC && resultCode == RESULT_OK) {
            refreshValues();
            setResult(RESULT_OK);
        } else if (requestCode == REQ_LOCAL_BACKUP_EXPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri targetUri = data.getData();
            bgWorker.execute(() -> {
                try {
                    BackupManager.writeBackupToUri(getApplicationContext(), targetUri);
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        refreshValues();
                        Toast.makeText(this, "本地备份已导出保存", Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    mainHandler.post(() -> Toast.makeText(
                            this, "导出失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            });
        } else if (requestCode == REQ_LOCAL_BACKUP_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            restoreLocalBackupUri(data.getData());
        } else if (requestCode == REQ_LOCAL_BACKUP_DELETE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri targetUri = data.getData();
            final String displayName = BackupManager.queryUriDisplayName(this, targetUri);
            confirmDeleteLocalBackup(targetUri, displayName);
        }
    }

    @Override
    protected void onDestroy() {
        themeTransition.finish();
        permissionPanel.dismiss();
        UpdateDialogHelper.dismissFor(this);
        updateDialog = null;
        if (keepAliveSheet != null) keepAliveSheet.dismiss();
        bgWorker.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
