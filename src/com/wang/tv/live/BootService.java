package com.wang.tv.live;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

/**
 * 开机直进直播。
 * 实测这台机器：系统 40s 起完、53s 亮屏、70.4s 才有桌面首帧，之前是开机广告/雪花。
 * 所以按「广播后 30s / 50s / 100s」三次尝试拉起，抢在桌面首帧之后，且被系统桌面盖回还能补一次。
 */
public class BootService extends Service {

    private static final long[] DELAYS = {30000L, 50000L, 100000L};

    private final Handler h = new Handler();
    private int attempt = 0;
    private boolean finished;

    public void onCreate() {
        super.onCreate();
        h.postDelayed(tick, DELAYS[0]);
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
        finished = true;
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (finished) {
                return;
            }
            boolean net = hasNet();
            applyVolume();
            Log.i("JianYue", "boot attempt=" + (attempt + 1) + " net=" + net);
            if (net) {
                launch();
            }
            attempt++;
            if (attempt < DELAYS.length) {
                h.postDelayed(tick, DELAYS[attempt] - DELAYS[attempt - 1]);
            } else {
                h.postDelayed(new Runnable() {
                    public void run() {
                        stopSelf();
                    }
                }, 3000);
            }
        }
    };

    /**
     * 这台乐视固件每次开机都把音量拉回 79，不读关机前的值。
     * 这里在开机后多次校正到用户上次用遥控器调好的档位（默认 19）。
     */
    private void applyVolume() {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            int want = getSharedPreferences("tv_live_vol", MODE_PRIVATE).getInt("want", 19);
            if (want < 0) {
                want = 0;
            }
            if (want > max) {
                want = max;
            }
            int cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            if (cur != want) {
                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, want, 0);
                Log.i("JianYue", "boot volume " + cur + " -> " + want);
            }
        } catch (Throwable t) {
            Log.i("JianYue", "boot volume fail: " + t);
        }
    }

    private boolean hasNet() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    private void launch() {
        try {
            Intent i = new Intent(this, PlayerActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra("boot", true);
            startActivity(i);
            Log.i("JianYue", "boot -> PlayerActivity");
        } catch (Throwable t) {
            Log.i("JianYue", "boot launch fail");
        }
    }
}
