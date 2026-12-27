#!/bin/bash
# 桌面的打包脚本，做法同 tv-app/build.sh，不用 Gradle，不带任何第三方库。用 debug.keystore 签名，跟相册、键盘同一把
# bash tv-home/build.sh          自己用的，产物 tv-home/out/home.apk
# bash tv-home/build.sh family   家庭版，产物 tv-home/out-family/family.apk：照片、主题、韩语那些源码不参加编译，包名也不同
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
if [ "${1:-}" = family ]; then
  O=out-family; APK=$O/family.apk; MANIFEST=family/AndroidManifest.xml; RENAME=(--rename-manifest-package site.leolee.tv)
else
  O=out; APK=$O/home.apk; MANIFEST=AndroidManifest.xml; RENAME=()
fi
rm -rf $O && mkdir -p $O/res $O/gen $O/classes $O/dex

if [ $O = out-family ]; then
  # 家庭版：family/ 里有的就用 family/ 的，src/ 里对应的不要；圣诞音乐、韩文、爱心图标也不带
  cp -R src $O/src
  for f in Clips Cloud PlayActivity Edition Festive Gallery Lang Lantern Midnight PhotoService Prints Pulse Sleigh GiftBox Sweet Theme ThemeProvider ThemeSheet Trim Viewer; do rm $O/src/site/leolee/home/$f.java; done
  cp -R family/src/. ../tv-switch/src/. $O/src/
  # 界面文字写成一对（中文, 韩文），家庭版用不到后一半，抹成空的
  find $O/src -name '*.java' -exec perl -CSD -i -pe 's/"(?:[^"\\]|\\.)*"/$& =~ m{\p{Hangul}} ? "\"\"" : $&/ge' {} +
  SRC=$(find $O/src -name '*.java')
  cp -R res $O/res-src && rm -rf $O/res-src/raw $O/res-src/values-ko $O/res-src/drawable/ic_heart.xml
  cp -R family/res/. $O/res-src/
  RES=$O/res-src
else
  SRC=$(find src ../tv-shared/src -name '*.java'); RES=res
fi
"$BT/aapt2" compile --dir $RES -o $O/res/res.zip
"$BT/aapt2" link -I "$JAR" --manifest $MANIFEST -o $O/base.apk ${RENAME[@]+"${RENAME[@]}"} \
  --java $O/gen --min-sdk-version 28 --target-sdk-version 27 $O/res/res.zip
javac --release 8 -nowarn -Xlint:-options -classpath "$JAR" -d $O/classes $SRC $(find $O/gen -name '*.java')
"$BT/d8" --release --min-api 28 --lib "$JAR" --output $O/dex $(find $O/classes -name '*.class')
cp $O/base.apk $O/unsigned.apk
(cd $O/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 $O/unsigned.apk $O/aligned.apk
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --out $APK $O/aligned.apk
"$BT/apksigner" verify $APK
ls -la $APK
