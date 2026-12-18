#!/bin/bash
# 桌面的打包脚本，做法同 tv-app/build.sh，不用 Gradle，不带任何第三方库
# 产物：tv-home/out/home.apk（用 debug.keystore 签名，跟相册、键盘同一把）
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
rm -rf out && mkdir -p out/res out/gen out/classes out/dex

"$BT/aapt2" compile --dir res -o out/res/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o out/base.apk \
  --java out/gen --min-sdk-version 28 --target-sdk-version 27 out/res/res.zip
javac --release 8 -nowarn -Xlint:-options -classpath "$JAR" -d out/classes $(find src ../tv-shared/src out/gen -name '*.java')
"$BT/d8" --release --min-api 28 --lib "$JAR" --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 out/unsigned.apk out/aligned.apk
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --out out/home.apk out/aligned.apk
"$BT/apksigner" verify out/home.apk
ls -la out/home.apk
