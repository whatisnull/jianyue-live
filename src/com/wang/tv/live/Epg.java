package com.wang.tv.live;

import android.content.Context;
import android.util.Log;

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
 * 电视节目单（EPG）：只保留每个频道的「正在播」和「下一档」，其余边解析边丢弃。
 * 数据源是 XMLTV；5～6MB 的 XML 在 4.3 的机器上必须流式解析，不能整棵树建起来。
 * 两路源都拉，合并成一张表：同一频道两边都有数据时取「开播时间更晚」的那条
 * （相邻节目不重叠，重叠说明源里有过期/超长块，取更晚的更接近现在）。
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
            "https://epg.zsdc.eu.org/t.xml.gz",   // 覆盖最全，含 CCTV1
            "http://epg.112114.xyz/pp.xml.gz",    // http 兜底，TLS 握手不稳时也能用
    };
    private static final long CACHE_TTL = 6 * 3600 * 1000L;

    /** 明显不是节目名的占位内容，宁可空着也不显示 */
    private static final String[] JUNK = {"暂无", "广宣", "广告时段", "测试"};

    private static HashMap<String, Item> map = new HashMap<String, Item>();
    private static long fetchedAt;
    private static boolean busy;

    /** 首页拿这条数据 */
    public static Item get(Channel c) {
        if (c == null || map.isEmpty()) {
            return null;
        }
        Item it = null;
        ArrayList<String> keys = candidates(c.tvgId);
        for (int i = 0; i < keys.size() && it == null; i++) {
            it = map.get(keys.get(i));
        }
        keys = candidates(c.name);
        for (int i = 0; i < keys.size() && it == null; i++) {
            it = map.get(keys.get(i));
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
                    HashMap<String, Item> out = fetch();
                    if (out != null && !out.isEmpty()) {
                        buildAliases(out);
                        synchronized (Epg.class) {
                            map = out;
                            fetchedAt = System.currentTimeMillis();
                        }
                        writeCache(ctx);
                        Log.i("Epg", "ready " + map.size() + " keys");
                    }
                } catch (Throwable t2) {
                    Log.w("Epg", "refresh failed: " + t2);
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

    // ---------- 下载 + 解析 ----------

    /** 逐个源拉取并解析进同一张表，任意一路失败不影响另一路 */
    private static HashMap<String, Item> fetch() {
        HashMap<String, Item> out = new HashMap<String, Item>();
        long now = System.currentTimeMillis();
        int ok = 0;
        for (int i = 0; i < URLS.length; i++) {
            InputStream in = null;
            try {
                in = open(URLS[i]);
                if (in != null) {
                    parse(in, out, now);
                    ok++;
                }
            } catch (Throwable t) {
                Log.w("Epg", "source " + i + " failed: " + t);
            } finally {
                if (in != null) {
                    try {
                        in.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return ok > 0 ? out : null;
    }

    private static InputStream open(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(25000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 4.3) JianYue");
            c.setInstanceFollowRedirects(true);
            if (c.getResponseCode() != 200) {
                c.disconnect();
                return null;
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
            return null;
        }
    }

    private static void parse(InputStream in, HashMap<String, Item> out, long now) throws Exception {
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        f.setNamespaceAware(false);
        XmlPullParser p = f.newPullParser();
        p.setInput(in, null);

        String inCh = null;
        long start = 0, stop = 0;
        int event = p.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String tag = p.getName();
                if (tag.equals("programme")) {
                    inCh = norm(p.getAttributeValue(null, "channel"));
                    start = parseTime(p.getAttributeValue(null, "start"));
                    stop = parseTime(p.getAttributeValue(null, "stop"));
                } else if (tag.equals("title") && inCh != null) {
                    String title = null;
                    try {
                        title = p.nextText();
                    } catch (Throwable ignored) {
                    }
                    String t = title == null ? null : title.trim();
                    if (t != null && t.length() > 0 && inCh.length() > 0 && stop > start
                            && stop > now - 3600000L && start < now + 18 * 3600000L
                            && stop - start < 12 * 3600000L && !junk(t)) {
                        merge(out, inCh, t, start, stop, now);
                    }
                    inCh = null;
                }
            }
            try {
                event = p.next();
            } catch (Throwable t2) {
                break;
            }
        }
    }

    private static boolean junk(String title) {
        for (int i = 0; i < JUNK.length; i++) {
            if (title.indexOf(JUNK[i]) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static void merge(HashMap<String, Item> out, String id, String title, long start,
                              long stop, long now) {
        Item it = out.get(id);
        if (it == null) {
            it = new Item();
            out.put(id, it);
        }
        if (start <= now && stop > now) {
            // 开播更晚的优先：源里常见一个大时段包住几档小节目，取更贴近现在的那条
            if (it.title == null || start > it.start) {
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

    /** 台名归一：去空格/连字符、PLUS 转 +、去 4K 后缀，注册成额外的查表键 */
    private static void buildAliases(HashMap<String, Item> out) {
        ArrayList<String> keys = new ArrayList<String>(out.keySet());
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            Item it = out.get(k);
            String a = alias(k);
            if (!out.containsKey(a)) {
                out.put(a, it);
            }
            String b = strip4k(k);
            if (b != null && !out.containsKey(b)) {
                out.put(b, it);
            }
        }
    }

    private static String alias(String s) {
        return norm(s).replace("PLUS", "+");
    }

    /** 4K 频道对到同名的标清台（北京卫视4K -> 北京卫视） */
    private static String strip4k(String s) {
        String n = alias(s);
        if (n.endsWith("4K") && n.length() > 4) {
            return n.substring(0, n.length() - 2);
        }
        return null;
    }

    private static ArrayList<String> candidates(String s) {
        ArrayList<String> list = new ArrayList<String>(3);
        if (s == null || s.length() == 0) {
            return list;
        }
        String a = norm(s);
        if (a.length() == 0) {
            return list;
        }
        list.add(a);
        String b = alias(s);
        if (!list.contains(b)) {
            list.add(b);
        }
        String c = strip4k(s);
        if (c != null && !list.contains(c)) {
            list.add(c);
        }
        return list;
    }

    private static String norm(String s) {
        if (s == null) {
            return "";
        }
        return s.replace(" ", "").replace("-", "").toUpperCase();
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
            HashMap<String, Item> m = map;
            w.write("v1\t" + fetchedAt + "\n");
            Iterator<String> it = m.keySet().iterator();
            while (it.hasNext()) {
                String id = it.next();
                Item i = m.get(id);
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

}
