#!/bin/bash
# 把桌面装到投影仪并切过去。用法：bash tv-home/install.sh [投影仪IP:端口]
# 先打好包：bash tv-ime/build.sh && bash tv-album/build.sh && bash tv-home/build.sh
# 头一次会把「一键清理」里的照片、贴纸和云端钥匙搬过来，再把旧桌面 Aerial 和「一键清理」停用（不卸载，rollback.sh 能换回去）。
# 以后更新只要 adb install -r tv-home/out/home.apk
set -euo pipefail
cd "$(dirname "$0")/.."
IP="${1:-$(python3 -c 'import json;print(json.load(open("state/tv.json"))["ip"])'):5555}"
D=(adb -s "$IP"); P=site.leolee.home; F=/sdcard/Android/data/$P/files
sh() { "${D[@]}" shell "$@" </dev/null; }
# 这一版带照片，只往自己那台上装：.cache/home/serial 里记着序列号，对不上就停
if [ -e .cache/home/serial ] && [ "$(sh getprop ro.serialno | tr -d '\r')" != "$(cat .cache/home/serial)" ]; then echo "这不是自己那台投影仪，不装。别的投影仪用家庭版：tv-home/family/"; exit 1; fi

# 键盘先装：新版把主题那个地址让出来了，桌面才接得住
"${D[@]}" install -r tv-ime/out/hangul.apk
"${D[@]}" install -r -g tv-home/out/home.apk
sh "mkdir -p $F"
FIRST=0
if [ "$(sh "[ -d $F/album ] && echo 1 || echo 0" | tr -d '\r')" = 0 ]; then
  FIRST=1; echo "搬照片和贴纸…"
  O=/sdcard/Android/data/site.leolee.clean/files
  sh "[ -d $O/album ] && cp -r $O/album $O/stickers $F/ || true; rm -rf $F/stickers/photo"
  # 上次退回旧桌面时存过应用顺序和主题的，用那份，不用电脑上的
  if [ "$(sh "[ -f /sdcard/tv-home.xml ] && echo 1 || echo 0" | tr -d '\r')" = 1 ]; then FIRST=0; fi
  # 云端地址、钥匙和每张照片的版本号也搬过来，就不用重新下载
  sh "su 0 sh -c 'S=/data/data/site.leolee.clean/shared_prefs/cloud.xml; K=/sdcard/tv-home.xml; T=/data/data/$P/shared_prefs; mkdir -p \$T; [ -f \$S ] && cp \$S \$T/cloud.xml; [ -f \$K ] && cp \$K \$T/home.xml && rm \$K; chown -R \$(stat -c %u:%g /data/data/$P) \$T; chmod 771 \$T; chmod 660 \$T/*.xml; restorecon -R \$T'" || true
fi
# 封面、必应壁纸、应用顺序这些私人的东西放在 .cache/home/，不进仓库。顺序和主题只在头一次给，以后在投影仪上调过的不冲掉
for d in covers daily $([ $FIRST = 1 ] && echo config.json); do
  if [ -e .cache/home/$d ]; then "${D[@]}" push .cache/home/$d $F/ </dev/null | tail -1; fi
done
"${D[@]}" install -r -g tv-album/out/album.apk
sh "settings put secure enabled_accessibility_services $P/$P.Keys; settings put secure accessibility_enabled 1"
sh "am start -n $P/.HomeActivity" | tail -1
sleep 3
sh "pm disable-user --user 0 app.orchard.tv; pm disable-user --user 0 site.leolee.clean" || true
echo "好了。想换回去：bash tv-home/rollback.sh"
