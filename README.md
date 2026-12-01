# 简约直播 (JianYue Live)

给老电视用的极简直播 App：**无广告、无登录、无推送**，打开就是频道墙。

不是乐视 S40 Air 专用。任何 **Android 4.3 及以上**的电视、盒子、投影都能装——S40 Air 只是当初开发时手上那台
（Android 4.3 / API 18 / Mstar 6A918 / 2GB+8GB / 1080p / armv7），也是唯一做过真机验证的机型。

- 包名 `com.wang.tv.live`，minSdk 18，targetSdk 24
- 原生 Java + 原生控件，不依赖 Gradle / AndroidX / Kotlin，APK 约 2.8MB
- 频道源是一份公开 m3u 列表，App 只做播放器

## 系统版本支持

| 系统版本 | API | 能否安装 | 说明 |
|---|---|---|---|
| 4.0 – 4.2 | ≤ 17 | ❌ 装不上 | minSdk 18 卡住，需要改 minSdk 重新编译 |
| **4.3 – 4.4** | 18 – 19 | ✅ | 开发与实测环境，跑得最稳 |
| 5.0 – 8.1 | 21 – 27 | ✅ | 预期正常；未逐台实测 |
| 9 – 13 | 28 – 33 | ✅ | 能播能看。开机自启从 9 起逐步受限，10+ 基本要靠手动打开 |
| **14 – 17** | 34 – 37 | ✅ | 能装能播。targetSdk 24 已越过安装门槛 |

Android 从 14 开始，系统会在安装环节直接拒收太老的包（`INSTALL_FAILED_DEPRECATED_SDK_VERSION`），
门槛逐年抬高：**14 要 ≥ 23，15 / 16 / 17 要 ≥ 24**。所以这里把 targetSdk 定在 24——刚好卡在能装的最低位，
一次覆盖到 Android 17，同时不去碰 26 / 28 那些会改变运行行为的线。

几个和时间点绑在一起的细节：

- **HTTP 直播流**：m3u8 是明文 `http://`，Android 9 起默认禁明文，但那条规则只对 `targetSdk ≥ 28` 生效。
  这里停在 24，所以不用配 `networkSecurityConfig`，`http` 源照旧能播。targetSdk 一旦提到 28 以上，这条路会立刻断。
- **开机自启**：`targetSdk < 26` 时，Android 8 引入的后台 Service / 隐式广播限制不会套到这个 App 上，
  开机广播拉起服务和闹钟的旧写法仍然成立。但「后台启动 Activity」的限制是 Android 10 起对所有应用生效的，
  跟 targetSdk 无关，新电视上自启依然要靠手动点开或系统白名单。
- **权限**：`targetSdk ≥ 23` 会启用运行时权限模型，但这个 App 只用 INTERNET / RECEIVE_BOOT_COMPLETED /
  ACCESS_NETWORK_STATE 这类普通权限，没有一条需要弹窗。`WRITE_EXTERNAL_STORAGE` 声明里加了
  `maxSdkVersion="18"`——只有 4.3 那台需要它写自己的外部目录，4.4 起写 `Android/data/<包名>/` 本来就免权限。
- **Doze**：Android 6 起设备会进 Doze，普通的 `AlarmManager.set()` 会被推迟到维护窗口，5 分钟兜底闹钟会失准。
  代码里改用反射调 `setExactAndAllowWhileIdle`（反射而不是直调，是为了不在 4.3 的 Dalvik 上留下找不到方法的引用），
  调用失败才退回普通 `set()`。
- **存储**：只往 `Android/data/<包名>/files/` 写封面缓存，任何版本都不需要授权。
- **分辨率**：UI 按 1080p / 320dpi 设计，`density < 1.6` 时强制抬到 2.0（视口 960×540dp）。720p 电视也能用，
  只是整体按同一套尺寸缩放。

## 功能

