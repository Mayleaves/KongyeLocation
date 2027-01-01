package io.virtualapp.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.support.design.widget.BottomSheetBehavior;
import android.support.design.widget.BottomSheetDialog;
import android.support.design.widget.CoordinatorLayout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.virtualapp.R;

/** A real, draggable bottom sheet. Only its top corners round; status bars are never dimmed. */
public final class KSheet {
    private final Activity activity;
    private final AnimatedSheetDialog dialog;
    private final LinearLayout contentContainer;
    private final FrameLayout rootOverlay;
    private final FrameLayout sheetContainer;
    private final SheetPanel sheetPanel;
    private final View dimView;
    private final BottomSheetBehavior<FrameLayout> behavior;
    private final boolean warmLight;
    private final boolean lightStatus;
    private TextView titleView;
    private Runnable onDismiss;
    private ViewTreeObserver.OnPreDrawListener entering;
    private final Handler closeHandler = new Handler(Looper.getMainLooper());
    private boolean closing;
    private boolean cancelOnClose;
    private Runnable afterClose;
    private final Runnable finishClose = this::finishCloseNow;

    public KSheet(Activity activity, String title, String subtitle) {
        this(activity, title, subtitle, false);
    }

    public KSheet(Activity activity, String title, String subtitle, boolean warmLight) {
        this(activity, title, subtitle, warmLight, false);
    }

