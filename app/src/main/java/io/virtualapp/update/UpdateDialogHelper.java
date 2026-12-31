package io.virtualapp.update;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.virtualapp.BuildConfig;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.KSheet;
import io.virtualapp.ui.UiKit;
import io.virtualapp.ui.UiTransitions;

/**
 * Center-card Check-Update Dialog (with in-dialog local APK download progress bar)
 * and Update History Sheet (with GitHub repository & releases integration).
 */
public final class UpdateDialogHelper {

    private static final WeakHashMap<Activity, WeakReference<Dialog>> OPEN_DIALOGS = new WeakHashMap<>();

    private UpdateDialogHelper() {
    }

    interface CheckAction {
        AppUpdateManager.CheckHandle check(Context context, AppUpdateManager.CheckCallback callback);
    }

    public static void dismissFor(Activity activity) {
        WeakReference<Dialog> reference = OPEN_DIALOGS.remove(activity);
        Dialog dialog = reference == null ? null : reference.get();
        if (dialog != null) dialog.dismiss();
    }

    public static Dialog showCheckUpdateDialog(Activity activity, AppUpdateManager.ReleaseInfo preloaded) {
        return showCheckUpdateDialog(activity, preloaded, null);
    }

    public static Dialog showCheckUpdateDialog(Activity activity, AppUpdateManager.ReleaseInfo preloaded,
                                              AppUpdateManager.CheckCallback callback) {
        return showDialog(activity, preloaded, callback, false, AppUpdateManager::checkLatestNow);
    }

    public static Dialog showCurrentAnnouncement(Activity activity) {
        if (activity == null || activity.isDestroyed() || activity.isFinishing()) return null;
        Dialog dialog = showDialog(activity, AppUpdateManager.getCurrentRelease(activity), null,
                true, AppUpdateManager::checkLatestNow);
        if (dialog != null) AppUpdateManager.markCurrentAnnouncementShown(activity);
        return dialog;
    }

    static Dialog showDialog(final Activity activity, final AppUpdateManager.ReleaseInfo preloaded,
                             AppUpdateManager.CheckCallback callback, boolean announcement, CheckAction checker) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        WeakReference<Dialog> existingDialog = OPEN_DIALOGS.get(activity);
        Dialog open = existingDialog == null ? null : existingDialog.get();
        if (open != null && open.isShowing()) return open;
        UiKit.syncTheme(activity);
        final boolean dark = UiKit.isDark();

