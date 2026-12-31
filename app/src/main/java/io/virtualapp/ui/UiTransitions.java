package io.virtualapp.ui;

import android.animation.ValueAnimator;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

/** Animate state-dependent bounds and visibility together, without animating network progress frames. */
public final class UiTransitions {
    public static final long STATE_DURATION_MS = 240L;

    private UiTransitions() { }

    public static void begin(ViewGroup root) {
        if (!root.isLaidOut() || !root.isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) return;
        TransitionSet transition = new TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER)
                .addTransition(new ChangeBounds()).addTransition(new Fade(Fade.IN | Fade.OUT));
        transition.setDuration(STATE_DURATION_MS);
        transition.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        TransitionManager.beginDelayedTransition(root, transition);
    }

    public static void end(ViewGroup root) {
        TransitionManager.endTransitions(root);
    }
}
