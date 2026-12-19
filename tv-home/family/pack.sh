#!/bin/bash
# 把给另一台投影仪装家庭版要用的东西凑成一个文件夹，带着电脑过去就能装，不用联网下载。
# 应用安装包和 VPN 配置从一台已经装好的投影仪上取（要 root）；封面用 .cache/home/covers 里的
# 用法：bash tv-home/family/pack.sh 已装好的投影仪IP:5555 放哪个文件夹
set -euo pipefail
cd "$(dirname "$0")/../.."
IP="$1"; OUT="$2"; D=(adb -s "$IP")
sh() { "${D[@]}" shell "$@" </dev/null | tr -d '\r'; }
bash tv-home/build.sh family >/dev/null 2>&1; bash tv-door/build.sh >/dev/null 2>&1
mkdir -p "$OUT/包/Spotify" "$OUT/素材/covers" "$OUT/素材/daily"
cp tv-home/out-family/family.apk "$OUT/包/桌面.apk"; cp tv-door/out/door.apk "$OUT/包/安装助手.apk"
one() { [ -e "$OUT/包/$2.apk" ] && return; local p; p=$(sh "pm path $1" | sed 's/package://' | head -1); "${D[@]}" pull "$p" "$OUT/包/$2.apk" </dev/null >/dev/null; }
one com.xiaodianshi.tv.yst 云视听小电视; one org.smarttube.stable YouTube; one com.netease.cloudmusic.tv 网易云音乐; one com.follow.clash VPN
# 影视（改过默认片源的包）和乐播投屏（官网电视版）是手工放进 包/ 的，这里不取
# Spotify 是拆开的几个包，只带中英文
sh "pm path com.spotify.tv.android" | sed 's/package://' | grep -v config.ko | while read -r p; do [ -e "$OUT/包/Spotify/$(basename "$p")" ] || "${D[@]}" pull "$p" "$OUT/包/Spotify/$(basename "$p")" </dev/null >/dev/null; done
# VPN 的订阅和选好的线路，装过去直接能用。里面有订阅地址，别发给别人
sh "su 0 tar -czf /sdcard/vpn.tgz -C /data/data/com.follow.clash files shared_prefs"
"${D[@]}" pull /sdcard/vpn.tgz "$OUT/包/VPN配置.tgz" </dev/null >/dev/null; sh "rm -f /sdcard/vpn.tgz"; chmod 600 "$OUT/包/VPN配置.tgz"
# 没有 root 的机器只能走系统的备份恢复，格式不同，另存一份。投影仪上会弹确认页，这里替你点
if [ ! -e "$OUT/包/VPN配置.ab" ]; then
  "${D[@]}" backup -f "$OUT/包/VPN配置.ab" -noapk com.follow.clash </dev/null >/dev/null 2>&1 & B=$!
  for i in $(seq 1 25); do sleep 1; sh "dumpsys window windows" | grep mCurrentFocus | grep -q backupconfirm && { sleep 2; sh "input tap 1440 1032"; break; }; done # 右下角「备份我的数据」
  wait $B
  chmod 600 "$OUT/包/VPN配置.ab"
fi
# 电脑连投影仪用的调试钥匙，单独一把，桌面也用它
[ -e "$OUT/包/钥匙/.android/adbkey" ] || { mkdir -p "$OUT/包/钥匙/.android"; adb keygen "$OUT/包/钥匙/.android/adbkey"; chmod 600 "$OUT/包/钥匙/.android/adbkey"; }
for p in com.fongmi.android.tv com.gitvdemo.video com.hpplay.happyplay.aw com.ktcp.video com.netease.cloudmusic.tv com.shafa.market com.spotify.tv.android com.tencent.qqmusictv com.xiaodianshi.tv.yst org.smarttube.stable; do
  [ -e ".cache/home/covers/$p.png" ] && cp ".cache/home/covers/$p.png" "$OUT/素材/covers/"
done
# 先带最近几天的必应壁纸，头一次没联网也有图看
H=$(sh "ls -d /sdcard/Android/data/site.leolee.home/files/daily /sdcard/Android/data/site.leolee.tv/files/daily 2>/dev/null" | head -1 || true)
for f in $(sh "ls $H"); do "${D[@]}" pull "$H/$f" "$OUT/素材/daily/$f" </dev/null >/dev/null; done
cp tv-home/family/config.json "$OUT/素材/"; cp tv-home/family/install.sh "$OUT/安装.sh"
du -sh "$OUT"; find "$OUT" -type f | sort
