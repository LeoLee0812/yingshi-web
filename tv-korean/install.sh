#!/bin/bash
# 把 out/ 里带韩语的 APK 推到投影仪并立刻生效。用法：bash install.sh [投影仪IP:端口]
# 以后每次开机由「一键清理」App 的 BootReceiver 跑 /data/local/ko/apply.sh
# 撤销：adb shell "su 0 rm -rf /data/local/ko"，然后重启投影仪
set -euo pipefail
cd "$(dirname "$0")"
# 不给地址就用影视站记着的投影仪地址
IP="${1:-$(python3 -c 'import json;print(json.load(open("../state/tv.json"))["ip"])'):5555}"
D=(adb -s "$IP")
"${D[@]}" shell 'su 0 mkdir -p /data/local/ko; mkdir -p /data/local/tmp/ko' </dev/null
for f in out/*.apk; do
  p=$(basename "$f" .apk)
  md5 -q "orig/$p.apk" > "out/$p.md5"
  # 已经盖着的先揭掉，不然会写进正在用的文件
  "${D[@]}" shell "t=\$(pm path $p | head -1 | sed s/package://); su 0 umount -l \$t 2>/dev/null; true" </dev/null
  "${D[@]}" push "$f" "out/$p.md5" /data/local/tmp/ko/ </dev/null >/dev/null
done
"${D[@]}" shell 'su 0 umount -l /system/etc/hosts 2>/dev/null; cat /system/etc/hosts; echo; echo "127.0.0.1 aerial.qust.me"; echo "::1 aerial.qust.me"' </dev/null | tr -d '\r' > out/hosts
"${D[@]}" push out/hosts /data/local/tmp/ko/ </dev/null >/dev/null
"${D[@]}" push apply.sh /data/local/tmp/ko/ </dev/null >/dev/null
"${D[@]}" shell 'su 0 sh -c "rm -f /data/local/ko/*; cp /data/local/tmp/ko/* /data/local/ko/; chmod 755 /data/local/ko; chmod 644 /data/local/ko/*; chcon -R u:object_r:system_file:s0 /data/local/ko; sh /data/local/ko/apply.sh"; rm -rf /data/local/tmp/ko' </dev/null
