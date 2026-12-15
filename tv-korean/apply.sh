#!/system/bin/sh
# 在投影仪上以 root 跑：把带韩语的 APK 临时盖在原文件上（bind mount），重启就还原，不改系统分区。
# 先核对原文件指纹：系统或 App 升级后对不上就跳过，也避免重复盖。
cd /data/local/ko || exit 1
# 永久关掉 Aerial 桌面的更新检查（更新会冲掉韩语）：把它的更新网址指到本机，再清掉已经查到的新版本记录
if [ -f hosts ] && ! grep -q aerial.qust.me /system/etc/hosts; then
  mount -o bind /data/local/ko/hosts /system/etc/hosts && echo "已关更新"
  h=$(pidof app.orchard.tv); [ -n "$h" ] && kill -9 $h
  rm -f /data/data/app.orchard.tv/shared_prefs/updates.xml*
fi
for f in *.apk; do
  p=${f%.apk}
  t=$(pm path $p | head -1 | sed 's/package://')
  [ -n "$t" ] || continue
  [ "$(md5sum $t | cut -d' ' -f1)" = "$(cat $p.md5)" ] || { echo "$p 跳过"; continue; }
  mount -o bind /data/local/ko/$f $t && echo "$p 已加韩语"
  # 让它用新文件重开。只结束进程，不强停（强停会关掉它的无障碍守护）
  k=$(pidof $p); [ -n "$k" ] && kill $k
done
