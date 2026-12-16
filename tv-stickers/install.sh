#!/bin/bash
# 盯着贴图和相册文件夹，一有变化就同步到投影仪（投影仪没开时每 10 分钟再试）。先在 .cache/stickers/config.json 写好投影仪的 ip 和 Aerial 手机设置页地址里的 token
set -euo pipefail
DIR="$(cd "$(dirname "$0")/.." && pwd)"; L=site.leolee.stickers; P=~/Library/LaunchAgents/$L.plist
cat > "$P" <<X
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>$L</string>
<key>ProgramArguments</key><array><string>$(python3 -c 'import sys;print(sys.executable)')</string><string>$DIR/tv-stickers/sync.py</string></array>
<key>WatchPaths</key><array><string>$HOME/Pictures/投影仪贴图/照片</string><string>$HOME/Pictures/投影仪贴图/吉伊卡哇</string><string>$HOME/Pictures/我们的相册</string></array>
<key>StartInterval</key><integer>600</integer><key>RunAtLoad</key><true/>
<key>StandardOutPath</key><string>$DIR/.cache/stickers/log.txt</string><key>StandardErrorPath</key><string>$DIR/.cache/stickers/log.txt</string>
<key>EnvironmentVariables</key><dict><key>PATH</key><string>/usr/bin:/bin:/usr/sbin:/sbin:/opt/homebrew/bin</string></dict>
</dict></plist>
X
launchctl bootout gui/$(id -u)/$L 2>/dev/null || true
launchctl bootstrap gui/$(id -u) "$P"; echo "已装好"
