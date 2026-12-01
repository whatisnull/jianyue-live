#!/bin/bash
set -e
SDK="$HOME/Library/Android/sdk"
BT="$SDK/build-tools/34.0.0"
D8BT="$SDK/build-tools/36.1.0"
PLAT="$SDK/platforms/android-35/android.jar"
cd "$(cd "$(dirname "$0")" && pwd)"
rm -rf build gen/com
mkdir -p build gen

echo "== 1. 编译资源 =="
"$BT/aapt2" compile --dir res -o build/res.zip

echo "== 2. 链接资源 + 生成 R.java =="
"$BT/aapt2" link -o build/base.apk -I "$PLAT" \
  --manifest AndroidManifest.xml -A assets \
  --java gen --min-sdk-version 18 --target-sdk-version 24 \
  build/res.zip

echo "== 3. javac =="
find src gen -name '*.java' > build/sources.txt
javac -source 8 -target 8 -nowarn -bootclasspath "$PLAT" \
  -d build/classes @build/sources.txt 2>&1 | grep -v 'bootstrap class path' || true
ls build/classes/com/wang/tv/live/ | head

echo "== 4. d8 生成 dex =="
mkdir -p build/dex
jar --create --file build/classes.jar -C build/classes .
"$D8BT/d8" --release --min-api 18 --lib "$PLAT" --output build/dex build/classes.jar
ls -la build/dex

echo "== 5. 打包 =="
cp build/base.apk build/app-unsigned.apk
(cd build/dex && zip -q -j ../app-unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk

echo "== 6. 签名 =="
KS="$HOME/.android/debug.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -v -keystore "$KS" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out build/JianYueLive.apk build/app-aligned.apk
"$BT/apksigner" verify --verbose build/JianYueLive.apk | head -6
"$BT/aapt2" dump badging build/JianYueLive.apk | head -6
ls -la build/JianYueLive.apk
