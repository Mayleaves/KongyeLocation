package io.virtualapp.home;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import io.virtualapp.ui.KSheet;
import io.virtualapp.ui.SelectionCard;
import io.virtualapp.ui.UiKit;

/** An opt-in, native editor. Drafts live only in the sheet until an explicit successful save. */
public final class BuiltInIconSheet {
    private static final String TAG = "KongyeBuiltInIcon";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // One visible editor, no per-package cache of styles, bitmaps, activities or callbacks.
    private static WeakReference<Editor> active = new WeakReference<>(null);

    private BuiltInIconSheet() { }

    /**
     * Call on the main thread, for the explicitly selected package/userId only.
     * worker must execute off the main thread (for example the existing desktopExecutor).
     * Returns a KSheet suitable for customIconSheet, or null if the Activity is already closing.
     * onSaved runs once on the main thread AFTER the atomic PNG/style commit, while the owner is
     * alive, including a dismissal just after commit. It must refresh the app desktop and schedule
     * the existing shortcut-update code on the caller's worker. This helper does neither itself.
     *
     * Keep the returned sheet's internal dismiss listener: it cancels uncommitted writes and
     * releases lifecycle callbacks. Call dismiss() on the sheet during owner cleanup; do not
     * replace setOnDismissListener. Closing without saving never writes, removes or applies an icon.
     */
    public static KSheet show(Activity activity, String packageName, int userId,
                              Executor worker, Runnable onSaved) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("请在主线程打开图标编辑器");
        }
        if (activity == null || worker == null) throw new IllegalArgumentException("Activity 和后台 Executor 不能为空");
        CloneNameStore.key(packageName, userId);
        if (activity.isFinishing() || activity.isDestroyed()) return null;
        Editor previous = active.get();
        if (previous != null) previous.dismiss();
        Editor editor = new Editor(activity, packageName, userId, worker, onSaved);
        active = new WeakReference<>(editor);
        KSheet sheet = editor.ui.sheet;
        editor.application.registerActivityLifecycleCallbacks(editor);
        editor.registered = true;
        try {
            sheet.show();
            if (!sheet.isShowing()) {
                editor.dismiss();
                return null;
            }
            editor.load();
            return sheet;
        } catch (RuntimeException error) {
            editor.dismiss();
            editor.finish();
            throw error;
        }
    }

    private static final class Editor implements Application.ActivityLifecycleCallbacks {
        final Application application;
        final Context host;
        final String packageName;
        final int userId;
        final Executor worker;
        final WeakReference<Activity> owner;
        final AtomicBoolean closed = new AtomicBoolean();
        Ui ui;
        Runnable onSaved;
        AppIcons.WriteRequest request;
        boolean registered;
        boolean disposed;
        boolean loading = true;
        boolean saving;

        Editor(Activity activity, String packageName, int userId, Executor worker, Runnable onSaved) {
            this.application = activity.getApplication();
            this.host = activity.getApplicationContext();
            this.packageName = packageName;
            this.userId = userId;
            this.worker = worker;
            this.owner = new WeakReference<>(activity);
            this.onSaved = onSaved;
            this.ui = new Ui(activity, this);
            ui.bind(IconStyle.defaultStyle());
            ui.setInputsEnabled(false);
            ui.status("正在读取上次保存的样式…", false);
        }

        boolean ownerAlive() {
            Activity activity = owner.get();
            return activity != null && !activity.isFinishing() && !activity.isDestroyed();
        }

        boolean interactive() {
            return !disposed && !closed.get() && !loading && !saving && ownerAlive()
                    && ui != null && ui.sheet.isShowing();
        }

        void load() {
            try {
                worker.execute(new LoadTask(host, packageName, userId, closed, new WeakReference<>(this)));
            } catch (RuntimeException rejected) {
                Log.w(TAG, "Unable to schedule style loading", rejected);
                loaded(null, rejected);
            }
        }

        void loaded(IconStyle style, Throwable failure) {
            if (disposed || closed.get()) return;
            if (!ownerAlive() || ui == null || !ui.sheet.isShowing()) {
                dismiss();
                return;
            }
            loading = false;
            ui.sheet.beginContentTransition();
            ui.bind(style == null ? IconStyle.defaultStyle() : style);
            ui.setInputsEnabled(true);
            ui.status(failure != null ? "无法读取上次样式，可重新设计；当前图标未更改"
                    : style == null ? "仅在点击保存后替换当前图标，取消不会更改图标"
                    : "已读取上次保存的样式；修改后仍需点击保存", failure != null);
        }

        void save() {
            if (disposed || closed.get()) return;
            if (!ownerAlive() || ui == null || !ui.sheet.isShowing()) {
                dismiss();
                return;
            }
            if (loading || saving) {
                toast(loading ? "正在读取样式，请稍候" : "正在保存，请稍候");
                return;
            }
            final IconStyle style;
            try {
                style = ui.styleForSave();
                style.validateForSave();
            } catch (IllegalArgumentException invalid) {
                ui.status(invalid.getMessage(), true);
                toast(invalid.getMessage());
                return;
            }
            saving = true;
            // This closure contains only the target identity, never the Activity, UI or callback.
            final String pkg = packageName;
            final int uid = userId;
            request = new AppIcons.WriteRequest(() -> VirtualCore.get().isAppInstalledAsUser(uid, pkg));
            ui.setInputsEnabled(false);
            ui.status("正在保存…关闭会取消尚未提交的保存", false);
            try {
                worker.execute(new SaveTask(host, packageName, userId, style, request, new WeakReference<>(this)));
            } catch (RuntimeException rejected) {
                Log.w(TAG, "Unable to schedule icon saving", rejected);
                saved(rejected);
            }
        }

        void saved(Throwable failure) {
            if (disposed) return;
            if (!ownerAlive()) {
                dismiss();
                finish();
                return;
            }
            if (request != null && request.isCommitted()) {
                Runnable callback = onSaved;
                dismiss();
                finish();
                if (callback != null) {
                    try {
                        callback.run();
                    } catch (RuntimeException callbackError) {
                        Log.w(TAG, "Icon committed, but caller refresh failed", callbackError);
                        toast("图标已保存，但列表或快捷方式未同步，请重新打开页面");
                    }
                }
                return;
            }
            if (closed.get() || ui == null || !ui.sheet.isShowing()) {
                finish();
                return;
            }
            saving = false;
            request = null;
            ui.setInputsEnabled(true);
            String message = failure instanceof InterruptedIOException ? "保存已取消，当前图标未更改"
                    : failure != null && "分身已被移除".equals(failure.getMessage()) ? "分身已被移除，图标未保存"
                    : "图标未保存，当前图标保持不变，请重试";
            ui.status(message, true);
            toast(message);
        }

        void dismissed() {
            if (!closed.compareAndSet(false, true)) return;
            if (ui != null) ui.stopAnimations();
            ui = null; // Do not retain EditTexts, previews or the Activity's dialog during worker completion.
            if (active.get() == this) active = new WeakReference<>(null);
            // cancel and the final atomic replacement are serialized. A committed save is not undone.
            if (request == null || request.cancel()) finish();
            // If commit already completed, retain only the lifecycle-bound success callback until delivery.
        }

        void dismiss() {
            if (request != null) request.cancel();
            Ui current = ui;
            if (current != null) current.sheet.dismiss();
            dismissed();
        }

        void finish() {
            if (disposed) return;
            disposed = true;
            closed.set(true);
            if (request != null) request.cancel();
            request = null;
            onSaved = null;
            if (ui != null) ui.stopAnimations();
            ui = null;
            if (active.get() == this) active = new WeakReference<>(null);
            if (registered) {
                registered = false;
                application.unregisterActivityLifecycleCallbacks(this);
            }
        }

        void toast(String message) {
            if (ownerAlive()) Toast.makeText(host, message, Toast.LENGTH_LONG).show();
        }

        @Override public void onActivityDestroyed(Activity activity) {
            if (owner.get() != activity) return;
            dismiss();
            finish(); // No callback into a destroyed owner, even when a save has already committed.
        }
        @Override public void onActivityCreated(Activity activity, Bundle state) { }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityResumed(Activity activity) { }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    }

    private static final class LoadTask implements Runnable {
        final Context host;
        final String packageName;
        final int userId;
        final AtomicBoolean closed;
        final WeakReference<Editor> editor;

        LoadTask(Context host, String packageName, int userId, AtomicBoolean closed, WeakReference<Editor> editor) {
            this.host = host;
            this.packageName = packageName;
            this.userId = userId;
            this.closed = closed;
            this.editor = editor;
        }

        @Override public void run() {
            if (closed.get()) return;
            IconStyle style = null;
            Throwable failure = null;
            try {
                requireWorkerThread();
                style = AppIcons.loadGeneratedStyle(host, packageName, userId);
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Unable to load generated icon style", error);
                failure = error;
            }
            final IconStyle loaded = style;
            final Throwable result = failure;
            final WeakReference<Editor> recipient = editor;
            MAIN.post(() -> {
                Editor live = recipient.get();
                if (live != null) live.loaded(loaded, result);
            });
        }
    }

    private static final class SaveTask implements Runnable {
        final Context host;
        final String packageName;
        final int userId;
        final IconStyle style;
        final AppIcons.WriteRequest request;
        final WeakReference<Editor> editor;

        SaveTask(Context host, String packageName, int userId, IconStyle style,
                 AppIcons.WriteRequest request, WeakReference<Editor> editor) {
            this.host = host;
            this.packageName = packageName;
            this.userId = userId;
            this.style = style;
            this.request = request;
            this.editor = editor;
        }

        @Override public void run() {
            Throwable failure = null;
            try {
                requireWorkerThread();
                request.checkActive();
                if (!VirtualCore.get().isAppInstalledAsUser(userId, packageName)) {
                    throw new IOException("分身已被移除");
                }
                AppIcons.saveGenerated(host, packageName, userId, style, request);
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Unable to save generated icon", error);
                failure = error;
            }
            final Throwable result = failure;
            final WeakReference<Editor> recipient = editor;
            MAIN.post(() -> {
                Editor live = recipient.get();
                if (live != null) live.saved(result);
            });
        }
    }

    private static void requireWorkerThread() throws IOException {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IOException("图标读写需要后台 Executor");
    }

    private static final class Ui {
        final KSheet sheet;
        final Editor editor;
        final Context context;
        final LinearLayout body;
        final PreviewView preview;
        final TextView previewCaption;
        final TextView status;
        final TextView count;
        final EditText text;
        final TextView cancel;
        final ColorControls background;
        final ColorControls foreground;
        final LinearLayout patterns;
        final LinearLayout textSection;
        final List<View> controls = new ArrayList<>();
        final List<TextView> modeButtons = new ArrayList<>();
        final List<SelectionCard> modeCards = new ArrayList<>();
        final List<LinearLayout> patternButtons = new ArrayList<>();
        final List<SelectionCard> patternCards = new ArrayList<>();
        final List<PreviewView> patternPreviews = new ArrayList<>();
        IconStyle.Mode mode = IconStyle.Mode.PATTERN;
        IconStyle.Pattern pattern = IconStyle.Pattern.STAR;
        int backgroundColor = 0xFFDF6E5B;
        int foregroundColor = 0xFFFFFFFF;
        boolean transparentBackground;
        String validText = "";
        boolean binding;

        Ui(Activity activity, Editor editor) {
            this.editor = editor;
            this.context = activity;
            sheet = new KSheet(activity, "内置图标", "本地生成；只有点击保存才会替换当前图标");
            sheet.setOnDismissListener(editor::dismissed);
            body = sheet.getBody();
            preview = new PreviewView(activity);
            LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(dp(112), dp(112));
            previewLp.gravity = Gravity.CENTER_HORIZONTAL;
            body.addView(preview, previewLp);
            previewCaption = label("实时预览", 12.5f, UiKit.TEXT_2);
            previewCaption.setGravity(Gravity.CENTER);
            body.addView(previewCaption, spaced(6));
            status = label("", 12.5f, UiKit.TEXT_2);
            status.setGravity(Gravity.CENTER);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(status, spaced(6));

            sectionTitle(body, "图标内容");
            LinearLayout modes = row();
            for (IconStyle.Mode option : IconStyle.Mode.values()) {
                TextView button = label(option.label, 14, UiKit.INK);
                button.setGravity(Gravity.CENTER);
                modes.addView(button, cell(dp(48), modes.getChildCount() > 0));
                modeButtons.add(button);
                modeCards.add(new SelectionCard(button, button, dp(14)));
                controls.add(button);
                UiKit.bindPressScaleOpaque(button, 0.97f, () -> {
                    if (!editor.interactive() || mode == option) return;
                    sheet.beginContentTransition();
                    mode = option;
                    updatePreview();
                }, null);
            }
            body.addView(modes, new LinearLayout.LayoutParams(-1, -2));
            patterns = column();
            IconStyle.Pattern[] choices = IconStyle.Pattern.values();
            for (int start = 0; start < choices.length; start += 4) {
                LinearLayout row = row();
                for (int i = start; i < Math.min(start + 4, choices.length); i++) {
                    final IconStyle.Pattern choice = choices[i];
                    LinearLayout tile = column();
                    tile.setGravity(Gravity.CENTER);
                    tile.setMinimumHeight(dp(76));
                    tile.setPadding(dp(2), dp(6), dp(2), dp(6));
                    PreviewView small = new PreviewView(activity);
                    small.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    tile.addView(small, new LinearLayout.LayoutParams(dp(40), dp(40)));
                    TextView name = label(choice.label, 12, UiKit.INK);
                    name.setGravity(Gravity.CENTER);
                    tile.addView(name, spaced(3));
                    row.addView(tile, cell(-2, row.getChildCount() > 0));
                    patternButtons.add(tile);
                    patternCards.add(new SelectionCard(tile, name, dp(14)));
                    patternPreviews.add(small);
                    controls.add(tile);
                    UiKit.bindPressScaleOpaque(tile, 0.97f, () -> {
                        if (!editor.interactive()) return;
                        pattern = choice;
                        updatePreview();
                    }, null);
                }
                patterns.addView(row, spaced(6));
            }
            body.addView(patterns, new LinearLayout.LayoutParams(-1, -2));

            textSection = column();
            sectionTitle(textSection, "图标文字");
            text = input("例如：A、工作、2", "图标文字，可主动输入编号");
            text.setFilters(new InputFilter[]{new CodePointFilter(IconStyle.MAX_TEXT_CODE_POINTS)});
            text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            textSection.addView(text, new LinearLayout.LayoutParams(-1, -2));
            controls.add(text);
            count = label("", 12, UiKit.TEXT_2);
            textSection.addView(count, spaced(5));
            textSection.addView(label("编号只会在你主动输入时出现，不修改名称编号设置", 12, UiKit.TEXT_2), spaced(3));
            body.addView(textSection, new LinearLayout.LayoutParams(-1, -2));
            background = new ColorControls("背景颜色", true);
            foreground = new ColorControls("前景颜色", false);
            body.addView(background.section, new LinearLayout.LayoutParams(-1, -2));
            body.addView(foreground.section, new LinearLayout.LayoutParams(-1, -2));
            text.addTextChangedListener(watcher(this::updatePreview));

            cancel = label("取消，不更改图标", 14, UiKit.TEXT_2);
            cancel.setGravity(Gravity.CENTER);
            cancel.setMinimumHeight(dp(48));
            cancel.setPadding(dp(8), dp(10), dp(8), dp(10));
            cancel.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(14)));
            LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
            cancelLp.topMargin = dp(14);
            body.addView(cancel, cancelLp);
            UiKit.bindPressScaleOpaque(cancel, 0.97f, editor::dismiss, null);
            sheet.addPrimaryButton("保存图标", editor::save, false);
        }

        void bind(IconStyle style) {
            binding = true;
            mode = style.mode;
            pattern = style.pattern;
            transparentBackground = (style.backgroundColor >>> 24) == 0;
            backgroundColor = transparentBackground ? 0xFFDF6E5B : style.backgroundColor;
            foregroundColor = style.foregroundColor;
            validText = style.text;
            background.hex.setText(IconStyle.toHex(backgroundColor));
            foreground.hex.setText(IconStyle.toHex(foregroundColor));
            text.setText(style.text);
            text.setSelection(text.getText().length());
            binding = false;
            updatePreview();
        }

        void updatePreview() {
            if (binding) return;
            boolean transparent = transparentBackground && mode != IconStyle.Mode.SOLID;
            boolean colorsValid = true;
            try {
                backgroundColor = IconStyle.parseHex(background.hex.getText().toString());
                background.hex.setError(null);
            } catch (IllegalArgumentException invalid) {
                background.hex.setError(transparent ? null : invalid.getMessage());
                if (!transparent) colorsValid = false;
            }
            try {
                foregroundColor = IconStyle.parseHex(foreground.hex.getText().toString());
                foreground.hex.setError(null);
            } catch (IllegalArgumentException invalid) {
                foreground.hex.setError(invalid.getMessage());
                if (mode != IconStyle.Mode.SOLID) colorsValid = false;
            }
            String raw = text.getText().toString();
            try {
                validText = IconStyle.normalizeText(raw);
                text.setError(null);
            } catch (IllegalArgumentException invalid) {
                if (mode == IconStyle.Mode.TEXT) text.setError(invalid.getMessage());
            }
            int effectiveBackground = transparent ? 0 : backgroundColor;
            previewCaption.setText(!colorsValid ? "HEX 未完整，预览保留上次有效颜色"
                    : transparent ? "透明背景 · 棋盘格仅用于预览，不会保存" : "实时预览 · 保存后生效");
            count.setText(raw.codePointCount(0, raw.length()) + " / " + IconStyle.MAX_TEXT_CODE_POINTS
                    + " 个 Unicode 字符；文字会自动缩小，组合字符可能占多个名额");
            preview.setStyle(new IconStyle(mode, pattern, effectiveBackground, foregroundColor, validText));
            IconStyle.Mode[] modes = IconStyle.Mode.values();
            for (int i = 0; i < modes.length; i++) {
                TextView button = modeButtons.get(i);
                boolean selected = modes[i] == mode;
                modeCards.get(i).setSelected(selected, true);
                button.setContentDescription(modes[i].label + (selected ? "，已选中" : ""));
            }
            IconStyle.Pattern[] choices = IconStyle.Pattern.values();
            for (int i = 0; i < choices.length; i++) {
                boolean selected = choices[i] == pattern;
                LinearLayout tile = patternButtons.get(i);
                patternCards.get(i).setSelected(selected, true);
                tile.setContentDescription(choices[i].label + (selected ? "，已选中" : ""));
                patternPreviews.get(i).setStyle(new IconStyle(IconStyle.Mode.PATTERN, choices[i],
                        effectiveBackground, foregroundColor, ""));
            }
            background.update(effectiveBackground);
            foreground.update(foregroundColor);
            updateTransparentChoice(editor.interactive());
            patterns.setVisibility(mode == IconStyle.Mode.PATTERN ? View.VISIBLE : View.GONE);
            textSection.setVisibility(mode == IconStyle.Mode.TEXT ? View.VISIBLE : View.GONE);
            foreground.section.setVisibility(mode == IconStyle.Mode.SOLID ? View.GONE : View.VISIBLE);
        }

        IconStyle styleForSave() {
            int bg = 0;
            int fg = foregroundColor;
            if (!transparentBackground || mode == IconStyle.Mode.SOLID) {
                try {
                    bg = IconStyle.parseHex(background.hex.getText().toString());
                } catch (IllegalArgumentException invalid) {
                    background.hex.setError(invalid.getMessage());
                    background.hex.requestFocus();
                    throw invalid;
                }
            }
            if (mode != IconStyle.Mode.SOLID) {
                try {
                    fg = IconStyle.parseHex(foreground.hex.getText().toString());
                } catch (IllegalArgumentException invalid) {
                    foreground.hex.setError(invalid.getMessage());
                    foreground.hex.requestFocus();
                    throw invalid;
                }
            }
            String value = validText;
            if (mode == IconStyle.Mode.TEXT) {
                try {
                    value = IconStyle.normalizeText(text.getText().toString());
                    if (value.isEmpty()) throw new IllegalArgumentException("请输入图标文字");
                    text.setError(null);
                } catch (IllegalArgumentException invalid) {
                    text.setError(invalid.getMessage());
                    text.requestFocus();
                    throw invalid;
                }
            }
            return new IconStyle(mode, pattern, bg, fg, value);
        }

        void setInputsEnabled(boolean enabled) {
            for (View view : controls) view.setEnabled(enabled);
            updateTransparentChoice(enabled);
        }

        void stopAnimations() {
            for (SelectionCard card : modeCards) card.finish();
            for (SelectionCard card : patternCards) card.finish();
            background.stopAnimations();
            foreground.stopAnimations();
            for (View view : controls) {
                view.animate().cancel();
                view.setScaleX(1f);
                view.setScaleY(1f);
            }
            cancel.animate().cancel();
        }

        void updateTransparentChoice(boolean enabled) {
            boolean allowed = mode != IconStyle.Mode.SOLID;
            boolean selected = allowed && transparentBackground;
            TextView choice = background.transparent;
            choice.setText(allowed ? "透明背景 · 只保留图案或文字" : "透明背景仅适用于图案或文字");
            choice.setEnabled(enabled && allowed);
            background.transparentCard.setSelected(selected, true);
            choice.setContentDescription("透明背景" + (selected ? "，已选中" : "")
                    + (allowed ? "，再次点击切换回纯色背景" : "，纯色图标不可使用"));
        }

        void status(String message, boolean error) {
            sheet.beginContentTransition();
            status.setText(message);
            status.setTextColor(error ? UiKit.warningText() : UiKit.TEXT_2);
        }

        final class ColorControls {
            final LinearLayout section;
            final EditText hex;
            final TextView transparent;
            final SelectionCard transparentCard;
            final List<SwatchView> swatches = new ArrayList<>();

            ColorControls(String title, boolean allowTransparent) {
                section = column();
                sectionTitle(section, title);
                hex = input("#RRGGBB", title + " HEX，6 位颜色");
                hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
                hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                hex.setSelectAllOnFocus(true);
                List<BuiltInIcons.Swatch> palette = BuiltInIcons.palette();
                for (int start = 0; start < palette.size(); start += 4) {
                    LinearLayout row = row();
                    for (int i = start; i < Math.min(start + 4, palette.size()); i++) {
                        BuiltInIcons.Swatch choice = palette.get(i);
                        SwatchView swatch = new SwatchView(context, title, choice);
                        row.addView(swatch, cell(dp(48), row.getChildCount() > 0));
                        swatches.add(swatch);
                        controls.add(swatch);
                        UiKit.bindPressScaleOpaque(swatch, 0.94f, () -> {
                            if (!editor.interactive()) return;
                            hex.setText(IconStyle.toHex(choice.color));
                        }, null);
                    }
                    section.addView(row, spaced(3));
                }
                transparent = allowTransparent ? label("透明背景 · 只保留图案或文字", 14, UiKit.TEXT_2) : null;
                transparentCard = transparent == null ? null : new SelectionCard(transparent, transparent, dp(14));
                if (transparent != null) {
                    transparent.setGravity(Gravity.CENTER);
                    transparent.setMinimumHeight(dp(48));
                    transparent.setPadding(dp(8), dp(10), dp(8), dp(10));
                    section.addView(transparent, spaced(4));
                    controls.add(transparent);
                    UiKit.bindPressScaleOpaque(transparent, 0.97f, () -> {
                        if (!editor.interactive() || mode == IconStyle.Mode.SOLID) return;
                        transparentBackground = !transparentBackground;
                        updatePreview();
                    }, null);
                }
                section.addView(hex, spaced(4));
                controls.add(hex);
                section.addView(label(allowTransparent ? "HEX 用于纯色背景；选择颜色或编辑 HEX 可退出透明背景"
                        : "也可输入自定义 HEX，例如 #DF6E5B", 12, UiKit.TEXT_2), spaced(4));
                hex.addTextChangedListener(watcher(() -> {
                    if (binding) return;
                    if (allowTransparent) transparentBackground = false;
                    updatePreview();
                }));
            }

            void update(int color) {
                for (SwatchView swatch : swatches) swatch.select(swatch.choice.color == color);
            }

            void stopAnimations() {
                for (SwatchView swatch : swatches) swatch.selection.finish();
                if (transparentCard != null) transparentCard.finish();
            }
        }

        EditText input(String hint, String description) {
            EditText edit = new EditText(context);
            edit.setSingleLine(true);
            edit.setTextSize(15);
            edit.setTextColor(UiKit.INK);
            edit.setHint(hint);
            edit.setHintTextColor(UiKit.TEXT_2);
            edit.setContentDescription(description);
            edit.setPadding(dp(14), dp(11), dp(14), dp(11));
            edit.setBackground(UiKit.squircle(UiKit.CARD_GRAY, dp(14)));
            return edit;
        }

        TextView label(String value, float size, int color) {
            TextView text = new TextView(context);
            text.setText(value);
            text.setTextSize(size);
            text.setTextColor(color);
            return text;
        }

        void sectionTitle(LinearLayout parent, String value) {
            TextView title = label(value, 13.5f, UiKit.INK);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            LinearLayout.LayoutParams lp = spaced(14);
            lp.bottomMargin = dp(6);
            parent.addView(title, lp);
        }

        LinearLayout row() {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            return row;
        }

        LinearLayout column() {
            LinearLayout column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            return column;
        }

        LinearLayout.LayoutParams spaced(int top) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(top);
            return lp;
        }

        LinearLayout.LayoutParams cell(int height, boolean gap) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, 1f);
            if (gap) lp.leftMargin = dp(6);
            return lp;
        }

        int dp(float value) {
            return UiKit.dp(context, value);
        }
    }

    /** Counts Unicode code points, unlike Android's UTF-16 LengthFilter. Never cuts a surrogate pair. */
    static final class CodePointFilter implements InputFilter {
        final int limit;

        CodePointFilter(int limit) {
            this.limit = limit;
        }

        @Override public CharSequence filter(CharSequence source, int start, int end,
                                              Spanned dest, int dstart, int dend) {
            if (start == end) return null; // Always permit deletion.
            int outside = Character.codePointCount(dest, 0, dstart)
                    + Character.codePointCount(dest, dend, dest.length());
            int joinLeft = dstart > 0 && Character.isHighSurrogate(dest.charAt(dstart - 1))
                    && Character.isLowSurrogate(source.charAt(start)) ? 1 : 0;
            boolean afterLow = dend < dest.length() && Character.isLowSurrogate(dest.charAt(dend));
            int joinRight = afterLow && Character.isHighSurrogate(source.charAt(end - 1)) ? 1 : 0;
            if (outside + Character.codePointCount(source, start, end) - joinLeft - joinRight <= limit) {
                return null;
            }
            int cut = start;
            int best = start;
            int points = 0;
            while (cut < end) {
                char first = source.charAt(cut++);
                if (Character.isHighSurrogate(first) && cut < end
                        && Character.isLowSurrogate(source.charAt(cut))) cut++;
                points++;
                int joinsAfter = afterLow && Character.isHighSurrogate(source.charAt(cut - 1)) ? 1 : 0;
                int count = outside + points - joinLeft - joinsAfter;
                if (count <= limit) best = cut;
                if (count > limit + 1) break; // A boundary join can save at most one code point.
            }
            // Include pairs formed across an IME insertion boundary, not just pairs inside source.
            return source.subSequence(start, best);
        }
    }

    private static TextWatcher watcher(Runnable afterChange) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { afterChange.run(); }
        };
    }

    private static final class PreviewView extends View {
        private final RectF bounds = new RectF();
        private final Paint checkerPaint = new Paint();
        private IconStyle style;

        PreviewView(Context context) {
            super(context);
            setContentDescription("图标实时预览");
        }

        void setStyle(IconStyle style) {
            this.style = style;
            setContentDescription("图标实时预览：" + style.mode.label
                    + (style.mode == IconStyle.Mode.TEXT ? "，" + style.text
                    : style.mode == IconStyle.Mode.PATTERN ? "，" + style.pattern.label : "")
                    + ((style.backgroundColor >>> 24) == 0 ? "，透明背景" : ""));
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float side = Math.min(getWidth(), getHeight());
            bounds.set((getWidth() - side) / 2f, (getHeight() - side) / 2f,
                    (getWidth() + side) / 2f, (getHeight() + side) / 2f);
            if (style != null && (style.backgroundColor >>> 24) == 0) {
                // UI-only transparency guide. BuiltInIcons.render never draws a checkerboard.
                int save = canvas.save();
                canvas.clipRect(bounds);
                float tile = Math.max(1, UiKit.dp(getContext(), 12));
                int row = 0;
                for (float y = bounds.top; y < bounds.bottom; y += tile, row++) {
                    int column = 0;
                    for (float x = bounds.left; x < bounds.right; x += tile, column++) {
                        checkerPaint.setColor((row + column) % 2 == 0 ? UiKit.CARD_GRAY : UiKit.LINE);
                        canvas.drawRect(x, y, x + tile, y + tile, checkerPaint);
                    }
                }
                canvas.restoreToCount(save);
            }
            BuiltInIcons.draw(canvas, style, bounds);
        }
    }

    private static final class SwatchView extends View {
        final BuiltInIcons.Swatch choice;
        final String title;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path check = new Path();
        final SelectionCard selection;

        SwatchView(Context context, String title, BuiltInIcons.Swatch choice) {
            super(context);
            this.title = title;
            this.choice = choice;
            selection = new SelectionCard(this, null, UiKit.dp(context, 14));
            select(false);
        }

        void select(boolean selected) {
            selection.setSelected(selected, true);
            setContentDescription(title + "，" + choice.label + "，" + IconStyle.toHex(choice.color)
                    + (selected ? "，已选中" : ""));
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = UiKit.dp(getContext(), 16);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(choice.color);
            canvas.drawCircle(cx, cy, radius, paint);
            float progress = selection.getProgress();
            if (progress > 0f) {
                int save = canvas.save();
                canvas.scale(progress, progress, cx, cy);
                paint.setStyle(Paint.Style.STROKE);
                int color = choice.color;
                int brightness = ((color >> 16 & 255) * 299 + (color >> 8 & 255) * 587 + (color & 255) * 114) / 1000;
                paint.setColor(brightness > 160 ? 0xFF242834 : 0xFFFFFFFF);
                paint.setStrokeWidth(UiKit.dp(getContext(), 2));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                check.reset();
                check.moveTo(cx - radius * 0.45f, cy);
                check.lineTo(cx - radius * 0.1f, cy + radius * 0.35f);
                check.lineTo(cx + radius * 0.5f, cy - radius * 0.35f);
                canvas.drawPath(check, paint);
                canvas.restoreToCount(save);
            }
        }
    }
}
