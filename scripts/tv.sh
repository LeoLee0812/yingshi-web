#!/bin/bash
# 遥控投影仪上的「영화관 影视」App 助手（App 开着才能用，地址从影视站记录里取）
# 用法：
#   bash scripts/tv.sh info              设备信息
#   bash scripts/tv.sh apps              已装应用（系统应用标 *）
#   bash scripts/tv.sh install x.apk     推 APK 过去，电视上点「安装」
#   bash scripts/tv.sh open 包名          打开某个 App（不带包名 = 回到影视）
#   bash scripts/tv.sh shot [输出.jpg]    截屏，默认存到 .cache/tv-shot.jpg
#   bash scripts/tv.sh intent action [包名/类名]   按 action 或组件打开任意页面
#   bash scripts/tv.sh pkgs              全部包名（含无图标的系统应用）
set -euo pipefail
DIR="$(cd "$(dirname "$0")/.." && pwd)"
C=(curl -s --noproxy '*')
TV=$("${C[@]}" -m 3 http://127.0.0.1:${PORT:-5299}/api/tv) || { echo "影视站没在跑"; exit 1; }
IP=$(printf '%s' "$TV" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d.get("ip",""))' 2>/dev/null || true)
[[ -z "$IP" ]] && { echo "还没收到投影仪的信息：在投影仪上打开「영화관 影视」"; exit 1; }
A="http://$IP:9988"

case "${1:-apps}" in
  info) "${C[@]}" -m 5 "$A/ping" | python3 -m json.tool ;;
  apps)
    "${C[@]}" -m 10 "$A/apps" | python3 -c '
import sys, json
apps = sorted(json.load(sys.stdin)["apps"], key=lambda a: (a["system"], a["label"]))
for a in apps:
    print(("* " if a["system"] else "  ") + f"{a['"'"'label'"'"']:<18} {a['"'"'pkg'"'"']:<44} {a.get('"'"'version'"'"') or '"'"''"'"'}  {a.get('"'"'mb'"'"',0)}MB")
' ;;
  install)
    [[ -f "${2:-}" ]] || { echo "给个 APK 文件"; exit 1; }
    "${C[@]}" -m 600 -X POST --data-binary @"$2" -H 'content-type: application/vnd.android.package-archive' "$A/install"; echo
    echo "到投影仪上点「安装」；如果弹出「安装未知应用」设置页，把「영화관 影视」打开再重推一次" ;;
  intent) "${C[@]}" -m 5 -X POST "$A/intent?action=${2:-}&cmp=${3:-}"; echo ;;
  pkgs) "${C[@]}" -m 10 "$A/pkgs" | python3 -c 'import sys,json;print("\n".join(sorted(json.load(sys.stdin)["pkgs"])))' ;;
  open) "${C[@]}" -m 5 -X POST "$A/launch?pkg=${2:-}"; echo ;;
  shot)
    OUT="${2:-$DIR/.cache/tv-shot.jpg}"
    code=$("${C[@]}" -m 15 -o "$OUT" -w '%{http_code}' "$A/screenshot")
    if [[ "$code" == 409 ]]; then echo "投影仪上弹了「开始截取」：勾上「不再显示」点「立即开始」，再跑一次"; rm -f "$OUT"; exit 2; fi
    [[ "$code" == 200 ]] && echo "$OUT" || { echo "截屏失败 HTTP $code"; exit 1; } ;;
  *) sed -n '2,10p' "$0" ;;
esac
