package io.virtualapp.location;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * High-frame-rate, instant-loading Gaode slippy map:
 * - True 120fps continuous fractional pinch-zoom (zoomLevel double) anchored at finger focal point
 * - Non-blocking async OkHttp HTTP/2 multiplexed tile pipeline (maxRequests=48, maxRequestsPerHost=20)
 * - Instant Call.cancel() on layer switch + center-outward tile spiral ordering + automatic CDN shard failover
 * - Gentle warm-paper ColorMatrix filter on daytime tiles for eye comfort
 */
public final class GaodeMapView extends View {

    public static final int LAYER_GAODE_STREET = 0;
    public static final int LAYER_GAODE_SATELLITE = 1;
    public static final int LAYER_GAODE_PURE = 2;

    private static final double LN2 = Math.log(2.0);
    private static final double MIN_ZOOM = 3.0;
    private static final double MAX_ZOOM = 18.4;
    private static final String TILE_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final OkHttpClient TILE_HTTP = buildTileHttpClient();

    private static OkHttpClient buildTileHttpClient() {
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(48);
        dispatcher.setMaxRequestsPerHost(20);
        return new OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectTimeout(2500, TimeUnit.MILLISECONDS)
                .readTimeout(3500, TimeUnit.MILLISECONDS)
                .connectionPool(new ConnectionPool(12, 3, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)
                .build();
    }

    public interface Listener {
        void onCenterMoved(GeoPoint wgsCenter, boolean userGesture);
        void onMapIdle(GeoPoint wgsCenter);
        void onTileStateChanged(boolean ok, String layerLabel);
    }

    private static final class PendingTile {
        final String key;
        final int layerType;
        final int z;
        final int x;
        final int y;
        final float distSq;

        PendingTile(String key, int layerType, int z, int x, int y, float distSq) {
            this.key = key;
            this.layerType = layerType;
            this.z = z;
            this.x = x;
            this.y = y;
            this.distSq = distSq;
        }
    }

    private final Paint warmDayPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint lightDayPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint rawBitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint crossfadePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint vectorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pinTailPath = new Path();
    private final Rect srcSubRect = new Rect();
    private final RectF dstTileRect = new RectF();
    private final RectF tempPillRect = new RectF();
    private final List<PendingTile> pendingBatch = new ArrayList<>(36);

    private final LruCache<String, Bitmap> memoryCache = new LruCache<String, Bitmap>(36 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private final ExecutorService diskWorkers = Executors.newFixedThreadPool(3);
    private final ExecutorService decodeWorkers = Executors.newFixedThreadPool(4);
    private final Set<String> inFlight = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, Call> activeCalls = new ConcurrentHashMap<>();
    private final Map<String, Long> recentFailures = new ConcurrentHashMap<>();
    private final AtomicInteger layerEpoch = new AtomicInteger(1);
    private final AtomicBoolean redrawScheduled = new AtomicBoolean(false);
    private volatile Set<String> visibleKeys = Collections.emptySet();
    private volatile boolean detached;

    private final File diskCacheDir;
    private final float density;
    private final float baseTileSize;
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private final OverScroller scroller;
    private ValueAnimator zoomAnimator;

    private final Runnable idleNotifier = new Runnable() {
        @Override
        public void run() {
            if (!detached && listener != null) {
                listener.onMapIdle(getCenterWgs84());
            }
        }
    };

    private int layer = LAYER_GAODE_STREET;
    private int previousLayer = -1;
    private long layerSwitchTimeMs = 0L;

    private double zoomLevel = 15.0;
    private double centerWorldX;
    private double centerWorldY;

    private float lastTouchX;
    private float lastTouchY;
    private boolean isDragging;
    private boolean isPinching;
    private int lastScrollerX;
    private int lastScrollerY;
    private Listener listener;

    public GaodeMapView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        baseTileSize = 256f * Math.min(2.15f, Math.max(1.5f, density * 0.76f));
        diskCacheDir = new File(context.getCacheDir(), "kongye-map-tiles-v2");
        //noinspection ResultOfMethodCallIgnored
        diskCacheDir.mkdirs();

        // Hue-preserving Twilight Dark Map matrix:
        // Remaps bright daytime tiles (#FFFFFF/#F6F4F0) into soft twilight slate (#1B1E2A/#222530),
        // keeping rivers twilight-blue, parks deep pine-green, highways warm bronze, and Chinese labels crisp silver-cream!
        ColorMatrix twilightMatrix = new ColorMatrix(new float[]{
                 0.1152f, -0.7161f, -0.1391f, 0f, 215.7f,
                -0.3648f, -0.2361f, -0.1391f, 0f, 218.7f,
                -0.3648f, -0.7161f,  0.3409f, 0f, 230.7f,
                 0f,       0f,       0f,      1f,   0f
        });
        warmDayPaint.setColorFilter(new ColorMatrixColorFilter(twilightMatrix));

        ColorMatrix satDimMatrix = new ColorMatrix(new float[]{
                0.86f, 0f, 0f, 0f, 0f,
                0f, 0.86f, 0f, 0f, 0f,
                0f, 0f, 0.88f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
        });
        rawBitmapPaint.setColorFilter(new ColorMatrixColorFilter(satDimMatrix));

        labelPaint.setTextSize(10.5f * density);
        labelPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        scroller = new OverScroller(context);
        setContentDescription("高德交互地图，拖动选点，双指无级缩放");
        setFocusable(true);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float prevFocusX;
            private float prevFocusY;

            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                cancelAnimations();
                isPinching = true;
                prevFocusX = detector.getFocusX();
                prevFocusY = detector.getFocusY();
                removeCallbacks(idleNotifier);
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float focusX = detector.getFocusX();
                float focusY = detector.getFocusY();

                float panDx = focusX - prevFocusX;
                float panDy = focusY - prevFocusY;
                prevFocusX = focusX;
                prevFocusY = focusY;

                centerWorldX = wrapWorldX(centerWorldX - panDx);
                centerWorldY = clampWorldY(centerWorldY - panDy);

                if (factor > 0.01f && Math.abs(factor - 1f) > 0.0005f) {
                    double nextZoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoomLevel + Math.log(factor) / LN2));
                    applyZoomAtPoint(nextZoom, focusX, focusY);
                } else {
                    postInvalidateOnAnimation();
                }

