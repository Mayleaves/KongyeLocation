package io.virtualapp.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/** An opaque, borderless selection surface. One owner and one animator per card. */
public final class SelectionCard {
    public interface FrameListener {
        void onFrame(float selectedProgress);
    }

    private final View card;
    private final TextView label;
    private final Drawable surface;
    private final FrameListener frameListener;
    private ValueAnimator animator;
    private boolean initialized;
    private float progress;
    private float targetProgress;
    private int fill = UiKit.CARD_GRAY;
    private int text = UiKit.INK;
    private int targetFill = UiKit.CARD_GRAY;
    private int targetText = UiKit.INK;

    public SelectionCard(View card, TextView label, float radiusPx) {
        this(card, label, radiusPx, null);
    }

    public SelectionCard(View card, TextView label, float radiusPx, FrameListener frameListener) {
        this.card = card;
        this.label = label;
        this.frameListener = frameListener;
        surface = UiKit.squircle(fill, radiusPx);
        card.setBackground(surface);
        if (label != null) label.setTextColor(text);
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) { finish(); }
        });
    }

    public void setSelected(boolean selected, boolean animate) {
        int nextFill = selected ? UiKit.ROSE_SOFT : UiKit.CARD_GRAY;
        int nextText = selected ? UiKit.ROSE_DARK : UiKit.INK;
        float nextProgress = selected ? 1f : 0f;
        boolean unchanged = initialized && targetFill == nextFill && targetText == nextText
                && targetProgress == nextProgress;
        card.setSelected(selected);
        targetFill = nextFill;
        targetText = nextText;
        targetProgress = nextProgress;
        // A new binding must never animate from the previous app's state. Check reduced motion
        // before the unchanged-target return so an in-flight transition can settle immediately.
        if (!initialized || !animate || !card.isAttachedToWindow() || !card.isLaidOut()
                || !card.isShown() || !ValueAnimator.areAnimatorsEnabled()) {
            initialized = true;
            finish();
            return;
        }
        if (unchanged) return;

        cancelAnimator();
        // Retarget from the colors and glyph progress actually on screen, not an old endpoint.
        final int startFill = fill;
        final int startText = text;
        final float startProgress = progress;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(UiTransitions.STATE_DURATION_MS);
        animator.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        animator.addUpdateListener(animation -> {
            if (animator != animation) return;
            float fraction = (Float) animation.getAnimatedValue();
            apply(blendColor(startFill, nextFill, fraction), blendColor(startText, nextText, fraction),
                    startProgress + (nextProgress - startProgress) * fraction);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                apply(targetFill, targetText, targetProgress);
            }
        });
        animator.start();
    }

    public float getProgress() { return progress; }

    /** Detach/dismiss applies the latest requested state and releases all animation callbacks. */
    public void finish() {
        cancelAnimator();
        if (initialized) apply(targetFill, targetText, targetProgress);
    }

    /** A recycled holder starts its next binding with no selection or intermediate colors. */
    public void reset() {
        cancelAnimator();
        initialized = false;
        targetFill = UiKit.CARD_GRAY;
        targetText = UiKit.INK;
        targetProgress = 0f;
        card.setSelected(false);
        apply(targetFill, targetText, targetProgress);
    }

    private void cancelAnimator() {
        if (animator == null) return;
        ValueAnimator previous = animator;
        animator = null;
        // cancel() dispatches onAnimationEnd; removing listeners prevents an endpoint jump.
        previous.removeAllUpdateListeners();
        previous.removeAllListeners();
        previous.cancel();
    }

    private void apply(int fill, int text, float progress) {
        this.fill = fill;
        this.text = text;
        this.progress = progress;
        UiKit.setSquircleFill(surface, fill);
        if (label != null) label.setTextColor(text);
        if (frameListener != null) frameListener.onFrame(progress);
    }

    /** ARGB interpolation also keeps opaque palette endpoints opaque at every frame. */
    public static int blendColor(int from, int to, float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        int alpha = Math.round((from >>> 24) + ((to >>> 24) - (from >>> 24)) * f);
        int red = Math.round((from >> 16 & 255) + ((to >> 16 & 255) - (from >> 16 & 255)) * f);
        int green = Math.round((from >> 8 & 255) + ((to >> 8 & 255) - (from >> 8 & 255)) * f);
        int blue = Math.round((from & 255) + ((to & 255) - (from & 255)) * f);
        return alpha << 24 | red << 16 | green << 8 | blue;
    }
}
