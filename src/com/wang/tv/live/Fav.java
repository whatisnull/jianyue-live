package com.wang.tv.live;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 收藏：存 SharedPreferences，键是 "分类|台名"，跨分类生效。
 */
public class Fav {

    private static final String KEY = "fav";
    private static final String SEP = "\n";

    public static String key(Channel ch) {
        return ch.group + "|" + ch.name;
    }

    public static Set<String> all(Context c) {
        Set<String> s = new LinkedHashSet<String>();
        String raw = MainActivity.prefs(c).getString(KEY, "");
        if (raw != null && raw.length() > 0) {
            String[] parts = raw.split(SEP);
            for (int i = 0; i < parts.length; i++) {
                String p = parts[i].trim();
                if (p.length() > 0) {
                    s.add(p);
                }
            }
        }
        return s;
    }

    public static boolean isFav(Context c, Channel ch) {
        return all(c).contains(key(ch));
    }

    /** 返回切换后的状态：true=已收藏 */
    public static boolean toggle(Context c, Channel ch) {
        Set<String> s = all(c);
        String k = key(ch);
        boolean now;
        if (s.contains(k)) {
            s.remove(k);
            now = false;
        } else {
            s.add(k);
            now = true;
        }
        save(c, s);
        return now;
    }

    private static void save(Context c, Set<String> s) {
        StringBuilder sb = new StringBuilder();
        for (String v : s) {
            if (sb.length() > 0) {
                sb.append(SEP);
            }
            sb.append(v);
        }
        MainActivity.prefs(c).edit().putString(KEY, sb.toString()).commit();
    }

    /** 收藏的台，按原分类顺序排列 */
    public static ArrayList<Channel> list(Context c, Playlist p) {
        Set<String> s = all(c);
        ArrayList<Channel> out = new ArrayList<Channel>();
        ArrayList<Channel> all = p.all();
        for (int i = 0; i < all.size(); i++) {
            if (s.contains(key(all.get(i)))) {
                out.add(all.get(i));
            }
        }
        return out;
    }
}
