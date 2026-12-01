package com.wang.tv.live;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

/** 开机/快启拉起启动服务，并挂 5 分钟兜底闹钟（防服务被系统清掉） */
public class BootReceiver extends BroadcastReceiver {
    public void onReceive(Context c, Intent i) {
        String a = i == null ? "" : String.valueOf(i.getAction());
        Log.i("JianYue", "boot broadcast: " + a);
        try {
            c.startService(new Intent(c, BootService.class));
        } catch (Throwable t) {
            Log.i("JianYue", "boot start service fail");
        }
        if (a.startsWith("com.wang.tv.live.")) {
            return;
        }
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            Intent ri = new Intent(c, BootReceiver.class);
            ri.setAction("com.wang.tv.live.RETRY");
            PendingIntent pi = PendingIntent.getBroadcast(c, 7, ri,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            long at = SystemClock.elapsedRealtime() + 5 * 60 * 1000L;
            // Android 6.0+ 的 Doze 会把普通 set 推迟到维护窗口，兜底就形同虚设。
            // 这里用反射调 setExactAndAllowWhileIdle：不直接引用新 API，
            // 4.3 上的 Dalvik 校验不会因找不到方法而炸，失败自然退回普通 set。
            boolean exact = false;
            if (Build.VERSION.SDK_INT >= 23) {
                try {
                    java.lang.reflect.Method m = AlarmManager.class.getMethod(
                            "setExactAndAllowWhileIdle",
                            int.class, long.class, PendingIntent.class);
                    m.invoke(am, AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
                    exact = true;
                } catch (Throwable ignored) {
                }
            }
            if (!exact) {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }
}
