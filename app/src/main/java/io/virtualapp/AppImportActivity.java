package io.virtualapp;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.lody.virtual.client.core.InstallStrategy;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.remote.InstallResult;
import com.lody.virtual.remote.InstalledAppInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.SelectionCard;
import io.virtualapp.ui.SquircleAppIconView;
import io.virtualapp.ui.UiKit;

/**
 * Minimalist Kongye-style host app importer:
 * - Fixes Android 11-16 Split APK /data/app 0711 directory permission issue via local staging
 * - Handles domestic OEM ROM (ColorOS / HyperOS / OriginOS) GET_INSTALLED_APPS + Launcher query fallback
 * - Supports direct local APK file import via SAF
 */
public final class AppImportActivity extends Activity {

    private static final String PERM_GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS";
    private static final int REQ_OEM_APP_LIST_PERM = 201;
    private static final int REQ_OPEN_APK_FILE = 202;

    private static final int FILTER_USER = 0;
    private static final int FILTER_ALL = 1;
    private static final int FILTER_UNIMPORTED = 2;

    private static final class HostAppItem {
        final String packageName;
        final String label;
        final String versionName;
        final String baseApkPath;
        final String[] splitApkPaths;
        final boolean isUserApp;
        boolean alreadyImported;

        HostAppItem(String packageName, String label, String versionName,
                    String baseApkPath, String[] splitApkPaths,
                    boolean isUserApp, boolean alreadyImported) {
            this.packageName = packageName;
            this.label = label;
            this.versionName = versionName != null ? versionName : "";
            this.baseApkPath = baseApkPath;
            this.splitApkPaths = splitApkPaths;
            this.isUserApp = isUserApp;
            this.alreadyImported = alreadyImported;
        }
    }

    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Drawable> iconCache = new LruCache<>(120);

    private final List<HostAppItem> allApps = new ArrayList<>();
    private final List<HostAppItem> filteredApps = new ArrayList<>();
    private final Set<String> selectedPackages = new LinkedHashSet<>();

    private EditText searchInput;
    private LinearLayout romPermBanner;
    private TextView emptyView;
    private TextView segUserTab;
    private TextView segAllTab;
    private TextView segNewTab;
    private ListView listView;
    private Button confirmBtn;
    private LinearLayout progressOverlay;
    private TextView progressText;
    private HostAppAdapter adapter;

    private int activeFilter = FILTER_USER;
    private boolean importing;
    private boolean requestedOemPermOnce;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.syncTheme(this);
        UiKit.applySystemBars(this, false);

        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(UiKit.BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        screen.addView(root, new FrameLayout.LayoutParams(-1, -1));

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        // 1. Minimalist Top Bar
        LinearLayout topSection = new LinearLayout(this);
        topSection.setOrientation(LinearLayout.VERTICAL);
        topSection.setPadding(dp(20), dp(12), dp(20), dp(10));
        root.addView(topSection, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout navBar = new FrameLayout(this);
        topSection.addView(navBar, new LinearLayout.LayoutParams(-1, dp(40)));

        FrameLayout backBtn = new FrameLayout(this);
        backBtn.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(12)));
        KIconView backIcon = new KIconView(this, KIconView.Type.BACK, UiKit.INK);
        backBtn.addView(backIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(backBtn, 0.94f, () -> {
            if (!importing) finish();
        }, null);
        navBar.addView(backBtn, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.START | Gravity.CENTER_VERTICAL));

