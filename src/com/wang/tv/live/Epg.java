package com.wang.tv.live;

import android.content.Context;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

/**
 * 电视节目单（EPG）：只保留每个频道的「正在播」和「next」，其余边解析边丢弃。
 * 数据源是 XMLTV；6MB 的 XML 在 4.3 的机器上必须流式解析，不能整棵树建起来。
 */
public class Epg {

    /** 每个频道只留两条，够首页显示 */
    public static class Item {
        public String title;      // 正在播
        public long start;
        public long stop;
        public String nextTitle;
        public long nextStart;

        public boolean isFresh(long now) {
            return title != null && stop > now;
        }
    }

    private static final String[] URLS = {
            // 主源覆盖最全（含 CCTV1）；TLS 握手失败时再退到 http 备用源
            "https://epg.zsdc.eu.org/t.xml.gz",
            "http://epg.112114.xyz/pp.xml.gz",
    };
    private static final long CACHE_TTL = 6 * 3600 * 1000L;

    private static HashMap<String, Item> map = new HashMap<String, Item>();
    private static long fetchedAt;
    private static boolean busy;

    /** 首页拿这条数据 */
    public static Item get(Channel c) {
        if (c == null || map.isEmpty()) {
            return null;
        }
        Item it = null;
        if (c.tvgId != null) {
            it = map.get(norm(c.tvgId));
            if (it == null) {
                it = map.get(alias(c.tvgId));
            }
        }
        if (it == null) {
            it = map.get(norm(c.name));
        }
        if (it == null) {
            it = map.get(alias(c.name));
        }
        if (it == null || !it.isFresh(System.currentTimeMillis())) {
            return null;
        }
        return it;
    }

    public static void load(final Context ctx, final Runnable onReady) {
        readCache(ctx);
        final long now = System.currentTimeMillis();
        if (map.isEmpty() || now - fetchedAt > CACHE_TTL) {
            refresh(ctx, onReady);
        } else if (onReady != null) {
            onReady.run();
        }
    }

