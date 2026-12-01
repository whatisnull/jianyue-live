#!/bin/bash
# 可移植构建脚本：本地 macOS 与 GitHub Actions (ubuntu) 通用
# 依赖：Android SDK + build-tools 34.0.0 + platforms/android-35 + JDK 11~17
# 用法：sh build-ci.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
BT="${BT_OVERRIDE:-$SDK/build-tools/34.0.0}"
PLAT="$SDK/platforms/android-35/android.jar"

[ -x "$BT/aapt2" ] || { echo "缺少 $BT/aapt2（需要 build-tools 34.0.0）" >&2; exit 1; }
[ -f "$PLAT" ] || { echo "缺少 $PLAT（需要 platforms/android-35）" >&2; exit 1; }

# d8：本机 JDK 若为 23+，34.0.0 的 d8 会抛 NPE；优先用 36.x 的 d8（若装了）
D8="${D8_OVERRIDE:-}"
if [ -z "$D8" ]; then
  if [ -x "$SDK/build-tools/36.1.0/d8" ]; then
    D8="$SDK/build-tools/36.1.0/d8"
  else
    D8="$BT/d8"
  fi
fi
echo "aapt2: $BT/aapt2"
echo "d8:    $D8"

rm -rf build gen
mkdir -p build gen

echo "== 1. 编译资源 =="
"$BT/aapt2" compile --dir res -o build/res.zip

echo "== 2. 链接资源 + 生成 R.java =="
"$BT/aapt2" link -o build/base.apk -I "$PLAT" \
  --manifest AndroidManifest.xml -A assets \
  --java gen --min-sdk-version 18 --target-sdk-version 18 \
  build/res.zip

echo "== 3. javac =="
find src gen -name '*.java' > build/sources.txt
javac -source 8 -target 8 -nowarn -bootclasspath "$PLAT" \
  -d build/classes @build/sources.txt

echo "== 4. d8 生成 dex =="
mkdir -p build/dex
jar --create --file build/classes.jar -C build/classes .
"$D8" --release --min-api 18 --lib "$PLAT" --output build/dex build/classes.jar

echo "== 5. 打包 =="
cp build/base.apk build/app-unsigned.apk
(cd build/dex && zip -q -j ../app-unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk

echo "== 6. 签名 =="
KS="${KS_PATH:-$HOME/.android/debug.keystore}"
mkdir -p "$(dirname "$KS")"
if [ ! -f "$KS" ]; then
  echo "!! 未找到 keystore，临时生成一个 debug key（签名与已发布版本不一致，无法覆盖安装）" >&2
  keytool -genkeypair -v -keystore "$KS" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out build/JianYueLive.apk build/app-aligned.apk

echo "== 7. 校验 =="
"$BT/apksigner" verify --verbose --print-certs build/JianYueLive.apk | head -12
"$BT/aapt2" dump badging build/JianYueLive.apk | head -6
ls -la build/JianYueLive.apk