        TextView titleView = new TextView(this);
        titleView.setText("添加应用");
        titleView.setTextSize(18);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setTextColor(UiKit.INK);
        titleView.setGravity(Gravity.CENTER);
        navBar.addView(titleView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        TextView apkPickerBtn = new TextView(this);
        apkPickerBtn.setText("本地 APK");
        apkPickerBtn.setTextSize(12.5f);
        apkPickerBtn.setTypeface(null, Typeface.BOLD);
        apkPickerBtn.setTextColor(UiKit.INK);
        apkPickerBtn.setGravity(Gravity.CENTER);
        apkPickerBtn.setPadding(dp(12), 0, dp(12), 0);
        apkPickerBtn.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(12)));
        UiKit.bindPressScale(apkPickerBtn, 0.95f, this::openLocalApkPicker, null);
        navBar.addView(apkPickerBtn, new FrameLayout.LayoutParams(-2, dp(34), Gravity.END | Gravity.CENTER_VERTICAL));

        // 2. Soft Borderless Search Capsule
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(14)));
        searchBox.setPadding(dp(14), 0, dp(10), 0);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1, dp(44));
        searchLp.topMargin = dp(12);
        topSection.addView(searchBox, searchLp);

        KIconView searchIcon = new KIconView(this, KIconView.Type.SEARCH, UiKit.TEXT_2);
        LinearLayout.LayoutParams sIcoLp = new LinearLayout.LayoutParams(dp(17), dp(17));
        sIcoLp.rightMargin = dp(8);
        searchBox.addView(searchIcon, sIcoLp);

        searchInput = new EditText(this);
        searchInput.setId(R.id.import_search_input);
        searchInput.setHint("搜索应用名称");
        searchInput.setHintTextColor(UiKit.TEXT_2);
        searchInput.setTextColor(UiKit.INK);
        searchInput.setTextSize(14.5f);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, -1, 1f));

        FrameLayout clearQueryBtn = new FrameLayout(this);
        clearQueryBtn.setVisibility(View.GONE);
        KIconView clearIcon = new KIconView(this, KIconView.Type.CLOSE, UiKit.TEXT_2);
        clearQueryBtn.addView(clearIcon, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        UiKit.bindPressScale(clearQueryBtn, 0.92f, () -> searchInput.setText(""), null);
        searchBox.addView(clearQueryBtn, new LinearLayout.LayoutParams(dp(28), dp(28)));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                clearQueryBtn.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                applyFilter();
            }
        });

        // 3. KongyeReader-style Segmented Control
        LinearLayout segContainer = new LinearLayout(this);
        segContainer.setOrientation(LinearLayout.HORIZONTAL);
        segContainer.setPadding(dp(3), dp(3), dp(3), dp(3));
        segContainer.setBackground(UiKit.squircle(UiKit.CHIP, dp(12)));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(-1, dp(38));
        segLp.topMargin = dp(10);
        topSection.addView(segContainer, segLp);

        segUserTab = createSegmentTab("常用应用", FILTER_USER);
        segAllTab = createSegmentTab("全部应用", FILTER_ALL);
        segNewTab = createSegmentTab("未添加", FILTER_UNIMPORTED);
        segContainer.addView(segUserTab, new LinearLayout.LayoutParams(0, -1, 1f));
        segContainer.addView(segAllTab, new LinearLayout.LayoutParams(0, -1, 1f));
        segContainer.addView(segNewTab, new LinearLayout.LayoutParams(0, -1, 1f));
        styleSegmentTabs();

        // Optional OEM App-List Permission Banner (shown only if ROM hides user apps)
        romPermBanner = new LinearLayout(this);
        romPermBanner.setOrientation(LinearLayout.HORIZONTAL);
        romPermBanner.setGravity(Gravity.CENTER_VERTICAL);
        romPermBanner.setPadding(dp(14), dp(10), dp(12), dp(10));
        romPermBanner.setBackground(UiKit.squircle(UiKit.ROSE_SOFT, dp(14)));
        romPermBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams rpbLp = new LinearLayout.LayoutParams(-1, -2);
        rpbLp.topMargin = dp(10);
        topSection.addView(romPermBanner, rpbLp);

        TextView rpbText = new TextView(this);
        rpbText.setText("未发现第三方软件？请在系统权限中允许「读取应用列表」");
        rpbText.setTextSize(12);
        rpbText.setTextColor(UiKit.ROSE_DARK);
        romPermBanner.addView(rpbText, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView rpbBtn = new TextView(this);
        rpbBtn.setText("去开启");
        rpbBtn.setTextSize(12);
        rpbBtn.setTypeface(null, Typeface.BOLD);
        rpbBtn.setTextColor(Color.WHITE);
        rpbBtn.setPadding(dp(11), dp(5), dp(11), dp(5));
        rpbBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(9)));
        UiKit.bindPressScale(rpbBtn, 0.95f, this::openAppPermissionSettings, null);
        LinearLayout.LayoutParams rpbBtnLp = new LinearLayout.LayoutParams(-2, -2);
        rpbBtnLp.leftMargin = dp(8);
        romPermBanner.addView(rpbBtn, rpbBtnLp);

        // 4. Clean App List
        FrameLayout listContainer = new FrameLayout(this);
        listContainer.setPadding(dp(20), 0, dp(20), 0);
        root.addView(listContainer, new LinearLayout.LayoutParams(-1, 0, 1f));

        listView = new ListView(this);
        listView.setId(R.id.import_app_list);
        listView.setDivider(null);
        listView.setDividerHeight(dp(8));
        listView.setClipToPadding(false);
        listView.setVerticalScrollBarEnabled(false);
        listView.setPadding(0, dp(4), 0, dp(16));
        listView.setSelector(android.R.color.transparent);
        listContainer.addView(listView, new FrameLayout.LayoutParams(-1, -1));

        emptyView = new TextView(this);
        emptyView.setText("正在读取手机应用…");
        emptyView.setTextSize(14);
        emptyView.setTextColor(UiKit.TEXT_2);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(32), dp(32), dp(32), dp(32));
        listContainer.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));
        listView.setEmptyView(emptyView);

        adapter = new HostAppAdapter();
        listView.setAdapter(adapter);
        listView.setRecyclerListener(adapter::onRowRecycled);
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }
            @Override public void onScroll(AbsListView view, int first, int count, int total) {
                adapter.finishHiddenRows();
            }
        });
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (importing || position < 0 || position >= filteredApps.size()) return;
            HostAppItem item = filteredApps.get(position);
            if (selectedPackages.contains(item.packageName)) {
                selectedPackages.remove(item.packageName);
            } else {
                selectedPackages.add(item.packageName);
            }
            adapter.notifyDataSetChanged();
            updateConfirmBar();
        });

        // 5. Minimalist Bottom Bar
        View hairline = new View(this);
        hairline.setBackgroundColor(UiKit.LINE);
        root.addView(hairline, new LinearLayout.LayoutParams(-1, 1));

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(UiKit.BG);
        bottomBar.setPadding(dp(20), dp(12), dp(20), dp(16));
        root.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));

        confirmBtn = new Button(this);
        confirmBtn.setId(R.id.import_confirm_btn);
        confirmBtn.setAllCaps(false);
        confirmBtn.setStateListAnimator(null);
        confirmBtn.setTextSize(15.5f);
        confirmBtn.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-1, dp(50));
        bottomBar.addView(confirmBtn, btnLp);
        UiKit.bindPressScale(confirmBtn, 0.97f, this::importSelectedApps, null);
        updateConfirmBar();

        // 6. Clean Progress Modal
        progressOverlay = new LinearLayout(this);
        progressOverlay.setOrientation(LinearLayout.VERTICAL);
        progressOverlay.setGravity(Gravity.CENTER);
        progressOverlay.setBackgroundColor(0x52000000);
        progressOverlay.setClickable(true);
        progressOverlay.setVisibility(View.GONE);

        LinearLayout dialogBox = new LinearLayout(this);
        dialogBox.setOrientation(LinearLayout.VERTICAL);
        dialogBox.setGravity(Gravity.CENTER_HORIZONTAL);
        dialogBox.setPadding(dp(28), dp(26), dp(28), dp(24));
        dialogBox.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(22)));
        UiKit.applySoftShadow(dialogBox, dp(22), dp(12));

        ProgressBar spinner = new ProgressBar(this);
        if (Build.VERSION.SDK_INT >= 21) {
            spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(UiKit.ROSE));
        }
        dialogBox.addView(spinner, new LinearLayout.LayoutParams(dp(36), dp(36)));

        progressText = new TextView(this);
        progressText.setText("正在添加应用…");
        progressText.setTextSize(14);
        progressText.setTypeface(null, Typeface.BOLD);
        progressText.setTextColor(UiKit.INK);
        progressText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(-2, -2);
        ptLp.topMargin = dp(14);
        dialogBox.addView(progressText, ptLp);

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(dp(240), -2, Gravity.CENTER);
        progressOverlay.addView(dialogBox, boxLp);
        screen.addView(progressOverlay, new FrameLayout.LayoutParams(-1, -1));

        setContentView(screen);
        maybeRequestOemAppListPermission();
        loadInstalledHostApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!importing && !allApps.isEmpty()) {
            loadInstalledHostApps();
        }
    }

    private void maybeRequestOemAppListPermission() {
        if (requestedOemPermOnce || Build.VERSION.SDK_INT < 23) return;
        requestedOemPermOnce = true;
        try {
            // Only request if this ROM actually defines com.android.permission.GET_INSTALLED_APPS
            getPackageManager().getPermissionInfo(PERM_GET_INSTALLED_APPS, 0);
            if (checkSelfPermission(PERM_GET_INSTALLED_APPS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{PERM_GET_INSTALLED_APPS}, REQ_OEM_APP_LIST_PERM);
            }
        } catch (Throwable ignored) {
        }
    }

    private void openAppPermissionSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    private void openLocalApkPicker() {
        if (importing) return;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/vnd.android.package-archive");
            startActivityForResult(intent, REQ_OPEN_APK_FILE);
        } catch (Throwable e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.setType("*/*");
                startActivityForResult(fallback, REQ_OPEN_APK_FILE);
            } catch (Throwable ignored) {
                Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private TextView createSegmentTab(String text, final int filterMode) {
        TextView tab = new TextView(this);
        tab.setText(text);
        tab.setTextSize(13);
        tab.setGravity(Gravity.CENTER);
        UiKit.bindPressScale(tab, 0.97f, () -> {
            if (importing) return;
            activeFilter = filterMode;
            styleSegmentTabs();
            applyFilter();
        }, null);
        return tab;
    }

    private void styleSegmentTabs() {
        styleSingleTab(segUserTab, activeFilter == FILTER_USER);
        styleSingleTab(segAllTab, activeFilter == FILTER_ALL);
        styleSingleTab(segNewTab, activeFilter == FILTER_UNIMPORTED);
    }

    private void styleSingleTab(TextView tab, boolean selected) {
        tab.setTextColor(selected ? UiKit.INK : UiKit.TEXT_2);
        tab.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        if (selected) {
            tab.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(9.5f)));
            tab.setElevation(dp(1.5f));
        } else {
            tab.setBackground(null);
            tab.setElevation(0f);
        }
    }

    private void loadInstalledHostApps() {
        worker.execute(() -> {
            PackageManager pm = getPackageManager();
            String hostPkg = getPackageName();
            Map<String, ApplicationInfo> discovered = new HashMap<>();
            Map<String, ApplicationInfo> installedInfo = new HashMap<>();
            Map<String, String> versionMap = new HashMap<>();

            // Source 1: getInstalledPackages
            try {
                List<PackageInfo> packages = pm.getInstalledPackages(0);
                if (packages != null) {
                    for (PackageInfo pi : packages) {
                        if (pi != null && pi.applicationInfo != null && !TextUtils.isEmpty(pi.packageName)) {
                            installedInfo.put(pi.packageName, pi.applicationInfo);
                            versionMap.put(pi.packageName, pi.versionName != null ? pi.versionName : "");
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            // Source 2: queryIntentActivities(MAIN/LAUNCHER) — works via <queries> even on strict OEM ROMs
            try {
                Intent mainIntent = new Intent(Intent.ACTION_MAIN);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolves = pm.queryIntentActivities(mainIntent, 0);
                if (resolves != null) {
                    for (ResolveInfo ri : resolves) {
                        if (ri == null || ri.activityInfo == null || ri.activityInfo.applicationInfo == null) {
                            continue;
                        }
                        String pkg = ri.activityInfo.packageName;
                        if (!TextUtils.isEmpty(pkg) && !discovered.containsKey(pkg)) {
                            ApplicationInfo complete = installedInfo.get(pkg);
                            discovered.put(pkg, complete != null ? complete : ri.activityInfo.applicationInfo);
                            try {
                                if (!versionMap.containsKey(pkg)) {
                                    PackageInfo pi = pm.getPackageInfo(pkg, 0);
                                    if (pi != null && pi.versionName != null) versionMap.put(pkg, pi.versionName);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            // Some OEMs hide launcher queries; use the slower per-package fallback only then.
            if (discovered.isEmpty()) for (Map.Entry<String, ApplicationInfo> item : installedInfo.entrySet()) {
                try {
                    if (pm.getLaunchIntentForPackage(item.getKey()) != null) discovered.put(item.getKey(), item.getValue());
                } catch (RuntimeException ignored) { }
            }

            Set<String> sandboxInstalled = new HashSet<>();
            try {
                if (VirtualCore.get().isStartup()) {
                    for (InstalledAppInfo info : VirtualCore.get().getInstalledAppsAsUser(0, 0)) {
                        sandboxInstalled.add(info.packageName);
                    }
                }
            } catch (Throwable ignored) {
            }

            List<HostAppItem> loaded = new ArrayList<>();
            for (Map.Entry<String, ApplicationInfo> entry : discovered.entrySet()) {
                String pkg = entry.getKey();
                ApplicationInfo ai = entry.getValue();
                if (hostPkg.equals(pkg) || "com.kongye.sandboxprobe".equals(pkg) || pkg.endsWith(".test")) {
                    continue;
                }
                // Refresh full ApplicationInfo so splitSourceDirs is always populated
                try {
                    if (!installedInfo.containsKey(pkg)) {
                    ApplicationInfo fresh = pm.getApplicationInfo(pkg, 0);
                    if (fresh != null) ai = fresh;
                    }
                } catch (Throwable ignored) {
                }

                String baseApk = ai.publicSourceDir != null ? ai.publicSourceDir : ai.sourceDir;
                if (TextUtils.isEmpty(baseApk)) continue;
                String[] splits = ai.splitPublicSourceDirs != null
                        ? ai.splitPublicSourceDirs
                        : ai.splitSourceDirs;

                boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isUpdatedSystem = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                boolean isUserApp = !isSystem || isUpdatedSystem;

                CharSequence cs = null;
                try { cs = ai.loadLabel(pm); } catch (RuntimeException ignored) { }
                String label = cs != null ? cs.toString().trim() : pkg;
                loaded.add(new HostAppItem(
                        pkg,
                        label,
                        versionMap.get(pkg),
                        baseApk,
                        splits,
                        isUserApp,
                        sandboxInstalled.contains(pkg)));
            }

            Collator collator = Collator.getInstance(Locale.CHINA);
            Collections.sort(loaded, (a, b) -> {
                if (a.isUserApp != b.isUserApp) {
                    return a.isUserApp ? -1 : 1;
                }
                return collator.compare(a.label, b.label);
            });

            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                allApps.clear();
                allApps.addAll(loaded);
                int userCount = 0;
                for (HostAppItem item : allApps) {
                    if (item.isUserApp) userCount++;
                }
                romPermBanner.setVisibility(userCount == 0 ? View.VISIBLE : View.GONE);
                if (userCount == 0 && !allApps.isEmpty() && activeFilter == FILTER_USER) {
                    activeFilter = FILTER_ALL;
                    styleSegmentTabs();
                }
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        if (adapter != null) adapter.finishAnimations();
        String q = searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        filteredApps.clear();
        for (HostAppItem item : allApps) {
            if (activeFilter == FILTER_USER && !item.isUserApp) continue;
            if (activeFilter == FILTER_UNIMPORTED && item.alreadyImported) continue;
            if (!q.isEmpty()) {
                boolean matchLabel = item.label.toLowerCase(Locale.ROOT).contains(q);
                boolean matchPkg = item.packageName.toLowerCase(Locale.ROOT).contains(q);
                if (!matchLabel && !matchPkg) continue;
            }
            filteredApps.add(item);
        }
        emptyView.setText(allApps.isEmpty()
                ? "暂未发现可添加的应用\n可点击右上角「本地 APK」直接导入安装包"
                : "没有匹配的应用");
        adapter.notifyDataSetChanged();
    }

    private void updateConfirmBar() {
        if (importing && adapter != null) adapter.finishAnimations();
        int count = selectedPackages.size();
        boolean active = count > 0 && !importing;
        confirmBtn.setEnabled(active);
        if (active) {
            confirmBtn.setText("添加到桌面 (" + count + ")");
            confirmBtn.setTextColor(Color.WHITE);
            confirmBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(16)));
        } else {
            confirmBtn.setText("选择要添加的应用");
            confirmBtn.setTextColor(UiKit.TEXT_2);
            confirmBtn.setBackground(UiKit.squircle(UiKit.CHIP, dp(16)));
        }
    }

    private void importSelectedApps() {
        if (!VirtualCore.get().isStartup()) {
            Toast.makeText(this, "应用空间尚未就绪，请重新打开空叶定位后重试", Toast.LENGTH_LONG).show();
            return;
        }
        if (importing || selectedPackages.isEmpty()) return;
        final List<HostAppItem> targets = new ArrayList<>();
        for (HostAppItem item : allApps) {
            if (selectedPackages.contains(item.packageName)) {
                targets.add(item);
            }
        }
        if (targets.isEmpty()) return;

        importing = true;
        updateConfirmBar();
        progressOverlay.setVisibility(View.VISIBLE);
        progressText.setText("准备添加 " + targets.size() + " 款应用…");

        worker.execute(() -> {
            VirtualCore.get().waitForEngine();
            int okCount = 0;
            ArrayList<String> importedPkgs = new ArrayList<>();
            List<String> failures = new ArrayList<>();

            for (int i = 0; i < targets.size(); i++) {
                final HostAppItem target = targets.get(i);
                final int step = i + 1;
                mainHandler.post(() -> {
                    if (!isFinishing()) {
                        progressText.setText("正在添加 (" + step + "/" + targets.size() + ")\n" + target.label);
                    }
                });
                try {
                    InstallResult res = installHostItemSafely(target);
                    if (res != null && res.isSuccess) {
                        String installedPkg = !TextUtils.isEmpty(res.packageName) ? res.packageName : target.packageName;
                        VirtualCore.get().installPackageAsUser(0, installedPkg);
                        okCount++;
                        importedPkgs.add(installedPkg);
                        target.alreadyImported = true;
                    } else {
                        failures.add(target.label + "：" + (res != null ? res.error : "解析失败"));
                    }
                } catch (Throwable t) {
                    failures.add(target.label + "：" + t.getClass().getSimpleName());
                }
            }

            final int finalOk = okCount;
            final List<String> finalFailures = failures;
            mainHandler.post(() -> {
                importing = false;
                if (isFinishing() || isDestroyed()) return;
                progressOverlay.setVisibility(View.GONE);
                if (finalOk > 0) {
                    String msg = finalFailures.isEmpty()
                            ? "已添加 " + finalOk + " 款应用"
                            : "已添加 " + finalOk + " 款，" + finalFailures.size() + " 款失败";
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    Intent data = new Intent();
                    data.putStringArrayListExtra("imported_packages", importedPkgs);
                    setResult(RESULT_OK, data);
                    finish();
                } else {
                    updateConfirmBar();
                    String reason = finalFailures.isEmpty() ? "未知原因" : finalFailures.get(0);
                    Toast.makeText(this, "添加失败：" + reason, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    /**
     * Stages Split APKs (base.apk + split_*.apk) into app-owned 0700 cache directory so
     * PackageParser.parseClusterPackage never hits /data/app 0711 listFiles()==null on Android 11-16.
     */
    private InstallResult installHostItemSafely(HostAppItem item) throws IOException {
        int flags = InstallStrategy.UPDATE_IF_EXIST | InstallStrategy.SKIP_DEX_OPT;
        boolean hasSplits = item.splitApkPaths != null && item.splitApkPaths.length > 0;

        if (!hasSplits) {
            File direct = new File(item.baseApkPath);
            if (direct.exists() && direct.canRead()) {
                InstallResult res = VirtualCore.get().installPackage(direct.getAbsolutePath(), flags);
                if (res != null && res.isSuccess) {
                    return res;
                }
            }
        }

        File stageDir = new File(getCacheDir(), "split_stage/" + item.packageName + "_" + System.nanoTime());
        try {
            if (!stageDir.mkdirs() && !stageDir.exists()) {
                return InstallResult.makeFailure("无法创建缓存目录");
            }
            File stagedBase = new File(stageDir, "base.apk");
            streamCopyFile(new File(item.baseApkPath), stagedBase);
            if (hasSplits) {
                for (int i = 0; i < item.splitApkPaths.length; i++) {
                    String sp = item.splitApkPaths[i];
                    if (!TextUtils.isEmpty(sp)) {
                        File splitSrc = new File(sp);
                        if (splitSrc.exists() && splitSrc.canRead()) {
                            streamCopyFile(splitSrc, new File(stageDir, "split_" + i + ".apk"));
                        }
                    }
                }
                return VirtualCore.get().installPackage(stageDir.getAbsolutePath(), flags);
            } else {
                return VirtualCore.get().installPackage(stagedBase.getAbsolutePath(), flags);
            }
        } finally {
            deleteRecursive(stageDir);
        }
    }

    private void importPickedApkUri(final Uri uri) {
        if (uri == null || importing) return;
        importing = true;
        updateConfirmBar();
        progressOverlay.setVisibility(View.VISIBLE);
        progressText.setText("正在导入安装包…");

        worker.execute(() -> {
            VirtualCore.get().waitForEngine();
            File stagedApk = new File(getCacheDir(), "picked_" + System.nanoTime() + ".apk");
            InstallResult res;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(stagedApk)) {
                if (in == null) {
                    res = InstallResult.makeFailure("无法读取所选文件");
                } else {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    out.flush();
                    res = VirtualCore.get().installPackage(
                            stagedApk.getAbsolutePath(),
                            InstallStrategy.UPDATE_IF_EXIST | InstallStrategy.SKIP_DEX_OPT);
                    if (res != null && res.isSuccess && !TextUtils.isEmpty(res.packageName)) {
                        VirtualCore.get().installPackageAsUser(0, res.packageName);
                    }
                }
            } catch (Throwable e) {
                res = InstallResult.makeFailure(e.getMessage());
            } finally {
                stagedApk.delete();
            }

            final InstallResult finalRes = res;
            mainHandler.post(() -> {
                importing = false;
                if (isFinishing() || isDestroyed()) return;
                progressOverlay.setVisibility(View.GONE);
                if (finalRes != null && finalRes.isSuccess) {
                    Toast.makeText(this, "已成功导入应用", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                } else {
                    updateConfirmBar();
                    Toast.makeText(this,
                            "安装包导入失败：" + (finalRes != null ? finalRes.error : "格式不支持"),
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private static void streamCopyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[32768];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        f.delete();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN_APK_FILE && resultCode == RESULT_OK && data != null) {
            importPickedApkUri(data.getData());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_OEM_APP_LIST_PERM) {
            loadInstalledHostApps();
        }
    }

    private void bindAppIcon(final SquircleAppIconView iconView, final String packageName) {
        iconView.setTag(packageName);
        Drawable cached = iconCache.get(packageName);
        if (cached != null) {
            iconView.setAppIcon(cached);
            return;
        }
        iconView.setAppIcon(null);
        worker.execute(() -> {
            Drawable loaded = null;
            try {
                loaded = getPackageManager().getApplicationIcon(packageName);
            } catch (Throwable ignored) {
            }
            if (loaded != null) {
                iconCache.put(packageName, loaded);
                final Drawable result = loaded;
                mainHandler.post(() -> {
                    if (packageName.equals(iconView.getTag())) {
                        iconView.setAppIcon(result);
                    }
                });
            }
        });
    }

    private final class HostAppAdapter extends BaseAdapter {
        private final Set<RowHolder> rows = Collections.newSetFromMap(new WeakHashMap<RowHolder, Boolean>());

        @Override public int getCount() { return filteredApps.size(); }
        @Override public HostAppItem getItem(int position) { return filteredApps.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder holder;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(AppImportActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(12), dp(14), dp(12));

                SquircleAppIconView icon = new SquircleAppIconView(AppImportActivity.this);
                icon.setCornerRadiusDp(12.5f);
                row.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));

                LinearLayout infoCol = new LinearLayout(AppImportActivity.this);
                infoCol.setOrientation(LinearLayout.VERTICAL);
                infoCol.setPadding(dp(13), 0, dp(10), 0);

                LinearLayout titleLine = new LinearLayout(AppImportActivity.this);
                titleLine.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(AppImportActivity.this);
                name.setTextSize(15.5f);
                name.setTypeface(null, Typeface.BOLD);
                name.setTextColor(UiKit.INK);
                name.setMaxLines(1);
                name.setEllipsize(TextUtils.TruncateAt.END);
                titleLine.addView(name, new LinearLayout.LayoutParams(-2, -2));

                TextView badge = new TextView(AppImportActivity.this);
                badge.setTextSize(10.5f);
                badge.setTypeface(null, Typeface.BOLD);
                badge.setPadding(dp(7), dp(2), dp(7), dp(2));
                LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
                badgeLp.leftMargin = dp(8);
                titleLine.addView(badge, badgeLp);
                infoCol.addView(titleLine);

                TextView detail = new TextView(AppImportActivity.this);
                detail.setTextSize(12);
                detail.setTextColor(UiKit.TEXT_2);
                detail.setMaxLines(1);
                detail.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(-1, -2);
                detailLp.topMargin = dp(2);
                infoCol.addView(detail, detailLp);

                row.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));

                FrameLayout checkWrap = new FrameLayout(AppImportActivity.this);
                KIconView checkIcon = new KIconView(AppImportActivity.this, KIconView.Type.CHECK, Color.WHITE);
                checkWrap.addView(checkIcon, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
                row.addView(checkWrap, new LinearLayout.LayoutParams(dp(24), dp(24)));

                holder = new RowHolder(row, icon, name, badge, detail, checkWrap, checkIcon);
                rows.add(holder);
                row.setTag(holder);
                convertView = row;
            } else {
                holder = (RowHolder) convertView.getTag();
            }

            HostAppItem item = getItem(position);
            boolean isSelected = selectedPackages.contains(item.packageName);
            boolean sameBinding = item.packageName.equals(holder.boundPackage);
            if (!sameBinding) {
                holder.selection.reset();
                bindAppIcon(holder.icon, item.packageName);
            }
            holder.boundPackage = item.packageName;
            holder.boundPosition = position;
            holder.name.setText(item.label);
            String detail = item.versionName.isEmpty() ? (item.isUserApp ? "手机应用" : "系统应用")
                    : "版本 " + item.versionName;
            holder.detail.setText((isSelected ? "已选中" : "点击选择") + " · " + detail);

            if (item.alreadyImported) {
                holder.badge.setVisibility(View.VISIBLE);
                holder.badge.setText("已添加");
                holder.badge.setTextColor(UiKit.ROSE_DARK);
                holder.badge.setBackground(UiKit.squircle(UiKit.CHIP, dp(7)));
            } else {
                holder.badge.setVisibility(View.GONE);
            }

            holder.root.setContentDescription(item.label + "，" + holder.detail.getText()
                    + (item.alreadyImported ? "，已添加" : ""));
            holder.selection.setSelected(isSelected, sameBinding);
            return convertView;
        }

        void onRowRecycled(View view) {
            if (!(view.getTag() instanceof RowHolder)) return;
            RowHolder holder = (RowHolder) view.getTag();
            // ListView also scraps visible rows during notifyDataSetChanged. Preserve that row's
            // current colors for the same package; a different binding resets in getView instead.
            boolean visibleRebind = listView.getWindowVisibility() == View.VISIBLE
                    && holder.boundPosition >= listView.getFirstVisiblePosition()
                    && holder.boundPosition <= listView.getLastVisiblePosition()
                    && holder.boundPosition >= 0 && holder.boundPosition < filteredApps.size()
                    && filteredApps.get(holder.boundPosition).packageName.equals(holder.boundPackage);
            if (!visibleRebind) holder.selection.finish();
        }

        void finishHiddenRows() {
            for (RowHolder holder : rows) {
                if (listView.getWindowVisibility() != View.VISIBLE || !holder.root.isShown()
                        || listView.indexOfChild(holder.root) < 0) holder.selection.finish();
            }
        }

        void finishAnimations() {
            for (RowHolder holder : rows) holder.selection.finish();
        }
    }

    private static final class RowHolder {
        final LinearLayout root;
        final SquircleAppIconView icon;
        final TextView name;
        final TextView badge;
        final TextView detail;
        final FrameLayout checkWrap;
        final KIconView checkIcon;
        final SelectionCard selection;
        final GradientDrawable checkSurface = new GradientDrawable();
        String boundPackage;
        int boundPosition = -1;

        RowHolder(LinearLayout root, SquircleAppIconView icon, TextView name,
                  TextView badge, TextView detail, FrameLayout checkWrap, KIconView checkIcon) {
            this.root = root;
            this.icon = icon;
            this.name = name;
            this.badge = badge;
            this.detail = detail;
            this.checkWrap = checkWrap;
            this.checkIcon = checkIcon;
            checkSurface.setShape(GradientDrawable.OVAL);
            checkWrap.setBackground(checkSurface);
            checkWrap.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            checkIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            selection = new SelectionCard(root, name, UiKit.dp(root.getContext(), 18), progress -> {
                checkSurface.setColor(SelectionCard.blendColor(UiKit.CHIP, UiKit.ROSE, progress));
                checkIcon.setScaleX(progress);
                checkIcon.setScaleY(progress);
                icon.setScaleX(1f + 0.035f * progress);
                icon.setScaleY(1f + 0.035f * progress);
                detail.setTextColor(SelectionCard.blendColor(UiKit.TEXT_2, UiKit.ROSE_DARK, progress));
            });
        }
    }

    @Override
    protected void onStop() {
        if (adapter != null) adapter.finishAnimations();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (adapter != null) adapter.finishAnimations();
        if (listView != null) {
            listView.setRecyclerListener(null);
            listView.setOnScrollListener(null);
            listView.setOnItemClickListener(null);
            listView.setAdapter(null);
        }
        worker.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
