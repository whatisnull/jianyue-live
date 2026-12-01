package com.wang.tv.live;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * 首页焦点蓝框：叠在 GridView 上层的一层自绘描边。
 * 焦点换台时把蓝框从旧卡片平滑滑到新卡片，而不是瞬间跳过去。
 * 只重绘脏区，4.3 老机上也跑得动。
 */
public class FocusRingView extends View {

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cur = new RectF();
    private final RectF from = new RectF();
    private final RectF to = new RectF();
    private final RectF tmp = new RectF();
    private final float radius;
    private final float strokeW;
    private ValueAnimator anim;
    private boolean placed;

    public FocusRingView(Context c) {
        this(c, null);
    }

    public FocusRingView(Context c, AttributeSet attrs) {
        this(c, attrs, 0);
    }

    public FocusRingView(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        float d = c.getResources().getDisplayMetrics().density;
        strokeW = Math.max(2f, 2f * d);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(strokeW);
        stroke.setColor(0xFF3DA5FF);
        radius = 12f * d;
        setFocusable(false);
        setClickable(false);
        setVisibility(INVISIBLE);
    }

    /** target 为 null 隐藏；animate=false 直接贴位（滚动中、首次定位、切分类）。 */
    public void moveTo(RectF target, boolean animate) {
        cancelAnim();
        if (target == null || target.width() <= 0 || target.height() <= 0) {
            placed = false;
            if (getVisibility() != INVISIBLE) {
                setVisibility(INVISIBLE);
            }
            return;
        }
        boolean first = !placed;
        tmp.set(cur);
        if (first || !animate) {
            cur.set(target);
            from.set(target);
            placed = true;
            setVisibility(VISIBLE);
            if (first) {
                invalidate();
            } else {
                invalidateUnion(tmp, target);
            }
            return;
        }
        from.set(cur);
        to.set(target);
        invalidateUnion(from, to);
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(240);
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) {
                float t = ((Float) a.getAnimatedValue()).floatValue();
                cur.set(
                        from.left + (to.left - from.left) * t,
                        from.top + (to.top - from.top) * t,
                        from.right + (to.right - from.right) * t,
                        from.bottom + (to.bottom - from.bottom) * t);
                invalidateUnion(from, to);
            }
        });
        anim.start();
    }

    private void cancelAnim() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    private void invalidateUnion(RectF a, RectF b) {
        RectF u = new RectF(a);
        u.union(b);
        int pad = (int) (strokeW + 4);
        invalidate((int) u.left - pad, (int) u.top - pad, (int) u.right + pad, (int) u.bottom + pad);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (placed && !cur.isEmpty()) {
            canvas.drawRoundRect(cur, radius, radius, stroke);
        }
    }
}
