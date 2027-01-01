package io.virtualapp.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.widget.ScrollView;
import android.view.View;
import android.view.ViewGroup;

import io.virtualapp.settings.KongyeSettingsActivity;
import io.virtualapp.home.AppIcons;
import io.virtualapp.home.IconStyle;

/** Disposable-host checks; never grant accessibility or dispatch taps into another application. */
public final class UiControlsFeatureCheck extends Instrumentation {
    private int assertions;
    private Activity owner;
    private Context host;
    private int originalMode;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        host = getTargetContext();
        originalMode = UiKit.getThemeMode(host);
        if (!host.getPackageName().endsWith(".lab")) {
            result.putString("stream", "FAIL: use a disposable Lab build only\n");
            finish(Activity.RESULT_CANCELED, result);
            return;
        }
        int outcome = Activity.RESULT_CANCELED;
        try {
            for (int mode : new int[]{UiKit.MODE_DARK, UiKit.MODE_LIGHT}) {
                runOnMainSync(() -> {
                    UiKit.setThemeMode(host, mode);
                    switchRendering();
                    sheetColors();
                });
                owner = startActivitySync(new Intent(host, KongyeSettingsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                waitForIdleSync();
                runOnMainSync(this::pinnedBar);
                waitForIdleSync();
                runOnMainSync(() -> {
                    View bar = owner.getWindow().getDecorView().findViewWithTag("settings-app-bar");
                    View edge = owner.getWindow().getDecorView().findViewWithTag("settings-scroll-edge");
                    check(bar != null && bar.getElevation() > 0, "Pinned bar lost its elevation");
                    check(edge != null && edge.getAlpha() > 0, "Scrolled content has no top fade");
                    owner.finish();
                });
                owner = null;
            }
            generatedIcons();
            result.putString("stream", "PASS UiControlsFeatureCheck: " + assertions + " assertions\n");
            outcome = Activity.RESULT_OK;
        } catch (Throwable failure) {
            result.putString("stream", "FAIL UiControlsFeatureCheck: " + failure + "\n");
        } finally {
            runOnMainSync(() -> {
                if (owner != null) owner.finish();
                UiKit.setThemeMode(host, originalMode);
                host.getSharedPreferences(UiKit.UI_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(UiKit.KEY_THEME_MODE, originalMode).commit();
            });
        }
        finish(outcome, result);
    }

    private void switchRendering() {
        KSwitch control = new KSwitch(host);
        control.setText("开屏动画");
        int width = UiKit.dp(host, 320), height = UiKit.dp(host, 64);
        control.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        control.layout(0, 0, width, height);
        for (boolean checked : new boolean[]{false, true}) {
            control.setChecked(checked);
            control.jumpDrawablesToCurrentState();
            Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(image);
                canvas.drawColor(UiKit.BG);
                control.draw(canvas);
                Rect bounds = control.getTrackDrawable().getBounds();
                check(bounds.width() >= UiKit.dp(host, 48) && bounds.height() >= UiKit.dp(host, 26),
                        "The complete switch track is too small");
                // Sample opposite the thumb, not only the white circle.
                boolean thumbOnRight = checked != (control.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
                int x = thumbOnRight ? bounds.left + UiKit.dp(host, 10) : bounds.right - UiKit.dp(host, 10);
                int actual = image.getPixel(x, bounds.centerY());
                check(Color.alpha(actual) == 255, "Track rendering is translucent");
                check(contrast(actual, UiKit.BG) >= 3.0, "Track has insufficient contrast against the screen");
                check(control.isChecked() == checked, "Switch state changed while drawing");
            } finally { image.recycle(); }
        }
    }

    private void sheetColors() {
        boolean light = !UiKit.isDark();
        int panel = UiKit.sheetSurface(light, true);
        check(Color.alpha(panel) >= 230 && Color.alpha(panel) < 255, "Action sheet is not slightly translucent");
        check(Color.alpha(UiKit.sheetRowSurface(light)) == 255, "Action cards should stay opaque");
        int text = light ? 0xFF181A20 : 0xFFF5EFE8;
        check(contrast(text, UiKit.sheetRowSurface(light)) >= 4.5, "Action card text has low contrast");
    }

    private void generatedIcons() throws Exception {
        String pkg = "io.virtualapp.iconcheck.x" + Long.toHexString(System.nanoTime());
        int first = 7, second = 19;
        try {
            check(AppIcons.loadGeneratedStyle(host, pkg, first) == null, "New icon fixture already has metadata");
            IconStyle[] styles = {
                    new IconStyle(IconStyle.Mode.PATTERN, IconStyle.Pattern.STAR, 0, Color.WHITE, ""),
                    new IconStyle(IconStyle.Mode.SOLID, IconStyle.Pattern.STAR, 0xFF38845B, Color.WHITE, ""),
                    new IconStyle(IconStyle.Mode.TEXT, IconStyle.Pattern.STAR, 0xFF426DB4, Color.WHITE, "工作7")
            };
            for (IconStyle style : styles) {
                // Instrumentation worker, not the UI thread; only a fresh disposable-host fixture is written.
                AppIcons.saveGenerated(host, pkg, first, style);
                IconStyle loaded = AppIcons.loadGeneratedStyle(host, pkg, first);
                check(loaded != null && loaded.mode == style.mode && loaded.pattern == style.pattern,
                        "PNG did not retain its editable icon mode");
                check(loaded.backgroundColor == style.backgroundColor && loaded.foregroundColor == style.foregroundColor
                        && loaded.text.equals(style.text), "PNG pixels and editable metadata disagree");
                android.graphics.drawable.Drawable original = new android.graphics.drawable.ColorDrawable(Color.RED);
                android.graphics.drawable.Drawable image = AppIcons.load(host, pkg, first, original);
                check(image != original && image instanceof android.graphics.drawable.BitmapDrawable,
                        "Android could not decode the PNG with its private metadata chunk");
                Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable) image).getBitmap();
                try {
                    check(bitmap.getWidth() == 256 && bitmap.getHeight() == 256, "Generated icon dimensions changed");
                    if (style.mode == IconStyle.Mode.PATTERN) {
                        check(Color.alpha(bitmap.getPixel(0, 0)) == 0, "Transparent background became a checkerboard PNG");
                        check(Color.alpha(bitmap.getPixel(128, 128)) > 0, "Pattern center is empty");
                    } else if (style.mode == IconStyle.Mode.SOLID) {
                        check(bitmap.getPixel(128, 128) == style.backgroundColor, "Solid icon added unwanted text or numbering");
                    }
                } finally { bitmap.recycle(); }
            }
            check(AppIcons.loadGeneratedStyle(host, pkg, second) == null, "Saving changed another virtual user's icon");
            AppIcons.saveGenerated(host, pkg, second, styles[1]);
            AppIcons.remove(host, pkg, first);
            check(AppIcons.loadGeneratedStyle(host, pkg, first) == null, "Restore did not remove generated metadata");
            check(AppIcons.loadGeneratedStyle(host, pkg, second) != null, "Restore removed another virtual user's icon");
            check(IconStyle.normalizeText("A😀7").codePointCount(0, 4) == 3, "Unicode text was counted as UTF-16 units");
        } finally {
            AppIcons.remove(host, pkg, first);
            AppIcons.remove(host, pkg, second);
        }
    }