| 模块 | 说明 |
|---|---|
| 频道墙 | 一行 4 张卡片，真画面截帧封面 + 台名 + 直播角标 |
| 焦点预览 | 焦点卡片用 `TextureView` 静音试播 1.5s 后抓帧，作为该台封面缓存 |
| Ken Burns | 封面 1.00→1.12 / 7s 缓动微动，四列错峰，离开页面即停 |
| 焦点蓝框 | `FocusRingView` 自绘 396×290 圆角框，焦点切换 240ms 减速滑动，只重绘脏区 |
| 换台加载 | Han. 的 16 帧小跑循环（assets/run 预解码）+ 细蓝环 + 轻微呼吸 |
| 封面自更新 | 每频道一张缓存，上限 90 个文件 / 6MB，按 mtime 淘汰 |
| 选台面板 | 播放页左侧半透明面板（430dp×430dp），分类 + 台数 + 正在播放标记 |
| 收藏 | 长按 650ms 收藏（4.3 的 GridView 不回调 OnItemLongClick，自行计时） |
| 屏蔽与探测 | 「历年春晚」「4K」默认丢弃；单线程滴灌式探测不可播的台，每 20s 一台，一轮后睡 1 小时，可播台进白名单不再重复探测 |
| 开机直进 | `BOOT_COMPLETED` 后 30s / 50s / 100s 三段尝试，均先查网络；另有 5 分钟 `AlarmManager` 兜底 |
| 关于页 | 装/升级后首次启动展示一次，6 秒或按任意键进入；作者署名 Wang. 与 Han. |

## 怎么构建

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

ubuntu-latest 现在跑 24.04，镜像已经不预装 Android SDK（`sdkmanager` 直接 command not found），
所以 workflow 里是自己下载 `commandlinetools` 并写进 PATH，不依赖第三方 action。

## 装到电视上

电视端禁止静默安装（`adb install` 被 Killed、`pm install` 无权限），只能推包后手动点安装：

```bash
adb connect 192.168.50.88:5555
adb push build/JianYueLive.apk /sdcard/jy326.apk
adb shell am start --user 0 -a android.intent.action.VIEW \
  -d file:///sdcard/jy326.apk -t application/vnd.android.package-archive
```

然后在电视上手动点「安装」。`--user 0` 不能省，否则报 INTERSECT 权限错误。

## 频道源

