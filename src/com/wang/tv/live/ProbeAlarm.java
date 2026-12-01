package com.wang.tv.live;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 兜底：即使 Service 被系统清掉，闹钟每小时把它拉起来再探一次 */
public class ProbeAlarm extends BroadcastReceiver {
    public void onReceive(Context c, Intent i) {
        try {
            c.startService(new Intent(c, ProbeService.class));
        } catch (Throwable ignored) {
        }
    }
}
