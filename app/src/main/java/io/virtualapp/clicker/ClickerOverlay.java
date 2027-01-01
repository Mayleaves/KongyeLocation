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
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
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

/** A visually half-docked entry with a full touch target, and explicit expandable controls. */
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
        if ((bubble != null && bubble.getParent() == null) || (panel != null && panel.getParent() == null)) hide();
        this.frame = frame;
        this.profile = profile;
        stateText = message;
        if (manager == null || frame.safe.right - frame.safe.left < dp(48) || frame.safe.bottom - frame.safe.top < dp(48)) return false;
        try {
            if (panel == null && bubble == null) {
                UiKit.syncTheme(context);
                int[] saved = store.panel(frame.width, frame.height, frame.rotation);
                rightEdge = saved == null || ClickerDock.rightSide(saved[0], dp(48), frame.safe);
                addBubble(saved == null ? Math.round(frame.safe.top) + dp(72) : saved[1]);
            }
            positionControls();
            if (expanded) {
                if (marker == null) addMarker();
                else if (!pointDragging) positionMarker();
            }
            applyState();
            return true;
        } catch (RuntimeException unavailable) { hide(); return false; }
    }

    void state(String message, boolean running, boolean inFlight, boolean mayStart, boolean mayResume) {
        this.stateText = message;
        this.running = running;
        this.inFlight = inFlight;
        this.mayStart = mayStart;
        this.mayResume = mayResume;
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
        return id >= 0 && (id == windowId(bubble) || id == windowId(panel) || id == windowId(marker) || id == windowId(closeTarget));
    }
    boolean ownsWindow(AccessibilityWindowInfo window) { return ownsInfo(window, false); }
    boolean ownsLiveWindow(AccessibilityWindowInfo window) { return ownsInfo(window, true); }

    private boolean ownsInfo(AccessibilityWindowInfo window, boolean liveOnly) {
        if (window == null || window.getType() != windowType) return false;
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
        return matches(bubble, token) || matches(panel, token) || matches(marker, token) || matches(closeTarget, token);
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
            removePanel();
            listener.panelMoved(bubbleParams.x, bubbleParams.y);
            applyState();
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
        if (frame == null || dragging || expanded) return;
        listener.pause();
        stopDockAnimation();
        int y = bubbleParams == null ? Math.round(frame.safe.top) + dp(8) : bubbleParams.y;
        try {
            int width = Math.min(dp(196), (int) (frame.safe.right - frame.safe.left));
            if (width < dp(144)) return;
            LinearLayout controls = buildPanel();
            controls.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int height = controls.getMeasuredHeight();
            if (height > frame.safe.bottom - frame.safe.top) return;
            panel = owned("controls");
            panel.addView(controls, new FrameLayout.LayoutParams(-1, -1));
            panelParams = params(width, height, false, panel);
            panelParams.x = rightEdge ? (int) frame.safe.right - width : (int) frame.safe.left;
            panelParams.y = panelY(y, width, height, panelParams.x);
            expanded = true;
            manager.addView(panel, panelParams); // Do not remove the active entry before this exists.
            OwnedFrame added = panel;
            afterLayout(added, () -> { if (panel == added && expanded) { removeBubble(); applyState(); } });
            addMarker();
            applyState();
        } catch (RuntimeException unavailable) {
            removePanel(); removeMarker(); expanded = false; applyState();
        }
    }

    private int panelY(int preferred, int width, int height, int x) {
        int[] choices = {ClickerDock.keepY(preferred, height, frame.safe),
                ClickerDock.keepY(frame.safe.top + dp(8), height, frame.safe),
                ClickerDock.keepY(frame.safe.bottom - height - dp(8), height, frame.safe)};
        if (profile != null && profile.fitsDisplay(frame.width, frame.height, frame.rotation)) {
            for (int y : choices) {
                ClickerGeometry.Bounds box = new ClickerGeometry.Bounds(x, y, x + width, y + height);
                if (ClickerGeometry.allows(profile.x, profile.y, profile.offsetRadiusPx, frame.safe, java.util.Collections.singletonList(box))) return y;
            }
        }
        return choices[0];
    }

    private void collapse() {
        if (!expanded || frame == null) return;
        listener.pause();
        int y = panelParams == null ? Math.round(frame.safe.top) + dp(8) : panelParams.y;
        if (panelParams != null) rightEdge = ClickerDock.rightSide(panelParams.x, panelParams.width, frame.safe);
        removeMarker();
        try { addBubble(y); applyState(); } catch (RuntimeException unavailable) { hide(); }
    }

    private void positionControls() {
        if (dragging || frame == null || dockAnimation != null) return;
        if (bubble != null && bubbleParams != null) {
            int x = ClickerDock.edgeX(rightEdge, dp(48), frame.safe);
            int y = ClickerDock.keepY(bubbleParams.y, dp(48), frame.safe);
            if (x != bubbleParams.x || y != bubbleParams.y) {
                bubbleParams.x = x; bubbleParams.y = y;
                manager.updateViewLayout(bubble, bubbleParams);
            }
        }
        if (panel != null && panelParams != null) {
            int x = clamp(panelParams.x, (int) frame.safe.left, (int) frame.safe.right - panelParams.width);
            int y = ClickerDock.keepY(panelParams.y, panelParams.height, frame.safe);
            if (x != panelParams.x || y != panelParams.y) {
                panelParams.x = x; panelParams.y = y;
                manager.updateViewLayout(panel, panelParams);
            }
        }
    }

    private LinearLayout buildPanel() {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(8), dp(8), dp(8), dp(8));
        content.setBackground(UiKit.squircle(UiKit.sheetSurface(!UiKit.isDark(), false), dp(18)));
        UiKit.applySoftShadow(content, dp(18), dp(6));
        TextView handle = text(context.getString(R.string.kongye_clicker_drag_panel), UiKit.TEXT_2);
        handle.setTextSize(12f); handle.setSingleLine(true); handle.setEllipsize(TextUtils.TruncateAt.END);
        handle.setContentDescription(context.getString(R.string.kongye_clicker_drag_description));
        bindDrag(handle, false);
        content.addView(handle, new LinearLayout.LayoutParams(-1, dp(40)));
        status = text(stateText, UiKit.TEXT_2);
        status.setTextSize(11.5f); status.setMaxLines(2); status.setEllipsize(TextUtils.TruncateAt.END);
        content.addView(status, new LinearLayout.LayoutParams(-1, dp(40)));
        LinearLayout first = row();
        start = button(R.string.kongye_clicker_start, true, listener::start);
        first.addView(start, new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams pauseLayout = new LinearLayout.LayoutParams(0, dp(48), 1); pauseLayout.leftMargin = dp(6);
        first.addView(button(R.string.kongye_clicker_pause, false, listener::pause), pauseLayout);
        content.addView(first, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout.LayoutParams configureLayout = new LinearLayout.LayoutParams(-1, dp(48)); configureLayout.topMargin = dp(6);
        content.addView(button(R.string.kongye_clicker_configure, false, listener::configure), configureLayout);
        LinearLayout last = row();
        last.addView(button(R.string.kongye_clicker_fold, false, this::collapse), new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams closeLayout = new LinearLayout.LayoutParams(0, dp(48), 1); closeLayout.leftMargin = dp(6);
        last.addView(button(R.string.kongye_clicker_close, false, listener::close), closeLayout);
        LinearLayout.LayoutParams lastLayout = new LinearLayout.LayoutParams(-1, dp(48)); lastLayout.topMargin = dp(6);
        content.addView(last, lastLayout);
        return content;
    }

    private void bindDrag(View handle, boolean ball) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            final ClickerPointerGesture pointer = new ClickerPointerGesture();
            float downX, downY;
            int originalX, originalY;
            private void beginDrag(View view, WindowManager.LayoutParams layout) {
                cancelLongPress(); dragging = true;
                originalX = layout.x; originalY = layout.y;
                if (ball) setBubbleDocked(false);
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showCloseTarget(); applyState();
            }
            @Override public boolean onTouch(View view, MotionEvent event) {
                WindowManager.LayoutParams layout = ball ? bubbleParams : panelParams;
                if (layout == null || frame == null) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        listener.pause(); cancelLongPress(); stopDockAnimation();
                        downX = event.getRawX(); downY = event.getRawY(); pointer.down(downX, downY);
                        view.setAlpha(0.9f);
                        pendingLongPress = () -> {
                            pendingLongPress = null;
                            if (frame != null && (ball ? bubbleParams : panelParams) == layout && pointer.longPress()) beginDrag(view, layout);
                        };
                        ui.postDelayed(pendingLongPress, ViewConfiguration.getLongPressTimeout());
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (pointer.move(event.getRawX(), event.getRawY(), ViewConfiguration.get(context).getScaledTouchSlop())) beginDrag(view, layout);
                        if (!pointer.dragging()) return true;
                        layout.x = clamp(originalX + Math.round(event.getRawX() - downX), (int) frame.safe.left, (int) frame.safe.right - layout.width);
                        layout.y = ClickerDock.keepY(originalY + event.getRawY() - downY, layout.height, frame.safe);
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
                        if (wasDragging) { if (ball) dockBubble(); else collapse(); }
                        else if (ball && tap) view.performClick();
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
        listener.panelMoved(bubbleParams.x, bubbleParams.y);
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

    private void addMarker() {
        if (!expanded || frame == null || profile == null || marker != null) return;
        marker = owned("point");
        marker.addView(new PointView(context), new FrameLayout.LayoutParams(-1, -1));
        marker.setContentDescription(context.getString(R.string.kongye_clicker_drag_point));
        int size = dp(44);
        markerParams = params(size, size, clickThrough, marker);
        positionMarkerParams();
        if (!clickThrough) bindPointDrag(marker);
        manager.addView(marker, markerParams);
    }
    private void positionMarker() {
        int x = markerParams.x, y = markerParams.y; positionMarkerParams();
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
                        pointDragging = true; listener.pause();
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
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        pointDragging = false; if (marker != null) positionMarker(); listener.pause(); return true;
                    default: return true;
                }
            }
        });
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

    private TextView button(int label, boolean primary, Runnable action) {
        TextView button = text(context.getString(label), primary ? 0xFFFAF4EC : UiKit.INK);
        button.setTypeface(null, Typeface.BOLD); button.setContentDescription(context.getString(label));
        button.setBackground(UiKit.squircle(primary ? UiKit.ROSE : UiKit.CHIP, dp(12)));
        UiKit.bindPressScale(button, 0.97f, action, null);
        if (label != R.string.kongye_clicker_start) button.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && view.isEnabled()) listener.pause();
            return false;
        });
        return button;
    }
    private TextView text(String label, int color) {
        TextView view = new TextView(context); view.setText(label); view.setTextColor(color); view.setTextSize(14f);
        view.setGravity(Gravity.CENTER); view.setIncludeFontPadding(false); return view;
    }
    private LinearLayout row() { LinearLayout row = new LinearLayout(context); row.setOrientation(LinearLayout.HORIZONTAL); return row; }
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

    void hide() {
        cancelLongPress(); stopDockAnimation(); removeCloseTarget(); removeMarker(); removePanel(); removeBubble();
        frame = null; profile = null; expanded = false; dragging = false; pointDragging = false;
    }
    void destroy() { hide(); retiredWindowIds.clear(); retiredTokens.clear(); ui.removeCallbacksAndMessages(null); }
    private void removePanel() { removeOwned(panel); panel = null; panelParams = null; status = null; start = null; }
    private void removeBubble() { removeOwned(bubble); bubble = null; bubbleGlyph = null; bubbleParams = null; }
    private void removeMarker() { removeOwned(marker); marker = null; markerParams = null; }
    private OwnedFrame owned(String kind) { return new OwnedFrame(context, ownerToken + ":" + kind + "_" + (++nextWindow)); }
    private void removeOwned(OwnedFrame view) {
        if (view == null) return;
        int id = windowId(view);
        if (id >= 0) { if (retiredWindowIds.size() == 16) retiredWindowIds.removeFirst(); retiredWindowIds.addLast(id); }
        if (retiredTokens.size() == 16) retiredTokens.removeFirst(); retiredTokens.addLast(view.token);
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
        OwnedFrame(Context context, String token) { super(context); this.token = token; setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES); }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) { super.onInitializeAccessibilityNodeInfo(info); info.getExtras().putString(WINDOW_TOKEN, token); }
    }
    private static final class BubbleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean busy, half, right;
        BubbleView(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) - UiKit.dp(getContext(), 2);
            paint.setStyle(Paint.Style.FILL); paint.setColor(busy ? 0xFF38845B : UiKit.ROSE); canvas.drawCircle(x, y, r, paint);
            // An inward chevron remains in the visible half; it is not the crosshair click point.
            float cx = half ? (right ? x / 2f : x * 1.5f) : x;
            float d = UiKit.dp(getContext(), 4), h = UiKit.dp(getContext(), 6);
            float direction = half && right ? -1f : 1f;
            paint.setColor(Color.WHITE); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(UiKit.dp(getContext(), 2.5f)); paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(cx - direction * d, y - h, cx + direction * d, y, paint);
            canvas.drawLine(cx + direction * d, y, cx - direction * d, y + h, paint);
        }
    }
    private static final class PointView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        PointView(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) - UiKit.dp(getContext(), 3);
            paint.setStyle(Paint.Style.FILL); paint.setColor(UiKit.ROSE_SOFT); canvas.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(UiKit.dp(getContext(), 2)); paint.setColor(UiKit.ROSE); canvas.drawCircle(x, y, r, paint);
            float d = UiKit.dp(getContext(), 7); canvas.drawLine(x - d, y, x + d, y, paint); canvas.drawLine(x, y - d, x, y + d, paint);
        }
    }
}
