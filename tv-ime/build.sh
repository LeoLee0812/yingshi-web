#!/bin/bash
# 韩语输入法的打包脚本，做法同 tv-app/build.sh；先在本机跑组字和断句测试，不过就不打包
# 产物：tv-ime/out/hangul.apk（同样用 debug.keystore 签名）
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
rm -rf out && mkdir -p out/res out/gen out/classes out/dex out/test

javac -encoding UTF-8 -d out/test src/site/leolee/hangul/HangulComposer.java test/ComposerTest.java \
  src/site/leolee/hangul/Endpointer.java test/EndpointerTest.java
java -Dstdout.encoding=UTF-8 -cp out/test ComposerTest
java -Dstdout.encoding=UTF-8 -cp out/test site.leolee.hangul.EndpointerTest

"$BT/aapt2" compile --dir res -o out/res/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o out/base.apk \
  --java out/gen --min-sdk-version 21 --target-sdk-version 28 out/res/res.zip
javac --release 8 -nowarn -classpath "$JAR" -d out/classes $(find src ../tv-shared/src out/gen -name '*.java') 2>&1 | grep -v 'bootstrap\|release 8\|^warning\|^[0-9] warning' || true
"$BT/d8" --min-api 21 --lib "$JAR" --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 out/unsigned.apk out/aligned.apk
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --out out/hangul.apk out/aligned.apk
"$BT/apksigner" verify out/hangul.apk
ls -la out/hangul.apk
