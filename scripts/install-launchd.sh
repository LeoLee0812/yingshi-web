#!/bin/bash
# 把本地影视站装成 macOS 登录自启的后台服务（launchd 托管，崩了自动拉起，默认只监听 127.0.0.1）
# 用法：bash scripts/install-launchd.sh            安装并启动
#       bash scripts/install-launchd.sh uninstall  卸载
# 可选环境变量：LABEL（服务名，默认 site.leolee.film）、PORT（默认 5299）、YS_PROXY（代理地址，默认 http://127.0.0.1:7897；填 off 不走代理）
#               HOST（填 0.0.0.0 让局域网里的投影仪 App 连进来，只放行内网地址；默认 127.0.0.1）
set -euo pipefail

LABEL="${LABEL:-site.leolee.film}"
DIR="$(cd "$(dirname "$0")/.." && pwd)"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
DOMAIN="gui/$(id -u)"
PORT="${PORT:-5299}"
HOST="${HOST:-127.0.0.1}"

if [[ "${1:-}" == "uninstall" ]]; then
  launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
  rm -f "$PLIST"
  echo "已卸载"
  exit 0
fi

NODE="$(command -v node || true)"
if [[ -z "$NODE" ]]; then echo "没找到 node，先装 Node 22 以上（brew install node@22）"; exit 1; fi
mkdir -p "$DIR/.cache" "$HOME/Library/LaunchAgents"

PROXY_XML=""
if [[ -n "${YS_PROXY:-}" ]]; then PROXY_XML="<key>YS_PROXY</key><string>$YS_PROXY</string>"; fi

cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key><array><string>$NODE</string><string>server/index.js</string></array>
  <key>WorkingDirectory</key><string>$DIR</string>
  <key>EnvironmentVariables</key>
  <dict>
    <key>PATH</key><string>$(dirname "$NODE"):/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
    <key>PORT</key><string>$PORT</string>
    <key>HOST</key><string>$HOST</string>
    $PROXY_XML
  </dict>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>10</integer>
  <key>StandardOutPath</key><string>$DIR/.cache/server.log</string>
  <key>StandardErrorPath</key><string>$DIR/.cache/server.log</string>
</dict>
</plist>
EOF
plutil -lint "$PLIST" >/dev/null
launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
# bootout 是异步的，紧接着 bootstrap 常报 Input/output error，等一下重试
for i in 1 2 3 4 5 6; do launchctl bootstrap "$DOMAIN" "$PLIST" 2>/dev/null && break; sleep 1; done
for _ in $(seq 1 40); do curl -s -m 2 -o /dev/null --noproxy '*' "http://127.0.0.1:$PORT/api/status" && break; sleep 0.25; done
if curl -s -m 2 -o /dev/null --noproxy '*' "http://127.0.0.1:$PORT/api/status"; then
  echo "已安装并启动：http://127.0.0.1:$PORT/"
else
  echo "服务没起来，看日志：tail -20 $DIR/.cache/server.log"; exit 1
fi
