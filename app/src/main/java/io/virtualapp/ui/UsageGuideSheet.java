package io.virtualapp.ui;

import android.app.Activity;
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
        String sub = isFirstInstallReminder ? "花 10 秒了解以下四点，体验更稳妥" : null;
        KSheet sheet = new KSheet(activity, title, sub);
        if (onDismiss != null) {
            sheet.setOnDismissListener(onDismiss);
        }

        TextView content = new TextView(activity);
        content.setText("• 首次登录：先用「真实位置」并关闭代理，登好后再改定位。\n"
                + "• 避免互踢：日常只从空叶定位内打开该软件，勿与本机原软件同开。\n"
                + "• 消息红点：开启通知权限后，仅收到新消息时提醒并亮桌面红点。\n"
                + "• 照片和视频：允许空叶访问后，空间内应用才能读取相册；可在设置中更改范围。");
        content.setTextSize(13.5f);
        content.setTextColor(UiKit.INK);
        content.setLineSpacing(UiKit.dp(activity, 6), 1f);
        content.setPadding(
                UiKit.dp(activity, 14),
                UiKit.dp(activity, 12),
                UiKit.dp(activity, 14),
                UiKit.dp(activity, 12));
        content.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, UiKit.dp(activity, 16)));
        sheet.getBody().addView(content, new LinearLayout.LayoutParams(-1, -2));

        sheet.addPrimaryButton("知道了", null);
        sheet.show();
    }
}
