#!/bin/bash
# 换回旧桌面 Aerial：旧版键盘、一键清理、相册的安装包在 .cache/apk-backup/。用法：bash tv-home/rollback.sh [投影仪IP:端口]
set -euo pipefail
cd "$(dirname "$0")/.."
IP="${1:-$(python3 -c 'import json;print(json.load(open("state/tv.json"))["ip"])'):5555}"
D=(adb -s "$IP"); B=.cache/apk-backup
sh() { "${D[@]}" shell "$@" </dev/null; }
sh "pm enable app.orchard.tv; pm enable site.leolee.clean"
# 新桌面得卸掉（主题那个地址旧键盘也要用，两个装不到一起）。应用顺序、主题先存一份，哪天再装回来还是原来的样子
sh "su 0 cp /data/data/site.leolee.home/shared_prefs/home.xml /sdcard/tv-home.xml" || true
"${D[@]}" uninstall site.leolee.home || true
"${D[@]}" install -r -d $B/hangul-1.20.apk
"${D[@]}" install -r -d -g $B/album-1.5.apk
sh "settings put secure enabled_accessibility_services app.orchard.tv/app.orchard.tv.guard.HomeGuardService:site.leolee.hangul/site.leolee.hangul.KeyGuard"
sh "monkey -p app.orchard.tv -c android.intent.category.LEANBACK_LAUNCHER 1" >/dev/null
echo "已换回 Aerial"
