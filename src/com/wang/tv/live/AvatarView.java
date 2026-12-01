package com.wang.tv.live;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** 圆形头像：有图就用图，没图先画个字母占位（等照片到位直接放 assets 即可） */
public class AvatarView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap bmp;
    private String letter = "W";

    public AvatarView(Context c, AttributeSet a) {
        super(c, a);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2f);
        ring.setColor(Color.parseColor("#33506E"));
        paint.setColor(Color.parseColor("#1D2634"));
    }

    public void setLetter(String s) {
        letter = s;
        invalidate();
    }

    public void setBitmap(Bitmap b) {
        bmp = b;
        if (b != null) {
            paint.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }
        invalidate();
    }

    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        float r = Math.min(w, h) / 2f;
        float cx = w / 2f, cy = h / 2f;
        if (bmp != null) {
            float scale = Math.min((float) w / bmp.getWidth(), (float) h / bmp.getHeight());
            cv.save();
            cv.translate(cx, cy);
            cv.scale(scale, scale);
            cv.translate(-bmp.getWidth() / 2f, -bmp.getHeight() / 2f);
            cv.drawCircle(bmp.getWidth() / 2f, bmp.getHeight() / 2f,
                    Math.min(bmp.getWidth(), bmp.getHeight()) / 2f, paint);
            cv.restore();
        } else {
            cv.drawCircle(cx, cy, r, paint);
            Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
            t.setColor(Color.parseColor("#8FA6BF"));
            t.setTextSize(r * 0.72f);
            t.setTextAlign(Paint.Align.CENTER);
            float off = (t.descent() + t.ascent()) / 2f;
            cv.drawText(letter, cx, cy - off, t);
        }
        cv.drawCircle(cx, cy, r - 1, ring);
    }
}
