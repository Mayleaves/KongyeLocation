package io.virtualapp.location;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.virtualapp.R;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.KSheet;
import io.virtualapp.ui.UiKit;

/**
 * Full-bleed Kongye-style Gaode Map picker:
 * - Edge-to-edge map viewport with floating white search capsule & soft-shadow vector tool buttons
 * - Rounded top-squircle bottom sheet with favorite chips, collapsible live search list, and KSheet modals
 */
public final class LocationPickerActivity extends Activity {

    public static final String EXTRA_PACKAGE = "target_package";
    public static final String EXTRA_USER_ID = "target_user_id";
    public static final String EXTRA_APP_LABEL = "target_app_label";
    public static final String EXTRA_IS_GLOBAL = "target_is_global";

    private final ExecutorService ioPool = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String targetPackage;
    private int targetUserId;
    private String targetAppLabel;
    private boolean isGlobalTarget;
    private boolean isAddFavoriteMode;

    private EditText searchInput;
    private FrameLayout searchBtn;
    private TextView searchBtnLabel;
    private android.widget.ProgressBar searchBtnSpinner;
    private GaodeMapView mapView;
    private TextView mapBadge;
    private LinearLayout favoritesRow;
    private LinearLayout resultsHeaderRow;
    private TextView resultsTitleView;
    private LinearLayout resultsToggleButton;
    private TextView resultsToggleView;
    private KIconView resultsToggleIcon;
    private ListView resultsListView;
    private TextView selectedTitleView;
    private LinearLayout selectedFavChip;
    private KIconView selectedFavIcon;
    private TextView selectedFavText;
    private TextView selectedAddrView;
    private TextView selectedCoordView;
    private Button confirmBtn;

    private final List<PlaceSearchService.PlaceItem> searchResults = new ArrayList<>();
    private SearchResultAdapter resultsAdapter;
    private int highlightedResultIndex = -1;
    private boolean resultsExpanded = false;

    private Future<?> activeSearchTask;
    private Future<?> activeReverseTask;
    private int searchSeq;
    private int reverseSeq;

    private GeoPoint selectedPoint = new GeoPoint(39.905490, 116.391390);
    private String selectedName = "北京天安门广场";
    private String selectedAddress = "北京市东城区长安街";
    private LocationListener realLocListener;

    // Dynamic Day/Night Map Sheet & Floating Capsule Palette:
    // - Dark Mode: Twilight Slate (#181B25 / #222636) matching Dark Home
    // - Light Mode: Pure White (#FFFFFF / #F5F6FA) matching Pure White Light Home
    private int MAP_SHEET_BG = 0xFF181B25;
    private int MAP_FLOAT_BG = 0xEB1E2230;
    private int MAP_CARD_BG = 0xFF222636;
    private int MAP_CHIP_BG = 0xFF2A2F42;
    private int MAP_BORDER = 0xFF31374C;
    private int MAP_INK = 0xFFF5EFE8;
    private int MAP_SUB = 0xFFA29E99;
    private int MAP_ROSE_SOFT = 0xFF35242B;
    private int MAP_ROSE_TEXT = 0xFFF4A386;

    private void syncMapPalette() {
        UiKit.syncTheme(this);
        if (UiKit.isDark()) {
            MAP_SHEET_BG = 0xFF181B25;
            MAP_FLOAT_BG = 0xEB1E2230;
            MAP_CARD_BG = 0xFF222636;
            MAP_CHIP_BG = 0xFF2A2F42;
            MAP_BORDER = 0xFF31374C;
            MAP_INK = 0xFFF5EFE8;
            MAP_SUB = 0xFFA29E99;
            MAP_ROSE_SOFT = 0xFF35242B;
            MAP_ROSE_TEXT = 0xFFF4A386;
        } else {
            MAP_SHEET_BG = 0xFFFFFFFF;
            MAP_FLOAT_BG = 0xF5FFFFFF;
            MAP_CARD_BG = 0xFFF5F6FA;
            MAP_CHIP_BG = 0xFFECEEF4;
            MAP_BORDER = 0xFFE5E8F0;
            MAP_INK = 0xFF181A20;
            MAP_SUB = 0xFF6B7080;
            MAP_ROSE_SOFT = 0xFFFFEFEA;
            MAP_ROSE_TEXT = 0xFFC84D3D;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        syncMapPalette();
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(MAP_SHEET_BG);
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!UiKit.isDark()) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }

        targetPackage = getIntent().getStringExtra(EXTRA_PACKAGE);
        targetUserId = getIntent().getIntExtra(EXTRA_USER_ID, 0);
        targetAppLabel = getIntent().getStringExtra(EXTRA_APP_LABEL);
        isGlobalTarget = getIntent().getBooleanExtra(EXTRA_IS_GLOBAL, TextUtils.isEmpty(targetPackage));
        isAddFavoriteMode = isGlobalTarget && "收藏选点".equals(targetAppLabel);
        if (TextUtils.isEmpty(targetAppLabel)) {
            targetAppLabel = isGlobalTarget ? "收藏选点" : targetPackage;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.isDark() ? 0xFF1B1E2A : 0xFFFFFFFF);

        // 1. Full-Bleed Map Container (Occupies entire upper area under status bar)
        final FrameLayout mapContainer = new FrameLayout(this);
        root.addView(mapContainer, new LinearLayout.LayoutParams(-1, 0, 1f));

        mapView = new GaodeMapView(this);
        mapView.setId(R.id.map_view);
        mapContainer.addView(mapView, new FrameLayout.LayoutParams(-1, -1));

