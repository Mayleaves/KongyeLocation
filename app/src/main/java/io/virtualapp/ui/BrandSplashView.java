package io.virtualapp.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * 120fps Interactive "推开任意门 · 时空穿越" Opening Splash Animation:
 * 1. Deep midnight space-time cosmos with radial star-warp streaks & rotating astrolabe orbits
 * 2. Iconic coral-terracotta Anywhere Door (任意门) physically swinging open in 3D perspective
 * 3. Warm golden-amber sunset mountain world revealed inside the open doorway + expanding floor light carpet
 * 4. Gentle camera portal dolly + floating golden stardust across the threshold
 */
public final class BrandSplashView extends View {

    private static final int MIN_DURATION_MS = 1350;
    private static final int MAX_WAIT_MS = 6000;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path innerClip = new Path();
    private final RectF rect = new RectF();
    private final KongyeWordmarkView wordmarkRenderer;
    private final float density;
    private final boolean animationsEnabled = ValueAnimator.areAnimatorsEnabled();
    private final Runnable onFinished;

    private float doorCx, doorCy;
    private float doorW, doorH;
    private float doorTop, doorBottom;
    private boolean lastDark = true;
    private LinearGradient cosmosShader;
    private RadialGradient portalAuraShader;
    private LinearGradient innerSunsetShader;
    private LinearGradient floorSpillShader;

    private long started;
    private boolean contentReady;
    private boolean skipped;
    private boolean finished;

    // Radial star-warp streaks (angleDeg, innerRadiusRatio, speed, sizeDp)
    private static final float[][] WARP_STARS = new float[][]{
            {22f, 0.22f, 0.24f, 1.5f},
            {58f, 0.28f, 0.19f, 1.2f},
            {118f, 0.25f, 0.22f, 1.4f},
            {154f, 0.20f, 0.26f, 1.6f},
            {205f, 0.24f, 0.21f, 1.3f},
            {242f, 0.30f, 0.18f, 1.2f},
            {298f, 0.26f, 0.20f, 1.4f},
            {336f, 0.21f, 0.25f, 1.5f},
            {82f, 0.34f, 0.16f, 1.1f},
            {268f, 0.33f, 0.17f, 1.2f}
    };

    // Portal dust motes drifting out of the open Anywhere Door
    private static final float[][] PORTAL_MOTES = new float[][]{
            {0.47f, 0.56f, -0.05f, -0.09f, 2.1f},
            {0.54f, 0.60f, 0.06f, -0.11f, 1.7f},
            {0.51f, 0.65f, -0.03f, -0.13f, 1.9f},
            {0.56f, 0.52f, 0.08f, -0.07f, 1.5f},
            {0.45f, 0.63f, -0.07f, -0.08f, 1.6f},
            {0.52f, 0.70f, 0.04f, -0.10f, 2.2f}
    };

