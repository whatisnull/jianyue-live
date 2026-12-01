# 简约直播 (JianYue Live)

给家里的老电视用的极简直播 App：**无广告、无登录、无推送**，打开就是频道墙。

- 目标设备：乐视 S40 Air（Mstar 6A918 / 2GB / 8GB / 1920×1080 / Android 4.3 API 18 / armv7）
- 包名 `com.wang.tv.live`，minSdk 与 targetSdk 均为 18
- 原生 Java + 原生控件，不依赖 Gradle / AndroidX / Kotlin，APK 约 2.8MB

## 功能

| 模块 | 说明 |
|---|---|
| 频道墙 | 一行 4 张卡片，真画面截帧封面 + 台名 + 直播角标 |
| 焦点预览 | 焦点卡片用 `TextureView` 静音试播 1.5s 后抓帧，作为该台封面缓存 |
| Ken Burns | 封面 1.00→1.06 缓动微动，四列错峰，离开页面即停 |
| 封面自更新 | 每频道一张缓存，上限 90 个文件 / 6MB，按 mtime 淘汰 |
| 选台面板 | 播放页左侧半透明面板（430dp×430dp），分类 + 台数 + 正在播放标记 |
| 收藏 | 长按 650ms 收藏（4.3 的 GridView 不回调 OnItemLongClick，自行计时） |
| 屏蔽与探测 | 「历年春晚」「4K」默认丢弃；单线程滴灌式探测不可播的台，每 20s 一台，一轮后睡 1 小时，可播台进白名单不再重复探测 |
| 开机直进 | `BOOT_COMPLETED` 后 30s / 50s / 100s 三段尝试，均先查网络；另有 5 分钟 `AlarmManager` 兜底 |
| 关于页 | 装/升级后首次启动展示一次，6 秒或按任意键进入；作者署名 Wang. 与 Han. |

## 构建

依赖：JDK 11–17、Android SDK、`build-tools;34.0.0`、`platforms;android-35`。

```bash
sh build-ci.sh          # 自动读取 $ANDROID_HOME，产物在 build/JianYueLive.apk
```

> **为什么锁 build-tools 34.0.0**：36.x 的 aapt2 打出的包在 Android 4.3 上会报
> `Parse error when parsing manifest`；34.0.0 出的包正常。
> **为什么不用 Gradle**：目标机是最低端 4.3 电视，手写 aapt2/javac/d8/apksigner 出包最快、可控，
> 也不必为一堆构建插件付出版本冲突的代价。d8 前必须先 `jar` 出 classes.jar 再 dex。

## 签名

默认使用 `~/.android/debug.keystore`（标准 debug key，alias `androiddebugkey`，密码 `android`）。

CI 上若要覆盖安装旧版本，**必须复用同一把 key**，否则会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
做法：`base64 -i ~/.android/debug.keystore | pbcopy` 后存进仓库 secret `KEYSTORE_B64`。
未配置时会临时生成一把新 key，仅适合全新安装。

## CI

`.github/workflows/build.yml`：push 到 `main` 或手动触发 → 装 SDK 组件 → 构建 → 上传 artifact；
打 `v*` tag 时额外发 Release 并附 APK。

## 安装到电视

电视端禁止静默安装（`adb install` 被 Killed、`pm install` 无权限），只能：

```bash
adb connect 192.168.50.88:5555
adb push build/JianYueLive.apk /sdcard/jy324.apk
adb shell am start --user 0 -a android.intent.action.VIEW \
  -d file:///sdcard/jy324.apk -t application/vnd.android.package-archive
```

然后在电视上手动点「安装」。`--user 0` 不能省，否则报 INTERSECT 权限错误。

## 频道源

`assets/iptv.m3u` 来自 [Kimentanm/aptv](https://github.com/Kimentanm/aptv) 的公开列表，
解析走 `live.php` 跳转到咪咕 HTTP m3u8（端口 8080、无 AES），刻意避开 HTTPS——4.3 只支持 TLS 1.0。

频道版权归各电视台所有，本仓库只做播放器，不存储、不分发任何流媒体内容。

## License

MIT
