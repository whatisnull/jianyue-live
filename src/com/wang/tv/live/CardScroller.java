package com.wang.tv.live;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;
import android.widget.HorizontalScrollView;

/**
 * 卡片行的横向滚动容器。
 *
 * 默认的 HorizontalScrollView 会在子视图拿到焦点时自己把卡片"拽"进视野 —— 一拽就是瞬移，
 * 而且总把卡片顶到屏幕边缘，看起来一顿一顿、贴边。这里把这两条自动滚动都关掉，
 * 滚动节奏交给 PlayerActivity.scrollToX() 的缓动统一控制。
 */
public class CardScroller extends HorizontalScrollView {

    public CardScroller(Context c) {
        super(c);
    }

    public CardScroller(Context c, AttributeSet a) {
        super(c, a);
    }

    public CardScroller(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        int keep = getScrollX();
        super.requestChildFocus(child, focused);
        // 默认实现会把刚拿到焦点的卡片瞬间拖进视野；立刻复位，交给外层缓动，画面就不会一顿一顿
        if (getScrollX() != keep) {
            scrollTo(keep, 0);
        }
    }

    @Override
    public boolean requestChildRectangleOnScreen(View child, Rect rect, boolean immediate) {
        return false;   // 不要自动露出，交给外层缓动
    }
}
