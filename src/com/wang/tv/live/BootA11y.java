package com.wang.tv.live;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/**
 * 开机自动进直播的触发器（不动系统桌面，不抢 HOME）。
 * 系统会给已授权的无障碍服务开机自动绑定，所以它是这台电视上唯一可靠的「开机后能跑代码」的入口。
 * 只在开机窗口内动作一次：起来 12 秒后试一次，桌面一出现再补一次。
 */
public class BootA11y extends AccessibilityService {

    private final Handler h = new Handler();

    private final Runnable fire = new Runnable() {
        public void run() {
            try {
                if (!AutoBoot.shouldAuto(BootA11y.this)) {
                    return;
                }
                AutoBoot.markFired(BootA11y.this);
                Intent i = new Intent(BootA11y.this, PlayerActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                i.putExtra("boot", true);
                startActivity(i);
                Log.i("JianYue", "a11y boot -> PlayerActivity");
            } catch (Throwable t) {
                Log.i("JianYue", "a11y boot fail: " + t);
            }
        }
    };

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        Log.i("JianYue", "a11y connected elapsed=" + SystemClock.elapsedRealtime());
        h.removeCallbacks(fire);
        h.postDelayed(fire, 12000L);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) {
            return;
        }
        try {
            CharSequence p = e.getPackageName();
            if (p != null && AutoBoot.isHome(p.toString()) && AutoBoot.shouldAuto(this)) {
                h.removeCallbacks(fire);
                h.postDelayed(fire, 1500L);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
