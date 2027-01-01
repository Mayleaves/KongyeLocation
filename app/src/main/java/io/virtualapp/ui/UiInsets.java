package io.virtualapp.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import java.util.List;

/** Shared native Insets handling: backgrounds reach bars, interactive content stays clear. */
public final class UiInsets {
    private UiInsets() { }

    public static final class Values {
        public final int left, top, right, bottom, ime;
        public final boolean imeVisible;
        Values(int left, int top, int right, int bottom, int ime, boolean visible) {
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
            this.ime = ime; this.imeVisible = visible;
        }
        public int contentBottom() { return Math.max(ime, bottom); }
    }

    public interface Listener { void apply(Values insets); }

    /** Do not install an opaque navigation-bar color or the automatic three-button contrast scrim. */
    @SuppressWarnings("deprecation")
    public static void configure(Window window, boolean lightStatus, boolean lightNavigation) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 28) window.setNavigationBarDividerColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (lightStatus) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (lightNavigation) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        window.getDecorView().setSystemUiVisibility(flags);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                int appearance = (lightStatus ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0)
                        | (lightNavigation ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0);
                controller.setSystemBarsAppearance(appearance, mask);
            }
        }
    }

    public static boolean ownerLightStatus(Activity activity) {
        if (Build.VERSION.SDK_INT >= 30 && activity.getWindow().getInsetsController() != null) {
            return (activity.getWindow().getInsetsController().getSystemBarsAppearance()
                    & WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) != 0;
        }
        return (activity.getWindow().getDecorView().getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0;
    }

    public static void content(Activity activity, View root) {
        configure(activity.getWindow(), !UiKit.isDark(), !UiKit.isDark());
        listen(root, insets -> root.setPadding(insets.left, insets.top, insets.right,
                insets.contentBottom()));
    }

    /** One inset application, including intermediate keyboard frames; never sum IME and nav heights. */
    public static void listen(View root, Listener listener) {
        root.setFitsSystemWindows(false);
        final WindowInsets[] finalInsets = new WindowInsets[1];
        final Object[] imeAnimation = new Object[1];
        Runnable settle = () -> {
            imeAnimation[0] = null;
            if (finalInsets[0] != null && root.isAttachedToWindow()) listener.apply(read(root, finalInsets[0]));
        };
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            finalInsets[0] = insets;
            // Android dispatches the END state before onProgress's START state. Do not expose
            // that end layout for a frame, and do not translate the status-bar scrim with IME.
            if (imeAnimation[0] == null) listener.apply(read(view, insets));
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 30) {
            root.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(
                    WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                @Override public void onPrepare(WindowInsetsAnimation animation) {
                    if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                    imeAnimation[0] = animation;
                    root.removeCallbacks(settle);
                    // Android R can cancel between prepare/start without an end callback.
                    root.postDelayed(settle, Math.max(1000L, animation.getDurationMillis() + 100L));
                }
                @Override public WindowInsets onProgress(WindowInsets insets,
                                                         List<WindowInsetsAnimation> running) {
                    listener.apply(read(root, insets));
                    return insets;
                }
                @Override public void onEnd(WindowInsetsAnimation animation) {
                    if (imeAnimation[0] != animation) return;
                    root.removeCallbacks(settle);
                    settle.run();
                }
            });
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { }
                @Override public void onViewDetachedFromWindow(View view) {
                    view.removeCallbacks(settle);
                    imeAnimation[0] = null;
                    finalInsets[0] = null;
                }
            });
        } else {
            // adjustResize can change the root's frame rather than dispatch a typed IME inset.
            root.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                WindowInsets insets = view.getRootWindowInsets();
                if (insets != null) listener.apply(read(view, insets));
            });
        }
        root.requestApplyInsets();
    }

    @SuppressWarnings("deprecation")
    private static Values read(View root, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            boolean visible = insets.isVisible(WindowInsets.Type.ime()) || keyboard > 0;
            return new Values(bars.left, bars.top, bars.right, bars.bottom, Math.max(0, keyboard), visible);
        }
        int left = Math.max(insets.getStableInsetLeft(), insets.getSystemWindowInsetLeft());
        int top = Math.max(insets.getStableInsetTop(), insets.getSystemWindowInsetTop());
        int right = Math.max(insets.getStableInsetRight(), insets.getSystemWindowInsetRight());
        int bottom = insets.getStableInsetBottom();
        if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
            left = Math.max(left, insets.getDisplayCutout().getSafeInsetLeft());
            top = Math.max(top, insets.getDisplayCutout().getSafeInsetTop());
            right = Math.max(right, insets.getDisplayCutout().getSafeInsetRight());
            bottom = Math.max(bottom, insets.getDisplayCutout().getSafeInsetBottom());
        }
        int keyboard = insets.getSystemWindowInsetBottom() > bottom
                ? insets.getSystemWindowInsetBottom() : 0;
        boolean visible = keyboard > bottom;
        if (root.getHeight() > 0) {
            Rect frame = new Rect();
            root.getWindowVisibleDisplayFrame(frame);
            WindowManager manager = (WindowManager) root.getContext().getSystemService(Activity.WINDOW_SERVICE);
            DisplayMetrics display = new DisplayMetrics();
            if (manager != null) manager.getDefaultDisplay().getRealMetrics(display);
            int[] location = new int[2]; root.getLocationOnScreen(location);
            int clearance = UiKit.dp(root.getContext(), 80);
            if (display.heightPixels > 0 && frame.bottom < display.heightPixels - bottom - clearance) {
                visible = true;
                // A resized window already ends above the keyboard. Do not add its height twice.
                if (location[1] + root.getHeight() <= frame.bottom + UiKit.dp(root.getContext(), 4)) keyboard = 0;
                else keyboard = Math.max(keyboard, display.heightPixels - frame.bottom);
            }
        }
        return new Values(left, top, right, visible && keyboard == 0 ? 0 : bottom, keyboard, visible);
    }
}
