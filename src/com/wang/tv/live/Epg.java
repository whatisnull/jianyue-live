package com.wang.tv.live;

import android.content.Context;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

/**
 * 节目单（EPG）：按天缓存，每个频道保留「当天全部节目」，供浮层横向时间轴使用。
 *
 * 拉取策略：
 *  1) 直接 HTTP(S) 请求（新设备、TLS1.2 正常的机器走这条）；
 *  2) 老电视（4.3，主源只支持 TLS1.3 + 备源被 DNS 污染）走兜底：
 *     先用 UDP 直接问 223.5.5.5 拿真实 IP，再用裸 socket 带 Host 头发明文 HTTP。
 *
 * 缓存：只按「自然日」命中，当天第一次拉成功后落盘，之后（哪怕隔几小时）都读本地。
 */
public class Epg {

    /** 单档节目 */
    public static class Prog {
        public String title;
        public long start;
        public long stop;
    }

    /** 一个频道的当天节目表；title/start/stop/next* 为兼容首页展示的「当前/下一档」 */
    public static class Item {
        public String title;
        public long start;
        public long stop;
        public String nextTitle;
        public long nextStart;
        public ArrayList<Prog> day = new ArrayList<Prog>();

        public boolean isFresh(long now) {
            return title != null && stop > now;
        }
    }

    private static final String MAIN_URL = "https://epg.zsdc.eu.org/t.xml.gz";
    private static final String BACKUP_HOST = "epg.112114.xyz";
    private static final String BACKUP_PATH = "/pp.xml.gz";
    private static final String[] BACKUP_IPS = {"103.252.115.169"};

    private static final String[] JUNK = {"暂无", "广宣", "广告时段", "测试"};

    private static HashMap<String, Item> map = new HashMap<String, Item>();
    private static long fetchedAt;
    private static int fetchedDay = -1;
    private static boolean busy;
    private static final ArrayList<Runnable> HOOKS = new ArrayList<Runnable>();

    /** 数据就绪（缓存命中或拉取完成）后回调，UI 用来刷新已有视图 */
    public static void addHook(Runnable r) {
        if (r != null && !HOOKS.contains(r)) {
            HOOKS.add(r);
        }
    }

