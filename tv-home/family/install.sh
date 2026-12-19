#!/bin/bash
# 给一台新的峰米投影仪装家庭版桌面和常用应用，从打开 ADB 到重启验收一条龙。
# 用法：bash 安装.sh [投影仪地址] [城市]
#   都可以不写：地址自己在局域网里找，城市按这条宽带的位置猜（天气用）
# 断了、停了就再跑一遍，装过的会跳过。每次的输出也记在「安装记录.txt」。
# 这个文件夹由 tv-home/family/pack.sh 凑出来，整个拷走就能用
set -uo pipefail
cd "$(dirname "$0")"
exec > >(tee -a 安装记录.txt) 2>&1
echo; echo "======== $(date '+%Y-%m-%d %H:%M') ========"

IP="${1:-}"; CITY="${2:-}"; FAIL=0; P=site.leolee.tv
step() { printf '\n【%s】\n' "$*"; }
ok()   { printf '  ✓ %s\n' "$*"; }
bad()  { printf '  ✗ %s\n' "$*"; FAIL=$((FAIL + 1)); }
note() { printf '  · %s\n' "$*"; }

ADB=$(command -v adb || true); [ -n "$ADB" ] || ADB="$HOME/Library/Android/sdk/platform-tools/adb"
[ -x "$ADB" ] || { echo "这台电脑上没有 adb，先运行：brew install android-platform-tools"; exit 1; }
for f in 包/桌面.apk 包/安装助手.apk 包/钥匙/.android/adbkey 素材/config.json; do [ -e "$f" ] || { echo "缺文件：${f}，这个文件夹没拷全"; exit 1; }; done

# 连投影仪单独用一把调试钥匙、单独开一个 adb 服务，不碰电脑平时用的那套。这把钥匙也会交给投影仪上的桌面，
# 正式版系统要授权时，投影仪上只用点一次「允许」
export ANDROID_ADB_SERVER_PORT=5038
KEYS="$PWD/包/钥匙"
X() { HOME="$KEYS" "$ADB" "$@"; }
D() { X -s "$IP:5555" "$@" </dev/null; }
S() { D shell "$@" 2>/dev/null | tr -d '\r'; }
front() { S "dumpsys window windows" | grep mCurrentFocus; }
port() { nc -z -G 1 "$1" "$2" >/dev/null 2>&1; }
mine() { ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null; }
# 在这台电脑所在的网段里，找开着某个端口的机器
sweep() {
  local me net i; me=$(mine) || return 0; net=${me%.*}
  for i in $(seq 1 254); do [ "$net.$i" = "$me" ] || { port "$net.$i" "$1" && echo "$net.$i"; } & done; wait
}

# ---------------------------------------------------------------- 一、找到投影仪，打开 ADB
step "1 找投影仪"
me=$(mine); [ -n "$me" ] || { echo "  这台电脑没连 Wi-Fi"; exit 1; }
PUSHED=""; TOLD=0
while true; do
  SOFA=""
  if [ -n "$IP" ]; then
    port "$IP" 5555 && break
    port "$IP" 8899 && SOFA="$IP"
  else
    for x in $(sweep 5555); do
      X connect "$x:5555" >/dev/null 2>&1
      if [ "$(X -s "$x:5555" shell getprop ro.product.device </dev/null 2>/dev/null | tr -d '\r')" = spiderman ]; then IP="$x"; break 2; fi
    done
    SOFA=$(sweep 8899 | head -1)
  fi
  if [ -n "$SOFA" ] && [ "$PUSHED" != "$SOFA" ]; then
    # 沙发管家判断内网的写法有毛病：地址中间两段是 206~209、216~219 这类的，它当成外网，一律不理
    if echo "$me" | cut -d. -f2,3 | tr . '\n' | grep -qE '^2[0-5][6-9]$'; then
      echo "  这个网的地址（${me}）沙发管家不认，推不了。两台都换到家里路由器的 Wi-Fi（192.168 开头的），再跑一遍"; exit 1
    fi
    code=$(curl -s --noproxy '*' -m 60 -o /dev/null -w '%{http_code}' -F "file1=@包/安装助手.apk;type=application/vnd.android.package-archive;filename=door.apk" "http://$SOFA:8899/")
    if [ "$code" = 200 ]; then
      PUSHED="$SOFA"; IP="$SOFA"
      ok "找到了 ${SOFA}，「安装助手」推过去了。下面几步用遥控器做，这边一直等着："
      echo "      a. 弹出「确认安装此应用吗」，按确认键；装好后按「右」选「打开」"
      echo "      b. 点第 1 个按钮，一直按「下」到最底的「内部版本号」，连按 10 下确认键，再按返回"
      echo "      c. 点第 2 个按钮，按 6 次「下」到「USB 调试」，按确认键打开，弹窗选「确定」"
      echo "      没弹安装提示：按 Control+C 停掉这边，重新打开沙发管家，再跑一遍"
    else note "推送没成功（${code}），几秒后再试"; fi
  elif [ -z "$SOFA$PUSHED" ] && [ $TOLD = 0 ]; then
    TOLD=1
    note "还没找到。投影仪和这台电脑连同一个 Wi-Fi，然后在投影仪上打开「沙发管家」别退出，这边会自动发现"
    note "投影仪上是一整屏「一键升级」的话别点它：按遥控器的「全部应用」键，左边弹出来的栏里往下找橙色沙发图标"
  fi
  printf '.'; sleep 4
