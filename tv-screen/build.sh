#!/bin/bash
# 把投影仪那头的抓屏小程序编成一个 dex，产物 tv-screen/out/screen.jar。网页打开 /screen 时由 server/screen.js 自动推过去跑
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
rm -rf out && mkdir -p out/classes
javac --release 8 -nowarn -Xlint:-options -classpath "$JAR" -d out/classes $(find src -name '*.java')
"$BT/d8" --release --min-api 28 --lib "$JAR" --output out/screen.jar $(find out/classes -name '*.class')
ls -la out/screen.jar
