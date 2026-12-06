package com.wang.tv.live;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

/**
 * 开机窗口内自动进直播。
 * 背景：这台小米/峰米电视开机后不给第三方投递 BOOT_COMPLETED（包被置 stopped），
 * 所以自动播放不能只靠开机广播。改为「开机后一段时间内，只要 App 被任何方式带起来，
 * 就自动跳到播放页」，同一开机周期只跳一次。
 */
final class AutoBoot {

    /** 开机后多久内算「开机窗口」 */
    static final long WINDOW_MS = 180000L;

    private AutoBoot() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("auto_boot", Context.MODE_PRIVATE);
    }

    /** 本次开机的标识：当前墙钟减去开机后的运行时长 */
    static long bootId() {
        return System.currentTimeMillis() - SystemClock.elapsedRealtime();
    }

    static boolean inWindow() {
        return SystemClock.elapsedRealtime() < WINDOW_MS;
    }

    /** 在开机窗口内，且本次开机还没自动跳过 */
    static boolean shouldAuto(Context c) {
        try {
            if (!inWindow()) {
                return false;
            }
            return sp(c).getLong("fired", 0L) != bootId();
        } catch (Throwable t) {
            return false;
        }
    }

    static void markFired(Context c) {
        try {
            sp(c).edit().putLong("fired", bootId()).commit();
        } catch (Throwable ignored) {
        }
    }

    /** 桌面类包名：小米 PatchWall、Aerial */
    static boolean isHome(String pkg) {
        return "com.mitv.tvhome".equals(pkg) || "app.orchard.tv".equals(pkg);
    }
}
