package io.virtualapp.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;

/** Freeze the old window, apply the new palette once, then reveal the new UI from the tapped control. */
public final class ThemeTransition {
    public static final String OVERLAY_TAG = "kongye-theme-reveal";
    private static final long MAX_SNAPSHOT_PIXELS = 2_000_000L;
    private final Activity activity;
    private ViewGroup decor;
    private RevealView overlay;
    private ValueAnimator animator;
    private ViewTreeObserver.OnPreDrawListener ready;
    private final Runnable abandon = this::finish;

    public ThemeTransition(Activity activity) { this.activity = activity; }

    public boolean isRunning() { return overlay != null; }

    public void change(View origin, Runnable apply) {
        if (isRunning() || activity.isFinishing() || activity.isDestroyed()) return;
        View root = activity.getWindow().getDecorView();
        if (!(root instanceof ViewGroup) || root.getWidth() == 0 || root.getHeight() == 0
                || !ValueAnimator.areAnimatorsEnabled()) {
            apply.run();
            return;
        }
        int width = root.getWidth(), height = root.getHeight();
        float scale = Math.min(1f, (float) Math.sqrt((double) MAX_SNAPSHOT_PIXELS / ((long) width * height)));
        Bitmap snapshot = null;
        try {
            snapshot = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(snapshot);
            canvas.scale((float) snapshot.getWidth() / width, (float) snapshot.getHeight() / height);
            root.draw(canvas);
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            if (snapshot != null) snapshot.recycle();
            apply.run();
            return;
        }
        int[] rootPosition = new int[2];
        root.getLocationInWindow(rootPosition);
        float centerX = width * 0.5f, centerY = height * 0.2f;
        if (origin != null && origin.isAttachedToWindow()) {
            int[] location = new int[2];
            origin.getLocationInWindow(location);
            centerX = location[0] - rootPosition[0] + origin.getWidth() / 2f;
            centerY = location[1] - rootPosition[1] + origin.getHeight() / 2f;
        }
        decor = (ViewGroup) root;
        overlay = new RevealView(snapshot, Math.max(0f, Math.min(width, centerX)),
                Math.max(0f, Math.min(height, centerY)));
        decor.addView(overlay, new ViewGroup.LayoutParams(-1, -1));
        try {
            apply.run();
        } catch (RuntimeException failure) {
            finish();
            throw failure;
        }
        ready = () -> {
            removeReadyListener();
            if (overlay == null) return true;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(420L);
            animator.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
            animator.addUpdateListener(animation -> {
                if (overlay != null) {
                    overlay.progress = (Float) animation.getAnimatedValue();
                    overlay.invalidate();
                }
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) { finish(); }
            });
            decor.removeCallbacks(abandon);
            animator.start();
            return true;
        };
        decor.getViewTreeObserver().addOnPreDrawListener(ready);
        decor.postDelayed(abandon, 1000L);
        decor.invalidate();
    }

    private void removeReadyListener() {
        if (ready != null && decor != null && decor.getViewTreeObserver().isAlive()) {
            decor.getViewTreeObserver().removeOnPreDrawListener(ready);
        }
        ready = null;
    }

    /** Navigation, resize or destruction releases drawing data without reverting the saved preference. */
    public void finish() {
        removeReadyListener();
        if (decor != null) decor.removeCallbacks(abandon);
        if (animator != null) {
            ValueAnimator old = animator;
            animator = null;
            old.removeAllListeners();
            old.removeAllUpdateListeners();
            old.cancel();
        }
        if (overlay != null) {
            RevealView old = overlay;
            overlay = null;
            Bitmap image = old.snapshot;
            old.snapshot = null;
            if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
            if (image != null && decor != null) {
                // Let the final display list retire before recycling. This callback retains only the bitmap.
                decor.postDelayed(image::recycle, 32L);
            }
        }
        decor = null;
    }

    private final class RevealView extends View {
        private Bitmap snapshot;
        private final float centerX, centerY;
        private final Path circle = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF destination = new RectF();
        private float progress;

        RevealView(Bitmap snapshot, float centerX, float centerY) {
            super(activity);
            this.snapshot = snapshot;
            this.centerX = centerX;
            this.centerY = centerY;
            setTag(OVERLAY_TAG);
            setClickable(true);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            if (oldWidth > 0 && oldHeight > 0 && (width != oldWidth || height != oldHeight)) {
                post(ThemeTransition.this::finish);
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (snapshot == null || snapshot.isRecycled()) return;
            float radius = (float) Math.hypot(Math.max(centerX, getWidth() - centerX),
                    Math.max(centerY, getHeight() - centerY)) + 1f;
            int saved = canvas.save();
            if (progress > 0f) {
                circle.reset();
                circle.addCircle(centerX, centerY, radius * progress, Path.Direction.CW);
                canvas.clipOutPath(circle);
            }
            destination.set(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(snapshot, (Rect) null, destination, paint);
            canvas.restoreToCount(saved);
        }
    }
}
