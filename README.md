# 影视 · 영화관

![Node](https://img.shields.io/badge/Node-22+-3b2a1e?style=flat-square&logo=nodedotjs&logoColor=white)
![hls.js](https://img.shields.io/badge/hls.js-1.x-2f97dc?style=flat-square)
![只在本机](https://img.shields.io/badge/只在本机-127.0.0.1:5299-6c5543?style=flat-square)
![最近提交](https://img.shields.io/github/last-commit/LeoLee0812/yingshi-web?style=flat-square&label=最近提交)

在自己 Mac 上跑的影视网页版：聚合苹果CMS格式的采集接口，豆瓣榜单当首页，hls.js 播放，自带去广告、自动换线路、记播放进度。另有一套韩语界面（`/ko`），带韩语字幕查找。

> **免责声明**：本项目只是一个本地播放器，不提供、不存储任何视频内容，仓库里也不附带任何采集接口。接口由使用者自行配置，请只用于学习交流和个人观看，遵守所在地法律，不要部署到公网或用于传播。

## 快速开始

```bash
git clone https://github.com/LeoLee0812/yingshi-web.git
cd yingshi-web
npm ci
cp config/sources.example.json config/sources.json   # 然后把里面换成你自己的采集接口
npm start                                             # 打开 http://127.0.0.1:5299/
```

`config/sources.json` 的格式（每个接口是苹果CMS的 `/api.php/provide/vod/` 地址，`key` 随便起、不重复就行）：

```json
[
  { "key": "a", "name": "站点A", "api": "https://xxx.com/api.php/provide/vod/" },
  { "key": "b", "name": "站点B", "api": "https://yyy.com/api.php/provide/vod/" }
]
```

## 网页播放器

控制条照着 B 站做（`web/player.js`）：鼠标停 2 秒就收起，暂停时也一样，不挡字幕。带选集、倍速、音量、截图、画中画、网页全屏、全屏。

| 按键 | 做什么 |
| --- | --- |
| 空格 / 单击画面 | 暂停、继续 |
| ← → | 退 / 进 5 秒，长按 → 是 2 倍速 |
| ↑ ↓ | 音量（点过播放器或全屏时） |
| F / 双击画面 | 全屏 |
| M | 静音 |
| S / 相机按钮 | 截当前画面，自动放进剪贴板 |
| Q | 截图讲解台词（中文版在本机打开时，见下） |
| E | 打开 / 收起右侧讲解栏 |
| Shift+E | 讲解栏收工：整理进英语学习记录 |
| `[` `]` | 上一集 / 下一集 |
| 键盘或耳机的 ⏮ ⏭ | 上一集 / 下一集（Mac 自带键盘是 F7、F9） |
| fn+F7、fn+F8 | 上一集 / 下一集 |

### 看剧截图讲解（`web/enpanel.js`、`server/en.js`）

中文版在本机或局域网设备（手机 App / 局域网浏览器）打开时，桌面按 Q（或手机点「截图讲解」）暂停并截下当前画面，展开台词讲解栏（桌面与手机横屏在右侧分栏，手机竖屏在视频下方）：

1. 截图存到 `state/en-shots/`，用 macOS 自带的 Vision 认出画面上烧着的中英字幕（`scripts/subocr.swift`，第一次用时自动编译到 `.cache/bin/subocr`，不联网）
2. 只把认出来的字幕文字、片名集数和时刻发给大模型（不发图，快一倍，也不会照着画面编剧情），流式显示在讲解栏里；这一帧没字幕就提示往回一点再截（面板内可直接点「退 3 秒再截」）
3. 讲解栏底下可以接着追问或查词，上下文是这一段讲过的内容；刷新页面或换设备也还在
4. Shift+E 或「收工」：模型把这一段整理成笔记，服务端逐条调 `~/personal/en-notes/scripts/add.mjs` 写进英语学习记录并推送，然后清空开新的一段

模型走 OpenAI 兼容接口，在 `.env.local` 里配：`NINE_API_KEY`、`NINE_API_BASE`（默认 `https://plan.ninecompute.com/v1`），模型用 `YS_EN_MODEL` 换（默认 `deepseek-v4.1-flash`，关掉思考）。请求默认走本机代理，代理不通再直连。这些接口只放行本机和局域网私网地址。

## 登录自启（macOS）

```bash
bash scripts/install-launchd.sh             # 装成后台服务：登录自启、崩了自动拉起
bash scripts/install-launchd.sh uninstall   # 卸载
bash scripts/film.sh                        # 确保服务在跑并打开浏览器（film.sh 片名 = 直接搜）
```

改完代码重启：`launchctl kickstart -k gui/$(id -u)/site.leolee.film`。日志在 `.cache/server.log`。

## 手机 App（`phone-app/`）

和投影仪端独立维护的安卓手机壳（包名 `site.leolee.yingshi.phone`，应用名「影视」）：开机自动扫描局域网 `/24` 网段的 5299 端口找到这台 Mac（扫不到时可手动输入 IP），直接用现代 WebView 打开网页版，不走投影仪的降级脚本，也不会改动投影仪状态。

- **触屏播放器**：单击开关控制条；双击左 / 中 / 右分别快退 5 秒、暂停继续、快进 5 秒；长按画面 2 倍速播放；左右滑拖进度；全屏左 / 右侧上下滑调屏幕亮度与系统音量；全屏自动旋转横屏并避让挖孔；切后台自动暂停保存进度
- **截图讲解与追问答疑**：竖屏视频下方提供快捷条（截图讲解、-5s、答疑、截图、识图），全屏顶栏也带快捷入口；竖屏在视频下方展开讲解栏，横屏全屏在右侧分栏，软键盘弹出自动顶起输入框
- **原生截图与识图分享**（`YSPhone` 桥接 + `ShotProvider`）：「截图」把当前视频帧高清存入手机相册 `Pictures/影视截图`；「识图」自动暂停视频并拉起系统分享面板，直接把截图送去豆包、小爱、Google 识图、微信等应用

```bash
HOST=0.0.0.0 bash scripts/install-launchd.sh   # 服务改为局域网可访问（只放行内网地址）
bash phone-app/build.sh                         # 不用 Gradle，产物 phone-app/out/yingshi-phone.apk
adb install -r phone-app/out/yingshi-phone.apk
```

## 投影仪 / 电视 App

`tv-app/` 是一个很薄的安卓电视壳：开机自动在局域网里扫 5299 端口找到这台 Mac，打开韩国版，网页切到遥控器操作的电视模式（方向键找焦点、选片自动全屏、OK 暂停、左右快退快进按住加速、返回键退出全屏）。旧版 WebView 会拿到降级打包的脚本（`/app.legacy.js`）和 `web/tv.css`。

```bash
HOST=0.0.0.0 bash scripts/install-launchd.sh   # 服务改成局域网可访问（只放行内网地址）
bash tv-app/build.sh                            # 不用 Gradle，产物 tv-app/out/yingshi-tv.apk
```

手机浏览器打开 `http://Mac的IP:5299/remote` 也能输入片名推给电视。前端代码改了投影仪会自动刷新（全屏看片时等退出再刷）。

投影仪助手：App 开着时在投影仪上开 9988 端口（只认这台 Mac），`bash scripts/tv.sh apps|install x.apk|open 包名|shot` 可以看已装应用、推 APK、打开 App、截屏。装 App 仍要在电视上点确认。

### 桌面（`tv-home/`）

自己写的投影仪桌面，替掉了原来的第三方桌面。纯原生 Java，不带任何第三方库，桌面、按键守护、控制中心、主题、亮度睡眠、清理、照片同步都在一个进程里。按峰米的联发科 MT5862（四核 A53、Mali-G31 单核、1GB 内存、安卓 9）调的。

从上往下三层，都是五列对齐：右上角一条工具栏（换一批 / 主题 / 控制中心）、照片墙、应用。应用按「上」就是正上方那张照片，再上是工具栏。

| 按键 | 做什么 |
|---|---|
| 方向键 | 应用、照片、工具栏之间走；应用最左边再按左绕到最右 |
| 按住左键到头不放 | 拉出峰米自己的侧边设置栏（画面、声音、梯形校正） |
| 确认 | 打开应用；照片放大（左右换、返回放回去）；主题贴纸是彩蛋 |
| 长按确认 | 应用菜单：挪位置、隐藏、应用信息、卸载 |
| 主页键 | 回桌面；在桌面上就回到第一个 |
| **按住主页键** | 在哪个 App 里都能叫出控制中心，看片时调亮度、音量、睡眠不用退出来 |
| 全部应用键 | 切换韩语键盘 / 中文输入法，**连按两下**清内存 |
| 语音键 | 打韩语或有 App 在听写时，按住说话、松开出字 |

- **照片**：先放 24 小时内新传的 2 张，其余从以前的抽，抽完一遍才重来；5 分钟内连拍的一桌只放一张。半小时换一轮，也可以按「换一批」。选中时下面写哪天几点发的（`tv-shared/` 的 `When.java` 从文件名里认，早期的没有）
- **壁纸**：风景主题用必应最近 8 天的图，存在本机，断网也能换；圣诞、元旦和吉伊卡哇用自己的底图
- **主题**：风景 · 照片、圣诞（12 月 1 到 26 日）、元旦（12 月 27 到 1 月 3 日）、吉伊卡哇。面板里左右挑，后面的桌面跟着变；影视封面和影视里的配色一起换。圣诞的飘雪、彩灯，元旦的灯笼、金箔、烟花，还有各自的音乐，有一个单独开关；两个节的零点都会倒数放烟花
- **WiFi 防断网**（`Steady.java`）：路由器有好几个节点时会催投影仪换节点（802.11v），这块网卡一换就断。每次 WiFi 开启后连上，让 `wpa_supplicant` 不理这种请求（`disable_btm`），要 root
- **控制中心**：Switch、网络、设置、清理、对焦、屏保、语言、待机，加上音量、亮度、睡眠定时。亮度调的是投影仪的灯（`/sys/class/projector/misc/bl_value`，出厂 85，借本机 ADB 去写），调到头是熄灯听歌，再按任意键亮回来。睡眠一分钟一格，最后一分钟灯慢慢暗下去，到点待机
- **比心和新照片**：亮屏时每 15 秒问一次云端相册的 `GET /api/pulse?since=`。有人比心就满屏飘爱心，看片时先攒着，回桌面再放；有人发照片，右下角弹出黑色胶囊
- **开机**：把桌面叫出来，问一次韩语还是中文，15 秒后自动对焦，灯开到最亮（头天睡前调暗的不带到第二天），梯子没起来就喊一声

固件在包管理里写死了只有系统自带的 App 才能当默认桌面（带 `CATEGORY_HOME` 的启动会把第三方剔掉，指名道姓也不行），所以主页键靠无障碍服务接管，不改系统分区。

安装：

```bash
bash tv-ime/build.sh && bash tv-album/build.sh && bash tv-home/build.sh
bash tv-home/install.sh [投影仪IP:5555]     # 头一次：搬数据、授权、切过去
adb install -r tv-home/out/home.apk         # 以后更新只要这一句
bash tv-home/rollback.sh [投影仪IP:5555]    # 换回旧桌面（旧安装包在 .cache/apk-backup/）
```

私人的东西放 `.cache/home/`，不进仓库，`install.sh` 会推过去：`covers/包名.png` 应用封面（没有就用应用自带的横幅或图标）、`config.json` 应用顺序和天气城市：`{"order": ["包名", …], "hidden": [], "name.包名": "改个名", "place": "城市", "placeKo": "도시", "lat": "…", "lon": "…"}`。

改界面前先看这几条，都是实测踩出来的：

- 低内存机型上系统给每个 App 的显卡贴图缓存只有几 MB，一张整屏壁纸就超，超了每帧都重传，掉到 20 帧。大图一律走 `UI.vram()` 放进显存
- 官方的 `copy(Config.HARDWARE)` 搬一张整屏图要 330 毫秒还堵死绘制线程，`UI.vram()` 直接往显存缓冲里写，30 毫秒
- 文字阴影每帧都会重算模糊，一帧十几毫秒。带影子的字用 `UI.label()` 先画成图
- 开着梯形校正时系统合成也要显卡铺一遍，留给桌面的只有两层整屏左右。所以壁纸动画是逐级虚化（始终只铺一张），面板打开时后面存成图层直接调暗，不盖黑幕
- 按键守护收到按键要在 500 毫秒内应声，超时系统会把这个键又交给固件（主页键就会闪出空壳桌面）。「全部应用」键漏过去更糟：连按会被固件当成长按，它长按就是自动对焦。所以按键在单独的线程 `home-keys` 上应声，跟界面卡不卡无关；`onKeyEvent` 里只决定拦不拦，动界面的活一律 `post` 到主线程
- `am broadcast -a site.leolee.SWEET --es from 名字 --ei n 3` 能试飘爱心，加 `--ez photo true` 试新照片弹窗

### 键盘（`tv-ime/`）

- **韩语键盘**：两벌식，方向键选字母、OK 输入，双辅音单独一行。键盘开着时按住遥控器语音键说话、松开出字（遥控器只有按住语音键才送声音），声音发给局域网里的电脑用本地 whisper 识别，出字后自动按回车
- **语言**：每次开机弹一次「한국어 / 中文」，桌面图标和控制中心也能随时打开；系统语言和默认输入法一起换，桌面、影视跟着走

`bash tv-ime/build.sh` 会先跑组字和断句测试再打包。电脑上执行一次 `bash tv-ime/server/install.sh`（语音识别服务，端口 5297，和影视站分开跑）。投影仪上首次安装后执行：

```bash
P=site.leolee.hangul
adb shell ime enable $P/.HangulIme
for x in WRITE_SECURE_SETTINGS CHANGE_CONFIGURATION RECORD_AUDIO; do adb shell pm grant $P android.permission.$x; done
adb shell appops set $P WRITE_SETTINGS allow
adb shell settings put secure voice_recognition_service $P/.VoiceService
```

### 照片

图库同步（`tv-stickers/`）：`~/Pictures/投影仪贴图/` 下「照片」是精裁过的照片，「吉伊卡哇」「圣诞」是主题贴纸，自动抠图加白边（文件名带「卡片」的做成相框），由 `sync.py` 推到投影仪；`bash tv-stickers/install.sh` 让它盯着文件夹自动同步。主题素材放 `.cache/stickers/theme/`：`bg1.jpg` `bg3.jpg` `bg5.jpg` 底图（多放几张 `bg3-随便.jpg` 就轮着用）、`p1` `p3` `p4` `p5.jpg` 选择页预览；`.cache/stickers/tile/` 是影视在各套主题下的封面。都不进仓库。

相册（`tv-album/`）：照片存在投影仪本机，电脑关着、断了网也能看。照片以云端相册为准，由桌面的 `Cloud.java` 拉下来放进 `files/album`，云端加了就下载、删了就跟着删。`bash tv-album/build.sh` 打包，`adb install -r -g tv-album/out/album.apk` 安装（`-g` 给读照片的权限）。确认键放大，放大后 6 秒换一张；看大图时按「下」出现删除，按两次确认才删，云端和桌面上的一起删（要先装桌面，再装它）。预览图白边和大图左上角写发送时间，背景用桌面当前壁纸的虚化。

照片屏保（`tv-album/` 的 `AlbumDream`）：拍立得一张张放，五种转场洗牌轮着来（爱心打开、花瓣卷过、落下显影、翻面、光斑）。左下角时钟一分钟才重画一次（存成小图），静止时每秒 20 帧，换照片时才跟屏幕刷新走。设成系统屏保：`adb shell settings put secure screensaver_components site.leolee.album/.AlbumDream`。

云端相册（可选，另一个仓库）：照片存在私有对象存储里，Telegram 群里发的由机器人推上去，也能在网站上传。接口只用到四个：`GET /api/photos` 返回 `[{name, v, size}]`，`GET /p/web/<name>` 返回 JPG，`DELETE /api/photos/<name>` 删一张，`GET /api/pulse?since=` 问有没有人比心、发照片，都带 `Authorization: Bearer 钥匙`。在 `.cache/stickers/cloud.json` 写 `{"url": "网站地址", "token": "钥匙"}`（权限设 600），`sync.py` 会交给投影仪一次，之后投影仪联网就自己拉，不用电脑。电脑只往 `~/Pictures/我们的相册/` 下载原图备份，云端删掉的挪进里面的「已删除」。精裁过的照片想跟着相册一起删，在 `.cache/stickers/crops.json` 里记 `{"裁好的文件名": "相册里的名字"}`。

纪念日（`tv-shared/` 的 `Love.java`，日期只改这里）：第一天算第 1 天，每满 100 天一个节点，每年这天是周年。节点当天第一次回桌面撒一阵彩纸。

### 系统界面韩语（`tv-korean/`）

固件只带中英文，第三方资源覆盖包又要厂家签名，所以把译文（`words/包名.txt`）直接灌进 APK 的 `resources.arsc`，开机后用 bind mount 临时盖在原文件上，重启即还原，不改系统分区；原文件指纹对不上（升级过）就跳过。需要 userdebug 固件的 root。先用 `adb pull` 把原版 APK 放到 `tv-korean/orig/包名.apk`，再 `python3 tv-korean/build.py && bash tv-korean/install.sh`。以后每次开机由桌面的按键守护去执行。

### 用到的开源素材

桌面图标来自 [Lucide](https://lucide.dev)（ISC），时钟和数字用 [Inter](https://rsms.me/inter/)（OFL），裁成了只剩用到的字符。许可证在 `tv-home/licenses/`。