`assets/iptv.m3u` 来自 [Kimentanm/aptv](https://github.com/Kimentanm/aptv) 的公开列表，
解析走 `live.php` 跳转到咪咕 HTTP m3u8（端口 8080、无 AES），刻意避开 HTTPS——4.3 只支持 TLS 1.0。

频道版权归各电视台所有，本仓库只做播放器，不存储、不分发任何流媒体内容。

---

# 我是怎么做出来的

这段写给想自己改的人，尤其是不会写代码的。整个过程没有用 Android Studio，也没有写过一行 Gradle 配置。

## 工作方式

我和豆包的分工是：我描述「想要什么」，它写代码、构建、推包；我看电视上的实际效果，说「哪里丑/哪里卡」，
它改一处再出一版。前前后后出了 40 多个版本，每个版本只动一个点。

最近一轮（3.28 → 3.34）动的是观感：首页封面微动幅度加大、焦点蓝框改成自绘滑动、桌面图标抠成透明底，
换台的加载动画从「圆形头像 + 旋转弧」换成 Han. 的逐帧小跑。踩过一个坑：帧图走「资源 id + decodeResource」
在乐视这版 4.3 ROM 上会静默返回 null（异常被 BitmapFactory 内部吞掉），看不出错，只是加载界面一片黑；
改成把圆形透明通道烘进 PNG、塞 assets 用 `decodeStream` 读，才在电视上正常跑起来。

具体的技术路径是手写 Java + 原生控件，用 Android SDK 自带的命令行工具直接出包，流程固定五步：

```
aapt2 compile  →  aapt2 link（生成 R.java）  →  javac  →  d8  →  zipalign  →  apksigner
```

之所以绕开 Gradle 和 Android Studio：这台电视是 2013 年的机器，只需要十几个类、几个 XML 布局，
用命令行出包几秒钟就好；而 Android Studio 会带来一堆 Gradle 插件版本、仓库地址、Kotlin 版本的问题，
在老 SDK 上反而更容易卡住。

碰到过的坑（都在 `build-ci.sh` 里处理掉了，复刻时会遇到）：

| 坑 | 表现 | 处理 |
|---|---|---|
| 新 build-tools 的 aapt2 | 4.3 上装完报 `Parse error when parsing manifest` | 锁 build-tools 34.0.0 |
| 旧 d8 配新 JDK | JDK 23 下抛 `Cannot invoke "String.length()"` NPE | 用 36.1.0 的 d8 只做 dex，其余仍用 34.0.0 |
| d8 输入格式 | 直接喂 `.class` 目录会失败 | 先 `jar --create` 出 classes.jar，且输出目录要先 mkdir |
| 电视静默安装 | `adb install -r` 输出 Killed | 推包 + `am start` 调起安装器，人工点确认 |
| 4.3 的 GridView | 长按不触发 `OnItemLongClick` | 在 `dispatchKeyEvent` 里自己算 650ms |
| 4.3 的 TLS | HTTPS 源全部握手失败 | 只走 HTTP 源 |

## 非技术同学怎么复刻

前置只两样：一台能连上的电视（或在同一局域网的盒子）、一台电脑。剩下交给 AI。

1. **让 AI 装环境**：直接说「在这台 Mac 上装好 JDK 17 和 Android SDK 的 build-tools 34.0.0 + platforms android-35，
   给出可用的 `ANDROID_HOME`」。它会替你跑命令，不用你自己点安装包。
2. **给需求，别给技术方案**。把下面这段直接粘给豆包，改掉「设备」那行即可：

   ```
   我要给一台老电视做一个直播 App，设备是 <品牌型号>，系统 <Android 版本>，分辨率 <1080p>，内存 <2GB>。
   要求：
   - 纯 Java + 原生控件，不用 Gradle、不用 AndroidX、不用 Kotlin
   - 首页是频道卡片墙，一行 4 张，卡片上显示台名和"直播"角标
   - 焦点停在哪张卡，就静音试播几秒做预览
   - 播放页不要任何常驻控件，换台时才浮出信息条
   - 无广告、无登录，装完打开就能看
   请给出完整源码目录结构，和一个能直接跑的 build.sh（aapt2 → javac → d8 → zipalign → apksigner），
   并说明在 <Android 版本> 上需要注意什么。
   ```

3. **先跑通空壳再谈好看**。第一版只要能装、能进首页就行。装不上先解决装的问题（签名、minSdk、系统限制），
   不要同时改界面。
4. **一次只提一个改动**。「把三角改饱满一点」「这个面板太挡画面，改成左侧半透明」这种粒度最容易一次做对；
   一口气提五条，AI 会顾此失彼。
5. **给它看结果，别只描述**。电视上截个图、或者拍张照发过去，比"不太好看"有效十倍。
6. **让它自己排错**。装不上/闪退时，把 `adb logcat` 的关键行贴给它，或直接说「连上电视自己抓日志看」——
   闪退堆栈里有行号，它自己能定位。

## 想改什么，从哪下手

| 想改的 | 改哪里 |
|---|---|
| 频道列表 | `assets/iptv.m3u`，改完重新构建即可 |
| 卡片墙列数 / 间距 | `res/layout/main.xml` 的 GridView `numColumns`、`item_card.xml` |
| 配色 | `res/values/colors.xml`：底 `#0D0F13`、面板 `#14171D`、文字 `#E8ECF2`、强调蓝 `#3DA5FF` |
| App 图标 | `res/mipmap-xhdpi/ic_launcher.png`（320×320 PNG） |
| 应用名 | `AndroidManifest.xml` 的 `android:label` |
| 支持更老/更新的系统 | `AndroidManifest.xml` 的 `minSdkVersion` / `targetSdkVersion` |
| 开机自启逻辑 | `BootService.java`（等待网络 + 三段重试）、`ProbeAlarm.java`（5 分钟兜底） |
| 关于页署名 | `res/layout/about.xml`、`AboutActivity.java` |

改完照旧：`sh build-ci.sh` → 推包 → 电视上点安装。想连 GitHub 自动出包，push 上去即可，CI 会编译；
打 `v*` tag 会自动发 Release。

## License

MIT
