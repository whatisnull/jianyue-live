package com.wang.tv.live;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.view.Surface;
import android.view.TextureView;
import android.widget.AbsListView;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.GridView;
import android.widget.ListView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 首页：左侧分类（第一个是收藏）、右侧频道墙。无广告、无登录、无推荐流。
 * 长按 OK 收藏/取消收藏；收藏分类里就是所有收藏过的台。
 */
public class MainActivity extends Activity {

    static final String PREF = "tv_live";
    private static final String G_FAV = "收藏";
    private static final String EMPTY_TIP = "收藏夹还是空的：在频道上长按 OK 就能收藏";
    private static final String MSG_FAV = "已收藏 ";
    private static final String MSG_UNFAV = "已取消收藏 ";

    private ListView groupList;
    private GridView grid;
    private FocusRingView ring;
    private boolean scrollingGrid = false;
    private TextView clock;
    private TextView verTv;
    private TextView hint;
    private String hintDefault = "";
    private boolean exitArmed = false;
    private boolean okHeld = false;
    private boolean okLongFired = false;
    private final Runnable okLong = new Runnable() {
        public void run() {
            if (okHeld) {
                okLongFired = true;
                toggleFav(grid.getSelectedItemPosition());
            }
        }
    };

    private Playlist playlist;
    private final List<String> groups = new ArrayList<String>();
    private ArrayList<Channel> current = new ArrayList<Channel>();
    private ArrayList<Channel> favList = new ArrayList<Channel>();
    private Set<String> favSet = new HashSet<String>();
    private int groupIndex = 0;

    private GroupAdapter groupAdapter;
    private ChannelAdapter channelAdapter;

    /* ---- 焦点卡片实时预览 ---- */
    private MediaPlayer pm;
    private Surface pSurface;
    private TextureView pView;
    private int pPos = -1;
    private final java.util.HashMap<String, String> pUrlCache = new java.util.HashMap<String, String>();
    private final java.util.concurrent.ExecutorService ex =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Runnable pStart = new Runnable() {
        public void run() {
            beginPreview();
        }
    };
    private final Runnable pStop = new Runnable() {
        public void run() {
            stopPreview();
        }
    };