done
printf '\n'
X connect "$IP:5555" >/dev/null 2>&1
for i in $(seq 1 60); do
  st=$(X -s "$IP:5555" get-state 2>&1 </dev/null); [ "$st" = device ] && break
  [ "$i" = 2 ] && note "看一眼投影仪：弹出「允许 USB 调试吗」的话，先勾上「一律允许」，再点「确定」"
  [ $((i % 7)) = 0 ] && X disconnect "$IP:5555" >/dev/null 2>&1 # 点过允许以后，有时要断开重连才认
  sleep 2; X connect "$IP:5555" >/dev/null 2>&1
done
[ "${st:-}" = device ] || { echo "  连不上 ${IP}：$st"; exit 1; }
MODEL=$(S getprop ro.product.device); FW=$(S getprop ro.build.version.incremental)
ok "连上了：${IP}，型号 ${MODEL}，系统版本 $FW"
if S "pm path site.leolee.home" | grep -q package: && [ "${FORCE:-}" != 1 ]; then echo "  这台装的是另一版桌面，家庭版不往上装。认错机器了的话，把要装的那台的地址写在命令后面"; exit 1; fi
[ "$MODEL" = spiderman ] || note "型号跟试装时用的那台（spiderman）不一样，有的步骤可能不灵，照样往下走"
[ "$FW" = 3.0.3.1240 ] || note "系统版本跟试装时用的那台（3.0.3.1240）不一样，多留意后面打 ✗ 的"
ROOT=0; [ "${NOROOT:-}" != 1 ] && S "su 0 id" | grep -q 'uid=0' && ROOT=1
[ $ROOT = 1 ] || note "这台的系统是正式版，没有 root。亮度只有标准和省电两档，对焦走系统自己的页面，别的都一样"

