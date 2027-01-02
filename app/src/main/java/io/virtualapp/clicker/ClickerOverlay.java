package io.virtualapp.clicker;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import io.virtualapp.R;
import io.virtualapp.ui.KIconView;
import io.virtualapp.ui.UiKit;

/** Persistent click markers, a compact vertical icon bar, a half-docked entry and floating settings. */
final class ClickerOverlay {
    interface Listener {
        void start();
        void pause();
        void hide();
        void close();
        void pointMoved(int index, float x, float y);
        void addPoint();
        void removePoint(int index);
        void panelMoved(int x, int y);
        void insetsChanged(int left, int top, int right, int bottom);
    }

    private static final String WINDOW_TOKEN = "io.virtualapp.clicker.window";
    private static final int PANEL_WIDTH_DP = 56;
    private static final int PANEL_BUTTON_DP = 48;
    private static final int MARKER_SIZE_DP = 44;
    private static final int SETTINGS_FIELDS = 4;
    private final Context context;
    private final WindowManager manager;
    private final int windowType;
    private final ClickerStore store;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final String ownerToken = UUID.randomUUID().toString();
    private final ArrayDeque<Integer> retiredWindowIds = new ArrayDeque<>();
    private final ArrayDeque<String> retiredTokens = new ArrayDeque<>();
    private long nextWindow;
    private OwnedFrame bubble;
    private BubbleView bubbleGlyph;
    private OwnedFrame panel;
    private ControlButton start;
    private ControlButton addPoint;
    private ControlButton removePoint;
    private ControlButton settingsButton;
    private ControlButton foldButton;
    private ControlButton closeButton;
    private TextView countView;
    private final List<MarkerState> markers = new ArrayList<>();
    private final List<MarkerState> retiringMarkers = new ArrayList<>();
    private int selectedPoint;
    private int markerWindowTransitions;
    private OwnedFrame closeTarget;
    private TextView closeLabel;
    private WindowManager.LayoutParams bubbleParams;
    private WindowManager.LayoutParams panelParams;
    private ClickerAccessibilityService.Frame frame;
    private ClickerProfile profile;
    private boolean expanded;
    private int panelButtonDp = PANEL_BUTTON_DP;
    // Clamping for an IME is temporary; only a deliberate drag changes the saved anchor.
    private int preferredY;
    private Integer panelAnchorX;
    private Integer savedPanelX;
    private boolean rightEdge = true;
    private boolean clickThrough;
    private boolean dragging;
    private boolean pointDragging;
    private boolean running;
    private boolean inFlight;
    private boolean mayStart;
    private boolean mayResume;
    private long completedCount;
    private String stateText = "";
    private ValueAnimator dockAnimation;
    private ValueAnimator entryAnimation;
    private boolean transitioning;
    private long transitionGeneration;
    private Runnable pendingLongPress;

    // Floating settings window (kept non-focusable so the target keeps real focus and IME ownership).
    private boolean settingsOpen;
    private OwnedFrame settings;
    private WindowManager.LayoutParams settingsParams;
    private LinearLayout settingsEditor;
    private LinearLayout settingsProfiles;
    private LinearLayout settingsProfileList;
    private TextView settingsTitle;
    private TextView settingsProfileInfo;
    private TextView settingsError;
    private final TextView[] settingsValueViews = new TextView[SETTINGS_FIELDS];
    private final String[] settingsValues = new String[]{"1", "100", "0", "0"};
    private int settingsActiveField;
    private boolean settingsShowingProfiles;

