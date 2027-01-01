package io.virtualapp;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.stub.DaemonService;
import com.lody.virtual.os.VUserInfo;
import com.lody.virtual.os.VUserManager;
import com.lody.virtual.remote.InstalledAppInfo;

import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.virtualapp.clicker.ClickerController;
import io.virtualapp.home.BuiltInIconSheet;
import io.virtualapp.home.AppIcons;
import io.virtualapp.home.AppNames;
import io.virtualapp.home.CloneNameStore;
import io.virtualapp.home.CloneShortcutIcon;
import io.virtualapp.home.DesktopShortcuts;
import io.virtualapp.home.LoadingActivity;
import io.virtualapp.location.AppLocationStore;
import io.virtualapp.location.ClassroomLocationCheck;
import io.virtualapp.location.XiqueLocationDiagnostics;
import io.virtualapp.location.GeoPoint;
import io.virtualapp.location.LocationPickerActivity;
import io.virtualapp.settings.KongyeSettingsActivity;
import io.virtualapp.ui.BrandSplashView;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.KSheet;
import io.virtualapp.ui.KongyeWordmarkView;
import io.virtualapp.ui.SquircleAppIconView;
import io.virtualapp.ui.SelectionCard;
import io.virtualapp.ui.UiKit;
import io.virtualapp.ui.StartupPolicy;
import io.virtualapp.ui.LaunchWindow;
import io.virtualapp.ui.ThemeTransition;
import io.virtualapp.ui.UiTransitions;
import io.virtualapp.ui.UnreadBadgeHelper;
import io.virtualapp.ui.UsageGuideSheet;
import io.virtualapp.ui.WildBannerView;
import io.virtualapp.update.AppUpdateManager;
import io.virtualapp.update.UpdateDialogHelper;
import io.virtualapp.widgets.KongyeLogoView;

/**
 * KongyeLocation (空叶定位) Wild Journey Atmospheric Twilight Home (v0.6.0):
 * - Full-bleed sunset mountain & pine forest hero header melting into deep twilight-slate workspace
 * - Matte twilight app cards with squircle icons, warm terracotta-rose location pills, and unread badges
 * - Zero permanent daemon notifications: alerts & dual red dots appear ONLY on real guest messages
 */
public class SandboxActivity extends Activity {

    private static final String PROBE_PKG = "com.kongye.sandboxprobe";

    private static final int REQ_IMPORT_APPS = 101;
    private static final int REQ_PICK_LOCATION = 102;
    private static final int REQ_LOCATION_PERM = 103;
    private static final int REQ_NOTIFY_PERM = 104;
    private static final int REQ_SETTINGS = 105;
    private static final int REQ_NEARBY_WIFI_PERM = 106;
    private static final int REQ_MEDIA_PERM = 107;
    private static final int REQ_CUSTOM_ICON = 108;
    private static final String KEY_MEDIA_PERMISSION_PROMPTED = "media_permission_prompted_v1";
    private static final String KEY_INITIAL_NOTIFY_PENDING = "initial_notification_pending_v1";
    private boolean mediaPermissionInFlight;

    private static volatile List<DesktopEntry> sLastLoadedEntries = Collections.emptyList();
    private static volatile boolean sHasLoadedOnce = false;

    private static final class DesktopEntry {
        final String packageName;
        final int userId;
        final String label;
        final String originalLabel;
        final String spaceBadge;
        final Drawable icon;
        final AppLocationStore.LocationConfig locConfig;
        final int unreadCount;

