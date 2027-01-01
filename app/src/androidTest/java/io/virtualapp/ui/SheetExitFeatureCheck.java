package io.virtualapp.ui;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.virtualapp.SandboxActivity;

/** Check actual modal exit frames; real accessibility-service QA uses the separate process-safe script. */
public final class SheetExitFeatureCheck extends Instrumentation {
    private int assertions;
    private Activity owner;
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        Context host = getTargetContext();
        if (!host.getPackageName().endsWith(".lab")) {
            result.putString("stream", "FAIL: use a disposable Lab emulator only\n");
            finish(Activity.RESULT_CANCELED, result); return;
        }
        int outcome = Activity.RESULT_CANCELED;
        try {
            owner = startActivitySync(new Intent(host, SandboxActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra("skip_splash", true));
            KSheet[] sheet = new KSheet[1];
            AtomicInteger actions = new AtomicInteger();
            main(() -> {
                sheet[0] = new KSheet(owner, "关闭动画自检", "关闭之后再执行操作");
                sheet[0].addOption(null, "关闭面板", "验证真实关闭过渡", false, actions::incrementAndGet);
                sheet[0].show();
            });
            Dialog dialog = dialog(sheet[0]);
            View panel = dialog.findViewById(android.support.design.R.id.design_bottom_sheet);
            View scrim = dialog.findViewById(android.support.design.R.id.touch_outside);
            long end = SystemClock.uptimeMillis() + 5000;
            while (SystemClock.uptimeMillis() < end && (panel.getHeight() == 0 || Math.abs(panel.getTranslationY()) > 0.1f)) SystemClock.sleep(50);
            List<Float> positions = new ArrayList<>(), alphas = new ArrayList<>();
            CountDownLatch sampled = new CountDownLatch(1);
            main(() -> {
                long started = SystemClock.uptimeMillis();
                Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
                    @Override public void doFrame(long time) {
                        positions.add(panel.getTranslationY()); alphas.add(scrim.getAlpha());
                        if (SystemClock.uptimeMillis() - started < 420 && dialog.isShowing()) Choreographer.getInstance().postFrameCallback(this);
                        else sampled.countDown();
                    }
                });
                View action = text(dialog.getWindow().getDecorView(), "关闭面板");
                while (action != null && !action.isClickable() && action.getParent() instanceof View) action = (View) action.getParent();
                check(action != null && action.performClick(), "Close action was not clickable");
                check(dialog.isShowing(), "Bottom sheet disappeared immediately without an exit transition");
                check(actions.get() == 0, "Next action ran before the old modal finished closing");
            });
            check(sampled.await(3, TimeUnit.SECONDS), "Exit frame sampling did not complete");
            end = SystemClock.uptimeMillis() + 3000;
            while (SystemClock.uptimeMillis() < end && (dialog.isShowing() || actions.get() != 1)) SystemClock.sleep(50);
            check(!dialog.isShowing() && actions.get() == 1, "Exit failed to dismiss or delivered multiple actions");
            long intermediate = positions.stream().filter(y -> y > 1f && y < panel.getHeight() - 1f).distinct().count();
            check(intermediate >= 3, "Exit had no intermediate sheet positions: " + positions);
            check(alphas.stream().anyMatch(a -> a > 0.01f && a < 0.99f), "Backdrop did not fade during exit");
            result.putString("stream", "PASS SheetExitFeatureCheck: " + assertions + " assertions; " + intermediate + " intermediate positions\n");
            outcome = Activity.RESULT_OK;
        } catch (Throwable failure) {
            result.putString("stream", "FAIL SheetExitFeatureCheck: " + failure + "\n" + android.util.Log.getStackTraceString(failure));
        } finally { main(() -> { if (owner != null) owner.finish(); }); }
        finish(outcome, result);
    }
    private void main(Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure.set(error); } });
        if (failure.get() != null) throw new AssertionError("UI operation failed", failure.get());
    }
    private static Dialog dialog(KSheet sheet) {
        try { Field field = KSheet.class.getDeclaredField("dialog"); field.setAccessible(true); return (Dialog) field.get(sheet); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private static TextView text(View view, String value) {
        if (view instanceof TextView && value.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            TextView found = text(((ViewGroup) view).getChildAt(i), value); if (found != null) return found;
        }
        return null;
    }
    private void check(boolean ok, String message) { assertions++; if (!ok) throw new AssertionError(message); }
}
