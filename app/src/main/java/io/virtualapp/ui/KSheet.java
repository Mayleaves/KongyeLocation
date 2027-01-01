package io.virtualapp.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Smooth bottom sheet modal supporting both default Twilight Dark mode (Home/Settings)
 * and Warm Oatmeal Light mode (Map Picker, avoiding harsh dark-on-light contrast).
 */
public final class KSheet {

    private final Activity activity;
    private final Dialog dialog;
    private final LinearLayout contentContainer;
    private final FrameLayout rootOverlay;
    private final LinearLayout sheetPanel;
    private final boolean warmLight;
    private TextView titleView;
    private final View dimView;
    private Runnable onDismiss;

    public KSheet(Activity activity, String title, String subtitle) {
        this(activity, title, subtitle, false);
    }

    public KSheet(Activity activity, String title, String subtitle, boolean warmLight) {
        this(activity, title, subtitle, warmLight, false);
    }

    /** Optional surface transparency never fades the text, controls or option cards. */
    public KSheet(Activity activity, String title, String subtitle, boolean warmLight, boolean translucent) {
        this.activity = activity;
        this.warmLight = warmLight || !UiKit.isDark();
        this.dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int panelBg = UiKit.sheetSurface(this.warmLight, translucent);
        int grabColor = UiKit.sheetOutline(this.warmLight);
        int titleColor = this.warmLight ? 0xFF181A20 : 0xFFF5EFE8;
        int subColor = UiKit.sheetSecondaryText(this.warmLight);

        rootOverlay = new FrameLayout(activity);
        dimView = new View(activity);
        dimView.setBackgroundColor(UiKit.sheetScrim(this.warmLight));
        rootOverlay.addView(dimView, new FrameLayout.LayoutParams(-1, -1));
        rootOverlay.setOnClickListener(v -> dismiss());

        sheetPanel = new LinearLayout(activity);
        sheetPanel.setOrientation(LinearLayout.VERTICAL);
        sheetPanel.setClickable(true);
        sheetPanel.setBackground(UiKit.squircleBorder(panelBg, UiKit.sheetOutline(this.warmLight),
                Math.max(1, UiKit.dp(activity, 1)), UiKit.dp(activity, 26)));
        sheetPanel.setPadding(
                UiKit.dp(activity, 20),
                UiKit.dp(activity, 10),
                UiKit.dp(activity, 20),
                UiKit.dp(activity, 24));

        View grabber = new View(activity);
        grabber.setBackground(UiKit.squircle(grabColor, UiKit.dp(activity, 2)));
        LinearLayout.LayoutParams grabLp = new LinearLayout.LayoutParams(
                UiKit.dp(activity, 36), UiKit.dp(activity, 4));
        grabLp.gravity = Gravity.CENTER_HORIZONTAL;
        grabLp.bottomMargin = UiKit.dp(activity, 14);
        sheetPanel.addView(grabber, grabLp);

        if (!TextUtils.isEmpty(title)) {
            titleView = new TextView(activity);
            titleView.setText(title);
            titleView.setTextSize(17.5f);
            titleView.setTypeface(null, Typeface.BOLD);
            titleView.setTextColor(titleColor);
            titleView.setMaxLines(2);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            sheetPanel.addView(titleView);
        }
        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = new TextView(activity);
            subView.setText(subtitle);
            subView.setTextSize(12.5f);
            subView.setTextColor(subColor);
            subView.setMaxLines(2);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
            subLp.topMargin = UiKit.dp(activity, 3);
            sheetPanel.addView(subView, subLp);
        }

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        // Let long content shrink and scroll while the primary action remains visible below it.
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        scrollLp.topMargin = UiKit.dp(activity, 14);
        sheetPanel.addView(scroll, scrollLp);