    private static void fireHooks(Context ctx) {
        if (HOOKS.isEmpty()) {
            return;
        }
        final ArrayList<Runnable> copy = new ArrayList<Runnable>(HOOKS);
        new android.os.Handler(ctx.getMainLooper()).post(new Runnable() {
            public void run() {
                for (int i = 0; i < copy.size(); i++) {
                    try {
                        copy.get(i).run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    /** 首页/信息条取当前档 */
    public static Item get(Channel c) {
        Item it = find(c);
        if (it == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (!it.isFresh(now) && it.nextTitle == null) {
            return null;
        }
        return it;
    }

    /** 浮层取整天节目 */
    public static ArrayList<Prog> day(Channel c) {
        Item it = find(c);
        return it == null ? null : it.day;
    }

    private static Item find(Channel c) {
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
        return it;
    }

    public static void load(final Context ctx, final Runnable onReady) {
        readCache(ctx);
        if (fetchedDay == today() && !map.isEmpty()) {
            Log.i("Epg", "cache hit day=" + fetchedDay + " ch=" + map.size());
            fireHooks(ctx);
            if (onReady != null) {
                onReady.run();
            }
            return;
        }
        refresh(ctx, onReady);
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
                        synchronized (Epg.class) {
                            map = out;
                            fetchedAt = System.currentTimeMillis();
                            fetchedDay = today();
                        }
                        writeCache(ctx);
                        Log.i("Epg", "ready day=" + fetchedDay + " ch=" + map.size());
                        fireHooks(ctx);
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

    public static boolean hasData() {
        return !map.isEmpty();
    }

    // ---------- 下载 ----------

    private static HashMap<String, Item> fetch() {
        long[] win = todayWindow();
        HashMap<String, Item> all = new HashMap<String, Item>();
        int ok = 0;

        InputStream a = open(MAIN_URL);
        if (a != null) {
            try {
                parse(a, all, win[0], win[1]);
                ok++;
                Log.i("Epg", "main parsed, ch=" + all.size());
            } catch (Throwable t) {
                Log.w("Epg", "main parse failed: " + t);
            } finally {
                close(a);
            }
        }

        InputStream b = ok == 0 ? openBackup() : null;
        if (b != null) {
            HashMap<String, Item> second = new HashMap<String, Item>();
            try {
                parse(b, second, win[0], win[1]);
                ok++;
                mergeInto(all, second);
                Log.i("Epg", "backup parsed, ch=" + second.size());
            } catch (Throwable t) {
                Log.w("Epg", "backup parse failed: " + t);
            } finally {
                close(b);
            }
        }

        if (ok == 0) {
            Log.w("Epg", "all sources failed, keep old cache");
            return null;
        }
        finalizeItems(all);
        return all;
    }

    /** 主源：常规网络栈 */
    private static InputStream open(String url) {
        long t0 = System.currentTimeMillis();
        try {
            URL u = new URL(url);
            Log.i("Epg", "open " + u.getHost());
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 4.3) JianYue");
            c.setInstanceFollowRedirects(true);
            if (c instanceof javax.net.ssl.HttpsURLConnection) {
                tls12((javax.net.ssl.HttpsURLConnection) c);
            }
            int code = c.getResponseCode();
            Log.i("Epg", "code " + code + " " + u.getHost()
                    + " " + (System.currentTimeMillis() - t0) + "ms");
            if (code != 200) {
                c.disconnect();
                return null;
            }
            return gunzipIfNeeded(new BufferedInputStream(c.getInputStream(), 16384));
        } catch (Throwable t) {
            Log.w("Epg", "open failed " + (System.currentTimeMillis() - t0) + "ms: "
                    + t.getClass().getSimpleName() + " " + t.getMessage());
            return null;
        }
    }

    /** 备源：先走常规栈，失败则 DNS-over-UDP 拿真实 IP + 裸 socket 明文 HTTP */
    private static InputStream openBackup() {
        String plain = "http://" + BACKUP_HOST + BACKUP_PATH;
        InputStream in = open(plain);
        if (in != null) {
            return in;
        }
        String ip = dnsA(BACKUP_HOST);
        ArrayList<String> ips = new ArrayList<String>();
        if (ip != null) {
            ips.add(ip);
        }
        for (int i = 0; i < BACKUP_IPS.length; i++) {
            if (!ips.contains(BACKUP_IPS[i])) {
                ips.add(BACKUP_IPS[i]);
            }
        }
        for (int i = 0; i < ips.size(); i++) {
            InputStream raw = openRaw(ips.get(i), BACKUP_HOST, BACKUP_PATH);
            if (raw != null) {
                Log.i("Epg", "backup via raw ip " + ips.get(i));
                return raw;
            }
        }
        return null;
    }

    private static InputStream openRaw(String ip, String host, String path) {
        Socket s = null;
        long t0 = System.currentTimeMillis();
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, 80), 8000);
            s.setSoTimeout(30000);
            String req = "GET " + path + " HTTP/1.0\r\n"
                    + "Host: " + host + "\r\n"
                    + "User-Agent: Mozilla/5.0 (Linux; Android 4.3) JianYue\r\n"
                    + "Accept: */*\r\n"
                    + "Accept-Encoding: identity\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream o = s.getOutputStream();
            o.write(req.getBytes("UTF-8"));
            o.flush();

            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int prev1 = -1, prev2 = -1, prev3 = -1, b;
            while ((b = in.read()) >= 0) {
                head.write(b);
                if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                    break;
                }
                prev3 = prev2;
                prev2 = prev1;
                prev1 = b;
                if (head.size() > 8192) {
                    break;
                }
            }
            String h = new String(head.toByteArray(), "ISO-8859-1");
            int sp = h.indexOf(' ');
            int code = -1;
            try {
                code = Integer.parseInt(h.substring(sp + 1, sp + 4));
            } catch (Throwable ignored) {
            }
            Log.i("Epg", "raw " + ip + " code " + code + " "
                    + (System.currentTimeMillis() - t0) + "ms");
            if (code != 200) {
                s.close();
                return null;
            }
            return gunzipIfNeeded(in);
        } catch (Throwable t) {
            Log.w("Epg", "raw " + ip + " failed: " + t.getClass().getSimpleName()
                    + " " + t.getMessage());
            try {
                if (s != null) {
                    s.close();
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    private static InputStream gunzipIfNeeded(BufferedInputStream raw) {
        try {
            raw.mark(2);
            int b0 = raw.read();
            int b1 = raw.read();
            raw.reset();
            if (b0 == 0x1f && b1 == 0x8b) {
                return new GZIPInputStream(raw, 16384);
            }
        } catch (Throwable ignored) {
        }
        return raw;
    }

    private static void close(InputStream in) {
        try {
            if (in != null) {
                in.close();
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------- 极简 DNS（UDP 直连公共 DNS，绕开被污染的本地解析） ----------

    private static String dnsA(String host) {
        String[] servers = {"223.5.5.5", "119.29.29.29", "180.76.76.76"};
        for (int i = 0; i < servers.length; i++) {
            try {
                String ip = queryA(servers[i], host);
                if (ip != null) {
                    Log.i("Epg", "dns " + host + " -> " + ip + " via " + servers[i]);
                    return ip;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String queryA(String server, String host) throws Exception {
        ByteArrayOutputStream q = new ByteArrayOutputStream();
        int id = (int) (System.currentTimeMillis() & 0xffff);
        q.write((id >> 8) & 0xff);
        q.write(id & 0xff);
        q.write(0x01);
        q.write(0x00); // RD
        q.write(0x00); q.write(0x01); // QDCOUNT
        q.write(0x00); q.write(0x00);
        q.write(0x00); q.write(0x00);
        q.write(0x00); q.write(0x00);
        String[] parts = host.split("\\.");
        for (int i = 0; i < parts.length; i++) {
            byte[] lb = parts[i].getBytes("UTF-8");
            q.write(lb.length);
            q.write(lb);
        }
        q.write(0);
        q.write(0x00); q.write(0x01); // A
        q.write(0x00); q.write(0x01); // IN

        byte[] req = q.toByteArray();
        DatagramSocket sock = new DatagramSocket();
        try {
            sock.setSoTimeout(3000);
            sock.send(new DatagramPacket(req, req.length, InetAddress.getByName(server), 53));
            byte[] buf = new byte[1500];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            sock.receive(resp);
            int len = resp.getLength();
            if (len < 12) {
                return null;
            }
            int qd = ((buf[4] & 0xff) << 8) | (buf[5] & 0xff);
            int an = ((buf[6] & 0xff) << 8) | (buf[7] & 0xff);
            int p = 12;
            for (int i = 0; i < qd; i++) {
                while (p < len && buf[p] != 0) {
                    p += (buf[p] & 0xff) + 1;
                }
                p += 5;
            }
            for (int i = 0; i < an && p + 10 < len; i++) {
                if ((buf[p] & 0xc0) == 0xc0) {
                    p += 2;
                } else {
                    while (p < len && buf[p] != 0) {
                        p += (buf[p] & 0xff) + 1;
                    }
                    p += 1;
                }
                int type = ((buf[p] & 0xff) << 8) | (buf[p + 1] & 0xff);
                int rdlen = ((buf[p + 8] & 0xff) << 8) | (buf[p + 9] & 0xff);
                p += 10;
                if (type == 1 && rdlen == 4 && p + 4 <= len) {
                    return (buf[p] & 0xff) + "." + (buf[p + 1] & 0xff) + "."
                            + (buf[p + 2] & 0xff) + "." + (buf[p + 3] & 0xff);
                }
                p += rdlen;
            }
            return null;
        } finally {
            sock.close();
        }
    }

    // ---------- TLS1.2（4.3 默认关着） ----------

    private static void tls12(javax.net.ssl.HttpsURLConnection h) {
        try {
            final javax.net.ssl.SSLSocketFactory def =
                    (javax.net.ssl.SSLSocketFactory) javax.net.ssl.HttpsURLConnection
                            .getDefaultSSLSocketFactory();
            h.setSSLSocketFactory(new javax.net.ssl.SSLSocketFactory() {
                public String[] getDefaultCipherSuites() {
                    return def.getDefaultCipherSuites();
                }

                public String[] getSupportedCipherSuites() {
                    return def.getSupportedCipherSuites();
                }

                public java.net.Socket createSocket(java.net.Socket s, String host, int port,
                                                    boolean autoClose) throws java.io.IOException {
                    return tune(def.createSocket(s, host, port, autoClose));
                }

                public java.net.Socket createSocket(String host, int port)
                        throws java.io.IOException {
                    return tune(def.createSocket(host, port));
                }

                public java.net.Socket createSocket(String host, int port,
                                                    java.net.InetAddress localHost,
                                                    int localPort) throws java.io.IOException {
                    return tune(def.createSocket(host, port, localHost, localPort));
                }

                public java.net.Socket createSocket(java.net.InetAddress host, int port)
                        throws java.io.IOException {
                    return tune(def.createSocket(host, port));
                }

                public java.net.Socket createSocket(java.net.InetAddress address, int port,
                                                    java.net.InetAddress localAddress, int localPort)
                        throws java.io.IOException {
                    return tune(def.createSocket(address, port, localAddress, localPort));
                }
            });
        } catch (Throwable t) {
            Log.w("Epg", "tls12 setup failed: " + t);
        }
    }

    private static java.net.Socket tune(java.net.Socket s) {
        try {
            if (s instanceof javax.net.ssl.SSLSocket) {
                javax.net.ssl.SSLSocket ss = (javax.net.ssl.SSLSocket) s;
                ArrayList<String> ok = new ArrayList<String>();
                for (String x : ss.getSupportedProtocols()) {
                    if ("TLSv1.2".equals(x) || "TLSv1.1".equals(x) || "TLSv1".equals(x)) {
                        ok.add(x);
                    }
                }
                if (ok.size() > 0) {
                    ss.setEnabledProtocols(ok.toArray(new String[ok.size()]));
                }
            }
        } catch (Throwable ignored) {
        }
        return s;
    }

    // ---------- 解析 ----------

    private static void parse(InputStream in, HashMap<String, Item> out, long dayStart, long dayEnd)
            throws Exception {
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
                            && stop - start < 12 * 3600000L
                            && stop > dayStart && start < dayEnd && !junk(t)) {
                        addProg(out, inCh, t, start, stop);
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

    private static void addProg(HashMap<String, Item> out, String id, String title, long start,
                                long stop) {
        Item it = out.get(id);
        if (it == null) {
            it = new Item();
            out.put(id, it);
        }
        for (int i = 0; i < it.day.size(); i++) {
            if (it.day.get(i).start == start) {
                return; // 同一开播时间只留一条
            }
        }
        Prog pr = new Prog();
        pr.title = title;
        pr.start = start;
        pr.stop = stop;
        it.day.add(pr);
    }

    private static void mergeInto(HashMap<String, Item> base, HashMap<String, Item> extra) {
        Iterator<String> it = extra.keySet().iterator();
        while (it.hasNext()) {
            String id = it.next();
            Item src = extra.get(id);
            Item dst = base.get(id);
            if (dst == null) {
                base.put(id, src);
                continue;
            }
            for (int i = 0; i < src.day.size(); i++) {
                Prog pr = src.day.get(i);
                boolean dup = false;
                for (int j = 0; j < dst.day.size(); j++) {
                    if (dst.day.get(j).start == pr.start) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    dst.day.add(pr);
                }
            }
        }
    }

    /** 排序 + 生成「当前/下一档」 + 打别名键 */
    private static void finalizeItems(HashMap<String, Item> all) {
        long now = System.currentTimeMillis();
        Iterator<String> it = all.keySet().iterator();
        while (it.hasNext()) {
            Item i = all.get(it.next());
            Collections.sort(i.day, new Comparator<Prog>() {
                public int compare(Prog a, Prog b) {
                    return a.start < b.start ? -1 : (a.start > b.start ? 1 : 0);
                }
            });
            i.title = null;
            i.nextTitle = null;
            for (int k = 0; k < i.day.size(); k++) {
                Prog pr = i.day.get(k);
                if (pr.start <= now && pr.stop > now) {
                    i.title = pr.title;
                    i.start = pr.start;
                    i.stop = pr.stop;
                } else if (pr.start > now && i.nextTitle == null) {
                    i.nextTitle = pr.title;
                    i.nextStart = pr.start;
                }
            }
        }
        buildAliases(all);
    }

    private static long[] todayWindow() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long s = c.getTimeInMillis();
        return new long[]{s, s + 24 * 3600000L};
    }

    private static int today() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH);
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

    // ---------- 缓存（按天） ----------

    private static File cacheFile(Context ctx) {
        return new File(ctx.getFilesDir(), "epg_day.cache");
    }

    private static void writeCache(Context ctx) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(cacheFile(ctx));
            OutputStreamWriter w = new OutputStreamWriter(fos, "UTF-8");
            HashMap<String, Item> m = map;
            w.write("v2\t" + fetchedDay + "\t" + fetchedAt + "\n");
            int lines = 0;
            Iterator<String> it = m.keySet().iterator();
            while (it.hasNext()) {
                String id = it.next();
                Item i = m.get(id);
                for (int k = 0; k < i.day.size(); k++) {
                    Prog pr = i.day.get(k);
                    w.write(id + "\t" + pr.start + "\t" + pr.stop + "\t" + esc(pr.title) + "\n");
                    lines++;
                }
            }
            w.flush();
            w.close();
            Log.i("Epg", "cache saved day=" + fetchedDay + " lines=" + lines);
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
            if (line == null || !line.startsWith("v2\t")) {
                return false;
            }
            String[] head = line.split("\t");
            if (head.length < 3) {
                return false;
            }
            int day = Integer.parseInt(head[1].trim());
            if (day != today()) {
                Log.i("Epg", "cache stale day=" + day + " today=" + today());
                return false;
            }
            fetchedDay = day;
            fetchedAt = Long.parseLong(head[2].trim());
            HashMap<String, Item> m = new HashMap<String, Item>();
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 4) {
                    continue;
                }
                Item i = m.get(p[0]);
                if (i == null) {
                    i = new Item();
                    m.put(p[0], i);
                }
                Prog pr = new Prog();
                pr.start = Long.parseLong(p[1]);
                pr.stop = Long.parseLong(p[2]);
                pr.title = unesc(p[3]);
                i.day.add(pr);
            }
            finalizeItems(m);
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