        DesktopEntry(String packageName, int userId, String label, String originalLabel, String spaceBadge,
                     Drawable icon, AppLocationStore.LocationConfig locConfig, int unreadCount) {
            this.packageName = packageName;
            this.userId = userId;
            this.label = label;
            this.originalLabel = originalLabel;
            this.spaceBadge = spaceBadge;
            this.icon = icon;
            this.locConfig = locConfig;
            this.unreadCount = unreadCount;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService desktopExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicInteger refreshSeq =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private final List<DesktopEntry> desktopEntries = new ArrayList<>();
    private Map<String, Integer> unreadCounts = new HashMap<>();

    private FrameLayout rootScreen;
    private ScrollView homeScroll;
    private final ThemeTransition themeTransition = new ThemeTransition(this);
    private TextView brandSubtitleView;
    private KIconView favHeaderIcon;
    private TextView favHeaderText;
    private View settingsUpdateDot;
    private LinearLayout permissionBanner;
    private LinearLayout desktopContainer;
    private LinearLayout emptyStateView;
    private boolean desktopContentReady;
    private BrandSplashView activeSplashView;
    private DesktopEntry pendingLaunchEntry;
    private KSheet appActionSheet;
    private KSheet renameAppSheet;
    private KSheet customIconSheet;
    private final List<SelectionCard> appearancePreviews = new ArrayList<>();
    private String pendingIconPackage;
    private int pendingIconUser = -1;
    private String pendingIconOriginalLabel;
    private KSheet shortcutSheet;
    private DesktopEntry shortcutSheetEntry;
    private DesktopEntry unconfirmedShortcutEntry;
    private boolean shortcutWarningShown;
    private DesktopEntry shortcutSettingsEntry;
    private final Runnable shortcutConfirmationCheck = this::checkShortcutConfirmation;
    private volatile boolean homeResumed;
    private boolean shortcutRequestPending;
    private final MeetingPermissions meetingPermissions = new MeetingPermissions(this);
    private ClassroomLocationCheck classroomCheck;
    private boolean badgeReceiverRegistered;
    private boolean createdDarkState;
    private boolean skipFirstOnResumeRefresh = true; // onCreate already posts the initial refresh.
    private boolean initialBackgroundTasksQueued;
    private boolean homeReady;
    private AppUpdateManager.CheckHandle homeUpdateCheck;
    private AppUpdateManager.ReleaseInfo pendingUpdate;
    private boolean pendingAnnouncement;
    private boolean badgeRefreshPending;
    private final Runnable badgeRefresh = this::refreshDesktop;

    private final BroadcastReceiver badgeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (DesktopShortcuts.CONFIRMATION_ACTION.equals(intent.getAction())) {
                if (unconfirmedShortcutEntry != null && DesktopShortcuts.wasPinConfirmed(context,
                        unconfirmedShortcutEntry.packageName, unconfirmedShortcutEntry.userId)) {
                    checkShortcutConfirmation();
                }
                return;
            }
            if (!badgeRefreshPending) {
                badgeRefreshPending = mainHandler.postDelayed(badgeRefresh, 160);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LaunchWindow.prepareHome(this);
        super.onCreate(savedInstanceState);
        mediaPermissionInFlight = savedInstanceState != null && savedInstanceState.getBoolean("media_permission_in_flight", false);
        if (savedInstanceState != null) {
            pendingIconPackage = savedInstanceState.getString("pending_icon_package");
            pendingIconUser = savedInstanceState.getInt("pending_icon_user", -1);
            pendingIconOriginalLabel = savedInstanceState.getString("pending_icon_label");
        }
        handleExternalCoordinateIntent();
        registerBadgeUpdates();
        buildHome(savedInstanceState, false);
    }

    private void buildHome(Bundle savedInstanceState, boolean themeChange) {
        UiKit.syncTheme(this);
        createdDarkState = UiKit.isDark();
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(UiKit.BG));
        UiKit.applySystemBars(this, true);

        rootScreen = new FrameLayout(this);
        rootScreen.setBackgroundColor(UiKit.BG);

        final FrameLayout contentFrame = new FrameLayout(this);
        rootScreen.addView(contentFrame, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        homeScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        contentFrame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(mainCol, new ViewGroup.LayoutParams(-1, -2));

        // 1. Anywhere Door Hero Header (Adapts seamlessly between Twilight Dark & Pure White Light)
        final FrameLayout heroFrame = new FrameLayout(this);
        mainCol.addView(heroFrame, new LinearLayout.LayoutParams(-1, dp(256)));

        final WildBannerView scenicBg = new WildBannerView(this, WildBannerView.SCENE_HOME_HERO);
        heroFrame.addView(scenicBg, new FrameLayout.LayoutParams(-1, -1));

        final LinearLayout heroOverlay = new LinearLayout(this);
        heroOverlay.setOrientation(LinearLayout.VERTICAL);
        heroOverlay.setPadding(dp(22), dp(36), dp(20), dp(14));
        heroFrame.addView(heroOverlay, new FrameLayout.LayoutParams(-1, -1));

        int heroPillBg = createdDarkState ? 0x5212131B : 0xEBFFFFFF;
        int heroPillBorder = createdDarkState ? 0x28FFF2E4 : 0xFFE5E8F0;
        int heroPillInk = createdDarkState ? 0xFFFAF4EC : UiKit.INK;

        // Top Action Row (Favorites + Day/Night Quick Toggle + Settings)
        LinearLayout topActionRow = new LinearLayout(this);
        topActionRow.setOrientation(LinearLayout.HORIZONTAL);
        topActionRow.setGravity(Gravity.CENTER_VERTICAL);
        heroOverlay.addView(topActionRow, new LinearLayout.LayoutParams(-1, -2));

        View topSpacer = new View(this);
        topActionRow.addView(topSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout favChip = new LinearLayout(this);
        favChip.setOrientation(LinearLayout.HORIZONTAL);
        favChip.setGravity(Gravity.CENTER_VERTICAL);
        favChip.setPadding(dp(12), 0, dp(12), 0);
        favChip.setBackground(UiKit.squircleBorder(heroPillBg, heroPillBorder, 1f, dp(14)));

        favHeaderIcon = new KIconView(this, KIconView.Type.HEART_FILLED, UiKit.ROSE_DARK);
        LinearLayout.LayoutParams fhIcoLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        fhIcoLp.rightMargin = dp(5);
        favChip.addView(favHeaderIcon, fhIcoLp);

        favHeaderText = new TextView(this);
        favHeaderText.setText("收藏");
        favHeaderText.setTextSize(12.5f);
        favHeaderText.setTypeface(null, Typeface.BOLD);
        favHeaderText.setTextColor(heroPillInk);
        favChip.addView(favHeaderText);

        UiKit.bindPressScale(favChip, 0.94f, this::showDesktopFavoritesSheet, null);
        topActionRow.addView(favChip, new LinearLayout.LayoutParams(-2, dp(34)));

        FrameLayout themeBtn = new FrameLayout(this);
        themeBtn.setContentDescription(createdDarkState ? "切换为亮色模式" : "切换为暗色模式");
        themeBtn.setBackground(UiKit.squircleBorder(heroPillBg, heroPillBorder, 1f, dp(14)));
        KIconView themeIcon = new KIconView(
                this,
                createdDarkState ? KIconView.Type.MOON : KIconView.Type.SUN,
                createdDarkState ? 0xFFFFDF9E : 0xFFE68A2E);
        themeBtn.addView(themeIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(themeBtn, 0.92f, () -> toggleDayNightOnHome(themeBtn), null);
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(dp(35), dp(34));
        thLp.leftMargin = dp(8);
        topActionRow.addView(themeBtn, thLp);

        FrameLayout settingsBtn = new FrameLayout(this);
        settingsBtn.setContentDescription("设置");
        settingsBtn.setClipChildren(false);
        settingsBtn.setBackground(UiKit.squircleBorder(heroPillBg, heroPillBorder, 1f, dp(14)));
        KIconView settingsIcon = new KIconView(this, KIconView.Type.SETTINGS, heroPillInk);
        settingsIcon.setStrokeWidthDp(2.05f);
        settingsBtn.addView(settingsIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        settingsUpdateDot = new View(this);
        settingsUpdateDot.setBackground(UiKit.squircle(UiKit.ROSE, dp(4)));
        settingsUpdateDot.setVisibility(AppUpdateManager.hasAvailableUpdate(this) ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP | Gravity.END);
        dotLp.topMargin = dp(5);
        dotLp.rightMargin = dp(5);
        settingsBtn.addView(settingsUpdateDot, dotLp);
        UiKit.bindPressScale(settingsBtn, 0.92f, this::openSettingsPage, null);
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(dp(35), dp(34));
        setLp.leftMargin = dp(8);
        topActionRow.addView(settingsBtn, setLp);

        View heroMidSpacer = new View(this);
        heroOverlay.addView(heroMidSpacer, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Lower-Left Header: "空叶定位" Wordmark ABOVE "共 X 个应用 · Y 个已修改定位" Subtitle!
        KongyeWordmarkView wordmarkView = new KongyeWordmarkView(this);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-2, dp(31));
        heroOverlay.addView(wordmarkView, titleLp);

        brandSubtitleView = new TextView(this);
        brandSubtitleView.setText("正在加载应用空间…");
        brandSubtitleView.setTextSize(12f);
        brandSubtitleView.setLetterSpacing(0.04f);
        brandSubtitleView.setTextColor(createdDarkState ? 0xFFE6C9B4 : UiKit.TEXT_2);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-2, -2);
        subLp.topMargin = dp(6);
        heroOverlay.addView(brandSubtitleView, subLp);

        // 2. Deep Twilight-Slate Workspace Body
        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(6), dp(20), dp(104));
        mainCol.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Subtle Location Permission Pill (hidden once granted)
        permissionBanner = new LinearLayout(this);
        permissionBanner.setOrientation(LinearLayout.HORIZONTAL);
        permissionBanner.setGravity(Gravity.CENTER_VERTICAL);
        permissionBanner.setPadding(dp(14), dp(10), dp(12), dp(10));
        permissionBanner.setBackground(UiKit.squircleBorder(UiKit.ROSE_SOFT, 0x38F4A386, 1f, dp(15)));
        permissionBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-1, -2);
        pbLp.bottomMargin = dp(14);
        body.addView(permissionBanner, pbLp);

        KIconView permPin = new KIconView(this, KIconView.Type.PIN_FILLED, UiKit.ROSE_DARK);
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        ppLp.rightMargin = dp(8);
        permissionBanner.addView(permPin, ppLp);

        TextView permMsg = new TextView(this);
        permMsg.setText("开启定位权限以启用虚拟位置");
        permMsg.setTextSize(12.5f);
        permMsg.setTypeface(null, Typeface.BOLD);
        permMsg.setTextColor(UiKit.ROSE_DARK);
        permissionBanner.addView(permMsg, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView grantBtn = new TextView(this);
        grantBtn.setText("开启");
        grantBtn.setTextSize(12);
        grantBtn.setTypeface(null, Typeface.BOLD);
        grantBtn.setTextColor(0xFFFAF4EC);
        grantBtn.setPadding(dp(12), dp(5), dp(12), dp(5));
        grantBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(10)));
        UiKit.bindPressScale(grantBtn, 0.95f, () -> requestLocationPermissions(null), null);
        permissionBanner.addView(grantBtn);

        // Minimalist Empty State (keep GONE until first load finishes so it never flashes "未添加应用")
        emptyStateView = buildEmptyStateView();
        emptyStateView.setVisibility(View.GONE);
        body.addView(emptyStateView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // An empty first snapshot is a loading state, not an immediate empty result.
        desktopContentReady = false;
        // 2-Column App Grid
        desktopContainer = new LinearLayout(this);
        desktopContainer.setId(R.id.sandbox_desktop_grid);
        desktopContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(desktopContainer, new LinearLayout.LayoutParams(-1, -2));

        // On theme recreate / warm reopen, pre-populate cached cards immediately so home never flickers empty
        if (sHasLoadedOnce && !sLastLoadedEntries.isEmpty()) {
            AppLocationStore.LocationConfig cachedGlobal = AppLocationStore.getGlobalConfig(this);
            desktopEntries.clear();
            desktopEntries.addAll(sLastLoadedEntries);
            int virtualActive = 0;
            for (DesktopEntry e : desktopEntries) {
                if (e.locConfig.isVirtualActive(cachedGlobal)) virtualActive++;
            }
            brandSubtitleView.setText(virtualActive > 0
                    ? ("共 " + desktopEntries.size() + " 个应用 · " + virtualActive + " 个已修改定位")
                    : ("共 " + desktopEntries.size() + " 个应用 · 全部使用真实位置"));
            renderDesktopGrid(cachedGlobal);
            desktopContentReady = true;
        }

        // 3. Floating Sunset Terracotta Action Capsule ("＋ 添加应用")
        final LinearLayout addFab = new LinearLayout(this);
        addFab.setId(R.id.sandbox_import);
        addFab.setOrientation(LinearLayout.HORIZONTAL);
        addFab.setGravity(Gravity.CENTER);
        addFab.setPadding(dp(26), 0, dp(28), 0);
        addFab.setBackground(UiKit.squircle(UiKit.ROSE, dp(25)));
        UiKit.applySoftShadow(addFab, dp(25), dp(10));

        KIconView plusIcon = new KIconView(this, KIconView.Type.PLUS, 0xFFFAF4EC);
        plusIcon.setStrokeWidthDp(2.3f);
        LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(dp(17), dp(17));
        plusLp.rightMargin = dp(7);
        addFab.addView(plusIcon, plusLp);

        TextView addFabLabel = new TextView(this);
        addFabLabel.setText("添加应用");
        addFabLabel.setTextSize(15);
        addFabLabel.setTypeface(null, Typeface.BOLD);
        addFabLabel.setTextColor(0xFFFAF4EC);
        addFab.addView(addFabLabel);

        UiKit.bindPressScale(addFab, 0.95f, this::openAppImporter, null);
        final FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                -2, dp(50), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fabLp.bottomMargin = dp(22);
        contentFrame.addView(addFab, fabLp);

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            rootScreen.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                ViewGroup.LayoutParams hLp = heroFrame.getLayoutParams();
                hLp.height = bars.top + dp(236);
                heroFrame.setLayoutParams(hLp);
                scenicBg.setTopSafeInsetPx(bars.top + dp(50));
                heroOverlay.setPadding(dp(22), bars.top + dp(10), dp(20), dp(14));
                fabLp.bottomMargin = bars.bottom + dp(18);
                addFab.setLayoutParams(fabLp);
                body.setPadding(dp(20), dp(6), dp(20), bars.bottom + dp(96));
                return insets;
            });
        } else {
            int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
            int sbH = resId > 0 ? getResources().getDimensionPixelSize(resId) : dp(24);
            heroFrame.getLayoutParams().height = sbH + dp(236);
            scenicBg.setTopSafeInsetPx(sbH + dp(50));
            heroOverlay.setPadding(dp(22), sbH + dp(10), dp(20), dp(14));
        }