    /** Slight transparency belongs to the surface, not to text or option cards. */
    public KSheet(Activity activity, String title, String subtitle, boolean warmLight, boolean translucent) {
        this.activity = activity;
        this.warmLight = warmLight || !UiKit.isDark();
        this.lightStatus = UiInsets.ownerLightStatus(activity);
        dialog = new AnimatedSheetDialog(activity, this.warmLight
                ? R.style.KongyeBottomSheetLight : R.style.KongyeBottomSheetDark,
                cancelled -> close(cancelled, null));
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        sheetPanel = new SheetPanel(activity);
        sheetPanel.setOrientation(LinearLayout.VERTICAL);
        sheetPanel.setClickable(true);
        sheetPanel.setPadding(dp(20), dp(10), dp(20), dp(24));
        View grabber = new View(activity);
        grabber.setBackground(UiKit.squircle(this.warmLight ? 0xFFB9BFCC : 0xFF6C7385, dp(2)));
        LinearLayout.LayoutParams grab = new LinearLayout.LayoutParams(dp(36), dp(4));
        grab.gravity = Gravity.CENTER_HORIZONTAL;
        grab.bottomMargin = dp(14);
        sheetPanel.addView(grabber, grab);
        int ink = this.warmLight ? 0xFF181A20 : 0xFFF5EFE8;
        if (!TextUtils.isEmpty(title)) {
            titleView = new TextView(activity);
            titleView.setText(title);
            titleView.setTextSize(17.5f);
            titleView.setTypeface(null, Typeface.BOLD);
            titleView.setTextColor(ink);
            titleView.setMaxLines(2);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            sheetPanel.addView(titleView);
        }
        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(activity);
            sub.setText(subtitle);
            sub.setTextSize(12.5f);
            sub.setTextColor(UiKit.sheetSecondaryText(this.warmLight));
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
            layout.topMargin = dp(3);
            sheetPanel.addView(sub, layout);
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setNestedScrollingEnabled(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout.LayoutParams scrollLayout = new LinearLayout.LayoutParams(-1, 0, 1f);
        scrollLayout.topMargin = dp(14);
        sheetPanel.addView(scroll, scrollLayout);
        contentContainer = new LinearLayout(activity);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentContainer, new ViewGroup.LayoutParams(-1, -2));

        dialog.setContentView(sheetPanel, new ViewGroup.LayoutParams(-1, -2));
        rootOverlay = dialog.findViewById(android.support.design.R.id.container);
        CoordinatorLayout coordinator = dialog.findViewById(android.support.design.R.id.coordinator);
        sheetContainer = dialog.findViewById(android.support.design.R.id.design_bottom_sheet);
        dimView = dialog.findViewById(android.support.design.R.id.touch_outside);
        rootOverlay.setTag("kongye-sheet-root");
        rootOverlay.setFitsSystemWindows(false);
        coordinator.setFitsSystemWindows(false);
        sheetContainer.setFitsSystemWindows(false);
        sheetContainer.setTag("kongye-bottom-sheet");
        sheetContainer.setBackground(UiKit.topSquircle(UiKit.sheetSurface(this.warmLight, translucent), dp(26)));
        dimView.setTag("kongye-sheet-scrim");
        dimView.setBackgroundColor(UiKit.sheetScrim(this.warmLight));
        behavior = BottomSheetBehavior.from(sheetContainer);
        behavior.setFitToContents(true);
        behavior.setHideable(true);
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        behavior.setBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override public void onStateChanged(View view, int state) {
                if (state == BottomSheetBehavior.STATE_DRAGGING && !closing) {
                    stopEntering();
                    sheetContainer.animate().cancel();
                    sheetContainer.setTranslationY(0f);
                    dimView.animate().cancel();
                }
                if (state == BottomSheetBehavior.STATE_HIDDEN) dialog.cancel();
            }
            @Override public void onSlide(View view, float offset) {
                if (!closing) dimView.setAlpha(Math.max(0f, Math.min(1f, 1f + offset)));
            }
        });
        configureWindow();
        UiInsets.listen(rootOverlay, insets -> {
            // The outer frame shrinks the coordinator above IME. Nav insets pad content only:
            // the sheet background still reaches the physical bottom with no extra bar or line.
            rootOverlay.setPadding(0, 0, 0, insets.ime);
            sheetPanel.setPadding(dp(20) + insets.left, dp(10), dp(20) + insets.right,
                    dp(24) + Math.max(0, insets.bottom - insets.ime));
            CoordinatorLayout.LayoutParams scrim = (CoordinatorLayout.LayoutParams) dimView.getLayoutParams();
            if (scrim.topMargin != insets.top) {
                scrim.topMargin = insets.top;
                dimView.setLayoutParams(scrim);
            }
            int full = rootOverlay.getHeight() > 0 ? rootOverlay.getHeight()
                    : activity.getResources().getDisplayMetrics().heightPixels;
            int viewport = Math.max(dp(96), full - insets.ime);
            sheetPanel.setMaximumHeight(Math.max(dp(96), Math.min(Math.round(viewport * 0.92f),
                    viewport - insets.top - dp(16))));
        });
        dialog.setOnDismissListener(ignored -> {
            closeHandler.removeCallbacks(finishClose);
            stopEntering();
            dimView.animate().cancel();
            sheetContainer.animate().cancel();
            UiTransitions.end(rootOverlay);
            closing = false;
            Runnable action = afterClose;
            afterClose = null;
            try { if (onDismiss != null) onDismiss.run(); }
            finally {
                if (action != null && !activity.isFinishing() && !activity.isDestroyed()) action.run();
            }
        });
    }

    private void configureWindow() {
        if (dialog.getWindow() == null) return;
        dialog.getWindow().setWindowAnimations(0);
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        UiInsets.configure(dialog.getWindow(), lightStatus, warmLight);
    }

    public void setOnDismissListener(Runnable onDismiss) { this.onDismiss = onDismiss; }
    public boolean isShowing() { return dialog.isShowing() && !closing; }
    public void beginContentTransition() { UiTransitions.begin(rootOverlay); }
    public LinearLayout getBody() { return contentContainer; }
    public void setWarningTitle() {
        if (titleView != null) titleView.setTextColor(warmLight ? 0xFFB3261E : 0xFFFFB4AB);
    }

    public void addOption(KIconView.Type icon, String title, String subtitle,
                          boolean destructive, Runnable onClick) {
        int ink = warmLight ? 0xFF181A20 : 0xFFF5EFE8;
        int secondary = UiKit.sheetSecondaryText(warmLight);
        int tint = destructive ? (warmLight ? 0xFFB3261E : 0xFFFFB4AB) : ink;
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(15), dp(13), dp(14), dp(13));
        row.setMinimumHeight(dp(60));
        row.setBackground(UiKit.squircle(UiKit.sheetRowSurface(warmLight), dp(16)));
        row.setForeground(new RippleDrawable(ColorStateList.valueOf(warmLight ? 0x12000000 : 0x20FFFFFF),
                null, UiKit.squircle(Color.WHITE, dp(16))));
        if (icon != null) {
            KIconView view = new KIconView(activity, icon,
                    icon == KIconView.Type.PIN_FILLED || icon == KIconView.Type.HEART_FILLED
                            || icon == KIconView.Type.PORTAL ? UiKit.ROSE : tint);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(dp(20), dp(20));
            layout.rightMargin = dp(12);
            row.addView(view, layout);
        }
        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView label = new TextView(activity);
        label.setText(title);
        label.setTextSize(15f);
        label.setTypeface(null, Typeface.BOLD);
        label.setTextColor(tint);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(label);
        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(activity);
            sub.setText(subtitle);
            sub.setTextSize(12f);
            sub.setTextColor(secondary);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(sub);
        }
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(new KIconView(activity, KIconView.Type.CHEVRON_RIGHT, secondary),
                new LinearLayout.LayoutParams(dp(16), dp(16)));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        if (contentContainer.getChildCount() > 0) layout.topMargin = dp(8);
        contentContainer.addView(row, layout);
        UiKit.bindPressScale(row, 0.98f, () -> close(false, onClick), null);
    }

    public void addPrimaryButton(String label, Runnable onClick) { addPrimaryButton(label, onClick, true); }
    public void addPrimaryButton(String label, Runnable onClick, boolean dismissOnClick) {
        TextView button = new TextView(activity);
        button.setText(label);
        button.setTextSize(15.5f);
        button.setTypeface(null, Typeface.BOLD);
        button.setTextColor(0xFFFAF4EC);
        button.setGravity(Gravity.CENTER);
        button.setBackground(UiKit.squircle(UiKit.ROSE, dp(16)));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(48));
        layout.topMargin = dp(14);
        sheetPanel.addView(button, layout);
        UiKit.bindPressScale(button, 0.97f, () -> {
            if (closing) return;
            if (dismissOnClick) close(false, onClick);
            else if (onClick != null) onClick.run();
        }, null);
    }

    public void show() {
        if (closing || activity.isFinishing() || activity.isDestroyed()) return;
        stopEntering();
        dialog.setCancelable(true);
        configureWindow();
        boolean animate = android.animation.ValueAnimator.areAnimatorsEnabled();
        dimView.setAlpha(animate ? 0f : 1f);
        sheetContainer.setTranslationY(animate ? activity.getResources().getDisplayMetrics().heightPixels : 0f);
        if (animate) {
            entering = () -> {
                stopEntering();
                if (!dialog.isShowing()) return true;
                sheetContainer.setTranslationY(sheetContainer.getHeight());
                dimView.animate().alpha(1f).setDuration(160).start();
                sheetContainer.animate().translationY(0f).setDuration(240)
                        .setInterpolator(new DecelerateInterpolator(1.5f)).start();
                return true;
            };
            sheetContainer.getViewTreeObserver().addOnPreDrawListener(entering);
        }
        dialog.show();
        configureWindow();
        rootOverlay.requestApplyInsets();
    }

    private void stopEntering() {
        if (entering != null && sheetContainer.getViewTreeObserver().isAlive()) {
            sheetContainer.getViewTreeObserver().removeOnPreDrawListener(entering);
        }
        entering = null;
    }

    public void dismiss() { close(false, null); }

    /** Destruction may not leave an animation waiting on a detached window. */
    public void dismissImmediately() {
        afterClose = null;
        closing = true;
        cancelOnClose = false;
        finishCloseNow();
    }

    private void close(boolean cancelled, Runnable action) {
        if (closing) return;
        if (!dialog.isShowing()) {
            if (action != null && !activity.isFinishing() && !activity.isDestroyed()) action.run();
            return;
        }
        closing = true;
        cancelOnClose = cancelled;
        afterClose = action;
        stopEntering();
        UiTransitions.end(rootOverlay);
        dimView.animate().cancel();
        sheetContainer.animate().cancel();
        boolean animate = android.animation.ValueAnimator.areAnimatorsEnabled()
                && sheetContainer.isAttachedToWindow() && sheetContainer.getHeight() > 0
                && !activity.isFinishing() && !activity.isDestroyed()
                && behavior.getState() != BottomSheetBehavior.STATE_HIDDEN;
        if (!animate) { finishCloseNow(); return; }
        dialog.setCancelable(false);
        dimView.animate().alpha(0f).setDuration(160L).start();
        sheetContainer.animate().translationY(sheetContainer.getHeight()).setDuration(180L)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.1f))
                .withEndAction(finishClose).start();
        // A backgrounded/detached render thread must not retain the modal or its callbacks.
        closeHandler.postDelayed(finishClose, 260L);
    }

    private void finishCloseNow() {
        closeHandler.removeCallbacks(finishClose);
        stopEntering();
        dimView.animate().cancel();
        sheetContainer.animate().cancel();
        try { dialog.finishDismiss(cancelOnClose); }
        catch (IllegalArgumentException alreadyDetached) {
            // Activity destruction can remove the token before our bounded exit completes.
            afterClose = null;
        }
    }

    private int dp(float value) { return UiKit.dp(activity, value); }

    private static final class AnimatedSheetDialog extends BottomSheetDialog {
        private final java.util.function.Consumer<Boolean> close;
        private boolean nativeDismiss;
        AnimatedSheetDialog(Context context, int theme, java.util.function.Consumer<Boolean> close) {
            super(context, theme);
            this.close = close;
        }
        @Override public void cancel() {
            if (nativeDismiss || close == null) super.cancel();
            else close.accept(true);
        }
        @Override public void dismiss() {
            if (nativeDismiss || close == null) super.dismiss();
            else close.accept(false);
        }
        void finishDismiss(boolean cancelled) {
            nativeDismiss = true;
            try { if (cancelled) super.cancel(); else super.dismiss(); }
            finally { nativeDismiss = false; }
        }
    }

    /** Measure the scrolling region against a height cap, never clip sticky buttons after layout. */
    private static final class SheetPanel extends LinearLayout {
        private int maximumHeight = Integer.MAX_VALUE;
        SheetPanel(Context context) { super(context); }
        void setMaximumHeight(int height) {
            if (maximumHeight != height) { maximumHeight = height; requestLayout(); }
        }
        @Override protected void onMeasure(int width, int height) {
            int available = View.MeasureSpec.getMode(height) == View.MeasureSpec.UNSPECIFIED
                    ? maximumHeight : Math.min(View.MeasureSpec.getSize(height), maximumHeight);
            super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST));
        }
    }
}
