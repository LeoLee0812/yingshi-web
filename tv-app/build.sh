#!/bin/bash
# 不用 Gradle，直接用 Android SDK 自带工具编出电视 App：aapt2 → javac → d8 → zipalign → apksigner
# 产物：tv-app/out/yingshi-tv.apk（用本机 ~/.android/debug.keystore 签名，升级安装要保持同一把钥匙）
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
rm -rf out && mkdir -p out/res out/gen out/classes out/dex

"$BT/aapt2" compile --dir res -o out/res/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o out/base.apk \
  --java out/gen --min-sdk-version 21 --target-sdk-version 28 out/res/res.zip
javac --release 8 -nowarn -classpath "$JAR" -d out/classes $(find src out/gen -name '*.java') 2>&1 | grep -v 'bootstrap\|release 8\|^warning\|^[0-9] warning' || true
"$BT/d8" --min-api 21 --lib "$JAR" --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 out/unsigned.apk out/aligned.apk
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --out out/yingshi-tv.apk out/aligned.apk
"$BT/apksigner" verify out/yingshi-tv.apk
ls -la out/yingshi-tv.apk