    public static synchronized void refresh(final Context ctx, final Runnable onReady) {
        if (busy) {
            return;
        }
        busy = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    InputStream in = open();
                    if (in != null) {
                        parse(in);
                        writeCache(ctx);
                    }
                } catch (Throwable ignored) {
                } finally {
                    synchronized (Epg.class) {
                        busy = false;
                    }
                    if (onReady != null) {
                        new android.os.Handler(ctx.getMainLooper()).post(onReady);
                    }
                }
            }
        }, "epg-fetch");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    // ---------- 下载 ----------

    private static InputStream open() {
        for (int i = 0; i < URLS.length; i++) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(URLS[i]).openConnection();
                c.setConnectTimeout(12000);
                c.setReadTimeout(25000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 4.3) JianYue");
                c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() != 200) {
                    c.disconnect();
                    continue;
                }
                BufferedInputStream raw = new BufferedInputStream(c.getInputStream(), 16384);
                raw.mark(2);
                int b0 = raw.read();
                int b1 = raw.read();
                raw.reset();
                if (b0 == 0x1f && b1 == 0x8b) {
                    return new GZIPInputStream(raw, 16384);
                }
                return raw;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ---------- 解析 ----------

    private static void parse(InputStream in) throws Exception {
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        f.setNamespaceAware(false);
        XmlPullParser p = f.newPullParser();
        p.setInput(in, null);

        HashMap<String, Item> out = new HashMap<String, Item>();
        HashMap<String, String> names = new HashMap<String, String>();
        long now = System.currentTimeMillis();

        String curCh = null;
        String inCh = null;
        long start = 0, stop = 0;
        int event = p.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String tag = p.getName();
                if (tag.equals("channel")) {
                    curCh = norm(p.getAttributeValue(null, "id"));
                } else if (tag.equals("display-name") && curCh != null) {
                    String dn = p.nextText();
                    if (dn != null) {
                        names.put(curCh, dn.trim());
                    }
                } else if (tag.equals("programme")) {
                    inCh = norm(p.getAttributeValue(null, "channel"));
                    start = parseTime(p.getAttributeValue(null, "start"));
                    stop = parseTime(p.getAttributeValue(null, "stop"));
                } else if (tag.equals("title") && inCh != null) {
                    String title = null;
                    try {
                        title = p.nextText();
                    } catch (Throwable ignored) {
                    }
                    if (title != null && inCh.length() > 0 && stop > now - 3600000L
                            && start < now + 18 * 3600000L) {
                        merge(out, inCh, title.trim(), start, stop, now);
                    }
                    inCh = null;
                }
            }
            try {
                event = p.next();
            } catch (Throwable t) {
                break;
            }
        }
        // 同一份数据注册别名键：CCTV5PLUS -> CCTV5+、去 4K 后缀等
        Iterator<String> ai = new ArrayList<String>(out.keySet()).iterator();
        while (ai.hasNext()) {
            String id = ai.next();
            Item item = out.get(id);
            String a = alias(id);
            if (!out.containsKey(a)) {
                out.put(a, item);
            }
        }

        // 频道名也注册一份，m3u 里 tvg-id 缺失时可退化匹配
        Iterator<String> it = names.keySet().iterator();
        while (it.hasNext()) {
            String id = it.next();
            Item item = out.get(id);
            if (item != null) {
                String dn = names.get(id);
                if (dn != null && !out.containsKey(norm(dn))) {
                    out.put(norm(dn), item);
                }
                if (dn != null && !out.containsKey(alias(dn))) {
                    out.put(alias(dn), item);
                }
            }
        }
        synchronized (Epg.class) {
            map = out;
            fetchedAt = now;
        }
    }

    private static void merge(HashMap<String, Item> out, String id, String title, long start,
                              long stop, long now) {
        Item it = out.get(id);
        if (it == null) {
            it = new Item();
            out.put(id, it);
        }
        if (start <= now && stop > now) {
            if (it.title == null || stop - start < (it.stop - it.start) + 1) {
                it.title = title;
                it.start = start;
                it.stop = stop;
            }
        } else if (start > now) {
            if (it.nextTitle == null || start < it.nextStart) {
                it.nextTitle = title;
                it.nextStart = start;
            }
        }
    }

    private static long parseTime(String s) {
        if (s == null || s.length() < 14) {
            return 0;
        }
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int mo = Integer.parseInt(s.substring(4, 6));
            int d = Integer.parseInt(s.substring(6, 8));
            int h = Integer.parseInt(s.substring(8, 10));
            int mi = Integer.parseInt(s.substring(10, 12));
            int se = Integer.parseInt(s.substring(12, 14));
            String tz = "GMT+08:00";
            int plus = s.indexOf('+', 14);
            int minus = s.indexOf('-', 14);
            int at = plus > 0 ? plus : minus;
            if (at > 0 && s.length() >= at + 5) {
                String off = s.substring(at, at + 5);
                tz = "GMT" + off.substring(0, 3) + ":" + off.substring(3, 5);
            }
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone(tz));
            c.clear();
            c.set(y, mo - 1, d, h, mi, se);
            return c.getTimeInMillis();
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------- 缓存 ----------

    private static File cacheFile(Context ctx) {
        return new File(ctx.getFilesDir(), "epg.cache");
    }

    private static void writeCache(Context ctx) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(cacheFile(ctx));
            OutputStreamWriter w = new OutputStreamWriter(fos, "UTF-8");
            w.write("v1\t" + fetchedAt + "\n");
            Iterator<String> it = map.keySet().iterator();
            while (it.hasNext()) {
                String id = it.next();
                Item i = map.get(id);
                if (i.title == null && i.nextTitle == null) {
                    continue;
                }
                w.write(id + "\t" + i.start + "\t" + i.stop + "\t" + esc(i.title) + "\t"
                        + i.nextStart + "\t" + esc(i.nextTitle) + "\n");
            }
            w.flush();
            w.close();
        } catch (Throwable ignored) {
        } finally {
            try {
                if (fos != null) {
                    fos.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean readCache(Context ctx) {
        BufferedReader br = null;
        try {
            File f = cacheFile(ctx);
            if (!f.exists() || f.length() == 0) {
                return false;
            }
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line = br.readLine();
            if (line == null || !line.startsWith("v1\t")) {
                return false;
            }
            fetchedAt = Long.parseLong(line.substring(3).trim());
            HashMap<String, Item> m = new HashMap<String, Item>();
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 6) {
                    continue;
                }
                Item i = new Item();
                i.start = Long.parseLong(p[1]);
                i.stop = Long.parseLong(p[2]);
                i.title = unesc(p[3]);
                i.nextStart = Long.parseLong(p[4]);
                i.nextTitle = unesc(p[5]);
                m.put(p[0], i);
            }
            synchronized (Epg.class) {
                map = m;
            }
            return !m.isEmpty();
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (br != null) {
                    br.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("\t", " ").replace("\n", " ");
    }

    private static String unesc(String s) {
        return s == null || s.length() == 0 ? null : s;
    }

    /** 台名归一：去空格/连字符、PLUS 转 +、去 4K 后缀 */
    private static String alias(String s) {
        String n = norm(s);
        n = n.replace("PLUS", "+");
        if (n.endsWith("4K") && n.length() > 2) {
            n = n.substring(0, n.length() - 2);
        }
        return n;
    }

    private static String norm(String s) {
        if (s == null) {
            return "";
        }
        return s.replace(" ", "").replace("-", "").toUpperCase();
    }

}