# ---------------------------------------------------------------- 二、装应用
step "2 装应用（一共 190 MB，要两三分钟）"
put() {
  local name="$1" pkg="$2" out; shift 2
  [ -e "$1" ] || { bad "${name}：安装包不在"; return 1; }
  if [ "$pkg" != $P ] && S "pm path $pkg" | grep -q package:; then ok "${name}（已经有了）"; return 0; fi
  if [ $# -gt 1 ]; then out=$(D install-multiple -r "$@" 2>&1)
  elif [ "$pkg" = $P ]; then out=$(D install -r -g "$1" 2>&1)
  else out=$(D install -r "$1" 2>&1); fi
  case "$out" in *Success*) ok "$name";; *) bad "$name 没装上：$(printf '%s' "$out" | tail -1)"; return 1;; esac
}
HADVPN=0; S "pm path com.follow.clash" | grep -q package: && HADVPN=1
put 桌面 $P 包/桌面.apk || exit 1
put 云视听小电视 com.xiaodianshi.tv.yst 包/云视听小电视.apk
put YouTube org.smarttube.stable 包/YouTube.apk
put 网易云音乐 com.netease.cloudmusic.tv 包/网易云音乐.apk
put Spotify com.spotify.tv.android 包/Spotify/*.apk
put VPN com.follow.clash 包/VPN.apk
put 影视 com.fongmi.android.tv 包/影视.apk # 片源已经烧在包里，装上就有
# 乐播是系统自带的，版本老，用官网的电视版盖上去（签名一样）
if [ -e 包/乐播投屏.apk ]; then D install -r 包/乐播投屏.apk 2>&1 | grep -q Success && ok "乐播投屏（升到新版）" || note "乐播投屏没升成，用系统自带的老版，不碍事"; fi

# ---------------------------------------------------------------- 三、桌面
step "3 换桌面"
F=/sdcard/Android/data/$P/files
if [ -z "$CITY" ]; then # 按宽带的位置猜城市。走代理会猜到国外去，所以直连
  CITY=$(curl -s --noproxy '*' -m 8 https://myip.ipip.net | python3 -c 'import sys,re;m=re.search(r"来自于：\s*中国\s+(\S+)\s+(\S+)",sys.stdin.read());print(m.group(2) if m else "")')
fi
if [ -z "$CITY" ] && [ -t 0 ]; then printf '  这边是哪个城市（天气用，比如 北京，直接回车就不显示天气）：'; read -r CITY; fi
GEO=""
if [ -n "$CITY" ]; then
  Q=$(python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1]))' "$CITY")
  for px in direct proxy; do
    U="https://geocoding-api.open-meteo.com/v1/search?name=$Q&count=10&language=zh&format=json"
    GEO=$(if [ $px = direct ]; then curl -s --noproxy '*' -m 12 "$U"; else curl -s -m 12 "$U"; fi | python3 -c '
import json,sys
try: l=[x for x in json.load(sys.stdin).get("results",[]) if x.get("country_code")=="CN"]
except Exception: l=[]
if l: b=max(l,key=lambda x:x.get("population") or 0); print(round(b["latitude"],4),round(b["longitude"],4))')
    [ -n "$GEO" ] && break
  done
  [ -n "$GEO" ] && ok "天气按「${CITY}」显示" || note "没查到「${CITY}」的位置，先不显示天气；回头换个写法再跑一遍：bash 安装.sh $IP 城市名"
fi
S "mkdir -p $F"
D push 素材/covers 素材/daily $F/ >/dev/null 2>&1 || bad "封面和壁纸没推过去"
D push "$KEYS/.android/adbkey" $F/adbkey >/dev/null 2>&1
NEW=1; [ "$(S "settings get global tv_home_ready")" = 1 ] && NEW=0
T=$(mktemp); python3 - "$CITY" "$GEO" $NEW "${NOROOT:-}" > "$T" <<'PY'
import json,sys
city,geo,new,noroot=sys.argv[1:]; j=json.load(open('素材/config.json',encoding='utf-8')) if new=='1' else {}  # 重跑时不动已经调过的应用顺序
if geo: j.update(place=city,lat=geo.split()[0],lon=geo.split()[1])
if noroot: j['noroot']=True
print(json.dumps(j,ensure_ascii=False))
PY
D push "$T" $F/config.json >/dev/null 2>&1; rm -f "$T"
S "settings put secure enabled_accessibility_services $P/site.leolee.home.Keys; settings put secure accessibility_enabled 1; am start -n $P/site.leolee.home.HomeActivity; settings put global tv_home_ready 1" >/dev/null
sleep 4
# 换下来的原厂东西：原来的桌面（会弹升级提示）、自带屏保、自动更新、用不上的工具。只是停用，pm enable 能找回来
OLD=$(S "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME" | grep / | sed 's#/.*##; s/ //g' | sort -u | grep -vE "^(com\.android\.tv\.settings|site\.leolee\..*)$")
for x in $OLD cn.formovie.fengos.desktop com.formovie.screensaver com.formovie.apps.update cn.formovie.fengos.usermanual cn.formovie.fengos.jdiot jd.video.basecomponent \
         cn.formovie.fengos.iot com.formovie.devicestat com.formovie.fmtest com.formovie.fmsettings com.mediatek.wwtv.mediaplayer com.xiaomi.smarthome.tv; do
  S "pm path $x" | grep -q package: || continue
  S "pm disable-user --user 0 $x" | grep -q disabled || note "$x 停不掉，不碍事"
done
echo "$OLD" | grep -q tvfengmi && note "原来的桌面就是「奇异果」，一起停用了。还想看爱奇艺，从沙发管家里装一个「银河奇异果」"
S "settings put secure screensaver_enabled 1; settings put secure screensaver_components $P/site.leolee.home.SceneDream; settings put system screen_off_timeout 300000"
S "settings put system fm_boot_source_enable false" # 开机别直接跳到 HDMI
S "settings put global fm_system_ai_auto_keystone 0" # 开机别自动校正，会清掉手动调好的四角
# 原厂的开机对焦会在每次回桌面时误触发，改由桌面开机后对一次。没有 root 时桌面叫不动对焦，就留着原厂的
[ $ROOT = 1 ] && S "settings put global fm_system_ai_auto_focus 0; settings put system fm_system_ai_auto_focus 0"
ok "桌面换好了"

# ---------------------------------------------------------------- 四、VPN
step "4 VPN"
S "appops set com.follow.clash ACTIVATE_VPN allow; dumpsys deviceidle whitelist +com.follow.clash" >/dev/null
if [ $HADVPN = 1 ]; then ok "以前就装着，配置不动"
elif [ $ROOT = 1 ]; then
  D push 包/VPN配置.tgz /sdcard/vpn.tgz >/dev/null 2>&1
  S "su 0 sh -c 'T=/data/data/com.follow.clash; am force-stop com.follow.clash; tar -xzf /sdcard/vpn.tgz -C \$T && chown -R \$(stat -c %u:%g \$T) \$T/files \$T/shared_prefs && restorecon -R \$T && echo good; rm -f /sdcard/vpn.tgz'" | grep -q good && ok "线路配置搬过去了" || bad "线路配置没搬成"
else
  # 没有 root 就走系统自带的备份恢复：投影仪上会弹一个确认页，脚本替你点
  note "投影仪上会弹「恢复」的确认页，脚本自己会点，先别动遥控器"
  S "am force-stop com.follow.clash"; D restore 包/VPN配置.ab >/dev/null 2>&1 & R=$!
  DONE=0
  for i in $(seq 1 25); do sleep 1; front | grep -q backupconfirm && { sleep 2; S "input tap 1440 1032"; DONE=1; break; }; done # 右下角「恢复我的数据」
  [ $DONE = 1 ] && for i in $(seq 1 90); do kill -0 $R 2>/dev/null || break; sleep 2; done || kill $R 2>/dev/null
  [ $DONE = 1 ] && ok "线路配置恢复过去了" || bad "没等到恢复的确认页"; sleep 2
fi
S "settings put secure always_on_vpn_app com.follow.clash; settings put secure always_on_vpn_lockdown 0"
tunnel() { for i in $(seq 1 25); do S "ip addr show tun0" | grep -q inet && return 0; sleep 2; done; return 1; }
youtube() { # 从电脑借道投影仪的 VPN 端口访问一次 YouTube
  local r=""; D forward tcp:17890 tcp:7890 >/dev/null 2>&1
  for i in 1 2 3 4 5; do r=$(curl -s -o /dev/null -w '%{http_code}' -m 15 -x http://127.0.0.1:17890 https://www.youtube.com/generate_204); [ "$r" = 204 ] && break; sleep 3; done
  D forward --remove tcp:17890 >/dev/null 2>&1; [ "$r" = 204 ]
}
S "ip addr show tun0" | grep -q inet || S "am start -a com.follow.clash.action.START -n com.follow.clash/.QuickActionActivity" >/dev/null
tunnel && ok "VPN 连上了" || bad "VPN 没起来"
youtube && ok "YouTube 能打开" || bad "YouTube 打不开，多半是线路的事，看手册"

# ---------------------------------------------------------------- 五、重启验收
step "5 重启一次，看开机是不是直接进新桌面（约一分钟）"
S "pm uninstall site.leolee.door" >/dev/null
D reboot >/dev/null 2>&1; sleep 25
for i in $(seq 1 50); do X connect "$IP:5555" >/dev/null 2>&1; [ "$(S getprop sys.boot_completed)" = 1 ] && break; sleep 3; done
[ "$(S getprop sys.boot_completed)" = 1 ] && ok "开机了，电脑还连得上" || bad "重启后连不上了：看看投影仪开着没、地址变没变"
home() { for i in $(seq 1 45); do front | grep -q "$P/" && return 0; sleep 2; done; return 1; }
home && ok "开机直接进新桌面" || bad "开机后前台不是新桌面：$(front | sed 's/.*u0 //')"
S "dumpsys accessibility" | grep -q "桌面按键守护" && ok "遥控器按键守护在跑" || bad "按键守护没跑起来，主页键会不管用"
tunnel && ok "VPN 开机自己连上了" || bad "VPN 开机没自己连上"
youtube && ok "YouTube 能打开" || bad "YouTube 打不开"
S "logcat -d -s LeoHome" | grep -q "本机 ADB 没跑成：java.lang.Exception: 没有授权" && bad "桌面没拿到调试授权：清理、待机会不灵，看手册" || ok "桌面的清理、待机能用"
for x in "云视听小电视 com.xiaodianshi.tv.yst" "YouTube org.smarttube.stable" "网易云音乐 com.netease.cloudmusic.tv" "Spotify com.spotify.tv.android"; do
  S "pm path ${x#* }" | grep -q package: && ok "${x% *}" || bad "${x% *} 没装上"
done

step "结果"
if [ $FAIL = 0 ]; then echo "  全部通过。剩下的用遥控器在投影仪上做：各个应用登录、画面摆正，看手册第 4 步。"
else echo "  有 $FAIL 项没过，往上翻带 ✗ 的。多数情况再跑一遍就好：bash 安装.sh $IP"; fi
X kill-server >/dev/null 2>&1