        // Floating Top Overlay (Search Capsule + Map Status Pill)
        final LinearLayout floatingTop = new LinearLayout(this);
        floatingTop.setOrientation(LinearLayout.VERTICAL);
        floatingTop.setPadding(dp(14), dp(12), dp(14), 0);
        mapContainer.addView(floatingTop, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout searchCapsule = new LinearLayout(this);
        searchCapsule.setOrientation(LinearLayout.HORIZONTAL);
        searchCapsule.setGravity(Gravity.CENTER_VERTICAL);
        searchCapsule.setPadding(dp(6), dp(4), dp(6), dp(4));
        searchCapsule.setBackground(UiKit.squircleBorder(MAP_FLOAT_BG, MAP_BORDER, 1f, dp(17)));
        UiKit.applySoftShadow(searchCapsule, dp(17), dp(6));
        floatingTop.addView(searchCapsule, new LinearLayout.LayoutParams(-1, dp(50)));

        FrameLayout backBtn = new FrameLayout(this);
        KIconView backIcon = new KIconView(this, KIconView.Type.BACK, MAP_INK);
        backBtn.addView(backIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(backBtn, 0.92f, this::finish, null);
        searchCapsule.addView(backBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

        View sep = new View(this);
        sep.setBackgroundColor(MAP_BORDER);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(1, dp(18));
        sepLp.leftMargin = dp(2);
        sepLp.rightMargin = dp(10);
        searchCapsule.addView(sep, sepLp);

        searchInput = new EditText(this);
        searchInput.setId(R.id.map_search_input);
        searchInput.setHint("搜索地点、小区、大厦…");
        searchInput.setHintTextColor(0xFF948A80);
        searchInput.setTextColor(MAP_INK);
        searchInput.setTextSize(14.5f);
        searchInput.setSingleLine(true);
        searchInput.setGravity(Gravity.CENTER_VERTICAL);
        searchInput.setPadding(0, 0, 0, 0);
        searchInput.setBackground(null);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchCapsule.addView(searchInput, new LinearLayout.LayoutParams(0, -1, 1f));

        final FrameLayout clearInputBtn = new FrameLayout(this);
        clearInputBtn.setVisibility(View.GONE);
        KIconView clearIcon = new KIconView(this, KIconView.Type.CLOSE, MAP_SUB);
        clearInputBtn.addView(clearIcon, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        UiKit.bindPressScale(clearInputBtn, 0.90f, () -> searchInput.setText(""), null);
        searchCapsule.addView(clearInputBtn, new LinearLayout.LayoutParams(dp(28), dp(28)));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                clearInputBtn.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
            }
        });

        searchBtn = new FrameLayout(this);
        searchBtn.setId(R.id.map_search_btn);
        searchBtn.setContentDescription("搜索");
        searchBtn.setMinimumWidth(dp(58));
        searchBtn.setPadding(dp(14), 0, dp(14), 0);
        searchBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(12)));

        searchBtnLabel = new TextView(this);
        searchBtnLabel.setText("搜索");
        searchBtnLabel.setTextSize(13f);
        searchBtnLabel.setTypeface(null, Typeface.BOLD);
        searchBtnLabel.setTextColor(Color.WHITE);
        searchBtnLabel.setGravity(Gravity.CENTER);
        searchBtn.addView(searchBtnLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        searchBtnSpinner = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        searchBtnSpinner.setIndeterminate(true);
        searchBtnSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        searchBtnSpinner.setVisibility(View.GONE);
        searchBtn.addView(searchBtnSpinner, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));

        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(-2, dp(38));
        sbLp.leftMargin = dp(4);
        searchCapsule.addView(searchBtn, sbLp);

        UiKit.bindPressScale(searchBtn, 0.95f, this::performSearch, null);
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch();
                return true;
            }
            return false;
        });

        // Subtle Floating Map Layer Pill
        mapBadge = new TextView(this);
        mapBadge.setText("高德标准图 · 双指无级缩放");
        mapBadge.setTextSize(11);
        mapBadge.setTypeface(null, Typeface.BOLD);
        mapBadge.setTextColor(MAP_INK);
        mapBadge.setPadding(dp(10), dp(4.5f), dp(10), dp(4.5f));
        mapBadge.setBackground(UiKit.squircleBorder(MAP_FLOAT_BG, MAP_BORDER, 1f, dp(10)));
        UiKit.applySoftShadow(mapBadge, dp(10), dp(3));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.topMargin = dp(8);
        floatingTop.addView(mapBadge, badgeLp);

        // Floating Right-Side Vector Tool Stack
        final LinearLayout mapTools = new LinearLayout(this);
        mapTools.setOrientation(LinearLayout.VERTICAL);
        mapTools.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams toolsLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        toolsLp.setMargins(0, dp(68), dp(14), 0);
        mapContainer.addView(mapTools, toolsLp);

        LinearLayout zoomGroup = new LinearLayout(this);
        zoomGroup.setOrientation(LinearLayout.VERTICAL);
        zoomGroup.setBackground(UiKit.squircleBorder(MAP_FLOAT_BG, MAP_BORDER, 1f, dp(14)));
        UiKit.applySoftShadow(zoomGroup, dp(14), dp(5));
        mapTools.addView(zoomGroup, new LinearLayout.LayoutParams(dp(42), -2));

        FrameLayout layerBtn = createIconToolCell(KIconView.Type.LAYERS, () -> {
            mapView.cycleLayer();
            mapBadge.setText(mapView.getLayerLabel() + " · 拖动选点");
        });
        zoomGroup.addView(layerBtn, new LinearLayout.LayoutParams(-1, dp(40)));
        zoomGroup.addView(makeToolDivider(), new LinearLayout.LayoutParams(-1, 1));

        FrameLayout zoomInBtn = createIconToolCell(KIconView.Type.PLUS, () -> mapView.stepZoom(1, true));
        zoomGroup.addView(zoomInBtn, new LinearLayout.LayoutParams(-1, dp(40)));
        zoomGroup.addView(makeToolDivider(), new LinearLayout.LayoutParams(-1, 1));

        FrameLayout zoomOutBtn = createIconToolCell(KIconView.Type.MINUS, () -> mapView.stepZoom(-1, true));
        zoomGroup.addView(zoomOutBtn, new LinearLayout.LayoutParams(-1, dp(40)));

        FrameLayout myLocBtn = createFloatingToolButton(KIconView.Type.TARGET, this::locateRealDevicePosition);
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        mlLp.topMargin = dp(8);
        mapTools.addView(myLocBtn, mlLp);

        FrameLayout coordBtn = createFloatingToolButton(KIconView.Type.COMPASS, this::showManualCoordinateSheet);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        cbLp.topMargin = dp(8);
        mapTools.addView(coordBtn, cbLp);

        // 2. Smooth Warm Oatmeal Top-Squircle Bottom Sheet
        final LinearLayout bottomSheet = new LinearLayout(this);
        bottomSheet.setOrientation(LinearLayout.VERTICAL);
        bottomSheet.setBackground(UiKit.topSquircle(MAP_SHEET_BG, dp(24)));
        bottomSheet.setElevation(dp(10));
        bottomSheet.setPadding(dp(18), dp(10), dp(18), dp(16));
        LinearLayout.LayoutParams sheetLp = new LinearLayout.LayoutParams(-1, -2);
        sheetLp.topMargin = -dp(16);
        root.addView(bottomSheet, sheetLp);

        // Grabber Bar
        View grabber = new View(this);
        grabber.setBackground(UiKit.squircle(UiKit.isDark() ? 0xFF3A4056 : 0xFFD5D9E4, dp(2)));
        LinearLayout.LayoutParams grabLp = new LinearLayout.LayoutParams(dp(36), dp(4));
        grabLp.gravity = Gravity.CENTER_HORIZONTAL;
        grabLp.bottomMargin = dp(10);
        bottomSheet.addView(grabber, grabLp);

        // Horizontal Quick Chips (Real Location + Favorites Manager + Saved Places)
        HorizontalScrollView favScroll = new HorizontalScrollView(this);
        favScroll.setHorizontalScrollBarEnabled(false);
        favoritesRow = new LinearLayout(this);
        favoritesRow.setOrientation(LinearLayout.HORIZONTAL);
        favoritesRow.setGravity(Gravity.CENTER_VERTICAL);
        favScroll.addView(favoritesRow);
        bottomSheet.addView(favScroll, new LinearLayout.LayoutParams(-1, -2));

        // Collapsible Search Results Drawer
        resultsHeaderRow = new LinearLayout(this);
        resultsHeaderRow.setId(R.id.map_results_toggle);
        resultsHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        resultsHeaderRow.setMinimumHeight(dp(44));
        resultsHeaderRow.setPadding(dp(2), dp(4), dp(2), dp(4));
        resultsHeaderRow.setVisibility(View.GONE);

        resultsTitleView = new TextView(this);
        resultsTitleView.setTextSize(12);
        resultsTitleView.setTypeface(null, Typeface.BOLD);
        resultsTitleView.setTextColor(MAP_SUB);
        resultsHeaderRow.addView(resultsTitleView, new LinearLayout.LayoutParams(0, -2, 1f));

        resultsToggleButton = new LinearLayout(this);
        resultsToggleButton.setGravity(Gravity.CENTER);
        resultsToggleButton.setPadding(dp(8), 0, dp(4), 0);
        resultsToggleView = new TextView(this);
        resultsToggleView.setTextSize(12);
        resultsToggleView.setTypeface(null, Typeface.BOLD);
        resultsToggleView.setSingleLine(true);
        resultsToggleButton.addView(resultsToggleView);
        resultsToggleIcon = new KIconView(this, KIconView.Type.CHEVRON_DOWN, MAP_ROSE_TEXT);
        LinearLayout.LayoutParams toggleIconLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        toggleIconLp.leftMargin = dp(4);
        resultsToggleButton.addView(resultsToggleIcon, toggleIconLp);
        updateResultsToggle();
        UiKit.bindPressScale(resultsHeaderRow, 0.98f, () -> setResultsExpanded(!resultsExpanded), null);
        resultsHeaderRow.addView(resultsToggleButton, new LinearLayout.LayoutParams(-2, dp(32)));
        bottomSheet.addView(resultsHeaderRow, new LinearLayout.LayoutParams(-1, -2));

        resultsListView = new ListView(this);
        resultsListView.setId(R.id.map_results_list);
        resultsListView.setDivider(null);
        resultsListView.setDividerHeight(dp(6));
        resultsListView.setVerticalScrollBarEnabled(false);
        resultsListView.setSelector(android.R.color.transparent);
        resultsListView.setVisibility(View.GONE);
        resultsAdapter = new SearchResultAdapter();
        resultsListView.setAdapter(resultsAdapter);
        resultsListView.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB) -> {
            if (r-l != oldR-oldL) updateResultsHeight();
        });
        resultsListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= searchResults.size()) return;
            selectSearchResult(position);
            setResultsExpanded(false);
        });
        bottomSheet.addView(resultsListView, new LinearLayout.LayoutParams(-1, 0));

        // Selected Location Card
        LinearLayout summaryCard = new LinearLayout(this);
        summaryCard.setOrientation(LinearLayout.VERTICAL);
        summaryCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        summaryCard.setBackground(UiKit.squircleBorder(MAP_CARD_BG, MAP_BORDER, 1f, dp(16)));
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(-1, -2);
        sumLp.topMargin = dp(10);
        bottomSheet.addView(summaryCard, sumLp);

        LinearLayout sumTop = new LinearLayout(this);
        sumTop.setGravity(Gravity.CENTER_VERTICAL);

        selectedTitleView = new TextView(this);
        selectedTitleView.setTextSize(15.5f);
        selectedTitleView.setTypeface(null, Typeface.BOLD);
        selectedTitleView.setTextColor(MAP_INK);
        selectedTitleView.setMaxLines(1);
        selectedTitleView.setEllipsize(TextUtils.TruncateAt.END);
        sumTop.addView(selectedTitleView, new LinearLayout.LayoutParams(0, -2, 1f));

        selectedFavChip = new LinearLayout(this);
        selectedFavChip.setOrientation(LinearLayout.HORIZONTAL);
        selectedFavChip.setGravity(Gravity.CENTER_VERTICAL);
        selectedFavChip.setPadding(dp(10), dp(5), dp(10), dp(5));

        selectedFavIcon = new KIconView(this, KIconView.Type.HEART, UiKit.ROSE);
        LinearLayout.LayoutParams sfIcoLp = new LinearLayout.LayoutParams(dp(13), dp(13));
        sfIcoLp.rightMargin = dp(4);
        selectedFavChip.addView(selectedFavIcon, sfIcoLp);

        selectedFavText = new TextView(this);
        selectedFavText.setTextSize(11.5f);
        selectedFavText.setTypeface(null, Typeface.BOLD);
        selectedFavChip.addView(selectedFavText);

        UiKit.bindPressScale(selectedFavChip, 0.94f, this::toggleCurrentFavorite, null);
        LinearLayout.LayoutParams sfcLp = new LinearLayout.LayoutParams(-2, -2);
        sfcLp.leftMargin = dp(8);
        sumTop.addView(selectedFavChip, sfcLp);
        summaryCard.addView(sumTop);

        selectedAddrView = new TextView(this);
        selectedAddrView.setTextSize(12);
        selectedAddrView.setTextColor(MAP_SUB);
        selectedAddrView.setMaxLines(1);
        selectedAddrView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams addrLp = new LinearLayout.LayoutParams(-1, -2);
        addrLp.topMargin = dp(3);
        summaryCard.addView(selectedAddrView, addrLp);

        selectedCoordView = new TextView(this);
        selectedCoordView.setTextSize(10.5f);
        selectedCoordView.setTextColor(0xFF948A80);
        LinearLayout.LayoutParams coordLp = new LinearLayout.LayoutParams(-1, -2);
        coordLp.topMargin = dp(3);
        summaryCard.addView(selectedCoordView, coordLp);

        // Primary Confirm Button
        confirmBtn = new Button(this);
        confirmBtn.setId(R.id.map_confirm_btn);
        confirmBtn.setAllCaps(false);
        confirmBtn.setStateListAnimator(null);
        confirmBtn.setTextSize(15.5f);
        confirmBtn.setTypeface(null, Typeface.BOLD);
        confirmBtn.setTextColor(Color.WHITE);
        confirmBtn.setBackground(UiKit.squircle(UiKit.ROSE, dp(16)));
        confirmBtn.setText(isAddFavoriteMode
                ? "添加到收藏地址"
                : (isGlobalTarget ? "确认使用此位置" : ("确认定位 · " + targetAppLabel)));
        LinearLayout.LayoutParams confirmLp = new LinearLayout.LayoutParams(-1, dp(50));
        confirmLp.topMargin = dp(12);
        bottomSheet.addView(confirmBtn, confirmLp);
        UiKit.bindPressScale(confirmBtn, 0.97f, this::applySelectedLocationAndFinish, null);

        // Window Insets Handling (Status bar top margin on floating bar + nav bar/IME padding on sheet)
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                floatingTop.setPadding(dp(14), sys.top + dp(10), dp(14), 0);
                FrameLayout.LayoutParams tLp = (FrameLayout.LayoutParams) mapTools.getLayoutParams();
                tLp.topMargin = sys.top + dp(68);
                mapTools.setLayoutParams(tLp);
                int bottomInset = Math.max(sys.bottom, ime.bottom);
                bottomSheet.setPadding(dp(18), dp(10), dp(18), bottomInset + dp(14));
                return insets;
            });
        } else {
            int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
            int sbH = resId > 0 ? getResources().getDimensionPixelSize(resId) : dp(24);
            floatingTop.setPadding(dp(14), sbH + dp(10), dp(14), 0);
            toolsLp.topMargin = sbH + dp(68);
        }

        setContentView(root);

        mapView.setListener(new GaodeMapView.Listener() {
            @Override
            public void onCenterMoved(GeoPoint wgsCenter, boolean userGesture) {
                selectedPoint = wgsCenter;
                if (userGesture) {
                    highlightedResultIndex = -1;
                    resultsAdapter.notifyDataSetChanged();
                    selectedName = "地图选点";
                }
                refreshSummaryCard();
            }

            @Override
            public void onMapIdle(GeoPoint wgsCenter) {
                selectedPoint = wgsCenter;
                triggerReverseGeocode(wgsCenter);
            }

            @Override
            public void onTileStateChanged(boolean ok, String layerLabel) {
                mapBadge.setText(ok ? (layerLabel + " · 拖动微调") : (layerLabel + " · 可切换图层"));
            }
        });

        initStartingPosition();
        renderFavoriteChips();
    }

    private FrameLayout createIconToolCell(KIconView.Type iconType, Runnable onClick) {
        FrameLayout cell = new FrameLayout(this);
        KIconView ico = new KIconView(this, iconType, MAP_INK);
        cell.addView(ico, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(cell, 0.90f, onClick, null);
        return cell;
    }

    private FrameLayout createFloatingToolButton(KIconView.Type iconType, Runnable onClick) {
        FrameLayout btn = new FrameLayout(this);
        btn.setBackground(UiKit.squircleBorder(MAP_FLOAT_BG, MAP_BORDER, 1f, dp(14)));
        UiKit.applySoftShadow(btn, dp(14), dp(5));
        KIconView ico = new KIconView(this, iconType, MAP_INK);
        btn.addView(ico, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.bindPressScale(btn, 0.92f, onClick, null);
        return btn;
    }

    private View makeToolDivider() {
        View v = new View(this);
        v.setBackgroundColor(MAP_BORDER);
        return v;
    }

    private void initStartingPosition() {
        AppLocationStore.LocationConfig existing = isGlobalTarget
                ? AppLocationStore.getGlobalConfig(this)
                : AppLocationStore.getAppConfig(this, targetPackage, targetUserId);
        AppLocationStore.LocationConfig global = AppLocationStore.getGlobalConfig(this);

        if (existing.point != null) {
            selectedPoint = existing.point;
            selectedName = !existing.name.isEmpty() ? existing.name : "当前已设位置";
            selectedAddress = !existing.address.isEmpty() ? existing.address : "拖动地图可微调";
            mapView.setCenterWgs84(selectedPoint, 16, false);
        } else if (global.point != null) {
            selectedPoint = global.point;
            selectedName = !global.name.isEmpty() ? global.name : "默认位置";
            selectedAddress = !global.address.isEmpty() ? global.address : "拖动地图或搜索地点";
            mapView.setCenterWgs84(selectedPoint, 16, false);
        } else {
            mapView.setCenterWgs84(selectedPoint, 16, false);
        }
        refreshSummaryCard();
        String initialQuery = getIntent() != null ? getIntent().getStringExtra("query") : null;
        if (!TextUtils.isEmpty(initialQuery) && searchInput != null) {
            searchInput.setText(initialQuery);
            mainHandler.postDelayed(this::performSearch, 200);
        }
    }

    private void refreshSummaryCard() {
        selectedTitleView.setText(selectedName);
        selectedAddrView.setText(TextUtils.isEmpty(selectedAddress) ? "拖动地图中心对准目标位置" : selectedAddress);
        selectedCoordView.setText("高德 " + selectedPoint.formatGcj02Exact()
                + "  ·  WGS84 " + selectedPoint.formatExact());

        boolean isFav = AppLocationStore.isFavorite(this, selectedPoint, selectedName);
        selectedFavIcon.setIcon(
                isFav ? KIconView.Type.HEART_FILLED : KIconView.Type.HEART,
                isFav ? Color.WHITE : MAP_ROSE_TEXT);
        selectedFavText.setText(isFav ? "已收藏" : "收藏");
        selectedFavText.setTextColor(isFav ? Color.WHITE : MAP_ROSE_TEXT);
        selectedFavChip.setBackground(UiKit.squircle(isFav ? UiKit.ROSE : MAP_ROSE_SOFT, dp(10)));
    }

    private void toggleCurrentFavorite() {
        boolean isFav = AppLocationStore.isFavorite(this, selectedPoint, selectedName);
        if (isFav) {
            AppLocationStore.removeFavoriteByPointOrName(this, selectedPoint, selectedName);
            renderFavoriteChips();
            refreshSummaryCard();
            if (resultsAdapter != null) resultsAdapter.notifyDataSetChanged();
            Toast.makeText(this, "已取消收藏", Toast.LENGTH_SHORT).show();
            return;
        }

        KSheet sheet = new KSheet(this, "收藏当前地点", selectedAddress, false);
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        String suggested = "地图选点".equals(selectedName) ? "" : selectedName;
        input.setText(suggested);
        input.setSelection(input.getText().length());
        input.setHint("备注名称（如：学校 / 公司）");
        input.setHintTextColor(MAP_SUB);
        input.setTextColor(MAP_INK);
        input.setTextSize(15);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(UiKit.squircleBorder(MAP_CARD_BG, MAP_BORDER, 1f, dp(14)));
        sheet.getBody().addView(input, new LinearLayout.LayoutParams(-1, -2));

        sheet.addPrimaryButton("保存收藏", () -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) name = selectedName;
            selectedName = name;
            AppLocationStore.addFavorite(this, name, selectedAddress, selectedPoint);
            renderFavoriteChips();
            refreshSummaryCard();
            if (resultsAdapter != null) resultsAdapter.notifyDataSetChanged();
            Toast.makeText(this, "已收藏「" + name + "」", Toast.LENGTH_SHORT).show();
        });
        sheet.show();
    }

    private void showFavoritesManagerSheet() {
        final List<AppLocationStore.SavedPlace> favs = AppLocationStore.getFavorites(this);
        if (favs.isEmpty()) {
            Toast.makeText(this, "暂无收藏，选好地点后点击「收藏」即可添加", Toast.LENGTH_SHORT).show();
            return;
        }
        KSheet sheet = new KSheet(this, "收藏地址", "点击预览或管理常用地点", false);
        for (int i = 0; i < favs.size(); i++) {
            final int idx = i;
            final AppLocationStore.SavedPlace sp = favs.get(i);
            sheet.addOption(KIconView.Type.HEART_FILLED, sp.name, sp.address, false,
                    () -> showSingleFavoriteActionsSheet(idx, sp));
        }
        sheet.show();
    }

    private void showSingleFavoriteActionsSheet(final int index, final AppLocationStore.SavedPlace sp) {
        KSheet sheet = new KSheet(this, sp.name, sp.address, false);
        sheet.addOption(KIconView.Type.PIN_FILLED, "在地图上查看此位置", null, false, () -> {
            reverseSeq++;
            selectedPoint = sp.point;
            selectedName = sp.name;
            selectedAddress = sp.address;
            mapView.setCenterWgs84(sp.point, 17, false);
            refreshSummaryCard();
        });
        if (!isAddFavoriteMode) {
            sheet.addOption(KIconView.Type.CHECK, "直接应用此位置", null, false, () -> {
                selectedPoint = sp.point;
                selectedName = sp.name;
                selectedAddress = sp.address;
                applySelectedLocationAndFinish();
            });
        }
        sheet.addOption(KIconView.Type.EDIT, "修改备注名称", null, false, () -> {
            KSheet renameSheet = new KSheet(this, "修改备注名称", sp.address, false);
            final EditText edit = new EditText(this);
            edit.setSingleLine(true);
            edit.setText(sp.name);
            edit.setSelection(edit.getText().length());
            edit.setTextColor(MAP_INK);
            edit.setTextSize(15);
            edit.setPadding(dp(14), dp(12), dp(14), dp(12));
            edit.setBackground(UiKit.squircleBorder(MAP_CARD_BG, MAP_BORDER, 1f, dp(14)));
            renameSheet.getBody().addView(edit, new LinearLayout.LayoutParams(-1, -2));
            renameSheet.addPrimaryButton("保存", () -> {
                String n = edit.getText().toString().trim();
                if (!n.isEmpty()) {
                    AppLocationStore.renameFavorite(this, index, n);
                    renderFavoriteChips();
                    refreshSummaryCard();
                }
            });
            renameSheet.show();
        });
        sheet.addOption(KIconView.Type.TRASH, "删除此收藏", null, true, () -> {
            AppLocationStore.removeFavorite(this, index);
            renderFavoriteChips();
            refreshSummaryCard();
        });
        sheet.show();
    }

    private void performSearch() {
        String q = searchInput.getText().toString().trim();
        if (q.length() < 2) {
            Toast.makeText(this, "请输入至少 2 个字", Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard();
        if (activeSearchTask != null) {
            activeSearchTask.cancel(true);
        }
        setSearchLoading(true);
        mapBadge.setText("正在搜索「" + q + "」…");

        final int token = ++searchSeq;
        activeSearchTask = ioPool.submit(() -> {
            List<PlaceSearchService.PlaceItem> items;
            String err = null;
            try {
                items = PlaceSearchService.search(getApplicationContext(), q);
            } catch (Exception e) {
                items = Collections.emptyList();
                err = "网络较慢，请重试";
            }
            final List<PlaceSearchService.PlaceItem> finalItems = items;
            final String finalErr = err;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || token != searchSeq) return;
                setSearchLoading(false);
                searchResults.clear();
                searchResults.addAll(finalItems);

                if (searchResults.isEmpty()) {
                    resultsHeaderRow.setVisibility(View.GONE);
                    resultsListView.setVisibility(View.GONE);
                    String msg = finalErr != null ? finalErr : "未找到匹配地点，试试加上城市名";
                    mapBadge.setText(msg);
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    return;
                }

                resultsHeaderRow.setVisibility(View.VISIBLE);
                resultsTitleView.setText("搜索结果 (" + searchResults.size() + ")");
                setResultsExpanded(false);
                selectSearchResult(0);
            });
        });
    }

    private void setResultsExpanded(boolean expanded) {
        resultsExpanded = expanded && !searchResults.isEmpty();
        updateResultsHeight();
        resultsListView.setVisibility(resultsExpanded ? View.VISIBLE : View.GONE);
        updateResultsToggle();
        resultsHeaderRow.setContentDescription((resultsExpanded ? "收起" : "展开") + searchResults.size() + "个搜索候选地点");
        if (Build.VERSION.SDK_INT >= 30) {
            resultsHeaderRow.setStateDescription(resultsExpanded ? "候选已展开" : "候选已收起");
        }
    }

    private void updateResultsToggle() {
        resultsToggleView.setText(resultsExpanded ? "收起候选" : "展开候选");
        resultsToggleView.setTextColor(MAP_ROSE_TEXT);
        resultsToggleIcon.setIcon(KIconView.Type.CHEVRON_DOWN, MAP_ROSE_TEXT);
        resultsToggleIcon.animate().cancel();
        if (resultsToggleIcon.isLaidOut()) {
            resultsToggleIcon.animate().rotation(resultsExpanded ? 180f : 0f).setDuration(160).start();
        } else {
            resultsToggleIcon.setRotation(resultsExpanded ? 180f : 0f);
        }
    }

    private void updateResultsHeight() {
        if (resultsListView == null || resultsAdapter == null) return;
        int count = Math.min(3, resultsAdapter.getCount());
        int width = resultsListView.getWidth();
        if (width <= 0) width = getResources().getDisplayMetrics().widthPixels - dp(36);
        int height = resultsListView.getPaddingTop() + resultsListView.getPaddingBottom();
        for (int i=0; i<count; i++) {
            View row = resultsAdapter.getView(i, null, resultsListView);
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            height += row.getMeasuredHeight();
        }
        if (count > 1) height += (count-1) * resultsListView.getDividerHeight();
        ViewGroup.LayoutParams params = resultsListView.getLayoutParams();
        if (params != null && params.height != height) {
            params.height = height;
            resultsListView.setLayoutParams(params);
        }
    }

    private void setSearchLoading(boolean loading) {
        if (searchBtn == null) return;
        searchBtn.setEnabled(!loading);
        if (searchBtnLabel != null) {
            searchBtnLabel.setVisibility(loading ? View.GONE : View.VISIBLE);
        }
        if (searchBtnSpinner != null) {
            searchBtnSpinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        }
    }

    private void selectSearchResult(int index) {
        if (index < 0 || index >= searchResults.size()) return;
        highlightedResultIndex = index;
        PlaceSearchService.PlaceItem item = searchResults.get(index);
        selectedPoint = item.point;
        selectedName = item.name;
        selectedAddress = item.address;
        reverseSeq++;
        mapView.setCenterWgs84(item.point, 17, false);
        refreshSummaryCard();
        resultsAdapter.notifyDataSetChanged();
        mapBadge.setText("已定位：" + item.name);
    }

    private void triggerReverseGeocode(final GeoPoint pt) {
        if (activeReverseTask != null) {
            activeReverseTask.cancel(true);
        }
        final int token = ++reverseSeq;
        activeReverseTask = ioPool.submit(() -> {
            PlaceSearchService.PlaceItem resolved = PlaceSearchService.reverseGeocode(getApplicationContext(), pt);
            if (resolved == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || token != reverseSeq) return;
                selectedName = resolved.name;
                selectedAddress = resolved.address;
                refreshSummaryCard();
            });
        });
    }

    private void renderFavoriteChips() {
        favoritesRow.removeAllViews();
        List<AppLocationStore.SavedPlace> favs = AppLocationStore.getFavorites(this);

        // 1. Restore Real Location quick chip (when editing an app)
        if (!isGlobalTarget) {
            LinearLayout realChip = buildActionChip(
                    KIconView.Type.TARGET, MAP_SUB,
                    "恢复真实位置", MAP_INK, MAP_CARD_BG);
            realChip.setId(R.id.map_disable_btn);
            UiKit.bindPressScale(realChip, 0.95f, this::restoreRealLocationAndFinish, null);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-2, -2);
            rLp.rightMargin = dp(7);
            favoritesRow.addView(realChip, rLp);
        }

        // 2. Favorites Manager chip
        LinearLayout mgrChip = buildActionChip(
                favs.isEmpty() ? KIconView.Type.HEART : KIconView.Type.HEART_FILLED,
                MAP_ROSE_TEXT,
                favs.isEmpty() ? "收藏夹" : ("收藏夹 " + favs.size()),
                MAP_ROSE_TEXT,
                MAP_ROSE_SOFT);
        UiKit.bindPressScale(mgrChip, 0.95f, this::showFavoritesManagerSheet, null);
        favoritesRow.addView(mgrChip, new LinearLayout.LayoutParams(-2, -2));

        // 3. Saved Place 1-tap chips
        for (int i = 0; i < favs.size(); i++) {
            final int idx = i;
            final AppLocationStore.SavedPlace sp = favs.get(i);
            LinearLayout chip = buildActionChip(
                    KIconView.Type.PIN_FILLED, UiKit.ROSE,
                    sp.name, MAP_INK, MAP_CARD_BG);
            UiKit.bindPressScale(chip, 0.95f, () -> {
                reverseSeq++;
                selectedPoint = sp.point;
                selectedName = sp.name;
                selectedAddress = sp.address;
                mapView.setCenterWgs84(sp.point, 17, false);
                refreshSummaryCard();
                mapBadge.setText("收藏：" + sp.name);
            }, () -> showSingleFavoriteActionsSheet(idx, sp));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = dp(7);
            favoritesRow.addView(chip, lp);
        }
    }

    private LinearLayout buildActionChip(KIconView.Type icon, int iconColor,
                                         String text, int textColor, int bgColor) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(11), dp(6), dp(11), dp(6));
        chip.setBackground(UiKit.squircle(bgColor, dp(12)));

        KIconView ico = new KIconView(this, icon, iconColor);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(13), dp(13));
        iLp.rightMargin = dp(5);
        chip.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(textColor);
        tv.setMaxLines(1);
        chip.addView(tv);
        return chip;
    }

    private void showManualCoordinateSheet() {
        KSheet sheet = new KSheet(this, "手动输入经纬度", "支持高德坐标（GCJ-02）与标准 GPS（WGS-84）互转", false);
        LinearLayout body = sheet.getBody();

        final boolean[] isGcj = new boolean[]{true};

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        seg.setBackground(UiKit.squircle(MAP_CHIP_BG, dp(11)));
        body.addView(seg, new LinearLayout.LayoutParams(-1, dp(36)));

        final TextView tabGcj = new TextView(this);
        tabGcj.setText("高德 GCJ-02");
        tabGcj.setTextSize(12.5f);
        tabGcj.setGravity(Gravity.CENTER);

        final TextView tabWgs = new TextView(this);
        tabWgs.setText("GPS WGS-84");
        tabWgs.setTextSize(12.5f);
        tabWgs.setGravity(Gravity.CENTER);

        seg.addView(tabGcj, new LinearLayout.LayoutParams(0, -1, 1f));
        seg.addView(tabWgs, new LinearLayout.LayoutParams(0, -1, 1f));

        double[] gcj = selectedPoint.toGcj02();
        final EditText latEdit = new EditText(this);
        latEdit.setHint("纬度 (-90 ~ 90)");
        latEdit.setHintTextColor(MAP_SUB);
        latEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        latEdit.setText(String.format(Locale.US, "%.6f", gcj[0]));
        latEdit.setTextSize(14.5f);
        latEdit.setTextColor(MAP_INK);
        latEdit.setPadding(dp(14), dp(11), dp(14), dp(11));
        latEdit.setBackground(UiKit.squircleBorder(MAP_CARD_BG, MAP_BORDER, 1f, dp(13)));
        LinearLayout.LayoutParams latLp = new LinearLayout.LayoutParams(-1, -2);
        latLp.topMargin = dp(10);
        body.addView(latEdit, latLp);

        final EditText lonEdit = new EditText(this);
        lonEdit.setHint("经度 (-180 ~ 180)");
        lonEdit.setHintTextColor(MAP_SUB);
        lonEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        lonEdit.setText(String.format(Locale.US, "%.6f", gcj[1]));
        lonEdit.setTextSize(14.5f);
        lonEdit.setTextColor(MAP_INK);
        lonEdit.setPadding(dp(14), dp(11), dp(14), dp(11));
        lonEdit.setBackground(UiKit.squircleBorder(MAP_CARD_BG, MAP_BORDER, 1f, dp(13)));
        LinearLayout.LayoutParams lonLp = new LinearLayout.LayoutParams(-1, -2);
        lonLp.topMargin = dp(8);
        body.addView(lonEdit, lonLp);

        final Runnable updateTabs = () -> {
            tabGcj.setTypeface(null, isGcj[0] ? Typeface.BOLD : Typeface.NORMAL);
            tabGcj.setTextColor(isGcj[0] ? MAP_INK : MAP_SUB);
            tabGcj.setBackground(isGcj[0] ? UiKit.squircle(MAP_SHEET_BG, dp(8.5f)) : null);

            tabWgs.setTypeface(null, !isGcj[0] ? Typeface.BOLD : Typeface.NORMAL);
            tabWgs.setTextColor(!isGcj[0] ? MAP_INK : MAP_SUB);
            tabWgs.setBackground(!isGcj[0] ? UiKit.squircle(MAP_SHEET_BG, dp(8.5f)) : null);
        };
        updateTabs.run();

        tabGcj.setOnClickListener(v -> {
            if (!isGcj[0]) {
                isGcj[0] = true;
                double[] cur = selectedPoint.toGcj02();
                latEdit.setText(String.format(Locale.US, "%.6f", cur[0]));
                lonEdit.setText(String.format(Locale.US, "%.6f", cur[1]));
                updateTabs.run();
            }
        });
        tabWgs.setOnClickListener(v -> {
            if (isGcj[0]) {
                isGcj[0] = false;
                latEdit.setText(String.format(Locale.US, "%.6f", selectedPoint.latitude));
                lonEdit.setText(String.format(Locale.US, "%.6f", selectedPoint.longitude));
                updateTabs.run();
            }
        });

        sheet.addPrimaryButton("跳转定位", () -> {
            try {
                GeoPoint raw = GeoPoint.parse(latEdit.getText().toString(), lonEdit.getText().toString());
                GeoPoint wgs = isGcj[0] ? GeoPoint.fromGcj02(raw.latitude, raw.longitude) : raw;
                reverseSeq++;
                selectedPoint = wgs;
                selectedName = "手动坐标点";
                selectedAddress = isGcj[0] ? ("高德 " + raw.formatExact()) : ("WGS-84 " + raw.formatExact());
                mapView.setCenterWgs84(wgs, 17, true);
                refreshSummaryCard();
            } catch (IllegalArgumentException e) {
                Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        sheet.show();
    }

    @SuppressWarnings("deprecation")
    private void locateRealDevicePosition() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 88);
            return;
        }
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused"}) {
            try {
                Location last = lm.getLastKnownLocation(p);
                if (last != null && !last.isFromMockProvider()) {
                    if (best == null || last.getTime() > best.getTime()) best = last;
                }
            } catch (Throwable ignored) {
            }
        }
        if (best != null) {
            GeoPoint realPt = new GeoPoint(best.getLatitude(), best.getLongitude());
            selectedPoint = realPt;
            selectedName = "当前真实位置";
            selectedAddress = "手机实时定位";
            mapView.setCenterWgs84(realPt, 17, true);
            refreshSummaryCard();
            return;
        }
        mapBadge.setText("正在获取手机定位…");
        if (realLocListener != null) return;
        realLocListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                if (location != null && !location.isFromMockProvider()) {
                    stopRealLocUpdates();
                    GeoPoint pt = new GeoPoint(location.getLatitude(), location.getLongitude());
                    selectedPoint = pt;
                    selectedName = "当前真实位置";
                    mapView.setCenterWgs84(pt, 17, true);
                    refreshSummaryCard();
                }
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {}
        };
        try {
            for (String p : new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER}) {
                if (lm.isProviderEnabled(p)) {
                    lm.requestLocationUpdates(p, 1000, 0, realLocListener, Looper.getMainLooper());
                }
            }
            mainHandler.postDelayed(this::stopRealLocUpdates, 8000);
        } catch (Throwable ignored) {
            stopRealLocUpdates();
        }
    }

    private void stopRealLocUpdates() {
        if (realLocListener != null) {
            try {
                LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) lm.removeUpdates(realLocListener);
            } catch (Throwable ignored) {
            }
            realLocListener = null;
        }
    }

    private void applySelectedLocationAndFinish() {
        String cleanName = selectedName.trim();
        if (cleanName.isEmpty()) cleanName = selectedPoint.formatShort();

        if (isAddFavoriteMode) {
            AppLocationStore.addFavorite(this, cleanName, selectedAddress, selectedPoint);
            Toast.makeText(this, "已添加到收藏：「" + cleanName + "」", Toast.LENGTH_SHORT).show();
        } else if (isGlobalTarget) {
            AppLocationStore.setGlobalLocation(this, selectedPoint, cleanName, selectedAddress);
            AppLocationStore.syncAll(this);
            Toast.makeText(this, "已设为默认位置：" + cleanName, Toast.LENGTH_SHORT).show();
        } else {
            AppLocationStore.setAppCustomLocation(
                    this, targetPackage, targetUserId, selectedPoint, cleanName, selectedAddress);
            Toast.makeText(this, "已定位至：" + cleanName, Toast.LENGTH_SHORT).show();
        }
        Intent res = new Intent();
        res.putExtra("latitude", selectedPoint.latitude);
        res.putExtra("longitude", selectedPoint.longitude);
        res.putExtra("name", cleanName);
        setResult(RESULT_OK, res);
        finish();
    }

    private void restoreRealLocationAndFinish() {
        if (isGlobalTarget) {
            AppLocationStore.clearGlobalLocation(this);
        } else {
            AppLocationStore.setAppRealLocation(this, targetPackage, targetUserId);
            Toast.makeText(this, "已恢复真实位置", Toast.LENGTH_SHORT).show();
        }
        setResult(RESULT_OK);
        finish();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 88 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            locateRealDevicePosition();
        }
    }

    private final class SearchResultAdapter extends BaseAdapter {
        @Override public int getCount() { return searchResults.size(); }
        @Override public PlaceSearchService.PlaceItem getItem(int position) { return searchResults.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            ResultHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(LocationPickerActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(9), dp(10), dp(9));

                KIconView pin = new KIconView(LocationPickerActivity.this, KIconView.Type.PIN, UiKit.TEXT_2);
                LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(dp(16), dp(16));
                pinLp.rightMargin = dp(10);
                row.addView(pin, pinLp);

                LinearLayout textCol = new LinearLayout(LocationPickerActivity.this);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView title = new TextView(LocationPickerActivity.this);
                title.setTextSize(14);
                title.setTypeface(null, Typeface.BOLD);
                title.setMaxLines(1);
                title.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(title);

                TextView sub = new TextView(LocationPickerActivity.this);
                sub.setTextSize(11.5f);
                sub.setMaxLines(1);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(sub);
                row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

                FrameLayout favWrap = new FrameLayout(LocationPickerActivity.this);
                KIconView favIcon = new KIconView(LocationPickerActivity.this, KIconView.Type.HEART, UiKit.TEXT_2);
                favWrap.addView(favIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
                row.addView(favWrap, new LinearLayout.LayoutParams(dp(32), dp(32)));

                h = new ResultHolder(row, pin, title, sub, favWrap, favIcon);
                row.setTag(h);
                convertView = row;
            } else {
                h = (ResultHolder) convertView.getTag();
            }

            final PlaceSearchService.PlaceItem item = getItem(position);
            boolean active = position == highlightedResultIndex;
            boolean isFav = AppLocationStore.isFavorite(LocationPickerActivity.this, item.point, item.name);

            h.row.setBackground(UiKit.squircleBorder(
                    active ? MAP_ROSE_SOFT : MAP_CARD_BG,
                    active ? UiKit.ROSE : MAP_BORDER,
                    1f,
                    dp(13)));
            h.pin.setIcon(active ? KIconView.Type.PIN_FILLED : KIconView.Type.PIN,
                    active ? MAP_ROSE_TEXT : MAP_SUB);
            h.title.setText(item.name);
            h.title.setTextColor(active ? MAP_ROSE_TEXT : MAP_INK);
            h.sub.setText(item.address.isEmpty() ? item.point.formatGcj02Exact() : item.address);
            h.sub.setTextColor(MAP_SUB);

            h.favIcon.setIcon(
                    isFav ? KIconView.Type.HEART_FILLED : KIconView.Type.HEART,
                    isFav ? UiKit.ROSE : MAP_SUB);
            h.favWrap.setOnClickListener(v -> {
                if (AppLocationStore.isFavorite(LocationPickerActivity.this, item.point, item.name)) {
                    AppLocationStore.removeFavoriteByPointOrName(LocationPickerActivity.this, item.point, item.name);
                    Toast.makeText(LocationPickerActivity.this, "已取消收藏", Toast.LENGTH_SHORT).show();
                } else {
                    AppLocationStore.addFavorite(LocationPickerActivity.this, item.name, item.address, item.point);
                    Toast.makeText(LocationPickerActivity.this, "已收藏：" + item.name, Toast.LENGTH_SHORT).show();
                }
                renderFavoriteChips();
                refreshSummaryCard();
                notifyDataSetChanged();
            });
            return convertView;
        }
    }

    private static final class ResultHolder {
        final LinearLayout row;
        final KIconView pin;
        final TextView title;
        final TextView sub;
        final FrameLayout favWrap;
        final KIconView favIcon;

        ResultHolder(LinearLayout row, KIconView pin, TextView title, TextView sub,
                     FrameLayout favWrap, KIconView favIcon) {
            this.row = row;
            this.pin = pin;
            this.title = title;
            this.sub = sub;
            this.favWrap = favWrap;
            this.favIcon = favIcon;
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && searchInput != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        if (searchInput != null) searchInput.clearFocus();
    }

    @Override
    protected void onDestroy() {
        searchSeq++;
        reverseSeq++;
        stopRealLocUpdates();
        if (activeSearchTask != null) activeSearchTask.cancel(true);
        if (activeReverseTask != null) activeReverseTask.cancel(true);
        ioPool.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
