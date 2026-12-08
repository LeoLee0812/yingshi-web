#!/bin/bash
# 确保本地影视站在跑（launchd 托管），然后用默认浏览器打开
# 用法：film.sh              打开首页
#       film.sh 韩|ko|한     打开韩国版
#       film.sh <片名>        直接搜索（片名里有韩文就在韩国版里搜）
#       film.sh stop         停掉服务（下次运行会再拉起来）
set -uo pipefail

PORT="${PORT:-5299}"
LABEL="${LABEL:-site.leolee.film}"
DOMAIN="gui/$(id -u)"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
DIR="$(cd "$(dirname "$0")/.." && pwd)"
BASE="http://127.0.0.1:$PORT"

up() { curl -s -m 2 -o /dev/null --noproxy '*' "$BASE/api/status"; }

if [[ "${1:-}" == "stop" ]]; then
  if launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null; then echo "已停止"; else echo "服务本来就没在跑"; fi
  exit 0
fi

if ! up; then
  if [[ ! -f "$PLIST" ]]; then
    bash "$DIR/scripts/install-launchd.sh" || exit 1
  elif launchctl print "$DOMAIN/$LABEL" >/dev/null 2>&1; then
    launchctl kickstart -k "$DOMAIN/$LABEL"
  else
    launchctl bootstrap "$DOMAIN" "$PLIST"
  fi
  for _ in $(seq 1 40); do up && break; sleep 0.25; done
  if ! up; then
    echo "启动失败，日志末尾："
    tail -20 "$DIR/.cache/server.log" 2>/dev/null
    exit 1
  fi
fi

URL=$(python3 -I - "$BASE" "$*" <<'EOF'
import sys, urllib.parse, re
base, arg = sys.argv[1], sys.argv[2].strip()
if not arg:
    print(base + '/')
elif arg.lower() in ('ko', 'kr', '韩', '韩国', '韩国版', '韩语', '한', '한국', '한국어'):
    print(base + '/ko')
else:
    ko = re.search(r'[가-힣]', arg)
    print(f"{base}{'/ko' if ko else '/'}#/search?q={urllib.parse.quote(arg)}")
EOF
)
open "$URL"
echo "$URL"