    private final Handler h = new Handler();
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.CHINA);

    private final Runnable ticker = new Runnable() {
        public void run() {
            if (clock != null) {
                clock.setText(fmt.format(new Date()));
            }
            h.postDelayed(this, 30000);
        }
    };

    private final Runnable restoreHint = new Runnable() {
        public void run() {
            if (hint == null) {
                return;
            }
            if (groupIndex == 0 && current.isEmpty()) {
                hint.setText(EMPTY_TIP);
            } else {
                hint.setText(hintDefault);
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        CrashLog.install();
        forceTvDensity();
        setContentView(R.layout.main);
        try {
            Log.i("JianYue", "start v=" + getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName
                    + " density=" + getResources().getDisplayMetrics().density);
        } catch (Throwable ignored) {
        }

        groupList = (ListView) findViewById(R.id.group_list);
        grid = (GridView) findViewById(R.id.channel_grid);
        ring = (FocusRingView) findViewById(R.id.focus_ring);
        clock = (TextView) findViewById(R.id.clock);
        verTv = (TextView) findViewById(R.id.ver);
        try {
            verTv.setText("v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Throwable t) {
            verTv.setText("v?");
        }
        hint = (TextView) findViewById(R.id.hint);
        hintDefault = hint.getText().toString();

        playlist = Playlist.get(this);
        groups.add(G_FAV);
        groups.addAll(playlist.groups());

        reloadFav();

        groupAdapter = new GroupAdapter();
        channelAdapter = new ChannelAdapter();
        groupList.setAdapter(groupAdapter);
        grid.setAdapter(channelAdapter);
        Epg.load(this, new Runnable() {
            public void run() {
                if (channelAdapter != null) {
                    channelAdapter.notifyDataSetChanged();
                }
            }
        });

        groupList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                selectGroup(pos);
            }

            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        groupList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                grid.requestFocus();
                grid.setSelection(0);
            }
        });
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                stopPreview();
                open(pos);
            }
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                schedulePreview();
                syncRing(!scrollingGrid);
            }

            public void onNothingSelected(AdapterView<?> parent) {
                stopPreview();
                syncRing(false);
            }
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int state) {
                if (state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    stopPreview();
                    scrollingGrid = true;
                    if (ring != null) {
                        ring.moveTo(null, false);
                    }
                } else {
                    scrollingGrid = false;
                    syncRing(false);
                }
            }

            public void onScroll(AbsListView view, int a, int b, int c) {
            }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> parent, View view, int pos, long id) {
                toggleFav(pos);
                return true;
            }
        });

        // 恢复上次实际播放过的台（记录的是原分类序号 + 台内序号）
        final SharedPreferences sp = prefs(this);
        int lastGroup = sp.getInt("g", 0);
        int lastIdx = sp.getInt("i", 0);
        int show = lastGroup + 1;
        if (show < 1 || show >= groups.size()) {
            show = 1 < groups.size() ? 1 : 0;
        }
        groupList.setSelection(show);
        selectGroup(show);
        final int focusIdx = lastIdx;
        grid.post(new Runnable() {
            public void run() {
                grid.requestFocus();
                if (focusIdx > 0 && focusIdx < current.size()) {
                    grid.setSelection(focusIdx);
                }
                syncRing(false);
            }
        });
        slideInRail();
        ticker.run();
        startProbe();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPreview();
        stopKenBurns();
        // 只记「上次实际播放的台」（由播放页写入）；浏览分类不写盘，
        // 否则浏览完卫视直接退出，下次打开会恢复成"卫视 + 上次的序号"这个错组合。
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            if (channelAdapter != null) {
                channelAdapter.notifyDataSetChanged();
            }
            syncRing(false);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        stopPreview();
        stopKenBurns();
        try {
            if (probeReceiver != null) {
                unregisterReceiver(probeReceiver);
                probeReceiver = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            ex.shutdownNow();
        } catch (Throwable ignored) {
        }
        h.removeCallbacks(ticker);
        h.removeCallbacks(restoreHint);
        super.onDestroy();
    }

    /**
     * 4.3 的 GridView 对方向键/OK 键不会触发 OnItemLongClickListener（长按回调只对触屏有效），
     * 所以在这里抢在视图之前接管 OK 键：按住 650ms 视为"长按收藏"，松手未满 650ms 视为"播放"。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        int code = ev.getKeyCode();
        boolean isOk = (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_BUTTON_A);
        if (isOk && grid != null && grid.hasFocus()) {
            if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                if (ev.getRepeatCount() == 0) {
                    okHeld = true;
                    okLongFired = false;
                    h.removeCallbacks(okLong);
                    h.postDelayed(okLong, 650);
                }
                return true;
            } else if (ev.getAction() == KeyEvent.ACTION_UP) {
                h.removeCallbacks(okLong);
                boolean longPress = okLongFired;
                okHeld = false;
                okLongFired = false;
                if (!longPress) {
                    open(grid.getSelectedItemPosition());
                }
                return true;
            }
        }
        if ((code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_0)
                && ev.getAction() == KeyEvent.ACTION_UP
                && grid != null && grid.hasFocus()) {
            toggleFav(grid.getSelectedItemPosition());
            return true;
        }
        return super.dispatchKeyEvent(ev);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent ev) {
        if (code == KeyEvent.KEYCODE_BACK) {
            if (exitArmed) {
                finish();
                return true;
            }
            exitArmed = true;
            hint.setText("再按一次返回键退出");
            h.postDelayed(new Runnable() {
                public void run() {
                    exitArmed = false;
                    if (hint != null) {
                        restoreHint.run();
                    }
                }
            }, 2000);
            return true;
        }
        return super.onKeyDown(code, ev);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /* ---------------- 数据 ---------------- */

    private void reloadFav() {
        favList = Fav.list(this, playlist);
        favSet = Fav.all(this);
    }

    private ArrayList<Channel> channelsOf(int showIndex) {
        if (showIndex == 0) {
            return favList;
        }
        int real = showIndex - 1;
        if (real < 0 || real >= playlist.groups().size()) {
            return new ArrayList<Channel>();
        }
        return playlist.channelsOf(real);
    }

    private void selectGroup(int pos) {
        stopPreview();
        if (pos < 0 || pos >= groups.size()) {
            return;
        }
        groupIndex = pos;
        current = channelsOf(pos);
        channelAdapter.notifyDataSetChanged();
        grid.setSelection(0);
        syncRing(false);
        if (pos == 0 && current.isEmpty()) {
            hint.setText(EMPTY_TIP);
        } else {
            hint.setText(hintDefault);
        }
    }

    private void toggleFav(int pos) {
        if (pos < 0 || pos >= current.size()) {
            return;
        }
        Channel c = current.get(pos);
        boolean now = Fav.toggle(this, c);
        Log.i("JianYue", "fav toggle " + c.name + " -> " + now + " (favCount=" + Fav.all(this).size() + ")");
        hint.setText(now ? MSG_FAV + c.name : MSG_UNFAV + c.name);
        h.removeCallbacks(restoreHint);
        h.postDelayed(restoreHint, 2500);

        reloadFav();
        groupAdapter.notifyDataSetChanged();
        if (groupIndex == 0) {
            current = favList;
            channelAdapter.notifyDataSetChanged();
            if (!current.isEmpty()) {
                grid.setSelection(Math.min(pos, current.size() - 1));
            }
            if (current.isEmpty()) {
                hint.setText(EMPTY_TIP);
            }
        } else {
            channelAdapter.notifyDataSetChanged();
        }
    }

    private void open(int pos) {
        if (pos < 0 || pos >= current.size()) {
            return;
        }
        Channel c = current.get(pos);
        List<String> gs = playlist.groups();
        int realG = gs.indexOf(c.group);
        int realI = 0;
        if (realG >= 0) {
            ArrayList<Channel> gl = playlist.channelsOf(realG);
            for (int k = 0; k < gl.size(); k++) {
                if (gl.get(k).name.equals(c.name)) {
                    realI = k;
                    break;
                }
            }
        } else {
            realG = 0;
        }
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("g", realG);
        i.putExtra("i", realI);
        startActivity(i);
    }

    /* ---------------- 分类 ---------------- */

    private class GroupAdapter extends BaseAdapter {
        public int getCount() {
            return groups.size();
        }

        public Object getItem(int p) {
            return groups.get(p);
        }

        public long getItemId(int p) {
            return p;
        }

        public View getView(int p, View convert, ViewGroup parent) {
            View v = convert;
            if (v == null) {
                v = getLayoutInflater().inflate(R.layout.item_group, parent, false);
            }
            TextView t = (TextView) v;
            String name = groups.get(p);
            int count = channelsOf(p).size();
            SpannableStringBuilder sb = new SpannableStringBuilder(name + "   " + count);
            int start = name.length() + 3;
            sb.setSpan(new AbsoluteSizeSpan(14, true), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(Color.parseColor("#FF6F7A8A")), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            t.setText(sb);
            return v;
        }
    }

    /* ---------------- 频道墙 ---------------- */

    private Runnable pCap;

    /** 静态封面做缓慢的 1.00→1.12 呼吸推进（7 秒一个来回，纯 GPU 缩放，不额外解码） */
    private void kenBurns(ImageView cover, int pos) {
        try {
            if (cover == null) {
                return;
            }
            cancelCoverAnim(cover);
            cover.setScaleX(1f);
            cover.setScaleY(1f);
            android.animation.PropertyValuesHolder sx =
                    android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f, 1.12f);
            android.animation.PropertyValuesHolder sy =
                    android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f, 1.12f);
            android.animation.ObjectAnimator a =
                    android.animation.ObjectAnimator.ofPropertyValuesHolder(cover, sx, sy);
            a.setDuration(7000);
            a.setStartDelay((pos % 4) * 180L + (pos / 4) * 90L);
            a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            a.start();
            cover.setTag(a);
        } catch (Throwable ignored) {
        }
    }

    /** 复用卡片视图前先掐掉它身上残留的动画，避免多个 animator 互相打架 */
    private void cancelCoverAnim(ImageView cover) {
        if (cover == null) {
            return;
        }
        try {
            Object t = cover.getTag();
            if (t instanceof android.animation.ObjectAnimator) {
                ((android.animation.ObjectAnimator) t).cancel();
            }
            cover.setTag(null);
        } catch (Throwable ignored) {
        }
    }

    private void resetCover(ImageView cover) {
        cancelCoverAnim(cover);
        try {
            if (cover != null) {
                cover.setScaleX(1f);
                cover.setScaleY(1f);
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopKenBurns() {
        try {
            for (int i = 0; i < grid.getChildCount(); i++) {
                resetCover((ImageView) grid.getChildAt(i).findViewById(R.id.cover));
            }
        } catch (Throwable ignored) {
        }
    }

    /** 把蓝框对齐到当前选中的卡片；animate=true 时从旧位置滑过去 */
    private void syncRing(final boolean animate) {
        try {
            if (ring == null || grid == null) {
                return;
            }
            ring.post(new Runnable() {
                public void run() {
                    try {
                        int pos = grid.getSelectedItemPosition();
                        int first = grid.getFirstVisiblePosition();
                        View child = pos == AdapterView.INVALID_POSITION ? null
                                : grid.getChildAt(pos - first);
                        if (child == null || child.getWidth() <= 0) {
                            ring.moveTo(null, false);
                            return;
                        }
                        int[] g = new int[2];
                        int[] r = new int[2];
                        int[] c = new int[2];
                        grid.getLocationInWindow(g);
                        ring.getLocationInWindow(r);
                        child.getLocationInWindow(c);
                        RectF t = new RectF(
                                c[0] - r[0],
                                c[1] - r[1],
                                c[0] - r[0] + child.getWidth(),
                                c[1] - r[1] + child.getHeight());
                        ring.moveTo(t, animate);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 左侧分组栏进场：从左边滑进来 + 淡入 */
    private void slideInRail() {
        try {
            float off = 150f * getResources().getDisplayMetrics().density;
            groupList.setTranslationX(-off);
            groupList.setAlpha(0.3f);
            groupList.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(320)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .start();
        } catch (Throwable ignored) {
        }
    }

    private BroadcastReceiver probeReceiver;
    private android.app.AlarmManager alarm;

    private void startProbe() {
        try {
            startService(new Intent(this, ProbeService.class));
        } catch (Throwable ignored) {
        }
        try {
            if (probeReceiver == null) {
                probeReceiver = new BroadcastReceiver() {
                    public void onReceive(Context c, Intent i) {
                        refreshChannels();
                    }
                };
                registerReceiver(probeReceiver, new IntentFilter(ProbeService.ACTION_RESULT));
            }
        } catch (Throwable ignored) {
        }
        try {
            if (alarm == null) {
                alarm = (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
                Intent ai = new Intent(this, ProbeAlarm.class);
                android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(
                        this, 0, ai, android.app.PendingIntent.FLAG_UPDATE_CURRENT);
                alarm.setRepeating(android.app.AlarmManager.ELAPSED_REALTIME,
                        android.os.SystemClock.elapsedRealtime() + 3600000L, 3600000L, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private void refreshChannels() {
        try {
            int g = Math.max(0, groupIndex);
            selectGroup(g < groups.size() ? g : 0);
        } catch (Throwable ignored) {
        }
    }

    private void schedulePreview() {
        stopPreview();
        h.removeCallbacks(pStart);
        h.postDelayed(pStart, 700);
    }

    private void beginPreview() {
        try {
            if (grid == null) {
                return;
            }
            int pos = grid.getSelectedItemPosition();
            if (pos < 0 || pos >= current.size()) {
                return;
            }
            View v = grid.getSelectedView();
            if (v == null) {
                return;
            }
            final TextureView tv = (TextureView) v.findViewById(R.id.preview);
            if (tv == null || !tv.isAvailable()) {
                return;
            }
            final Channel c = current.get(pos);
            final int want = pos;
            stopPreview();
            pPos = pos;
            ex.execute(new Runnable() {
                public void run() {
                    String u;
                    synchronized (pUrlCache) {
                        u = pUrlCache.get(c.name);
                    }
                    if (u == null) {
                        try {
                            u = NetUtil.resolve(c.url);
                        } catch (Throwable t) {
                            u = null;
                        }
                        if (u != null) {
                            synchronized (pUrlCache) {
                                pUrlCache.put(c.name, u);
                            }
                        }
                    }
                    final String url = u;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (url == null || pPos != want) {
                                return;
                            }
                            attachPreview(tv, url, c.name);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void attachPreview(final TextureView tv, String url, final String name) {
        try {
            pm = new MediaPlayer();
            pm.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
            pm.setVolume(0f, 0f);
            pSurface = new Surface(tv.getSurfaceTexture());
            pm.setSurface(pSurface);
            pView = tv;
            java.util.Map<String, String> headers = new java.util.HashMap<String, String>();
            headers.put("User-Agent", NetUtil.UA);
            pm.setDataSource(this, Uri.parse(url), headers);
            pm.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer mp) {
                    try {
                        mp.start();
                    } catch (Throwable ignored) {
                    }
                    tv.setVisibility(View.VISIBLE);
                    // 播放稳定 1.5 秒后抓一帧，作为下次首页的新封面
                    h.removeCallbacks(pCap);
                    final TextureView capTv = tv;
                    final String capName = name;
                    pCap = new Runnable() {
                        public void run() {
                            try {
                                Bitmap shot = capTv.getBitmap(480, 270);
                                if (shot != null) {
                                    CoverCache.put(MainActivity.this, capName, shot);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    };
                    h.postDelayed(pCap, 1500);
                    h.removeCallbacks(pStop);
                    h.postDelayed(pStop, 9000);
                }
            });
            pm.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    stopPreview();
                    return true;
                }
            });
            pm.prepareAsync();
        } catch (Throwable t) {
            stopPreview();
        }
    }

    private void stopPreview() {
        h.removeCallbacks(pStart);
        h.removeCallbacks(pStop);
        h.removeCallbacks(pCap);
        try {
            if (pm != null) {
                pm.reset();
                pm.release();
            }
        } catch (Throwable ignored) {
        }
        pm = null;
        try {
            if (pSurface != null) {
                pSurface.release();
            }
        } catch (Throwable ignored) {
        }
        pSurface = null;
        try {
            if (pView != null) {
                pView.setVisibility(View.GONE);
            }
        } catch (Throwable ignored) {
        }
        pView = null;
        pPos = -1;
    }

    private Context this_activity() {
        return this;
    }

    private class ChannelAdapter extends BaseAdapter {
        public int getCount() {
            return current.size();
        }

        public Object getItem(int p) {
            return current.get(p);
        }

        public long getItemId(int p) {
            return p;
        }

        public View getView(int p, View convert, ViewGroup parent) {
            View v = convert;
            if (v == null) {
                v = getLayoutInflater().inflate(R.layout.item_card, parent, false);
            }
            Channel c = current.get(p);
            TextView prog = (TextView) v.findViewById(R.id.prog);
            Epg.Item ep = Epg.get(c);
            if (prog != null) {
                if (ep != null && ep.title != null) {
                    prog.setText(ep.title);
                    prog.setVisibility(View.VISIBLE);
                } else {
                    prog.setVisibility(View.GONE);
                }
            }
            TextView name = (TextView) v.findViewById(R.id.name);
            TextView ini = (TextView) v.findViewById(R.id.ini);
            TextView no = (TextView) v.findViewById(R.id.no);
            TextView live = (TextView) v.findViewById(R.id.live);
            boolean fav = favSet.contains(Fav.key(c));

            TextureView pv = (TextureView) v.findViewById(R.id.preview);
            if (pv != null && pv != pView) {
                pv.setVisibility(View.GONE);
            }
            ImageView cover = (ImageView) v.findViewById(R.id.cover);
            View scrim = v.findViewById(R.id.scrim);
            ImageView logo = (ImageView) v.findViewById(R.id.logo);
            Bitmap fr = Frames.get(this_activity(), c.name);
            if (fr != null) {
                cover.setImageBitmap(fr);
                cover.setVisibility(View.VISIBLE);
                kenBurns(cover, p);
                scrim.setVisibility(View.VISIBLE);
                logo.setVisibility(View.GONE);
                ini.setVisibility(View.GONE);
                no.setText(String.valueOf(p + 1));
                name.setText(fav ? "★ " + c.name : c.name);
                return v;
            }
            resetCover(cover);
            cover.setVisibility(View.GONE);
            scrim.setVisibility(View.GONE);
            Bitmap bm = Logos.get(this_activity(), c.name);
            if (bm != null) {
                logo.setImageBitmap(bm);
                logo.setVisibility(View.VISIBLE);
                ini.setVisibility(View.GONE);
                if (Logos.isDark(this_activity(), c.name)) {
                    logo.setBackgroundResource(R.drawable.logo_plate);
                    int pad = (int) (5 * getResources().getDisplayMetrics().density);
                    logo.setPadding(pad, pad, pad, pad);
                } else {
                    logo.setBackgroundDrawable(null);
                    logo.setPadding(0, 0, 0, 0);
                }
            } else {
                logo.setVisibility(View.GONE);
                ini.setVisibility(View.VISIBLE);
                int blank = c.name.indexOf(' ');
                String head = blank > 0 ? c.name.substring(0, blank) : c.name;
                ini.setText(head.replace("CCTV", "").replace("cctv", ""));
            }
            no.setText(String.valueOf(p + 1));
            name.setText(fav ? "★ " + c.name : c.name);

            SpannableString sp = new SpannableString("● 直播");
            sp.setSpan(new ForegroundColorSpan(0xFFFF4D4F), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new ForegroundColorSpan(0xFFE6EDF5), 1, sp.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            live.setText(sp);
            return v;
        }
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
