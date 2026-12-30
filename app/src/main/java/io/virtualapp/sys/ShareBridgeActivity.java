package io.virtualapp.sys;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.ipc.VActivityManager;
import com.lody.virtual.client.ipc.VPackageManager;
import com.lody.virtual.remote.InstalledAppInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.virtualapp.home.AppNames;
import io.virtualapp.home.CloneNameStore;
import io.virtualapp.location.AppLocationStore;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.SquircleAppIconView;
import io.virtualapp.ui.UiKit;

/** System share/open entry; choosing a guest never sends to a contact automatically. */
public final class ShareBridgeActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private FrameLayout backdrop;
    private LinearLayout sheet;
    private LinearLayout previewRow;
    private KIconView previewIcon;
    private TextView previewName;
    private TextView previewTag;
    private LinearLayout statusRow;
    private ProgressBar statusSpinner;
    private TextView statusText;
    private ScrollView listScroll;
    private LinearLayout choices;
    private TextView cancelBtn;
    private boolean busy;
    private boolean dismissing;
    private IncomingShare share;
    private int panelBg;
    private int groupBg;
    private int dividerColor;
    private int chipBg;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        UiKit.syncTheme(this);
        boolean dark = UiKit.isDark();
        panelBg = dark ? 0xFF1B1F2C : 0xFFFFFFFF;
        groupBg = dark ? 0xFF232838 : 0xFFF5F6FA;
        dividerColor = dark ? 0xFF30364B : 0xFFE6E9F2;
        chipBg = dark ? 0xFF2B3042 : 0xFFEEF0F6;

        configureWindow(dark);
        buildUi(dark);

        final Intent incoming = new Intent(getIntent());
        worker.execute(() -> {
            try {
                share = new IncomingShare(this, incoming);
                String summary = share.previewTitle(this);
                String badge = share.previewBadge();
                boolean isFile = !share.sources.isEmpty();
                List<Target> targets = targets();
                runOnUiThread(() -> show(targets, summary, badge, isFile));
            } catch (Exception error) {
                runOnUiThread(() -> fail(error));
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void configureWindow(boolean dark) {
        Window window = getWindow();
        if (window == null) return;
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(panelBg);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (!dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        window.getDecorView().setSystemUiVisibility(flags);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = window.getInsetsController();
            if (ic != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        }
    }

    private void buildUi(boolean dark) {
        backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(dark ? 0x8A05070D : 0x4C12151E);
        backdrop.setOnClickListener(v -> dismissSheet());

        sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setBackground(dark
                ? UiKit.topSquircle(panelBg, dp(26))
                : UiKit.topSquircle(panelBg, dp(26)));
        if (Build.VERSION.SDK_INT >= 21) {
            sheet.setElevation(dp(18));
        }
        final int padH = dp(20);
        final int padTop = dp(10);
        final int basePadBottom = dp(20);
        sheet.setPadding(padH, padTop, padH, basePadBottom);

        // Grabber pill
        View grabber = new View(this);
        grabber.setBackground(UiKit.squircle(dark ? 0xFF474E68 : 0xFFD5D9E4, dp(2)));
        LinearLayout.LayoutParams grabLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        grabLp.gravity = Gravity.CENTER_HORIZONTAL;
        grabLp.bottomMargin = dp(16);
        sheet.addView(grabber, grabLp);

        // Header row: Portal brand badge + title + subtitle
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout badgeWrap = new FrameLayout(this);
        badgeWrap.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(12)));
        KIconView portalIcon = new KIconView(this, KIconView.Type.PORTAL, UiKit.ROSE);
        portalIcon.setStrokeWidthDp(2.0f);
        FrameLayout.LayoutParams pIcoLp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER);
        badgeWrap.addView(portalIcon, pIcoLp);
        header.addView(badgeWrap, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        headerText.setPadding(dp(12), 0, 0, 0);

        TextView title = text("用空间内的应用打开", 18f, UiKit.INK);
        title.setTypeface(null, Typeface.BOLD);
        headerText.addView(title);

        statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statusRowLp = new LinearLayout.LayoutParams(-1, -2);
        statusRowLp.topMargin = dp(2);

        statusSpinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        statusSpinner.setIndeterminate(true);
        statusSpinner.setIndeterminateTintList(ColorStateList.valueOf(UiKit.ROSE));
        LinearLayout.LayoutParams spinLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        spinLp.rightMargin = dp(6);
        statusRow.addView(statusSpinner, spinLp);

        statusText = text("正在查找可接收的应用…", 13f, UiKit.TEXT_2);
        statusText.setMaxLines(2);
        statusText.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(statusText, new LinearLayout.LayoutParams(0, -2, 1f));
        headerText.addView(statusRow, statusRowLp);

        header.addView(headerText, new LinearLayout.LayoutParams(0, -2, 1f));
        sheet.addView(header);

        // Content preview strip (shown once incoming share is parsed)
        previewRow = new LinearLayout(this);
        previewRow.setOrientation(LinearLayout.HORIZONTAL);
        previewRow.setGravity(Gravity.CENTER_VERTICAL);
        previewRow.setPadding(dp(12), dp(9), dp(12), dp(9));
        previewRow.setBackground(UiKit.squircleBorder(chipBg, dividerColor, 0.8f, dp(13)));
        previewRow.setVisibility(View.GONE);

        previewIcon = new KIconView(this, KIconView.Type.FOLDER, UiKit.ROSE);
        previewIcon.setStrokeWidthDp(1.9f);
        LinearLayout.LayoutParams prevIcoLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        prevIcoLp.rightMargin = dp(8);
        previewRow.addView(previewIcon, prevIcoLp);

        previewName = text("", 13f, UiKit.INK);
        previewName.setSingleLine(true);
        previewName.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        previewRow.addView(previewName, new LinearLayout.LayoutParams(0, -2, 1f));

        previewTag = text("", 11.5f, UiKit.ROSE_DARK);
        previewTag.setTypeface(null, Typeface.BOLD);
        previewTag.setPadding(dp(8), dp(2), dp(8), dp(2));
        previewTag.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(8)));
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
        tagLp.leftMargin = dp(8);
        previewRow.addView(previewTag, tagLp);

        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(-1, -2);
        prevLp.topMargin = dp(14);
        sheet.addView(previewRow, prevLp);

        // Scrollable target list capped neatly so short lists stay compact
        int maxListHeight = Math.round(getResources().getDisplayMetrics().heightPixels * 0.50f);
        listScroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int capped = MeasureSpec.makeMeasureSpec(maxListHeight, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, capped);
            }
        };
        listScroll.setVerticalScrollBarEnabled(false);
        listScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(choices, new ViewGroup.LayoutParams(-1, -2));

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, -2);
        scrollLp.topMargin = dp(14);
        sheet.addView(listScroll, scrollLp);

        // Tactile rounded cancel button
        cancelBtn = new TextView(this);
        cancelBtn.setText("取消");
        cancelBtn.setTextSize(15.5f);
        cancelBtn.setTypeface(null, Typeface.BOLD);
        cancelBtn.setTextColor(dark ? 0xFFD5D1DC : 0xFF4B5060);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setBackground(UiKit.squircleBorder(chipBg, dividerColor, 0.8f, dp(16)));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, dp(48));
        cancelLp.topMargin = dp(14);
        sheet.addView(cancelBtn, cancelLp);
        UiKit.bindPressScale(cancelBtn, 0.98f, this::dismissSheet, null);

        // Flush top-rounded bottom sheet with subtle elevation
        sheet.setBackground(UiKit.topSquircle(panelBg, dp(26)));

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        sheetLp.topMargin = dp(64);
        backdrop.addView(sheet, sheetLp);

        sheet.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottomInset = insets.getSystemWindowInsetBottom();
            v.setPadding(padH, padTop, padH, basePadBottom + bottomInset);
            return insets;
        });

        setContentView(backdrop);
        animateIn();
    }

    private void animateIn() {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        backdrop.setAlpha(0f);
        sheet.setTranslationY(dp(220));
        sheet.post(() -> {
            backdrop.animate().alpha(1f).setDuration(180).start();
            sheet.animate()
                    .translationY(0f)
                    .setDuration(240)
                    .setInterpolator(new DecelerateInterpolator(1.7f))
                    .start();
        });
    }

    private void dismissSheet() {
        if (dismissing) return;
        dismissing = true;
        cancelled.set(true);
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        backdrop.animate().alpha(0f).setDuration(150).start();
        sheet.animate()
                .translationY(dp(180))
                .setDuration(160)
                .withEndAction(() -> {
                    finish();
                    overridePendingTransition(0, 0);
                })
                .start();
    }

    @Override
    public void onBackPressed() {
        dismissSheet();
    }

    private List<Target> targets() {
        Set<Integer> users = new LinkedHashSet<>();
        Set<String> installed = new HashSet<>();
        for (InstalledAppInfo app : VirtualCore.get().getInstalledApps(0)) {
            for (int user : app.getInstalledUsers()) {
                users.add(user);
                installed.add(user + ":" + app.packageName);
            }
        }
        List<Target> result = new ArrayList<>();
        for (int user : users) {
            Set<String> directPackages = new HashSet<>();
            query(result, directPackages, installed, user, share.action, null);
            // Some guest apps expose ACTION_SEND rather than ACTION_VIEW for ordinary files.
            if (Intent.ACTION_VIEW.equals(share.action)) {
                query(result, new HashSet<>(), installed, user, Intent.ACTION_SEND, directPackages);
            }
        }
        result.sort((a, b) -> {
            int order = Integer.compare(rank(a), rank(b));
            if (order == 0) order = Integer.compare(a.user, b.user);
            if (order == 0) order = a.appName.compareTo(b.appName);
            if (order == 0) order = Integer.compare(actionRank(a), actionRank(b));
            if (order == 0) order = a.label.compareTo(b.label);
            if (order == 0) order = a.info.activityInfo.name.compareTo(b.info.activityInfo.name);
            return order;
        });
        return result;
    }

    private void query(List<Target> result, Set<String> found, Set<String> installed,
                       int user, String action, Set<String> skipPackages) {
        List<ResolveInfo> matches = VPackageManager.get().queryIntentActivities(
                share.queryIntent(action), share.mime, PackageManager.MATCH_DEFAULT_ONLY, user);
        if (matches == null) return;
        Set<String> seen = new HashSet<>();
        PackageManager pm = getPackageManager();
        Map<String, String> names = AppNames.snapshot(getApplicationContext());
        for (ResolveInfo info : matches) {
            if (info.activityInfo == null || !info.activityInfo.exported || !info.activityInfo.enabled) continue;
            String pkg = info.activityInfo.packageName;
            if ("com.kongye.sandboxprobe".equals(pkg)) continue;
            if (!installed.contains(user + ":" + pkg) || (skipPackages != null && skipPackages.contains(pkg))) continue;
            if (!seen.add(info.activityInfo.name + ":" + pkg)) continue;
            found.add(pkg);
            String appName = pkg;
            String destName = "";
            String label = pkg;
            try {
                appName = info.activityInfo.applicationInfo.loadLabel(pm).toString();
                String destination = info.loadLabel(pm).toString();
                if (!TextUtils.isEmpty(destination) && !appName.equals(destination)) {
                    destName = destination;
                    label = appName + " · " + destination;
                } else {
                    label = appName;
                }
            } catch (RuntimeException ignored) {
            }
            appName = CloneNameStore.label(names, pkg, user, appName);
            label = TextUtils.isEmpty(destName) ? appName : appName + " · " + destName;
            Drawable icon = null;
            try {
                icon = info.loadIcon(pm);
            } catch (RuntimeException ignored) {
            }
            result.add(new Target(info, user, action, appName, destName, label, icon));
        }
    }

    private void show(List<Target> targets, String summary, String badge, boolean isFile) {
        if (isFinishing() || cancelled.get()) return;
        statusSpinner.setVisibility(View.GONE);
        choices.removeAllViews();

        if (!TextUtils.isEmpty(summary)) {
            previewIcon.setIcon(isFile ? KIconView.Type.FOLDER : KIconView.Type.COPY, UiKit.ROSE);
            previewName.setText(summary);
            previewTag.setText(badge);
            previewRow.setVisibility(View.VISIBLE);
        }

        if (targets.isEmpty()) {
            statusText.setText("未找到可接收此内容的应用");
            showNoticeCard(KIconView.Type.INFO,
                    "空间内还没有可接收此内容的应用，请先在首页导入目标应用。");
            return;
        }

        statusText.setText(isFile
                ? "选择接收应用（保留原文件名与只读权限）"
                : "请选择接收文字或链接的应用");

        // Grouped rounded container matching KongyeSettings minimalist cards
        LinearLayout groupCard = new LinearLayout(this);
        groupCard.setOrientation(LinearLayout.VERTICAL);
        groupCard.setBackground(UiKit.squircleBorder(groupBg, dividerColor, 0.8f, dp(20)));
        choices.addView(groupCard, new LinearLayout.LayoutParams(-1, -2));

        for (int i = 0; i < targets.size(); i++) {
            final Target target = targets.get(i);
            if (i > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(dividerColor);
                LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2));
                divLp.leftMargin = dp(72);
                divLp.rightMargin = dp(16);
                groupCard.addView(divider, divLp);
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(13), dp(14), dp(13));

            SquircleAppIconView iconView = new SquircleAppIconView(this);
            iconView.setCornerRadiusDp(12.5f);
            Drawable drawable = target.icon;
            if (drawable == null) {
                drawable = getDrawable(android.R.drawable.sym_def_app_icon);
            }
            iconView.setAppIcon(drawable);
            row.addView(iconView, new LinearLayout.LayoutParams(dp(44), dp(44)));

            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(14), 0, dp(10), 0);

            TextView nameTv = text(target.label, 15.5f, UiKit.INK);
            nameTv.setTypeface(null, Typeface.BOLD);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(nameTv);

            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(-1, -2);
            metaLp.topMargin = dp(4);

            boolean isClone = target.user > 0;
            TextView spacePill = text(isClone ? "分身 " + target.user : "默认空间", 11.5f,
                    isClone ? UiKit.ROSE_DARK : UiKit.TEXT_2);
            if (isClone) spacePill.setTypeface(null, Typeface.BOLD);
            spacePill.setPadding(dp(7), dp(2), dp(7), dp(2));
            spacePill.setBackground(UiKit.squircle(isClone ? UiKit.ROSE_SOFT : chipBg, dp(7)));
            metaRow.addView(spacePill, new LinearLayout.LayoutParams(-2, -2));

            labels.addView(metaRow, metaLp);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));

            KIconView chevron = new KIconView(this, KIconView.Type.CHEVRON_RIGHT, UiKit.TEXT_3);
            chevron.setStrokeWidthDp(1.9f);
            row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));

            groupCard.addView(row, new LinearLayout.LayoutParams(-1, -2));
            UiKit.bindPressScale(row, 0.98f, () -> open(target), null);
        }
    }

    private void showNoticeCard(KIconView.Type iconType, String message) {
        choices.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(UiKit.squircleBorder(groupBg, dividerColor, 0.8f, dp(18)));

        KIconView ico = new KIconView(this, iconType, UiKit.TEXT_2);
        ico.setStrokeWidthDp(1.9f);
        LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        icoLp.rightMargin = dp(12);
        card.addView(ico, icoLp);

        TextView msg = text(message, 13.5f, UiKit.TEXT_2);
        msg.setLineSpacing(dp(3), 1f);
        card.addView(msg, new LinearLayout.LayoutParams(0, -2, 1f));
        choices.addView(card, new LinearLayout.LayoutParams(-1, -2));
    }

    private int rank(Target target) {
        return share != null && share.action.equals(target.action) ? 0 : 1;
    }

    private static int actionRank(Target target) {
        String dest = target.destName;
        if (TextUtils.isEmpty(dest)) return 0;
        if (dest.contains("发送") || dest.contains("分享") || dest.contains("聊天")) return 1;
        return 2;
    }

    private void open(Target target) {
        if (busy) return;
        busy = true;
        choices.setAlpha(0.45f);
        statusSpinner.setVisibility(View.VISIBLE);
        statusText.setText("正在准备内容并打开「" + target.appName + "」…");
        worker.execute(() -> {
            try {
                Intent intent = share.prepare(this, target.action, cancelled);
                intent.setComponent(new ComponentName(target.info.activityInfo.packageName, target.info.activityInfo.name));
                if (cancelled.get()) {
                    share.discard();
                    return;
                }
                AppLocationStore.syncToEngine(this, target.info.activityInfo.packageName, target.user);
                runOnUiThread(() -> {
                    if (cancelled.get() || isFinishing()) {
                        share.discard();
                        return;
                    }
                    try {
                        int result = VActivityManager.get().startActivity(intent, target.user);
                        if (result < 0) throw new IllegalStateException("无法打开所选应用");
                        Log.i("KongyeIncomingShare", "Opened pkg=" + target.info.activityInfo.packageName
                                + " user=" + target.user + " files=" + share.sources.size() + " action=" + target.action);
                        finish();
                        overridePendingTransition(0, 0);
                    } catch (Exception error) {
                        share.discard();
                        fail(error);
                    }
                });
            } catch (Exception error) {
                share.discard();
                runOnUiThread(() -> fail(error));
            }
        });
    }

    private void fail(Exception error) {
        if (isFinishing() || cancelled.get()) return;
        busy = false;
        choices.setAlpha(1f);
        statusSpinner.setVisibility(View.GONE);
        String msg = error instanceof java.io.IOException && !TextUtils.isEmpty(error.getMessage())
                ? error.getMessage()
                : "无法读取或打开分享内容，请从来源应用重新分享。";
        statusText.setText(msg);
        if (choices.getChildCount() == 0) {
            showNoticeCard(KIconView.Type.INFO, msg);
        }
        Log.w("KongyeIncomingShare", "Share failed: " + error.getClass().getSimpleName());
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        worker.shutdownNow();
        super.onDestroy();
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return UiKit.dp(this, value);
    }

    private static final class Target {
        final ResolveInfo info;
        final int user;
        final String action;
        final String appName;
        final String destName;
        final String label;
        final Drawable icon;

        Target(ResolveInfo info, int user, String action, String appName, String destName, String label, Drawable icon) {
            this.info = info;
            this.user = user;
            this.action = action;
            this.appName = appName;
            this.destName = destName;
            this.label = label;
            this.icon = icon;
        }
    }
}
