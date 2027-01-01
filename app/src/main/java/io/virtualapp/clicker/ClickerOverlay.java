package io.virtualapp.clicker;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.UUID;

import io.virtualapp.R;
import io.virtualapp.ui.UiKit;

/** A docked half-bubble, expandable controls and a local long-press close target. */
final class ClickerOverlay {
    interface Listener {
        void start();
        void pause();
        void configure();
        void hide();
        void close();
        void pointMoved(float x, float y);
        void panelMoved(int x, int y);
        void insetsChanged(int left, int top, int right, int bottom);
    }

    private static final String WINDOW_TOKEN = "io.virtualapp.clicker.window";
    private static final long IDLE_FOLD_MS = 5_000L;
    private final Context context;
    private final WindowManager manager;
    private final ClickerStore store;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final String ownerToken = UUID.randomUUID().toString();
    private final ArrayDeque<Integer> retiredWindowIds = new ArrayDeque<>();
    private final ArrayDeque<String> retiredTokens = new ArrayDeque<>();
    private final int[] reportedInsets = new int[4];
    private long nextWindow;
    private OwnedFrame bubble;
    private BubbleView bubbleGlyph;
    private OwnedFrame panel;
    private TextView status;
    private TextView start;
    private OwnedFrame marker;
    private OwnedFrame closeTarget;
    private TextView closeLabel;
    private WindowManager.LayoutParams bubbleParams;
    private WindowManager.LayoutParams panelParams;
    private WindowManager.LayoutParams markerParams;
    private ClickerAccessibilityService.Frame frame;
    private ClickerProfile profile;
    private boolean expanded;
    private boolean rightEdge = true;
    private boolean clickThrough;
    private boolean dragging;
    private boolean pointDragging;
    private boolean running;
    private boolean inFlight;
    private boolean mayStart;
    private boolean mayResume;
    private String stateText = "";
    private ValueAnimator dockAnimation;
    private Runnable pendingLongPress;
    private final Runnable idleFold = () -> {
        if (expanded && !running && !inFlight && !dragging && !pointDragging) collapse();
    };

    ClickerOverlay(Context context, ClickerStore store, Listener listener) {
        this.context = context;
        this.manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.store = store;
        this.listener = listener;
    }

    boolean show(ClickerAccessibilityService.Frame frame, ClickerProfile profile, String message) {
        // WindowManager can remove a window while its Java field is still present. A view
        // awaiting its first traversal has a parent already; only recover truly removed roots.
        if ((bubble != null && bubble.getParent() == null) || (panel != null && panel.getParent() == null)) hide();
        this.frame = frame;
        this.profile = profile;
        stateText = message;
        if (manager == null) return false;
        try {
            if (panel == null && bubble == null) {
                UiKit.syncTheme(context);
                int[] saved = store.panel(frame.width, frame.height, frame.rotation);
                rightEdge = saved == null || ClickerDock.rightSide(saved[0], dp(48), frame.safe);
                int y = saved == null ? Math.round(frame.safe.top) + dp(72) : saved[1];
                addBubble(ClickerDock.keepY(y, dp(48), frame.safe));
            }
            if (expanded) {
                if (marker == null) addMarker();
                else if (!pointDragging) positionMarker();
            }
            applyState();
            return true;
        } catch (RuntimeException unavailable) {
            hide();
            return false;
        }
    }

    void state(String message, boolean running, boolean inFlight, boolean mayStart, boolean mayResume) {
        boolean wasBusy = this.running || this.inFlight;
        this.stateText = message;
        this.running = running;
        this.inFlight = inFlight;
        this.mayStart = mayStart;
        this.mayResume = mayResume;
        if (running || inFlight) ui.removeCallbacks(idleFold);
        else if (wasBusy) scheduleFold();
        boolean nextThrough = running || inFlight;
        if (clickThrough != nextThrough) {
            clickThrough = nextThrough;
            removeMarker();
            if (expanded && frame != null && profile != null) {
                try { addMarker(); } catch (RuntimeException unavailable) { hide(); }
            }
        }
        applyState();
    }

