package com.wang.tv.live;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 每小时探测一次频道可用性：能播的从黑名单里放回列表，播不了的移出列表。
 * 只做「能不能拿到流」这一层判断（解析地址 + 取到 m3u8 头部），不做整段解码。
 */
public class ProbeService extends Service {

    public static final String ACTION_RESULT = "com.wang.tv.live.PROBE_RESULT";
    private static final long INTERVAL = 3600000L;
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    /** 部分卫视源只在手机 UA 下放行，复核用 */
    private static final String UA_PHONE =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1";

    private final Handler h = new Handler();
    private Thread worker;

    private final Runnable tick = new Runnable() {
        public void run() {
            scan();
        }
    };

    public void onCreate() {
        super.onCreate();
        h.postDelayed(tick, 1500);
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
        stopped = true;
        h.removeCallbacks(tick);
        super.onDestroy();
    }

    private void scan() {
        if (worker != null && worker.isAlive()) {
            h.postDelayed(tick, INTERVAL);
            return;
        }
        worker = new Thread(new Runnable() {
            public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                while (!stopped) {
                    List<Channel> all = Playlist.get(ProbeService.this).allRaw();
                    for (int i = 0; i < all.size() && !stopped; i++) {
                        Channel c = all.get(i);
                        // 央视一律不查（台最稳，也不占探测预算）
                        if (c.group != null && c.group.contains("央视")) {
                            continue;
                        }
                        // 已确认能播的跳过，永不重复探测
                        if (Dead.isVerified(ProbeService.this, c.name)) {
                            continue;
                        }
                        boolean ok = probe(c);
                        if (ok) {
                            Dead.verify(ProbeService.this, c.name);
                        } else {
                            Dead.mark(ProbeService.this, c.name, true);
                            Log.i("JianYue", "probe dead: " + c.name + " (" + c.sourceCount() + " src)");
                        }
                        nDone++;
                        if (nDone % 3 == 0) {
                            sendBroadcast(new Intent(ACTION_RESULT));
                        }
                        // 边播边查：平时 20 秒一台，正在播放时拉到 30 秒一台，
                        // 单台只发一次请求，不会和播放抢带宽
                        dripSleep(PlayerActivity.isPlaying() ? 30000L : 20000L);
                    }
                    Dead.save(ProbeService.this);
                    getSharedPreferences("tv_live_probe", MODE_PRIVATE).edit()
                            .putLong("last", System.currentTimeMillis()).commit();
                    sendBroadcast(new Intent(ACTION_RESULT));
                    Log.i("JianYue", "probe round done, dead=" + Dead.count(ProbeService.this)
                            + " verified=" + Dead.verifiedCount(ProbeService.this));
                    dripSleep(3600000L);
                }
            }
        }, "probe");
        worker.start();
        h.postDelayed(tick, INTERVAL);
    }

    private volatile boolean stopped = false;
    private int nDone = 0;

    private void dripSleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (!stopped) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return;
            }
            try {
                Thread.sleep(Math.min(left, 5000L));
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean probe(Channel c) {
        for (int i = 0; i < c.sourceCount(); i++) {
            // 先用桌面 UA，不通再用 iPhone UA 复核一次，避免把只在手机 UA 下能播的源误判为死
            if (probeOne(c.urlAt(i), UA)) {
                return true;
            }
            if (probeOne(c.urlAt(i), UA_PHONE)) {
                return true;
            }
        }
        return false;
    }

    private boolean probeOne(String src, String ua) {
        HttpURLConnection conn = null;
        try {
            String u = NetUtil.resolve(src);
            if (u == null) {
                return false;
            }
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", ua);
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            if (code != 200) {
                return false;
            }
            InputStream is = conn.getInputStream();
            byte[] buf = new byte[512];
            int got = is.read(buf);
            is.close();
            return got > 0;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (conn != null) {
                    conn.disconnect();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