        contentContainer = new LinearLayout(activity);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentContainer, new ViewGroup.LayoutParams(-1, -2));

        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        panelLp.topMargin = UiKit.dp(activity, 52);
        rootOverlay.addView(sheetPanel, panelLp);

        dialog.setContentView(rootOverlay, new ViewGroup.LayoutParams(-1, -1));
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setWindowAnimations(0);
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
            win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            win.setStatusBarColor(Color.TRANSPARENT);
            win.setNavigationBarColor(UiKit.sheetSurface(this.warmLight, false));
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            if (Build.VERSION.SDK_INT >= 29) {
                // Avoid a separate system contrast scrim over the scenic home header.
                win.setStatusBarContrastEnforced(false);
                win.setNavigationBarContrastEnforced(false);
            }
            int ownerFlags = activity.getWindow().getDecorView().getSystemUiVisibility();
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | (ownerFlags & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            if (this.warmLight) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            win.getDecorView().setSystemUiVisibility(flags);
            if (Build.VERSION.SDK_INT >= 30) {
                win.setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController barsController = win.getInsetsController();
                if (barsController != null) {
                    int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    int appearance = (ownerFlags & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0
                            ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0;
                    if (this.warmLight) appearance |= android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    barsController.setSystemBarsAppearance(appearance, mask);
                }
                rootOverlay.setOnApplyWindowInsetsListener((view, insets) -> {
                    android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                    int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                    // The one full-window scrim covers status bar and home equally; only the panel is inset.
                    rootOverlay.setPadding(0, 0, 0, keyboard);
                    sheetPanel.setPadding(UiKit.dp(activity, 20) + bars.left, UiKit.dp(activity, 10),
                            UiKit.dp(activity, 20) + bars.right, UiKit.dp(activity, 24)
                                    + (keyboard > 0 ? 0 : bars.bottom));
                    int top = Math.max(UiKit.dp(activity, 52), bars.top + UiKit.dp(activity, 16));
                    if (panelLp.topMargin != top) {
                        panelLp.topMargin = top;
                        sheetPanel.setLayoutParams(panelLp);
                    }
                    return insets;
                });
            }
        }
        dialog.setOnDismissListener(ignored -> {
            dimView.animate().cancel();
            sheetPanel.animate().cancel();
            UiTransitions.end(rootOverlay);
            UiTransitions.end(contentContainer);
            if (onDismiss != null) onDismiss.run();
        });
    }

    public void setOnDismissListener(final Runnable onDismiss) {
        this.onDismiss = onDismiss;
    }

    public boolean isShowing() { return dialog.isShowing(); }

    /** Animate mode/error changes without relocating the window or hiding primary actions. */
    public void beginContentTransition() { UiTransitions.begin(rootOverlay); }

    public void setWarningTitle() {
        if (titleView != null) titleView.setTextColor(UiKit.warningText());
    }

    public LinearLayout getBody() {
        return contentContainer;
    }

    public void addOption(KIconView.Type icon, String title, String subtitle,
                          boolean destructive, final Runnable onClick) {
        Context ctx = activity;
        int rowBg = UiKit.sheetRowSurface(warmLight);
        int rowLine = UiKit.sheetRowOutline(warmLight);
        int ink = warmLight ? 0xFF181A20 : 0xFFF5EFE8;
        int subColor = UiKit.sheetSecondaryText(warmLight);
        int chevColor = subColor;

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(ctx, 15), UiKit.dp(ctx, 13), UiKit.dp(ctx, 14), UiKit.dp(ctx, 13));
        row.setMinimumHeight(UiKit.dp(ctx, 60));
        row.setBackground(UiKit.squircleBorder(rowBg, rowLine, Math.max(1, UiKit.dp(ctx, 1)), UiKit.dp(ctx, 16)));

        int tint = destructive ? (warmLight ? 0xFFB3261E : 0xFFFFB4AB) : ink;
        if (icon != null) {
            KIconView ico = new KIconView(ctx, icon,
                    icon == KIconView.Type.PIN_FILLED || icon == KIconView.Type.HEART_FILLED || icon == KIconView.Type.PORTAL
                            ? UiKit.ROSE : tint);
            LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(
                    UiKit.dp(ctx, 20), UiKit.dp(ctx, 20));
            icoLp.rightMargin = UiKit.dp(ctx, 12);
            row.addView(ico, icoLp);
        }

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(15);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(tint);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(tv);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(subColor);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(sub);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

        KIconView chev = new KIconView(ctx, KIconView.Type.CHEVRON_RIGHT, chevColor);
        row.addView(chev, new LinearLayout.LayoutParams(UiKit.dp(ctx, 16), UiKit.dp(ctx, 16)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (contentContainer.getChildCount() > 0) {
            lp.topMargin = UiKit.dp(ctx, 8);
        }
        contentContainer.addView(row, lp);

        UiKit.bindPressScale(row, 0.97f, () -> {
            dismiss();
            if (onClick != null) onClick.run();
        }, null);
    }

    public void addPrimaryButton(String label, final Runnable onClick) {
        addPrimaryButton(label, onClick, true);
    }

    /** Keep an input sheet open until validation and asynchronous saving have succeeded. */
    public void addPrimaryButton(String label, final Runnable onClick, boolean dismissOnClick) {
        TextView btn = new TextView(activity);
        btn.setText(label);
        btn.setTextSize(15.5f);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setTextColor(0xFFFAF4EC);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(UiKit.squircle(UiKit.ROSE, UiKit.dp(activity, 16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, UiKit.dp(activity, 48));
        lp.topMargin = UiKit.dp(activity, 14);
        sheetPanel.addView(btn, lp);
        UiKit.bindPressScale(btn, 0.97f, () -> {
            if (dismissOnClick) dismiss();
            if (onClick != null) onClick.run();
        }, null);
    }

    public void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            dimView.setAlpha(1f);
            sheetPanel.setTranslationY(0f);
            dialog.show();
            return;
        }
        // Keep sheet content fully opaque; fading its parent made actions unreadable on entry.
        dimView.setAlpha(0f);
        sheetPanel.setTranslationY(UiKit.dp(activity, 200));
        dialog.show();
        sheetPanel.post(() -> {
            if (!dialog.isShowing()) return;
            dimView.animate().alpha(1f).setDuration(180).start();
            sheetPanel.animate()
                    .translationY(0f)
                    .setDuration(220)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        });
    }

    public void dismiss() {
        if (!dialog.isShowing()) return;
        try {
            dimView.animate().cancel();
            sheetPanel.animate().cancel();
            dialog.dismiss();
        } catch (Throwable ignored) {
        }
    }
}
