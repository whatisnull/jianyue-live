package com.wang.tv.live;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** 兜底方案：把本 App 设为「默认桌面」时的入口，进来直接开播 */
public class HomeAlias extends Activity {
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            Intent i = new Intent(this, PlayerActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra("boot", true);
            startActivity(i);
        } catch (Throwable ignored) {
        }
        finish();
    }
}
