package io.virtualapp.clicker;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;

import io.virtualapp.R;
import io.virtualapp.ui.UiKit;

/** Two small accessibility windows: reachable controls and a single draggable/click-through point. */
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

    private final Context context;
    private final WindowManager manager;
    private final ClickerStore store;
    private final Listener listener;
    private final ArrayDeque<Integer> retiredWindowIds = new ArrayDeque<>();
    private LinearLayout panel;
    private TextView status;
    private TextView start;
    private PointView marker;
    private WindowManager.LayoutParams panelParams;
    private WindowManager.LayoutParams markerParams;
    private ClickerAccessibilityService.Frame frame;
    private ClickerProfile profile;
    private boolean clickThrough;
    private boolean pointDragging;

    ClickerOverlay(Context context, ClickerStore store, Listener listener) {
        this.context = context;
        this.manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.store = store;
        this.listener = listener;
    }

    boolean show(ClickerAccessibilityService.Frame frame, ClickerProfile profile, String message) {
        this.frame = frame;
        this.profile = profile;
        if (manager == null) return false;
        try {
            if (panel == null) {
                UiKit.syncTheme(context);
                int width = Math.min(dp(196), (int) (frame.safe.right - frame.safe.left));
                if (width < dp(144)) return false;
                panel = buildPanel();
                panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int height = panel.getMeasuredHeight();
                if (height > frame.safe.bottom - frame.safe.top) {
                    hide();
                    return false;
                }
                int[] saved = store.panel(frame.width, frame.height, frame.rotation);
                int x = saved != null ? saved[0] : Math.round(frame.safe.left) + dp(8);
                int y = saved != null ? saved[1] : Math.round(frame.safe.top) + dp(8);
                panelParams = params(width, height, false);
                panelParams.x = clamp(x, Math.round(frame.safe.left), (int) frame.safe.right - width);
                panelParams.y = clamp(y, Math.round(frame.safe.top), (int) frame.safe.bottom - height);
                manager.addView(panel, panelParams);
                panel.requestApplyInsets();
            }
            if (marker == null) addMarker();
            else if (!pointDragging) positionMarker();
            status.setText(message);
            return true;
        } catch (RuntimeException unavailable) {
            hide();
            return false;
        }
    }

    void state(String message, boolean running, boolean inFlight, boolean mayStart, boolean mayResume) {
        if (panel == null) return;
        status.setText(message);
        start.setText(mayResume ? R.string.kongye_clicker_resume : R.string.kongye_clicker_start);
        start.setEnabled(!running && !inFlight && mayStart && !pointDragging);
        start.setAlpha(start.isEnabled() ? 1f : 0.55f);
        boolean nextClickThrough = running || inFlight;
        if (clickThrough != nextClickThrough) {
            clickThrough = nextClickThrough;
            // Remove the old INPUT window, rather than racing a touchable flag update against
            // the first gesture. The replacement is created NOT_TOUCHABLE from its first frame.
            removeMarker();
            if (frame != null && profile != null) {
                try { addMarker(); }
                catch (RuntimeException unavailable) { hide(); }
            }
        }
    }

    boolean visible() { return panel != null && panel.isAttachedToWindow() && marker != null && marker.isAttachedToWindow(); }

    boolean ownsWindow(int id) {
        return id >= 0 && (ownsLiveWindow(id) || retiredWindowIds.contains(id));
    }

    boolean ownsLiveWindow(int id) {
        return id >= 0 && (windowId(panel) == id || windowId(marker) == id);
    }

    ClickerGeometry.Bounds controlBounds() {
        if (panel == null || !panel.isAttachedToWindow() || panel.getWidth() == 0 || panel.getHeight() == 0) return null;
        int[] position = new int[2];
        panel.getLocationOnScreen(position);
        return new ClickerGeometry.Bounds(position[0], position[1], position[0] + panel.getWidth(), position[1] + panel.getHeight());
    }

    boolean markerAligned(ClickerProfile profile) {
        if (marker == null || !marker.isAttachedToWindow() || pointDragging) return false;
        int[] position = new int[2];
        marker.getLocationOnScreen(position);
        return Math.abs(position[0] + marker.getWidth() / 2f - profile.x) <= 1f
                && Math.abs(position[1] + marker.getHeight() / 2f - profile.y) <= 1f;
    }

    void hide() {
        removeMarker();
        if (panel != null) {
            rememberWindow(panel);
            remove(panel);
        }
        panel = null;
        status = null;
        start = null;
        panelParams = null;
        frame = null;
        profile = null;
        pointDragging = false;
    }

    void destroy() {
        hide();
        retiredWindowIds.clear();
    }

    private LinearLayout buildPanel() {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(8), dp(8), dp(8), dp(8));
        content.setBackground(UiKit.squircleBorder(UiKit.BG, UiKit.LINE, dp(1), dp(18)));
        UiKit.applySoftShadow(content, dp(18), dp(8));
        TextView handle = text(context.getString(R.string.kongye_clicker_drag_panel), UiKit.TEXT_2);
        handle.setTextSize(12f);
        handle.setSingleLine(true);
        handle.setEllipsize(TextUtils.TruncateAt.END);
        handle.setContentDescription(context.getString(R.string.kongye_clicker_drag_panel));
        bindPanelDrag(handle);
        content.addView(handle, new LinearLayout.LayoutParams(-1, dp(40)));
        status = text("", UiKit.TEXT_2);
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
        last.addView(button(R.string.kongye_clicker_hide, false, listener::hide), new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams closeLayout = new LinearLayout.LayoutParams(0, dp(48), 1);
        closeLayout.leftMargin = dp(6);
        last.addView(button(R.string.kongye_clicker_close, false, listener::close), closeLayout);
        LinearLayout.LayoutParams lastLayout = new LinearLayout.LayoutParams(-1, dp(48));
        lastLayout.topMargin = dp(6);
        content.addView(last, lastLayout);
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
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
            listener.insetsChanged(left, top, right, bottom);
            return insets;
        });
        return content;
    }

    private void addMarker() {
        marker = new PointView(context);
        marker.setContentDescription(context.getString(R.string.kongye_clicker_drag_point));
        int size = dp(44);
        markerParams = params(size, size, clickThrough);
        positionMarkerParams();
        if (!clickThrough) bindPointDrag(marker);
        manager.addView(marker, markerParams);
    }

    private void positionMarker() {
        int oldX = markerParams.x;
        int oldY = markerParams.y;
        positionMarkerParams();
        if (oldX != markerParams.x || oldY != markerParams.y) manager.updateViewLayout(marker, markerParams);
    }

    private void positionMarkerParams() {
        float x = profile.fitsDisplay(frame.width, frame.height, frame.rotation)
                ? profile.x : (frame.safe.left + frame.safe.right) / 2f;
        float y = profile.fitsDisplay(frame.width, frame.height, frame.rotation)
                ? profile.y : (frame.safe.top + frame.safe.bottom) / 2f;
        markerParams.x = clamp(Math.round(x - markerParams.width / 2f),
                (int) frame.safe.left, (int) frame.safe.right - markerParams.width);
        markerParams.y = clamp(Math.round(y - markerParams.height / 2f),
                (int) frame.safe.top, (int) frame.safe.bottom - markerParams.height);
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
        if (Build.VERSION.SDK_INT >= 28) {
            layout.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
        }
        return layout;
    }

    private void bindPanelDrag(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downX;
            float downY;
            int oldX;
            int oldY;

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (panelParams == null || frame == null) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        listener.pause();
                        downX = event.getRawX();
                        downY = event.getRawY();
                        oldX = panelParams.x;
                        oldY = panelParams.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        panelParams.x = clamp(oldX + Math.round(event.getRawX() - downX),
                                (int) frame.safe.left, (int) frame.safe.right - panelParams.width);
                        panelParams.y = clamp(oldY + Math.round(event.getRawY() - downY),
                                (int) frame.safe.top, (int) frame.safe.bottom - panelParams.height);
                        try { manager.updateViewLayout(panel, panelParams); }
                        catch (RuntimeException unavailable) { listener.close(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        listener.panelMoved(panelParams.x, panelParams.y);
                        return true;
                    default: return true;
                }
            }
        });
    }

    private void bindPointDrag(View point) {
        point.setOnTouchListener(new View.OnTouchListener() {
            float downX;
            float downY;
            int oldX;
            int oldY;

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (markerParams == null || frame == null || clickThrough) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        pointDragging = true;
                        listener.pause();
                        downX = event.getRawX();
                        downY = event.getRawY();
                        oldX = markerParams.x;
                        oldY = markerParams.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        markerParams.x = clamp(oldX + Math.round(event.getRawX() - downX),
                                (int) frame.safe.left, (int) frame.safe.right - markerParams.width);
                        markerParams.y = clamp(oldY + Math.round(event.getRawY() - downY),
                                (int) frame.safe.top, (int) frame.safe.bottom - markerParams.height);
                        try { manager.updateViewLayout(marker, markerParams); }
                        catch (RuntimeException unavailable) { listener.close(); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        pointDragging = false;
                        int[] position = new int[2];
                        marker.getLocationOnScreen(position);
                        listener.pointMoved(position[0] + marker.getWidth() / 2f, position[1] + marker.getHeight() / 2f);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        pointDragging = false;
                        if (marker != null) positionMarker();
                        listener.pause();
                        return true;
                    default: return true;
                }
            }
        });
    }

    private TextView button(int label, boolean primary, Runnable action) {
        TextView button = text(context.getString(label), primary ? 0xFFFAF4EC : UiKit.INK);
        button.setTypeface(null, Typeface.BOLD);
        button.setContentDescription(context.getString(label));
        button.setBackground(UiKit.squircle(primary ? UiKit.ROSE : UiKit.CHIP, dp(12)));
        UiKit.bindPressScale(button, 0.97f, action, null);
        if (label != R.string.kongye_clicker_start) {
            // Stop on DOWN: dispatchGesture can cancel a user's touch before its click/UP.
            // Hide/configure/close also pause immediately, then perform their action on click.
            button.setOnTouchListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && view.isEnabled()) listener.pause();
                return false;
            });
        }
        return button;
    }

    private TextView text(String label, int color) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextColor(color);
        view.setTextSize(14f);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        return view;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private void removeMarker() {
        if (marker != null) {
            rememberWindow(marker);
            remove(marker);
        }
        marker = null;
        markerParams = null;
    }

    /** Use the public SDK node API, and examine only this module's own attached views. */
    private static int windowId(View view) {
        if (view == null || !view.isAttachedToWindow()) return -1;
        AccessibilityNodeInfo node = null;
        try {
            node = view.createAccessibilityNodeInfo();
            return node != null ? node.getWindowId() : -1;
        } catch (RuntimeException unavailable) {
            return -1;
        } finally {
            if (node != null) node.recycle();
        }
    }

    private void rememberWindow(View view) {
        int id = windowId(view);
        if (id < 0) return;
        if (retiredWindowIds.size() == 16) retiredWindowIds.removeFirst();
        retiredWindowIds.addLast(id);
    }

    private void remove(View view) {
        view.animate().cancel();
        try { manager.removeViewImmediate(view); }
        catch (RuntimeException alreadyRemoved) { /* No injection or restart on removal failure. */ }
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(value, Math.max(min, max))); }
    private int dp(float value) { return UiKit.dp(context, value); }

    private static final class PointView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        PointView(Context context) { super(context); }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = Math.min(cx, cy) - UiKit.dp(getContext(), 3);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiKit.ROSE_SOFT);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(UiKit.dp(getContext(), 2));
            paint.setColor(UiKit.ROSE);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiKit.INK);
            canvas.drawCircle(cx, cy, UiKit.dp(getContext(), 3), paint);
        }
    }
}
