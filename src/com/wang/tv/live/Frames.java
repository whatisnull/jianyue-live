package com.wang.tv.live;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** 内置频道封面（从直播画面抽的真实截图）：assets/frame/index.txt 映射「频道名 -> 文件名」 */
public class Frames {

    private static HashMap<String, String> map;
    private static final int MAX_CACHE = 12;
    private static LinkedHashMap<String, Bitmap> cache;

    private static synchronized void init(Context ctx) {
        if (map != null) {
            return;
        }
        map = new HashMap<String, String>();
        cache = new LinkedHashMap<String, Bitmap>(MAX_CACHE + 2, 0.75f, true) {
            protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                return size() > MAX_CACHE;
            }
        };
        try {
            InputStream is = ctx.getAssets().open("frame/index.txt");
            BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length >= 2 && p[0].length() > 0) {
                    map.put(p[0], p[1]);
                }
            }
            br.close();
        } catch (Throwable ignored) {
        }
    }

    public static Bitmap get(Context ctx, String name) {
        init(ctx);
        if (map == null) {
            return null;
        }
        Bitmap hit = cache.get(name);
        if (hit != null) {
            return hit;
        }
        if (!map.containsKey(name)) {
            cache.put(name, null);
            return null;
        }
        Bitmap bm = null;
        // 优先用自更新封面（真机抓的新帧），没有再退回包里那张
        try {
            bm = CoverCache.get(ctx, name);
        } catch (Throwable ignored) {
        }
        if (bm != null) {
            cache.put(name, bm);
            return bm;
        }
        try {
            InputStream is = ctx.getAssets().open("frame/" + map.get(name));
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            bm = BitmapFactory.decodeStream(is, null, o);
            is.close();
        } catch (Throwable ignored) {
        }
        cache.put(name, bm);
        return bm;
    }
}
