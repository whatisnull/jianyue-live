package com.wang.tv.live;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 记录探测结果为「播不了」的频道名；探测恢复后立刻移出 */
public class Dead {

    private static final String PREF = "tv_live_probe";
    private static Set<String> set;
    private static Set<String> okSet;

    public static synchronized void load(Context c) {
        if (set != null) {
            return;
        }
        SharedPreferences sp = c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        set = new HashSet<String>();
        okSet = new HashSet<String>();
        String okRaw = sp.getString("ok", "");
        if (okRaw != null && okRaw.length() > 0) {
            for (String s0 : okRaw.split("\n")) {
                if (s0.trim().length() > 0) {
                    okSet.add(s0.trim());
                }
            }
        }
        String raw = sp.getString("dead", "");
        if (raw != null && raw.length() > 0) {
            for (String s : raw.split("\n")) {
                if (s.trim().length() > 0) {
                    set.add(s.trim());
                }
            }
        }
    }

    public static synchronized boolean isDead(Context c, String name) {
        load(c);
        return set.contains(name);
    }

    public static synchronized void mark(Context c, String name, boolean dead) {
        load(c);
        boolean changed = dead ? set.add(name) : set.remove(name);
        if (changed) {
            save(c);
        }
    }

    /** 已经确认能播的台，不再参与探测 */
    public static synchronized boolean isVerified(Context c, String name) {
        load(c);
        return okSet.contains(name);
    }

    public static synchronized void verify(Context c, String name) {
        load(c);
        okSet.add(name);
        set.remove(name);
        save(c);
    }

    public static synchronized int verifiedCount(Context c) {
        load(c);
        return okSet.size();
    }

    public static synchronized void save(Context c) {
        load(c);
        StringBuilder sb = new StringBuilder();
        for (String s : set) {
            sb.append(s).append('\n');
        }
        StringBuilder okSb = new StringBuilder();
        for (String s0 : okSet) {
            okSb.append(s0).append('\n');
        }
        c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString("dead", sb.toString())
                .putString("ok", okSb.toString()).commit();
    }

    public static synchronized int count(Context c) {
        load(c);
        return set.size();
    }

    public static synchronized Set<String> snapshot(Context c) {
        load(c);
        return new HashSet<String>(set);
    }

    public static synchronized void markAll(Context c, List<Channel> dead, List<Channel> alive) {
        load(c);
        for (Channel ch : dead) {
            set.add(ch.name);
        }
        for (Channel ch : alive) {
            set.remove(ch.name);
        }
        save(c);
    }
}
