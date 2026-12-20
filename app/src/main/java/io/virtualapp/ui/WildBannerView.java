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
import android.os.SystemClock;
import android.view.View;

/**
 * Living Ambient Space-Time Anywhere Door Header Banner:
 * - Guaranteed zero-overlap layout: topSafeInsetPx ensures the Anywhere Door stays strictly below
 *   the top-right "收藏" and "设置" pills on all punch-hole / status-bar heights!
 * - Smooth ambient animation (auto-paused when window is hidden):
 *   1. 3D orbiting starlight gliding along the tilted Space-Time Ring (behind & in front of the door)
 *   2. Gently breathing ajar Anywhere Door leaf & pulsing inner sunset sun
 *   3. Warm golden stardust motes floating out across the portal light carpet + periodic shooting meteor
 */
public final class WildBannerView extends View {

    public static final int SCENE_HOME_HERO = 0;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path doorInnerClip = new Path();
    private final RectF rect = new RectF();
    private final float density;
    private final boolean animEnabled = ValueAnimator.areAnimatorsEnabled();

    private int topSafeInsetPx;
    private int lastW = -1;
    private int lastH = -1;
    private int lastSafeInset = -1;
    private boolean lastDark = true;

    private float dCx, dCy, dW, dH, dLeft, dTop, dRight, dBottom;
    private LinearGradient skyShader;
    private LinearGradient innerPortalShader;
    private LinearGradient spillShader;
    private LinearGradient bottomFadeShader;
    private RadialGradient doorGlowShader;

    private long baseTimeMs;
    private boolean framePending;
    private boolean animationPaused;

    public void setAnimationPaused(boolean paused) {
        animationPaused = paused;
        if (!paused) postInvalidateOnAnimation();
    }
    private final Runnable nextFrame = () -> {
        framePending = false;
        if (hasWindowFocus() && isShown()) invalidate();
    };
    private static final float[][] STARS = {
            {0.11f, 0.22f, 1.3f}, {0.26f, 0.16f, 1.0f},
            {0.40f, 0.27f, 1.2f}, {0.18f, 0.36f, 0.9f}, {0.33f, 0.38f, 1.1f}
    };

    // Normalized portal motes (xOffsetRatio, speedY, phaseOffset, radiusDp)
    private static final float[][] MOTES = new float[][]{
            {-0.22f, 0.28f, 0.0f, 1.8f},
            {0.18f, 0.34f, 0.37f, 1.4f},
            {-0.04f, 0.24f, 0.68f, 2.0f},
            {0.31f, 0.30f, 0.83f, 1.5f}
    };

