#!/bin/bash
# 「Switch」入口小 App 的打包脚本，做法同 tv-app/build.sh
# 产物：tv-switch/out/switch.apk（同样用 debug.keystore 签名）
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
  --out out/switch.apk out/aligned.apk
"$BT/apksigner" verify out/switch.apk
ls -la out/switch.apk
