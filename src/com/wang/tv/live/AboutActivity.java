package com.wang.tv.live;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

import java.io.InputStream;

/** 关于页：装/升级后首次启动展示一次，6 秒或按任意键进入主页 */
public class AboutActivity extends Activity {

    private final Handler h = new Handler();
    private boolean closed;
    private boolean manual;
    private boolean boot;

    private final Runnable autoClose = new Runnable() {
        public void run() {
            done();
        }
    };

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.about);
        manual = getIntent().getBooleanExtra("manual", false);
        boot = getIntent().getBooleanExtra("boot", false);

        TextView ver = (TextView) findViewById(R.id.ver);
        ver.setText("v" + verName());
        TextView tip = (TextView) findViewById(R.id.tip);
        tip.setText(manual ? "按任意键返回" : "按任意键继续");

        AvatarView aw = (AvatarView) findViewById(R.id.av_w);
        AvatarView ah = (AvatarView) findViewById(R.id.av_h);
        aw.setLetter("W");
        ah.setLetter("H");
        aw.setBitmap(load("about_w.jpg"));
        ah.setBitmap(load("about_h.jpg"));

        if (!manual) {
            markShown();
            h.postDelayed(autoClose, 6000);
        }
        try {
            findViewById(android.R.id.content).setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    done();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private String verName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private int verCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    private void markShown() {
        try {
            SharedPreferences sp = getSharedPreferences("tv_live", MODE_PRIVATE);
            sp.edit().putInt("about_ver", verCode()).commit();
        } catch (Throwable ignored) {
        }
    }

    private Bitmap load(String name) {
        try {
            InputStream is = getAssets().open(name);
            Bitmap bm = BitmapFactory.decodeStream(is);
            is.close();
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 是否需要展示：没展示过，或版本变了 */
    public static boolean shouldShow(Activity a) {
        try {
            SharedPreferences sp = a.getSharedPreferences("tv_live", MODE_PRIVATE);
            int shown = sp.getInt("about_ver", -1);
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return shown != pi.versionCode;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean onKeyDown(int code, KeyEvent e) {
        done();
        return true;
    }

    private void done() {
        if (closed) {
            return;
        }
        closed = true;
        h.removeCallbacks(autoClose);
        try {
            if (!manual) {
                Intent i;
                if (boot) {
                    i = new Intent(this, PlayerActivity.class);
                    i.putExtra("boot", true);
                } else {
                    i = new Intent(this, MainActivity.class);
                }
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(i);
            }
        } catch (Throwable ignored) {
        }
        finish();
    }

    protected void onDestroy() {
        h.removeCallbacks(autoClose);
        super.onDestroy();
    }
}
