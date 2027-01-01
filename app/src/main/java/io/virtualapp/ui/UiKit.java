package io.virtualapp.ui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Dual-Mode Design System supporting:
 * 1. Twilight Dark Mode (#13151C deep slate + Option D dark #151827 launcher icon)
 * 2. Pure White Light Mode (#FFFFFF pure white background + #F5F6FA cards + Option D #FFFFFF white launcher icon)
 * 3. Follow System Mode (automatic Day/Night UI + drawable-night launcher icon)
 */
public final class UiKit {

    public static final String UI_PREFS = "kongye_ui_prefs";
    public static final String KEY_THEME_MODE = "theme_mode";
    public static final String KEY_FIRST_GUIDE_SHOWN = "first_install_guide_shown_v1";
    public static final String KEY_SPLASH_ENABLED = "opening_splash_enabled";
    private static final String KEY_ICON_SYNC_PENDING = "launcher_icon_sync_pending";

    public static final int MODE_DARK = 0;
    public static final int MODE_LIGHT = 1;
    public static final int MODE_SYSTEM = 2;

    private static final String ALIAS_DARK = "io.virtualapp.LauncherDark";
    private static final String ALIAS_LIGHT = "io.virtualapp.LauncherLight";
    private static final String ALIAS_SYSTEM = "io.virtualapp.LauncherSystem";

    private static boolean sIsDark = true;

    public static int BG = 0xFF13151C;
    public static int BG_SUBTLE = 0xFF181B24;
    public static int CARD_GRAY = 0xFF1F222E;
    public static int CHIP = 0xFF282C3B;
    public static int LINE = 0xFF2D3142;
    public static int INK = 0xFFF5EFE8;
    public static int TEXT_2 = 0xFFA09AA8;
    public static int TEXT_3 = 0xFF676475;

    public static int ROSE = 0xFFDF6E5B;
    public static int ROSE_DARK = 0xFFF4A386;
    public static int ROSE_SOFT = 0xFF332328;
    public static int AMBER_GLOW = 0xFFF5C48E;

    private UiKit() {
    }

    public static int warningText() {
        return sIsDark ? 0xFFFFB4AB : 0xFFB3261E;
    }

    public static int warningSurface() {
        return sIsDark ? 0xFF3C232A : 0xFFFFEDEA;
    }

    /** Control surfaces use explicit contrast rather than the platform's translucent switch tint. */
    public static int switchTrack(boolean checked) {
        return checked ? ROSE : (sIsDark ? 0xFF5C667A : 0xFF8791A5);
    }

    public static int switchOutline() {
        return sIsDark ? 0xFFADB7CC : 0xFF50596C;
    }

    public static int appBarDivider() {
        return sIsDark ? 0xFF545D73 : 0xFFBDC5D3;
    }

    public static int sheetSurface(boolean light, boolean translucent) {
        int color = light ? 0xFFFCFCFE : 0xFF202430;
        return translucent ? (color & 0x00FFFFFF) | 0xF5000000 : color;
    }

    public static int sheetOutline(boolean light) {
        return light ? 0xFFE5E8F0 : 0xFF343A49;
    }

    public static int sheetRowSurface(boolean light) {
        return light ? 0xFFF0F2F7 : 0xFF2D3341;
    }

    public static int sheetRowOutline(boolean light) {
        return light ? 0xFFE5E8F0 : 0xFF343A49;
    }

    public static int sheetSecondaryText(boolean light) {
        return light ? 0xFF656B79 : 0xFFBAB5C3;
    }

    public static int sheetScrim(boolean light) {
        return light ? 0x2A161A24 : 0x55080B11;
    }

    public static boolean isDark() {
        return sIsDark;
    }

    public static boolean isSplashEnabled(Context context) {
        return context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SPLASH_ENABLED, true);
    }

    public static void setSplashEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_SPLASH_ENABLED, enabled).apply();
    }

    public static int getThemeMode(Context context) {
        if (context == null) return MODE_DARK;
        SharedPreferences sp = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        return sp.getInt(KEY_THEME_MODE, MODE_DARK);
    }

    public static String getThemeModeLabel(Context context) {
        int m = getThemeMode(context);
        if (m == MODE_LIGHT) return "亮色模式";
        if (m == MODE_SYSTEM) return "跟随系统";
        return "暗色模式";
    }

    public static void syncTheme(Context context) {
        int mode = getThemeMode(context);
        boolean dark;
        if (mode == MODE_LIGHT) {
            dark = false;
        } else if (mode == MODE_SYSTEM && context != null) {
            int uiMask = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            dark = (uiMask == Configuration.UI_MODE_NIGHT_YES);
        } else {
            dark = true;
        }
        applyPalette(dark);
    }

    private static void applyPalette(boolean dark) {
        sIsDark = dark;
        if (dark) {
            BG = 0xFF13151C;
            BG_SUBTLE = 0xFF181B24;
            CARD_GRAY = 0xFF1F222E;
            CHIP = 0xFF282C3B;
            LINE = 0xFF2D3142;
            INK = 0xFFF5EFE8;
            TEXT_2 = 0xFFA09AA8;
            TEXT_3 = 0xFF676475;
            ROSE = 0xFFDF6E5B;
            ROSE_DARK = 0xFFF4A386;
            ROSE_SOFT = 0xFF332328;
            AMBER_GLOW = 0xFFF5C48E;
        } else {
            // Pure White Light Mode ("亮色模型背景是白色")
            BG = 0xFFFFFFFF;
            BG_SUBTLE = 0xFFFFFFFF;
            CARD_GRAY = 0xFFF5F6FA;
            CHIP = 0xFFECEEF4;
            LINE = 0xFFE5E8F0;
            INK = 0xFF181A20;
            TEXT_2 = 0xFF6B7080;
            TEXT_3 = 0xFF9CA2B2;
            ROSE = 0xFFDF6E5B;
            ROSE_DARK = 0xFFC84D3D;
            ROSE_SOFT = 0xFFFFEFEA;
            AMBER_GLOW = 0xFFD67E3A;
        }
    }

    public static void setThemeMode(Context context, int mode) {
        if (context == null) return;
        int clamped = (mode == MODE_LIGHT || mode == MODE_SYSTEM) ? mode : MODE_DARK;
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_THEME_MODE, clamped)
                .putBoolean(KEY_ICON_SYNC_PENDING, true)
                .apply();
        syncTheme(context);
        if (Build.VERSION.SDK_INT >= 33) flushPendingLauncherIconSync(context);
        // Modern devices replace both aliases while the stable home task covers the launcher.
        // Older devices retain the deferred path because they only support separate updates.
    }

    public static void toggleDayNightQuick(Context context) {
        syncTheme(context);
        setThemeMode(context, sIsDark ? MODE_LIGHT : MODE_DARK);
    }

    public static void flushPendingLauncherIconSync(Context context) {
        if (context == null) return;
        SharedPreferences sp = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        if (!sp.getBoolean(KEY_ICON_SYNC_PENDING, false)) return;
        if (syncLauncherIcon(context)) {
            sp.edit().putBoolean(KEY_ICON_SYNC_PENDING, false).apply();
        }
    }

    public static ComponentName getActiveLauncherComponent(Context context) {
        int mode = getThemeMode(context);
        String cls = ALIAS_DARK;
        if (mode == MODE_LIGHT) {
            cls = ALIAS_LIGHT;
        } else if (mode == MODE_SYSTEM) {
            cls = ALIAS_SYSTEM;
        }
        return new ComponentName(context.getPackageName(), cls);
    }

    public static boolean syncLauncherIcon(Context context) {
        if (context == null) return false;
        try {
            PackageManager pm = context.getPackageManager();
            String pkg = context.getPackageName();
            int mode = getThemeMode(context);
            String activeAlias = mode == MODE_LIGHT
                    ? ALIAS_LIGHT
                    : (mode == MODE_SYSTEM ? ALIAS_SYSTEM : ALIAS_DARK);
            String[] allAliases = new String[]{ALIAS_DARK, ALIAS_LIGHT, ALIAS_SYSTEM};

            if (Build.VERSION.SDK_INT >= 33) {
                // One package update: the launcher must not observe two enabled aliases.
                List<PackageManager.ComponentEnabledSetting> changes = new ArrayList<>();
                for (String alias : allAliases) {
                    ComponentName component = new ComponentName(pkg, alias);
                    int state = alias.equals(activeAlias) ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                    if (pm.getComponentEnabledSetting(component) != state) {
                        changes.add(new PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP));
                    }
                }
                if (!changes.isEmpty()) pm.setComponentEnabledSettings(changes);
                Log.i("KongyeLauncherIcon", "Applied batch alias=" + activeAlias + " changes=" + changes.size());
                return true;
            }

            // 1. Enable target alias first so launcher never sees zero active entry points
            ComponentName targetComp = new ComponentName(pkg, activeAlias);
            if (pm.getComponentEnabledSetting(targetComp) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                        targetComp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP);
            }
            // 2. Disable inactive aliases without killing running app
            for (String alias : allAliases) {
                if (!alias.equals(activeAlias)) {
                    ComponentName comp = new ComponentName(pkg, alias);
                    if (pm.getComponentEnabledSetting(comp) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                        pm.setComponentEnabledSetting(
                                comp,
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                PackageManager.DONT_KILL_APP);
                    }
                }
            }
            Log.i("KongyeLauncherIcon", "Applied legacy alias=" + activeAlias);
            return true;
        } catch (RuntimeException error) {
            Log.w("KongyeLauncherIcon", "Icon update deferred", error);
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    public static void applySystemBars(Activity activity, boolean transparentStatusBar) {
        if (activity == null || Build.VERSION.SDK_INT < 23) return;
        Window window = activity.getWindow();
        if (window == null) return;
        boolean lightBars = !sIsDark;
        window.setStatusBarColor(transparentStatusBar ? Color.TRANSPARENT : BG);
        window.setNavigationBarColor(BG);

        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        if (transparentStatusBar) {
            flags |= View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        }
        if (lightBars) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        window.getDecorView().setSystemUiVisibility(flags);

        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = window.getInsetsController();
            if (ic != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(lightBars ? mask : 0, mask);
            }
        }
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static Path buildSmoothSquirclePath(float w, float h, float radiusPx, boolean topOnly) {
        Path p = new Path();
        if (w <= 0 || h <= 0) return p;
        float e = Math.min(radiusPx * 1.28f, Math.min(w, h) / 2f);
        float c = e * 0.34f;
        p.moveTo(e, 0f);
        p.lineTo(w - e, 0f);
        p.cubicTo(w - c, 0f, w, c, w, e);
        if (topOnly) {
            p.lineTo(w, h);
            p.lineTo(0f, h);
        } else {
            p.lineTo(w, h - e);
            p.cubicTo(w, h - c, w - c, h, w - e, h);
            p.lineTo(e, h);
            p.cubicTo(c, h, 0f, h - c, 0f, h - e);
        }
        p.lineTo(0f, e);
        p.cubicTo(0f, c, c, 0f, e, 0f);
        p.close();
        return p;
    }

    public static Path buildArchWindowPath(float w, float h, float bottomRadiusPx) {
        Path p = new Path();
        if (w <= 0 || h <= 0) return p;
        float archR = w / 2f;
        float br = Math.min(bottomRadiusPx, Math.min(w / 4f, h / 4f));
        if (h <= archR + br) {
            return buildSmoothSquirclePath(w, h, Math.min(w, h) / 3f, false);
        }
        android.graphics.RectF topDome = new android.graphics.RectF(0f, 0f, w, archR * 2f);
        p.moveTo(0f, archR);
        p.arcTo(topDome, 180f, 180f, false);
        p.lineTo(w, h - br);
        p.quadTo(w, h, w - br, h);
        p.lineTo(br, h);
        p.quadTo(0f, h, 0f, h - br);
        p.close();
        return p;
    }

    public static Drawable squircle(final int fillColor, final float radiusPx) {
        return new SquircleDrawable(fillColor, 0, 0f, radiusPx, false);
    }

    /** Reuse the path and drawable during color transitions instead of allocating every frame. */
    static void setSquircleFill(Drawable drawable, int color) {
        SquircleDrawable surface = (SquircleDrawable) drawable;
        surface.fillPaint.setColor(color);
        surface.invalidateSelf();
    }

    public static Drawable squircleBorder(final int fillColor, final int strokeColor,
                                          final float strokeWidthPx, final float radiusPx) {
        return new SquircleDrawable(fillColor, strokeColor, strokeWidthPx, radiusPx, false);
    }

    public static Drawable topSquircle(final int fillColor, final float radiusPx) {
        return new SquircleDrawable(fillColor, 0, 0f, radiusPx, true);
    }

    public static void applySoftShadow(View view, final float radiusPx, float elevationPx) {
        view.setElevation(elevationPx);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                if (v.getWidth() > 0 && v.getHeight() > 0) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
                }
            }
        });
        if (Build.VERSION.SDK_INT >= 28) {
            view.setOutlineAmbientShadowColor(sIsDark ? 0x40000000 : 0x1A0F1424);
            view.setOutlineSpotShadowColor(sIsDark ? 0x55000000 : 0x260F1424);
        }
    }

    public static void bindPressScale(final View view, final float targetScale,
                                      final Runnable onClick, final Runnable onLongClick) {
        bindPressScale(view, targetScale, onClick, onLongClick, true);
    }

    /** Selection cards keep their surface, app icon and text fully opaque while pressed. */
    public static void bindPressScaleOpaque(final View view, final float targetScale,
                                            final Runnable onClick, final Runnable onLongClick) {
        bindPressScale(view, targetScale, onClick, onLongClick, false);
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                v.animate().cancel();
                v.setScaleX(1f);
                v.setScaleY(1f);
                v.setAlpha(1f);
            }
        });
    }

    private static void bindPressScale(final View view, final float targetScale,
                                       final Runnable onClick, final Runnable onLongClick,
                                       final boolean dimOnPress) {
        view.setClickable(true);
        if (onClick != null) {
            view.setOnClickListener(v -> onClick.run());
        }
        if (onLongClick != null) {
            view.setLongClickable(true);
            view.setOnLongClickListener(v -> {
                animatePress(v, 1f, 1f, 120L);
                onLongClick.run();
                return true;
            });
        }
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN && v.isEnabled()) {
                animatePress(v, targetScale, dimOnPress ? 0.86f : 1f, 85L);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                animatePress(v, 1f, 1f, 150L);
            }
            return false;
        });
    }

    private static void animatePress(View view, float scale, float alpha, long duration) {
        view.animate().cancel();
        if (!view.isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
            view.setScaleX(scale);
            view.setScaleY(scale);
            view.setAlpha(alpha);
            return;
        }
        view.animate().scaleX(scale).scaleY(scale).alpha(alpha).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private static final class SquircleDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float radiusPx;
        private final boolean topOnly;
        private final boolean hasStroke;
        private Path cachedPath;
        private int lastW = -1;
        private int lastH = -1;

        SquircleDrawable(int fill, int stroke, float strokeWidth, float radiusPx, boolean topOnly) {
            this.radiusPx = radiusPx;
            this.topOnly = topOnly;
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(fill);
            hasStroke = stroke != 0 && strokeWidth > 0f;
            if (hasStroke) {
                strokePaint.setStyle(Paint.Style.STROKE);
                strokePaint.setColor(stroke);
                strokePaint.setStrokeWidth(strokeWidth);
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;
            if (cachedPath == null || w != lastW || h != lastH) {
                cachedPath = buildSmoothSquirclePath(w, h, radiusPx, topOnly);
                lastW = w;
                lastH = h;
            }
            int save = canvas.save();
            canvas.translate(b.left, b.top);
            canvas.drawPath(cachedPath, fillPaint);
            if (hasStroke) {
                canvas.drawPath(cachedPath, strokePaint);
            }
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter colorFilter) { fillPaint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
