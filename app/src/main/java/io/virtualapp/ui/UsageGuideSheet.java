package io.virtualapp.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Concise Usage Guide sheet shared between first-install Home reminder
 * and KongyeSettingsActivity ("使用说明").
 */
public final class UsageGuideSheet {

    private UsageGuideSheet() {
    }

    public static void show(Activity activity, boolean isFirstInstallReminder, final Runnable onDismiss) {
        if (activity == null || activity.isFinishing()) {
            if (onDismiss != null) onDismiss.run();
            return;
        }
        String title = isFirstInstallReminder ? "首次使用提示" : "使用说明";
        KSheet sheet = new KSheet(activity, title, null);
        if (onDismiss != null) sheet.setOnDismissListener(onDismiss);

        LinearLayout body = sheet.getBody();
        addStep(activity, body, "1", "首次登录使用「真实位置」",
                "先关闭代理，登录后再调整定位。", 0);
        addStep(activity, body, "2", "日常从空叶定位打开应用",
                "不要同时打开原版应用，以免被挤下线。", 15);

        View divider = new View(activity);
        divider.setBackgroundColor(UiKit.LINE);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, UiKit.dp(activity, 1));
        line.topMargin = UiKit.dp(activity, 17);
        line.bottomMargin = UiKit.dp(activity, 13);
        body.addView(divider, line);
        body.addView(label(activity, "按需开启的权限", 13, UiKit.TEXT_2, true));
        addPermission(activity, body, "通知", "收到新消息时提醒，并显示桌面红点。");
        addPermission(activity, body, "照片和视频", "分身可读取相册，访问范围可在设置中调整。");

        sheet.addPrimaryButton("知道了", null);
        sheet.show();
    }

    private static void addStep(Activity a, LinearLayout body, String number, String title,
                                String detail, int gap) {
        LinearLayout row = new LinearLayout(a);
        row.setBaselineAligned(false);
        TextView badge = label(a, number, 13, UiKit.ROSE_DARK, true);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        badge.setGravity(Gravity.CENTER);
        int size = UiKit.dp(a, 25);
        badge.setMinWidth(size);
        badge.setMinHeight(size);
        badge.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, size / 2));
        row.addView(badge, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout copy = new LinearLayout(a);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(label(a, title, 15, UiKit.INK, true));
        TextView description = label(a, detail, 13, UiKit.TEXT_2, false);
        description.setPadding(0, UiKit.dp(a, 3), 0, 0);
        copy.addView(description);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMarginStart(UiKit.dp(a, 11));
        row.addView(copy, lp);
        row.setPadding(0, UiKit.dp(a, gap), 0, 0);
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void addPermission(Activity a, LinearLayout body, String title, String detail) {
        LinearLayout row = new LinearLayout(a);
        row.setPadding(0, UiKit.dp(a, 8), 0, 0);
        TextView name = label(a, title, 13, UiKit.INK, false);
        name.setMinWidth((int) Math.ceil(name.getPaint().measureText("照片和视频")) + UiKit.dp(a, 12));
        row.addView(name, new LinearLayout.LayoutParams(-2, -2));
        row.addView(label(a, detail, 13, UiKit.TEXT_2, false),
                new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private static TextView label(Activity a, String text, int sp, int color, boolean bold) {
        TextView view = new TextView(a);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        view.setLineSpacing(UiKit.dp(a, 2), 1f);
        return view;
    }
}
