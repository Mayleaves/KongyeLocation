package io.virtualapp.update;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.virtualapp.BuildConfig;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.UiKit;

/**
 * Dedicated full-screen Update History page featuring:
 * - GitHub repository & Releases quick entry
 * - Real-time search across version numbers, dates, and release notes
 * - Pinned bottom pagination controls with smooth scroll-to-top
 */
public final class UpdateHistoryActivity extends Activity {

    private static final int PAGE_SIZE = 5;

    private final List<AppUpdateManager.ReleaseInfo> allItems = new ArrayList<>();
    private String currentQuery = "";
    private int currentPage = 0;

    private ScrollView listScroll;
    private LinearLayout listBox;
    private TextView syncHint;
    private LinearLayout pagerBar;
    private TextView prevBtn;
    private TextView pageInfoTv;
    private TextView nextBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.syncTheme(this);
        UiKit.applySystemBars(this, false);
        final boolean dark = UiKit.isDark();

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

        // 1. Top Navigation Bar
        FrameLayout navBar = new FrameLayout(this);
        navBar.setPadding(dp(20), dp(10), dp(20), dp(10));
        root.addView(navBar, new LinearLayout.LayoutParams(-1, dp(56)));

        FrameLayout backBtn = new FrameLayout(this);
        backBtn.setContentDescription("返回");
        backBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(13)));
        KIconView backIco = new KIconView(this, KIconView.Type.BACK, UiKit.INK);
        backBtn.addView(backIco, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(backBtn, 0.92f, this::finish, null);
        navBar.addView(backBtn, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.START | Gravity.CENTER_VERTICAL));

        TextView navTitle = new TextView(this);
        navTitle.setText("更新历史");
        navTitle.setTextSize(18.5f);
        navTitle.setTypeface(null, Typeface.BOLD);
        navTitle.setLetterSpacing(0.05f);
        navTitle.setTextColor(UiKit.INK);
        navBar.addView(navTitle, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        LinearLayout ghBtn = new LinearLayout(this);
        ghBtn.setOrientation(LinearLayout.HORIZONTAL);
        ghBtn.setGravity(Gravity.CENTER_VERTICAL);
        ghBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        ghBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(12)));
        KIconView ghBtnIco = new KIconView(this, KIconView.Type.EXTERNAL_LINK, UiKit.ROSE_DARK);
        LinearLayout.LayoutParams giLp = new LinearLayout.LayoutParams(dp(13), dp(13));
        giLp.rightMargin = dp(4);
        ghBtn.addView(ghBtnIco, giLp);
        TextView ghBtnTv = new TextView(this);
        ghBtnTv.setText("GitHub");
        ghBtnTv.setTextSize(12f);
        ghBtnTv.setTypeface(null, Typeface.BOLD);
        ghBtnTv.setTextColor(UiKit.INK);
        ghBtn.addView(ghBtnTv);
        UiKit.bindPressScale(ghBtn, 0.94f, () ->
                AppUpdateManager.openUrl(this, AppUpdateManager.REPO_URL), null);
        navBar.addView(ghBtn, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));

        // 2. Pinned Top Controls (GitHub Card + Search Bar + Sync Hint)
        LinearLayout topArea = new LinearLayout(this);
        topArea.setOrientation(LinearLayout.VERTICAL);
        topArea.setPadding(dp(20), dp(4), dp(20), dp(6));
        root.addView(topArea, new LinearLayout.LayoutParams(-1, -2));

        // GitHub Repository Banner Card
        LinearLayout repoCard = new LinearLayout(this);
        repoCard.setOrientation(LinearLayout.HORIZONTAL);
        repoCard.setGravity(Gravity.CENTER_VERTICAL);
        repoCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        repoCard.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(16)));

        FrameLayout ghIcoBox = new FrameLayout(this);
        ghIcoBox.setBackground(UiKit.squircle(dark ? 0xFF252A3D : 0xFFEAEEF9, dp(11)));
        KIconView ghIco = new KIconView(this, KIconView.Type.EXTERNAL_LINK, dark ? 0xFFB8C6FF : 0xFF3E56C4);
        ghIcoBox.addView(ghIco, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        gLp.rightMargin = dp(11);
        repoCard.addView(ghIcoBox, gLp);

        LinearLayout ghTextCol = new LinearLayout(this);
        ghTextCol.setOrientation(LinearLayout.VERTICAL);

        TextView ghTitle = new TextView(this);
        ghTitle.setText("Mayleaves / KongyeLocation");
        ghTitle.setTextSize(14f);
        ghTitle.setTypeface(null, Typeface.BOLD);
        ghTitle.setTextColor(UiKit.INK);
        ghTextCol.addView(ghTitle);

        TextView ghSub = new TextView(this);
        ghSub.setText("当前版本 v" + BuildConfig.VERSION_NAME + " · 查看开源仓库与全部发行版");
        ghSub.setTextSize(11.5f);
        ghSub.setTextColor(UiKit.TEXT_2);
        LinearLayout.LayoutParams gsLp = new LinearLayout.LayoutParams(-2, -2);
        gsLp.topMargin = dp(2);
        ghTextCol.addView(ghSub, gsLp);
        repoCard.addView(ghTextCol, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView relPill = new TextView(this);
        relPill.setText("Releases");
        relPill.setTextSize(11.5f);
        relPill.setTypeface(null, Typeface.BOLD);
        relPill.setTextColor(UiKit.ROSE_DARK);
        relPill.setPadding(dp(10), dp(5.5f), dp(10), dp(5.5f));
        relPill.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(9)));
        repoCard.addView(relPill);

        UiKit.bindPressScale(repoCard, 0.97f, () ->
                AppUpdateManager.openUrl(this, AppUpdateManager.RELEASES_PAGE_URL), null);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(-1, -2);
        rcLp.bottomMargin = dp(10);
        topArea.addView(repoCard, rcLp);

        // Search Bar
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(13), dp(3), dp(8), dp(3));
        searchBox.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(14)));

        KIconView searchIco = new KIconView(this, KIconView.Type.SEARCH, UiKit.TEXT_2);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        siLp.rightMargin = dp(8);
        searchBox.addView(searchIco, siLp);

        final EditText searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setHint("检索版本号、日期或更新内容…");
        searchInput.setTextSize(14f);
        searchInput.setTextColor(UiKit.INK);
        searchInput.setHintTextColor(UiKit.TEXT_3);
        searchInput.setPadding(0, dp(9), 0, dp(9));
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1f));

        final FrameLayout clearBtn = new FrameLayout(this);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setContentDescription("清空检索");
        KIconView closeIco = new KIconView(this, KIconView.Type.CLOSE, UiKit.TEXT_2);
        clearBtn.addView(closeIco, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        UiKit.bindPressScale(clearBtn, 0.90f, () -> searchInput.setText(""), null);
        searchBox.addView(clearBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(-1, -2);
        sbLp.bottomMargin = dp(8);
        topArea.addView(searchBox, sbLp);

        syncHint = new TextView(this);
        syncHint.setText("正在同步 GitHub Releases…");
        syncHint.setTextSize(11.5f);
        syncHint.setTextColor(UiKit.TEXT_2);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(-1, -2);
        shLp.leftMargin = dp(4);
        topArea.addView(syncHint, shLp);

        // 3. Scrollable Version Cards Area
        listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(false);
        root.addView(listScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(20), dp(6), dp(20), dp(16));
        listScroll.addView(listBox, new ViewGroup.LayoutParams(-1, -2));

        // 4. Pinned Bottom Pagination Bar
        pagerBar = new LinearLayout(this);
        pagerBar.setOrientation(LinearLayout.HORIZONTAL);
        pagerBar.setGravity(Gravity.CENTER_VERTICAL);
        pagerBar.setPadding(dp(20), dp(10), dp(20), dp(14));
        pagerBar.setBackgroundColor(UiKit.BG);

        prevBtn = new TextView(this);
        prevBtn.setText("上一页");
        prevBtn.setTextSize(13f);
        prevBtn.setTypeface(null, Typeface.BOLD);
        prevBtn.setGravity(Gravity.CENTER);
        prevBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        prevBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(12)));
        pagerBar.addView(prevBtn, new LinearLayout.LayoutParams(-2, -2));

        pageInfoTv = new TextView(this);
        pageInfoTv.setText("第 1 / 1 页");
        pageInfoTv.setTextSize(12.5f);
        pageInfoTv.setTextColor(UiKit.TEXT_2);
        pageInfoTv.setGravity(Gravity.CENTER);
        pagerBar.addView(pageInfoTv, new LinearLayout.LayoutParams(0, -2, 1f));

        nextBtn = new TextView(this);
        nextBtn.setText("下一页");
        nextBtn.setTextSize(13f);
        nextBtn.setTypeface(null, Typeface.BOLD);
        nextBtn.setGravity(Gravity.CENTER);
        nextBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        nextBtn.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(12)));
        pagerBar.addView(nextBtn, new LinearLayout.LayoutParams(-2, -2));

        root.addView(pagerBar, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);

        UiKit.bindPressScale(prevBtn, 0.94f, () -> {
            if (currentPage > 0) {
                currentPage--;
                renderPage();
                listScroll.smoothScrollTo(0, 0);
            }
        }, null);
        UiKit.bindPressScale(nextBtn, 0.94f, () -> {
            currentPage++;
            renderPage();
            listScroll.smoothScrollTo(0, 0);
        }, null);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                currentQuery = s != null ? s.toString() : "";
                clearBtn.setVisibility(currentQuery.isEmpty() ? View.GONE : View.VISIBLE);
                currentPage = 0;
                renderPage();
                listScroll.scrollTo(0, 0);
            }
        });

        allItems.addAll(AppUpdateManager.getBuiltInHistory());
        renderPage();

        AppUpdateManager.loadReleaseHistory(this, (releases, syncedFromGitHub, errorMessage) -> {
            if (isFinishing() || isDestroyed()) return;
            allItems.clear();
            if (releases != null) allItems.addAll(releases);
            if (syncedFromGitHub) {
                syncHint.setText("已同步 GitHub Releases（共 " + allItems.size() + " 条版本记录）");
                syncHint.setTextColor(dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
            } else {
                syncHint.setText("当前显示内置更新记录（" + (errorMessage != null ? errorMessage : "离线模式") + "）");
            }
            renderPage();
        });
    }

    private void renderPage() {
        final boolean dark = UiKit.isDark();
        String q = currentQuery.trim().toLowerCase(Locale.ROOT);
        List<AppUpdateManager.ReleaseInfo> filtered = new ArrayList<>();
        for (AppUpdateManager.ReleaseInfo item : allItems) {
            if (q.isEmpty() || matchesQuery(item, q)) {
                filtered.add(item);
            }
        }

        int total = filtered.size();
        int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        if (currentPage >= totalPages) currentPage = totalPages - 1;
        if (currentPage < 0) currentPage = 0;

        listBox.removeAllViews();

        if (total == 0) {
            TextView emptyTv = new TextView(this);
            emptyTv.setText("未找到与「" + currentQuery.trim() + "」匹配的更新记录");
            emptyTv.setTextSize(13.5f);
            emptyTv.setTextColor(UiKit.TEXT_2);
            emptyTv.setGravity(Gravity.CENTER);
            emptyTv.setPadding(dp(18), dp(36), dp(18), dp(36));
            emptyTv.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(16)));
            listBox.addView(emptyTv, new LinearLayout.LayoutParams(-1, -2));
            pagerBar.setVisibility(View.GONE);
            return;
        }

        int start = currentPage * PAGE_SIZE;
        int end = Math.min(total, start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            final AppUpdateManager.ReleaseInfo item = filtered.get(i);
            listBox.addView(buildVersionCard(item, dark), makeCardLp());
        }

        pagerBar.setVisibility(View.VISIBLE);
        pageInfoTv.setText("第 " + (currentPage + 1) + " / " + totalPages + " 页 · 共 " + total + " 条");

        boolean canPrev = currentPage > 0;
        boolean canNext = currentPage < totalPages - 1;
        prevBtn.setEnabled(canPrev);
        prevBtn.setAlpha(canPrev ? 1f : 0.40f);
        prevBtn.setTextColor(canPrev ? UiKit.INK : UiKit.TEXT_3);
        nextBtn.setEnabled(canNext);
        nextBtn.setAlpha(canNext ? 1f : 0.40f);
        nextBtn.setTextColor(canNext ? UiKit.INK : UiKit.TEXT_3);
    }

    private LinearLayout.LayoutParams makeCardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        return lp;
    }

    private View buildVersionCard(final AppUpdateManager.ReleaseInfo item, boolean dark) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(18)));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView verTv = new TextView(this);
        verTv.setText("v" + item.versionName);
        verTv.setTextSize(15.5f);
        verTv.setTypeface(null, Typeface.BOLD);
        verTv.setTextColor(UiKit.INK);
        top.addView(verTv);

        if (item.isNewerThanCurrent()) {
            addTag(top, "新版本", UiKit.ROSE_SOFT, UiKit.ROSE_DARK);
        } else if (item.isCurrentVersion()) {
            addTag(top, "当前版本",
                    dark ? 0xFF1F2B2D : 0xFFE9F8F4,
                    dark ? 0xFF8CD4C4 : 0xFF1F9A7E);
        } else if (item.fromGitHub) {
            addTag(top, "GitHub",
                    dark ? 0xFF252A3D : 0xFFEAEEF9,
                    dark ? 0xFFB8C6FF : 0xFF3E56C4);
        }

        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        if (!TextUtils.isEmpty(item.publishedDate)) {
            TextView dateTv = new TextView(this);
            dateTv.setText(item.publishedDate);
            dateTv.setTextSize(12f);
            dateTv.setTextColor(UiKit.TEXT_2);
            top.addView(dateTv);
        }

        card.addView(top, new LinearLayout.LayoutParams(-1, -2));

        TextView bodyTv = new TextView(this);
        bodyTv.setText(item.body);
        bodyTv.setTextSize(13f);
        bodyTv.setTextColor(UiKit.TEXT_2);
        bodyTv.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
        bLp.topMargin = dp(8);
        card.addView(bodyTv, bLp);

        if (item.fromGitHub) {
            TextView linkTv = new TextView(this);
            linkTv.setText(item.isNewerThanCurrent() ? "点击弹窗下载此版本 →" : "在 GitHub 查看发行说明 →");
            linkTv.setTextSize(12f);
            linkTv.setTypeface(null, Typeface.BOLD);
            linkTv.setTextColor(UiKit.ROSE_DARK);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-2, -2);
            lLp.topMargin = dp(9);
            card.addView(linkTv, lLp);
            UiKit.bindPressScale(card, 0.98f, () -> {
                if (item.isNewerThanCurrent()) {
                    UpdateDialogHelper.showCheckUpdateDialog(this, item);
                } else {
                    AppUpdateManager.openUrl(this, item.htmlUrl);
                }
            }, null);
        }

        return card;
    }

    private void addTag(LinearLayout parent, String text, int bg, int fg) {
        TextView tag = new TextView(this);
        tag.setText(text);
        tag.setTextSize(10.5f);
        tag.setTypeface(null, Typeface.BOLD);
        tag.setTextColor(fg);
        tag.setPadding(dp(8), dp(3), dp(8), dp(3));
        tag.setBackground(UiKit.squircle(bg, dp(8)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(8);
        parent.addView(tag, lp);
    }

    private static boolean matchesQuery(AppUpdateManager.ReleaseInfo item, String lowerQuery) {
        if (item == null || TextUtils.isEmpty(lowerQuery)) return true;
        return item.versionName.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.tagName.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.title.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.publishedDate.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || item.body.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