        // 4. Full-Bleed Opening Splash Animation + First-Install Home Usage Guide Reminder
        boolean forceSplash = getIntent() != null && getIntent().getBooleanExtra("play_splash", false);
        boolean skipSplash = getIntent() != null && getIntent().getBooleanExtra("skip_splash", false);
        if (skipSplash && getIntent() != null) {
            getIntent().removeExtra("skip_splash");
        }
        if (getIntent() != null) getIntent().removeExtra("play_splash");
        boolean playingSplash = !themeChange && StartupPolicy.shouldPlaySplash(UiKit.isSplashEnabled(this),
                savedInstanceState != null, skipSplash, forceSplash);
        if (playingSplash) {
            // Keep one still frame under the splash so its cross-fade has no blank backdrop.
            scenicBg.setAnimationPaused(true);
            playOpeningSplash(() -> {
                scenicBg.setAnimationPaused(false);
                afterHomeReady();
            });
        }

        setContentView(rootScreen);
        updatePermissionBanner();

        // Kick off heavy VirtualCore/IPC desktop loading strictly AFTER Frame #1 is drawn so
        // BrandSplashView starts animating immediately upon launch with zero cold-start freeze!
        rootScreen.post(this::refreshDesktop);
        if (!playingSplash && !themeChange) {
            rootScreen.post(this::afterHomeReady);
        }
    }

    private void toggleDayNightOnHome(View origin) {
        if (themeTransition.isRunning()) return;
        int scrollY = homeScroll == null ? 0 : homeScroll.getScrollY();
        themeTransition.change(origin, () -> {
            UiKit.toggleDayNightQuick(this);
            buildHome(new Bundle(), true);
            homeScroll.post(() -> homeScroll.scrollTo(0, scrollY));
        });
    }

    private void afterHomeReady() {
        if (isFinishing() || isDestroyed()) return;
        homeReady = true;
        pendingAnnouncement = AppUpdateManager.shouldShowCurrentAnnouncement(this);
        SharedPreferences uiPrefs = getSharedPreferences(UiKit.UI_PREFS, MODE_PRIVATE);
        if (!uiPrefs.getBoolean(UiKit.KEY_FIRST_GUIDE_SHOWN, false)) {
            // Only a new installation schedules the prompt. Upgrades must respect earlier
            // decisions, including denials made before the prompt state was persisted.
            boolean needsNotificationPrompt = Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED;
            uiPrefs.edit().putBoolean(UiKit.KEY_FIRST_GUIDE_SHOWN, true)
                    .putBoolean(KEY_INITIAL_NOTIFY_PENDING, needsNotificationPrompt).apply();
            UsageGuideSheet.show(this, true, this::maybeRequestInitialPermissions);
        } else {
            maybeRequestInitialPermissions();
            checkAppUpdateSilently();
        }
    }

    private void checkAppUpdateSilently() {
        if (homeUpdateCheck != null) homeUpdateCheck.cancel();
        homeUpdateCheck = AppUpdateManager.checkSilentlyIfDue(this, false, (latest, err) -> {
            if (isFinishing() || isDestroyed()) return;
            boolean hasNew = latest != null && latest.isNewerThanCurrent();
            if (settingsUpdateDot != null) {
                settingsUpdateDot.setVisibility(hasNew ? View.VISIBLE : View.GONE);
            }
            pendingUpdate = hasNew ? latest : null;
            presentHomeUpdateNotice();
        });
    }

    private void presentHomeUpdateNotice() {
        if (!homeReady || !homeResumed || !hasWindowFocus() || activeSplashView != null
                || mediaPermissionInFlight || isFinishing() || isDestroyed()) return;
        if (pendingUpdate != null && AppUpdateManager.shouldAutoPrompt(this, pendingUpdate)) {
            AppUpdateManager.ReleaseInfo release = pendingUpdate;
            pendingUpdate = null;
            UpdateDialogHelper.showCheckUpdateDialog(this, release);
        } else if (pendingAnnouncement) {
            pendingAnnouncement = false;
            UpdateDialogHelper.showCurrentAnnouncement(this);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) mainHandler.post(this::presentHomeUpdateNotice);
    }

    private void playOpeningSplash(final Runnable afterSplash) {
        if (rootScreen == null) return;
        if (activeSplashView != null) {
            rootScreen.removeView(activeSplashView);
            activeSplashView = null;
        }
        final BrandSplashView[] holder = new BrandSplashView[1];
        BrandSplashView splash = new BrandSplashView(this, BuildConfig.VERSION_NAME, () -> {
            if (rootScreen != null && holder[0] != null) {
                rootScreen.removeView(holder[0]);
            }
            if (activeSplashView == holder[0]) {
                activeSplashView = null;
            }
            if (afterSplash != null) {
                afterSplash.run();
            }
        });
        holder[0] = splash;
        activeSplashView = splash;
        rootScreen.addView(splash, new FrameLayout.LayoutParams(-1, -1));
    }

    private void registerBadgeUpdates() {
        if (badgeReceiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter(UnreadBadgeHelper.ACTION_BADGE_CHANGED);
            filter.addAction(DesktopShortcuts.CONFIRMATION_ACTION);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(badgeReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(badgeReceiver, filter);
            }
            badgeReceiverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private void maybeRequestInitialPermissions() {
        if (isFinishing() || isDestroyed() || mediaPermissionInFlight) return;
        SharedPreferences prefs = getSharedPreferences(UiKit.UI_PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_MEDIA_PERMISSION_PROMPTED, false)) {
            maybeRequestNotificationPermissionNow();
            return;
        }
        if (io.virtualapp.ui.MediaPermissions.hasAnyAccess(this)) {
            prefs.edit().putBoolean(KEY_MEDIA_PERMISSION_PROMPTED, true).apply();
            maybeRequestNotificationPermissionNow();
            return;
        }
        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            // Recheck because grants can change while returning from another system dialog.
            if (!getSharedPreferences(UiKit.UI_PREFS, MODE_PRIVATE).getBoolean(KEY_MEDIA_PERMISSION_PROMPTED, false)) {
                getSharedPreferences(UiKit.UI_PREFS, MODE_PRIVATE).edit().putBoolean(KEY_MEDIA_PERMISSION_PROMPTED, true).apply();
                if (!io.virtualapp.ui.MediaPermissions.hasAnyAccess(this)) {
                    mediaPermissionInFlight = true;
                    io.virtualapp.ui.MediaPermissions.request(this, REQ_MEDIA_PERM);
                    return;
                }
            }
            maybeRequestNotificationPermissionNow();
        }, 350);
    }

    private void maybeRequestNotificationPermissionNow() {
        if (Build.VERSION.SDK_INT < 33) return;
        SharedPreferences prefs = getSharedPreferences(UiKit.UI_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_INITIAL_NOTIFY_PENDING, false)) return;
        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || !prefs.getBoolean(KEY_INITIAL_NOTIFY_PENDING, false)) return;
            // A later revocation must not re-arm the first-run request.
            prefs.edit().remove(KEY_INITIAL_NOTIFY_PENDING).apply();
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY_PERM);
            }
        }, 350);
    }

    @Override
    protected void onResume() {
        super.onResume();
        homeResumed = true;
        try { ClickerController.onHostUiResumed(this); }
        catch (RuntimeException error) { android.util.Log.w("KongyeClicker", "Unable to pause host tools", error); }
        UiKit.syncTheme(this);
        if (UiKit.isDark() != createdDarkState) {
            // Returning from settings already carries the chosen theme; no Activity handoff is needed.
            buildHome(new Bundle(), true);
        }
        updatePermissionBanner();
        meetingPermissions.refresh();
        if (shortcutSettingsEntry != null) {
            DesktopEntry entry = shortcutSettingsEntry;
            shortcutSettingsEntry = null;
            createDesktopShortcut(entry);
        } else if (unconfirmedShortcutEntry != null && !shortcutWarningShown) {
            mainHandler.removeCallbacks(shortcutConfirmationCheck);
            mainHandler.postDelayed(shortcutConfirmationCheck, 600);
        }
        if (settingsUpdateDot != null) {
            settingsUpdateDot.setVisibility(AppUpdateManager.hasAvailableUpdate(this) ? View.VISIBLE : View.GONE);
        }
        if (skipFirstOnResumeRefresh) {
            skipFirstOnResumeRefresh = false;
            return;
        }
        refreshDesktop();
    }

    @Override
    protected void onPause() {
        themeTransition.finish();
        if (rootScreen != null) UiTransitions.end(rootScreen);
        homeResumed = false;
        mainHandler.removeCallbacks(shortcutConfirmationCheck);
        super.onPause();
    }

    private void handleExternalCoordinateIntent() {
        Intent in = getIntent();
        if (in != null && in.hasExtra("latitude") && in.hasExtra("longitude")) {
            try {
                GeoPoint pt = GeoPoint.parse(
                        in.getStringExtra("latitude"),
                        in.getStringExtra("longitude"));
                String targetPkg = in.getStringExtra("pkg");
                if (!TextUtils.isEmpty(targetPkg)) {
                    AppLocationStore.setAppCustomLocation(this, targetPkg, 0, pt, "指定坐标", pt.formatExact());
                } else {
                    AppLocationStore.setGlobalLocation(this, pt, "指定坐标", pt.formatExact());
                }
            } catch (RuntimeException ignored) {
            }
        }
    }

    private LinearLayout buildEmptyStateView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(28), dp(42), dp(28), dp(42));

        KongyeLogoView logo = new KongyeLogoView(this);
        box.addView(logo, new LinearLayout.LayoutParams(dp(76), dp(76)));

        TextView title = new TextView(this);
        title.setText("还没有添加应用");
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(UiKit.INK);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, -2);
        tLp.topMargin = dp(16);
        box.addView(title, tLp);

        TextView desc = new TextView(this);
        desc.setText("点击下方「添加应用」，即可为每个应用单独设置虚拟定位");
        desc.setTextSize(13);
        desc.setTextColor(UiKit.TEXT_2);
        desc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, -2);
        dLp.topMargin = dp(6);
        box.addView(desc, dLp);

        return box;
    }

    private void updatePermissionBanner() {
        boolean granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        int visibility = granted ? View.GONE : View.VISIBLE;
        if (permissionBanner.getVisibility() != visibility && permissionBanner.getParent() instanceof ViewGroup) {
            UiTransitions.begin((ViewGroup) permissionBanner.getParent());
            permissionBanner.setVisibility(visibility);
        }
    }

    private void refreshDesktop() {
        if (isFinishing() || isDestroyed()) return;
        if (badgeRefreshPending) {
            mainHandler.removeCallbacks(badgeRefresh);
            badgeRefreshPending = false;
        }
        int favCount = AppLocationStore.getFavorites(this).size();
        favHeaderIcon.setIcon(
                favCount > 0 ? KIconView.Type.HEART_FILLED : KIconView.Type.HEART,
                UiKit.ROSE_DARK);
        favHeaderText.setText(favCount > 0 ? ("收藏 " + favCount) : "收藏");

        if (!VirtualCore.get().isStartup()) {
            beginDesktopResultTransition(true);
            brandSubtitleView.setText("引擎未就绪");
            emptyStateView.setVisibility(View.VISIBLE);
            desktopContainer.removeAllViews();
            if (activeSplashView != null) {
                activeSplashView.markContentReady();
            }
            return;
        }

        final int seq = refreshSeq.incrementAndGet();
        final boolean showProbe = getIntent() != null && getIntent().getBooleanExtra("show_probe", false);
        final boolean runInitialHousekeeping = !initialBackgroundTasksQueued;
        initialBackgroundTasksQueued = true;
        final Context appCtx = getApplicationContext();

        desktopExecutor.execute(() -> {
            if (runInitialHousekeeping) {
                try {
                    DaemonService.purgeLegacyDaemonNotification(appCtx);
                    UnreadBadgeHelper.clearNotificationsForApp(appCtx, PROBE_PKG, 0);
                } catch (Throwable ignored) {
                }
            }

            // A queued refresh can become obsolete while the executor is loading another snapshot.
            if (seq != refreshSeq.get()) return;
            final Map<String, Integer> counts = UnreadBadgeHelper.queryActiveCounts(appCtx);
            final CloneNameStore.Snapshot names = AppNames.appearance(appCtx);
            UnreadBadgeHelper.syncLauncherBadge(appCtx, counts);

            final AppLocationStore.LocationConfig globalCfg = AppLocationStore.getGlobalConfig(appCtx);
            final List<DesktopEntry> loaded = new ArrayList<>();
            PackageManager pm = appCtx.getPackageManager();
            List<InstalledAppInfo> installedList;
            try {
                installedList = VirtualCore.get().getInstalledApps(0);
            } catch (Throwable e) {
                installedList = Collections.emptyList();
            }

            if (installedList != null) {
                for (InstalledAppInfo info : installedList) {
                    if (info == null || TextUtils.isEmpty(info.packageName)) continue;
                    if (PROBE_PKG.equals(info.packageName) && !showProbe) continue;

                    int[] users = info.getInstalledUsers();
                    if (users == null || users.length == 0) continue;

                    for (int uid : users) {
                        ApplicationInfo ai = null;
                        try {
                            ai = pm.getApplicationInfo(info.packageName, 0);
                        } catch (Throwable ignored) {
                        }
                        if (ai == null) {
                            try {
                                ai = info.getApplicationInfo(uid);
                            } catch (Throwable ignored) {
                            }
                        }
                        String baseLabel = info.packageName;
                        Drawable icon = null;
                        if (ai != null) {
                            try {
                                CharSequence cs = ai.loadLabel(pm);
                                if (cs != null && cs.length() > 0) baseLabel = cs.toString().trim();
                                icon = ai.loadIcon(pm);
                            } catch (Throwable ignored) {
                            }
                        }
                        if (PROBE_PKG.equals(info.packageName)) {
                            baseLabel = "定位探针";
                        }
                        String spaceBadge = names.showsNumber(info.packageName, uid) ? "分身" + uid : "";
                        icon = AppIcons.load(appCtx, info.packageName, uid, icon);
                        AppLocationStore.LocationConfig appLoc =
                                AppLocationStore.getAppConfig(appCtx, info.packageName, uid);
                        AppLocationStore.syncToEngine(appCtx, info.packageName, uid);

                        Integer unreadObj = counts.get(UnreadBadgeHelper.appKey(info.packageName, uid));
                        int unread = unreadObj != null ? unreadObj : 0;

                        String label = CloneNameStore.label(names.names, info.packageName, uid, baseLabel);
                        loaded.add(new DesktopEntry(
                                info.packageName, uid, label, baseLabel, spaceBadge, icon, appLoc, unread));
                    }
                }
            }

            Collator collator = Collator.getInstance(Locale.CHINA);
            Collections.sort(loaded, (a, b) -> {
                int cmp = collator.compare(a.label, b.label);
                if (cmp != 0) return cmp;
                return Integer.compare(a.userId, b.userId);
            });

            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || seq != refreshSeq.get()) return;
                beginDesktopResultTransition(loaded.isEmpty());
                unreadCounts = counts;
                desktopEntries.clear();
                desktopEntries.addAll(loaded);
                sLastLoadedEntries = new ArrayList<>(loaded);
                sHasLoadedOnce = true;

                if (desktopEntries.isEmpty()) {
                    brandSubtitleView.setText("每个应用都可独立修改定位");
                } else {
                    int virtualActive = 0;
                    for (DesktopEntry e : desktopEntries) {
                        if (e.locConfig.isVirtualActive(globalCfg)) virtualActive++;
                    }
                    brandSubtitleView.setText(virtualActive > 0
                            ? ("共 " + desktopEntries.size() + " 个应用 · " + virtualActive + " 个已修改定位")
                            : ("共 " + desktopEntries.size() + " 个应用 · 全部使用真实位置"));
                }

                emptyStateView.setVisibility(desktopEntries.isEmpty() ? View.VISIBLE : View.GONE);
                renderDesktopGrid(globalCfg);
                if (activeSplashView != null) {
                    activeSplashView.markContentReady();
                }
            });

            if (runInitialHousekeeping) {
                try {
                    AppLocationStore.syncAll(appCtx);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void beginDesktopResultTransition(boolean empty) {
        boolean visibilityChanged = emptyStateView.getVisibility() != (empty ? View.VISIBLE : View.GONE);
        if ((!desktopContentReady || visibilityChanged) && homeResumed && activeSplashView == null
                && !themeTransition.isRunning()) {
            // Newly inserted rows fade in as the loading layout changes size; there is no extra wait.
            UiTransitions.begin(rootScreen);
        }
        desktopContentReady = true;
    }

    private void renderDesktopGrid(AppLocationStore.LocationConfig globalCfg) {
        desktopContainer.removeAllViews();
        if (desktopEntries.isEmpty()) return;

        for (int i = 0; i < desktopEntries.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setClipChildren(false);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rowLp.topMargin = dp(12);

            View leftCard = buildDesktopAppCard(desktopEntries.get(i), globalCfg);
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
            leftLp.rightMargin = dp(6);
            row.addView(leftCard, leftLp);

            if (i + 1 < desktopEntries.size()) {
                View rightCard = buildDesktopAppCard(desktopEntries.get(i + 1), globalCfg);
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
                rightLp.leftMargin = dp(6);
                row.addView(rightCard, rightLp);
            } else {
                Space placeholder = new Space(this);
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
                rightLp.leftMargin = dp(6);
                row.addView(placeholder, rightLp);
            }
            desktopContainer.addView(row, rowLp);
        }
    }

    private View buildDesktopAppCard(final DesktopEntry entry, AppLocationStore.LocationConfig globalCfg) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        card.setPadding(dp(15), dp(15), dp(15), dp(14));
        card.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(22)));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setGravity(Gravity.TOP);
        topRow.setClipChildren(false);

        FrameLayout iconWrap = new FrameLayout(this);
        iconWrap.setClipChildren(false);

        SquircleAppIconView iconView = new SquircleAppIconView(this);
        iconView.setCornerRadiusDp(13.5f);
        iconView.setAppIcon(entry.icon);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                dp(50), dp(50), Gravity.BOTTOM | Gravity.START);
        iconWrap.addView(iconView, iconLp);

        if (entry.unreadCount > 0) {
            TextView redBadge = new TextView(this);
            String badgeText = entry.unreadCount > 99 ? "99+" : String.valueOf(entry.unreadCount);
            redBadge.setText(badgeText);
            redBadge.setTextSize(10f);
            redBadge.setTypeface(null, Typeface.BOLD);
            redBadge.setTextColor(Color.WHITE);
            redBadge.setGravity(Gravity.CENTER);
            redBadge.setIncludeFontPadding(false);
            int padH = entry.unreadCount > 9 ? dp(5) : 0;
            redBadge.setPadding(padH, 0, padH, 0);
            redBadge.setMinWidth(dp(18));
            redBadge.setBackground(UiKit.squircleBorder(
                    0xFFE25B64, UiKit.CARD_GRAY, Math.max(2f, dp(1.8f)), dp(9)));
            FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                    -2, dp(18), Gravity.TOP | Gravity.END);
            iconWrap.addView(redBadge, badgeLp);
        }

        topRow.addView(iconWrap, new LinearLayout.LayoutParams(dp(55), dp(54)));

        View spacer = new View(this);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView spacePill = null;
        if (!entry.spaceBadge.isEmpty()) {
            spacePill = new TextView(this);
            spacePill.setText(entry.spaceBadge);
            spacePill.setTextSize(10.5f);
            spacePill.setTypeface(null, Typeface.BOLD);
            spacePill.setTextColor(UiKit.ROSE_DARK);
            spacePill.setPadding(dp(7), dp(2.5f), dp(7), dp(2.5f));
            spacePill.setBackground(UiKit.squircle(UiKit.CHIP, dp(7)));
            // Put the optional label below the top row so it cannot squeeze the action target.
        }

        FrameLayout moreBtn = new FrameLayout(this);
        moreBtn.setTag("app-more:" + entry.packageName + ":" + entry.userId);
        moreBtn.setContentDescription("更多操作 · " + entry.label);
        moreBtn.setBackground(UiKit.squircleBorder(UiKit.CHIP, UiKit.LINE, 1f, dp(14)));
        moreBtn.setForeground(new RippleDrawable(ColorStateList.valueOf(
                UiKit.isDark() ? 0x33FFFFFF : 0x33DF6E5B), null, UiKit.squircle(Color.WHITE, dp(14))));
        KIconView moreIcon = new KIconView(this, KIconView.Type.MORE, UiKit.INK);
        moreBtn.addView(moreIcon, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        UiKit.bindPressScale(moreBtn, 0.96f, () -> showAppActionSheet(entry, globalCfg),
                () -> showAppActionSheet(entry, globalCfg));
        topRow.addView(moreBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        card.addView(topRow, new LinearLayout.LayoutParams(-1, -2));
        if (spacePill != null) {
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
            badgeLp.topMargin = dp(5);
            card.addView(spacePill, badgeLp);
        }

        TextView nameView = new TextView(this);
        nameView.setText(entry.label);
        nameView.setTextSize(15.5f);
        nameView.setTypeface(null, Typeface.BOLD);
        nameView.setTextColor(UiKit.INK);
        nameView.setMaxLines(1);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(-1, -2);
        nameLp.topMargin = dp(11);
        card.addView(nameView, nameLp);

        boolean isVirtual = entry.locConfig.isVirtualActive(globalCfg);
        String locLabel = entry.locConfig.displayLabel(globalCfg);

        LinearLayout locPill = new LinearLayout(this);
        locPill.setOrientation(LinearLayout.HORIZONTAL);
        locPill.setGravity(Gravity.CENTER_VERTICAL);
        locPill.setPadding(dp(9), dp(6.5f), dp(8), dp(6.5f));
        locPill.setBackground(UiKit.squircle(
                isVirtual ? UiKit.ROSE_SOFT : UiKit.CHIP,
                dp(11)));

        KIconView pinIco = new KIconView(
                this,
                isVirtual ? KIconView.Type.PORTAL : KIconView.Type.PIN,
                isVirtual ? UiKit.ROSE_DARK : UiKit.TEXT_2);
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(dp(13), dp(13));
        pinLp.rightMargin = dp(4);
        locPill.addView(pinIco, pinLp);

        TextView locText = new TextView(this);
        locText.setText(isVirtual ? locLabel : "真实位置");
        locText.setTextSize(12);
        locText.setTypeface(null, isVirtual ? Typeface.BOLD : Typeface.NORMAL);
        locText.setTextColor(isVirtual ? UiKit.ROSE_DARK : UiKit.TEXT_2);
        locText.setMaxLines(1);
        locText.setEllipsize(TextUtils.TruncateAt.END);
        locPill.addView(locText, new LinearLayout.LayoutParams(0, -2, 1f));

        if (!isVirtual) {
            KIconView chev = new KIconView(this, KIconView.Type.CHEVRON_RIGHT, UiKit.TEXT_3);
            locPill.addView(chev, new LinearLayout.LayoutParams(dp(12), dp(12)));
        }

        UiKit.bindPressScale(locPill, 0.96f, () -> openLocationPicker(
                entry.packageName,
                entry.userId,
                entry.spaceBadge.isEmpty() ? entry.label : (entry.label + " · " + entry.spaceBadge),
                false), null);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(-1, -2);
        pillLp.topMargin = dp(8);
        card.addView(locPill, pillLp);

        UiKit.bindPressScale(
                card,
                0.96f,
                () -> launchDesktopApp(entry),
                () -> showAppActionSheet(entry, globalCfg));
        return card;
    }

    private void showAppActionSheet(final DesktopEntry entry, AppLocationStore.LocationConfig globalCfg) {
        final String fullName = entry.spaceBadge.isEmpty()
                ? entry.label
                : (entry.label + " · " + entry.spaceBadge);
        boolean isVirtual = entry.locConfig.isVirtualActive(globalCfg);
        String sub = isVirtual
                ? ("当前虚拟位置：" + entry.locConfig.displayLabel(globalCfg))
                : "当前使用手机真实位置";

        if (appActionSheet != null) appActionSheet.dismiss();
        KSheet sheet = new KSheet(this, fullName, sub, false, true);
        appActionSheet = sheet;
        sheet.setOnDismissListener(() -> { if (appActionSheet == sheet) appActionSheet = null; });

        if (MeetingPermissions.WECOM.equals(entry.packageName)) {
            sheet.addOption(KIconView.Type.SHIELD, "相机与会议权限", "人脸识别、拍照、扫一扫、麦克风和悬浮窗", false,
                    () -> meetingPermissions.show(null));
        }

        if (XiqueLocationDiagnostics.PACKAGE.equals(entry.packageName)) {
            sheet.addOption(KIconView.Type.TARGET, "课前定位检查", "获取手机新位置，查看精度并选择是否切换", false,
                    () -> checkClassroomLocation(entry));
        }

        sheet.addOption(KIconView.Type.EDIT, "重命名", "只修改这个应用或分身的显示名称", false,
                () -> showRenameAppSheet(entry));
        sheet.addOption(KIconView.Type.EDIT, "自定义图标", "图片、内置图案、文字数字或纯色", false,
                () -> showCustomIconSheet(entry));
        sheet.addOption(KIconView.Type.EXTERNAL_LINK, "添加到手机桌面", "创建直接打开这个分身的快捷方式", false,
                () -> createDesktopShortcut(entry));

        sheet.addOption(KIconView.Type.PIN_FILLED, "设置虚拟位置", "高德地图检索或双指缩放选点", false,
                () -> openLocationPicker(entry.packageName, entry.userId, fullName, false));

        final List<AppLocationStore.SavedPlace> favs = AppLocationStore.getFavorites(this);
        if (!favs.isEmpty()) {
            sheet.addOption(KIconView.Type.HEART_FILLED, "使用收藏地址", "共 " + favs.size() + " 个常去地点", false,
                    () -> showQuickPickFavoriteSheet(entry, fullName, favs));
        }

        if (isVirtual) {
            sheet.addOption(KIconView.Type.TARGET, "恢复真实位置", "关闭该应用的虚拟定位", false, () -> {
                AppLocationStore.setAppRealLocation(this, entry.packageName, entry.userId);
                refreshDesktop();
                Toast.makeText(this, "已恢复真实位置", Toast.LENGTH_SHORT).show();
            });
        }

        if (entry.userId == 0) {
            sheet.addOption(KIconView.Type.COPY, "新建应用分身", "同一软件双开并设置不同位置", false,
                    () -> createExtraCloneSpace(entry));
        }

        sheet.addOption(KIconView.Type.REFRESH, "重启应用", "结束后台进程并重新加载配置", false, () -> {
            VirtualCore.get().killApp(entry.packageName, entry.userId);
            Toast.makeText(this, "已重启「" + fullName + "」", Toast.LENGTH_SHORT).show();
        });

        sheet.addOption(KIconView.Type.TRASH, "从桌面移除", "不影响手机原本安装的应用", true,
                () -> confirmRemoveAppSheet(entry, fullName));

        sheet.show();
    }

    /** The same chosen icon and opt-in name numbering are previewed in all appearance sheets. */
    private final class AppearancePreview {
        private final DesktopEntry entry;
        private final LinearLayout card;
        private final TextView name;
        private final TextView numbering;
        private final SelectionCard selection;

        AppearancePreview(KSheet sheet, DesktopEntry entry) {
            this.entry = entry;
            card = new LinearLayout(SandboxActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            ImageView icon = new ImageView(SandboxActivity.this);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setPadding(dp(5), dp(5), dp(5), dp(5));
            icon.setBackground(UiKit.squircle(UiKit.BG_SUBTLE, dp(14)));
            icon.setContentDescription("所选应用图标预览，不自动添加编号");
            if (entry.icon != null) {
                try { icon.setImageBitmap(CloneShortcutIcon.render(entry.icon)); }
                catch (RuntimeException unavailable) { icon.setImageResource(android.R.drawable.sym_def_app_icon); }
            } else icon.setImageResource(android.R.drawable.sym_def_app_icon);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(64), dp(64));
            iconLp.rightMargin = dp(12);
            card.addView(icon, iconLp);
            LinearLayout details = new LinearLayout(SandboxActivity.this);
            details.setOrientation(LinearLayout.VERTICAL);
            name = new TextView(SandboxActivity.this);
            name.setTextSize(15f);
            name.setTypeface(null, Typeface.BOLD);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            details.addView(name, new LinearLayout.LayoutParams(-1, -2));
            numbering = new TextView(SandboxActivity.this);
            numbering.setTextSize(12f);
            numbering.setMaxLines(2);
            numbering.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams numberLp = new LinearLayout.LayoutParams(-1, -2);
            numberLp.topMargin = dp(5);
            details.addView(numbering, numberLp);
            card.addView(details, new LinearLayout.LayoutParams(0, -2, 1f));
            selection = new SelectionCard(card, name, dp(16), progress ->
                    numbering.setTextColor(SelectionCard.blendColor(UiKit.TEXT_2, UiKit.ROSE_DARK, progress)));
            appearancePreviews.add(selection);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.bottomMargin = dp(12);
            sheet.getBody().addView(card, cardLp);
            update(entry.label, !entry.spaceBadge.isEmpty(), false);
        }

        void update(String draftName, boolean showNumber, boolean animate) {
            String base = draftName == null || draftName.trim().isEmpty() ? entry.originalLabel : draftName.trim();
            boolean numbered = showNumber && entry.userId > 0;
            name.setText(CloneNameStore.displayName(Collections.emptyMap(), entry.packageName, entry.userId,
                    base, numbered));
            numbering.setText((entry.userId > 0 ? (numbered ? "名称显示分身编号" : "名称不显示分身编号")
                    : "名称与图标预览") + " · 图标不会自动加编号");
            card.setContentDescription("应用外观预览，" + name.getText() + "，" + numbering.getText());
            selection.setSelected(numbered, animate);
        }

        void finish() {
            selection.finish();
            appearancePreviews.remove(selection);
        }
    }

    private void showRenameAppSheet(final DesktopEntry entry) {
        if (renameAppSheet != null) renameAppSheet.dismiss();
        final KSheet sheet = new KSheet(this, entry.userId > 0 ? "重命名分身" : "重命名应用",
                "仅修改显示名称，不影响原应用、账号数据和定位设置");
        renameAppSheet = sheet;
        final AppearancePreview preview = new AppearancePreview(sheet, entry);
        sheet.setOnDismissListener(() -> {
            preview.finish();
            if (renameAppSheet == sheet) renameAppSheet = null;
        });
        final EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(CloneNameStore.MAX_NAME_LENGTH)});
        edit.setContentDescription("分身名称");
        edit.setText(entry.label);
        edit.setSelection(edit.getText().length());
        edit.setTextSize(15);
        edit.setTextColor(UiKit.INK);
        edit.setHint("例如：工作微信");
        edit.setHintTextColor(UiKit.TEXT_2);
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        edit.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(14)));
        sheet.getBody().addView(edit, new LinearLayout.LayoutParams(-1, -2));
        final CheckBox showNumber = new CheckBox(this);
        showNumber.setText("显示分身编号");
        showNumber.setTextColor(UiKit.INK);
        showNumber.setChecked(!entry.spaceBadge.isEmpty());
        showNumber.setVisibility(entry.userId > 0 ? View.VISIBLE : View.GONE);
        sheet.getBody().addView(showNumber, new LinearLayout.LayoutParams(-1, -2));
        showNumber.setOnCheckedChangeListener((button, checked) ->
                preview.update(edit.getText().toString(), checked, true));
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                preview.update(text.toString(), showNumber.isChecked(), true);
            }
        });
        final boolean[] saving = {false};
        sheet.addPrimaryButton("保存名称", () -> {
            if (saving[0]) return;
            final String name;
            try {
                name = CloneNameStore.normalizeName(edit.getText().toString());
            } catch (IllegalArgumentException error) {
                edit.setError(error.getMessage());
                return;
            }
            saving[0] = true;
            edit.setError(null);
            edit.setEnabled(false);
            persistAppName(entry, name, showNumber.isChecked(), () -> sheet.dismiss(), message -> {
                saving[0] = false;
                edit.setEnabled(true);
                edit.setError(message);
            });
        }, false);
        sheet.addOption(KIconView.Type.REFRESH, "恢复原应用名称", entry.originalLabel, false,
                () -> persistAppName(entry, null, showNumber.isChecked(), null,
                        message -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show()));
        sheet.show();
    }

    private void persistAppName(DesktopEntry entry, String name, boolean showNumber, Runnable onSaved,
                                java.util.function.Consumer<String> onFailure) {
        final Context host = getApplicationContext();
        desktopExecutor.execute(() -> {
            try {
                AppNames.setDisplay(host, entry.packageName, entry.userId, name, showNumber);
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("KongyeAppNames", "Unable to save app name", error);
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) onFailure.accept("名称未保存，请重试");
                });
                return;
            }
            boolean updated;
            try {
                updated = DesktopShortcuts.updateName(host, entry.packageName, entry.userId, entry.originalLabel);
            } catch (RuntimeException error) {
                android.util.Log.w("KongyeAppNames", "Unable to update pinned name", error);
                updated = false;
            }
            final boolean shortcutUpdated = updated;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (onSaved != null) onSaved.run();
                refreshDesktop();
                Toast.makeText(this, shortcutUpdated ? "名称已保存"
                        : "名称已保存，桌面名称暂未更新，请重新添加快捷方式", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void showCustomIconSheet(DesktopEntry entry) {
        if (customIconSheet != null) customIconSheet.dismiss();
        KSheet sheet = new KSheet(this, "自定义图标", entry.label);
        customIconSheet = sheet;
        final AppearancePreview preview = new AppearancePreview(sheet, entry);
        sheet.setOnDismissListener(() -> {
            preview.finish();
            if (customIconSheet == sheet) customIconSheet = null;
        });
        sheet.addOption(KIconView.Type.FOLDER, "选择图片", "自动居中裁成正方形，无需相册全部访问权限", false, () -> {
            pendingIconPackage = entry.packageName;
            pendingIconUser = entry.userId;
            pendingIconOriginalLabel = entry.originalLabel;
            try {
                startActivityForResult(AppIcons.pickIntent(), REQ_CUSTOM_ICON);
            } catch (RuntimeException error) {
                pendingIconPackage = null;
                pendingIconUser = -1;
                Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
            }
        });
        sheet.addOption(KIconView.Type.SPARK, "内置图标编辑", "图案、纯色、文字数字与透明背景；仅保存后生效", false,
                () -> customIconSheet = BuiltInIconSheet.show(this, entry.packageName, entry.userId,
                        desktopExecutor, () -> completeBuiltInIconSave(entry)));
        sheet.addOption(KIconView.Type.REFRESH, "恢复原应用图标", "不改变名称、分身数据或定位设置", false,
                () -> persistAppIcon(entry.packageName, entry.userId, entry.originalLabel, null));
        sheet.addPrimaryButton("关闭", null);
        sheet.show();
    }

    private void completeBuiltInIconSave(DesktopEntry entry) {
        final Context host = getApplicationContext();
        desktopExecutor.execute(() -> {
            boolean updated;
            try { updated = DesktopShortcuts.updateName(host, entry.packageName, entry.userId, entry.originalLabel); }
            catch (RuntimeException unavailable) { updated = false; }
            final boolean desktopUpdated = updated;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshDesktop();
                Toast.makeText(this, desktopUpdated ? "图标已保存"
                        : "图标已保存，桌面暂未更新，请重新添加快捷方式", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void persistAppIcon(String packageName, int userId, String originalLabel, Uri image) {
        final Context host = getApplicationContext();
        desktopExecutor.execute(() -> {
            try {
                if (!VirtualCore.get().isAppInstalledAsUser(userId, packageName)) {
                    throw new IOException("分身已被移除");
                }
                if (image == null) AppIcons.remove(host, packageName, userId);
                else AppIcons.saveFromUri(host, packageName, userId, image);
            } catch (IOException | RuntimeException error) {
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "图标未更改，请选择小于 16 MB 的有效图片后重试", Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            boolean updated;
            try {
                updated = DesktopShortcuts.updateName(host, packageName, userId, originalLabel);
            } catch (RuntimeException error) {
                updated = false;
            }
            final boolean desktopUpdated = updated;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshDesktop();
                Toast.makeText(this, desktopUpdated ? (image == null ? "已恢复原图标" : "图标已保存")
                        : "图标已保存，桌面暂未更新，请重新添加快捷方式", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void createDesktopShortcut(DesktopEntry entry) {
        if (shortcutRequestPending) return;
        showShortcutSheet(entry, "添加到手机桌面",
                "部分手机需要先允许本应用的「桌面快捷方式」权限。可在应用信息的「权限」或「其他权限」中查找；"
                        + "如果系统没有这一项，可直接请求添加。\n\n"
                        + "然后在桌面弹窗中确认。未出现图标时，请检查权限后返回重试，不需要卸载应用。", true);
    }

    private void showShortcutSheet(DesktopEntry entry, String title, String explanation, boolean canRequest) {
        showShortcutSheet(entry, title, explanation, canRequest, false);
    }

    private void showShortcutSheet(DesktopEntry entry, String title, String explanation, boolean canRequest,
                                   boolean needsAttention) {
        if (isFinishing() || isDestroyed() || !homeResumed) return;
        if (shortcutSheet != null) shortcutSheet.dismiss();
        KSheet sheet = new KSheet(this, title, entry.label + (entry.spaceBadge.isEmpty() ? "" : " · " + entry.spaceBadge));
        shortcutSheet = sheet;
        shortcutSheetEntry = entry;
        if (needsAttention) {
            sheet.setWarningTitle();
            TextView warning = new TextView(this);
            warning.setText("添加尚未完成，请先检查桌面快捷方式权限");
            warning.setTextColor(UiKit.warningText());
            warning.setTextSize(15f);
            warning.setTypeface(null, Typeface.BOLD);
            warning.setPadding(dp(14), dp(12), dp(14), dp(12));
            warning.setBackground(UiKit.squircle(UiKit.warningSurface(), dp(14)));
            LinearLayout.LayoutParams warningLp = new LinearLayout.LayoutParams(-1, -2);
            warningLp.bottomMargin = dp(12);
            sheet.getBody().addView(warning, warningLp);
        }
        final AppearancePreview preview = needsAttention ? null : new AppearancePreview(sheet, entry);
        sheet.setOnDismissListener(() -> {
            if (preview != null) preview.finish();
            if (shortcutSheet == sheet) {
                shortcutSheet = null;
                shortcutSheetEntry = null;
            }
        });
        TextView text = new TextView(this);
        text.setText(explanation);
        text.setTextSize(14);
        text.setTextColor(UiKit.INK);
        text.setPadding(0, 0, 0, dp(12));
        sheet.getBody().addView(text, new LinearLayout.LayoutParams(-1, -2));
        Runnable openPermissionSettings = () -> {
            shortcutSettingsEntry = entry;
            try {
                startActivity(DesktopShortcuts.permissionSettings(this));
            } catch (RuntimeException error) {
                shortcutSettingsEntry = null;
                Toast.makeText(this, "无法打开设置，请在系统应用管理中检查本应用的权限", Toast.LENGTH_LONG).show();
            }
        };
        sheet.addOption(KIconView.Type.EXTERNAL_LINK, "开启桌面快捷方式权限",
                "点此进入系统设置 → 权限或其他权限", false, openPermissionSettings);
        if (needsAttention) {
            if (canRequest) sheet.addOption(KIconView.Type.REFRESH, "重新请求添加", "已允许权限或取消过弹窗时可重试",
                    false, () -> requestDesktopShortcut(entry));
            sheet.addPrimaryButton("去设置开启权限", openPermissionSettings);
        } else if (canRequest) sheet.addPrimaryButton("请求添加", () -> requestDesktopShortcut(entry));
        else sheet.addPrimaryButton("关闭", null);
        sheet.show();
    }

    private void checkShortcutConfirmation() {
        DesktopEntry entry = unconfirmedShortcutEntry;
        if (entry == null || !homeResumed || isFinishing() || isDestroyed()) return;
        boolean showingThisEntry = shortcutSheetEntry != null && shortcutSheetEntry.userId == entry.userId
                && shortcutSheetEntry.packageName.equals(entry.packageName);
        if (DesktopShortcuts.wasPinConfirmed(this, entry.packageName, entry.userId)) {
            unconfirmedShortcutEntry = null;
            if (shortcutSheet != null && showingThisEntry) shortcutSheet.dismiss();
            return;
        }
        // A late confirmation check must not replace the sheet for a different clone.
        if (shortcutWarningShown || (shortcutSheet != null && !showingThisEntry)) return;
        shortcutWarningShown = true;
        showShortcutSheet(entry, "尚未收到桌面确认",
                "添加请求已发出，但尚未收到桌面确认。请求可能仍在等待、已取消，或受到桌面权限限制。\n\n"
                        + "如果回到手机桌面看不到图标，请点「去设置开启权限」，在本应用的「权限」或「其他权限」中允许「桌面快捷方式」，然后返回重试。", true, true);
    }

    private void requestDesktopShortcut(DesktopEntry entry) {
        if (shortcutRequestPending) return;
        unconfirmedShortcutEntry = null;
        shortcutWarningShown = false;
        mainHandler.removeCallbacks(shortcutConfirmationCheck);
        shortcutRequestPending = true;
        final Context host = getApplicationContext();
        desktopExecutor.execute(() -> {
            DesktopShortcuts.PinResult result = null;
            try {
                if (homeResumed && !isFinishing() && !isDestroyed()) {
                    result = DesktopShortcuts.requestPin(host, entry.packageName, entry.userId);
                }
            } catch (RuntimeException error) {
                android.util.Log.w("KongyeShortcuts", "Unable to request pinned shortcut", error);
            }
            final DesktopShortcuts.PinResult outcome = result;
            mainHandler.post(() -> {
                shortcutRequestPending = false;
                if (isFinishing() || isDestroyed()) return;
                if (outcome == DesktopShortcuts.PinResult.REQUESTED) {
                    unconfirmedShortcutEntry = entry;
                    if (homeResumed) mainHandler.postDelayed(shortcutConfirmationCheck, 600);
                } else if (outcome == DesktopShortcuts.PinResult.MISSING_APP) {
                    Toast.makeText(this, "这个分身已被移除", Toast.LENGTH_SHORT).show();
                } else if (outcome == DesktopShortcuts.PinResult.UPDATED) {
                    showShortcutSheet(entry, "桌面入口已更新",
                            "桌面已登记这个分身，图标和名称已请求更新。若仍看不到，请检查其他桌面页面和「桌面快捷方式」权限。", false);
                } else {
                    showShortcutSheet(entry, "暂时无法添加",
                            "桌面未接受添加或更新请求，也可能不支持此功能。请检查「桌面快捷方式」权限后重试。", true, true);
                }
            });
        });
    }

    private void showQuickPickFavoriteSheet(final DesktopEntry entry, final String fullName,
                                            final List<AppLocationStore.SavedPlace> favs) {
        KSheet sheet = new KSheet(this, "选择收藏地址", "将应用到「" + fullName + "」");
        for (final AppLocationStore.SavedPlace sp : favs) {
            sheet.addOption(KIconView.Type.PIN_FILLED, sp.name, sp.address, false, () -> {
                AppLocationStore.setAppCustomLocation(
                        this, entry.packageName, entry.userId, sp.point, sp.name, sp.address);
                refreshDesktop();
                Toast.makeText(this, "已定位至：" + sp.name, Toast.LENGTH_SHORT).show();
            });
        }
        sheet.show();
    }

    private void showDesktopFavoritesSheet() {
        final List<AppLocationStore.SavedPlace> favs = AppLocationStore.getFavorites(this);
        KSheet sheet = new KSheet(
                this,
                "收藏地址",
                favs.isEmpty() ? "进入任意应用的地图选点即可添加常去地址" : ("共收藏 " + favs.size() + " 个常用地点"));

        for (int i = 0; i < favs.size(); i++) {
            final int idx = i;
            final AppLocationStore.SavedPlace sp = favs.get(i);
            sheet.addOption(KIconView.Type.HEART_FILLED, sp.name, sp.address, false,
                    () -> showFavoriteItemActionSheet(idx, sp));
        }

        sheet.addPrimaryButton("在地图中新增收藏", () -> openLocationPicker(null, 0, "收藏选点", true));
        sheet.show();
    }

    private void showFavoriteItemActionSheet(final int idx, final AppLocationStore.SavedPlace sp) {
        KSheet sheet = new KSheet(this, sp.name, sp.address);
        for (final DesktopEntry entry : desktopEntries) {
            final String appTitle = entry.spaceBadge.isEmpty()
                    ? entry.label
                    : (entry.label + " · " + entry.spaceBadge);
            sheet.addOption(KIconView.Type.PIN_FILLED, "应用到「" + appTitle + "」", null, false, () -> {
                AppLocationStore.setAppCustomLocation(
                        this, entry.packageName, entry.userId, sp.point, sp.name, sp.address);
                refreshDesktop();
                Toast.makeText(this, "「" + appTitle + "」已设为：" + sp.name, Toast.LENGTH_SHORT).show();
            });
        }

        sheet.addOption(KIconView.Type.EDIT, "修改备注名称", null, false, () -> showRenameFavoriteSheet(idx, sp));
        sheet.addOption(KIconView.Type.TRASH, "删除此收藏", null, true, () -> {
            AppLocationStore.removeFavorite(this, idx);
            refreshDesktop();
        });
        sheet.show();
    }

    private void showRenameFavoriteSheet(final int idx, final AppLocationStore.SavedPlace sp) {
        final KSheet sheet = new KSheet(this, "修改收藏名称", sp.address);
        final EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setText(sp.name);
        edit.setSelection(edit.getText().length());
        edit.setTextSize(15);
        edit.setTextColor(UiKit.INK);
        edit.setHintTextColor(UiKit.TEXT_2);
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        edit.setBackground(UiKit.squircleBorder(UiKit.CARD_GRAY, UiKit.LINE, 1f, dp(14)));
        sheet.getBody().addView(edit, new LinearLayout.LayoutParams(-1, -2));

        sheet.addPrimaryButton("保存名称", () -> {
            String n = edit.getText().toString().trim();
            if (!n.isEmpty()) {
                AppLocationStore.renameFavorite(this, idx, n);
                refreshDesktop();
            }
        });
        sheet.show();
    }

    private void confirmRemoveAppSheet(final DesktopEntry entry, final String fullName) {
        KSheet sheet = new KSheet(this, "移除「" + fullName + "」？", "仅从空叶定位桌面移除，不影响手机原本安装的应用");
        sheet.addOption(KIconView.Type.TRASH, "确认移除", null, true, () -> {
            if (VirtualCore.get().uninstallPackageAsUser(entry.packageName, entry.userId)) {
                AppLocationStore.setAppRealLocation(this, entry.packageName, entry.userId);
                UnreadBadgeHelper.clearNotificationsForApp(this, entry.packageName, entry.userId);
                final Context host = getApplicationContext();
                desktopExecutor.execute(() -> {
                    try {
                        AppNames.remove(host, entry.packageName, entry.userId);
                        AppIcons.remove(host, entry.packageName, entry.userId);
                    } catch (IOException | RuntimeException error) {
                        android.util.Log.w("KongyeAppNames", "Unable to remove app name", error);
                    }
                    try {
                        DesktopShortcuts.disable(host, entry.packageName, entry.userId);
                    } catch (RuntimeException error) {
                        android.util.Log.w("KongyeShortcuts", "Unable to disable removed shortcut", error);
                    }
                });
                refreshDesktop();
            }
        });
        sheet.show();
    }

    private void createExtraCloneSpace(DesktopEntry entry) {
        List<VUserInfo> users = VUserManager.get().getUsers();
        int targetUser = -1;
        if (users != null) {
            for (VUserInfo u : users) {
                if (u.id != 0
                        && !VirtualCore.get().isAppInstalledAsUser(u.id, entry.packageName)) {
                    targetUser = u.id;
                    String desiredName = "分身" + u.id;
                    if (!desiredName.equals(u.name)) {
                        VUserManager.get().setUserName(u.id, desiredName);
                    }
                    break;
                }
            }
        }
        if (targetUser < 0) {
            int nextNum = (users != null && !users.isEmpty()) ? users.size() : 1;
            VUserInfo created = VUserManager.get().createUser("分身" + nextNum, 0);
            if (created == null) return;
            targetUser = created.id;
            String desiredName = "分身" + targetUser;
            if (!desiredName.equals(created.name)) {
                VUserManager.get().setUserName(targetUser, desiredName);
            }
        }
        if (VirtualCore.get().installPackageAsUser(targetUser, entry.packageName)) {
            refreshDesktop();
            Toast.makeText(this, "已创建「分身" + targetUser + "」", Toast.LENGTH_SHORT).show();
        }
    }

    private void checkClassroomLocation(DesktopEntry entry) {
        if (classroomCheck != null) classroomCheck.cancel();
        classroomCheck = new ClassroomLocationCheck(this, entry.userId, desktopExecutor, () -> {
            refreshDesktop();
            requestNearbyWifiOrLaunch(entry);
        });
        classroomCheck.start();
    }

    private void launchDesktopApp(DesktopEntry entry) {
        if (!VirtualCore.get().isStartup()) return;
        if (MeetingPermissions.WECOM.equals(entry.packageName)
                && meetingPermissions.offerOnce(() -> launchWithPermissions(entry))) return;
        if (XiqueLocationDiagnostics.PACKAGE.equals(entry.packageName)
                && AppLocationStore.getEffectivePoint(this, entry.packageName, entry.userId) != null
                && !VirtualCore.get().isAppRunning(entry.packageName, entry.userId)) {
            KSheet sheet = new KSheet(this, "喜鹊儿当前使用虚拟位置",
                    "发起课堂签到时，学生可能因与选点距离过远而无法签到。建议先检查教室里的手机定位。");
            sheet.addOption(KIconView.Type.TARGET, "课前定位检查", "查看手机定位精度，再决定是否恢复真实位置", false,
                    () -> checkClassroomLocation(entry));
            sheet.addOption(KIconView.Type.CHEVRON_RIGHT, "按当前设置打开", "保留原有设置", false,
                    () -> launchWithPermissions(entry));
            sheet.show();
            return;
        }
        launchWithPermissions(entry);
    }

    private void launchWithPermissions(DesktopEntry entry) {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestLocationPermissions(entry);
            return;
        }
        requestNearbyWifiOrLaunch(entry);
    }

    private void requestNearbyWifiOrLaunch(DesktopEntry entry) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
            try {
                android.content.pm.PackageInfo guest = com.lody.virtual.client.ipc.VPackageManager.get()
                        .getPackageInfo(entry.packageName, PackageManager.GET_PERMISSIONS, entry.userId);
                if (guest != null && guest.requestedPermissions != null) {
                    for (String permission : guest.requestedPermissions) {
                        if (Manifest.permission.NEARBY_WIFI_DEVICES.equals(permission)) {
                            pendingLaunchEntry = entry;
                            requestPermissions(new String[]{Manifest.permission.NEARBY_WIFI_DEVICES}, REQ_NEARBY_WIFI_PERM);
                            return;
                        }
                    }
                }
            } catch (RuntimeException error) {
                android.util.Log.w("KongyePermissions", "Unable to inspect guest Wi-Fi permission", error);
            }
        }
        launchDesktopAppAfterPermissions(entry);
    }

    private void launchDesktopAppAfterPermissions(DesktopEntry entry) {
        if (!LoadingActivity.launchFromDesktop(this, entry.packageName, entry.userId, entry.label)) {
            Toast.makeText(this, "无法启动「" + entry.label + "」", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestLocationPermissions(DesktopEntry afterGrantLaunch) {
        pendingLaunchEntry = afterGrantLaunch;
        requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        }, REQ_LOCATION_PERM);
    }

    private void openAppImporter() {
        if (!VirtualCore.get().isStartup()) return;
        startActivityForResult(new Intent(this, AppImportActivity.class), REQ_IMPORT_APPS);
    }

    private void openSettingsPage() {
        startActivityForResult(new Intent(this, KongyeSettingsActivity.class), REQ_SETTINGS);
    }

    private void openLocationPicker(String pkg, int userId, String label, boolean isGlobal) {
        Intent intent = new Intent(this, LocationPickerActivity.class);
        intent.putExtra(LocationPickerActivity.EXTRA_IS_GLOBAL, isGlobal);
        if (!isGlobal && pkg != null) {
            intent.putExtra(LocationPickerActivity.EXTRA_PACKAGE, pkg);
            intent.putExtra(LocationPickerActivity.EXTRA_USER_ID, userId);
            intent.putExtra(LocationPickerActivity.EXTRA_APP_LABEL, label);
        }
        startActivityForResult(intent, REQ_PICK_LOCATION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CUSTOM_ICON) {
            String packageName = pendingIconPackage;
            int userId = pendingIconUser;
            String label = pendingIconOriginalLabel;
            pendingIconPackage = null;
            pendingIconUser = -1;
            pendingIconOriginalLabel = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null
                    && packageName != null && userId >= 0) {
                persistAppIcon(packageName, userId, label, data.getData());
            }
            return;
        }
        if ((requestCode == REQ_IMPORT_APPS || requestCode == REQ_PICK_LOCATION || requestCode == REQ_SETTINGS)
                && resultCode == RESULT_OK) {
            refreshDesktop();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == MeetingPermissions.REQUEST_CODE) {
            meetingPermissions.refresh();
            return;
        }
        updatePermissionBanner();
        if (requestCode == REQ_MEDIA_PERM) {
            mediaPermissionInFlight = false;
            if (grantResults.length > 0 && !io.virtualapp.ui.MediaPermissions.hasAnyAccess(this)) {
                Toast.makeText(this, "未允许照片访问，可稍后在设置中的「照片和视频」开启", Toast.LENGTH_LONG).show();
            }
            maybeRequestNotificationPermissionNow();
        } else if (requestCode == REQ_LOCATION_PERM) {
            DesktopEntry entry = pendingLaunchEntry;
            pendingLaunchEntry = null;
            if (entry != null) {
                requestNearbyWifiOrLaunch(entry);
            }
        } else if (requestCode == REQ_NEARBY_WIFI_PERM) {
            DesktopEntry entry = pendingLaunchEntry;
            pendingLaunchEntry = null;
            if (entry != null) {
                if (checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "未允许附近设备权限，部分应用的定位功能可能不可用", Toast.LENGTH_LONG).show();
                }
                launchDesktopAppAfterPermissions(entry);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("media_permission_in_flight", mediaPermissionInFlight);
        state.putString("pending_icon_package", pendingIconPackage);
        state.putInt("pending_icon_user", pendingIconUser);
        state.putString("pending_icon_label", pendingIconOriginalLabel);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onStop() {
        if (classroomCheck != null) {
            classroomCheck.cancel();
            classroomCheck = null;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        themeTransition.finish();
        for (SelectionCard preview : appearancePreviews) preview.finish();
        appearancePreviews.clear();
        homeResumed = false;
        if (homeUpdateCheck != null) homeUpdateCheck.cancel();
        homeUpdateCheck = null;
        pendingUpdate = null;
        UpdateDialogHelper.dismissFor(this);
        if (appActionSheet != null) {
            appActionSheet.dismiss();
            appActionSheet = null;
        }
        if (shortcutSheet != null) {
            shortcutSheet.dismiss();
            shortcutSheet = null;
        }
        if (customIconSheet != null) {
            customIconSheet.dismiss();
            customIconSheet = null;
        }
        unconfirmedShortcutEntry = null;
        shortcutSettingsEntry = null;
        if (renameAppSheet != null) {
            renameAppSheet.dismiss();
            renameAppSheet = null;
        }
        meetingPermissions.dismiss();
        if (badgeReceiverRegistered) {
            try {
                unregisterReceiver(badgeReceiver);
            } catch (Throwable ignored) {
            }
            badgeReceiverRegistered = false;
        }
        desktopExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
