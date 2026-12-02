package com.wang.tv.live;

import java.util.ArrayList;

/**
 * 一个频道可以有多个源（同一个 m3u 里同分类同名出现多次，即视为多源）。
 * url 始终是主源，urls 是全部源，按出现顺序排列。
 */
public class Channel {

    public final String name;
    public final String url;
    public final String group;
    /** m3u 里的 tvg-id，用来对 EPG 节目单 */
    public String tvgId;
    public final ArrayList<String> urls = new ArrayList<String>();
    public int number;

    public Channel(String name, String url, String group) {
        this.name = name;
        this.url = url;
        this.group = group;
        addSource(url);
    }

    public void addSource(String u) {
        if (u == null || u.length() == 0) {
            return;
        }
        for (int i = 0; i < urls.size(); i++) {
            if (urls.get(i).equals(u)) {
                return;
            }
        }
        urls.add(u);
    }

    public int sourceCount() {
        return urls.size() == 0 ? 1 : urls.size();
    }

    public String urlAt(int i) {
        if (urls.isEmpty()) {
            return url;
        }
        int k = ((i % urls.size()) + urls.size()) % urls.size();
        return urls.get(k);
    }

    @Override
    public String toString() {
        return name;
    }
}