                if (listener != null) {
                    listener.onCenterMoved(getCenterWgs84(), true);
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                isPinching = false;
                postInvalidateOnAnimation();
                scheduleIdle();
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                cancelAnimations();
                double target = Math.min(MAX_ZOOM, Math.floor(zoomLevel + 1.001));
                animateZoomAround(target, e.getX(), e.getY(), true);
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (getWidth() > 0 && getHeight() > 0) {
                    cancelAnimations();
                    double dx = e.getX() - getWidth() / 2f;
                    double dy = e.getY() - getHeight() / 2f;
                    if (Math.hypot(dx, dy) > 8 * density) {
                        centerWorldX = wrapWorldX(centerWorldX + dx);
                        centerWorldY = clampWorldY(centerWorldY + dy);
                        postInvalidateOnAnimation();
                        if (listener != null) {
                            listener.onCenterMoved(getCenterWgs84(), true);
                        }
                        scheduleIdle();
                    }
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (isPinching) return false;
                scroller.forceFinished(true);
                lastScrollerX = 0;
                lastScrollerY = 0;
                int bound = 100_000;
                scroller.fling(0, 0,
                        Math.round(-velocityX * 0.72f),
                        Math.round(-velocityY * 0.72f),
                        -bound, bound, -bound, bound);
                postInvalidateOnAnimation();
                return true;
            }
        });

        setCenterWgs84(new GeoPoint(31.230416, 121.473701), 15, false);
    }

    private void cancelAnimations() {
        if (!scroller.isFinished()) {
            scroller.forceFinished(true);
        }
        if (zoomAnimator != null && zoomAnimator.isRunning()) {
            zoomAnimator.cancel();
        }
    }

    private void cancelAllActiveCalls() {
        for (Call c : activeCalls.values()) {
            try {
                c.cancel();
            } catch (Throwable ignored) {
            }
        }
        activeCalls.clear();
        inFlight.clear();
        recentFailures.clear();
    }

    private void applyZoomAtPoint(double targetZoom, float pivotScreenX, float pivotScreenY) {
        double clamped = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, targetZoom));
        if (Math.abs(clamped - zoomLevel) < 1e-6) return;

        double oldWorld = worldSizeAt(zoomLevel);
        double newWorld = worldSizeAt(clamped);
        double ratio = newWorld / oldWorld;

        double fx = getWidth() > 0 ? (pivotScreenX - getWidth() / 2.0) : 0.0;
        double fy = getHeight() > 0 ? (pivotScreenY - getHeight() / 2.0) : 0.0;

        zoomLevel = clamped;
        centerWorldX = wrapWorldX((centerWorldX + fx) * ratio - fx);
        centerWorldY = clampWorldY((centerWorldY + fy) * ratio - fy);
        postInvalidateOnAnimation();
    }

    private void animateZoomAround(final double targetZoom, final float px, final float py, final boolean notifyIdle) {
        cancelAnimations();
        final double startZoom = zoomLevel;
        final double clampedTarget = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, targetZoom));
        if (Math.abs(clampedTarget - startZoom) < 0.01) return;

        zoomAnimator = ValueAnimator.ofFloat(0f, 1f);
        zoomAnimator.setDuration(200);
        zoomAnimator.setInterpolator(new DecelerateInterpolator(1.5f));
        zoomAnimator.addUpdateListener(anim -> {
            float f = (Float) anim.getAnimatedValue();
            double z = startZoom + (clampedTarget - startZoom) * f;
            applyZoomAtPoint(z, px, py);
        });
        zoomAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (notifyIdle) scheduleIdle();
            }
        });
        zoomAnimator.start();
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            int curX = scroller.getCurrX();
            int curY = scroller.getCurrY();
            int dx = curX - lastScrollerX;
            int dy = curY - lastScrollerY;
            lastScrollerX = curX;
            lastScrollerY = curY;
            if (dx != 0 || dy != 0) {
                centerWorldX = wrapWorldX(centerWorldX + dx);
                centerWorldY = clampWorldY(centerWorldY + dy);
                if (listener != null) {
                    listener.onCenterMoved(getCenterWgs84(), true);
                }
            }
            if (scroller.isFinished()) {
                scheduleIdle();
            } else {
                postInvalidateOnAnimation();
            }
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public int getLayer() {
        return layer;
    }

    public String getLayerLabel() {
        if (layer == LAYER_GAODE_STREET) return "高德标准图";
        if (layer == LAYER_GAODE_SATELLITE) return "高德卫星图";
        return "高德清新图";
    }

    public void cycleLayer() {
        previousLayer = layer;
        layer = (layer + 1) % 3;
        layerSwitchTimeMs = System.currentTimeMillis();
        layerEpoch.incrementAndGet();
        cancelAllActiveCalls();
        postInvalidateOnAnimation();
        if (listener != null) {
            listener.onTileStateChanged(true, getLayerLabel());
        }
    }

    public void setLayer(int targetLayer) {
        int next = Math.max(0, Math.min(2, targetLayer));
        if (next == layer) return;
        previousLayer = layer;
        layer = next;
        layerSwitchTimeMs = System.currentTimeMillis();
        layerEpoch.incrementAndGet();
        cancelAllActiveCalls();
        postInvalidateOnAnimation();
    }

    public void setCenterWgs84(GeoPoint wgsPoint, int targetZoom, boolean notifyIdle) {
        if (wgsPoint == null) return;
        cancelAnimations();
        this.zoomLevel = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, targetZoom));
        double[] gcj = wgsPoint.toGcj02();
        double world = worldSizeAt(zoomLevel);
        centerWorldX = GeoPoint.lonToWorldX(gcj[1], world);
        centerWorldY = GeoPoint.latToWorldY(gcj[0], world);
        postInvalidateOnAnimation();
        if (listener != null) {
            listener.onCenterMoved(wgsPoint, false);
        }
        if (notifyIdle) {
            scheduleIdle();
        }
    }

    public GeoPoint getCenterWgs84() {
        double[] latLon = GeoPoint.worldToLatLon(centerWorldX, centerWorldY, worldSizeAt(zoomLevel));
        double clampedLat = Math.max(-85.05, Math.min(85.05, latLon[0]));
        double clampedLon = Math.max(-180.0, Math.min(180.0, latLon[1]));
        return GeoPoint.fromGcj02(clampedLat, clampedLon);
    }

    public int getZoom() {
        return (int) Math.round(zoomLevel);
    }

    public void stepZoom(int delta, boolean fromUser) {
        double currentTarget = (zoomAnimator != null && zoomAnimator.isRunning())
                ? Math.round(zoomLevel + delta)
                : (Math.round(zoomLevel) + delta);
        float cx = getWidth() > 0 ? getWidth() / 2f : 0f;
        float cy = getHeight() > 0 ? getHeight() / 2f : 0f;
        animateZoomAround(currentTarget, cx, cy, fromUser);
    }

    private double worldSizeAt(double z) {
        return baseTileSize * Math.pow(2.0, z);
    }

    private double wrapWorldX(double x) {
        double w = worldSizeAt(zoomLevel);
        return ((x % w) + w) % w;
    }

    private double clampWorldY(double y) {
        return Math.max(0.0, Math.min(worldSizeAt(zoomLevel), y));
    }

    private void scheduleIdle() {
        removeCallbacks(idleNotifier);
        postDelayed(idleNotifier, 380);
    }

    private Paint activeTilePaint(int targetLayer) {
        if (targetLayer == LAYER_GAODE_SATELLITE || targetLayer == 99) {
            return rawBitmapPaint;
        }
        return io.virtualapp.ui.UiKit.isDark() ? warmDayPaint : lightDayPaint;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(io.virtualapp.ui.UiKit.isDark() ? 0xFF1B1E2A : 0xFFFFFFFF);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        int tileZ = Math.max(3, Math.min(18, (int) Math.floor(zoomLevel + 0.22)));
        float renderTileSize = (float) (baseTileSize * Math.pow(2.0, zoomLevel - tileZ));

        int firstX = (int) Math.floor((centerWorldX - w / 2.0) / renderTileSize);
        int firstY = (int) Math.floor((centerWorldY - h / 2.0) / renderTileSize);
        int lastX = (int) Math.floor((centerWorldX + w / 2.0) / renderTileSize);
        int lastY = (int) Math.floor((centerWorldY + h / 2.0) / renderTileSize);

        int numTiles = 1 << tileZ;
        boolean animFade = previousLayer >= 0 && (System.currentTimeMillis() - layerSwitchTimeMs) < 180L;
        int fadeAlpha = 255;
        if (animFade) {
            float p = Math.min(1f, (System.currentTimeMillis() - layerSwitchTimeMs) / 170f);
            fadeAlpha = Math.round(255f * p);
        } else {
            previousLayer = -1;
        }

        Set<String> nowVisible = null;
        pendingBatch.clear();
        if (!isPinching) {
            nowVisible = new HashSet<>((lastX - firstX + 2) * (lastY - firstY + 2) * 2);
        }

        float screenCx = w * 0.5f;
        float screenCy = h * 0.5f;
        Paint mainPaint = activeTilePaint(layer);

        for (int tx = firstX; tx <= lastX; tx++) {
            for (int ty = Math.max(0, firstY); ty <= Math.min(numTiles - 1, lastY); ty++) {
                int wrappedX = Math.floorMod(tx, numTiles);
                float left = (float) (w / 2.0 + tx * renderTileSize - centerWorldX);
                float top = (float) (h / 2.0 + ty * renderTileSize - centerWorldY);
                dstTileRect.set(left, top, left + renderTileSize + 0.6f, top + renderTileSize + 0.6f);

                float dx = dstTileRect.centerX() - screenCx;
                float dy = dstTileRect.centerY() - screenCy;
                float distSq = dx * dx + dy * dy;

                String key = tileKey(layer, tileZ, wrappedX, ty);
                if (nowVisible != null) {
                    nowVisible.add(key);
                }

                Bitmap bmp = memoryCache.get(key);
                if (bmp != null) {
                    if (animFade && previousLayer >= 0) {
                        drawPreviousLayerBackdrop(canvas, previousLayer, tileZ, wrappedX, ty, dstTileRect);
                        crossfadePaint.setColorFilter(mainPaint.getColorFilter());
                        crossfadePaint.setAlpha(fadeAlpha);
                        canvas.drawBitmap(bmp, null, dstTileRect, crossfadePaint);
                    } else {
                        canvas.drawBitmap(bmp, null, dstTileRect, mainPaint);
                    }
                } else {
                    boolean drewFallback = drawCachedFallbackTile(canvas, layer, tileZ, wrappedX, ty, dstTileRect);
                    if (!drewFallback && previousLayer >= 0) {
                        drewFallback = drawPreviousLayerBackdrop(canvas, previousLayer, tileZ, wrappedX, ty, dstTileRect);
                    }
                    if (!drewFallback) {
                        drawPlaceholderGrid(canvas, dstTileRect);
                    }
                    if (!isPinching) {
                        pendingBatch.add(new PendingTile(key, layer, tileZ, wrappedX, ty, distSq));
                    }
                }

                if (layer == LAYER_GAODE_SATELLITE) {
                    String overlayKey = tileKey(99, tileZ, wrappedX, ty);
                    if (nowVisible != null) {
                        nowVisible.add(overlayKey);
                    }
                    Bitmap overlayBmp = memoryCache.get(overlayKey);
                    if (overlayBmp != null) {
                        canvas.drawBitmap(overlayBmp, null, dstTileRect, rawBitmapPaint);
                    } else if (!isPinching) {
                        pendingBatch.add(new PendingTile(overlayKey, 99, tileZ, wrappedX, ty, distSq + 5000f));
                    }
                }
            }
        }

        if (nowVisible != null) {
            visibleKeys = nowVisible;
            if (!pendingBatch.isEmpty()) {
                Collections.sort(pendingBatch, (a, b) -> Float.compare(a.distSq, b.distSq));
                int currentEpoch = layerEpoch.get();
                for (int i = 0, n = pendingBatch.size(); i < n; i++) {
                    PendingTile pt = pendingBatch.get(i);
                    enqueueTileLoad(pt.key, pt.layerType, pt.z, pt.x, pt.y, currentEpoch);
                }
            }
        }

        drawScaleBar(canvas, w, h);
        drawCenterPin(canvas, w / 2f, h / 2f);

        if (animFade) {
            postInvalidateOnAnimation();
        }
    }

    private boolean drawPreviousLayerBackdrop(Canvas canvas, int prevLayer, int z, int x, int y, RectF dst) {
        Bitmap prev = memoryCache.get(tileKey(prevLayer, z, x, y));
        if (prev != null) {
            canvas.drawBitmap(prev, null, dst, activeTilePaint(prevLayer));
            return true;
        }
        return drawCachedFallbackTile(canvas, prevLayer, z, x, y, dst);
    }

    private boolean drawCachedFallbackTile(Canvas canvas, int targetLayer, int z, int x, int y, RectF dst) {
        Paint p = activeTilePaint(targetLayer);
        for (int diff = 1; diff <= 3 && z - diff >= 3; diff++) {
            int parentZ = z - diff;
            int scale = 1 << diff;
            int parentX = x >> diff;
            int parentY = y >> diff;
            Bitmap parent = memoryCache.get(tileKey(targetLayer, parentZ, parentX, parentY));
            if (parent != null) {
                int pw = parent.getWidth();
                int ph = parent.getHeight();
                int subW = pw / scale;
                int subH = ph / scale;
                int rx = x - (parentX << diff);
                int ry = y - (parentY << diff);
                srcSubRect.set(rx * subW, ry * subH, (rx + 1) * subW, (ry + 1) * subH);
                canvas.drawBitmap(parent, srcSubRect, dst, p);
                return true;
            }
        }
        if (z + 1 <= 18) {
            boolean anyChild = false;
            float hw = dst.width() / 2f;
            float hh = dst.height() / 2f;
            for (int dx = 0; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    Bitmap child = memoryCache.get(tileKey(targetLayer, z + 1, (x << 1) + dx, (y << 1) + dy));
                    if (child != null) {
                        tempPillRect.set(
                                dst.left + dx * hw,
                                dst.top + dy * hh,
                                dst.left + (dx + 1) * hw + 0.4f,
                                dst.top + (dy + 1) * hh + 0.4f);
                        canvas.drawBitmap(child, null, tempPillRect, p);
                        anyChild = true;
                    }
                }
            }
            if (anyChild) return true;
        }
        return false;
    }

    private void drawPlaceholderGrid(Canvas canvas, RectF area) {
        vectorPaint.setStyle(Paint.Style.STROKE);
        vectorPaint.setStrokeWidth(1f);
        vectorPaint.setColor(io.virtualapp.ui.UiKit.isDark() ? 0x18FFFFFF : 0x14000000);
        canvas.drawRect(area, vectorPaint);
        vectorPaint.setStyle(Paint.Style.FILL);
    }

    private void drawCenterPin(Canvas canvas, float cx, float cy) {
        float lift = isDragging ? 9f * density : 0f;

        vectorPaint.setStyle(Paint.Style.FILL);
        vectorPaint.setColor(0x28E07A5F);
        canvas.drawCircle(cx, cy, (isDragging ? 22f : 17f) * density, vectorPaint);

        vectorPaint.setColor(0x30000000);
        tempPillRect.set(
                cx - (isDragging ? 7f : 5f) * density,
                cy - 2.2f * density,
                cx + (isDragging ? 7f : 5f) * density,
                cy + 2.5f * density);
        canvas.drawOval(tempPillRect, vectorPaint);

        vectorPaint.setColor(0xFFFAF6F0);
        canvas.drawCircle(cx, cy, 4.2f * density, vectorPaint);
        vectorPaint.setColor(0xFFDF6556);
        canvas.drawCircle(cx, cy, 2.6f * density, vectorPaint);

        float tipY = cy - lift;
        float headCenterY = tipY - 22f * density;
        float headRadius = 12.5f * density;

        pinTailPath.reset();
        pinTailPath.moveTo(cx, tipY);
        pinTailPath.lineTo(cx - 7.5f * density, headCenterY + 6f * density);
        pinTailPath.lineTo(cx + 7.5f * density, headCenterY + 6f * density);
        pinTailPath.close();

        vectorPaint.setColor(0xFFC24E44);
        canvas.drawPath(pinTailPath, vectorPaint);

        vectorPaint.setColor(0xFFFAF6F0);
        canvas.drawCircle(cx, headCenterY, headRadius + 1.8f * density, vectorPaint);

        vectorPaint.setColor(0xFFDF6556);
        canvas.drawCircle(cx, headCenterY, headRadius, vectorPaint);

        vectorPaint.setColor(0xFFFAF6F0);
        canvas.drawCircle(cx, headCenterY, 4.8f * density, vectorPaint);
    }

    private void drawScaleBar(Canvas canvas, int w, int h) {
        GeoPoint center = getCenterWgs84();
        double metersPerPixel = 156543.03392 * Math.cos(Math.toRadians(center.latitude))
                / Math.pow(2.0, zoomLevel) * (256.0 / baseTileSize);
        int[] steps = new int[]{10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000, 50000, 100000};
        int chosenMeters = 100;
        float barPx = 60f * density;
        for (int s : steps) {
            double px = s / metersPerPixel;
            if (px >= 42 * density && px <= 105 * density) {
                chosenMeters = s;
                barPx = (float) px;
                break;
            }
        }
        String text = chosenMeters >= 1000 ? (chosenMeters / 1000) + " 公里" : chosenMeters + " 米";

        boolean dark = io.virtualapp.ui.UiKit.isDark();
        float left = 14f * density;
        float bottom = h - 28f * density;
        tempPillRect.set(left - 6 * density, bottom - 20 * density, left + barPx + 12 * density, bottom + 4 * density);
        vectorPaint.setStyle(Paint.Style.FILL);
        vectorPaint.setColor(dark ? 0xE61D212E : 0xF2FFFFFF);
        canvas.drawRoundRect(tempPillRect, 7 * density, 7 * density, vectorPaint);
        vectorPaint.setStyle(Paint.Style.STROKE);
        vectorPaint.setStrokeWidth(1f);
        vectorPaint.setColor(dark ? 0xFF30354A : 0xFFE5E8F0);
        canvas.drawRoundRect(tempPillRect, 7 * density, 7 * density, vectorPaint);

        labelPaint.setColor(dark ? 0xFFEAE4DC : 0xFF181A20);
        canvas.drawText(text, left + 2 * density, bottom - 7 * density, labelPaint);

        vectorPaint.setStyle(Paint.Style.STROKE);
        vectorPaint.setColor(dark ? 0xFFF4A386 : 0xFFDF6E5B);
        vectorPaint.setStrokeWidth(2f * density);
        canvas.drawLine(left, bottom - 2 * density, left + barPx, bottom - 2 * density, vectorPaint);
        canvas.drawLine(left, bottom - 5 * density, left, bottom - 1 * density, vectorPaint);
        canvas.drawLine(left + barPx, bottom - 5 * density, left + barPx, bottom - 1 * density, vectorPaint);
        vectorPaint.setStyle(Paint.Style.FILL);
    }

    private static String tileKey(int layerType, int z, int x, int y) {
        return layerType + "_" + z + "_" + x + "_" + y;
    }

    private void scheduleCoalescedInvalidate() {
        if (!detached && redrawScheduled.compareAndSet(false, true)) {
            postOnAnimation(() -> {
                redrawScheduled.set(false);
                if (!detached) {
                    invalidate();
                }
            });
        }
    }

    private void enqueueTileLoad(final String key, final int layerType, final int z,
                                 final int x, final int y, final int reqEpoch) {
        if (detached || !inFlight.add(key)) return;
        Long failedAt = recentFailures.get(key);
        if (failedAt != null && System.currentTimeMillis() - failedAt < 2_500L) {
            inFlight.remove(key);
            return;
        }

        final File cachedFile = new File(diskCacheDir, key + ".tile");
        if (cachedFile.isFile()) {
            diskWorkers.execute(() -> {
                try {
                    if (detached || reqEpoch != layerEpoch.get()) return;
                    Bitmap fromDisk = decodeTileFile(cachedFile, layerType == 99);
                    if (fromDisk != null) {
                        memoryCache.put(key, fromDisk);
                        scheduleCoalescedInvalidate();
                    }
                } finally {
                    inFlight.remove(key);
                }
            });
            return;
        }

        startAsyncTileDownload(key, cachedFile, layerType, z, x, y, reqEpoch, false);
    }

    private String buildTileUrl(int layerType, int z, int x, int y, boolean useHttpsFallback) {
        // Use 2 persistent keep-alive shards (01 & 02) for maximum connection reuse;
        // HTTP primary avoids 800ms-2000ms VPN/DoT cold TLS handshakes on static public map tiles (~30ms RTT),
        // with automatic HTTPS fallback if port 80 is ever filtered.
        int shard = ((x + y) & 1) + 1;
        String scheme = useHttpsFallback ? "https" : "http";
        if (layerType == LAYER_GAODE_STREET) {
            return String.format(Locale.US,
                    "%s://webrd0%d.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=%d&y=%d&z=%d",
                    scheme, shard, x, y, z);
        } else if (layerType == LAYER_GAODE_SATELLITE) {
            String host = useHttpsFallback ? "wprd0" : "webst0";
            return String.format(Locale.US,
                    "%s://%s%d.is.autonavi.com/appmaptile?style=6&x=%d&y=%d&z=%d",
                    scheme, host, shard, x, y, z);
        } else if (layerType == 99) {
            String host = useHttpsFallback ? "wprd0" : "webst0";
            return String.format(Locale.US,
                    "%s://%s%d.is.autonavi.com/appmaptile?lang=zh_cn&style=8&x=%d&y=%d&z=%d",
                    scheme, host, shard, x, y, z);
        } else {
            return String.format(Locale.US,
                    "%s://wprd0%d.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scl=1&style=7&x=%d&y=%d&z=%d",
                    scheme, shard, x, y, z);
        }
    }

    private void startAsyncTileDownload(final String key, final File cachedFile, final int layerType,
                                        final int z, final int x, final int y,
                                        final int reqEpoch, final boolean isBackupAttempt) {
        if (detached || reqEpoch != layerEpoch.get() || !visibleKeys.contains(key)) {
            activeCalls.remove(key);
            inFlight.remove(key);
            return;
        }

        Request req = new Request.Builder()
                .url(buildTileUrl(layerType, z, x, y, isBackupAttempt))
                .header("User-Agent", TILE_UA)
                .header("Referer", "https://ditu.amap.com/")
                .build();

        Call call = TILE_HTTP.newCall(req);
        activeCalls.put(key, call);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                activeCalls.remove(key);
                if (call.isCanceled() || detached || reqEpoch != layerEpoch.get()) {
                    inFlight.remove(key);
                    return;
                }
                if (!isBackupAttempt) {
                    startAsyncTileDownload(key, cachedFile, layerType, z, x, y, reqEpoch, true);
                } else {
                    recentFailures.put(key, System.currentTimeMillis());
                    inFlight.remove(key);
                }
            }

            @Override
            public void onResponse(Call call, Response resp) {
                activeCalls.remove(key);
                byte[] raw = null;
                try (Response r = resp) {
                    if (r.isSuccessful() && r.body() != null) {
                        ResponseBody body = r.body();
                        byte[] bytes = body.bytes();
                        if (bytes.length > 0 && bytes.length <= 1536 * 1024) {
                            raw = bytes;
                        }
                    }
                } catch (Throwable ignored) {
                }

                if (raw == null) {
                    if (!call.isCanceled() && !detached && reqEpoch == layerEpoch.get() && !isBackupAttempt) {
                        startAsyncTileDownload(key, cachedFile, layerType, z, x, y, reqEpoch, true);
                    } else {
                        if (!call.isCanceled()) {
                            recentFailures.put(key, System.currentTimeMillis());
                        }
                        inFlight.remove(key);
                    }
                    return;
                }

                final byte[] tileBytes = raw;
                decodeWorkers.execute(() -> {
                    try {
                        if (detached) return;
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inPreferredConfig = (layerType == 99) ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
                        Bitmap decoded = BitmapFactory.decodeByteArray(tileBytes, 0, tileBytes.length, opts);
                        if (decoded != null) {
                            memoryCache.put(key, decoded);
                            recentFailures.remove(key);
                            if (reqEpoch == layerEpoch.get()) {
                                scheduleCoalescedInvalidate();
                            }
                            File tmp = new File(diskCacheDir, cachedFile.getName() + "." + System.nanoTime() + ".tmp");
                            try (OutputStream fos = new FileOutputStream(tmp)) {
                                fos.write(tileBytes);
                            } catch (Throwable ignored) {
                            }
                            if (!tmp.renameTo(cachedFile)) {
                                //noinspection ResultOfMethodCallIgnored
                                tmp.delete();
                            }
                        }
                    } finally {
                        inFlight.remove(key);
                    }
                });
            }
        });
    }

    private static Bitmap decodeTileFile(File file, boolean needsAlpha) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = needsAlpha ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        scaleDetector.onTouchEvent(event);
        if (!isPinching) {
            gestureDetector.onTouchEvent(event);
        }

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            scroller.forceFinished(true);
            lastTouchX = event.getX();
            lastTouchY = event.getY();
            removeCallbacks(idleNotifier);
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1 && !isPinching) {
            float dx = event.getX() - lastTouchX;
            float dy = event.getY() - lastTouchY;
            if (!isDragging && Math.hypot(dx, dy) > 2f * density) {
                isDragging = true;
            }
            if (isDragging) {
                centerWorldX = wrapWorldX(centerWorldX - dx);
                centerWorldY = clampWorldY(centerWorldY - dy);
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                if (listener != null) {
                    listener.onCenterMoved(getCenterWgs84(), true);
                }
                postInvalidateOnAnimation();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            int remaining = event.getActionIndex() == 0 ? 1 : 0;
            if (remaining < event.getPointerCount()) {
                lastTouchX = event.getX(remaining);
                lastTouchY = event.getY(remaining);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean wasDragging = isDragging;
            isDragging = false;
            isPinching = false;
            postInvalidateOnAnimation();
            if (wasDragging && scroller.isFinished()) {
                performClick();
                scheduleIdle();
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        detached = true;
        cancelAnimations();
        cancelAllActiveCalls();
        removeCallbacks(idleNotifier);
        diskWorkers.shutdownNow();
        decodeWorkers.shutdownNow();
        super.onDetachedFromWindow();
    }
}