    ClickerOverlay(Context context, ClickerStore store, Listener listener) {
        this(context, store, listener, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
    }

    ClickerOverlay(Context context, ClickerStore store, Listener listener, int windowType) {
        if (windowType != WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                && windowType != WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) throw new IllegalArgumentException("Unsupported overlay type");
        this.context = context;
        this.manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.windowType = windowType;
        this.store = store;
        this.listener = listener;
    }

    String ownerPrefix() { return "连点器:" + ownerToken + ":"; }

    boolean show(ClickerAccessibilityService.Frame frame, ClickerProfile profile, String message) {
        if ((bubble != null && bubble.getParent() == null) || (panel != null && panel.getParent() == null)
                || (settings != null && settings.getParent() == null)) hide();
        this.frame = frame;
        this.profile = profile;
        stateText = message;
        if (manager == null || frame.safe.right - frame.safe.left < dp(48) || frame.safe.bottom - frame.safe.top < dp(48)) return false;
        try {
            if (panel == null && bubble == null) {
                UiKit.syncTheme(context);
                int[] saved = store.panel(frame.width, frame.height, frame.rotation);
                rightEdge = saved == null || ClickerDock.rightSide(saved[0], dp(48), frame.safe);
                savedPanelX = saved == null ? null : saved[0];
                panelAnchorX = null;
                addBubble(saved == null ? Math.round(frame.safe.top) + dp(72) : saved[1]);
            }
            positionControls();
            if (expanded) resizePanelForSafeArea();
            if (settingsOpen) positionSettings();
            syncMarkers();
            applyState();
            return true;
        } catch (RuntimeException unavailable) { hide(); return false; }
    }

    void state(String message, boolean running, boolean inFlight, boolean mayStart, boolean mayResume, long completedCount) {
        this.stateText = message;
        this.running = running;
        this.inFlight = inFlight;
        this.mayStart = mayStart;
        this.mayResume = mayResume;
        this.completedCount = completedCount;
        boolean nextThrough = running || inFlight;
        if (clickThrough != nextThrough) {
            clickThrough = nextThrough;
            try {
                for (MarkerState marker : markers) {
                    marker.inputReady = false;
                    if (clickThrough) marker.layout.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                    else marker.layout.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                    manager.updateViewLayout(marker.root, marker.layout);
                    readyAfterDraw(marker);
                }
                for (MarkerState marker : retiringMarkers) {
                    marker.layout.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                    manager.updateViewLayout(marker.root, marker.layout);
                }
            } catch (RuntimeException unavailable) { hide(); return; }
        }
        applyState();
    }

    private boolean markerBusy() { return markerWindowTransitions > 0 || !retiringMarkers.isEmpty(); }

    private void applyState() {
        boolean panelUsable = expanded && !transitioning && !settingsOpen && !dragging && !pointDragging;
        if (countView != null) {
            countView.setText(Long.toString(completedCount));
            countView.setContentDescription(context.getString(R.string.kongye_clicker_completed_count, completedCount));
        }
        if (start != null) {
            start.setIcon(running ? KIconView.Type.PAUSE : KIconView.Type.PLAY_FILLED, true);
            start.setLabel(running ? R.string.kongye_clicker_pause
                    : (mayResume ? R.string.kongye_clicker_resume : R.string.kongye_clicker_start));
            boolean available = running || (!inFlight && mayStart);
            start.setControlEnabled(panelUsable && available);
        }
        boolean editable = panelUsable && !running && !inFlight && !markerBusy();
        if (addPoint != null) addPoint.setControlEnabled(editable && profile != null && profile.points.size() < ClickerProfile.MAX_POINTS);
        if (removePoint != null) removePoint.setControlEnabled(editable && profile != null && profile.points.size() > 1);
        if (settingsButton != null) settingsButton.setControlEnabled(expanded && !transitioning && !settingsOpen && !dragging && !pointDragging && !inFlight);
        if (foldButton != null) foldButton.setControlEnabled(expanded && !transitioning && !settingsOpen && !dragging);
        if (closeButton != null) closeButton.setControlEnabled(!transitioning && !dragging);
        for (MarkerState marker : markers) marker.glyph.setSelected(marker.index == selectedPoint, true);
        if (bubbleGlyph != null) { bubbleGlyph.busy = running; bubbleGlyph.invalidate(); }
        if (settingsOpen) updateSettingsTitle();
    }

    boolean isExpanded() { return expanded; }
    boolean visible() { return sized(panel) || sized(bubble); }
    private static boolean sized(View view) { return attached(view) && view.getWidth() > 0 && view.getHeight() > 0; }
    boolean ownsWindow(int id) { return id >= 0 && (ownsLiveWindow(id) || retiredWindowIds.contains(id)); }
    boolean ownsLiveWindow(int id) {
        if (id < 0) return false;
        if (id == windowId(bubble) || id == windowId(panel) || id == windowId(closeTarget) || id == windowId(settings)) return true;
        for (MarkerState marker : markers) if (id == windowId(marker.root)) return true;
        for (MarkerState marker : retiringMarkers) if (id == windowId(marker.root)) return true;
        return false;
    }
    boolean ownsWindow(AccessibilityWindowInfo window) { return ownsInfo(window, false); }
    boolean ownsLiveWindow(AccessibilityWindowInfo window) { return ownsInfo(window, true); }

    private boolean ownsInfo(AccessibilityWindowInfo window, boolean liveOnly) {
        if (window == null || window.getType() != ClickerWindowTypes.accessibilityCategory(windowType)) return false;
        // The title carries a private, per-instance token before accessibility nodes are ready.
        CharSequence title = window.getTitle();
        if (title != null && title.toString().startsWith(ownerPrefix())) {
            String token = title.toString().substring("连点器:".length());
            if (liveToken(token) || (!liveOnly && retiredTokens.contains(token))) return true;
        }
        if (liveOnly ? ownsLiveWindow(window.getId()) : ownsWindow(window.getId())) return true;
        AccessibilityNodeInfo root = null;
        try {
            root = window.getRoot();
            if (root == null || !context.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
            String token = root.getExtras().getString(WINDOW_TOKEN); // Own overlays only, never target text.
            return token != null && (liveToken(token) || (!liveOnly && retiredTokens.contains(token)));
        } catch (RuntimeException unavailable) { return false; }
        finally { if (root != null) root.recycle(); }
    }

    private boolean liveToken(String token) {
        if (matches(bubble, token) || matches(panel, token) || matches(closeTarget, token) || matches(settings, token)) return true;
        for (MarkerState marker : markers) if (matches(marker.root, token)) return true;
        for (MarkerState marker : retiringMarkers) if (matches(marker.root, token)) return true;
        return false;
    }
    private static boolean matches(OwnedFrame view, String token) { return view != null && view.getParent() != null && view.token.equals(token); }
    private static boolean attached(View view) { return view != null && view.isAttachedToWindow(); }

    ClickerGeometry.Bounds controlBounds() {
        // During replacement, the old root remains the touch target until the new root is laid out.
        OwnedFrame control = expanded ? (sized(panel) ? panel : bubble) : (sized(bubble) ? bubble : panel);
        if (!sized(control)) return null;
        int[] location = new int[2]; control.getLocationOnScreen(location);
        return new ClickerGeometry.Bounds(location[0], location[1], location[0] + control.getWidth(), location[1] + control.getHeight());
    }

    boolean markerAligned(ClickerProfile profile) {
        if (transitioning || pointDragging || markerBusy() || profile == null || markers.size() != profile.points.size() || markers.isEmpty()) return false;
        for (MarkerState marker : markers) {
            if (!sized(marker.root) || !marker.inputReady) return false;
            ClickerPoint point = profile.points.get(marker.index);
            int[] position = new int[2]; marker.root.getLocationOnScreen(position);
            if (Math.abs(position[0] + marker.root.getWidth() / 2f - point.x) > 1f
                    || Math.abs(position[1] + marker.root.getHeight() / 2f - point.y) > 1f) return false;
        }
        return true;
    }

    private void addBubble(int y) {
        expanded = false;
        preferredY = y;
        int size = dp(48);
        OwnedFrame previous = panel;
        if (previous != null) transitioning = true;
        bubble = owned("bubble");
        bubble.setAlpha(previous == null ? 1f : 0f);
        bubble.setClipChildren(true);
        bubble.setContentDescription(context.getString(R.string.kongye_clicker_bubble_description));
        bubbleGlyph = new BubbleView(context);
        bubbleGlyph.setTag("clicker-bubble");
        bubbleGlyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bubble.addView(bubbleGlyph, new FrameLayout.LayoutParams(size, size));
        bubbleParams = params(size, size, false, bubble);
        bubbleParams.x = ClickerDock.edgeX(rightEdge, size, frame.safe);
        bubbleParams.y = ClickerDock.keepY(y, size, frame.safe);
        setBubbleDocked(true);
        bindDrag(bubble, true);
        bubble.setOnClickListener(view -> expand());
        bubble.setOnLongClickListener(view -> { expand(); return true; });
        manager.addView(bubble, bubbleParams);
        OwnedFrame added = bubble;
        afterLayout(added, () -> {
            if (bubble != added || expanded) return;
            Runnable finish = () -> {
                if (bubble != added || expanded) return;
                removePanel();
                listener.panelMoved(bubbleParams.x, preferredY);
                positionControls(); applyState();
            };
            if (previous == null) finish.run(); else animateHandoff(added, previous, finish);
        });
    }

    private void setBubbleDocked(boolean docked) {
        if (bubbleGlyph == null) return;
        bubbleGlyph.half = docked;
        bubbleGlyph.right = rightEdge;
        bubbleGlyph.setTranslationX(docked ? (rightEdge ? 1f : -1f) * dp(24) : 0f);
        bubbleGlyph.invalidate();
    }

    private void expand() {
        if (frame == null || dragging || transitioning || expanded) return;
        listener.pause();
        stopDockAnimation();
        int y = bubbleParams == null ? Math.round(frame.safe.top) + dp(8) : preferredY;
        try {
            int width = Math.min(dp(PANEL_WIDTH_DP), (int) (frame.safe.right - frame.safe.left));
            if (width < dp(48)) return;
            int available = (int) (frame.safe.bottom - frame.safe.top);
            panelButtonDp = panelButtonDpFor(available);
            LinearLayout controls = buildPanel(panelButtonDp);
            controls.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int height = controls.getMeasuredHeight();
            if (height > available) return;
            int desiredX;
            if (panelAnchorX != null) desiredX = panelAnchorX;
            else if (savedPanelX != null && !isBubbleAnchor(savedPanelX)) desiredX = savedPanelX;
            else desiredX = defaultPanelX(width);
            int x = clamp(desiredX, (int) frame.safe.left, (int) frame.safe.right - width);
            panelAnchorX = x;
            panel = owned("controls");
            panel.setAlpha(0f);
            transitioning = true;
            panel.addView(controls, new FrameLayout.LayoutParams(-1, -1));
            panelParams = params(width, height, false, panel);
            panelParams.x = x;
            panelParams.y = panelY(y, width, height, x);
            expanded = true;
            manager.addView(panel, panelParams); // Do not remove the active entry before this exists.
            OwnedFrame added = panel;
            OwnedFrame previous = bubble;
            afterLayout(added, () -> {
                if (panel == added && expanded) animateHandoff(added, previous, () -> {
                    if (panel != added || !expanded) return;
                    removeBubble(); positionControls(); applyState();
                });
            });
            syncMarkers();
            applyState();
        } catch (RuntimeException unavailable) {
            cancelEntryAnimation(); removePanel(); expanded = false; applyState();
        }
    }

    private boolean isBubbleAnchor(int x) {
        return x == ClickerDock.edgeX(true, dp(48), frame.safe) || x == ClickerDock.edgeX(false, dp(48), frame.safe);
    }

    private int defaultPanelX(int width) {
        return rightEdge ? (int) frame.safe.right - width - dp(4) : (int) frame.safe.left + dp(4);
    }

    private int panelY(int preferred, int width, int height, int x) {
        ClickerProfile point = profile != null && profile.fitsDisplay(frame.width, frame.height, frame.rotation) ? profile : null;
        return ClickerDock.panelY(preferred, x, width, height, dp(8), frame.safe, point);
    }

    private void collapse() {
        if (!expanded || frame == null || transitioning) return;
        listener.pause();
        int y = panelParams == null ? Math.round(frame.safe.top) + dp(8) : preferredY;
        if (panelParams != null) rightEdge = ClickerDock.rightSide(panelParams.x, panelParams.width, frame.safe);
        try { addBubble(y); applyState(); } catch (RuntimeException unavailable) { hide(); }
    }

    private void animateHandoff(OwnedFrame incoming, OwnedFrame outgoing, Runnable finish) {
        cancelEntryAnimation();
        transitioning = true;
        final long generation = ++transitionGeneration;
        incoming.setPivotX(rightEdge ? incoming.getWidth() : 0f);
        incoming.setPivotY(Math.min(incoming.getHeight(), dp(24)));
        Runnable complete = () -> {
            if (generation != transitionGeneration || !attached(incoming)) return;
            entryAnimation = null; transitioning = false;
            resetPose(incoming);
            if (outgoing != null) outgoing.setAlpha(0f);
            finish.run(); applyState();
        };
        if (!ValueAnimator.areAnimatorsEnabled()) { complete.run(); return; }
        incoming.setAlpha(0f); incoming.setScaleX(0.94f); incoming.setScaleY(0.94f); incoming.setTranslationY(dp(8));
        if (outgoing != null) outgoing.setAlpha(1f);
        entryAnimation = ValueAnimator.ofFloat(0f, 1f);
        entryAnimation.setDuration(expanded ? 180L : 140L);
        entryAnimation.addUpdateListener(animation -> {
            if (generation != transitionGeneration || !attached(incoming)) return;
            float value = (Float) animation.getAnimatedValue();
            incoming.setAlpha(value); incoming.setScaleX(0.94f + 0.06f * value); incoming.setScaleY(0.94f + 0.06f * value);
            incoming.setTranslationY(dp(8) * (1f - value));
            if (outgoing != null) outgoing.setAlpha(1f - value);
        });
        entryAnimation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) { complete.run(); }
        });
        entryAnimation.start(); applyState();
    }

    private static void resetPose(View view) {
        if (view == null) return;
        view.setAlpha(1f); view.setScaleX(1f); view.setScaleY(1f); view.setTranslationY(0f);
    }

    private void cancelEntryAnimation() {
        transitionGeneration++;
        if (entryAnimation != null) {
            entryAnimation.removeAllListeners(); entryAnimation.removeAllUpdateListeners(); entryAnimation.cancel(); entryAnimation = null;
        }
        transitioning = false;
        resetPose(bubble); resetPose(panel);
    }

    private void positionControls() {
        if (dragging || transitioning || frame == null || dockAnimation != null) return;
        if (bubble != null && bubbleParams != null) {
            int x = ClickerDock.edgeX(rightEdge, dp(48), frame.safe);
            int y = ClickerDock.keepY(preferredY, dp(48), frame.safe);
            if (x != bubbleParams.x || y != bubbleParams.y) {
                bubbleParams.x = x; bubbleParams.y = y;
                try { manager.updateViewLayout(bubble, bubbleParams); } catch (RuntimeException unavailable) { hide(); }
            }
        }
        if (panel != null && panelParams != null) {
            int desired = panelAnchorX != null ? panelAnchorX : defaultPanelX(panelParams.width);
            int x = clamp(desired, (int) frame.safe.left, (int) frame.safe.right - panelParams.width);
            int y = panelY(preferredY, panelParams.width, panelParams.height, x);
            if (x != panelParams.x || y != panelParams.y) {
                panelParams.x = x; panelParams.y = y;
                panelAnchorX = x;
                try { manager.updateViewLayout(panel, panelParams); } catch (RuntimeException unavailable) { hide(); }
            }
        }
    }

    private int panelButtonDpFor(int availablePx) {
        float density = context.getResources().getDisplayMetrics().density;
        int chromeDp = 4 * 2 + 20 + 1 + 18 + 2 * 5;
        return Math.min(PANEL_BUTTON_DP, Math.max(36, (int) Math.floor(availablePx / density - chromeDp) / 6));
    }

    private void resizePanelForSafeArea() {
        if (panel == null || panelParams == null || frame == null || transitioning || dragging) return;
        int desired = panelButtonDpFor((int) (frame.safe.bottom - frame.safe.top));
        if (desired == panelButtonDp) return;
        int width = panelParams.width;
        LinearLayout controls = buildPanel(desired);
        controls.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = controls.getMeasuredHeight();
        panel.removeAllViews();
        panel.addView(controls, new FrameLayout.LayoutParams(-1, -1));
        panelButtonDp = desired;
        panelParams.height = height;
        panelParams.x = clamp(panelAnchorX != null ? panelAnchorX : defaultPanelX(width), (int) frame.safe.left, (int) frame.safe.right - width);
        panelParams.y = panelY(preferredY, width, height, panelParams.x);
        try { manager.updateViewLayout(panel, panelParams); }
        catch (RuntimeException unavailable) { hide(); }
    }

    private LinearLayout buildPanel(int buttonDp) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(4), dp(4), dp(4), dp(4));
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setBackground(UiKit.squircle(UiKit.sheetSurface(!UiKit.isDark(), false), dp(26)));
        UiKit.applySoftShadow(content, dp(26), dp(5));
        content.setContentDescription(stateText);

        FrameLayout handle = new FrameLayout(context);
        handle.setContentDescription(context.getString(R.string.kongye_clicker_drag_description));
        View grip = new View(context);
        grip.setBackground(UiKit.squircle(UiKit.TEXT_3, dp(2)));
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        handle.addView(grip, new FrameLayout.LayoutParams(dp(18), dp(3), Gravity.CENTER));
        bindDrag(handle, false);
        content.addView(handle, new LinearLayout.LayoutParams(-1, dp(20)));

        countView = new TextView(context);
        countView.setText("0");
        countView.setTextColor(UiKit.INK);
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        countView.setTypeface(null, Typeface.BOLD);
        countView.setGravity(Gravity.CENTER);
        countView.setIncludeFontPadding(false);
        countView.setSingleLine(true);
        countView.setPadding(dp(2), 0, dp(2), 0);
        countView.setBackground(UiKit.squircle(UiKit.CHIP, dp(9)));
        countView.setContentDescription(context.getString(R.string.kongye_clicker_completed_count, completedCount));
        if (Build.VERSION.SDK_INT >= 26) countView.setAutoSizeTextTypeUniformWithConfiguration(7, 11, 1, TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams countLayout = new LinearLayout.LayoutParams(-1, dp(18));
        countLayout.topMargin = dp(1);
        content.addView(countView, countLayout);

        start = new ControlButton(KIconView.Type.PLAY_FILLED, R.string.kongye_clicker_start, true, buttonDp, this::onStartPause);
        content.addView(start, buttonLayout(buttonDp, 0));
        addPoint = new ControlButton(KIconView.Type.PLUS, R.string.kongye_clicker_add_point, false, buttonDp, listener::addPoint);
        content.addView(addPoint, buttonLayout(buttonDp, dp(2)));
        removePoint = new ControlButton(KIconView.Type.TRASH, R.string.kongye_clicker_remove_point, false, buttonDp,
                () -> listener.removePoint(selectedPoint));
        content.addView(removePoint, buttonLayout(buttonDp, dp(2)));
        settingsButton = new ControlButton(KIconView.Type.SETTINGS, R.string.kongye_clicker_configure, false, buttonDp, () -> {
            listener.pause();
            openSettings();
        });
        content.addView(settingsButton, buttonLayout(buttonDp, dp(2)));
        foldButton = new ControlButton(rightEdge ? KIconView.Type.CHEVRON_RIGHT : KIconView.Type.BACK,
                R.string.kongye_clicker_fold, false, buttonDp, this::collapse);
        content.addView(foldButton, buttonLayout(buttonDp, dp(2)));
        closeButton = new ControlButton(KIconView.Type.CLOSE, R.string.kongye_clicker_close, false, buttonDp, listener::close);
        content.addView(closeButton, buttonLayout(buttonDp, dp(2)));
        return content;
    }

    private LinearLayout.LayoutParams buttonLayout(int buttonDp, int topMargin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(buttonDp));
        layout.topMargin = topMargin;
        return layout;
    }

    private void onStartPause() {
        if (running) listener.pause();
        else listener.start();
    }

    private void bindDrag(View handle, boolean ball) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            final ClickerPointerGesture pointer = new ClickerPointerGesture();
            float downX, downY;
            int originalX, originalY;
            private void beginDrag(View view, WindowManager.LayoutParams layout, boolean fromLongPress) {
                cancelLongPress(); dragging = true;
                originalX = layout.x; originalY = layout.y;
                if (ball) setBubbleDocked(false);
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                // The narrow bar repositions itself; only its explicit long-press drag exposes close.
                if (ball || fromLongPress) showCloseTarget(); else removeCloseTarget();
                applyState();
            }
            @Override public boolean onTouch(View view, MotionEvent event) {
                WindowManager.LayoutParams layout = ball ? bubbleParams : panelParams;
                if (layout == null || frame == null || transitioning) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        listener.pause(); cancelLongPress(); stopDockAnimation();
                        downX = event.getRawX(); downY = event.getRawY(); pointer.down(downX, downY);
                        view.setAlpha(0.9f);
                        pendingLongPress = () -> {
                            pendingLongPress = null;
                            if (frame != null && (ball ? bubbleParams : panelParams) == layout && pointer.longPress()) beginDrag(view, layout, true);
                        };
                        ui.postDelayed(pendingLongPress, ViewConfiguration.getLongPressTimeout());
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (pointer.move(event.getRawX(), event.getRawY(), ViewConfiguration.get(context).getScaledTouchSlop())) beginDrag(view, layout, false);
                        if (!pointer.dragging()) return true;
                        layout.x = clamp(originalX + Math.round(event.getRawX() - downX), (int) frame.safe.left, (int) frame.safe.right - layout.width);
                        layout.y = ClickerDock.keepY(originalY + event.getRawY() - downY, layout.height, frame.safe);
                        if (!ball) panelAnchorX = layout.x;
                        try { manager.updateViewLayout(ball ? bubble : panel, layout); }
                        catch (RuntimeException unavailable) { listener.close(); return true; }
                        updateCloseTarget(event.getRawX(), event.getRawY());
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        cancelLongPress(); view.setAlpha(1f);
                        boolean wasDragging = pointer.dragging();
                        boolean delete = event.getActionMasked() == MotionEvent.ACTION_UP && wasDragging
                                && ClickerDock.overClose(event.getRawX(), event.getRawY(), closeBounds());
                        boolean tap = pointer.finish(event.getActionMasked() == MotionEvent.ACTION_CANCEL);
                        dragging = false; removeCloseTarget();
                        if (delete) { listener.close(); return true; }
                        if (wasDragging) {
                            preferredY = layout.y;
                            if (ball) dockBubble();
                            else {
                                rightEdge = ClickerDock.rightSide(layout.x, layout.width, frame.safe);
                                panelAnchorX = layout.x;
                                listener.panelMoved(layout.x, layout.y);
                                positionControls();
                            }
                        } else if (ball && tap) view.performClick();
                        applyState(); return true;
                    default: return true;
                }
            }
        });
    }

    private void dockBubble() {
        if (bubble == null || bubbleParams == null || frame == null) return;
        int size = dp(48);
        rightEdge = ClickerDock.rightSide(bubbleParams.x, size, frame.safe);
        int from = bubbleParams.x;
        int to = ClickerDock.edgeX(rightEdge, size, frame.safe);
        int direction = rightEdge ? 1 : -1;
        bubbleGlyph.half = true; bubbleGlyph.right = rightEdge;
        panelAnchorX = null;
        if (!ValueAnimator.areAnimatorsEnabled()) { finishDock(); return; }
        dockAnimation = ValueAnimator.ofFloat(0f, 1f); dockAnimation.setDuration(220L);
        dockAnimation.addUpdateListener(animation -> {
            if (bubble == null || bubbleParams == null) return;
            float value = (Float) animation.getAnimatedValue();
            bubbleParams.x = Math.round(from + (to - from) * value);
            bubbleGlyph.setTranslationX(direction * size / 2f * value);
            try { manager.updateViewLayout(bubble, bubbleParams); }
            catch (RuntimeException unavailable) { listener.close(); }
        });
        dockAnimation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) { dockAnimation = null; finishDock(); }
        });
        dockAnimation.start();
    }

    private void finishDock() {
        if (bubble == null || bubbleParams == null || frame == null) return;
        setBubbleDocked(true);
        bubbleParams.x = ClickerDock.edgeX(rightEdge, dp(48), frame.safe);
        try { manager.updateViewLayout(bubble, bubbleParams); }
        catch (RuntimeException unavailable) { listener.close(); return; }
        listener.panelMoved(bubbleParams.x, preferredY);
    }

    private void showCloseTarget() {
        if (closeTarget != null || frame == null) return;
        closeTarget = owned("delete");
        closeLabel = text(context.getString(R.string.kongye_clicker_drag_close), Color.WHITE);
        closeLabel.setTextSize(13f); closeLabel.setBackground(UiKit.squircle(0xFFB3261E, dp(28)));
        closeTarget.addView(closeLabel, new FrameLayout.LayoutParams(-1, -1));
        int width = Math.min(dp(176), (int) (frame.safe.right - frame.safe.left));
        int height = Math.min(dp(64), (int) (frame.safe.bottom - frame.safe.top));
        WindowManager.LayoutParams layout = params(width, height, true, closeTarget);
        layout.x = Math.round((frame.safe.left + frame.safe.right - width) / 2f);
        layout.y = Math.round(Math.max(frame.safe.top, frame.safe.bottom - height - dp(12)));
        try { manager.addView(closeTarget, layout); } catch (RuntimeException unavailable) { removeCloseTarget(); }
    }

    private ClickerGeometry.Bounds closeBounds() {
        if (!sized(closeTarget)) return null;
        int[] where = new int[2]; closeTarget.getLocationOnScreen(where);
        return new ClickerGeometry.Bounds(where[0], where[1], where[0] + closeTarget.getWidth(), where[1] + closeTarget.getHeight());
    }
    private void updateCloseTarget(float x, float y) {
        if (closeLabel == null) return;
        boolean over = ClickerDock.overClose(x, y, closeBounds());
        closeLabel.setText(over ? R.string.kongye_clicker_release_close : R.string.kongye_clicker_drag_close);
        closeLabel.setBackground(UiKit.squircle(over ? 0xFFF34F45 : 0xFFB3261E, dp(28)));
    }
    private void removeCloseTarget() { removeOwned(closeTarget); closeTarget = null; closeLabel = null; }

    private void syncMarkers() {
        if (frame == null || profile == null) return;
        List<MarkerState> previous = new ArrayList<>(markers);
        markers.clear();
        int oldCount = previous.size();
        int newCount = profile.points.size();
        if (newCount > oldCount) selectedPoint = newCount - 1;
        else if (newCount < oldCount) selectedPoint = Math.min(selectedPoint, Math.max(0, newCount - 1));
        if (newCount > 0) selectedPoint = clamp(selectedPoint, 0, newCount - 1);

        boolean[] used = new boolean[previous.size()];
        MarkerState[] resolved = new MarkerState[newCount];
        // 1) same index and same point (ordinary update / selection).
        for (int i = 0; i < newCount && i < previous.size(); i++) {
            if (!used[i] && previous.get(i).point.equals(profile.points.get(i))) {
                resolved[i] = previous.get(i); used[i] = true;
            }
        }
        // 2) same point moved by an earlier deletion.
        for (int i = 0; i < newCount; i++) {
            if (resolved[i] != null) continue;
            for (int j = 0; j < previous.size(); j++) {
                if (!used[j] && previous.get(j).point.equals(profile.points.get(i))) {
                    resolved[i] = previous.get(j); used[j] = true; break;
                }
            }
        }
        // 3) same index with changed coordinates: reuse the window for a moved point.
        for (int i = 0; i < newCount; i++) {
            if (resolved[i] != null) continue;
            if (i < previous.size() && !used[i]) { resolved[i] = previous.get(i); used[i] = true; }
        }
        for (int i = 0; i < newCount; i++) {
            ClickerPoint point = profile.points.get(i);
            MarkerState marker = resolved[i];
            if (marker == null) {
                OwnedFrame root = owned("point");
                PointView glyph = new PointView(context, i + 1);
                glyph.setSelectedImmediate(i == selectedPoint);
                root.addView(glyph, new FrameLayout.LayoutParams(-1, -1));
                root.setContentDescription(context.getString(R.string.kongye_clicker_point_description, i + 1));
                int size = dp(MARKER_SIZE_DP);
                marker = new MarkerState(i, point, root, glyph, params(size, size, clickThrough, root));
                markers.add(marker);
                positionMarkerParams(marker);
                bindPointDrag(marker);
                manager.addView(root, marker.layout);
                readyAfterDraw(marker);
                markerWindowTransitions++;
                glyph.animateAppear(() -> {
                    markerWindowTransitions = Math.max(0, markerWindowTransitions - 1);
                    applyState();
                });
            } else {
                marker.index = i;
                marker.point = point;
                markers.add(marker);
                marker.root.setContentDescription(context.getString(R.string.kongye_clicker_point_description, i + 1));
                marker.glyph.animateNumber(i + 1, true);
                marker.glyph.setSelected(i == selectedPoint, true);
                if (!(pointDragging && marker.root == draggedRoot())) {
                    int oldX = marker.layout.x, oldY = marker.layout.y;
                    positionMarkerParams(marker);
                    if (oldX != marker.layout.x || oldY != marker.layout.y) {
                        try { manager.updateViewLayout(marker.root, marker.layout); }
                        catch (RuntimeException unavailable) { hide(); return; }
                    }
                }
            }
        }
        for (int j = 0; j < previous.size(); j++) {
            if (!used[j]) retireMarker(previous.get(j));
        }
        if (settingsOpen) updateSettingsTitle();
    }

    private View draggedRoot;
    private View draggedRoot() { return draggedRoot; }

    private void retireMarker(MarkerState marker) {
        retiringMarkers.add(marker);
        marker.root.setContentDescription(context.getString(R.string.kongye_clicker_point_description, marker.index + 1));
        marker.layout.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { manager.updateViewLayout(marker.root, marker.layout); }
        catch (RuntimeException unavailable) { /* The window may already be detached. */ }
        markerWindowTransitions++;
        marker.glyph.animateExit(() -> {
            retiringMarkers.remove(marker);
            removeOwned(marker.root);
            markerWindowTransitions = Math.max(0, markerWindowTransitions - 1);
            applyState();
        });
    }

    private void readyAfterDraw(MarkerState marker) {
        final long generation = ++marker.inputGeneration;
        marker.root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                android.view.ViewTreeObserver observer = marker.root.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                if ((markers.contains(marker) || retiringMarkers.contains(marker)) && generation == marker.inputGeneration
                        && attached(marker.root)) marker.inputReady = true;
                return true;
            }
        });
        marker.root.invalidate();
    }

    private void positionMarkerParams(MarkerState marker) {
        ClickerPoint point = profile.points.get(marker.index);
        boolean fitted = point.fitsDisplay(frame.width, frame.height, frame.rotation);
        float x = fitted ? point.x : frame.safe.left + (frame.safe.right - frame.safe.left) * (marker.index + 1f) / (profile.points.size() + 1f);
        float y = fitted ? point.y : (frame.safe.top + frame.safe.bottom) / 2f;
        marker.layout.x = clamp(Math.round(x - marker.layout.width / 2f), (int) frame.safe.left, (int) frame.safe.right - marker.layout.width);
        marker.layout.y = ClickerDock.keepY(y - marker.layout.height / 2f, marker.layout.height, frame.safe);
    }

    private void bindPointDrag(MarkerState marker) {
        marker.root.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; int oldX, oldY; boolean moved;
            @Override public boolean onTouch(View view, MotionEvent event) {
                if (!markers.contains(marker) || frame == null || clickThrough || transitioning) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        boolean selectionChanged = selectedPoint != marker.index;
                        selectedPoint = marker.index; pointDragging = true; moved = false; draggedRoot = marker.root;
                        listener.pause();
                        downX = event.getRawX(); downY = event.getRawY(); oldX = marker.layout.x; oldY = marker.layout.y;
                        if (settingsOpen) {
                            if (selectionChanged) {
                                ClickerProfile current = profile != null ? profile : ClickerController.getCurrentProfile(context);
                                loadSettingsValues(current);
                                if (settingsShowingProfiles) showSettingsEditor();
                            }
                            updateSettingsTitle();
                        }
                        applyState(); return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.hypot(event.getRawX() - downX, event.getRawY() - downY) > ViewConfiguration.get(context).getScaledTouchSlop()) moved = true;
                        if (!moved) return true;
                        marker.layout.x = clamp(oldX + Math.round(event.getRawX() - downX), (int) frame.safe.left, (int) frame.safe.right - marker.layout.width);
                        marker.layout.y = ClickerDock.keepY(oldY + event.getRawY() - downY, marker.layout.height, frame.safe);
                        try { manager.updateViewLayout(marker.root, marker.layout); } catch (RuntimeException unavailable) { listener.close(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        pointDragging = false; draggedRoot = null;
                        if (moved) {
                            int[] where = new int[2]; marker.root.getLocationOnScreen(where);
                            listener.pointMoved(marker.index, where[0] + marker.root.getWidth() / 2f, where[1] + marker.root.getHeight() / 2f);
                        }
                        applyState(); return true;
                    case MotionEvent.ACTION_CANCEL:
                        pointDragging = false; draggedRoot = null; syncMarkers(); listener.pause(); applyState(); return true;
                    default: return true;
                }
            }
        });
    }

    private static final class MarkerState {
        int index;
        ClickerPoint point;
        final OwnedFrame root;
        final PointView glyph;
        final WindowManager.LayoutParams layout;
        boolean inputReady;
        long inputGeneration;
        MarkerState(int index, ClickerPoint point, OwnedFrame root, PointView glyph, WindowManager.LayoutParams layout) {
            this.index = index; this.point = point; this.root = root; this.glyph = glyph; this.layout = layout;
        }
    }

    private WindowManager.LayoutParams params(int width, int height, boolean notTouchable, OwnedFrame root) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (notTouchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(width, height, windowType, flags, PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.LEFT; layout.windowAnimations = 0;
        layout.setTitle("连点器:" + root.token);
        if (android.os.Build.VERSION.SDK_INT >= 30) layout.setFitInsetsTypes(0);
        if (android.os.Build.VERSION.SDK_INT >= 28) layout.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
        return layout;
    }

    private TextView text(String label, int color) {
        TextView view = new TextView(context); view.setText(label); view.setTextColor(color); view.setTextSize(14f);
        view.setGravity(Gravity.CENTER); view.setIncludeFontPadding(false); return view;
    }

    private void afterLayout(OwnedFrame root, Runnable action) {
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r <= l || b <= t) return;
                root.removeOnLayoutChangeListener(this);
                action.run();
            }
        });
    }

    private void cancelLongPress() { if (pendingLongPress != null) ui.removeCallbacks(pendingLongPress); pendingLongPress = null; }
    private void stopDockAnimation() {
        if (dockAnimation == null) return;
        dockAnimation.removeAllListeners(); dockAnimation.removeAllUpdateListeners(); dockAnimation.cancel(); dockAnimation = null;
    }

    // ---------- Floating settings window ----------

    private void openSettings() {
        if (frame == null || settingsOpen || transitioning) return;
        if (settings != null) removeSettingsWindow();
        UiKit.syncTheme(context);
        settings = owned("settings");
        buildSettingsWindow(settings);
        settingsOpen = true;
        int width = Math.min(dp(320), Math.max(dp(220), (int) (frame.safe.right - frame.safe.left) - dp(16)));
        int height = Math.min(dp(480), Math.max(dp(260), (int) (frame.safe.bottom - frame.safe.top) - dp(16)));
        int x = clamp(Math.round((frame.safe.left + frame.safe.right - width) / 2f), (int) frame.safe.left + dp(8), (int) frame.safe.right - width - dp(8));
        int y = clamp((int) frame.safe.top + dp(8), (int) frame.safe.top, (int) frame.safe.bottom - height);
        settingsParams = params(width, height, false, settings);
        settingsParams.x = x; settingsParams.y = y;
        try {
            manager.addView(settings, settingsParams);
        } catch (RuntimeException unavailable) {
            removeSettingsWindow();
            return;
        }
        ClickerProfile current = profile != null ? profile : ClickerController.getCurrentProfile(context);
        loadSettingsValues(current);
        showSettingsEditor();
        applyState();
    }

    private void positionSettings() {
        if (!settingsOpen || settings == null || settingsParams == null || frame == null) return;
        int width = Math.min(dp(320), Math.max(dp(220), (int) (frame.safe.right - frame.safe.left) - dp(16)));
        int height = Math.min(dp(480), Math.max(dp(260), (int) (frame.safe.bottom - frame.safe.top) - dp(16)));
        int x = clamp(Math.round((frame.safe.left + frame.safe.right - width) / 2f), (int) frame.safe.left + dp(8), (int) frame.safe.right - width - dp(8));
        int y = clamp((int) frame.safe.top + dp(8), (int) frame.safe.top, (int) frame.safe.bottom - height);
        if (width != settingsParams.width || height != settingsParams.height || x != settingsParams.x || y != settingsParams.y) {
            settingsParams.width = width; settingsParams.height = height; settingsParams.x = x; settingsParams.y = y;
            try { manager.updateViewLayout(settings, settingsParams); } catch (RuntimeException unavailable) { removeSettingsWindow(); }
        }
    }

    private void buildSettingsWindow(OwnedFrame root) {
        root.setBackground(UiKit.squircle(UiKit.sheetSurface(!UiKit.isDark(), false), dp(22)));
        root.setClipToOutline(true);
        UiKit.applySoftShadow(root, dp(22), dp(8));
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(10), dp(12), dp(12));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        settingsTitle = new TextView(context);
        settingsTitle.setTextSize(15f);
        settingsTitle.setTypeface(null, Typeface.BOLD);
        settingsTitle.setTextColor(UiKit.INK);
        settingsTitle.setSingleLine(true);
        header.addView(settingsTitle, new LinearLayout.LayoutParams(0, dp(40), 1));
        ControlButton close = new ControlButton(KIconView.Type.CLOSE, R.string.kongye_clicker_settings_close, false, 40, this::closeSettings);
        header.addView(close, new LinearLayout.LayoutParams(dp(40), dp(40)));
        content.addView(header, new LinearLayout.LayoutParams(-1, dp(40)));

        settingsProfileInfo = new TextView(context);
        settingsProfileInfo.setTextColor(UiKit.TEXT_2);
        settingsProfileInfo.setTextSize(11.5f);
        settingsProfileInfo.setSingleLine(true);
        content.addView(settingsProfileInfo, new LinearLayout.LayoutParams(-1, dp(20)));

        settingsError = new TextView(context);
        settingsError.setTextColor(UiKit.warningText());
        settingsError.setTextSize(11.5f);
        settingsError.setVisibility(View.GONE);
        settingsError.setPadding(0, dp(2), 0, dp(2));
        content.addView(settingsError, new LinearLayout.LayoutParams(-1, -2));

        settingsEditor = new LinearLayout(context);
        settingsEditor.setOrientation(LinearLayout.VERTICAL);
        content.addView(settingsEditor, new LinearLayout.LayoutParams(-1, -2));
        int[] labels = new int[]{R.string.kongye_clicker_press, R.string.kongye_clicker_interval,
                R.string.kongye_clicker_radius, R.string.kongye_clicker_count};
        for (int i = 0; i < SETTINGS_FIELDS; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = new TextView(context);
            label.setText(context.getString(labels[i]));
            label.setTextColor(UiKit.TEXT_2);
            label.setTextSize(11.5f);
            row.addView(label, new LinearLayout.LayoutParams(0, dp(36), 1));
            TextView value = new TextView(context);
            value.setTextSize(14f);
            value.setTextColor(UiKit.INK);
            value.setGravity(Gravity.CENTER);
            value.setSingleLine(true);
            value.setContentDescription(context.getString(labels[i]));
            value.setPadding(dp(6), 0, dp(6), 0);
            value.setOnClickListener(v -> {
                settingsActiveField = index;
                clearSettingsError();
                updateSettingsFieldStyles();
            });
            row.addView(value, new LinearLayout.LayoutParams(dp(112), dp(36)));
            settingsValueViews[i] = value;
            LinearLayout.LayoutParams rowLayout = new LinearLayout.LayoutParams(-1, dp(38));
            if (i > 0) rowLayout.topMargin = dp(2);
            settingsEditor.addView(row, rowLayout);
        }

        LinearLayout keypad = new LinearLayout(context);
        keypad.setOrientation(LinearLayout.VERTICAL);
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "清空", "0", "退格"};
        for (int r = 0; r < 4; r++) {
            LinearLayout keyRow = new LinearLayout(context);
            keyRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 3; c++) {
                final String key = keys[r * 3 + c];
                TextView button = new TextView(context);
                button.setText(key);
                button.setTextSize(14f);
                button.setTypeface(null, Typeface.BOLD);
                button.setTextColor(UiKit.INK);
                button.setGravity(Gravity.CENTER);
                button.setBackground(UiKit.squircle(UiKit.CHIP, dp(10)));
                button.setContentDescription(key.equals("清空") ? context.getString(R.string.kongye_clicker_key_clear)
                        : key.equals("退格") ? context.getString(R.string.kongye_clicker_key_backspace)
                        : context.getString(R.string.kongye_clicker_key_digit, Integer.parseInt(key)));
                LinearLayout.LayoutParams keyLayout = new LinearLayout.LayoutParams(0, dp(34), 1);
                keyLayout.setMargins(dp(2), dp(2), dp(2), dp(2));
                keyRow.addView(button, keyLayout);
                UiKit.bindPressScale(button, 0.94f, () -> onSettingsKey(key), null);
            }
            settingsEditor.addView(keyRow, new LinearLayout.LayoutParams(-1, dp(38)));
        }

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout first = new LinearLayout(context);
        first.setOrientation(LinearLayout.HORIZONTAL);
        TextView save = settingsActionButton(R.string.kongye_clicker_save_update, true, () -> saveSettings(false));
        first.addView(save, weightedActionLayout(0));
        TextView saveAs = settingsActionButton(R.string.kongye_clicker_save_as, false, () -> saveSettings(true));
        first.addView(saveAs, weightedActionLayout(dp(6)));
        actions.addView(first, new LinearLayout.LayoutParams(-1, dp(42)));
        LinearLayout second = new LinearLayout(context);
        second.setOrientation(LinearLayout.HORIZONTAL);
        TextView load = settingsActionButton(R.string.kongye_clicker_load, false, this::showProfileList);
        second.addView(load, new LinearLayout.LayoutParams(-1, dp(42)));
        LinearLayout.LayoutParams secondLayout = new LinearLayout.LayoutParams(-1, dp(42));
        secondLayout.topMargin = dp(6);
        actions.addView(second, secondLayout);
        LinearLayout.LayoutParams actionsLayout = new LinearLayout.LayoutParams(-1, -2);
        actionsLayout.topMargin = dp(8);
        settingsEditor.addView(actions, actionsLayout);

        settingsProfiles = new LinearLayout(context);
        settingsProfiles.setOrientation(LinearLayout.VERTICAL);
        settingsProfiles.setVisibility(View.GONE);
        content.addView(settingsProfiles, new LinearLayout.LayoutParams(-1, -2));
        settingsProfileList = new LinearLayout(context);
        settingsProfileList.setOrientation(LinearLayout.VERTICAL);
        settingsProfiles.addView(settingsProfileList, new LinearLayout.LayoutParams(-1, -2));
        updateSettingsTitle();
    }

    private LinearLayout.LayoutParams weightedActionLayout(int leftMargin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, dp(42), 1);
        layout.leftMargin = leftMargin;
        return layout;
    }

    private TextView settingsActionButton(int titleRes, boolean primary, Runnable action) {
        TextView button = text(context.getString(titleRes), primary ? 0xFFFAF4EC : UiKit.INK);
        button.setTypeface(null, Typeface.BOLD);
        button.setTextSize(13.5f);
        button.setContentDescription(context.getString(titleRes));
        button.setBackground(UiKit.squircle(primary ? UiKit.ROSE : UiKit.CHIP, dp(12)));
        UiKit.bindPressScale(button, 0.97f, action, null);
        return button;
    }

    private void onSettingsKey(String key) {
        int maxLength = settingsActiveField == 0 ? 4 : settingsActiveField == 1 ? 8 : settingsActiveField == 2 ? 5 : 10;
        String current = settingsValues[settingsActiveField];
        if ("清空".equals(key)) current = "";
        else if ("退格".equals(key)) current = current.isEmpty() ? "" : current.substring(0, current.length() - 1);
        else {
            if (current.equals("0")) current = "";
            if (current.length() < maxLength) current = current + key;
        }
        settingsValues[settingsActiveField] = current;
        clearSettingsError();
        updateSettingsValueViews();
    }

    private void updateSettingsValueViews() {
        for (int i = 0; i < SETTINGS_FIELDS; i++) {
            if (settingsValueViews[i] != null) settingsValueViews[i].setText(settingsValues[i]);
        }
    }

    private void updateSettingsFieldStyles() {
        int stroke = UiKit.LINE;
        for (int i = 0; i < SETTINGS_FIELDS; i++) {
            TextView view = settingsValueViews[i];
            if (view == null) continue;
            boolean active = i == settingsActiveField;
            view.setSelected(active);
            view.setBackground(UiKit.squircleBorder(active ? UiKit.ROSE_SOFT : UiKit.CHIP,
                    active ? UiKit.ROSE : UiKit.LINE, dp(active ? 1.5f : 1f), dp(10)));
        }
    }

    private void loadSettingsValues(ClickerProfile value) {
        if (value == null) return;
        ClickerPoint point = null;
        if (!value.points.isEmpty()) {
            selectedPoint = clamp(selectedPoint, 0, value.points.size() - 1);
            point = value.points.get(selectedPoint);
        }
        settingsValues[0] = Integer.toString(value.effectivePressDurationMs(point));
        settingsValues[1] = Integer.toString(value.effectiveIntervalMs(point));
        settingsValues[2] = Integer.toString(value.effectiveOffsetRadiusPx(point));
        settingsValues[3] = Integer.toString(value.clickCount);
        settingsActiveField = 0;
        updateSettingsValueViews();
        updateSettingsFieldStyles();
        clearSettingsError();
    }

    private void updateSettingsTitle() {
        if (settingsTitle != null) {
            String title = context.getString(R.string.kongye_clicker_settings_point, Math.max(1, selectedPoint + 1));
            settingsTitle.setText(title);
            settingsTitle.setContentDescription(title);
        }
        if (settingsProfileInfo != null) {
            ClickerProfile current = profile != null ? profile : null;
            settingsProfileInfo.setText(current != null && !current.name.isEmpty()
                    ? current.name : context.getString(R.string.kongye_clicker_settings_unnamed));
        }
    }

    private void clearSettingsError() {
        if (settingsError != null) { settingsError.setText(""); settingsError.setVisibility(View.GONE); }
    }

    private void showSettingsError(int message) {
        if (settingsError != null) { settingsError.setText(message); settingsError.setVisibility(View.VISIBLE); }
    }

    private int settingsInteger(int index, int min, int max) {
        String value = settingsValues[index];
        if (value == null || !value.matches("[0-9]{1,10}")) throw new SettingsInvalid(index);
        long parsed;
        try { parsed = Long.parseLong(value); } catch (NumberFormatException overflow) { throw new SettingsInvalid(index); }
        if (parsed < min || parsed > max) throw new SettingsInvalid(index);
        return (int) parsed;
    }

    private void saveSettings(boolean saveAsNew) {
        try {
            int press = settingsInteger(0, ClickerProfile.MIN_PRESS_MS, ClickerProfile.MAX_PRESS_MS);
            int interval = settingsInteger(1, ClickerProfile.MIN_INTERVAL_MS, ClickerProfile.MAX_INTERVAL_MS);
            int radius = settingsInteger(2, 0, ClickerProfile.MAX_RADIUS_PX);
            int count = settingsInteger(3, 0, Integer.MAX_VALUE);
            ClickerProfile current = ClickerController.getCurrentProfile(context);
            if (current.points.isEmpty()) throw new IllegalStateException("Missing selected click point");
            selectedPoint = clamp(selectedPoint, 0, current.points.size() - 1);
            ClickerProfile edited = current.withClickCount(count)
                    .withPointParameters(selectedPoint, press, interval, radius);
            String name;
            if (saveAsNew) {
                String root = current.name.isEmpty() ? context.getString(R.string.kongye_clicker_default_profile) : current.name + " 副本";
                name = uniqueProfileName(root);
            } else {
                name = current.id.isEmpty() ? uniqueProfileName(context.getString(R.string.kongye_clicker_default_profile)) : current.name;
            }
            ClickerProfile saved = ClickerController.applyAndSaveProfile(context, edited, name, saveAsNew);
            profile = saved;
            loadSettingsValues(saved);
            clearSettingsError();
            Toast.makeText(context, R.string.kongye_clicker_saved, Toast.LENGTH_SHORT).show();
            applyState();
            syncMarkers();
        } catch (SettingsInvalid invalid) {
            settingsActiveField = invalid.field;
            updateSettingsFieldStyles();
            showSettingsError(R.string.kongye_clicker_input_error);
        } catch (IllegalArgumentException invalid) {
            showSettingsError(R.string.kongye_clicker_input_error);
        } catch (IllegalStateException failed) {
            showSettingsError(failed.getMessage() != null && failed.getMessage().contains("32")
                    ? R.string.kongye_clicker_profile_limit : R.string.kongye_clicker_store_error);
        } catch (RuntimeException failed) {
            showSettingsError(R.string.kongye_clicker_store_error);
        }
    }

    private String uniqueProfileName(String root) {
        String base = root == null ? "" : root.trim();
        if (base.isEmpty()) base = context.getString(R.string.kongye_clicker_default_profile);
        Set<String> used = new HashSet<>();
        for (ClickerProfile existing : ClickerController.getProfiles(context)) {
            used.add(existing.name.toLowerCase(Locale.ROOT));
        }
        for (int n = 1; n < 1000; n++) {
            String suffix = n == 1 ? "" : " " + n;
            int limit = ClickerProfile.MAX_NAME_LENGTH - suffix.length();
            String prefix = base.length() > limit ? base.substring(0, limit) : base;
            String candidate = prefix + suffix;
            if (!used.contains(candidate.toLowerCase(Locale.ROOT))) return candidate;
        }
        throw new IllegalArgumentException("No free profile name");
    }

    private void showProfileList() {
        if (settingsProfiles == null || settingsEditor == null) return;
        settingsShowingProfiles = true;
        settingsEditor.setVisibility(View.GONE);
        settingsProfiles.setVisibility(View.VISIBLE);
        settingsProfileList.removeAllViews();
        settingsTitle.setText(R.string.kongye_clicker_load);
        settingsTitle.setContentDescription(context.getString(R.string.kongye_clicker_load));
        clearSettingsError();
        TextView back = settingsActionButton(R.string.kongye_clicker_settings_back, false, this::showSettingsEditor);
        settingsProfileList.addView(back, new LinearLayout.LayoutParams(-1, dp(40)));
        try {
            List<ClickerProfile> profiles = ClickerController.getProfiles(context);
            if (profiles.isEmpty()) {
                TextView empty = text(context.getString(R.string.kongye_clicker_no_profiles), UiKit.TEXT_2);
                empty.setTextSize(12f); empty.setPadding(dp(4), dp(12), dp(4), dp(4));
                settingsProfileList.addView(empty, new LinearLayout.LayoutParams(-1, -2));
                return;
            }
            for (ClickerProfile saved : profiles) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(UiKit.squircle(UiKit.CHIP, dp(12)));
                TextView name = text(saved.name, UiKit.INK); name.setTextSize(14f); name.setGravity(Gravity.START); name.setTypeface(null, Typeface.BOLD);
                row.addView(name, new LinearLayout.LayoutParams(-1, -2));
                String summary = context.getString(R.string.kongye_clicker_press_summary, saved.pressDurationMs, saved.intervalMs,
                        saved.clickCount == 0 ? context.getString(R.string.kongye_clicker_unlimited) : Integer.toString(saved.clickCount),
                        saved.offsetRadiusPx) + " · " + context.getString(R.string.kongye_clicker_point_summary, saved.points.size());
                TextView detail = text(summary, UiKit.TEXT_2); detail.setTextSize(11f); detail.setGravity(Gravity.START);
                row.addView(detail, new LinearLayout.LayoutParams(-1, -2));
                row.setContentDescription(context.getString(R.string.kongye_clicker_profile_row, saved.name));
                UiKit.bindPressScale(row, 0.98f, () -> loadProfileFromSettings(saved), null);
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
                layout.topMargin = dp(6);
                settingsProfileList.addView(row, layout);
            }
        } catch (RuntimeException failed) {
            showSettingsError(R.string.kongye_clicker_store_error);
        }
    }

    private void showSettingsEditor() {
        settingsShowingProfiles = false;
        if (settingsProfiles != null) settingsProfiles.setVisibility(View.GONE);
        if (settingsEditor != null) settingsEditor.setVisibility(View.VISIBLE);
        clearSettingsError();
        updateSettingsTitle();
    }

    private void loadProfileFromSettings(ClickerProfile saved) {
        try {
            if (!ClickerController.loadProfile(context, saved.id)) {
                showSettingsError(R.string.kongye_clicker_missing_profile);
                return;
            }
            profile = ClickerController.getCurrentProfile(context);
            loadSettingsValues(profile);
            showSettingsEditor();
            Toast.makeText(context, R.string.kongye_clicker_loaded, Toast.LENGTH_SHORT).show();
            applyState();
            syncMarkers();
        } catch (RuntimeException failed) {
            showSettingsError(R.string.kongye_clicker_store_error);
        }
    }

    private void closeSettings() {
        removeSettingsWindow();
        applyState();
    }

    private void removeSettingsWindow() {
        settingsOpen = false;
        settingsShowingProfiles = false;
        removeOwned(settings);
        settings = null; settingsParams = null;
        settingsEditor = null; settingsProfiles = null; settingsProfileList = null;
        settingsTitle = null; settingsProfileInfo = null; settingsError = null;
        for (int i = 0; i < SETTINGS_FIELDS; i++) settingsValueViews[i] = null;
    }

    private static final class SettingsInvalid extends RuntimeException {
        final int field;
        SettingsInvalid(int field) { this.field = field; }
    }

    // ---------- Lifecycle ----------

    void hide() {
        cancelLongPress(); stopDockAnimation(); cancelEntryAnimation(); removeCloseTarget();
        removeSettingsWindow();
        removeMarker(); removePanel(); removeBubble();
        frame = null; profile = null; expanded = false; dragging = false; pointDragging = false;
        panelAnchorX = null; savedPanelX = null; markerWindowTransitions = 0;
    }
    void destroy() { hide(); retiredWindowIds.clear(); retiredTokens.clear(); ui.removeCallbacksAndMessages(null); }
    private void removePanel() { removeOwned(panel); panel = null; panelParams = null; start = null; addPoint = null; removePoint = null; settingsButton = null; foldButton = null; closeButton = null; countView = null; panelButtonDp = PANEL_BUTTON_DP; }
    private void removeBubble() { removeOwned(bubble); bubble = null; bubbleGlyph = null; bubbleParams = null; }
    private void removeMarker() {
        for (MarkerState marker : markers) { marker.glyph.cancelAnimations(); removeOwned(marker.root); }
        markers.clear();
        for (MarkerState marker : retiringMarkers) { marker.glyph.cancelAnimations(); removeOwned(marker.root); }
        retiringMarkers.clear(); pointDragging = false; draggedRoot = null; markerWindowTransitions = 0;
    }
    private OwnedFrame owned(String kind) { return new OwnedFrame(context, ownerToken + ":" + kind + "_" + (++nextWindow)); }
    private void removeOwned(OwnedFrame view) {
        if (view == null) return;
        int id = windowId(view);
        if (id >= 0) { if (retiredWindowIds.size() == ClickerProfile.MAX_POINTS * 2 + 24) retiredWindowIds.removeFirst(); retiredWindowIds.addLast(id); }
        if (retiredTokens.size() == ClickerProfile.MAX_POINTS * 2 + 24) retiredTokens.removeFirst(); retiredTokens.addLast(view.token);
        view.animate().cancel();
        try { manager.removeViewImmediate(view); } catch (RuntimeException alreadyRemoved) { }
    }
    private static int windowId(View view) {
        if (!attached(view)) return -1;
        AccessibilityNodeInfo node = null;
        try { node = view.createAccessibilityNodeInfo(); return node == null ? -1 : node.getWindowId(); }
        catch (RuntimeException unavailable) { return -1; }
        finally { if (node != null) node.recycle(); }
    }
    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(value, Math.max(min, max))); }
    private int dp(float value) { return UiKit.dp(context, value); }

    private final class ControlButton extends FrameLayout {
        private KIconView icon;
        private final View pressTint;
        private final int iconSize;
        private KIconView.Type iconType;
        private final int iconColor;
        private int labelRes;
        private final Runnable action;
        private final int radius;
        private boolean pressed;
        private boolean longPressed;
        private Runnable hintTask;

        ControlButton(KIconView.Type type, int labelRes, boolean primary, int sizeDp, Runnable action) {
            super(context);
            this.iconType = type; this.labelRes = labelRes; this.action = action;
            radius = dp(16);
            iconColor = primary ? 0xFFFAF4EC : UiKit.INK;
            iconSize = dp(sizeDp * 24f / 48f);
            setClickable(true); setLongClickable(true); setFocusable(true);
            setContentDescription(context.getString(labelRes));
            setBackground(UiKit.squircle(primary ? UiKit.ROSE : UiKit.CHIP, radius));
            pressTint = new View(context);
            pressTint.setBackground(UiKit.squircle(0x33FFFFFF, radius));
            pressTint.setAlpha(0f);
            pressTint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(pressTint, new FrameLayout.LayoutParams(-1, -1));
            icon = new KIconView(context, type, iconColor);
            icon.setStrokeWidthDp(2.15f);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
            setOnLongClickListener(v -> {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                Toast.makeText(context, context.getString(labelRes), Toast.LENGTH_SHORT).show();
                return true;
            });
            setOnTouchListener((v, event) -> {
                int actionMask = event.getActionMasked();
                if (actionMask == MotionEvent.ACTION_DOWN) {
                    if (!isEnabled()) return true;
                    pressed = true; longPressed = false; animateVisual(true);
                    cancelHint();
                    hintTask = () -> {
                        hintTask = null;
                        if (pressed && isEnabled()) { longPressed = true; performLongClick(); }
                    };
                    ui.postDelayed(hintTask, ViewConfiguration.getLongPressTimeout());
                    return true;
                }
                if (actionMask == MotionEvent.ACTION_MOVE) {
                    if (pressed) {
                        boolean inside = event.getX() >= 0 && event.getY() >= 0
                                && event.getX() < getWidth() && event.getY() < getHeight();
                        if (!inside) { cancelHint(); pressed = false; animateVisual(false); }
                    }
                    return true;
                }
                if (actionMask == MotionEvent.ACTION_UP || actionMask == MotionEvent.ACTION_CANCEL) {
                    cancelHint();
                    boolean inside = event.getX() >= 0 && event.getY() >= 0
                            && event.getX() < getWidth() && event.getY() < getHeight();
                    boolean click = actionMask == MotionEvent.ACTION_UP && pressed && !longPressed && inside && isEnabled();
                    pressed = false;
                    animateVisual(false);
                    if (click) performClick();
                    return true;
                }
                return true;
            });
            addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { }
                @Override public void onViewDetachedFromWindow(View v) {
                    cancelHint(); animate().cancel(); pressTint.animate().cancel();
                    if (icon != null) { icon.animate().cancel(); }
                }
            });
        }

        void setLabel(int res) {
            if (labelRes == res) return;
            labelRes = res;
            setContentDescription(context.getString(res));
        }

        void setControlEnabled(boolean enabled) {
            if (isEnabled() == enabled) return;
            if (!enabled) { cancelHint(); pressed = false; }
            setEnabled(enabled);
            animateVisual(false);
        }

        private void cancelHint() {
            if (hintTask != null) ui.removeCallbacks(hintTask);
            hintTask = null;
        }

        private void animateVisual(boolean down) {
            float scale = down ? 0.90f : 1f;
            float alpha = (isEnabled() ? 1f : 0.42f) * (down ? 0.88f : 1f);
            if (!isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
                setScaleX(scale); setScaleY(scale); setAlpha(alpha);
                pressTint.setAlpha(down ? 1f : 0f);
                return;
            }
            animate().cancel();
            animate().scaleX(scale).scaleY(scale).alpha(alpha)
                    .setDuration(down ? 80L : 150L).setInterpolator(new DecelerateInterpolator()).start();
            pressTint.animate().cancel();
            pressTint.animate().alpha(down ? 1f : 0f).setDuration(down ? 70L : 150L).start();
        }

        void setIcon(KIconView.Type type, boolean animate) {
            if (type == iconType) return;
            if (!animate || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
                iconType = type; icon.setIcon(type, iconColor); return;
            }
            final KIconView old = icon;
            final KIconView next = new KIconView(context, type, iconColor);
            next.setStrokeWidthDp(2.15f);
            next.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            next.setAlpha(0f); next.setScaleX(0.72f); next.setScaleY(0.72f);
            addView(next, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
            old.animate().alpha(0f).scaleX(0.72f).scaleY(0.72f).setDuration(130L).start();
            next.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150L)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> { if (old.getParent() == this) removeView(old); }).start();
            icon = next; iconType = type;
        }

        @Override public boolean performClick() {
            super.performClick();
            if (isEnabled()) action.run();
            return true;
        }
    }

    private static final class OwnedFrame extends FrameLayout {
        final String token;
        OwnedFrame(Context context, String token) { super(context); this.token = token; setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES); }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) { super.onInitializeAccessibilityNodeInfo(info); info.getExtras().putString(WINDOW_TOKEN, token); }
    }

    private static final class BubbleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean busy, half, right;
        BubbleView(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            float outer = Math.min(x, y) - UiKit.dp(getContext(), 4);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(busy ? 0xFF38845B : UiKit.ROSE);
            canvas.drawCircle(x, y, outer, paint);
            // Subtle inner rim gives the half-docked entry a controlled padding without a heavy border.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(UiKit.dp(getContext(), 1.2f));
            paint.setColor(0x33FFFFFF);
            canvas.drawCircle(x, y, outer - UiKit.dp(getContext(), 2.2f), paint);
            // The inward chevron sits inside the visible half, never on the target click points.
            float cx = half ? (right ? x / 2f : x * 1.5f) : x;
            float d = UiKit.dp(getContext(), 3.8f), h = UiKit.dp(getContext(), 5.2f);
            float direction = half && right ? -1f : 1f;
            paint.setColor(Color.WHITE); paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(UiKit.dp(getContext(), 2.2f)); paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(cx - direction * d, y - h, cx + direction * d, y, paint);
            canvas.drawLine(cx + direction * d, y, cx - direction * d, y + h, paint);
        }
    }

    private static final class PointView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int number;
        int oldNumber;
        float numberMix = 1f;
        float selection;
        float selectedTarget;
        float appear = 1f;
        float exitProgress;
        private ValueAnimator selectionAnim;
        private ValueAnimator appearAnim;
        private ValueAnimator exitAnim;
        private ValueAnimator numberAnim;

        PointView(Context context, int number) {
            super(context);
            this.number = number; this.oldNumber = number;
        }

        void setSelectedImmediate(boolean selected) {
            cancelSelection();
            selectedTarget = selected ? 1f : 0f;
            selection = selectedTarget;
            invalidate();
        }

        void setSelected(boolean selected, boolean animate) {
            float target = selected ? 1f : 0f;
            if (target == selectedTarget && (selectionAnim != null || selection == target)) {
                selectedTarget = target;
                return;
            }
            selectedTarget = target;
            cancelSelection();
            if (!animate || !ValueAnimator.areAnimatorsEnabled()
                    || Math.abs(selection - target) < 0.001f) {
                selection = target; invalidate(); return;
            }
            selectionAnim = ValueAnimator.ofFloat(selection, target);
            selectionAnim.setDuration(240L);
            selectionAnim.setInterpolator(new DecelerateInterpolator());
            selectionAnim.addUpdateListener(a -> {
                selection = (Float) a.getAnimatedValue();
                invalidate();
            });
            selectionAnim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animator) {
                    if (selectionAnim != animator) return;
                    selectionAnim = null; selection = target; invalidate();
                }
            });
            selectionAnim.start();
        }

        void animateNumber(int next, boolean animate) {
            if (next == number) return;
            if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
                oldNumber = next; number = next; numberMix = 1f; invalidate(); return;
            }
            cancelNumber();
            oldNumber = number; number = next; numberMix = 0f;
            numberAnim = ValueAnimator.ofFloat(0f, 1f);
            numberAnim.setDuration(200L);
            numberAnim.addUpdateListener(a -> { numberMix = (Float) a.getAnimatedValue(); invalidate(); });
            numberAnim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animator) {
                    if (numberAnim != animator) return;
                    numberAnim = null; numberMix = 1f; oldNumber = next; invalidate();
                }
            });
            numberAnim.start();
        }

        void animateAppear(Runnable onEnd) {
            cancelAppear();
            appear = 0f;
            if (!ValueAnimator.areAnimatorsEnabled()) {
                appear = 1f; invalidate(); onEnd.run(); return;
            }
            appearAnim = ValueAnimator.ofFloat(0f, 1f);
            appearAnim.setDuration(260L);
            appearAnim.setInterpolator(new DecelerateInterpolator());
            appearAnim.addUpdateListener(a -> { appear = (Float) a.getAnimatedValue(); invalidate(); });
            appearAnim.addListener(new AnimatorListenerAdapter() {
                private boolean done;
                @Override public void onAnimationEnd(Animator animator) {
                    if (done || appearAnim != animator) return;
                    done = true; appearAnim = null; appear = 1f; invalidate(); onEnd.run();
                }
                @Override public void onAnimationCancel(Animator animator) { }
            });
            appearAnim.start();
            invalidate();
        }

        void animateExit(Runnable onEnd) {
            cancelExit();
            exitProgress = 0f;
            if (!ValueAnimator.areAnimatorsEnabled()) {
                exitProgress = 1f; invalidate(); onEnd.run(); return;
            }
            exitAnim = ValueAnimator.ofFloat(0f, 1f);
            exitAnim.setDuration(220L);
            exitAnim.addUpdateListener(a -> { exitProgress = (Float) a.getAnimatedValue(); invalidate(); });
            exitAnim.addListener(new AnimatorListenerAdapter() {
                private boolean done;
                @Override public void onAnimationEnd(Animator animator) {
                    if (done || exitAnim != animator) return;
                    done = true; exitAnim = null; exitProgress = 1f; invalidate(); onEnd.run();
                }
                @Override public void onAnimationCancel(Animator animator) { }
            });
            exitAnim.start();
            invalidate();
        }

        boolean isAnimating() {
            return (appearAnim != null && appearAnim.isRunning()) || (exitAnim != null && exitAnim.isRunning())
                    || (selectionAnim != null && selectionAnim.isRunning()) || (numberAnim != null && numberAnim.isRunning());
        }

        private void cancelSelection() {
            if (selectionAnim != null) { selectionAnim.removeAllListeners(); selectionAnim.removeAllUpdateListeners(); selectionAnim.cancel(); selectionAnim = null; }
        }
        private void cancelAppear() {
            if (appearAnim != null) { appearAnim.removeAllListeners(); appearAnim.removeAllUpdateListeners(); appearAnim.cancel(); appearAnim = null; }
        }
        private void cancelExit() {
            if (exitAnim != null) { exitAnim.removeAllListeners(); exitAnim.removeAllUpdateListeners(); exitAnim.cancel(); exitAnim = null; }
        }
        private void cancelNumber() {
            if (numberAnim != null) { numberAnim.removeAllListeners(); numberAnim.removeAllUpdateListeners(); numberAnim.cancel(); numberAnim = null; }
        }
        void cancelAnimations() {
            cancelSelection(); cancelAppear(); cancelExit(); cancelNumber();
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float appearAlpha = Math.max(0f, Math.min(1f, appear));
            float exit = Math.max(0f, Math.min(1f, exitProgress));
            float alpha = appearAlpha * (1f - exit);
            if (alpha <= 0.001f) return;
            float scale = (0.72f + 0.28f * appear) * (1f - 0.30f * exit);
            canvas.save();
            canvas.scale(scale, scale, cx, cy);
            float sel = Math.max(0f, Math.min(1f, selection));
            float radius = UiKit.dp(getContext(), 14.5f + 1.5f * sel);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF202430);
            paint.setAlpha(Math.round((52f + 56f * sel) * alpha));
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(UiKit.dp(getContext(), 2.1f + 0.6f * sel));
            paint.setColor(UiKit.ROSE);
            paint.setAlpha(Math.round((200f + 55f * sel) * alpha));
            canvas.drawCircle(cx, cy, radius, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(UiKit.dp(getContext(), 11.2f + 0.6f * sel));
            Paint.FontMetrics metrics = paint.getFontMetrics();
            float baseline = cy - (metrics.ascent + metrics.descent) / 2f;
            paint.setColor(0xFFFAF4EC);
            if (numberMix < 1f) {
                paint.setAlpha(Math.round(255f * (1f - numberMix) * alpha));
                canvas.drawText(Integer.toString(oldNumber), cx, baseline, paint);
                paint.setAlpha(Math.round(255f * numberMix * alpha));
                canvas.drawText(Integer.toString(number), cx, baseline, paint);
            } else {
                paint.setAlpha(Math.round(255f * alpha));
                canvas.drawText(Integer.toString(number), cx, baseline, paint);
            }
            canvas.restore();
        }
    }
}
