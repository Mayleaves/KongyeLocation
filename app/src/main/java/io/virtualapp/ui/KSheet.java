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

    public KSheet(Activity activity, String title, String subtitle) {
        this(activity, title, subtitle, false);
    }

    public KSheet(Activity activity, String title, String subtitle, boolean warmLight) {
        this.activity = activity;
        this.warmLight = warmLight || !UiKit.isDark();
        this.dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int panelBg = this.warmLight ? 0xFFFFFFFF : 0xFF1E2230;
        int grabColor = this.warmLight ? 0xFFD5D9E4 : 0xFF454B66;
        int titleColor = this.warmLight ? 0xFF181A20 : UiKit.INK;
        int subColor = this.warmLight ? 0xFF6B7080 : UiKit.TEXT_2;

        rootOverlay = new FrameLayout(activity);
        dimView = new View(activity);
        dimView.setBackgroundColor(this.warmLight ? 0x4212151E : 0x8006070C);
        rootOverlay.addView(dimView, new FrameLayout.LayoutParams(-1, -1));
        rootOverlay.setOnClickListener(v -> dismiss());

        sheetPanel = new LinearLayout(activity);
        sheetPanel.setOrientation(LinearLayout.VERTICAL);
        sheetPanel.setClickable(true);
        sheetPanel.setBackground(this.warmLight
                ? UiKit.topSquircle(panelBg, UiKit.dp(activity, 26))
                : UiKit.squircleBorder(panelBg, 0xFF32384E, 1f, UiKit.dp(activity, 26)));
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
            sheetPanel.addView(titleView);
        }
        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = new TextView(activity);
            subView.setText(subtitle);
            subView.setTextSize(12.5f);
            subView.setTextColor(subColor);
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
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            win.setStatusBarColor(Color.TRANSPARENT);
            win.setNavigationBarColor(panelBg);
            if (Build.VERSION.SDK_INT >= 26) {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
                if (this.warmLight) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                win.getDecorView().setSystemUiVisibility(flags);
            }
        }
    }

    public void setOnDismissListener(final Runnable onDismiss) {
        dialog.setOnDismissListener(d -> {
            if (onDismiss != null) onDismiss.run();
        });
    }

    public void setWarningTitle() {
        if (titleView != null) titleView.setTextColor(UiKit.warningText());
    }

    public LinearLayout getBody() {
        return contentContainer;
    }

    public void addOption(KIconView.Type icon, String title, String subtitle,
                          boolean destructive, final Runnable onClick) {
        Context ctx = activity;
        int rowBg = warmLight ? 0xFFF5F6FA : UiKit.CARD_GRAY;
        int rowLine = warmLight ? 0xFFE5E8F0 : UiKit.LINE;
        int ink = warmLight ? 0xFF181A20 : UiKit.INK;
        int subColor = warmLight ? 0xFF6B7080 : UiKit.TEXT_2;
        int chevColor = warmLight ? 0xFF9CA2B2 : UiKit.TEXT_3;

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(ctx, 15), UiKit.dp(ctx, 13), UiKit.dp(ctx, 14), UiKit.dp(ctx, 13));
        row.setBackground(UiKit.squircleBorder(rowBg, rowLine, 1f, UiKit.dp(ctx, 16)));

        int tint = destructive ? 0xFFD94850 : ink;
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
        textCol.addView(tv);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(subColor);
            sub.setMaxLines(1);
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
