#!/bin/bash
# 不用 Gradle，直接用 Android SDK 自带工具编出手机 App：aapt2 → javac → d8 → zipalign → apksigner
# 产物：phone-app/out/yingshi-phone.apk（用本机 ~/.android/debug.keystore 签名）
set -euo pipefail
cd "$(dirname "$0")"
if [ -z "${JAVA_HOME:-}" ]; then
  for d in "$HOME/Library/Java/JavaVirtualMachines"/corretto-17*/Contents/Home \
           /opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home; do
    [ -x "$d/bin/javac" ] && export JAVA_HOME="$d" PATH="$d/bin:$PATH" && break
  done
fi
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
rm -rf out && mkdir -p out/res out/gen out/classes out/dex res/drawable

if [ ! -f res/drawable/icon.png ]; then
  python3 make_icon.py res/drawable
fi

"$BT/aapt2" compile --dir res -o out/res/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o out/base.apk \
  --java out/gen --min-sdk-version 26 --target-sdk-version 36 out/res/res.zip
javac --release 8 -nowarn -classpath "$JAR" -d out/classes $(find src out/gen -name '*.java') 2>&1 | grep -v 'bootstrap\|release 8\|^warning\|^[0-9] warning' || true
"$BT/d8" --min-api 26 --lib "$JAR" --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 out/unsigned.apk out/aligned.apk
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --out out/yingshi-phone.apk out/aligned.apk
"$BT/apksigner" verify out/yingshi-phone.apk
ls -la out/yingshi-phone.apk