    private void pinnedBar() {
        View decor = owner.getWindow().getDecorView();
        View bar = decor.findViewWithTag("settings-app-bar");
        View edge = decor.findViewWithTag("settings-scroll-edge");
        check(bar != null && edge != null, "Settings has no pinned boundary/fade");
        int[] before = new int[2]; bar.getLocationOnScreen(before);
        ScrollView scroll = findScroll(decor);
        check(scroll != null, "Settings content is not scrollable");
        scroll.scrollTo(0, UiKit.dp(host, 160));
        int[] after = new int[2]; bar.getLocationOnScreen(after);
        check(before[1] == after[1], "Scrolling moved the app bar");
    }

    private ScrollView findScroll(View view) {
        if (view instanceof ScrollView) return (ScrollView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ScrollView found = findScroll(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }
    private static double luminance(int color) {
        return 0.2126 * linear(Color.red(color)) + 0.7152 * linear(Color.green(color)) + 0.0722 * linear(Color.blue(color));
    }
    private static double linear(int value) {
        double normalized = value / 255.0;
        return normalized <= 0.04045 ? normalized / 12.92 : Math.pow((normalized + 0.055) / 1.055, 2.4);
    }
    private void check(boolean ok, String message) { assertions++; if (!ok) throw new AssertionError(message); }
}
