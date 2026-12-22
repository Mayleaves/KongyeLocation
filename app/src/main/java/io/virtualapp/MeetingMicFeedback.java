package io.virtualapp;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.support.v7.view.WindowCallbackWrapper;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.ViewTreeObserver;
import android.widget.TextView;

/**
 * Passive feedback on the meeting toolbar. WeCom retains every input event and
 * owns the mic state. A changed action label is UI feedback, not proof of audio.
 */
final class MeetingMicFeedback extends WindowCallbackWrapper implements ViewTreeObserver.OnPreDrawListener {
    private static final String TAG = "KongyeMeeting";
    private final Window.Callback previous;
    private final ViewGroup decor;
    private final Rect bounds = new Rect();
    private final int slop;
    private View down, pending;
    private final Runnable timeout = () -> update(true);
    private final Runnable dismiss = this::clear;
    private float x, y, pendingX, pendingY;
    private long started;
    private int original;
    private int downAction;
    private boolean active;
    private long dispatchMs;
    private TextView hint;

    static void attach(Activity activity) {
        Window window = activity.getWindow();
        if (window.getCallback() == null || window.getCallback() instanceof MeetingMicFeedback
                || !(window.getDecorView() instanceof ViewGroup)) return;
        window.setCallback(new MeetingMicFeedback(window));
    }

    static void detach(Activity activity) {
        Window window = activity.getWindow();
        if (window.getCallback() instanceof MeetingMicFeedback) {
            MeetingMicFeedback feedback = (MeetingMicFeedback) window.getCallback();
            feedback.down = null;
            feedback.clear();
            window.setCallback(feedback.previous);
        }
    }

    private MeetingMicFeedback(Window window) {
        super(window.getCallback());
        previous = window.getCallback();
        decor = (ViewGroup) window.getDecorView();
        slop = ViewConfiguration.get(decor.getContext()).getScaledTouchSlop();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            x = event.getX();
            y = event.getY();
            down = null;
        } else if (down != null && (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1
                || Math.abs(event.getX() - x) > slop || Math.abs(event.getY() - y) > slop)) {
            down = null;
        }
        View tapped = action == MotionEvent.ACTION_UP ? down : null;
        long when = event.getEventTime();
        boolean shortTap = tapped != null && when - event.getDownTime() < ViewConfiguration.getLongPressTimeout();
        if (action == MotionEvent.ACTION_UP) down = null;

        // Dispatch before inspecting any view. Never enqueue, swallow or replay a tap.
        boolean handled = super.dispatchTouchEvent(event);
        if (!handled || decor.getWindowToken() == null || !decor.hasWindowFocus()) return handled;
        if (action == MotionEvent.ACTION_DOWN && y > decor.getHeight() * .66f) {
            down = hit(decor, x, y);
            downAction = down == null ? 0 : label(down);
        } else if (shortTap && downAction != 0 && tapped.isShown()) {
            long sent = SystemClock.uptimeMillis();
            if (active && original == downAction && pending == tapped) return handled;
            clear();
            started = when;
            dispatchMs = sent - started;
            original = downAction;
            pending = tapped;
            pendingX = x;
            pendingY = y;
            active = true;
            decor.getViewTreeObserver().addOnPreDrawListener(this);
            decor.postDelayed(timeout, MeetingMicTiming.TIMEOUT_MS);
            update(false);
        }
        return handled;
    }

    // Only examine a visible, compact clickable control under the finger.
    private View hit(View view, float x, float y) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0
                || !view.getGlobalVisibleRect(bounds) || !bounds.contains((int) x, (int) y)) return null;
        if (view.isClickable() && view.isEnabled() && bounds.width() <= decor.getWidth() / 3
                && bounds.height() <= decor.getHeight() / 4) {
            return label(view) != 0 ? view : null;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; --i) {
                View match = hit(group.getChildAt(i), x, y);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static int label(View view) {
        if (view.getVisibility() != View.VISIBLE) return 0;
        int action = MeetingMicTiming.action(view.getContentDescription());
        if (action != 0) return action;
        if (view instanceof TextView) return MeetingMicTiming.action(((TextView) view).getText());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                action = label(group.getChildAt(i));
                if (action != 0) return action;
            }
        }
        return 0;
    }

    @Override public boolean onPreDraw() {
        update(false);
        return true;
    }

    private void update(boolean deadline) {
        if (pending == null) return;
        if (!decor.hasWindowFocus()) {
            clear();
            return;
        }
        if (!pending.isShown() || !pending.getGlobalVisibleRect(bounds)) {
            // The toolbar can rebuild its buttons when the call state changes.
            pending = hit(decor, pendingX, pendingY);
            if (pending == null || !pending.getGlobalVisibleRect(bounds)) {
                clear();
                return;
            }
        }
        long elapsed = SystemClock.uptimeMillis() - started;
        int state = MeetingMicTiming.state(original, label(pending), elapsed);
        if (!active) {
            if (state == MeetingMicTiming.CHANGED) clear();
            return;
        }
        if (state == MeetingMicTiming.CHANGED || state == MeetingMicTiming.TIMEOUT || deadline) {
            boolean changed = state == MeetingMicTiming.CHANGED;
            Log.i(TAG, "Mic label " + (changed ? "changed" : "unchanged")
                    + " elapsedMs=" + elapsed + " dispatchMs=" + dispatchMs);
            if (changed) {
                clear();
            } else {
                active = false;
                decor.removeCallbacks(timeout);
                showHint(MeetingMicTiming.message(original, true));
                decor.postDelayed(dismiss, 1800);
            }
        } else if (hint == null) {
            showHint(MeetingMicTiming.message(original, false));
        }
    }

    private void showHint(String text) {
        if (hint != null) decor.getOverlay().remove(hint);
        hint = new TextView(decor.getContext());
        hint.setText(text);
        hint.setTextSize(13);
        hint.setTextColor(0xFFFFFFFF);
        int pad = Math.round(8 * decor.getResources().getDisplayMetrics().density);
        hint.setPadding(2 * pad, pad, 2 * pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2292C33);
        bg.setCornerRadius(2 * pad);
        hint.setBackground(bg);
        hint.measure(View.MeasureSpec.makeMeasureSpec(Math.max(0, decor.getWidth() - 2 * pad),
                View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED);
        int left = (decor.getWidth() - hint.getMeasuredWidth()) / 2;
        int bottom = bounds.top - pad;
        hint.layout(left, bottom - hint.getMeasuredHeight(), left + hint.getMeasuredWidth(), bottom);
        // A ViewOverlay has no input target and cannot displace meeting controls.
        decor.getOverlay().add(hint);
    }

    private void clear() {
        active = false;
        decor.removeCallbacks(timeout);
        decor.removeCallbacks(dismiss);
        ViewTreeObserver observer = decor.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(this);
        pending = null;
        if (hint != null) decor.getOverlay().remove(hint);
        hint = null;
    }
}
