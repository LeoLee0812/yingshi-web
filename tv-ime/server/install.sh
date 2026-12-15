#!/bin/bash
# 把语音识别服务装成登录自启（launchd 托管），不动影视站
# 用法：bash tv-ime/server/install.sh [uninstall]
set -euo pipefail
LABEL=site.leolee.hangul-voice
DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$DIR/../.." && pwd)"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
DOMAIN="gui/$(id -u)"
if [[ "${1:-}" == "uninstall" ]]; then
  launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
  rm -f "$PLIST"; echo "已卸载"; exit 0
fi
NODE="$(command -v node)"
mkdir -p "$ROOT/.cache"
cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key><array><string>$NODE</string><string>$DIR/voice.mjs</string></array>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>10</integer>
  <key>StandardOutPath</key><string>$ROOT/.cache/hangul-voice.log</string>
  <key>StandardErrorPath</key><string>$ROOT/.cache/hangul-voice.log</string>
</dict></plist>
EOF
plutil -lint "$PLIST" >/dev/null
launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
for _ in 1 2 3 4 5 6; do launchctl bootstrap "$DOMAIN" "$PLIST" 2>/dev/null && break; sleep 1; done
for _ in $(seq 1 40); do curl -s -m 2 --noproxy '*' http://127.0.0.1:5297/ping && { echo; echo "已启动"; exit 0; }; sleep 0.25; done
echo "没起来，看日志：$ROOT/.cache/hangul-voice.log"; exit 1