    public BrandSplashView(Context context, String ignoredVersion, Runnable onFinished) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.wordmarkRenderer = new KongyeWordmarkView(context);
        this.onFinished = onFinished;
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        setBackgroundColor(UiKit.isDark() ? 0xFF0B0E1A : 0xFFFFFFFF);
        setClickable(true);
        setContentDescription("空叶定位时空任意门启动画面");
        setOnClickListener(v -> {
            skipped = true;
            finishIfReady(MAX_WAIT_MS);
        });
    }

    public void markContentReady() {
        contentReady = true;
        if (!finished && started > 0L) {
            long elapsed = animationsEnabled ? (SystemClock.uptimeMillis() - started) : MAX_WAIT_MS;
            finishIfReady(elapsed);
        }
    }

    public void setSystemBarInsets(int topPx, int bottomPx) {
        // Full-bleed edge-to-edge canvas
    }

    private float easeOutCubic(long elapsed, int delayMs, int durationMs) {
        float t = Math.max(0f, Math.min(1f, (elapsed - delayMs) / (float) durationMs));
        float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    private float easeInOutCubic(long elapsed, int delayMs, int durationMs) {
        float t = Math.max(0f, Math.min(1f, (elapsed - delayMs) / (float) durationMs));
        return t < 0.5f ? 4f * t * t * t : 1f - (float) Math.pow(-2f * t + 2f, 3) / 2f;
    }

    private void finishIfReady(long elapsed) {
        if (finished) return;
        if (!skipped && animationsEnabled) {
            if (elapsed < MIN_DURATION_MS) return;
            if (!contentReady && elapsed < MAX_WAIT_MS) return;
        }
        finished = true;
        animate()
                .alpha(0f)
                .setDuration(animationsEnabled ? 260 : 0)
                .withEndAction(() -> {
                    if (onFinished != null) onFinished.run();
                })
                .start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;

        doorCx = w * 0.50f;
        doorCy = h * 0.555f;
        doorW = Math.min(w * 0.34f, 142f * density);
        doorH = doorW * 1.62f;
        doorTop = doorCy - doorH / 2f;
        doorBottom = doorCy + doorH / 2f;
        innerSunsetShader = new LinearGradient(
                0f, doorTop, 0f, doorBottom,
                new int[]{0xFF5D2D46, 0xFFD96D57, 0xFFF5B67C, 0xFFFEE8B6},
                new float[]{0f, 0.42f, 0.78f, 1f},
                Shader.TileMode.CLAMP);
        updateThemeShaders(h, UiKit.isDark());
    }

    private void updateThemeShaders(int h, boolean dark) {
        lastDark = dark;
        cosmosShader = dark
                ? new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{0xFF090C17, 0xFF14162B, 0xFF231B36, 0xFF121420},
                new float[]{0f, 0.42f, 0.76f, 1f},
                Shader.TileMode.CLAMP)
                : new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{0xFFF5F7FD, 0xFFFFF9F5, 0xFFFFFFFF, 0xFFFFFFFF},
                new float[]{0f, 0.45f, 0.80f, 1f},
                Shader.TileMode.CLAMP);
        portalAuraShader = new RadialGradient(
                doorCx, doorCy, doorW * 1.65f,
                dark ? new int[]{0x66F49E7E, 0x28D6645A, 0x0014162B}
                     : new int[]{0x48F6AE8E, 0x1AD96858, 0x00FFFFFF},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP);
        floorSpillShader = new LinearGradient(
                0f, doorBottom - 4f * density, 0f, doorBottom + doorH * 0.62f,
                dark ? new int[]{0xB8FFE2AA, 0x52F49E76, 0x00121420}
                     : new int[]{0x75FFD699, 0x2CF49E76, 0x00FFFFFF},
                new float[]{0f, 0.50f, 1f},
                Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (started == 0L) {
            started = SystemClock.uptimeMillis();
        }
        long elapsed = animationsEnabled ? (SystemClock.uptimeMillis() - started) : MIN_DURATION_MS;

        float doorLeft = doorCx - doorW / 2f;
        float doorRight = doorCx + doorW / 2f;
        float framePad = doorW * 0.085f;

        boolean dark = UiKit.isDark();
        if (dark != lastDark) updateThemeShaders(h, dark);

        // 1. Deep Space-Time Cosmos Backdrop
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(cosmosShader);
        canvas.drawRect(0f, 0f, w, h, paint);
        paint.setShader(null);

        // Graceful camera dolly into the Anywhere Door as it swings open
        float dolly = 1f + 0.08f * easeInOutCubic(elapsed, 120, 1250);
        int camSave = canvas.save();
        canvas.scale(dolly, dolly, doorCx, doorCy);

        // 2. Radial Space-Time Star Warp Trails
        float warpFade = easeOutCubic(elapsed, 0, 420);
        float tSec = elapsed / 1000f;
        drawSpaceTimeWarpStars(canvas, w, h, doorCx, doorCy, tSec, warpFade);

        // 3. Portal Aura Pulsing Behind Door
        float openProg = easeOutCubic(elapsed, 120, 960); // Unhurried, silky 3D door swing
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(Math.round(255f * (0.35f + 0.65f * openProg)));
        paint.setShader(portalAuraShader);
        canvas.drawCircle(doorCx, doorCy, doorW * 1.65f, paint);
        paint.setShader(null);
        paint.setAlpha(255);

        // 4. Back Half of Dual Space-Time Astrolabe Orbits
        float orbitSpin = tSec * 18f;
        drawOrbitArc(canvas, doorCx, doorCy, doorW * 1.42f, doorW * 0.46f, -16f + orbitSpin * 0.25f,
                182f, 176f, 1.5f * density, Color.argb(Math.round(110f * warpFade), 178, 196, 255));
        drawOrbitArc(canvas, doorCx, doorCy, doorW * 1.15f, doorW * 0.36f, 19f - orbitSpin * 0.32f,
                182f, 176f, 1.2f * density, Color.argb(Math.round(85f * warpFade), 255, 206, 168));

        // 5. Horizon Ground & Volumetric Golden Portal Light Carpet
        paint.setStyle(Paint.Style.FILL);
        path.reset();
        path.moveTo(0f, doorBottom - 2f * density);
        path.quadTo(doorCx, doorBottom - 16f * density, w, doorBottom - 2f * density);
        path.lineTo(w, h);
        path.lineTo(0f, h);
        path.close();
        paint.setColor(dark ? 0xFF0E101C : 0xFFFFFFFF);
        canvas.drawPath(path, paint);

        float inLeft = doorLeft + framePad;
        float inTop = doorTop + framePad;
        float inRight = doorRight - framePad;
        float inBottom = doorBottom;
        float inW = inRight - inLeft;
        float inH = inBottom - inTop;

        // Light spill widens across the dark cosmos floor as the Anywhere Door opens!
        float spillSpread = doorW * (0.18f + 0.85f * openProg);
        path.reset();
        path.moveTo(inLeft + inW * (1f - openProg) * 0.65f, inBottom);
        path.lineTo(inRight, inBottom);
        path.lineTo(doorCx + spillSpread, inBottom + doorH * 0.60f);
        path.lineTo(doorCx - spillSpread * 0.82f, inBottom + doorH * 0.60f);
        path.close();
        paint.setAlpha(Math.round(255f * (0.20f + 0.80f * openProg)));
        paint.setShader(floorSpillShader);
        canvas.drawPath(path, paint);
        paint.setShader(null);
        paint.setAlpha(255);

        // 6. Iconic Anywhere Door Outer Frame & Classic Pediment Cornice
        float portalAppear = easeOutCubic(elapsed, 0, 260);
        paint.setColor(Color.argb(Math.round(255f * portalAppear), 229, 107, 94));
        rect.set(doorLeft, doorTop, doorRight, doorBottom);
        canvas.drawRoundRect(rect, 6f * density, 6f * density, paint);

        // Classic Anywhere Door top pediment cornice
        paint.setColor(Color.argb(Math.round(255f * portalAppear), 246, 156, 131));
        rect.set(doorLeft - 6f * density, doorTop - 5f * density,
                doorRight + 6f * density, doorTop + 4.5f * density);
        canvas.drawRoundRect(rect, 3.5f * density, 3.5f * density, paint);

        // Threshold step
        paint.setColor(Color.argb(Math.round(255f * portalAppear), 184, 74, 68));
        rect.set(doorLeft - 5f * density, doorBottom - 2f * density,
                doorRight + 5f * density, doorBottom + 4f * density);
        canvas.drawRoundRect(rect, 2f * density, 2f * density, paint);

        // 7. Another World Revealed Inside the Open Portal (Sunset Sun + Layered Mountains + Pines)
        int portalSave = canvas.save();
        innerClip.reset();
        innerClip.addRect(inLeft, inTop, inRight, inBottom, Path.Direction.CW);
        canvas.clipPath(innerClip);

        paint.setShader(innerSunsetShader);
        canvas.drawRect(inLeft, inTop, inRight, inBottom, paint);
        paint.setShader(null);

        // Sun rising inside destination world
        float sunX = inLeft + inW * 0.64f;
        float sunY = inTop + inH * (0.42f - 0.12f * openProg);
        paint.setColor(0x36FFF4DA);
        canvas.drawCircle(sunX, sunY, inW * 0.34f, paint);
        paint.setColor(0xFFFFF8E4);
        canvas.drawCircle(sunX, sunY, inW * 0.17f, paint);

        // Distant Wild Journey mountains inside doorway
        float mShift = (1f - openProg) * inH * 0.08f;
        path.reset();
        path.moveTo(inLeft, inTop + inH * 0.64f + mShift);
        path.lineTo(inLeft + inW * 0.32f, inTop + inH * 0.46f + mShift);
        path.lineTo(inLeft + inW * 0.62f, inTop + inH * 0.57f + mShift);
        path.lineTo(inRight, inTop + inH * 0.43f + mShift);
        path.lineTo(inRight, inBottom);
        path.lineTo(inLeft, inBottom);
        path.close();
        paint.setColor(0xFF8E3F51);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(inLeft, inTop + inH * 0.76f + mShift * 0.6f);
        path.lineTo(inLeft + inW * 0.46f, inTop + inH * 0.61f + mShift * 0.6f);
        path.lineTo(inLeft + inW * 0.78f, inTop + inH * 0.70f + mShift * 0.6f);
        path.lineTo(inRight, inTop + inH * 0.62f + mShift * 0.6f);
        path.lineTo(inRight, inBottom);
        path.lineTo(inLeft, inBottom);
        path.close();
        paint.setColor(0xFF472337);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(inLeft, inTop + inH * 0.85f);
        path.lineTo(inLeft + inW * 0.52f, inTop + inH * 0.77f);
        path.lineTo(inRight, inTop + inH * 0.84f);
        path.lineTo(inRight, inBottom);
        path.lineTo(inLeft, inBottom);
        path.close();
        paint.setColor(0xFF1A1626);
        canvas.drawPath(path, paint);

        // Destination pine silhouettes inside portal
        drawPine(canvas, inLeft + inW * 0.76f, inTop + inH * 0.53f, inW * 0.14f, inH * 0.33f, 0xFF151320);
        drawPine(canvas, inLeft + inW * 0.24f, inTop + inH * 0.60f, inW * 0.11f, inH * 0.26f, 0xFF151320);

        canvas.restoreToCount(portalSave);

        // 8. 3D Perspective Door Leaf Swinging Open on Left Hinges!
        // Angle goes from 10 deg (almost closed) -> 66 deg (wide open into the portal!)
        double angleRad = Math.toRadians(10.0 + 56.0 * openProg);
        float leafProjW = inW * (float) Math.cos(angleRad);
        float leafSkewY = inH * 0.095f * (float) Math.sin(angleRad);
        float leafRightX = inLeft + leafProjW;

        path.reset();
        path.moveTo(inLeft, inTop);
        path.lineTo(leafRightX, inTop + leafSkewY);
        path.lineTo(leafRightX, inBottom - leafSkewY);
        path.lineTo(inLeft, inBottom);
        path.close();
        paint.setColor(0xFFC54842);
        canvas.drawPath(path, paint);

        // Door leaf sunlit edge thickness
        float edgeThick = Math.max(1.5f * density, 3.2f * density * (float) Math.sin(angleRad));
        path.reset();
        path.moveTo(leafRightX - edgeThick * 0.4f, inTop + leafSkewY);
        path.lineTo(leafRightX + edgeThick * 0.6f, inTop + leafSkewY);
        path.lineTo(leafRightX + edgeThick * 0.6f, inBottom - leafSkewY);
        path.lineTo(leafRightX - edgeThick * 0.4f, inBottom - leafSkewY);
        path.close();
        paint.setColor(0xFFF69E82);
        canvas.drawPath(path, paint);

        // Recessed decorative upper/lower panels on door leaf for authentic Anywhere Door charm
        if (leafProjW > 10f * density) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.1f * density);
            paint.setColor(0x55FFD6C4);
            float pL = inLeft + leafProjW * 0.18f;
            float pR = inLeft + leafProjW * 0.80f;
            path.reset();
            path.moveTo(pL, inTop + inH * 0.10f + leafSkewY * 0.2f);
            path.lineTo(pR, inTop + inH * 0.10f + leafSkewY * 0.8f);
            path.lineTo(pR, inTop + inH * 0.43f + leafSkewY * 0.5f);
            path.lineTo(pL, inTop + inH * 0.43f + leafSkewY * 0.1f);
            path.close();
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        // Luminous Golden Doorknob tracking 3D swing!
        float knobX = inLeft + leafProjW * 0.80f;
        float knobY = (inTop + inBottom) * 0.51f;
        paint.setColor(0x44FFE5A3);
        canvas.drawCircle(knobX, knobY, 5.5f * density, paint);
        paint.setColor(0xFFFFE6A6);
        canvas.drawCircle(knobX, knobY, 2.7f * density, paint);

        // 9. Front Half of Space-Time Orbits + Orbiting 4-Point Star + Drifting Portal Motes
        drawOrbitArc(canvas, doorCx, doorCy, doorW * 1.42f, doorW * 0.46f, -16f + orbitSpin * 0.25f,
                4f, 172f, 2.1f * density, Color.argb(Math.round(215f * warpFade), 255, 224, 178));
        drawOrbitArc(canvas, doorCx, doorCy, doorW * 1.15f, doorW * 0.36f, 19f - orbitSpin * 0.32f,
                6f, 168f, 1.5f * density, Color.argb(Math.round(165f * warpFade), 192, 208, 255));

        drawFourPointStar(canvas,
                doorCx + doorW * 1.18f,
                doorCy - doorW * 0.28f - 6f * density * openProg,
                6.5f * density * warpFade,
                Color.argb(Math.round(245f * warpFade), 255, 248, 235));

        // Golden space-time motes floating out of the open doorway
        if (openProg > 0.15f) {
            float moteAlpha = Math.min(1f, (openProg - 0.15f) / 0.6f);
            for (int i = 0; i < PORTAL_MOTES.length; i++) {
                float[] m = PORTAL_MOTES[i];
                float mx = w * (m[0] + m[2] * tSec);
                float my = h * (m[1] + m[3] * tSec * 0.6f);
                float flick = 0.55f + 0.45f * (float) Math.sin(tSec * 5.2f + i * 1.7f);
                paint.setColor(Color.argb(Math.round(220f * moteAlpha * flick), 255, 222, 162));
                canvas.drawCircle(mx, my, m[4] * density, paint);
            }
        }

        canvas.restoreToCount(camSave);

        // 10. Custom Geometric-Ming Wordmark Above the Portal
        float titleAlpha = easeOutCubic(elapsed, 120, 460);
        float titleLift = (1f - titleAlpha) * 10f * density;
        wordmarkRenderer.drawCenteredAt(canvas, w / 2f, h * 0.175f + titleLift, 32f * density, titleAlpha);

        float subAlpha = easeOutCubic(elapsed, 280, 480);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(11.5f * density);
        paint.setLetterSpacing(0.22f);
        paint.setColor(dark
                ? Color.argb(Math.round(215f * subAlpha), 244, 198, 174)
                : Color.argb(Math.round(215f * subAlpha), 107, 112, 128));
        canvas.drawText("推开任意门 · 瞬息穿越山海", w / 2f, h * 0.175f + titleLift + 52f * density, paint);
        paint.setLetterSpacing(0f);

        finishIfReady(elapsed);
        if (!finished) {
            postInvalidateOnAnimation();
        }
    }

    private void drawSpaceTimeWarpStars(Canvas canvas, int w, int h, float cx, float cy,
                                        float tSec, float fade) {
        float diag = (float) Math.hypot(w, h) * 0.52f;
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < WARP_STARS.length; i++) {
            float[] s = WARP_STARS[i];
            double rad = Math.toRadians(s[0]);
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);
            float travel = (s[1] + tSec * s[2]) % 0.88f;
            float r0 = diag * travel;
            float r1 = r0 + (8f + 16f * travel) * density;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s[3] * density);
            paint.setColor(Color.argb(Math.round(135f * fade * (1f - travel * 0.5f)), 228, 235, 255));
            canvas.drawLine(cx + cos * r0, cy + sin * r0, cx + cos * r1, cy + sin * r1, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawOrbitArc(Canvas canvas, float cx, float cy, float rx, float ry,
                              float tiltDeg, float startAngle, float sweepAngle,
                              float strokePx, int color) {
        int s = canvas.save();
        canvas.rotate(tiltDeg, cx, cy);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokePx);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry);
        canvas.drawArc(rect, startAngle, sweepAngle, false, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(s);
    }

    private void drawFourPointStar(Canvas canvas, float cx, float cy, float r, int color) {
        if (r <= 0.5f) return;
        float in = r * 0.26f;
        path.reset();
        path.moveTo(cx, cy - r);
        path.lineTo(cx + in, cy - in);
        path.lineTo(cx + r, cy);
        path.lineTo(cx + in, cy + in);
        path.lineTo(cx, cy + r);
        path.lineTo(cx - in, cy + in);
        path.lineTo(cx - r, cy);
        path.lineTo(cx - in, cy - in);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void drawPine(Canvas canvas, float cx, float topY, float halfW, float treeH, int color) {
        path.reset();
        path.moveTo(cx, topY);
        path.lineTo(cx - halfW * 0.55f, topY + treeH * 0.36f);
        path.lineTo(cx - halfW * 0.24f, topY + treeH * 0.36f);
        path.lineTo(cx - halfW * 0.78f, topY + treeH * 0.68f);
        path.lineTo(cx - halfW * 0.36f, topY + treeH * 0.68f);
        path.lineTo(cx - halfW, topY + treeH);
        path.lineTo(cx + halfW, topY + treeH);
        path.lineTo(cx + halfW * 0.36f, topY + treeH * 0.68f);
        path.lineTo(cx + halfW * 0.78f, topY + treeH * 0.68f);
        path.lineTo(cx + halfW * 0.24f, topY + treeH * 0.36f);
        path.lineTo(cx + halfW * 0.55f, topY + treeH * 0.36f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }
}