        final int cardBg = dark ? 0xFF1E2230 : 0xFFFFFFFF;
        final int cardBorder = dark ? 0xFF32384E : 0xFFE5E8F0;
        final int subCardBg = dark ? 0xFF161924 : 0xFFF5F6FA;
        final int ink = dark ? UiKit.INK : 0xFF181A20;
        final int subInk = dark ? UiKit.TEXT_2 : 0xFF6B7080;
        final int trackBg = dark ? 0xFF2B3044 : 0xFFE9ECF4;

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout overlay = new FrameLayout(activity);
        overlay.setBackgroundColor(dark ? 0x99060810 : 0x6612151E);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setBackground(UiKit.squircleBorder(cardBg, cardBorder, 1f, dp(activity, 24)));
        card.setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 18));

        // Header Row: icon + title + version badge
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconWrap = new FrameLayout(activity);
        iconWrap.setBackground(UiKit.squircle(dark ? 0xFF33242B : 0xFFFFEFEA, dp(activity, 13)));
        final KIconView headerIcon = new KIconView(activity, KIconView.Type.DOWNLOAD, UiKit.ROSE_DARK);
        iconWrap.addView(headerIcon, new FrameLayout.LayoutParams(dp(activity, 20), dp(activity, 20), Gravity.CENTER));
        LinearLayout.LayoutParams iwLp = new LinearLayout.LayoutParams(dp(activity, 42), dp(activity, 42));
        iwLp.rightMargin = dp(activity, 12);
        header.addView(iconWrap, iwLp);

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        final TextView titleView = new TextView(activity);
        titleView.setText("正在检查更新");
        titleView.setTextSize(17f);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setTextColor(ink);
        titleView.setMinLines(2);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleView);

        final TextView subtitleView = new TextView(activity);
        subtitleView.setText("当前版本 v" + BuildConfig.VERSION_NAME);
        subtitleView.setTextSize(12f);
        subtitleView.setTextColor(subInk);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
        stLp.topMargin = dp(activity, 2);
        titleCol.addView(subtitleView, stLp);

        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        final TextView statusPill = new TextView(activity);
        statusPill.setText("检查中");
        statusPill.setTextSize(11f);
        statusPill.setGravity(Gravity.CENTER);
        statusPill.setSingleLine(true);
        statusPill.setMinWidth(dp(activity, 68));
        statusPill.setMaxWidth(dp(activity, 68));
        statusPill.setTypeface(null, Typeface.BOLD);
        statusPill.setTextColor(UiKit.ROSE_DARK);
        statusPill.setPadding(dp(activity, 9), dp(activity, 4), dp(activity, 9), dp(activity, 4));
        statusPill.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(activity, 9)));
        header.addView(statusPill);

        card.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // Loading Spinner Row
        final LinearLayout loadingRow = new LinearLayout(activity);
        loadingRow.setOrientation(LinearLayout.HORIZONTAL);
        loadingRow.setGravity(Gravity.CENTER);
        loadingRow.setPadding(0, dp(activity, 24), 0, dp(activity, 24));
        ProgressBar spinner = new ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(activity, 22), dp(activity, 22));
        spLp.rightMargin = dp(activity, 10);
        loadingRow.addView(spinner, spLp);
        TextView loadingText = new TextView(activity);
        loadingText.setText("正在读取 GitHub Releases…");
        loadingText.setTextSize(13.5f);
        loadingText.setTextColor(subInk);
        loadingRow.addView(loadingText);
        card.addView(loadingRow, new LinearLayout.LayoutParams(-1, -2));

        // Release Notes Box (Scrollable)
        final int maxNotesHeight = Math.min(dp(activity, 210),
                Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.32f));
        final ScrollView notesScroll = new ScrollView(activity) {
            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int available = View.MeasureSpec.getSize(heightMeasureSpec);
                int limit = View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED
                        ? maxNotesHeight : Math.min(maxNotesHeight, available);
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST));
            }
        };
        notesScroll.setVisibility(View.GONE);
        notesScroll.setVerticalScrollBarEnabled(true);
        notesScroll.setScrollbarFadingEnabled(false);
        notesScroll.setContentDescription("更新说明，可上下滑动");
        notesScroll.setBackground(UiKit.squircleBorder(subCardBg, cardBorder, 1f, dp(activity, 15)));
        notesScroll.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));

        final TextView notesText = new TextView(activity);
        notesText.setTextSize(13f);
        notesText.setTextColor(ink);
        notesText.setLineSpacing(dp(activity, 4), 1f);
        notesScroll.addView(notesText, new ViewGroup.LayoutParams(-1, -2));

        LinearLayout.LayoutParams nsLp = new LinearLayout.LayoutParams(-1, -2);
        nsLp.topMargin = dp(activity, 14);
        card.addView(notesScroll, nsLp);

        // Local Download Progress Section (Visible when downloading or downloaded)
        final LinearLayout progressSection = new LinearLayout(activity);
        progressSection.setOrientation(LinearLayout.VERTICAL);
        progressSection.setVisibility(View.GONE);
        LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(-1, -2);
        psLp.topMargin = dp(activity, 14);

        LinearLayout progressMeta = new LinearLayout(activity);
        progressMeta.setOrientation(LinearLayout.HORIZONTAL);
        progressMeta.setGravity(Gravity.CENTER_VERTICAL);

        final TextView progressLeft = new TextView(activity);
        progressLeft.setText("准备下载…");
        progressLeft.setTextSize(12f);
        progressLeft.setTextColor(subInk);
        progressLeft.setSingleLine(true);
        progressLeft.setEllipsize(TextUtils.TruncateAt.END);
        progressMeta.addView(progressLeft, new LinearLayout.LayoutParams(0, -2, 1f));

        final TextView progressRight = new TextView(activity);
        progressRight.setText("0%");
        progressRight.setTextSize(12f);
        progressRight.setSingleLine(true);
        progressRight.setMinWidth(dp(activity, 105));
        progressRight.setMaxWidth(dp(activity, 105));
        progressRight.setGravity(Gravity.END);
        progressRight.setEllipsize(TextUtils.TruncateAt.END);
        progressRight.setTypeface(null, Typeface.BOLD);
        progressRight.setTextColor(UiKit.ROSE_DARK);
        progressMeta.addView(progressRight);
        progressSection.addView(progressMeta, new LinearLayout.LayoutParams(-1, -2));

        final FrameLayout barTrack = new FrameLayout(activity);
        barTrack.setBackground(UiKit.squircle(trackBg, dp(activity, 5)));
        final View barFill = new View(activity);
        barFill.setBackground(UiKit.squircle(UiKit.ROSE, dp(activity, 5)));
        barTrack.addView(barFill, new FrameLayout.LayoutParams(0, -1));
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(-1, dp(activity, 9));
        btLp.topMargin = dp(activity, 8);
        progressSection.addView(barTrack, btLp);

        card.addView(progressSection, psLp);

        // Action Buttons Row
        final LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(-1, -2);
        brLp.topMargin = dp(activity, 18);

        final TextView secondaryBtn = new TextView(activity);
        secondaryBtn.setText("关闭");
        secondaryBtn.setTextSize(14f);
        secondaryBtn.setTypeface(null, Typeface.BOLD);
        secondaryBtn.setTextColor(ink);
        secondaryBtn.setGravity(Gravity.CENTER);
        secondaryBtn.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        secondaryBtn.setBackground(UiKit.squircleBorder(subCardBg, cardBorder, 1f, dp(activity, 14)));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, -2, 1f);
        sbLp.rightMargin = dp(activity, 10);
        btnRow.addView(secondaryBtn, sbLp);

        final TextView primaryBtn = new TextView(activity);
        primaryBtn.setText("请稍候");
        primaryBtn.setTextSize(14f);
        primaryBtn.setTypeface(null, Typeface.BOLD);
        primaryBtn.setTextColor(0xFFFAF4EC);
        primaryBtn.setGravity(Gravity.CENTER);
        primaryBtn.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        primaryBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(activity, 14)));
        primaryBtn.setVisibility(View.INVISIBLE);
        btnRow.addView(primaryBtn, new LinearLayout.LayoutParams(0, -2, 1.35f));

        card.addView(btnRow, brLp);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        cardLp.leftMargin = dp(activity, 24);
        cardLp.rightMargin = dp(activity, 24);
        overlay.addView(card, cardLp);

        dialog.setContentView(overlay, new ViewGroup.LayoutParams(-1, -1));
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }

        final AppUpdateManager.DownloadHandle[] activeDownload = new AppUpdateManager.DownloadHandle[1];
        final File[] completedApk = new File[1];
        final boolean[] isDownloading = new boolean[1];
        final AppUpdateManager.CheckHandle[] activeCheck = new AppUpdateManager.CheckHandle[1];
        final boolean[] resultDelivered = new boolean[1];
        dialog.setOnDismissListener(d -> {
            UiTransitions.end(overlay);
            if (activeCheck[0] != null) activeCheck[0].cancel();
            if (activeDownload[0] != null) activeDownload[0].cancel();
            WeakReference<Dialog> reference = OPEN_DIALOGS.get(activity);
            if (reference != null && reference.get() == dialog) OPEN_DIALOGS.remove(activity);
            if (!resultDelivered[0] && callback != null && !activity.isDestroyed() && !activity.isFinishing()) {
                callback.onResult(null, "已取消检查");
            }
        });

        overlay.setOnClickListener(v -> {
            if (!isDownloading[0]) dialog.dismiss();
        });
        dialog.setCancelable(true);
        dialog.setOnCancelListener(d -> {
            if (activeDownload[0] != null) activeDownload[0].cancel();
        });
        UiKit.bindPressScale(secondaryBtn, 0.96f, () -> {
            if (isDownloading[0] && activeDownload[0] != null) {
                activeDownload[0].cancel();
            } else {
                dialog.dismiss();
            }
        }, null);

        final Runnable[] startDownloadHolder = new Runnable[1];
        final AppUpdateManager.ReleaseInfo[] latestHolder = new AppUpdateManager.ReleaseInfo[1];

        final Runnable renderProgressWidth = new Runnable() {
            int lastPercent = 0;

            void update(int pct) {
                lastPercent = Math.max(0, Math.min(100, pct));
                barTrack.post(this);
            }

            @Override
            public void run() {
                int w = barTrack.getWidth();
                if (w > 0) {
                    ViewGroup.LayoutParams lp = barFill.getLayoutParams();
                    lp.width = Math.round(w * (lastPercent / 100f));
                    barFill.setLayoutParams(lp);
                }
            }
        };

        startDownloadHolder[0] = () -> {
            final AppUpdateManager.ReleaseInfo rel = latestHolder[0];
            if (rel == null) return;
            if (!AppUpdateManager.canInstallRelease(activity)) {
                Toast.makeText(activity, "调试包不会覆盖正式版，请在正式版中检查更新", Toast.LENGTH_LONG).show();
                return;
            }
            if (TextUtils.isEmpty(rel.apkUrl)) {
                AppUpdateManager.openUrl(activity, rel.htmlUrl);
                return;
            }
            UiTransitions.begin(overlay);
            isDownloading[0] = true;
            dialog.setCancelable(false);
            progressSection.setVisibility(View.VISIBLE);
            progressLeft.setText("正在连接下载源…");
            progressRight.setText("0%");
            ViewGroup.LayoutParams zeroLp = barFill.getLayoutParams();
            zeroLp.width = 0;
            barFill.setLayoutParams(zeroLp);

            statusPill.setText("下载中");
            primaryBtn.setVisibility(View.INVISIBLE);
            secondaryBtn.setText("取消下载");

            activeDownload[0] = AppUpdateManager.downloadApk(activity, rel, new AppUpdateManager.DownloadListener() {
                @Override
                public void onProgress(long downloadedBytes, long totalBytes, int percent, long bytesPerSec) {
                    if (!dialog.isShowing()) return;
                    String sizeStr = totalBytes > 0L
                            ? ("已下载 " + AppUpdateManager.formatBytes(downloadedBytes) + " / " + AppUpdateManager.formatBytes(totalBytes))
                            : ("已下载 " + AppUpdateManager.formatBytes(downloadedBytes));
                    progressLeft.setText(sizeStr);
                    String spd = bytesPerSec > 0L ? (" · " + AppUpdateManager.formatBytes(bytesPerSec) + "/s") : "";
                    progressRight.setText((percent >= 0 ? (percent + "%") : "下载中") + spd);
                    int p = percent >= 0 ? percent : 25;
                    barTrack.post(() -> {
                        int w = barTrack.getWidth();
                        if (w > 0) {
                            ViewGroup.LayoutParams lp = barFill.getLayoutParams();
                            lp.width = Math.round(w * (Math.max(0, Math.min(100, p)) / 100f));
                            barFill.setLayoutParams(lp);
                        }
                    });
                }

                @Override
                public void onCompleted(File apkFile) {
                    isDownloading[0] = false;
                    dialog.setCancelable(true);
                    completedApk[0] = apkFile;
                    if (!dialog.isShowing()) return;
                    UiTransitions.begin(overlay);
                    statusPill.setText("已就绪");
                    statusPill.setTextColor(dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
                    statusPill.setBackground(UiKit.squircle(dark ? 0xFF1F2B2D : 0xFFE9F8F4, dp(activity, 9)));
                    progressLeft.setText("安装包已下载完成（" + AppUpdateManager.formatBytes(apkFile.length()) + "）");
                    progressRight.setText("100%");
                    barTrack.post(() -> {
                        int w = barTrack.getWidth();
                        if (w > 0) {
                            ViewGroup.LayoutParams lp = barFill.getLayoutParams();
                            lp.width = w;
                            barFill.setLayoutParams(lp);
                        }
                    });
                    secondaryBtn.setText("稍后安装");
                    primaryBtn.setText("立即安装");
                    primaryBtn.setVisibility(View.VISIBLE);
                    UiKit.bindPressScale(primaryBtn, 0.96f, () ->
                            AppUpdateManager.installDownloadedApk(activity, completedApk[0]), null);

                    AppUpdateManager.installDownloadedApk(activity, apkFile);
                }

                @Override
                public void onError(String errorMessage) {
                    isDownloading[0] = false;
                    dialog.setCancelable(true);
                    if (!dialog.isShowing()) return;
                    UiTransitions.begin(overlay);
                    statusPill.setText("下载失败");
                    progressLeft.setText(errorMessage);
                    progressRight.setText("失败");
                    secondaryBtn.setText("浏览器下载");
                    UiKit.bindPressScale(secondaryBtn, 0.96f, () ->
                            AppUpdateManager.openUrl(activity, !TextUtils.isEmpty(rel.apkUrl) ? rel.apkUrl : rel.htmlUrl), null);
                    primaryBtn.setText("重试下载");
                    primaryBtn.setVisibility(View.VISIBLE);
                    UiKit.bindPressScale(primaryBtn, 0.96f, startDownloadHolder[0], null);
                }

                @Override
                public void onCancelled() {
                    isDownloading[0] = false;
                    dialog.setCancelable(true);
                    if (!dialog.isShowing()) return;
                    UiTransitions.begin(overlay);
                    statusPill.setText("已取消");
                    progressSection.setVisibility(View.GONE);
                    secondaryBtn.setText("暂不更新");
                    UiKit.bindPressScale(secondaryBtn, 0.96f, dialog::dismiss, null);
                    primaryBtn.setText("立即下载");
                    primaryBtn.setVisibility(View.VISIBLE);
                    UiKit.bindPressScale(primaryBtn, 0.96f, startDownloadHolder[0], null);
                }
            });
        };

        final Runnable openUpdateHistory = () -> {
            dialog.dismiss();
            activity.startActivity(new android.content.Intent(activity, UpdateHistoryActivity.class));
        };
        final AppUpdateManager.CheckCallback bindResult = (latest, errorMessage) -> {
            if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
            UiTransitions.begin(overlay);
            resultDelivered[0] = true;
            if (callback != null) callback.onResult(latest, errorMessage);
            loadingRow.setVisibility(View.GONE);

            if (latest == null) {
                titleView.setText("检查更新失败");
                subtitleView.setText("当前版本 v" + BuildConfig.VERSION_NAME);
                statusPill.setText("检查失败");
                notesScroll.setVisibility(View.VISIBLE);
                notesText.setText(errorMessage != null ? errorMessage : "无法获取版本信息，请稍后再试。");
                secondaryBtn.setText("更新历史");
                UiKit.bindPressScale(secondaryBtn, 0.96f, openUpdateHistory, null);
                primaryBtn.setText("重试");
                primaryBtn.setVisibility(View.VISIBLE);
                UiKit.bindPressScale(primaryBtn, 0.96f, () -> {
                    dialog.dismiss();
                    showDialog(activity, null, callback, false, checker);
                }, null);
                return;
            }

            latestHolder[0] = latest;
            notesScroll.setVisibility(View.VISIBLE);
            notesScroll.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (announcement) {
                headerIcon.setIcon(KIconView.Type.HISTORY, UiKit.ROSE_DARK);
                titleView.setText("本次更新 v" + latest.versionName);
                subtitleView.setText((latest.fromGitHub ? "GitHub Releases" : "内置版本公告")
                        + (TextUtils.isEmpty(latest.publishedDate) ? "" : " · " + latest.publishedDate));
                statusPill.setText("公告");
                notesText.setText(ReleaseNotesFormatter.format(latest.body));
                secondaryBtn.setText("更新历史");
                UiKit.bindPressScale(secondaryBtn, 0.96f, openUpdateHistory, null);
                primaryBtn.setText("知道了");
                primaryBtn.setVisibility(View.VISIBLE);
                UiKit.bindPressScale(primaryBtn, 0.96f, dialog::dismiss, null);
                return;
            }

            if (latest.isNewerThanCurrent()) {
                AppUpdateManager.markVersionPrompted(activity, latest.versionName);
                titleView.setText("发现新版本 v" + latest.versionName);
                String sizeHint = latest.apkSizeBytes > 0L
                        ? (" · 约 " + AppUpdateManager.formatBytes(latest.apkSizeBytes))
                        : "";
                String dateHint = !TextUtils.isEmpty(latest.publishedDate) ? (" · " + latest.publishedDate) : "";
                subtitleView.setText("当前 v" + BuildConfig.VERSION_NAME + sizeHint + dateHint);
                statusPill.setText("可更新");
                notesText.setText(ReleaseNotesFormatter.format(latest.body));

                File existing = AppUpdateManager.getLocalApkFile(activity, latest);
                boolean alreadyDownloaded = existing.exists()
                        && latest.apkSizeBytes > 0L
                        && existing.length() == latest.apkSizeBytes;

                secondaryBtn.setText("暂不更新");
                UiKit.bindPressScale(secondaryBtn, 0.96f, dialog::dismiss, null);

                primaryBtn.setVisibility(View.VISIBLE);
                if (alreadyDownloaded) {
                    completedApk[0] = existing;
                    primaryBtn.setText("立即安装");
                    UiKit.bindPressScale(primaryBtn, 0.96f, () ->
                            AppUpdateManager.installDownloadedApk(activity, completedApk[0]), null);
                } else if (!TextUtils.isEmpty(latest.apkUrl)) {
                    primaryBtn.setText("立即下载");
                    UiKit.bindPressScale(primaryBtn, 0.96f, startDownloadHolder[0], null);
                } else {
                    primaryBtn.setText("去 GitHub 下载");
                    UiKit.bindPressScale(primaryBtn, 0.96f, () ->
                            AppUpdateManager.openUrl(activity, latest.htmlUrl), null);
                }
                if (!AppUpdateManager.canInstallRelease(activity)) {
                    notesText.append("\n\n当前为独立调试包。正式版更新请在正式版中安装，不会覆盖你的现有数据。");
                    primaryBtn.setText("查看正式版");
                    UiKit.bindPressScale(primaryBtn, 0.96f, () -> AppUpdateManager.openUrl(activity, latest.htmlUrl), null);
                }
            } else {
                // A locally installed build can be newer than GitHub's latest release.
                // Do not label the older release's date and notes as the installed version.
                AppUpdateManager.ReleaseInfo current = latest.isCurrentVersion() ? latest : null;
                if (current == null) {
                    for (AppUpdateManager.ReleaseInfo item : AppUpdateManager.getBuiltInHistory()) {
                        if (item.isCurrentVersion()) {
                            current = item;
                            break;
                        }
                    }
                }
                headerIcon.setIcon(KIconView.Type.CHECK, dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
                iconWrap.setBackground(UiKit.squircle(dark ? 0xFF1F2B2D : 0xFFE9F8F4, dp(activity, 13)));
                titleView.setText(latest.isCurrentVersion() ? "当前已是最新版本" : "当前是本地测试版本");
                subtitleView.setText("空叶定位 v" + BuildConfig.VERSION_NAME
                        + (current != null && !TextUtils.isEmpty(current.publishedDate)
                        ? (" · " + current.publishedDate) : ""));
                statusPill.setText(latest.isCurrentVersion() ? "最新" : "无需降级");
                statusPill.setTextColor(dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
                statusPill.setBackground(UiKit.squircle(dark ? 0xFF1F2B2D : 0xFFE9F8F4, dp(activity, 9)));
                notesText.setText(current != null ? ReleaseNotesFormatter.format(current.body)
                        : "当前安装版本高于已发布版本，暂无需要安装的更新。");

                secondaryBtn.setText("更新历史");
                UiKit.bindPressScale(secondaryBtn, 0.96f, openUpdateHistory, null);
                primaryBtn.setText("知道了");
                primaryBtn.setVisibility(View.VISIBLE);
                UiKit.bindPressScale(primaryBtn, 0.96f, dialog::dismiss, null);
            }
        };

        OPEN_DIALOGS.put(activity, new WeakReference<>(dialog));
        dialog.show();

        if (preloaded != null) {
            bindResult.onResult(preloaded, null);
        } else {
            activeCheck[0] = checker.check(activity, bindResult);
        }
        return dialog;
    }

    private static final int HISTORY_PAGE_SIZE = 3;

    public static void showUpdateHistorySheet(final Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        UiKit.syncTheme(activity);
        final boolean dark = UiKit.isDark();

        final KSheet sheet = new KSheet(
                activity,
                "更新历史",
                "当前版本 v" + BuildConfig.VERSION_NAME + " · 支持检索、翻页与 GitHub 同步");

        // Top GitHub Repository Card
        LinearLayout repoCard = new LinearLayout(activity);
        repoCard.setOrientation(LinearLayout.HORIZONTAL);
        repoCard.setGravity(Gravity.CENTER_VERTICAL);
        repoCard.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));
        repoCard.setBackground(UiKit.squircleBorder(
                dark ? 0xFF181C28 : 0xFFF5F6FA,
                dark ? 0xFF2D3348 : 0xFFE5E8F0,
                1f,
                dp(activity, 15)));

        FrameLayout ghIcoBox = new FrameLayout(activity);
        ghIcoBox.setBackground(UiKit.squircle(dark ? 0xFF252A3D : 0xFFEAEEF9, dp(activity, 10)));
        KIconView ghIco = new KIconView(activity, KIconView.Type.EXTERNAL_LINK, dark ? 0xFFB8C6FF : 0xFF3E56C4);
        ghIcoBox.addView(ghIco, new FrameLayout.LayoutParams(dp(activity, 17), dp(activity, 17), Gravity.CENTER));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));
        gLp.rightMargin = dp(activity, 10);
        repoCard.addView(ghIcoBox, gLp);

        LinearLayout ghTextCol = new LinearLayout(activity);
        ghTextCol.setOrientation(LinearLayout.VERTICAL);

        TextView ghTitle = new TextView(activity);
        ghTitle.setText("GitHub · Mayleaves/KongyeLocation");
        ghTitle.setTextSize(13.5f);
        ghTitle.setTypeface(null, Typeface.BOLD);
        ghTitle.setTextColor(UiKit.INK);
        ghTextCol.addView(ghTitle);

        TextView ghSub = new TextView(activity);
        ghSub.setText("开源仓库与全部历史发行版下载");
        ghSub.setTextSize(11.5f);
        ghSub.setTextColor(UiKit.TEXT_2);
        ghTextCol.addView(ghSub);
        repoCard.addView(ghTextCol, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView openPill = new TextView(activity);
        openPill.setText("打开");
        openPill.setTextSize(11.5f);
        openPill.setTypeface(null, Typeface.BOLD);
        openPill.setTextColor(UiKit.ROSE_DARK);
        openPill.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5));
        openPill.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(activity, 9)));
        repoCard.addView(openPill);

        UiKit.bindPressScale(repoCard, 0.97f, () ->
                AppUpdateManager.openUrl(activity, AppUpdateManager.REPO_URL), null);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(-1, -2);
        rcLp.bottomMargin = dp(activity, 10);
        sheet.getBody().addView(repoCard, rcLp);

        // Search Bar (Instant keyword filter across version, date, and release notes)
        LinearLayout searchBox = new LinearLayout(activity);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(activity, 12), dp(activity, 3), dp(activity, 8), dp(activity, 3));
        searchBox.setBackground(UiKit.squircleBorder(
                dark ? 0xFF161924 : 0xFFF5F6FA,
                dark ? 0xFF2D3348 : 0xFFE5E8F0,
                1f,
                dp(activity, 14)));

        KIconView searchIco = new KIconView(activity, KIconView.Type.SEARCH, UiKit.TEXT_2);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));
        siLp.rightMargin = dp(activity, 8);
        searchBox.addView(searchIco, siLp);

        final EditText searchInput = new EditText(activity);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setHint("检索版本号、日期或更新内容…");
        searchInput.setTextSize(13.5f);
        searchInput.setTextColor(UiKit.INK);
        searchInput.setHintTextColor(UiKit.TEXT_3);
        searchInput.setPadding(0, dp(activity, 8), 0, dp(activity, 8));
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1f));

        final FrameLayout clearSearchBtn = new FrameLayout(activity);
        clearSearchBtn.setVisibility(View.GONE);
        clearSearchBtn.setContentDescription("清空检索");
        KIconView closeIco = new KIconView(activity, KIconView.Type.CLOSE, UiKit.TEXT_2);
        clearSearchBtn.addView(closeIco, new FrameLayout.LayoutParams(dp(activity, 14), dp(activity, 14), Gravity.CENTER));
        searchBox.addView(clearSearchBtn, new LinearLayout.LayoutParams(dp(activity, 28), dp(activity, 28)));

        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(-1, -2);
        sbLp.bottomMargin = dp(activity, 8);
        sheet.getBody().addView(searchBox, sbLp);

        // Sync status hint line
        final TextView syncHint = new TextView(activity);
        syncHint.setText("正在同步 GitHub 发行版记录…");
        syncHint.setTextSize(11.5f);
        syncHint.setTextColor(UiKit.TEXT_2);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(-1, -2);
        shLp.bottomMargin = dp(activity, 8);
        shLp.leftMargin = dp(activity, 2);
        sheet.getBody().addView(syncHint, shLp);

        // History list container
        final LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sheet.getBody().addView(listBox, new LinearLayout.LayoutParams(-1, -2));

        // Pagination Bar: [ 上一页 ]   第 1 / N 页 · 共 M 条   [ 下一页 ]
        final LinearLayout pagerBar = new LinearLayout(activity);
        pagerBar.setOrientation(LinearLayout.HORIZONTAL);
        pagerBar.setGravity(Gravity.CENTER_VERTICAL);
        pagerBar.setPadding(dp(activity, 2), dp(activity, 4), dp(activity, 2), dp(activity, 4));

        final TextView prevBtn = new TextView(activity);
        prevBtn.setText("上一页");
        prevBtn.setTextSize(12.5f);
        prevBtn.setTypeface(null, Typeface.BOLD);
        prevBtn.setGravity(Gravity.CENTER);
        prevBtn.setPadding(dp(activity, 14), dp(activity, 8), dp(activity, 14), dp(activity, 8));
        prevBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(activity, 11)));
        pagerBar.addView(prevBtn, new LinearLayout.LayoutParams(-2, -2));

        final TextView pageInfoTv = new TextView(activity);
        pageInfoTv.setText("第 1 / 1 页");
        pageInfoTv.setTextSize(12f);
        pageInfoTv.setTextColor(UiKit.TEXT_2);
        pageInfoTv.setGravity(Gravity.CENTER);
        pagerBar.addView(pageInfoTv, new LinearLayout.LayoutParams(0, -2, 1f));

        final TextView nextBtn = new TextView(activity);
        nextBtn.setText("下一页");
        nextBtn.setTextSize(12.5f);
        nextBtn.setTypeface(null, Typeface.BOLD);
        nextBtn.setGravity(Gravity.CENTER);
        nextBtn.setPadding(dp(activity, 14), dp(activity, 8), dp(activity, 14), dp(activity, 8));
        nextBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(activity, 11)));
        pagerBar.addView(nextBtn, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-1, -2);
        pbLp.topMargin = dp(activity, 2);
        pbLp.bottomMargin = dp(activity, 4);
        sheet.getBody().addView(pagerBar, pbLp);

        final List<AppUpdateManager.ReleaseInfo> allItems = new ArrayList<>(AppUpdateManager.getBuiltInHistory());
        final String[] queryHolder = new String[]{""};
        final int[] pageHolder = new int[]{0};

        final Runnable renderPage = () -> {
            String q = queryHolder[0].trim().toLowerCase(Locale.ROOT);
            List<AppUpdateManager.ReleaseInfo> filtered = new ArrayList<>();
            for (AppUpdateManager.ReleaseInfo item : allItems) {
                if (q.isEmpty() || matchesReleaseQuery(item, q)) {
                    filtered.add(item);
                }
            }
            int total = filtered.size();
            int totalPages = Math.max(1, (total + HISTORY_PAGE_SIZE - 1) / HISTORY_PAGE_SIZE);
            if (pageHolder[0] >= totalPages) pageHolder[0] = totalPages - 1;
            if (pageHolder[0] < 0) pageHolder[0] = 0;

            if (total == 0) {
                listBox.removeAllViews();
                TextView emptyTv = new TextView(activity);
                emptyTv.setText("未找到与「" + queryHolder[0].trim() + "」匹配的更新记录");
                emptyTv.setTextSize(13f);
                emptyTv.setTextColor(UiKit.TEXT_2);
                emptyTv.setGravity(Gravity.CENTER);
                emptyTv.setPadding(dp(activity, 16), dp(activity, 28), dp(activity, 16), dp(activity, 28));
                emptyTv.setBackground(UiKit.squircleBorder(
                        dark ? 0xFF171B26 : 0xFFF7F8FC,
                        dark ? 0xFF2B3146 : 0xFFE6E9F2,
                        1f,
                        dp(activity, 15)));
                LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-1, -2);
                eLp.bottomMargin = dp(activity, 8);
                listBox.addView(emptyTv, eLp);
                pagerBar.setVisibility(View.GONE);
                return;
            }

            int start = pageHolder[0] * HISTORY_PAGE_SIZE;
            int end = Math.min(total, start + HISTORY_PAGE_SIZE);
            renderHistoryItems(activity, listBox, filtered.subList(start, end), dark);

            pagerBar.setVisibility(View.VISIBLE);
            pageInfoTv.setText("第 " + (pageHolder[0] + 1) + " / " + totalPages + " 页 · 共 " + total + " 条");

            boolean canPrev = pageHolder[0] > 0;
            boolean canNext = pageHolder[0] < totalPages - 1;
            prevBtn.setEnabled(canPrev);
            prevBtn.setAlpha(canPrev ? 1f : 0.42f);
            prevBtn.setTextColor(canPrev ? UiKit.INK : UiKit.TEXT_3);
            nextBtn.setEnabled(canNext);
            nextBtn.setAlpha(canNext ? 1f : 0.42f);
            nextBtn.setTextColor(canNext ? UiKit.INK : UiKit.TEXT_3);
        };

        UiKit.bindPressScale(prevBtn, 0.94f, () -> {
            if (pageHolder[0] > 0) {
                pageHolder[0]--;
                renderPage.run();
                scrollParentToTop(sheet.getBody());
            }
        }, null);
        UiKit.bindPressScale(nextBtn, 0.94f, () -> {
            pageHolder[0]++;
            renderPage.run();
            scrollParentToTop(sheet.getBody());
        }, null);
        UiKit.bindPressScale(clearSearchBtn, 0.90f, () -> searchInput.setText(""), null);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                String text = s != null ? s.toString() : "";
                queryHolder[0] = text;
                clearSearchBtn.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                pageHolder[0] = 0;
                renderPage.run();
            }
        });

        renderPage.run();

        sheet.addPrimaryButton("在 GitHub 查看全部 Releases", () ->
                AppUpdateManager.openUrl(activity, AppUpdateManager.RELEASES_PAGE_URL));
        sheet.show();

        AppUpdateManager.loadReleaseHistory(activity, (releases, syncedFromGitHub, errorMessage) -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            allItems.clear();
            if (releases != null) allItems.addAll(releases);
            if (syncedFromGitHub) {
                syncHint.setText("已同步 GitHub Releases（共 " + allItems.size() + " 条版本记录）");
                syncHint.setTextColor(dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
            } else {
                syncHint.setText("当前显示内置更新记录（" + (errorMessage != null ? errorMessage : "离线模式") + "）");
            }
            renderPage.run();
        });
    }

    private static boolean matchesReleaseQuery(AppUpdateManager.ReleaseInfo item, String lowerQuery) {
        if (item == null || TextUtils.isEmpty(lowerQuery)) return true;
        return item.versionName.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.tagName.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.title.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.publishedDate.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.body.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private static void scrollParentToTop(View child) {
        if (child != null && child.getParent() instanceof ScrollView) {
            ((ScrollView) child.getParent()).smoothScrollTo(0, 0);
        }
    }

    private static void renderHistoryItems(final Activity activity, LinearLayout container,
                                           List<AppUpdateManager.ReleaseInfo> items, boolean dark) {
        container.removeAllViews();
        if (items == null) return;
        int cardBg = dark ? 0xFF171B26 : 0xFFF7F8FC;
        int border = dark ? 0xFF2B3146 : 0xFFE6E9F2;

        for (int i = 0; i < items.size(); i++) {
            final AppUpdateManager.ReleaseInfo item = items.get(i);
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
            row.setBackground(UiKit.squircleBorder(cardBg, border, 1f, dp(activity, 15)));

            LinearLayout top = new LinearLayout(activity);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView verTv = new TextView(activity);
            verTv.setText("v" + item.versionName);
            verTv.setTextSize(14.5f);
            verTv.setTypeface(null, Typeface.BOLD);
            verTv.setTextColor(UiKit.INK);
            top.addView(verTv);

            if (item.isNewerThanCurrent()) {
                addTag(activity, top, "新版本", UiKit.ROSE_SOFT, UiKit.ROSE_DARK);
            } else if (item.isCurrentVersion()) {
                addTag(activity, top, "当前版本",
                        dark ? 0xFF1F2B2D : 0xFFE9F8F4,
                        dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
            } else if (item.fromGitHub) {
                addTag(activity, top, "GitHub",
                        dark ? 0xFF252A3D : 0xFFEAEEF9,
                        dark ? 0xFFB8C6FF : 0xFF3E56C4);
            }

            View spacer = new View(activity);
            top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

            if (!TextUtils.isEmpty(item.publishedDate)) {
                TextView dateTv = new TextView(activity);
                dateTv.setText(item.publishedDate);
                dateTv.setTextSize(11.5f);
                dateTv.setTextColor(UiKit.TEXT_2);
                top.addView(dateTv);
            }

            row.addView(top, new LinearLayout.LayoutParams(-1, -2));

            TextView bodyTv = new TextView(activity);
            bodyTv.setText(ReleaseNotesFormatter.format(item.body));
            bodyTv.setTextSize(12.5f);
            bodyTv.setTextColor(UiKit.TEXT_2);
            bodyTv.setLineSpacing(dp(activity, 3.5f), 1f);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
            bLp.topMargin = dp(activity, 7);
            row.addView(bodyTv, bLp);

            if (item.fromGitHub) {
                TextView linkTv = new TextView(activity);
                linkTv.setText(item.isNewerThanCurrent() ? "点击弹窗下载此版本 →" : "在 GitHub 查看发行说明 →");
                linkTv.setTextSize(11.5f);
                linkTv.setTypeface(null, Typeface.BOLD);
                linkTv.setTextColor(UiKit.ROSE_DARK);
                LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-2, -2);
                lLp.topMargin = dp(activity, 7);
                row.addView(linkTv, lLp);
                UiKit.bindPressScale(row, 0.98f, () -> {
                    if (item.isNewerThanCurrent()) {
                        showCheckUpdateDialog(activity, item);
                    } else {
                        AppUpdateManager.openUrl(activity, item.htmlUrl);
                    }
                }, null);
            }

            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
            rLp.bottomMargin = dp(activity, 9);
            container.addView(row, rLp);
        }
    }

    private static void addTag(Activity activity, LinearLayout parent, String text, int bg, int fg) {
        TextView tag = new TextView(activity);
        tag.setText(text);
        tag.setTextSize(10.5f);
        tag.setTypeface(null, Typeface.BOLD);
        tag.setTextColor(fg);
        tag.setPadding(dp(activity, 7), dp(activity, 2.5f), dp(activity, 7), dp(activity, 2.5f));
        tag.setBackground(UiKit.squircle(bg, dp(activity, 7)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(activity, 7);
        parent.addView(tag, lp);
    }

    private static int dp(Activity activity, float v) {
        return UiKit.dp(activity, v);
    }
}
