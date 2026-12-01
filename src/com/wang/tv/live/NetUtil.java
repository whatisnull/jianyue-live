package com.wang.tv.live;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 m3u 里那条 live.php 解析成真正可以喂给 MediaPlayer 的地址：
 * 1) 手动跟随 302（老系统对 302+m3u8 的处理不稳）
 * 2) 遇到 master playlist 时自己挑码率最低的一路（老盒子解不动高码率/4K）
 * 3) 不是 m3u8（直接 mp4 点播）就原样返回最终地址
 */
public class NetUtil {

    public static final String UA = "AptvPlayer-UA";

    private static final Pattern BW = Pattern.compile("BANDWIDTH=([0-9]+)");

    public static String resolve(String url) {
        try {
            String cur = escapeUrl(url);
            for (int hop = 0; hop < 6; hop++) {
                HttpURLConnection c = open(cur, 6000, 8000);
                c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    try {
                        c.disconnect();
                    } catch (Throwable ignored) {
                    }
                    if (loc == null || loc.length() == 0) {
                        return null;
                    }
                    cur = escapeUrl(absolute(cur, loc.trim()));
                    continue;
                }
                try {
                    if (code != 200) {
                        return null;
                    }
                    String finalUrl = c.getURL().toString();
                    String ct = c.getContentType();
                    ct = ct == null ? "" : ct.toLowerCase();
                    if (!(ct.contains("mpegurl") || finalUrl.contains(".m3u8"))) {
                        // 直连媒体文件（例如历年春晚的 mp4）
                        return finalUrl;
                    }
                    String body = readText(c);
                    if (body == null || !body.contains("#EXTM3U")) {
                        return null;
                    }
                    if (!body.contains("#EXT-X-STREAM-INF")) {
                        return finalUrl;
                    }
                    String variant = lowestVariant(body, finalUrl);
                    return variant != null ? variant : finalUrl;
                } finally {
                    try {
                        c.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** HttpURLConnection 不认 URL 里的中文，先按 UTF-8 转义 */
    private static String escapeUrl(String u) {
        boolean need = false;
        for (int i = 0; i < u.length(); i++) {
            if (u.charAt(i) > 127) {
                need = true;
                break;
            }
        }
        if (!need) {
            return u;
        }
        StringBuilder sb = new StringBuilder();
        try {
            for (int i = 0; i < u.length(); i++) {
                char c = u.charAt(i);
                if (c < 128) {
                    sb.append(c);
                } else {
                    byte[] bs = String.valueOf(c).getBytes("UTF-8");
                    for (int k = 0; k < bs.length; k++) {
                        sb.append('%').append(Integer.toHexString(bs[k] & 0xFF).toUpperCase());
                    }
                }
            }
        } catch (Throwable t) {
            return u;
        }
        return sb.toString();
    }

    private static HttpURLConnection open(String url, int ct, int rt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(escapeUrl(url)).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(ct);
        c.setReadTimeout(rt);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Connection", "close");
        return c;
    }

    private static String readText(HttpURLConnection c) {
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String s;
            int total = 0;
            while ((s = br.readLine()) != null) {
                sb.append(s).append('\n');
                total += s.length();
                if (total > 300000) {
                    break;
                }
            }
            br.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String lowestVariant(String body, String base) {
        String[] lines = body.split("\n");
        boolean expect = false;
        long bw = 0;
        long minBw = Long.MAX_VALUE;
        String pick = null;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (l.length() == 0) {
                continue;
            }
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                Matcher m = BW.matcher(l);
                bw = m.find() ? Long.parseLong(m.group(1)) : 0;
                expect = true;
            } else if (!l.startsWith("#") && expect) {
                if (pick == null || bw < minBw) {
                    minBw = bw;
                    pick = l;
                }
                expect = false;
            }
        }
        return pick == null ? null : absolute(base, pick);
    }

    private static String absolute(String base, String rel) {
        if (rel.startsWith("http://") || rel.startsWith("https://")) {
            return rel;
        }
        String b = base;
        int q = b.indexOf('?');
        if (q >= 0) {
            b = b.substring(0, q);
        }
        if (rel.startsWith("/")) {
            int scheme = b.indexOf("://");
            int slash = scheme > 0 ? b.indexOf('/', scheme + 3) : -1;
            String origin = slash > 0 ? b.substring(0, slash) : b;
            return origin + rel;
        }
        int i = b.lastIndexOf('/');
        return (i >= 0 ? b.substring(0, i + 1) : b + "/") + rel;
    }
}
