package com.wang.tv.live;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;

import java.io.InputStream;

/**
 * 换台加载动画：汉的照片逐帧小跑，圆形、外圈一细蓝环，整体轻微呼吸。
 * 帧图存在 assets/run/rn01.png..rn16.png，圆形透明通道已经烘进 PNG，
 * 运行期只做 decodeStream + drawBitmap，不碰任何花哨的 API，4.3 上最稳。
 */
public class LiveLoaderView extends View {

    private static final String TAG = "LiveLoader";
    /** 帧总数，对应 assets/run/rn01.png ~ rn16.png */
    private static final int FRAME_COUNT = 16;
    /** 每帧停留时长（毫秒），16 帧一轮约 0.72 秒 */
    private static final int FRAME_MS = 45;
    /** 呼吸周期（毫秒）与幅度 */
    private static final float BREATH_PERIOD = 1800f;
    private static final float BREATH_AMP = 0.018f;

    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dstRect = new RectF();

    private volatile Bitmap[] frames;
    private volatile boolean decoding;
    private int idx;
    private boolean running;
    private long startedAt;

    private final Handler handler = new Handler();
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!running) {
                return;
            }
            Bitmap[] f = frames;
            if (f != null && f.length > 0) {
                idx = (idx + 1) % f.length;
            }
            invalidate();
            handler.postDelayed(this, FRAME_MS);
        }
    };

    public LiveLoaderView(Context c) {
        this(c, null);
    }

    public LiveLoaderView(Context c, AttributeSet attrs) {
        this(c, attrs, 0);
    }

    public LiveLoaderView(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        float k = c.getResources().getDisplayMetrics().density;
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(1.5f, 2.5f * k));
        ringPaint.setColor(0xB34CA8FF);
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(Math.max(3f, 7f * k));
        haloPaint.setColor(0x1F4CA8FF);
        placeholderPaint.setStyle(Paint.Style.FILL);
        placeholderPaint.setColor(0x14FFFFFF);
        setVisibility(GONE);
    }

    private void loadFramesAsync() {
        if (decoding || frames != null) {
            return;
        }
        decoding = true;
        final Context ctx = getContext();
        new Thread(new Runnable() {
            public void run() {
                long t0 = SystemClock.uptimeMillis();
                Bitmap[] list = new Bitmap[FRAME_COUNT];
                int count = 0;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                AssetManager am = ctx.getAssets();
                for (int i = 0; i < FRAME_COUNT; i++) {
                    InputStream is = null;
                    try {
                        String name = String.format("run/rn%02d.png", i + 1);
                        is = am.open(name);
                        Bitmap bm = BitmapFactory.decodeStream(is, null, o);
                        if (bm != null) {
                            list[count++] = bm;
                        } else {
                            Log.w(TAG, "decode null: " + name);
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "decode fail i=" + i, t);
                    } finally {
                        if (is != null) {
                            try {
                                is.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
                final Bitmap[] out = count == FRAME_COUNT ? list : java.util.Arrays.copyOf(list, count);
                final long cost = SystemClock.uptimeMillis() - t0;
                handler.post(new Runnable() {
                    public void run() {
                        frames = out.length == 0 ? null : out;
                        decoding = false;
                        Log.i(TAG, "frames loaded=" + out.length + "/" + FRAME_COUNT + " cost=" + cost + "ms");
                        if (out.length > 0) {
                            Bitmap b = out[0];
                            Log.i(TAG, "frame0 " + b.getWidth() + "x" + b.getHeight()
                                    + " hasAlpha=" + b.hasAlpha());
                        }
                        invalidate();
                    }
                });
            }
        }, "loader-decode").start();
    }

    public void start() {
        setVisibility(VISIBLE);
        if (running) {
            return;
        }
        running = true;
        idx = 0;
        startedAt = SystemClock.uptimeMillis();
        loadFramesAsync();
        handler.removeCallbacks(tick);
        handler.post(tick);
        invalidate();
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(tick);
        setVisibility(GONE);
    }

    public void destroy() {
        stop();
        Bitmap[] f = frames;
        frames = null;
        if (f != null) {
            for (Bitmap bm : f) {
                if (bm != null && !bm.isRecycled()) {
                    bm.recycle();
                }
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        destroy();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float k = getResources().getDisplayMetrics().density;
        float cx = w / 2f;
        float cy = h / 2f;
        float base = Math.min(w, h) / 2f - 6f * k;
        float pulse = 1f + BREATH_AMP * (float) Math.sin(
                (SystemClock.uptimeMillis() - startedAt) * 6.2832f / BREATH_PERIOD);
        float r = base * pulse;

        canvas.drawCircle(cx, cy, r + 4f * k, haloPaint);

        Bitmap[] f = frames;
        if (f != null && f.length > 0) {
            Bitmap bm = f[idx % f.length];
            if (bm != null && !bm.isRecycled()) {
                dstRect.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawBitmap(bm, null, dstRect, framePaint);
            }
        } else {
            canvas.drawCircle(cx, cy, r, placeholderPaint);
        }

        canvas.drawCircle(cx, cy, r, ringPaint);
    }
}
