package com.wang.tv.live;

import android.util.Log;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.FileWriter;

/** 把未捕获异常写进 /sdcard/jianyue_crash.txt，方便从 adb 拉取定位 */
public class CrashLog {

    public static void install() {
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    FileWriter fw = new FileWriter("/sdcard/jianyue_crash.txt");
                    fw.write("thread=" + t.getName() + "\n");
                    fw.write(sw.toString());
                    fw.close();
                    Log.e("JianYue", "CRASH\n" + sw.toString());
                } catch (Throwable ignored) {
                }
                if (old != null) {
                    old.uncaughtException(t, e);
                }
            }
        });
    }
}