    private void applyState() {
        if (status != null) status.setText(stateText);
        if (start != null) {
            start.setText(mayResume ? R.string.kongye_clicker_resume : R.string.kongye_clicker_start);
            start.setEnabled(expanded && !running && !inFlight && mayStart && !dragging && !pointDragging);
            start.setAlpha(start.isEnabled() ? 1f : 0.55f);
        }
        if (bubbleGlyph != null) { bubbleGlyph.busy = running; bubbleGlyph.invalidate(); }
    }

    boolean isExpanded() { return expanded; }
    boolean visible() { return sized(panel) || sized(bubble); }
    private static boolean sized(View view) { return attached(view) && view.getWidth() > 0 && view.getHeight() > 0; }
    boolean ownsWindow(int id) { return id >= 0 && (ownsLiveWindow(id) || retiredWindowIds.contains(id)); }
    boolean ownsLiveWindow(int id) {
        return id >= 0 && (id == windowId(bubble) || id == windowId(panel)
                || id == windowId(marker) || id == windowId(closeTarget));
    }
    boolean ownsWindow(AccessibilityWindowInfo window) { return ownsInfo(window, false); }
    boolean ownsLiveWindow(AccessibilityWindowInfo window) { return ownsInfo(window, true); }

    private boolean ownsInfo(AccessibilityWindowInfo window, boolean liveOnly) {
        if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return false;
        if (liveOnly ? ownsLiveWindow(window.getId()) : ownsWindow(window.getId())) return true;
        AccessibilityNodeInfo root = null;
        try {
            root = window.getRoot();
            if (root == null || !context.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
            // Extras are examined only on the module's own overlay roots, never on a target app.
            String token = root.getExtras().getString(WINDOW_TOKEN);
            return token != null && (liveToken(token) || (!liveOnly && retiredTokens.contains(token)));
        } catch (RuntimeException unavailable) { return false; }
        finally { if (root != null) root.recycle(); }
    }

    private boolean liveToken(String token) {
        return matches(bubble, token) || matches(panel, token) || matches(marker, token) || matches(closeTarget, token);
    }
    private static boolean matches(OwnedFrame view, String token) { return attached(view) && view.token.equals(token); }
    private static boolean attached(View view) { return view != null && view.isAttachedToWindow(); }

    ClickerGeometry.Bounds controlBounds() {
        OwnedFrame control = expanded ? panel : bubble;
        if (!attached(control) || control.getWidth() == 0 || control.getHeight() == 0 || frame == null) return null;
        int[] location = new int[2]; control.getLocationOnScreen(location);
        return ClickerDock.visible(location[0], location[1], control.getWidth(), control.getHeight(), frame.safe);
    }

    boolean markerAligned(ClickerProfile profile) {
        if (!expanded || !attached(marker) || pointDragging || profile == null) return false;
        int[] position = new int[2]; marker.getLocationOnScreen(position);
        return Math.abs(position[0] + marker.getWidth() / 2f - profile.x) <= 1f
                && Math.abs(position[1] + marker.getHeight() / 2f - profile.y) <= 1f;
    }

    private void addBubble(int y) {
        expanded = false;
        int size = dp(48);
        bubble = owned("bubble");
        bubble.setClipChildren(true);
        bubbleGlyph = new BubbleView(context);
        bubbleGlyph.setTag("clicker-bubble");
        bubbleGlyph.setContentDescription(context.getString(R.string.kongye_clicker_bubble_description));
        FrameLayout.LayoutParams glyph = new FrameLayout.LayoutParams(size, size);
        glyph.leftMargin = rightEdge ? 0 : -size / 2;
        bubble.addView(bubbleGlyph, glyph);
        bubbleParams = params(size / 2, size, false);
        bubbleParams.x = ClickerDock.edgeX(rightEdge, size, frame.safe);
        bubbleParams.y = ClickerDock.keepY(y, size, frame.safe);
        bindDrag(bubbleGlyph, true);
        bubbleGlyph.setOnClickListener(view -> expand());
        // Voice/keyboard users have a direct route to expanded controls and its Close button.
        bubbleGlyph.setOnLongClickListener(view -> { expand(); return true; });
        bindInsets(bubble);
        manager.addView(bubble, bubbleParams);
        bubble.requestApplyInsets();
    }

    private void expand() {
        if (frame == null || dragging || expanded) return;
        listener.pause();
        ui.removeCallbacks(idleFold);
        stopDockAnimation();
        int y = bubbleParams == null ? Math.round(frame.safe.top) + dp(8) : bubbleParams.y;
        removeBubble();
        try {
            int width = Math.min(dp(196), (int) (frame.safe.right - frame.safe.left));
            if (width < dp(144)) { hide(); return; }
            LinearLayout controls = buildPanel();
            controls.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int height = controls.getMeasuredHeight();
            if (height > frame.safe.bottom - frame.safe.top) { hide(); return; }
            panel = owned("controls");
            panel.addView(controls, new FrameLayout.LayoutParams(-1, -1));
            panelParams = params(width, height, false);
            panelParams.x = rightEdge ? (int) frame.safe.right - width : (int) frame.safe.left;
            panelParams.y = panelY(y, width, height, panelParams.x);
            expanded = true;
            bindInsets(panel);
            manager.addView(panel, panelParams);
            panel.requestApplyInsets();
            addMarker();
            applyState();
            scheduleFold();
        } catch (RuntimeException unavailable) { hide(); }
    }

    private int panelY(int preferred, int width, int height, int x) {
        int[] choices = {ClickerDock.keepY(preferred, height, frame.safe),
                ClickerDock.keepY(frame.safe.top + dp(8), height, frame.safe),
                ClickerDock.keepY(frame.safe.bottom - height - dp(8), height, frame.safe)};
        if (profile != null && profile.fitsDisplay(frame.width, frame.height, frame.rotation)) {
            for (int y : choices) {
                ClickerGeometry.Bounds box = new ClickerGeometry.Bounds(x, y, x + width, y + height);
                if (ClickerGeometry.allows(profile.x, profile.y, profile.offsetRadiusPx, frame.safe,
                        java.util.Collections.singletonList(box))) return y;
            }
        }
        return choices[0];
    }

    private void collapse() {
        if (!expanded || frame == null) return;
        listener.pause();
        int y = panelParams == null ? Math.round(frame.safe.top) + dp(8) : panelParams.y;
        if (panelParams != null) rightEdge = ClickerDock.rightSide(panelParams.x, panelParams.width, frame.safe);
        ui.removeCallbacks(idleFold);
        removeMarker();
        removePanel();
        try { addBubble(y); applyState(); } catch (RuntimeException unavailable) { hide(); }
    }

    private LinearLayout buildPanel() {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(8), dp(8), dp(8), dp(8));
        content.setBackground(UiKit.squircle(UiKit.sheetSurface(!UiKit.isDark(), false), dp(18)));
        UiKit.applySoftShadow(content, dp(18), dp(6));
        TextView handle = text(context.getString(R.string.kongye_clicker_drag_panel), UiKit.TEXT_2);
        handle.setTextSize(12f);
        handle.setSingleLine(true);
        handle.setEllipsize(TextUtils.TruncateAt.END);
        handle.setContentDescription(context.getString(R.string.kongye_clicker_drag_description));
        bindDrag(handle, false);
        content.addView(handle, new LinearLayout.LayoutParams(-1, dp(40)));
        status = text(stateText, UiKit.TEXT_2);
        status.setTextSize(11.5f);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        content.addView(status, new LinearLayout.LayoutParams(-1, dp(40)));
        LinearLayout first = row();
        start = button(R.string.kongye_clicker_start, true, listener::start);
        first.addView(start, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView pause = button(R.string.kongye_clicker_pause, false, listener::pause);
        LinearLayout.LayoutParams pauseLayout = new LinearLayout.LayoutParams(0, dp(48), 1);
        pauseLayout.leftMargin = dp(6);
        first.addView(pause, pauseLayout);
        content.addView(first, new LinearLayout.LayoutParams(-1, dp(48)));
        TextView configure = button(R.string.kongye_clicker_configure, false, listener::configure);
        LinearLayout.LayoutParams configureLayout = new LinearLayout.LayoutParams(-1, dp(48));
        configureLayout.topMargin = dp(6);
        content.addView(configure, configureLayout);
        LinearLayout last = row();
        last.addView(button(R.string.kongye_clicker_fold, false, this::collapse), new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams closeLayout = new LinearLayout.LayoutParams(0, dp(48), 1);
        closeLayout.leftMargin = dp(6);
        last.addView(button(R.string.kongye_clicker_close, false, listener::close), closeLayout);
        LinearLayout.LayoutParams lastLayout = new LinearLayout.LayoutParams(-1, dp(48));
        lastLayout.topMargin = dp(6);
        content.addView(last, lastLayout);
        return content;
    }

    private void bindInsets(View root) {
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left, top, right, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left; top = bars.top; right = bars.right; bottom = bars.bottom;
            } else {
                left = Math.max(insets.getStableInsetLeft(), insets.getSystemWindowInsetLeft());
                top = Math.max(insets.getStableInsetTop(), insets.getSystemWindowInsetTop());
                right = Math.max(insets.getStableInsetRight(), insets.getSystemWindowInsetRight());
                bottom = Math.max(insets.getStableInsetBottom(), insets.getSystemWindowInsetBottom());
                if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                    left = Math.max(left, insets.getDisplayCutout().getSafeInsetLeft());
                    top = Math.max(top, insets.getDisplayCutout().getSafeInsetTop());
                    right = Math.max(right, insets.getDisplayCutout().getSafeInsetRight());
                    bottom = Math.max(bottom, insets.getDisplayCutout().getSafeInsetBottom());
                }
            }
            // Small windows report relative insets. Never replace a known display clearance
            // with a smaller value just because controls were folded or moved away from a bar.
            int[] next = {left, top, right, bottom};
            boolean changed = false;
            for (int i = 0; i < 4; i++) if (next[i] > reportedInsets[i]) { reportedInsets[i] = next[i]; changed = true; }
            if (changed) listener.insetsChanged(reportedInsets[0], reportedInsets[1], reportedInsets[2], reportedInsets[3]);
            return insets;
        });
    }

    private void bindDrag(View handle, boolean ball) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int originalX, originalY;
            boolean moved;
            @Override public boolean onTouch(View view, MotionEvent event) {
                WindowManager.LayoutParams layout = ball ? bubbleParams : panelParams;
                if (layout == null || frame == null) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        listener.pause();
                        cancelLongPress();
                        ui.removeCallbacks(idleFold);
                        stopDockAnimation();
                        downX = event.getRawX(); downY = event.getRawY(); moved = false;
                        view.setAlpha(0.8f);
                        pendingLongPress = () -> {
                            pendingLongPress = null;
                            if (frame == null || (ball ? bubbleParams : panelParams) != layout) return;
                            dragging = true;
                            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                            if (ball) expandBubbleForDrag();
                            WindowManager.LayoutParams current = ball ? bubbleParams : panelParams;
                            originalX = current.x; originalY = current.y;
                            showCloseTarget();
                            applyState();
                        };
                        ui.postDelayed(pendingLongPress, ViewConfiguration.getLongPressTimeout());
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging) {
                            int slop = ViewConfiguration.get(context).getScaledTouchSlop();
                            if (Math.hypot(event.getRawX() - downX, event.getRawY() - downY) > slop) { moved = true; cancelLongPress(); }
                            return true;
                        }
                        layout.x = clamp(originalX + Math.round(event.getRawX() - downX), (int) frame.safe.left,
                                (int) frame.safe.right - layout.width);
                        layout.y = ClickerDock.keepY(originalY + event.getRawY() - downY, layout.height, frame.safe);
                        try { manager.updateViewLayout(ball ? bubble : panel, layout); }
                        catch (RuntimeException unavailable) { listener.close(); return true; }
                        updateCloseTarget(event.getRawX(), event.getRawY());
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        cancelLongPress();
                        view.setAlpha(1f);
                        boolean wasDragging = dragging;
                        boolean delete = event.getActionMasked() == MotionEvent.ACTION_UP && wasDragging
                                && ClickerDock.overClose(event.getRawX(), event.getRawY(), closeBounds());
                        dragging = false;
                        removeCloseTarget();
                        if (delete) { listener.close(); return true; }
                        if (wasDragging) {
                            if (ball) dockBubble(); else collapse();
                        } else if (ball && !moved && event.getActionMasked() == MotionEvent.ACTION_UP) {
                            view.performClick();
                        } else scheduleFold();
                        applyState();
                        return true;
                    default: return true;
                }
            }
        });
    }

    private void expandBubbleForDrag() {
        if (bubble == null || bubbleParams == null || frame == null) return;
        int size = dp(48);
        bubbleParams.width = size;
        bubbleParams.x = rightEdge ? (int) frame.safe.right - size : (int) frame.safe.left;
        FrameLayout.LayoutParams glyph = (FrameLayout.LayoutParams) bubbleGlyph.getLayoutParams();
        glyph.leftMargin = 0;
        bubbleGlyph.setLayoutParams(glyph);
        manager.updateViewLayout(bubble, bubbleParams);
    }

    private void dockBubble() {
        if (bubble == null || bubbleParams == null || frame == null) return;
        int size = dp(48);
        rightEdge = ClickerDock.rightSide(bubbleParams.x, size, frame.safe);
        int from = bubbleParams.x;
        int fullX = rightEdge ? (int) frame.safe.right - size : (int) frame.safe.left;
        int direction = rightEdge ? 1 : -1;
        if (!ValueAnimator.areAnimatorsEnabled()) { finishDock(); return; }
        dockAnimation = ValueAnimator.ofFloat(0f, 1f);
        dockAnimation.setDuration(220L);
        dockAnimation.addUpdateListener(animation -> {
            if (bubble == null || bubbleParams == null) return;
            float value = (Float) animation.getAnimatedValue();
            bubbleParams.x = Math.round(from + (fullX - from) * value);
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
        int size = dp(48);
        bubbleGlyph.setTranslationX(0f);
        FrameLayout.LayoutParams glyph = (FrameLayout.LayoutParams) bubbleGlyph.getLayoutParams();
        glyph.leftMargin = rightEdge ? 0 : -size / 2;
        bubbleGlyph.setLayoutParams(glyph);
        bubbleParams.width = size / 2;
        bubbleParams.x = ClickerDock.edgeX(rightEdge, size, frame.safe);
        try { manager.updateViewLayout(bubble, bubbleParams); }
        catch (RuntimeException unavailable) { listener.close(); return; }
        listener.panelMoved(bubbleParams.x, bubbleParams.y);
    }

    private void showCloseTarget() {
        if (closeTarget != null || frame == null) return;
        closeTarget = owned("delete");
        closeLabel = text(context.getString(R.string.kongye_clicker_drag_close), Color.WHITE);
        closeLabel.setTextSize(13f);
        closeLabel.setBackground(UiKit.squircle(0xE6B3261E, dp(28)));
        closeLabel.setContentDescription(context.getString(R.string.kongye_clicker_drag_close));
        closeTarget.addView(closeLabel, new FrameLayout.LayoutParams(-1, -1));
        int width = Math.min(dp(176), (int) (frame.safe.right - frame.safe.left));
        int height = Math.min(dp(64), (int) (frame.safe.bottom - frame.safe.top));
        WindowManager.LayoutParams layout = params(width, height, true);
        layout.x = Math.round((frame.safe.left + frame.safe.right - width) / 2f);
        layout.y = Math.round(Math.max(frame.safe.top, frame.safe.bottom - height - dp(12)));
        try { manager.addView(closeTarget, layout); }
        catch (RuntimeException unavailable) { removeCloseTarget(); }
    }

    private ClickerGeometry.Bounds closeBounds() {
        if (!attached(closeTarget)) return null;
        int[] where = new int[2]; closeTarget.getLocationOnScreen(where);
        return new ClickerGeometry.Bounds(where[0], where[1], where[0] + closeTarget.getWidth(), where[1] + closeTarget.getHeight());
    }
    private void updateCloseTarget(float x, float y) {
        if (closeLabel == null) return;
        boolean over = ClickerDock.overClose(x, y, closeBounds());
        closeLabel.setText(over ? R.string.kongye_clicker_release_close : R.string.kongye_clicker_drag_close);
        closeLabel.setBackground(UiKit.squircle(over ? 0xFFF34F45 : 0xE6B3261E, dp(28)));
    }
    private void removeCloseTarget() { removeOwned(closeTarget); closeTarget = null; closeLabel = null; }

    private void addMarker() {
        if (!expanded || frame == null || profile == null || marker != null) return;
        marker = owned("point");
        marker.addView(new PointView(context), new FrameLayout.LayoutParams(-1, -1));
        marker.setContentDescription(context.getString(R.string.kongye_clicker_drag_point));
        int size = dp(44);
        markerParams = params(size, size, clickThrough);
        positionMarkerParams();
        if (!clickThrough) bindPointDrag(marker);
        manager.addView(marker, markerParams);
    }
    private void positionMarker() {
        int x = markerParams.x, y = markerParams.y;
        positionMarkerParams();
        if (x != markerParams.x || y != markerParams.y) manager.updateViewLayout(marker, markerParams);
    }
    private void positionMarkerParams() {
        float x = profile.fitsDisplay(frame.width, frame.height, frame.rotation) ? profile.x : (frame.safe.left + frame.safe.right) / 2f;
        float y = profile.fitsDisplay(frame.width, frame.height, frame.rotation) ? profile.y : (frame.safe.top + frame.safe.bottom) / 2f;
        markerParams.x = clamp(Math.round(x - markerParams.width / 2f), (int) frame.safe.left, (int) frame.safe.right - markerParams.width);
        markerParams.y = ClickerDock.keepY(y - markerParams.height / 2f, markerParams.height, frame.safe);
    }
    private void bindPointDrag(View point) {
        point.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; int oldX, oldY;
            @Override public boolean onTouch(View view, MotionEvent event) {
                if (markerParams == null || frame == null || clickThrough) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        pointDragging = true; listener.pause(); ui.removeCallbacks(idleFold);
                        downX = event.getRawX(); downY = event.getRawY(); oldX = markerParams.x; oldY = markerParams.y;
                        applyState(); return true;
                    case MotionEvent.ACTION_MOVE:
                        markerParams.x = clamp(oldX + Math.round(event.getRawX() - downX), (int) frame.safe.left, (int) frame.safe.right - markerParams.width);
                        markerParams.y = ClickerDock.keepY(oldY + event.getRawY() - downY, markerParams.height, frame.safe);
                        try { manager.updateViewLayout(marker, markerParams); } catch (RuntimeException unavailable) { listener.close(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        pointDragging = false;
                        int[] where = new int[2]; marker.getLocationOnScreen(where);
                        listener.pointMoved(where[0] + marker.getWidth() / 2f, where[1] + marker.getHeight() / 2f);
                        scheduleFold(); return true;
                    case MotionEvent.ACTION_CANCEL:
                        pointDragging = false;
                        if (marker != null) positionMarker();
                        listener.pause(); scheduleFold(); return true;
                    default: return true;
                }
            }
        });
    }

    private WindowManager.LayoutParams params(int width, int height, boolean notTouchable) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (notTouchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.LEFT;
        layout.windowAnimations = 0;
        layout.setTitle(context.getString(R.string.kongye_clicker_title));
        if (Build.VERSION.SDK_INT >= 30) layout.setFitInsetsTypes(0);
        if (Build.VERSION.SDK_INT >= 28) layout.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
        return layout;
    }

    private TextView button(int label, boolean primary, Runnable action) {
        TextView button = text(context.getString(label), primary ? 0xFFFAF4EC : UiKit.INK);
        button.setTypeface(null, Typeface.BOLD);
        button.setContentDescription(context.getString(label));
        button.setBackground(UiKit.squircle(primary ? UiKit.ROSE : UiKit.CHIP, dp(12)));
        UiKit.bindPressScale(button, 0.97f, () -> { interaction(); action.run(); }, null);
        if (label != R.string.kongye_clicker_start) button.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && view.isEnabled()) { listener.pause(); interaction(); }
            return false;
        });
        return button;
    }
    private TextView text(String label, int color) {
        TextView view = new TextView(context);
        view.setText(label); view.setTextColor(color); view.setTextSize(14f);
        view.setGravity(Gravity.CENTER); view.setIncludeFontPadding(false);
        return view;
    }
    private LinearLayout row() { LinearLayout row = new LinearLayout(context); row.setOrientation(LinearLayout.HORIZONTAL); return row; }
    private void interaction() { ui.removeCallbacks(idleFold); scheduleFold(); }
    private void scheduleFold() {
        ui.removeCallbacks(idleFold);
        if (expanded && !running && !inFlight && !dragging && !pointDragging) ui.postDelayed(idleFold, IDLE_FOLD_MS);
    }
    private void cancelLongPress() { if (pendingLongPress != null) ui.removeCallbacks(pendingLongPress); pendingLongPress = null; }
    private void stopDockAnimation() {
        if (dockAnimation == null) return;
        dockAnimation.removeAllListeners(); dockAnimation.removeAllUpdateListeners(); dockAnimation.cancel(); dockAnimation = null;
    }

    void hide() {
        cancelLongPress(); ui.removeCallbacks(idleFold); stopDockAnimation();
        removeCloseTarget(); removeMarker(); removePanel(); removeBubble();
        frame = null; profile = null; expanded = false; dragging = false; pointDragging = false;
        for (int i = 0; i < 4; i++) reportedInsets[i] = 0;
    }
    void destroy() { hide(); retiredWindowIds.clear(); retiredTokens.clear(); ui.removeCallbacksAndMessages(null); }
    private void removePanel() { removeOwned(panel); panel = null; panelParams = null; status = null; start = null; }
    private void removeBubble() { removeOwned(bubble); bubble = null; bubbleGlyph = null; bubbleParams = null; }
    private void removeMarker() { removeOwned(marker); marker = null; markerParams = null; }
    private OwnedFrame owned(String kind) { return new OwnedFrame(context, ownerToken + ":" + kind + ":" + (++nextWindow)); }
    private void removeOwned(OwnedFrame view) {
        if (view == null) return;
        int id = windowId(view);
        if (id >= 0) { if (retiredWindowIds.size() == 16) retiredWindowIds.removeFirst(); retiredWindowIds.addLast(id); }
        if (retiredTokens.size() == 16) retiredTokens.removeFirst();
        retiredTokens.addLast(view.token);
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

    private static final class OwnedFrame extends FrameLayout {
        final String token;
        OwnedFrame(Context context, String token) {
            super(context); this.token = token; setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.getExtras().putString(WINDOW_TOKEN, token);
        }
    }
    private static final class BubbleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean busy;
        BubbleView(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            float r = Math.min(x, y) - UiKit.dp(getContext(), 2);
            paint.setStyle(Paint.Style.FILL); paint.setColor(busy ? 0xFF38845B : UiKit.ROSE);
            canvas.drawCircle(x, y, r, paint);
            paint.setColor(Color.WHITE); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(UiKit.dp(getContext(), 2));
            canvas.drawCircle(x, y, r * 0.44f, paint);
            canvas.drawLine(x - r * 0.7f, y, x + r * 0.7f, y, paint);
            canvas.drawLine(x, y - r * 0.7f, x, y + r * 0.7f, paint);
        }
    }
    private static final class PointView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        PointView(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            float r = Math.min(x, y) - UiKit.dp(getContext(), 3);
            paint.setStyle(Paint.Style.FILL); paint.setColor(UiKit.ROSE_SOFT); canvas.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(UiKit.dp(getContext(), 2)); paint.setColor(UiKit.ROSE); canvas.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.FILL); paint.setColor(UiKit.INK); canvas.drawCircle(x, y, UiKit.dp(getContext(), 3), paint);
        }
    }
}
