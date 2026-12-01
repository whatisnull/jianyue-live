package com.wang.tv.live;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;

/** 内置台标：assets/logo/index.txt 里是「频道名 -> 文件名」的映射 */
public class Logos {

    private static HashMap<String, String> map;
    private static HashMap<String, Boolean> darkMap;
    private static final HashMap<String, Bitmap> cache = new HashMap<String, Bitmap>();

    private static synchronized void init(Context ctx) {
        if (map != null) {
            return;
        }
        map = new HashMap<String, String>();
        darkMap = new HashMap<String, Boolean>();
        try {
            InputStream is = ctx.getAssets().open("logo/index.txt");
            BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length >= 2 && p[0].length() > 0) {
                    map.put(p[0], p[1]);
                    if (p.length >= 3) {
                        darkMap.put(p[0], "1".equals(p[2]));
                    }
                }
            }
            br.close();
        } catch (Throwable ignored) {
        }
    }

    public static boolean isDark(Context ctx, String name) {
        init(ctx);
        Boolean b = darkMap == null ? null : darkMap.get(name);
        return b != null && b.booleanValue();
    }

    public static Bitmap get(Context ctx, String name) {
        init(ctx);
        if (map == null) {
            return null;
        }
        if (cache.containsKey(name)) {
            return cache.get(name);
        }
        String file = map.get(name);
        Bitmap bm = null;
        if (file != null) {
            try {
                InputStream is = ctx.getAssets().open("logo/" + file);
                bm = BitmapFactory.decodeStream(is);
                is.close();
            } catch (Throwable ignored) {
            }
        }
        cache.put(name, bm);
        return bm;
    }
}
