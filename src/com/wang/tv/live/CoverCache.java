package com.wang.tv.live;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 自更新封面缓存：焦点卡片预览成功时抓一帧写成 jpg，下次首页优先用它。
 * 每个频道只保留 1 张（同名覆盖），并设总量上限，超了删最旧的，绝不让垃圾堆积。
 */
public class CoverCache {

    private static final int MAX_FILES = 90;          // 频道级上限：一台一张
    private static final long MAX_BYTES = 6L * 1024 * 1024; // 总占用上限 6MB
    private static final int W = 480;
    private static File dir;

    private static synchronized File dir(Context c) {
        if (dir != null) {
            return dir;
        }
        File base = null;
        try {
            base = c.getExternalFilesDir(null);
        } catch (Throwable ignored) {
        }
        if (base == null) {
            base = c.getFilesDir();
        }
        dir = new File(base, "cover");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        // 顺手清理上次写坏的临时文件
        try {
            File[] tmp = dir.listFiles();
            if (tmp != null) {
                for (File f : tmp) {
                    if (f.getName().endsWith(".tmp")) {
                        f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return dir;
    }

    private static String key(String name) {
        return Integer.toHexString(name.hashCode()) + "_" + Math.abs(name.length());
    }

    public static synchronized Bitmap get(Context c, String name) {
        try {
            File f = new File(dir(c), key(name) + ".jpg");
            if (!f.exists() || f.length() <= 0) {
                return null;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 异步写：先写 .tmp 再改名，避免读到半个文件 */
    public static void put(final Context c, final String name, final Bitmap bm) {
        if (bm == null) {
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    int w = Math.min(W, bm.getWidth());
                    int h = (int) (bm.getHeight() * (w * 1.0f / bm.getWidth()));
                    Bitmap scaled = Bitmap.createScaledBitmap(bm, w, h, true);
                    File d = dir(c);
                    File tmp = new File(d, key(name) + ".tmp");
                    File dst = new File(d, key(name) + ".jpg");
                    FileOutputStream fos = new FileOutputStream(tmp);
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos);
                    fos.flush();
                    fos.close();
                    if (dst.exists()) {
                        dst.delete();
                    }
                    if (!tmp.renameTo(dst)) {
                        tmp.delete();
                    }
                    if (scaled != bm) {
                        scaled.recycle();
                    }
                    enforce(d);
                } catch (Throwable ignored) {
                }
            }
        }, "cover-write").start();
    }

    /** 超限就按最旧优先删，保持占用稳定 */
    private static void enforce(File d) {
        try {
            File[] fs = d.listFiles();
            if (fs == null) {
                return;
            }
            long total = 0;
            for (File f : fs) {
                total += f.length();
            }
            if (fs.length <= MAX_FILES && total <= MAX_BYTES) {
                return;
            }
            Arrays.sort(fs, new Comparator<File>() {
                public int compare(File a, File b) {
                    return Long.valueOf(a.lastModified()).compareTo(b.lastModified());
                }
            });
            for (File f : fs) {
                if (fs.length <= MAX_FILES && total <= MAX_BYTES) {
                    break;
                }
                long len = f.length();
                if (f.delete()) {
                    total -= len;
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