    public WildBannerView(Context context, int ignoredScene) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.topSafeInsetPx = Math.round(78f * density);
    }

    public void setTopSafeInsetPx(int safePx) {
        if (this.topSafeInsetPx != safePx) {
            this.topSafeInsetPx = safePx;
            invalidate();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(nextFrame);
        framePending = false;
        super.onDetachedFromWindow();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && animEnabled) postInvalidateOnAnimation();
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible && animEnabled && hasWindowFocus()) postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (baseTimeMs == 0L) {
            baseTimeMs = SystemClock.uptimeMillis();
        }
        float tSec = animEnabled ? ((SystemClock.uptimeMillis() - baseTimeMs) / 1000f) : 1.2f;

        boolean dark = UiKit.isDark();
        if (w != lastW || h != lastH || topSafeInsetPx != lastSafeInset || dark != lastDark) {
            lastW = w;
            lastH = h;
            lastSafeInset = topSafeInsetPx;
            lastDark = dark;
            rebuildGeometryAndShaders(w, h, dark);
        }

        drawAnimatedPortalHero(canvas, w, h, tSec, dark);

        // Leave the render thread free during task switches, dialogs and system prompts.
        if (!animationPaused && !framePending && animEnabled && hasWindowFocus() && getWindowVisibility() == VISIBLE && isShown()) {
            framePending = postDelayed(nextFrame, 30L);
        }
    }

    private void rebuildGeometryAndShaders(int w, int h, boolean dark) {
        // Strictly place the Anywhere Door below the top action row ("收藏" + 日夜切换 + "设置")!
        float minDoorTop = topSafeInsetPx + 10f * density;
        dTop = Math.max(h * 0.36f, minDoorTop);
        dBottom = Math.min(h * 0.78f, dTop + h * 0.39f);
        if (dBottom - dTop < 56f * density) {
            dBottom = Math.min(h * 0.82f, dTop + 56f * density);
        }
        dH = dBottom - dTop;
        dW = dH / 1.50f;
        dCx = w * 0.72f;
        dCy = (dTop + dBottom) * 0.5f;
        dLeft = dCx - dW * 0.5f;
        dRight = dCx + dW * 0.5f;

        if (dark) {
            skyShader = new LinearGradient(
                    0f, 0f, 0f, h * 0.90f,
                    new int[]{0xFF0D101E, 0xFF1A1932, 0xFF31213B, 0xFF1B1726},
                    new float[]{0f, 0.44f, 0.78f, 1f},
                    Shader.TileMode.CLAMP);
            doorGlowShader = new RadialGradient(
                    dCx, dCy, dW * 1.9f,
                    new int[]{0x5CF49E7E, 0x22D8685B, 0x001A1932},
                    new float[]{0f, 0.58f, 1f},
                    Shader.TileMode.CLAMP);
            innerPortalShader = new LinearGradient(
                    0f, dTop, 0f, dBottom,
                    new int[]{0xFF6B324A, 0xFFE2785A, 0xFFFCE2AA},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP);
            spillShader = new LinearGradient(
                    0f, dBottom, 0f, h * 0.98f,
                    new int[]{0x96FFE1A8, 0x3AF49E76, 0x0013151C},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP);
            bottomFadeShader = new LinearGradient(
                    0f, h * 0.72f, 0f, h,
                    new int[]{0x0013151C, 0xCC13151C, UiKit.BG},
                    new float[]{0f, 0.70f, 1f},
                    Shader.TileMode.CLAMP);
        } else {
            // Pure White Light Mode: Crisp sunlit morning sky fading seamlessly into #FFFFFF
            skyShader = new LinearGradient(
                    0f, 0f, 0f, h * 0.92f,
                    new int[]{0xFFF4F7FD, 0xFFFFF8F4, 0xFFFFF4EE, 0xFFFFFFFF},
                    new float[]{0f, 0.45f, 0.78f, 1f},
                    Shader.TileMode.CLAMP);
            doorGlowShader = new RadialGradient(
                    dCx, dCy, dW * 1.9f,
                    new int[]{0x42F7B090, 0x18DF6E5B, 0x00FFFFFF},
                    new float[]{0f, 0.58f, 1f},
                    Shader.TileMode.CLAMP);
            innerPortalShader = new LinearGradient(
                    0f, dTop, 0f, dBottom,
                    new int[]{0xFF7B3E56, 0xFFE67F61, 0xFFFEE7B8},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP);
            spillShader = new LinearGradient(
                    0f, dBottom, 0f, h * 0.98f,
                    new int[]{0x66FFD699, 0x26F49E76, 0x00FFFFFF},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP);
            bottomFadeShader = new LinearGradient(
                    0f, h * 0.70f, 0f, h,
                    new int[]{0x00FFFFFF, 0xD8FFFFFF, 0xFFFFFFFF},
                    new float[]{0f, 0.68f, 1f},
                    Shader.TileMode.CLAMP);
        }
    }

    private void drawAnimatedPortalHero(Canvas canvas, int w, int h, float tSec, boolean dark) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(skyShader);
        canvas.drawRect(0f, 0f, w, h, paint);
        paint.setShader(null);

        // 1. Twinkling upper-left constellation stars / sunlit sparkles
        for (int i = 0; i < STARS.length; i++) {
            float tw = 0.55f + 0.45f * (float) Math.sin(tSec * 2.2f + i * 1.6f);
            if (dark) {
                paint.setColor(Color.argb(Math.round(175f * tw), 255, 245, 230));
            } else {
                paint.setColor(Color.argb(Math.round(115f * tw), 228, 128, 102));
            }
            canvas.drawCircle(w * STARS[i][0], h * STARS[i][1], STARS[i][2] * density, paint);
        }

        // Periodic gliding shooting meteor across upper-left sky (every 4.8s cycle)
        if (dark) {
            float meteorCycle = (tSec % 4.8f);
            if (meteorCycle < 1.15f) {
                float mp = meteorCycle / 1.15f;
                float mx1 = w * (0.14f + 0.26f * mp);
                float my1 = h * (0.15f + 0.14f * mp);
                float mx0 = mx1 - w * 0.085f;
                float my0 = my1 - h * 0.046f;
                int mAlpha = Math.round(180f * (float) Math.sin(mp * Math.PI));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.3f * density);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(Color.argb(mAlpha, 255, 234, 200));
                canvas.drawLine(mx0, my0, mx1, my1, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(Math.min(255, mAlpha + 50), 255, 248, 235));
                canvas.drawCircle(mx1, my1, 1.6f * density, paint);
            }
        }

        // 2. Pulsing Portal Aura Behind Anywhere Door
        float auraPulse = 0.88f + 0.12f * (float) Math.sin(tSec * 1.8f);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(Math.round(255f * auraPulse));
        paint.setShader(doorGlowShader);
        canvas.drawCircle(dCx, dCy, dW * 1.9f, paint);
        paint.setShader(null);
        paint.setAlpha(255);

        // Orbit parameters (tilted -16 deg around portal center)
        float orbitCx = dCx;
        float orbitCy = dCy + dH * 0.04f;
        float orbitRx = dW * 1.44f;
        float orbitRy = dW * 0.44f;
        float orbitTiltDeg = -16f;
        float orbitAngleRad = tSec * 1.15f;
        boolean starInFront = Math.sin(orbitAngleRad) >= 0.0;

        // 3. Back Half of Space-Time Orbit Ring (+ orbiting star if currently behind the door!)
        drawOrbitArc(canvas, orbitCx, orbitCy, orbitRx, orbitRy, orbitTiltDeg,
                183f, 174f, 1.3f * density, dark ? 0x58B8C6FF : 0x52D8A28E);
        if (!starInFront) {
            drawOrbitingStarOnEllipse(canvas, orbitCx, orbitCy, orbitRx, orbitRy, orbitTiltDeg,
                    orbitAngleRad, 3.3f * density, dark ? 0xB8DCE6FF : 0xCCD96B58);
        }

        // 4. Layered Mountain Ridges
        paint.setStyle(Paint.Style.FILL);
        path.reset();
        path.moveTo(0f, h * 0.69f);
        path.lineTo(w * 0.20f, h * 0.59f);
        path.lineTo(w * 0.42f, h * 0.67f);
        path.lineTo(dCx, dBottom - dH * 0.30f);
        path.lineTo(w * 0.88f, h * 0.66f);
        path.lineTo(w, h * 0.60f);
        path.lineTo(w, h);
        path.lineTo(0f, h);
        path.close();
        paint.setColor(dark ? 0xFF261C33 : 0xFFF5EAE5);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(0f, h * 0.79f);
        path.lineTo(w * 0.28f, h * 0.74f);
        path.lineTo(dCx, dBottom - 1f * density);
        path.lineTo(w * 0.87f, h * 0.75f);
        path.lineTo(w, h * 0.78f);
        path.lineTo(w, h);
        path.lineTo(0f, h);
        path.close();
        paint.setColor(dark ? 0xFF161522 : 0xFFFAF3EF);
        canvas.drawPath(path, paint);

        // 5. Breathing Volumetric Golden Portal Light Carpet
        float pad = dW * 0.10f;
        float doorBreath = (float) Math.sin(tSec * 1.6f);
        float spreadW = dW * (0.92f + 0.06f * doorBreath);
        path.reset();
        path.moveTo(dLeft + pad, dBottom);
        path.lineTo(dRight - pad, dBottom);
        path.lineTo(dCx + spreadW, h * 0.98f);
        path.lineTo(dCx - spreadW, h * 0.98f);
        path.close();
        paint.setShader(spillShader);
        canvas.drawPath(path, paint);
        paint.setShader(null);

        // 6. Open Anywhere Door
        drawAnimatedAnywhereDoor(canvas, tSec, doorBreath);

        // 7. Drifting Space-Time Motes Rising from Open Portal
        for (int i = 0; i < MOTES.length; i++) {
            float[] m = MOTES[i];
            float prog = (tSec * m[1] + m[2]) % 1.0f;
            float mx = dCx + dW * (m[0] + 0.10f * (float) Math.sin(tSec * 2.0f + i));
            float my = dBottom + 8f * density - prog * (dH * 0.78f);
            int mAlpha = Math.round((dark ? 210f : 155f) * (float) Math.sin(prog * Math.PI));
            paint.setColor(dark
                    ? Color.argb(mAlpha, 255, 226, 170)
                    : Color.argb(mAlpha, 226, 122, 92));
            canvas.drawCircle(mx, my, m[3] * density, paint);
        }

        // 8. Front Half of Space-Time Orbit Ring (+ 3D orbiting star when in front of door!)
        drawOrbitArc(canvas, orbitCx, orbitCy, orbitRx, orbitRy, orbitTiltDeg,
                5f, 170f, 1.8f * density, dark ? 0xCCFFE0B2 : 0xAAEA8D6A);
        if (starInFront) {
            drawOrbitingStarOnEllipse(canvas, orbitCx, orbitCy, orbitRx, orbitRy, orbitTiltDeg,
                    orbitAngleRad, 4.6f * density, dark ? 0xFFFFF9ED : 0xFFDF6E5B);
        }

        // Foreground slender pine silhouettes on far right & mid-valley
        int pineColor = dark ? 0xFF131420 : 0xFFE2CFC7;
        drawPine(canvas, w * 0.91f, dTop + dH * 0.26f, w * 0.036f, dH * 0.76f, pineColor);
        drawPine(canvas, w * 0.85f, dTop + dH * 0.45f, w * 0.026f, dH * 0.56f, pineColor);

        // Seamless bottom fade into UiKit.BG (#13151C in Dark, #FFFFFF in Light)
        paint.setShader(bottomFadeShader);
        canvas.drawRect(0f, h * 0.70f, w, h, paint);
        paint.setShader(null);
    }

    private void drawAnimatedAnywhereDoor(Canvas canvas, float tSec, float doorBreath) {
        float pad = dW * 0.10f;

        // Outer Coral-Rose Frame & Classic Top Cornice
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFE56B5E);
        rect.set(dLeft, dTop, dRight, dBottom);
        canvas.drawRoundRect(rect, 3f * density, 3f * density, paint);

        paint.setColor(0xFFF69C83);
        rect.set(dLeft - dW * 0.07f, dTop - dH * 0.032f, dRight + dW * 0.07f, dTop + dH * 0.028f);
        canvas.drawRoundRect(rect, 2f * density, 2f * density, paint);

        float inL = dLeft + pad;
        float inT = dTop + pad * 0.9f;
        float inR = dRight - pad;
        float inB = dBottom;
        float inW = inR - inL;
        float inH = inB - inT;

        int innerSave = canvas.save();
        doorInnerClip.reset();
        doorInnerClip.addRect(inL, inT, inR, inB, Path.Direction.CW);
        canvas.clipPath(doorInnerClip);

        paint.setShader(innerPortalShader);
        canvas.drawRect(inL, inT, inR, inB, paint);
        paint.setShader(null);

        // Softly pulsing sunset sun inside portal
        float sunX = inL + inW * 0.68f;
        float sunY = inT + inH * 0.31f;
        float sunHalo = inW * (0.29f + 0.04f * (float) Math.sin(tSec * 2.4f));
        paint.setColor(0x38FFF4DA);
        canvas.drawCircle(sunX, sunY, sunHalo, paint);
        paint.setColor(0xFFFFF8E4);
        canvas.drawCircle(sunX, sunY, inW * 0.18f, paint);

        path.reset();
        path.moveTo(inL, inT + inH * 0.68f);
        path.lineTo(inL + inW * 0.42f, inT + inH * 0.49f);
        path.lineTo(inL + inW * 0.72f, inT + inH * 0.59f);
        path.lineTo(inR, inT + inH * 0.46f);
        path.lineTo(inR, inB);
        path.lineTo(inL, inB);
        path.close();
        paint.setColor(0xFF8C3E50);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(inL, inT + inH * 0.80f);
        path.lineTo(inL + inW * 0.55f, inT + inH * 0.66f);
        path.lineTo(inR, inT + inH * 0.76f);
        path.lineTo(inR, inB);
        path.lineTo(inL, inB);
        path.close();
        paint.setColor(0xFF28192B);
        canvas.drawPath(path, paint);

        drawPine(canvas, inL + inW * 0.78f, inT + inH * 0.54f, inW * 0.16f, inH * 0.32f, 0xFF151320);
        canvas.restoreToCount(innerSave);

        // Gently swaying 3D ajar door leaf!
        float leafRatio = 0.43f + 0.035f * doorBreath;
        float leafR = inL + inW * leafRatio;
        path.reset();
        path.moveTo(inL, inT);
        path.lineTo(leafR, inT + inH * 0.085f);
        path.lineTo(leafR, inB - inH * 0.085f);
        path.lineTo(inL, inB);
        path.close();
        paint.setColor(0xFFC54842);
        canvas.drawPath(path, paint);

        paint.setColor(0xFFFFE5A3);
        canvas.drawCircle(inL + inW * (leafRatio * 0.78f), (inT + inB) * 0.51f,
                Math.max(1.6f * density, inW * 0.065f), paint);
    }

    private void drawOrbitingStarOnEllipse(Canvas canvas, float cx, float cy, float rx, float ry,
                                           float tiltDeg, float angleRad, float starR, int color) {
        float ex = rx * (float) Math.cos(angleRad);
        float ey = ry * (float) Math.sin(angleRad);
        double tiltRad = Math.toRadians(tiltDeg);
        float cosT = (float) Math.cos(tiltRad);
        float sinT = (float) Math.sin(tiltRad);
        float sx = cx + ex * cosT - ey * sinT;
        float sy = cy + ex * sinT + ey * cosT;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x36FFE5B4);
        canvas.drawCircle(sx, sy, starR * 1.8f, paint);
        drawFourPointStar(canvas, sx, sy, starR, color);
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
        float in = r * 0.27f;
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
