package com.wang.tv.live;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** 桌面图标入口：首次启动先看「关于」，看过之后直接进首页 */
public class SplashActivity extends Activity {
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            if (AboutActivity.shouldShow(this)) {
                startActivity(new Intent(this, AboutActivity.class));
            } else {
                startActivity(new Intent(this, PlayerActivity.class));
            }
        } catch (Throwable ignored) {
        }
        finish();
    }
}
