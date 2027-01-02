package io.virtualapp.clicker;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import io.virtualapp.R;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.KSheet;
import io.virtualapp.ui.KSwitch;
import io.virtualapp.ui.UiInsets;
import io.virtualapp.ui.UiKit;

/**
 * Native host-only settings entry. Manifest registration is supplied by the integrating thread:
 * android:name="io.virtualapp.clicker.ClickerSettingsActivity", android:exported="false",
 * android:theme="@style/KongyeRoseTheme", android:windowSoftInputMode="adjustResize".
 * No intent filter or XML settingsActivity is needed; open through ClickerController.settingsIntent.
 */
public final class ClickerSettingsActivity extends Activity {
    private KSheet activeSheet;
    private TextView moduleStatus;
    private TextView permissionStatus;
    private boolean bindingSwitch;
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuPermissionResult = (requestCode, result) -> {
        if (requestCode == 7104 && !isFinishing() && !isDestroyed()) runOnUiThread(this::refreshStatus);
    };
    private final android.os.Handler statusHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable statusRefresh = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            refreshStatus();
            statusHandler.postDelayed(this, 500L);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermissionResult);
        buildSettings();
    }

    @Override protected void onResume() {
        super.onResume();
        ClickerController.onHostUiResumed(this);
        buildSettings();
        statusHandler.removeCallbacks(statusRefresh);
        statusHandler.postDelayed(statusRefresh, 500L);
    }

    @Override protected void onPause() {
        statusHandler.removeCallbacks(statusRefresh);
        dismissSheet();
        super.onPause();
    }

    @Override protected void onDestroy() {
        statusHandler.removeCallbacksAndMessages(null);
        rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermissionResult);
        dismissSheet();
        super.onDestroy();
    }

    private void buildSettings() {
        UiKit.syncTheme(this);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(UiKit.BG));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG);
        UiInsets.content(this, root);
        FrameLayout navigation = new FrameLayout(this);
        navigation.setPadding(dp(18), dp(6), dp(18), dp(6));
        root.addView(navigation, new LinearLayout.LayoutParams(-1, dp(56)));
        FrameLayout back = new FrameLayout(this);
        back.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, dp(1), dp(13)));
        back.setContentDescription("返回");
        back.addView(new KIconView(this, KIconView.Type.BACK, UiKit.INK),
                new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(back, 0.94f, this::finish, null);
        navigation.addView(back, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.START | Gravity.CENTER_VERTICAL));
        TextView title = text(getString(R.string.kongye_clicker_title), 17.5f, UiKit.INK);
        title.setTypeface(null, Typeface.BOLD);
        navigation.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(32));
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));

        LinearLayout enableCard = card(body);
        KSwitch enabled = new KSwitch(this);
        enabled.setText(R.string.kongye_clicker_enable);
        enabled.setPadding(dp(4), dp(2), dp(4), dp(2));
        enabled.setContentDescription(getString(R.string.kongye_clicker_enable));
        enabled.setChecked(ClickerController.isEnabled(this));
        enabled.setOnCheckedChangeListener((button, checked) -> {
            if (bindingSwitch) return;
            try {
                ClickerController.setEnabled(this, checked);
            } catch (RuntimeException failed) {
                bindingSwitch = true;
                button.setChecked(ClickerController.isEnabled(this));
                bindingSwitch = false;
                toast(R.string.kongye_clicker_store_error);
            }
            refreshStatus();
        });
        enableCard.addView(enabled, new LinearLayout.LayoutParams(-1, -2));
        moduleStatus = text("", 12.5f, UiKit.TEXT_2);
        moduleStatus.setPadding(dp(4), dp(6), dp(4), dp(4));
        enableCard.addView(moduleStatus);
        LinearLayout backendCard = card(body);
        TextView backend = text(getString(R.string.kongye_clicker_backend) + " · " + getString(ClickerController.backend(this) == ClickerBackend.SHIZUKU
                ? R.string.kongye_clicker_backend_shizuku : R.string.kongye_clicker_backend_accessibility), 14.5f, UiKit.INK);
        backend.setPadding(dp(4), dp(8), dp(4), dp(8));
        backendCard.addView(backend, new LinearLayout.LayoutParams(-1, -2));
        action(backendCard, R.string.kongye_clicker_backend_switch, this::chooseBackend);
        // Keep the selected backend's permission entry before longer explanations.
        LinearLayout permissionCard = card(body);
        permissionStatus = text("", 13f, UiKit.INK);
        permissionStatus.setPadding(dp(4), dp(4), dp(4), dp(8));
        permissionCard.addView(permissionStatus);
        if (ClickerController.backend(this) == ClickerBackend.SHIZUKU) {
            action(permissionCard, R.string.kongye_clicker_shizuku_open, () -> {
                Intent manager = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (manager == null) toast(R.string.kongye_clicker_shizuku_missing);
                else openSystemPage(manager);
            });
            action(permissionCard, R.string.kongye_clicker_shizuku_authorize, () -> {
                if (!ClickerShizukuBridge.requestPermission(this, 7104)) toast(R.string.kongye_clicker_shizuku_stopped);
                refreshStatus();
            });
            action(permissionCard, R.string.kongye_clicker_overlay_open, () -> openSystemPage(new Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + getPackageName()))));
            hint(permissionCard, R.string.kongye_clicker_no_shizuku);
        } else {
            action(permissionCard, R.string.kongye_clicker_open_accessibility,
                    () -> { if (!ClickerController.openAccessibilitySettings(this)) toast(R.string.kongye_clicker_accessibility_unavailable); });
            TextView help = text(getString(R.string.kongye_clicker_permission_help, ClickerController.serviceLabel(this)), 12f, UiKit.TEXT_2);
            help.setPadding(dp(4), dp(10), dp(4), dp(4));
            help.setLineSpacing(dp(3), 1f);
            permissionCard.addView(help, new LinearLayout.LayoutParams(-1, -2));
            hint(permissionCard, R.string.kongye_clicker_permission_once);
            hint(permissionCard, R.string.kongye_clicker_restricted_settings);
            action(permissionCard, R.string.kongye_clicker_app_info,
                    () -> openSystemPage(ClickerController.applicationDetailsIntent(this)));
        }
        action(permissionCard, R.string.kongye_clicker_diagnostics, () -> {
            android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("连点器诊断", ClickerController.diagnostics(this)));
                toast(R.string.kongye_clicker_diagnostics_copied);
            }
        });
        hint(body, R.string.kongye_clicker_bubble_help);
        hint(body, R.string.kongye_clicker_privacy);
        hint(body, R.string.kongye_clicker_scope);

        LinearLayout controls = card(body);
        action(controls, R.string.kongye_clicker_restore, () -> {
            try {
                ClickerController.showControls(this);
                toast(R.string.kongye_clicker_restore_hint);
            } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            refreshStatus();
        });
        action(controls, R.string.kongye_clicker_hide, () -> {
            try {
                ClickerController.hideControls(this);
                toast(R.string.kongye_clicker_hidden);
            } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            refreshStatus();
        });
        action(controls, R.string.kongye_clicker_close, () -> {
            try {
                ClickerController.closeControls(this);
                toast(R.string.kongye_clicker_close_hint);
            } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            refreshStatus();
        });

        section(body, R.string.kongye_clicker_current);
        LinearLayout current = card(body);
        try {
            ClickerProfile profile = ClickerController.getCurrentProfile(this);
            if (!profile.name.isEmpty()) {
                TextView name = text(profile.name, 15f, UiKit.INK);
                name.setTypeface(null, Typeface.BOLD);
                current.addView(name);
            }
            current.addView(text(summary(profile), 13f, UiKit.INK));
            TextView position = text(position(profile), 12f, UiKit.TEXT_2);
            position.setPadding(0, dp(6), 0, dp(8));
            current.addView(position);
            action(current, R.string.kongye_clicker_edit, this::editParameters);
            action(current, R.string.kongye_clicker_save_as, this::saveAs);
        } catch (RuntimeException damaged) { hint(current, R.string.kongye_clicker_store_error); }
        hint(body, R.string.kongye_clicker_speed_note);

        section(body, R.string.kongye_clicker_profiles);
        try {
            List<ClickerProfile> profiles = ClickerController.getProfiles(this);
            if (profiles.isEmpty()) hint(body, R.string.kongye_clicker_no_profiles);
            for (ClickerProfile profile : profiles) {
                LinearLayout item = card(body);
                TextView name = text(profile.name, 15f, UiKit.INK);
                name.setTypeface(null, Typeface.BOLD);
                item.addView(name);
                TextView summary = text(summary(profile), 12f, UiKit.TEXT_2);
                summary.setPadding(0, dp(4), 0, dp(4));
                item.addView(summary);
                item.setContentDescription(profile.name + "，" + summary(profile));
                UiKit.bindPressScale(item, 0.98f, () -> manage(profile), null);
            }
        } catch (RuntimeException damaged) { hint(body, R.string.kongye_clicker_store_error); }
        hint(body, R.string.kongye_clicker_no_shizuku);
        setContentView(root);
        refreshStatus();
    }

    private void refreshStatus() {
        if (moduleStatus != null) moduleStatus.setText(ClickerController.statusText(this));
        if (permissionStatus != null) {
            if (ClickerController.backend(this) == ClickerBackend.SHIZUKU) {
                String status = !ClickerShizukuBridge.installed(this) ? getString(R.string.kongye_clicker_shizuku_missing)
                        : !ClickerShizukuBridge.running() ? getString(R.string.kongye_clicker_shizuku_stopped)
                        : !ClickerShizukuBridge.supported() ? getString(R.string.kongye_clicker_shizuku_unsupported)
                        : !ClickerShizukuBridge.granted() ? getString(R.string.kongye_clicker_shizuku_permission)
                        : !android.provider.Settings.canDrawOverlays(this) ? getString(R.string.kongye_clicker_overlay_permission)
                        : "Shizuku 已授权 · " + (ClickerController.isServiceConnected(this) ? "运行已连接" : "等待主动打开目标");
                permissionStatus.setText(status);
                permissionStatus.setTextColor(ClickerController.isBackendAuthorized(this) ? UiKit.TEXT_2 : UiKit.warningText());
            } else {
                int status = !ClickerController.isServiceEnabled(this) ? R.string.kongye_clicker_unauthorized
                        : ClickerController.isServiceConnected(this) ? R.string.kongye_clicker_authorized_connected
                        : R.string.kongye_clicker_authorized_disconnected;
                permissionStatus.setText(status);
                permissionStatus.setTextColor(ClickerController.isServiceEnabled(this) ? UiKit.TEXT_2 : UiKit.warningText());
            }
        }
    }

    private void chooseBackend() {
        KSheet sheet = newSheet(R.string.kongye_clicker_backend, getString(R.string.kongye_clicker_backend_hint));
        for (ClickerBackend backend : ClickerBackend.values()) {
            sheet.addOption(null, getString(backend == ClickerBackend.SHIZUKU ? R.string.kongye_clicker_backend_shizuku : R.string.kongye_clicker_backend_accessibility),
                    backend == ClickerController.backend(this) ? "当前方式" : "切换后重新从宿主打开目标", false, () -> {
                        ClickerController.setBackend(this, backend);
                        buildSettings();
                    });
        }
        sheet.show();
    }

    private void editParameters() {
        try {
            ClickerProfile current = ClickerController.getCurrentProfile(this);
            KSheet sheet = newSheet(R.string.kongye_clicker_current, getString(R.string.kongye_clicker_global_edit_hint));
            EditText press = input(sheet.getBody(), R.string.kongye_clicker_press,
                    Integer.toString(current.pressDurationMs), true, 4);
            EditText interval = input(sheet.getBody(), R.string.kongye_clicker_interval,
                    Integer.toString(current.intervalMs), true, 8);
            EditText count = input(sheet.getBody(), R.string.kongye_clicker_count,
                    Integer.toString(current.clickCount), true, 10);
            EditText radius = input(sheet.getBody(), R.string.kongye_clicker_radius,
                    Integer.toString(current.offsetRadiusPx), true, 5);
            sheet.addPrimaryButton(getString(R.string.kongye_clicker_apply), () -> {
                try {
                    ClickerProfile edited = ClickerController.getCurrentProfile(this)
                            .withParameters(integer(press), integer(interval), integer(count), integer(radius));
                    ClickerController.setCurrentProfile(this, edited);
                    sheet.dismiss();
                    toast(R.string.kongye_clicker_saved);
                    buildSettings();
                } catch (IllegalArgumentException invalid) {
                    interval.setError(getString(R.string.kongye_clicker_input_error));
                } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            }, false);
            sheet.show();
        } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
    }

    private void saveAs() {
        try {
            if (ClickerController.getProfiles(this).size() >= ClickerStore.MAX_PROFILES) {
                toast(R.string.kongye_clicker_profile_limit);
                return;
            }
            KSheet sheet = newSheet(R.string.kongye_clicker_save_as, getString(R.string.kongye_clicker_edit_hint));
            EditText name = input(sheet.getBody(), R.string.kongye_clicker_profile_name, "", false, ClickerProfile.MAX_NAME_LENGTH);
            sheet.addPrimaryButton(getString(R.string.kongye_clicker_save), () -> {
                try {
                    ClickerController.saveProfile(this, name.getText().toString());
                    sheet.dismiss();
                    toast(R.string.kongye_clicker_saved);
                    buildSettings();
                } catch (IllegalArgumentException invalid) {
                    name.setError(getString(R.string.kongye_clicker_input_error));
                } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
            }, false);
            sheet.show();
        } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
    }

    private void manage(ClickerProfile profile) {
        KSheet sheet = newSheet(R.string.kongye_clicker_profiles, profile.name);
        sheet.addOption(null, getString(R.string.kongye_clicker_load), summary(profile), false, () -> {
            try {
                if (ClickerController.loadProfile(this, profile.id)) {
                    toast(R.string.kongye_clicker_loaded);
                    buildSettings();
                } else toast(R.string.kongye_clicker_missing_profile);
            } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
        });
        sheet.addOption(null, getString(R.string.kongye_clicker_rename), profile.name, false, () -> rename(profile));
        sheet.addOption(null, getString(R.string.kongye_clicker_delete), "", true, () -> confirmDelete(profile));
        sheet.show();
    }

    private void rename(ClickerProfile profile) {
        KSheet sheet = newSheet(R.string.kongye_clicker_rename, profile.name);
        EditText name = input(sheet.getBody(), R.string.kongye_clicker_profile_name, profile.name, false, ClickerProfile.MAX_NAME_LENGTH);
        sheet.addPrimaryButton(getString(R.string.kongye_clicker_save), () -> {
            try {
                if (!ClickerController.renameProfile(this, profile.id, name.getText().toString())) {
                    toast(R.string.kongye_clicker_missing_profile);
                    return;
                }
                sheet.dismiss();
                toast(R.string.kongye_clicker_saved);
                buildSettings();
            } catch (IllegalArgumentException invalid) { name.setError(getString(R.string.kongye_clicker_input_error)); }
            catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
        }, false);
        sheet.show();
    }

    private void confirmDelete(ClickerProfile profile) {
        KSheet sheet = newSheet(R.string.kongye_clicker_delete, getString(R.string.kongye_clicker_delete_question, profile.name));
        sheet.setWarningTitle();
        sheet.addPrimaryButton(getString(R.string.kongye_clicker_delete), () -> {
            try {
                if (!ClickerController.deleteProfile(this, profile.id)) {
                    toast(R.string.kongye_clicker_missing_profile);
                    return;
                }
                sheet.dismiss();
                toast(R.string.kongye_clicker_deleted);
                buildSettings();
            } catch (RuntimeException failed) { toast(R.string.kongye_clicker_store_error); }
        }, false);
        sheet.show();
    }

    private KSheet newSheet(int title, String subtitle) {
        dismissSheet();
        KSheet sheet = new KSheet(this, getString(title), subtitle);
        activeSheet = sheet;
        sheet.setOnDismissListener(() -> { if (activeSheet == sheet) activeSheet = null; });
        return sheet;
    }

    private void dismissSheet() {
        KSheet sheet = activeSheet;
        activeSheet = null;
        if (sheet != null) sheet.dismiss();
    }

    private EditText input(LinearLayout body, int title, String value, boolean numeric, int length) {
        TextView label = text(getString(title), 12.5f, UiKit.TEXT_2);
        label.setPadding(dp(2), dp(12), dp(2), dp(6));
        body.addView(label);
        EditText input = new EditText(this);
        input.setTextColor(UiKit.INK);
        input.setHintTextColor(UiKit.TEXT_2);
        input.setTextSize(15f);
        input.setSingleLine(true);
        input.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        input.setPadding(dp(12), 0, dp(12), 0);
        input.setBackground(UiKit.squircleBorder(UiKit.CHIP, UiKit.LINE, dp(1), dp(12)));
        input.setText(value);
        input.setContentDescription(getString(title));
        body.addView(input, new LinearLayout.LayoutParams(-1, dp(48)));
        return input;
    }

    private static int integer(EditText input) {
        String value = input.getText().toString().trim();
        if (!value.matches("[0-9]{1,10}")) throw new IllegalArgumentException("Not an integer");
        return Integer.parseInt(value);
    }

    private void openSystemPage(Intent intent) {
        try { startActivity(intent); }
        catch (RuntimeException unavailable) { toast(R.string.kongye_clicker_accessibility_unavailable); }
    }

    private String summary(ClickerProfile profile) {
        return getString(R.string.kongye_clicker_profile_summary, profile.pressDurationMs, profile.intervalMs,
                profile.clickCount == 0 ? getString(R.string.kongye_clicker_unlimited) : Integer.toString(profile.clickCount),
                profile.offsetRadiusPx) + "\n" + getString(R.string.kongye_clicker_point_summary, profile.points.size());
    }

    private String position(ClickerProfile profile) {
        if (!profile.hasPosition()) return getString(R.string.kongye_clicker_no_position);
        StringBuilder positions = new StringBuilder();
        for (int i = 0; i < profile.points.size(); i++) {
            ClickerPoint point = profile.points.get(i);
            if (i > 0) positions.append('\n');
            positions.append(i + 1).append(" · ").append(getString(R.string.kongye_clicker_position_summary,
                    point.x, point.y, point.screenWidth, point.screenHeight, point.rotation));
            positions.append("\n   ").append(getString(R.string.kongye_clicker_point_parameters,
                    profile.effectivePressDurationMs(point), profile.effectiveIntervalMs(point),
                    profile.effectiveOffsetRadiusPx(point),
                    getString(point.hasOwnParameters() ? R.string.kongye_clicker_point_own : R.string.kongye_clicker_point_global)));
        }
        return positions.toString();
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(18)));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(10);
        parent.addView(card, layout);
        return card;
    }

    private void action(LinearLayout parent, int title, Runnable action) {
        TextView button = text(getString(title), 14.5f, UiKit.INK);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setMinHeight(dp(48));
        button.setBackground(UiKit.squircle(UiKit.CHIP, dp(12)));
        button.setContentDescription(getString(title));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(6);
        parent.addView(button, layout);
        UiKit.bindPressScale(button, 0.98f, action, null);
    }

    private void section(LinearLayout parent, int title) {
        TextView header = text(getString(title), 13.5f, UiKit.TEXT_2);
        header.setTypeface(null, Typeface.BOLD);
        header.setPadding(dp(4), dp(20), dp(4), 0);
        parent.addView(header);
    }

    private void hint(LinearLayout parent, int text) {
        TextView hint = text(getString(text), 12f, UiKit.TEXT_2);
        hint.setPadding(dp(4), dp(10), dp(4), dp(4));
        hint.setLineSpacing(dp(3), 1f);
        parent.addView(hint, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView text(String label, float size, int color) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        return text;
    }

    private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private int dp(float value) { return UiKit.dp(this, value); }
}
