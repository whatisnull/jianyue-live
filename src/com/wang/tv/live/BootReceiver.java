package com.wang.tv.live;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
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
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 5 * 60 * 1000L, pi);
        } catch (Throwable ignored) {
        }
    }
}
