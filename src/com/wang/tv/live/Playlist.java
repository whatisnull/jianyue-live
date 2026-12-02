package com.wang.tv.live;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置频道表：首次启动直接从 assets 读，不依赖网络，秒开。
 */
public class Playlist {

    /** 4K/8K 分组：本机是 1080P 的 Mstar 6A918，解不动，默认隐藏 */
    public static final boolean SHOW_4K = false;

    private static Playlist inst;
    private final Context ctx;

    private final List<String> groups = new ArrayList<String>();
    private final Map<String, ArrayList<Channel>> map = new LinkedHashMap<String, ArrayList<Channel>>();

    public static synchronized Playlist get(Context c) {
        if (inst == null) {
            inst = new Playlist(c.getApplicationContext());
        }
        return inst;
    }

    private Playlist(Context c) {
        ctx = c.getApplicationContext();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(c.getAssets().open("iptv.m3u"), "UTF-8"));
            parse(br);
        } catch (Throwable t) {
            // assets 缺失也不崩溃，界面会显示空列表
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 测试用：直接喂一条流 */
    Playlist(BufferedReader br) {
        ctx = null;
        parse(br);
    }

    private void parse(BufferedReader br) {
        try {
            String line;
            String group = "其他";
            String pendingName = null;
            String pendingTvg = null;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0) {
                    continue;
                }
                if (line.startsWith("#EXTINF")) {
                    String g = attr(line, "group-title");
                    if (g != null && g.length() > 0) {
                        group = prettyGroup(g);
                    }
                    pendingTvg = attr(line, "tvg-id");
                    int comma = line.lastIndexOf(',');
                    if (comma >= 0 && comma < line.length() - 1) {
                        pendingName = line.substring(comma + 1).trim();
                    }
                } else if (line.startsWith("#")) {
                    // 其它标签忽略
                } else if (pendingName != null) {
                    add(group, pendingName, line, pendingTvg);
                    pendingName = null;
                    pendingTvg = null;
                }
            }
        } catch (Throwable t) {
        }
    }

    private void add(String group, String name, String url) {
        add(group, name, url, null);
    }

    private void add(String group, String name, String url, String tvgId) {
        if (!SHOW_4K && group.contains("4K")) {
            return;
        }
        // 历年春晚（快手 CDN 的 mp4，4.3 上基本解不动）整组屏蔽
        if (group.contains("春晚")) {
            return;
        }
        ArrayList<Channel> list = map.get(group);
        if (list == null) {
            list = new ArrayList<Channel>();
            map.put(group, list);
            groups.add(group);
        }
        // 同名同分类再次出现 = 该频道的备用源，合并进同一个频道
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name.equals(name)) {
                list.get(i).addSource(url);
                return;
            }
        }
        Channel ch = new Channel(name, url, group);
        if (tvgId != null && tvgId.length() > 0 && !"0".equals(tvgId)) {
            ch.tvgId = tvgId;
        }
        ch.number = list.size() + 1;
        list.add(ch);
    }

    private static String prettyGroup(String g) {
        String s = g.replace("IPV4", "").replace("ipv4", "").replace("8K", " 8K").trim();
        if (s.equals("4K8K频道") || s.equals("4K 8K频道")) {
            s = "4K/8K";
        }
        return s;
    }

    private static String attr(String line, String key) {
        String needle = key + "=\"";
        int i = line.indexOf(needle);
        if (i < 0) {
            return null;
        }
        int start = i + needle.length();
        int end = line.indexOf('"', start);
        return end > start ? line.substring(start, end) : null;
    }

    public List<String> groups() {
        return groups;
    }

    public ArrayList<Channel> channelsOf(int groupIndex) {
        ArrayList<Channel> out = new ArrayList<Channel>();
        if (groupIndex < 0 || groupIndex >= groups.size()) {
            return out;
        }
        ArrayList<Channel> src = map.get(groups.get(groupIndex));
        if (src == null) {
            return out;
        }
        for (Channel c : src) {
            if (isHidden(c)) {
                continue;
            }
            out.add(c);
        }
        return out;
    }

    /** 探测判死的频道不出现在界面（但仍在原始表里，供下一轮探测复活） */
    public boolean isHidden(Channel c) {
        if (ctx == null) {
            return false;
        }
        try {
            return Dead.isDead(ctx, c.name);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 不做任何过滤的全量频道（探测用） */
    public ArrayList<Channel> allRaw() {
        ArrayList<Channel> out = new ArrayList<Channel>();
        for (String g : groups) {
            ArrayList<Channel> l = map.get(g);
            if (l != null) {
                out.addAll(l);
            }
        }
        return out;
    }

    public ArrayList<Channel> all() {
        ArrayList<Channel> out = new ArrayList<Channel>();
        for (String g : groups) {
            ArrayList<Channel> l = map.get(g);
            if (l == null) {
                continue;
            }
            for (Channel c : l) {
                if (isHidden(c)) {
                    continue;
                }
                out.add(c);
            }
        }
        return out;
    }

    public int total() {
        return all().size();
    }
}
