package com.wang.tv.live;

import android.graphics.Bitmap;
import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 播放页：画面上不挂任何常驻元素。
 * 上下 换台 / 左右 切分类 / OK 呼出频道列表 / 长按 OK 重连 / 数字键直选 / 返回退出。
 */
public class PlayerActivity extends Activity implements SurfaceHolder.Callback {

    /** 播放页在前台时探测线程让路，不跟播放抢网络 */
    private static volatile boolean playing = false;

    public static boolean isPlaying() {
        return playing;
    }

    private Playlist playlist;
    private int groupIndex = 0;
    private ArrayList<Channel> list = new ArrayList<Channel>();

    private int idx = 0;
    private int sel = 0;
    private int failCount = 0;
    private int srcIdx = 0;

    private boolean retried = false;
    private boolean surfaceReady = false;
    private boolean listVisible = false;
    private boolean started = false;

    private FrameLayout stage;
    private SurfaceView surface;
    private LinearLayout infoBar;
    private LinearLayout panel;
    private TextView iNum, iName, iGroup, iTime;
    private TextView statusTv, toast, pNow, pHint;
    private LiveLoaderView loader;
    private ListView pList;
    private SectionAdapter secAdapter;
    private final ArrayList<Object> rows = new ArrayList<Object>();
    private final ArrayList<Integer> headerPos = new ArrayList<Integer>();
    private boolean panelVisible = false;

    /* 底部浮层：节目单 / 信号源 / 收藏 */
    private LinearLayout sheet, sTabs, sCards;
    private HorizontalScrollView sScroll;
    private TextView sName, sMeta;
    private final TextView[] sTabViews = new TextView[3];
    private int sTab = 0;
    /** 分类行是否处于“浏览分类”模式（焦点始终留在卡片行，用代码控制） */
    private boolean tabMode;
    /** 面板交互序号：任何一次切分类/开合面板都会 +1，过期的 post 一律作废，避免焦点被抢 */
    private int uiSeq;
    private int sCurCard = -1;
    private boolean sheetVisible = false;
    private long okDownAt = 0L;
    private long sheetOpenedAt = 0L;
    /** 浮层打开后 5 秒没有按键就自动收起，别一直压在画面上 */
    private static final long SHEET_IDLE_MS = 5000L;
    private final Runnable sheetAutoHide = new Runnable() {
        public void run() {
            if (sheetVisible) {
                Log.i("JianYue", "sheet auto-hide (idle 5s)");
                hideSheet();
            }
        }
    };

    private static final class Header {
        final String text;

        Header(String t) {
            text = t;
        }
    }

    private static final class Notice {
        final String text;

        Notice(String t) {
            text = t;
        }
    }

    private static final class SHead {
        final String text;

        SHead(String t) {
            text = t;
        }
    }

    private static final class SProg {
        final String title;
        final String sub;
        final String tag;
        final boolean live;

        SProg(String t, String s, String tag, boolean live) {
            this.title = t;
            this.sub = s;
            this.tag = tag;
            this.live = live;
        }
    }

    private static final class SSrc {
        final int index;
        final String title;
        final String sub;
        final boolean current;

        SSrc(int i, String t, String s, boolean cur) {
            index = i;
            title = t;
            sub = s;
            current = cur;
        }
    }

    private static final class SAct {
        final String title;
        final String sub;

        SAct(String t, String s) {
            title = t;
            sub = s;
        }
    }

    private MediaPlayer mp;
    private String pendingUrl;
    private String originalUrl;

