#!/bin/bash
# 编出 mac-mic/out/YingshiMic.app（ad-hoc 签名），第一次录音时系统会弹窗问麦克风权限
set -euo pipefail
cd "$(dirname "$0")"
APP=out/YingshiMic.app
rm -rf out && mkdir -p "$APP/Contents/MacOS"
xcrun swiftc -O main.swift -o "$APP/Contents/MacOS/YingshiMic"
cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleIdentifier</key><string>site.leolee.yingshi.mic</string>
  <key>CFBundleName</key><string>영화관 마이크</string>
  <key>CFBundleDisplayName</key><string>영화관 마이크</string>
  <key>CFBundleExecutable</key><string>YingshiMic</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>1.0</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>LSUIElement</key><true/>
  <key>NSMicrophoneUsageDescription</key><string>投影仪上喊片名搜索时，用 Mac 的麦克风听你说的片名</string>
</dict>
</plist>
PLIST
codesign --force --sign - "$APP"
echo "$PWD/$APP"