    private final Handler h = new Handler();
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final StringBuilder numberBuf = new StringBuilder();
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.CHINA);
    private Set<String> favSet = new HashSet<String>();

    /* ---------------- 生命周期 ---------------- */

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        CrashLog.install();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        forceTvDensity();
        setContentView(R.layout.player);

        stage = (FrameLayout) findViewById(R.id.stage);
        surface = (SurfaceView) findViewById(R.id.surface);
        surface.getHolder().addCallback(this);
        surface.getHolder().setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
        infoBar = (LinearLayout) findViewById(R.id.info_bar);
        iNum = (TextView) findViewById(R.id.i_num);
        iName = (TextView) findViewById(R.id.i_name);
        iGroup = (TextView) findViewById(R.id.i_group);
        iTime = (TextView) findViewById(R.id.i_time);
        statusTv = (TextView) findViewById(R.id.status);
        loader = (LiveLoaderView) findViewById(R.id.loader);
        toast = (TextView) findViewById(R.id.toast);
        panel = (LinearLayout) findViewById(R.id.panel);
        pList = (ListView) findViewById(R.id.p_list);
        pNow = (TextView) findViewById(R.id.p_now);
        pHint = (TextView) findViewById(R.id.p_hint);
        sheet = (LinearLayout) findViewById(R.id.sheet);
        sTabs = (LinearLayout) findViewById(R.id.s_tabs);
        sTabs.setFocusable(true);
        sTabs.setFocusableInTouchMode(true);
        sCards = (LinearLayout) findViewById(R.id.s_cards);
        sScroll = (HorizontalScrollView) findViewById(R.id.s_scroll);
        sName = (TextView) findViewById(R.id.s_name);
        sMeta = (TextView) findViewById(R.id.s_meta);
        sTabViews[0] = (TextView) findViewById(R.id.s_tab0);
        sTabViews[1] = (TextView) findViewById(R.id.s_tab1);
        sTabViews[2] = (TextView) findViewById(R.id.s_tab2);
        for (int i = 0; i < 3; i++) {
            final int k = i;
            sTabViews[i].setOnFocusChangeListener(new View.OnFocusChangeListener() {
                public void onFocusChange(View v, boolean has) {
                    if (has && sTab != k) {
                        selectTab(k, true);
                    }
                }
            });
            sTabViews[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    selectTab(k, true);
                }
            });
        }
        // 启动直接进播放页，频道列表页不会再被打开，节目单必须在这里触发一次
        Epg.load(this, null);
        Epg.addHook(new Runnable() {
            public void run() {
                if (!sheetVisible) {
                    return;
                }
                Log.i("JianYue", "epg ready, rebuild sheet");
                buildCards();
                sCards.post(new Runnable() {
                    public void run() {
                        focusFirstCard();
                    }
                });
            }
        });
        secAdapter = new SectionAdapter();
        pList.setAdapter(secAdapter);
        pList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int pos, long id) {
                onRowClick(pos);
            }
        });

        playlist = Playlist.get(this);
        boolean fromIntent = getIntent().hasExtra("g") || getIntent().hasExtra("i");
        int pg = MainActivity.prefs(this).getInt("g", 0);
        int pi = MainActivity.prefs(this).getInt("i", 0);
        groupIndex = fromIntent ? getIntent().getIntExtra("g", 0) : pg;
        int want = fromIntent ? getIntent().getIntExtra("i", 0) : pi;
        android.util.Log.i("JianYue", "open at g=" + groupIndex + " i=" + want + " (fromIntent=" + fromIntent + ")");
        loadGroup(groupIndex, want);

        reloadFav();

        play(idx, true);
        if (getIntent().getBooleanExtra("panel", false)) {
            h.postDelayed(new Runnable() {
                public void run() {
                    showPanel();
                }
            }, 1500);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        playing = true;
        reloadFav();
        if (started) {
            play(idx, true);
        }
        started = true;
    }

    @Override
    protected void onStop() {
        playing = false;
        super.onStop();
        h.removeCallbacksAndMessages(null);
        releasePlayer();
        pendingUrl = null;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacksAndMessages(null);
        releasePlayer();
        ex.shutdownNow();
    }

    private void reloadFav() {
        favSet = Fav.all(this);
    }

    private void loadGroup(int g, int wantIdx) {
        int total = playlist.groups().size();
        if (total == 0) {
            return;
        }
        groupIndex = ((g % total) + total) % total;
        list = playlist.channelsOf(groupIndex);
        if (wantIdx < 0) {
            wantIdx = 0;
        }
        idx = wantIdx >= list.size() ? 0 : wantIdx;
        sel = idx;
        if (secAdapter != null) {
            secAdapter.notifyDataSetChanged();
        }
    }


    /* ---------------- Surface ---------------- */

    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (pendingUrl != null) {
            startPrepare(pendingUrl);
        }
    }

    public void surfaceChanged(SurfaceHolder holder, int format, int w, int hh) {
    }

    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        releasePlayer();
    }

    /* ---------------- 播放 ---------------- */

    private final Runnable watchdog = new Runnable() {
        public void run() {
            if (mp != null && mp.isPlaying()) {
                return;
            }
            onFail("连接超时，这个源可能已经不在了");
        }
    };

    private void play(final int i, boolean reset) {
        if (list.isEmpty()) {
            showStatus("没有可用频道");
            return;
        }
        idx = i < 0 ? list.size() - 1 : (i >= list.size() ? 0 : i);
        if (reset) {
            failCount = 0;
            srcIdx = 0;
        }
        retried = false;
        numberBuf.setLength(0);

        final Channel ch = list.get(idx);
        originalUrl = ch.urlAt(srcIdx);
        pendingUrl = null;

        releasePlayer();
        showInfo();
        MainActivity.prefs(this).edit().putInt("g", groupIndex).putInt("i", idx).commit();
        android.util.Log.i("JianYue", "play " + ch.name + " src=" + originalUrl);
        showLoading("正在连接 " + ch.name + " …");
        if (secAdapter != null) {
            secAdapter.notifyDataSetChanged();
        }

        h.removeCallbacks(watchdog);
        h.postDelayed(watchdog, 22000);

        final int my = idx;
        ex.execute(new Runnable() {
            public void run() {
                String u = null;
                try {
                    u = NetUtil.resolve(ch.url);
                } catch (Throwable t) {
                    android.util.Log.e("JianYue", "resolve failed", t);
                }
                android.util.Log.i("JianYue", "resolved=" + u);
                final String resolved = u;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (idx != my || isFinishing()) {
                            return;
                        }
                        if (resolved == null) {
                            onFail("这个频道地址已经失效");
                        } else {
                            pendingUrl = resolved;
                            if (!surfaceReady) {
                                SurfaceHolder sh = surface.getHolder();
                                if (sh.getSurface() != null && sh.getSurface().isValid()) {
                                    surfaceReady = true;
                                    android.util.Log.i("JianYue", "surface valid without callback");
                                }
                            }
                            if (surfaceReady) {
                                startPrepare(resolved);
                            }
                        }
                    }
                });
            }
        });
    }

    private void startPrepare(String url) {
        releasePlayer();
        android.util.Log.i("JianYue", "prepare " + url);
        try {
            mp = new MediaPlayer();
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setDisplay(surface.getHolder());

            Map<String, String> headers = new HashMap<String, String>();
            headers.put("User-Agent", NetUtil.UA);
            mp.setDataSource(this, Uri.parse(url), headers);

            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer p) {
                    h.removeCallbacks(watchdog);
                    failCount = 0;
                    android.util.Log.i("JianYue", "prepared, start");
                    loader.stop();
                    statusTv.setVisibility(View.GONE);
                    try {
                        p.start();
                    } catch (Throwable t) {
                        onFail("启动播放失败");
                    }
                }
            });
            mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                public void onVideoSizeChanged(MediaPlayer p, int w, int hh) {
                    fitVideo(w, hh);
                }
            });
            mp.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                public boolean onInfo(MediaPlayer p, int what, int extra) {
                    if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                        showLoading("缓冲中…");
                    } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                        loader.stop();
                        statusTv.setVisibility(View.GONE);
                    }
                    return false;
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer p, int what, int extra) {
                    onFail("播放出错（" + what + "/" + extra + "）");
                    return true;
                }
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            onFail("打不开这个流");
        }
    }

    private void fitVideo(int vw, int vh) {
        if (vw <= 0 || vh <= 0) {
            return;
        }
        int pw = stage.getWidth();
        int ph = stage.getHeight();
        if (pw <= 0 || ph <= 0) {
            return;
        }
        float va = (float) vw / (float) vh;
        float pa = (float) pw / (float) ph;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (va > pa) {
            lp.width = pw;
            lp.height = (int) (pw / va);
        } else {
            lp.height = ph;
            lp.width = (int) (ph * va);
        }
        lp.gravity = Gravity.CENTER;
        surface.setLayoutParams(lp);
    }

    private void releasePlayer() {
        if (mp == null) {
            return;
        }
        try {
            mp.setOnPreparedListener(null);
            mp.setOnErrorListener(null);
            mp.setOnInfoListener(null);
        } catch (Throwable ignored) {
        }
        try {
            if (mp.isPlaying()) {
                mp.stop();
            }
        } catch (Throwable ignored) {
        }
        try {
            mp.reset();
        } catch (Throwable ignored) {
        }
        try {
            mp.release();
        } catch (Throwable ignored) {
        }
        mp = null;
    }

    private void onFail(String msg) {
        android.util.Log.w("JianYue", "fail: " + msg + " (idx=" + idx + " src=" + srcIdx + " retried=" + retried + ")");
        h.removeCallbacks(watchdog);
        releasePlayer();
        loader.stop();

        if (!retried && originalUrl != null && pendingUrl != null && !originalUrl.equals(pendingUrl)) {
            retried = true;
            pendingUrl = originalUrl;
            showLoading("换用原始地址重试…");
            if (surfaceReady) {
                startPrepare(originalUrl);
            }
            return;
        }

        // 还有备用源就先换源重试，全都失败才跳到下一台
        Channel ch = list.isEmpty() ? null : list.get(idx);
        int n = ch == null ? 1 : ch.sourceCount();
        if (n > 1 && srcIdx + 1 < n) {
            srcIdx++;
            failCount++;
            showStatus(msg + "\n换到备用源 " + (srcIdx + 1) + "/" + n + " 重试…");
            h.postDelayed(new Runnable() {
                public void run() {
                    play(idx, false);
                }
            }, 1500);
            return;
        }

        failCount++;
        if (failCount <= 2) {
            showStatus(msg + "\n3 秒后自动换下一个台…");
            h.postDelayed(new Runnable() {
                public void run() {
                    play(idx + 1, false);
                }
            }, 3000);
        } else {
            showStatus(msg + "\n\n按 OK 呼出频道列表换台，按返回键退出");
        }
    }

    private void showStatus(String text) {
        statusTv.setText(text);
        statusTv.setVisibility(View.VISIBLE);
        loader.stop();
    }

    private void showLoading(String text) {
        statusTv.setText(text);
        statusTv.setVisibility(View.VISIBLE);
        loader.start();
    }

    /* ---------------- 轻提示 ---------------- */

    private final Runnable disarmExit = new Runnable() {
        public void run() {
            exitArmed = false;
        }
    };

    private final Runnable hideToast = new Runnable() {
        public void run() {
            if (toast != null) {
                toast.setVisibility(View.GONE);
            }
        }
    };

    private void showToast(String text) {
        if (toast == null) {
            return;
        }
        toast.setText(text);
        toast.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideToast);
        h.postDelayed(hideToast, 2500);
    }

    /* ---------------- 底部信息条 ---------------- */

    private final Runnable hideInfo = new Runnable() {
        public void run() {
            if (!listVisible) {
                infoBar.setVisibility(View.GONE);
            }
        }
    };

    private void showInfo() {
        if (list.isEmpty()) {
            return;
        }
        Channel c = list.get(idx);
        iNum.setText(String.valueOf(idx + 1));
        iName.setText(c.name);
        int n = c.sourceCount();
        iGroup.setText(n > 1 ? c.group + " · 源 " + (srcIdx + 1) + "/" + n : c.group);
        iTime.setText(fmt.format(new Date()));
        infoBar.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideInfo);
        h.postDelayed(hideInfo, 3500);
    }

    /* ---------------- 频道列表 ---------------- */

    private void showPanel() {
        panelVisible = true;
        reloadFav();
        buildRows();
        secAdapter.notifyDataSetChanged();
        pNow.setText("正在播放 " + list.get(idx).name);
        panel.setVisibility(View.VISIBLE);
        infoBar.setVisibility(View.GONE);
        h.removeCallbacks(hideInfo);
        final int target = posOfPlaying();
        pList.post(new Runnable() {
            public void run() {
                pList.requestFocus();
                pList.setSelection(target);
                Log.i("JianYue", "panel rows=" + rows.size() + " sections=" + headerPos.size()
                        + " list=" + pList.getWidth() + "x" + pList.getHeight()
                        + " sel=" + pList.getSelectedItemPosition());
            }
        });
    }

    private void hidePanel() {
        panelVisible = false;
        panel.setVisibility(View.GONE);
        showInfo();
    }

    /** 拼出「分类标题 + 该分类所有台」的一列数据 */
    private void buildRows() {
        rows.clear();
        headerPos.clear();

        ArrayList<Channel> fav = Fav.list(this, playlist);
        headerPos.add(rows.size());
        rows.add(new Header("收藏    " + fav.size() + " 台"));
        if (fav.isEmpty()) {
            rows.add(new Notice("还没有收藏：在频道上长按 OK，或按遥控器菜单键"));
        } else {
            rows.addAll(fav);
        }

        for (int g = 0; g < playlist.groups().size(); g++) {
            ArrayList<Channel> l = playlist.channelsOf(g);
            headerPos.add(rows.size());
            rows.add(new Header(playlist.groups().get(g) + "    " + l.size() + " 台"));
            rows.addAll(l);
        }
    }

    private int posOfPlaying() {
        if (list.isEmpty()) {
            return 0;
        }
        Channel cur = list.get(idx);
        for (int k = 0; k < rows.size(); k++) {
            Object o = rows.get(k);
            if (o instanceof Channel) {
                Channel c = (Channel) o;
                if (c.group.equals(cur.group) && c.name.equals(cur.name)) {
                    return k;
                }
            }
        }
        return 0;
    }

    /** 左右键：跳到相邻分类的标题行 */
    private void jumpSection(int dir) {
        if (headerPos.isEmpty()) {
            return;
        }
        int sel = pList.getSelectedItemPosition();
        if (sel < 0) {
            sel = 0;
        }
        int cur = 0;
        for (int k = 0; k < headerPos.size(); k++) {
            if (headerPos.get(k) <= sel) {
                cur = k;
            }
        }
        int nx = cur + dir;
        if (nx < 0) {
            nx = headerPos.size() - 1;
        }
        if (nx >= headerPos.size()) {
            nx = 0;
        }
        pList.setSelection(headerPos.get(nx));
    }

    private void onRowClick(int pos) {
        if (pos < 0 || pos >= rows.size()) {
            return;
        }
        Object o = rows.get(pos);
        if (o instanceof Channel) {
            playChannel((Channel) o);
            return;
        }
        // 点标题行：把焦点推进到它下面的第一台
        for (int k = pos + 1; k < rows.size(); k++) {
            if (rows.get(k) instanceof Channel) {
                pList.setSelection(k);
                break;
            }
        }
    }

    /** 从选台列表里播某台：换回它本来的分类与序号再播 */
    private void playChannel(Channel c) {
        int g = playlist.groups().indexOf(c.group);
        if (g < 0) {
            g = 0;
        }
        ArrayList<Channel> gl = playlist.channelsOf(g);
        int i = 0;
        for (int k = 0; k < gl.size(); k++) {
            if (gl.get(k).name.equals(c.name)) {
                i = k;
                break;
            }
        }
        loadGroup(g, i);
        hidePanel();
        play(idx, true);
    }

    private boolean exitArmed = false;

    /** 遥控器调音量后记下当前档位，供下次开机还原 */
    private void saveVolume() {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            int cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            getSharedPreferences("tv_live_vol", MODE_PRIVATE).edit()
                    .putInt("want", cur).commit();
            android.util.Log.i("JianYue", "volume saved " + cur);
        } catch (Throwable ignored) {
        }
    }

    private void switchSource() {
        if (list.isEmpty()) {
            return;
        }
        Channel c = list.get(idx);
        int n = c.sourceCount();
        if (n <= 1) {
            showToast("这个台只有 1 个源，正在重连");
            play(idx, true);
            return;
        }
        srcIdx = (srcIdx + 1) % n;
        showToast("已切换到源 " + (srcIdx + 1) + "/" + n);
        play(idx, false);
    }

    /* ---------------- 分类切换 ---------------- */

    private void switchGroup(int delta) {
        int total = playlist.groups().size();
        if (total <= 1) {
            return;
        }
        int g = ((groupIndex + delta) % total + total) % total;
        loadGroup(g, idx);
        play(idx, true);
        showInfo();
    }

    /* ---------------- 播放信息浮层 ---------------- */

    private void showSheet() {
        if (list.isEmpty()) {
            return;
        }
        reloadFav();
        sTab = 0;
        Channel c = list.get(idx);
        int n = c.sourceCount();
        sName.setText(c.name);
        sMeta.setText(n > 1 ? c.group + " · 源 " + (srcIdx + 1) + "/" + n : c.group);

        sheetVisible = true;
        sheetOpenedAt = android.os.SystemClock.uptimeMillis();
        infoBar.setVisibility(View.GONE);
        h.removeCallbacks(hideInfo);
        sheet.setTranslationY(0f);
        sheet.setVisibility(View.VISIBLE);
        resetSheetTimer();

        // 打开即：焦点在分类行（左右直接换分类），下面的列表先定位到当前内容
        tabMode = true;
        updateTabs();
        buildCards();
        setCardsFocusable(false);
        sTabs.requestFocus();
        scrollToCurrent();
        final int seq = ++uiSeq;

        // 4.3 上 translate 属性动画不可靠（会把面板停在屏幕外），改用透明度动画
        sheet.clearAnimation();
        android.view.animation.AlphaAnimation ain =
                new android.view.animation.AlphaAnimation(0f, 1f);
        ain.setDuration(160);
        sheet.startAnimation(ain);

        sCards.post(new Runnable() {
            public void run() {
                if (seq != uiSeq) {
                    return;
                }
                if (tabMode) {
                    setCardsFocusable(false);
                    sTabs.requestFocus();
                    scrollToCurrent();
                }
                Log.i("JianYue", "sheet tab=" + sTab + " cards=" + sCards.getChildCount()
                        + " tabMode=" + tabMode + " h=" + sheet.getHeight()
                        + " vis=" + sheet.getVisibility());
            }
        });
    }

    private void resetSheetTimer() {
        h.removeCallbacks(sheetAutoHide);
        if (sheetVisible) {
            h.postDelayed(sheetAutoHide, SHEET_IDLE_MS);
        }
    }

    private void hideSheet() {
        if (!sheetVisible) {
            return;
        }
        Log.i("JianYue", "hide sheet from " + android.util.Log.getStackTraceString(new Throwable())
                .split("\n")[1].trim());
        sheetVisible = false;
        h.removeCallbacks(sheetAutoHide);
        sCards.clearFocus();
        sTabs.clearFocus();
        sheet.clearAnimation();
        android.view.animation.AlphaAnimation aout =
                new android.view.animation.AlphaAnimation(1f, 0f);
        aout.setDuration(120);
        aout.setAnimationListener(new android.view.animation.Animation.AnimationListener() {
            public void onAnimationStart(android.view.animation.Animation a) { }
            public void onAnimationRepeat(android.view.animation.Animation a) { }
            public void onAnimationEnd(android.view.animation.Animation a) {
                if (!sheetVisible) {
                    sheet.setVisibility(View.GONE);
                }
                sheet.setTranslationY(0f);
            }
        });
        sheet.startAnimation(aout);
        showInfo();
    }

    /* ---------------- 浮层：顶部分类 + 横向卡片 ---------------- */

    private void updateTabs() {
        for (int i = 0; i < 3; i++) {
            sTabViews[i].setSelected(i == sTab);
            // 焦点在分类行时，当前标签加一圈更亮的边框，明确“左右是在切分类”
            sTabViews[i].setActivated(tabMode && i == sTab);
        }
    }

    /** 切分类：列表立刻重建；enterCards=true 时才把焦点放进列表 */
    private void selectTab(int t, final boolean enterCards) {
        if (t < 0 || t > 2) {
            return;
        }
        sTab = t;
        tabMode = !enterCards;
        updateTabs();
        buildCards();
        setCardsFocusable(enterCards);
        final int seq = ++uiSeq;
        if (enterCards) {
            sCards.post(new Runnable() {
                public void run() {
                    if (seq != uiSeq || tabMode) {
                        return;   // 期间又切了分类/关了面板，这次进列表作废
                    }
                    focusTabCard();
                }
            });
        } else {
            // 仍在分类行上：重建后把焦点锚回分类行，并先把列表滚到“当前内容”给用户看
            sTabs.requestFocus();
            scrollToCurrent();
        }
        Log.i("JianYue", "sheet tab -> " + t + " cards=" + sCards.getChildCount()
                + " tabMode=" + tabMode);
    }

    /** 分类浏览时卡片只做视觉预览，一律不可聚焦：按键全交给分类行，焦点不会被列表抢走 */
    private void setCardsFocusable(boolean on) {
        for (int i = 0; i < sCards.getChildCount(); i++) {
            View v = sCards.getChildAt(i);
            v.setFocusable(on);
            v.setFocusableInTouchMode(on);
        }
    }

    /** 三个标签本身不参与焦点：焦点只落在分类行容器或卡片上，切换全靠按键代码 */
    private void setTabFocusable(boolean on) {
        for (int i = 0; i < 3; i++) {
            sTabViews[i].setFocusable(false);
            sTabViews[i].setFocusableInTouchMode(false);
        }
    }

    /** 卡片行内左右移动一格；到头就停住，绝不把焦点交给上面的分类行 */
    private void moveCard(int dir) {
        moveFrom(getCurrentFocus(), dir);
    }

    /**
     * 从指定卡片往 dir 方向走一格。
     *
     * 只认「卡片在 sCards 里的下标 ± 1」，不依赖框架的几何焦点搜索 —— 在 4.3 和 11 上，
     * 卡片多到超出屏幕、且部分卡片被 ScrollView 裁掉时，默认焦点搜索会挑到隔好几张的卡片，
     * 表现就是「按一次右，焦点却跑到第三个上去」。
     */
    private void moveFrom(View cur, int dir) {
        int total = sCards.getChildCount();
        if (total == 0) {
            return;
        }
        int k = -1;
        for (int i = 0; i < total; i++) {
            if (sCards.getChildAt(i) == cur) {
                k = i;
                break;
            }
        }
        if (k < 0) {
            k = currentCardIndex() - dir;   // 下一格正好落到“当前内容”
        }
        int nxt = k + dir;
        Log.i("JianYue", "moveCard dir=" + dir + " from=" + k + "/" + total
                + " cur=" + (cur == null ? "null" : cur.getClass().getSimpleName()));
        if (nxt < 0 || nxt >= total) {
            if (sTab != 2) {
                return;                          // 节目单 / 视频源：到头就停
            }
            nxt = (nxt + total) % total;         // 全部频道：首尾相接，循环走
        }
        final View v = sCards.getChildAt(nxt);
        v.requestFocus();
        sScroll.post(new Runnable() {
            public void run() {
                scrollCardIntoView(v);
            }
        });
    }

    /** 每张卡片自己吃下左右键：不管在哪个系统版本上，都按数组下标走，跳不过去也乱不了 */
    private void bindCardKeys(View v) {
        v.setOnKeyListener(new View.OnKeyListener() {
            public boolean onKey(View x, int code, KeyEvent e) {
                if (!tabMode
                        && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    if (e.getAction() == KeyEvent.ACTION_DOWN) {
                        moveFrom(x, code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                    }
                    return true;   // 抬起也吞掉，别让框架的焦点搜索再插一脚
                }
                return false;
            }
        });
    }

    /** 给相邻卡片写死 nextFocus 关系，框架搜索也只能一格一格走 */
    private void wireCardFocus() {
        int n = sCards.getChildCount();
        for (int i = 0; i < n; i++) {
            View v = sCards.getChildAt(i);
            if (v.getId() == View.NO_ID) {
                v.setId(View.generateViewId());
            }
            v.setNextFocusLeftId(i > 0 ? sCards.getChildAt(i - 1).getId() : v.getId());
            v.setNextFocusRightId(i + 1 < n ? sCards.getChildAt(i + 1).getId() : v.getId());
        }
    }

    /** 定位到当前：节目单→正在播那档，视频源→正在使用的源，全部频道→正在播的台 */
    /** 把列表滚到当前内容（不抢焦点，供分类行浏览时预览） */
    private void scrollToCurrent() {
        final View target = sCards.getChildAt(currentCardIndex());
        sScroll.post(new Runnable() {
            public void run() {
                if (target != null) {
                    scrollCardIntoView(target);
                }
            }
        });
    }

    /** 当前分类下“正在播/正在用”的那张卡片序号 */
    private int currentCardIndex() {
        int total = sCards.getChildCount();
        if (total == 0) {
            return 0;
        }
        if (sTab == 1) {
            return srcIdx >= 0 && srcIdx < total ? srcIdx : 0;
        }
        if (sTab == 2) {
            int k = flatIndex();
            return (k < 0 || k >= total) ? 0 : k;
        }
        return sCurCard >= 0 && sCurCard < total ? sCurCard : firstNotPast(total);
    }

    private void focusTabCard() {
        tabMode = false;
        updateTabs();
        setTabFocusable(false);
        setCardsFocusable(true);
        int tab = sTab;
        int total = sCards.getChildCount();
        if (total == 0) {
            return;
        }
        int k = currentCardIndex();
        final View v = sCards.getChildAt(k);
        v.requestFocus();
        sScroll.post(new Runnable() {
            public void run() {
                scrollCardIntoView(v);
            }
        });
        Log.i("JianYue", "focus tab " + tab + " card " + k + "/" + total
                + " focused=" + v.isFocused());
    }

    /** 当前频道在「全部频道」平铺列表里的序号 */
    private int flatIndex() {
        try {
            List<String> gs = playlist.groups();
            int n = 0;
            for (int g = 0; g < gs.size(); g++) {
                if (g == groupIndex) {
                    return n + idx;
                }
                n += playlist.channelsOf(g).size();
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 节目单没有“正在播”时的兜底：第一条还没播完的节目 */
    private int firstNotPast(int total) {
        for (int i = 0; i < total; i++) {
            View v = sCards.getChildAt(i);
            Object tag = v.getTag();
            if (tag instanceof Long && ((Long) tag) > System.currentTimeMillis()) {
                return i;
            }
        }
        return 0;
    }

    private void focusFirstCard() {
        focusTabCard();
    }

    private void buildCards() {
        sCards.removeAllViews();
        sCurCard = -1;
        if (list.isEmpty()) {
            return;
        }
        Channel c = list.get(idx);

        if (sTab == 0) {
            // 节目单：当天全部节目，正在播高亮，已播的压暗
            long now = System.currentTimeMillis();
            ArrayList<Epg.Prog> day = Epg.day(c);
            if (day == null || day.isEmpty()) {
                addCard("暂无节目单", Epg.hasData() ? "该频道今天没有节目数据" : "节目单正在加载…",
                        null, false, false, null);
            } else {
                for (int i = 0; i < day.size(); i++) {
                    Epg.Prog pr = day.get(i);
                    boolean live = pr.start <= now && pr.stop > now;
                    boolean past = pr.stop <= now;
                    String span = fmt.format(new Date(pr.start)) + "-" + fmt.format(new Date(pr.stop));
                    addCard(pr.title, span, live ? "正在播" : (past ? "已播" : null),
                            live, past, pr);
                    if (live) {
                        sCurCard = sCards.getChildCount() - 1;
                    }
                }
                if (sCurCard < 0) {
                    // EPG 在“现在”这一段没有数据：插一张「现在」锚点卡，
                    // 保证节目单永远能定位到此刻，而不是滑到某个未来节目上
                    int at = 0;
                    for (int i = 0; i < day.size(); i++) {
                        if (day.get(i).start <= now) {
                            at = i + 1;
                        }
                    }
                    addCardAt(at, "现在 " + fmt.format(new Date(now)), "此刻暂无节目单数据", "现在",
                            true, false, null);
                    sCurCard = at;
                }
            }
        } else if (sTab == 1) {
            int n = c.sourceCount();
            for (int i = 0; i < n; i++) {
                String host = hostOf(c.urlAt(i));
                addCard("源 " + (i + 1), host, i == srcIdx ? "当前" : null, i == srcIdx, false,
                        new SSrc(i, "源 " + (i + 1), host, i == srcIdx));
            }
        } else {
            // 全部频道：按分类顺序平铺成一行，左右滑动切换，当前台高亮
            List<String> gs = playlist.groups();
            for (int g = 0; g < gs.size(); g++) {
                ArrayList<Channel> gl = playlist.channelsOf(g);
                for (int i = 0; i < gl.size(); i++) {
                    Channel ch = gl.get(i);
                    boolean here = (g == groupIndex && i == idx);
                    Epg.Item it = Epg.get(ch);
                    addChannelCard(ch, here, it == null ? null : it.title);
                    if (here) {
                        sCurCard = sCards.getChildCount() - 1;
                    }
                }
            }
        }
        wireCardFocus();
        setCardsFocusable(!tabMode);
    }

    private void addCard(String title, String sub, String tag, boolean accent, boolean dim,
                         final Object payload) {
        sCards.addView(makeCard(title, sub, tag, accent, dim, payload));
    }

    private void addCardAt(int index, String title, String sub, String tag, boolean accent,
                           boolean dim, final Object payload) {
        sCards.addView(makeCard(title, sub, tag, accent, dim, payload),
                Math.max(0, Math.min(index, sCards.getChildCount())));
    }

    private View makeCard(String title, String sub, String tag, boolean accent, boolean dim,
                          final Object payload) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(12), dp(8), dp(12), dp(8));
        v.setBackgroundResource(R.drawable.sheet_card_sel);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(186), dp(74));
        lp.rightMargin = dp(10);
        v.setLayoutParams(lp);
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);

        if (tag != null) {
            TextView tg = new TextView(this);
            tg.setText(tag);
            tg.setTextColor(getResources().getColor(R.color.accent));
            tg.setTextSize(9);
            tg.setSingleLine(true);
            v.addView(tg);
        }

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(getResources().getColor(accent ? R.color.accent
                : (dim ? R.color.dim : R.color.text)));
        t1.setTextSize(14);
        t1.setTypeface(null, android.graphics.Typeface.BOLD);
        t1.setMaxLines(1);
        t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t1.setPadding(0, tag != null ? dp(3) : 0, 0, 0);
        v.addView(t1);

        v.addView(new View(this), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView t2 = new TextView(this);
        t2.setText(sub);
        t2.setTextColor(getResources().getColor(R.color.dim));
        t2.setTextSize(10);
        t2.setMaxLines(1);
        t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.addView(t2);

        v.setTag(Long.valueOf(payload instanceof Epg.Prog ? ((Epg.Prog) payload).stop : 0L));
        v.setOnClickListener(new View.OnClickListener() {
            public void onClick(View x) {
                onCardClick(payload);
            }
        });
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View x, boolean has) {
                if (has) {
                    scrollCardIntoView(x);
                }
            }
        });
        bindCardKeys(v);
        return v;
    }

    /** 「全部频道」卡片：台标 + 台名 + 当前节目 */
    private void addChannelCard(final Channel c, boolean here, String prog) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(10), dp(8), dp(10), dp(8));
        v.setBackgroundResource(R.drawable.sheet_card_sel);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(196), dp(74));
        lp.rightMargin = dp(10);
        v.setLayoutParams(lp);
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);

        // 台标
        Bitmap bm = Logos.get(this, c.name);
        if (bm != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bm);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(34), dp(34));
            ip.rightMargin = dp(9);
            iv.setLayoutParams(ip);
            if (Logos.isDark(this, c.name)) {
                iv.setBackgroundResource(R.drawable.logo_plate);
                int pad = dp(3);
                iv.setPadding(pad, pad, pad, pad);
            }
            v.addView(iv);
        } else {
            TextView ini = new TextView(this);
            ini.setText(c.name.replace("CCTV", "").replace("cctv", ""));
            ini.setTextColor(getResources().getColor(R.color.dim));
            ini.setTextSize(13);
            ini.setGravity(Gravity.CENTER);
            ini.setSingleLine(true);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(34), dp(34));
            ip.rightMargin = dp(9);
            ini.setLayoutParams(ip);
            ini.setBackgroundResource(R.drawable.sheet_card);
            v.addView(ini);
        }

        // 台名 + 当前节目
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t1 = new TextView(this);
        t1.setText(here ? c.name : c.name);
        t1.setTextColor(getResources().getColor(here ? R.color.accent : R.color.text));
        t1.setTextSize(13);
        t1.setTypeface(null, android.graphics.Typeface.BOLD);
        t1.setSingleLine(true);
        t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(here ? "正在播 · " + (prog == null ? "暂无节目单" : prog)
                : (prog == null ? "暂无节目单" : prog));
        t2.setTextColor(getResources().getColor(here ? R.color.accent : R.color.dim));
        t2.setTextSize(10);
        t2.setSingleLine(true);
        t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t2.setPadding(0, dp(3), 0, 0);
        col.addView(t2);

        v.addView(col);

        v.setTag(Long.valueOf(0L));
        v.setOnClickListener(new View.OnClickListener() {
            public void onClick(View x) {
                onCardClick(c);
            }
        });
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View x, boolean has) {
                if (has) {
                    scrollCardIntoView(x);
                }
            }
        });
        bindCardKeys(v);
        sCards.addView(v);
    }

    /** 每发起一次新的滚动就自增，旧的动画帧见到序号变了就自己退出，避免多个动画互相拉扯 */
    private int scrollSeq;

    /**
     * 把卡片滚进视野。
     *
     * 原来是每张卡片都 smoothScrollTo(card.left - 20dp)：一来已经完整可见的卡片也要被顶到左边距，
     * 整条列表跟着左右晃；二来连续按键时上一次平滑滚动没走完就被覆盖，画面一顿一顿。
     * 现在：完整可见就不动；真要动才做一次 90~200ms 的 cubic ease-out；跨屏就直接跳位，不做长动画。
     */
    private void scrollCardIntoView(View v) {
        if (v == null) {
            return;
        }
        int width = sScroll.getWidth();
        if (width <= 0) {
            return;
        }
        int pad = dp(24);
        int cur = sScroll.getScrollX();
        int left = v.getLeft();
        int right = v.getRight();
        if (left >= cur + pad && right <= cur + width - pad) {
            return;   // 整张卡片已经在视野内，不动，避免整条列表无谓晃动
        }
        int dst;
        if (Math.abs(cur - left) > width) {
            // 距离很远（通常是刚从分类行跳到当前内容）：贴到左侧留白，右边才有"后面还有什么"的信息
            dst = (left >= cur) ? left - pad : right - width + pad;
        } else if (right > cur + width - pad) {
            dst = right - width + pad;        // 往右走：只滚一张卡的量，卡片停在右侧留白处
        } else {
            dst = left - pad;                 // 往左走：只滚一张卡的量，卡片停在左侧留白处
        }
        int max = Math.max(0, sCards.getWidth() - width);
        if (dst < 0) {
            dst = 0;
        }
        if (dst > max) {
            dst = max;
        }
        scrollToX(dst);
    }

    private void scrollToX(final int dst) {
        final int from = sScroll.getScrollX();
        if (from == dst) {
            return;
        }
        final int seq = ++scrollSeq;
        int width = Math.max(1, sScroll.getWidth());
        if (Math.abs(dst - from) > width * 2) {
            sScroll.scrollTo(dst, 0);        // 跨屏归位（切分类时）：直接跳，别做跨越整屏的动画
            return;
        }
        final long start = android.os.SystemClock.uptimeMillis();
        final int dist = Math.abs(dst - from);
        final long dur = Math.min(200L, 90L + dist / 4);
        h.post(new Runnable() {
            public void run() {
                if (seq != scrollSeq) {
                    return;
                }
                float t = (android.os.SystemClock.uptimeMillis() - start) / (float) dur;
                if (t >= 1f) {
                    sScroll.scrollTo(dst, 0);
                    return;
                }
                float e = 1f - (1f - t) * (1f - t) * (1f - t);   // cubic ease-out
                sScroll.scrollTo(Math.round(from + (dst - from) * e), 0);
                h.postDelayed(this, 16);
            }
        });
    }

    private void onCardClick(Object o) {
        if (o == null) {
            return;
        }
        if (android.os.SystemClock.uptimeMillis() - sheetOpenedAt < 250) {
            Log.i("JianYue", "card click ignored (too soon)");
            return;
        }
        if (o instanceof SSrc) {
            SSrc r = (SSrc) o;
            if (r.index == srcIdx) {
                showToast("正在使用源 " + (r.index + 1));
                return;
            }
            srcIdx = r.index;
            int n = list.get(idx).sourceCount();
            showToast("已切换到源 " + (srcIdx + 1) + "/" + n);
            hideSheet();
            play(idx, false);
            return;
        }
        if (o instanceof Channel) {
            Channel c = (Channel) o;
            hideSheet();
            playChannel(c);
            return;
        }
        if (o instanceof SAct) {
            if ("全部频道".equals(((SAct) o).title)) {
                hideSheet();
                startActivity(new Intent(this, MainActivity.class));
            }
        }
    }

    private static String hostOf(String u) {
        try {
            int a = u.indexOf("://");
            String t = a >= 0 ? u.substring(a + 3) : u;
            int b = t.indexOf('/');
            if (b >= 0) {
                t = t.substring(0, b);
            }
            int at = t.indexOf('@');
            if (at >= 0) {
                t = t.substring(at + 1);
            }
            return t.length() > 40 ? t.substring(0, 40) : t;
        } catch (Throwable t) {
            return "";
        }
    }

    /* ---------------- 按键 ---------------- */

    /** 播放页收藏：菜单键或数字 0。放在 dispatchKeyEvent 里，避免被窗口层拦掉。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        int code = ev.getKeyCode();

        if (sheetVisible && ev.getAction() == KeyEvent.ACTION_DOWN) {
            resetSheetTimer();   // 有操作就重新数 5 秒
        }

        if (sheetVisible && sheet.getVisibility() != View.VISIBLE) {
            Log.i("JianYue", "sheet state reset (ghost)");
            sheetVisible = false;
            sCards.clearFocus();
            sTabs.clearFocus();
            sheet.setTranslationY(0f);
        }

        // OK 键统一在这里处理：按下只记时间，抬起才判定
        // —— 避免遥控器连发重复事件把「开浮层」当成「点浮层里的行」
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (sheetVisible || panelVisible) {
                return super.dispatchKeyEvent(ev);
            }
            if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                if (ev.getRepeatCount() == 0) {
                    okDownAt = android.os.SystemClock.uptimeMillis();
                }
                return true;
            }
            if (ev.getAction() == KeyEvent.ACTION_UP) {
                long held = android.os.SystemClock.uptimeMillis() - okDownAt;
                Log.i("JianYue", "ok up held=" + held + "ms");
                if (held >= 700) {
                    switchSource();
                } else {
                    showSheet();
                }
                return true;
            }
        }

        if (ev.getAction() == KeyEvent.ACTION_UP
                && (code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE)) {
            h.postDelayed(new Runnable() {
                public void run() {
                    saveVolume();
                }
            }, 400);
        }
        if ((code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_0)
                && ev.getAction() == KeyEvent.ACTION_UP) {
            toggleFavCurrent();
            return true;
        }
        return super.dispatchKeyEvent(ev);
    }

    private void toggleFavCurrent() {
        // 面板展开时收藏"高亮的那台"，否则收藏"正在播放的那台"
        Channel c = null;
        if (panelVisible) {
            int pos = pList.getSelectedItemPosition();
            if (pos >= 0 && pos < rows.size() && rows.get(pos) instanceof Channel) {
                c = (Channel) rows.get(pos);
            }
        }
        if (c == null && !list.isEmpty()) {
            c = list.get(idx);
        }
        if (c == null) {
            return;
        }
        boolean now = Fav.toggle(this, c);
        Log.i("JianYue", "fav toggle(player) " + c.name + " -> " + now);
        showToast(now ? "已收藏 " + c.name : "已取消收藏 " + c.name);
        reloadFav();
        if (panelVisible) {
            int keep = pList.getSelectedItemPosition();
            buildRows();
            secAdapter.notifyDataSetChanged();
            if (keep >= 0 && keep < rows.size()) {
                pList.setSelection(keep);
            }
        } else if (secAdapter != null) {
            secAdapter.notifyDataSetChanged();
        }
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent ev) {
        if (code == KeyEvent.KEYCODE_BACK) {
            if (sheetVisible) {
                hideSheet();
                return true;
            }
            if (panelVisible) {
                hidePanel();
                return true;
            }
            if (exitArmed) {
                finish();
                return true;
            }
            exitArmed = true;
            showToast("再按一次返回键退出");
            h.removeCallbacks(disarmExit);
            h.postDelayed(disarmExit, 2000);
            return true;
        }

        // 浮层展开时：默认焦点在卡片行，左右在列表里滑；按「上」进入分类浏览
        if (sheetVisible) {
            if (tabMode) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    selectTab((sTab + 2) % 3, false);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    selectTab((sTab + 1) % 3, false);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN
                        || code == KeyEvent.KEYCODE_DPAD_CENTER
                        || code == KeyEvent.KEYCODE_ENTER) {
                    selectTab(sTab, true);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    return true;
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP) {
                tabMode = true;
                uiSeq++;
                updateTabs();
                setCardsFocusable(false);
                sTabs.requestFocus();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                moveCard(-1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                moveCard(1);
                return true;
            }
            return super.onKeyDown(code, ev);
        }

        // 面板展开时：上下/OK 交给列表自己处理，左右用来跳分类
        if (panelVisible) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                jumpSection(code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                return true;
            }
            return super.onKeyDown(code, ev);
        }

        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
            play(code == KeyEvent.KEYCODE_DPAD_UP ? idx - 1 : idx + 1, true);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            switchGroup(-1);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            switchGroup(1);
            return true;
        }
        int d = digit(code);
        if (d >= 0) {
            if (numberBuf.length() >= 3) {
                numberBuf.setLength(0);
            }
            numberBuf.append(d);
            h.removeCallbacks(jump);
            h.postDelayed(jump, 1200);
            showInfo();
            return true;
        }
        return super.onKeyDown(code, ev);
    }

    private final Runnable jump = new Runnable() {
        public void run() {
            try {
                int n = Integer.parseInt(numberBuf.toString());
                numberBuf.setLength(0);
                if (n >= 1 && n <= list.size()) {
                    play(n - 1, true);
                }
            } catch (Throwable ignored) {
            }
        }
    };

    private static int digit(int code) {
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            return code - KeyEvent.KEYCODE_0;
        }
        return -1;
    }

    /* ---------------- 列表适配 ---------------- */

    private class SectionAdapter extends BaseAdapter {
        public int getCount() {
            return rows.size();
        }

        public Object getItem(int p) {
            return rows.get(p);
        }

        public long getItemId(int p) {
            return p;
        }

        public View getView(int p, View convert, ViewGroup parent) {
            TextView t = convert instanceof TextView ? (TextView) convert : new TextView(PlayerActivity.this);
            Object o = rows.get(p);
            if (o instanceof Header) {
                String full = ((Header) o).text;
                String name = full;
                String cnt = "";
                int sp = full.indexOf("    ");
                if (sp > 0) {
                    name = full.substring(0, sp);
                    cnt = full.substring(sp + 4).trim();
                }
                SpannableString ss = new SpannableString("▍ " + name + (cnt.length() > 0 ? "   " + cnt : ""));
                ss.setSpan(new ForegroundColorSpan(0xFF3DA5FF), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                int nEnd = 2 + name.length();
                ss.setSpan(new ForegroundColorSpan(0xFFF2F6FC), 2, nEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 2, nEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new RelativeSizeSpan(0.72f), nEnd, ss.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new ForegroundColorSpan(0xFF7E8797), nEnd, ss.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                t.setText(ss);
                t.setTextSize(22);
                t.setSingleLine(true);
                t.setPadding(dp(14), dp(14), dp(14), dp(6));
                t.setBackgroundColor(0x00000000);
            } else if (o instanceof Notice) {
                t.setText(((Notice) o).text);
                t.setTextSize(14);
                t.setTextColor(0xFF6F7A8A);
                t.setSingleLine(true);
                t.setPadding(dp(30), dp(8), dp(16), dp(8));
                t.setBackgroundColor(0x00000000);
            } else {
                Channel c = (Channel) o;
                boolean fav = favSet.contains(Fav.key(c));
                boolean playing = !list.isEmpty() && c.group.equals(list.get(idx).group)
                        && c.name.equals(list.get(idx).name);
                String prefix = playing ? "● " : (fav ? "★ " : "");
                t.setText(prefix + c.name);
                t.setTextSize(18);
                t.setTextColor(playing ? 0xFF3DA5FF : 0xFFDCE3ED);
                t.setSingleLine(true);
                t.setPadding(dp(30), dp(9), dp(16), dp(9));
                t.setBackgroundColor(0x00000000);
            }
            return t;
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 电视实际 density 不确定：统一按 1080p 电视的 320dpi（960dp 视口）渲染 */
    private void forceTvDensity() {
        try {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            if (dm.density < 1.6f) {
                Configuration cfg = new Configuration(getResources().getConfiguration());
                cfg.densityDpi = 320;
                dm.densityDpi = 320;
                dm.density = 2.0f;
                dm.scaledDensity = 2.0f;
                dm.xdpi = 320;
                dm.ydpi = 320;
                getResources().updateConfiguration(cfg, dm);
            }
        } catch (Throwable ignored) {
        }
    }
}
