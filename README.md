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

## 登录自启（macOS）

```bash
bash scripts/install-launchd.sh             # 装成后台服务：登录自启、崩了自动拉起
bash scripts/install-launchd.sh uninstall   # 卸载
bash scripts/film.sh                        # 确保服务在跑并打开浏览器（film.sh 片名 = 直接搜）
```

改完代码重启：`launchctl kickstart -k gui/$(id -u)/site.leolee.film`。日志在 `.cache/server.log`。

## 投影仪 / 电视 App

`tv-app/` 是一个很薄的安卓电视壳：开机自动在局域网里扫 5299 端口找到这台 Mac，打开韩国版，网页切到遥控器操作的电视模式（方向键找焦点、选片自动全屏、OK 暂停、左右快退快进按住加速、返回键退出全屏）。旧版 WebView 会拿到降级打包的脚本（`/app.legacy.js`）和 `web/tv.css`。

`tv-ime/` 是投影仪的韩语键盘 + 语言切换 + 按键守护，三件事放一个 App 里省内存：

- **韩语键盘**：两벌식，方向键选字母、OK 输入，双辅音单独一行。键盘开着时按住遥控器语音键说话、松开出字（遥控器只有按住语音键才送声音），声音发给局域网里的电脑用本地 whisper 识别，出字后自动按回车
- **语言**：每次开机弹一次「한국어 / 中文」，桌面图标也能随时打开；系统语言和默认输入法一起换，影视 App 跟着系统语言进韩国版或中文版
- **按键守护**（无障碍服务）：「全部应用」键一键切换韩语键盘 / 中文输入法；主页键直接回 Aerial 桌面，不经过固件自带桌面；无操作到点启动系统里选的屏保（固件只喊自带的那个），接 HDMI 或有声音时不启动

`bash tv-ime/build.sh` 会先跑组字和断句测试再打包。电脑上执行一次 `bash tv-ime/server/install.sh`（语音识别服务，端口 5297，和影视站分开跑）。投影仪上首次安装后执行：

```bash
P=site.leolee.hangul
adb shell ime enable $P/.HangulIme
for x in WRITE_SECURE_SETTINGS CHANGE_CONFIGURATION RECORD_AUDIO; do adb shell pm grant $P android.permission.$x; done
adb shell appops set $P WRITE_SETTINGS allow
adb shell settings put secure voice_recognition_service $P/.VoiceService
# 已有别的无障碍服务时用冒号接在后面，别覆盖掉
adb shell settings put secure enabled_accessibility_services app.orchard.tv/app.orchard.tv.guard.HomeGuardService:$P/$P.KeyGuard
```

```bash
HOST=0.0.0.0 bash scripts/install-launchd.sh   # 服务改成局域网可访问（只放行内网地址）
bash tv-app/build.sh                            # 不用 Gradle，产物 tv-app/out/yingshi-tv.apk
```

手机浏览器打开 `http://Mac的IP:5299/remote` 也能输入片名推给电视。前端代码改了投影仪会自动刷新（全屏看片时等退出再刷）。

投影仪助手：App 开着时在投影仪上开 9988 端口（只认这台 Mac），`bash scripts/tv.sh apps|install x.apk|open 包名|shot` 可以看已装应用、推 APK、打开 App、截屏。装 App 仍要在电视上点确认。

系统界面韩语化（`tv-korean/`）：固件只带中英文，第三方资源覆盖包又要厂家签名，所以把译文（`words/包名.txt`）直接灌进 APK 的 `resources.arsc`，开机后用 bind mount 临时盖在原文件上，重启即还原，不改系统分区；原文件指纹对不上（升级过）就跳过。需要 userdebug 固件的 root。先用 `adb pull` 把原版 APK 放到 `tv-korean/orig/包名.apk`，再 `python3 tv-korean/build.py && bash tv-korean/install.sh`。以后每次开机由按键守护叫 `tv-clean/`（一键清理，自带本机 ADB 通道）去执行。

贴图壁纸（`tv-stickers/` + `tv-clean/` 的 `Stickers.java`）：`~/Pictures/投影仪贴图/` 下「照片」做成五种相框，「吉伊卡哇」「噜噜噜妹」「像素小家伙」「圣诞」是四套主题的贴纸，自动抠图加白边（文件名带「卡片」的做成相框），由 `sync.py` 推到投影仪图库；`bash tv-stickers/install.sh` 让它盯着文件夹自动同步。选图、摆放、传给 Aerial 桌面都在投影仪上做：底图和贴纸跟着主题走，4 张照片 + 2 张贴纸半小时换一轮：先放 24 小时内新传的 2 张，其余从以前的抽，抽完一遍才重新洗。控制中心正下方有「换一批」按钮，按一下马上换。

桌面主题：控制中心左边的「主题」按钮（在控制中心上按「左」）打开选择页，四套加「每天轮换」，壁纸、贴纸、飘的东西、影视封面和影视里的配色一起换。素材放 `.cache/stickers/theme/`：`bg0~3.jpg` 底图、`p0~4.jpg` 选择页预览、`names.json` 名字（`{"zh": [5 个], "ko": [5 个]}`），由 `sync.py` 推过去，不进仓库；没放就用必应当底图。影视打开时向 `tv-ime` 的 `ThemeProvider` 问现在是哪套。

亮度：控制中心展开后，下沿接一条亮度，在最后一行再按「下」就到，左右调，调到头是熄灯，熄灯后按任意键亮回来。投影仪自带设置里的「亮度」只改画面明暗，真正的灯在 `/sys/class/projector/misc/bl_value`（出厂 85），`tv-clean` 的 `LampService` 借本机 ADB 去写。重开机后由按键守护补上次的亮度。

桌面照片放大看：桌面第一排按「上」选中壁纸上的照片（浮起加白框），左右换，确认键放大，再按「上」到「换一批」按钮，再上才是控制中心；从控制中心按「下」也先到按钮。吉伊卡哇贴纸同样能选，按确认是彩蛋。`tv-clean` 每次换壁纸把照片位置写进 `files/spots.json`，`tv-ime` 的 `PhotoPicker.java` 照着位置盖一层画出来；大图由 `sync.py` 放在 `stickers/full/`。

照片屏保（`tv-album/` 的 `AlbumDream`）：拍立得一张张放，五种转场洗牌轮着来（爱心打开、花瓣卷过、落下显影、翻面、光斑）。左下角时钟一分钟才重画一次（存成小图），静止时每秒 20 帧，换照片时才跟屏幕刷新走。设成系统屏保：`adb shell settings put secure screensaver_components site.leolee.album/.AlbumDream`。

相册（`tv-album/`）：照片存在投影仪本机，电脑关着、断了网也能看。照片以云端相册为准，由 `tv-clean` 的 `Cloud.java` 拉下来放进 `files/album`，云端加了就下载、删了就跟着删。`bash tv-album/build.sh` 打包，`adb install -r -g tv-album/out/album.apk` 安装（`-g` 给读照片的权限）。确认键放大，放大后 6 秒换一张；看大图时按「下」出现删除，按两次确认才删，云端和桌面上的一起删（要先装 `tv-clean`，再装它）。

纪念日（`tv-shared/` 的 `Love.java`，日期只改这里）：第一天算第 1 天，每满 100 天一个节点，每年这天是周年。节点当天第一次回桌面撒一阵彩纸。桌面和屏保上的「在一起第 N 天」牌子按用户要求撤了（`KeyGuard.badge()` 留着空壳，要恢复只改那一行）。

照片时间（`tv-shared/` 的 `When.java`）：群里和网站传的照片名字里带发送时间（Telegram 会抹掉拍摄时间，只能用发送时间），相册预览图的白边和大图左上角写「12月17日 周四 00:57」，桌面上只有选中照片放大时才写；早期的 001~039 没有时间，不显示。相册背景用桌面当前主题的底图（tv-clean 换壁纸时存的 `files/theme-bg.jpg`，320×180 放大就是虚化），选中框和页码点的颜色跟主题走。

桌面主题现在三套：圣诞（12 月 1 到 26 日）、吉伊卡哇、风景 · 照片（必应最近 8 天的壁纸随机当底，半小时一轮，上面只贴我们的 6 张照片，不飘东西）。像素小家伙和噜噜噜妹下掉了，没选过主题时平时用风景 · 照片。

比心和新照片提醒（键盘 App 的 `Pulse.java` + `Sweet.java`）：亮屏时每 15 秒问一次云端相册的 `GET /api/pulse?since=`，只返回几十个字节。有人在相册网站点 ❤、或在群里发爱心 / 사랑해 之类的话，投影仪满屏飘爱心，中间写名字，看片时先攒着，回桌面再放；有人发照片，右下角像灵动岛一样弹出黑色胶囊，里面是缩略图和名字，看片时也弹，只是小一号。地址和钥匙跟 `tv-clean` 用同一份 `cloud.json`，`sync.py` 会两个 App 各给一份。

云端相册（可选，另一个仓库）：照片存在私有对象存储里，Telegram 群里发的由机器人推上去，也能在网站上传。接口只用到三个：`GET /api/photos` 返回 `[{name, v, size}]`，`GET /p/web/<name>` 返回 JPG，`DELETE /api/photos/<name>` 删一张，都带 `Authorization: Bearer 钥匙`。在 `.cache/stickers/cloud.json` 写 `{"url": "网站地址", "token": "钥匙"}`（权限设 600），`sync.py` 会交给投影仪一次，之后投影仪联网就自己拉（停在桌面时每 5 分钟），不用电脑。后来传的照片由投影仪自己做相框（`Frame.java`）混进桌面贴图；电脑只往 `~/Pictures/我们的相册/` 下载原图备份，云端删掉的挪进里面的「已删除」。精裁过的照片想跟着相册一起删，在 `.cache/stickers/crops.json` 里记 `{"裁好的文件名": "相册里的名字"}`。

相册：`~/Pictures/我们的相册/` 里有照片时，`/love/album` 提供给影视里的相册页，只认本机和投影仪的地址；目录可用环境变量 `YS_ALBUM` 改。

私人主题：本机有 `web/love/` 目录（`love.js`、`love.css`）时首页自动挂上，没有就是默认白底；该目录不进仓库。

喊片名搜索：搜索框按 OK，Mac 麦克风收音、本地 whisper 识别后填进搜索框，再按 OK 搜。录音由 `mac-mic/` 编出的小应用代劳（launchd 拉起的 node 拿不到麦克风权限），第一次要在 Mac 上点「允许」。

装到电视：`adb install`，或者电视上有沙发管家的话，浏览器打开 `http://电视IP:8899` 把 APK 拖进去。看片时 Mac 要开着，并且和电视在同一个网络。遥控器菜单键可以重新找 Mac。

## 网络说明

- 采集接口和视频 CDN 的网络要求经常相反：接口域名直连常超时，视频 CDN 又常常只认国内 IP。服务端按域名自动选「直连」或「走本机 HTTP 代理」，并记住上次成功的方式。
- 代理默认 `http://127.0.0.1:7897`，用环境变量 `YS_PROXY` 改；填 `off` 就全部直连。
- 视频分片、海报图片都经本机服务中转（浏览器开着系统代理时，直接拉 CDN 会被拒），所以只监听 `127.0.0.1`。

## 功能

- 十几个接口并发搜索，按片名 + 年份合并成「一部片多条线路」；一条放不了自动换下一条
- 去广告：剔除夹在 `#EXT-X-DISCONTINUITY` 之间、切片目录和正片不同的短块；兼容 TVBox 配置里的 `rules` 去广告规则
- 伪装成图片的 TS 分片自动去掉假文件头
- 首页：豆瓣热门剧集 / 电影 / 综艺 / 动漫 / 高分 / 美剧 / 韩剧
- 记住看到哪一集哪一秒；空格暂停、←/→ 快退快进 10 秒、f 全屏
- 看剧学英语（默认已下线，环境变量 `YS_EN_STUDY=1` 恢复）：中文版首页第一排是《老友记》十季；英语片自动挂 OpenSubtitles 英文字幕（去掉听障标注和广告句），听一段原声用 whisper 识别后和字幕比对，自动校正时间轴（偏移 + 帧率比例）；片源烧进去的中英字幕用底部模糊遮挡条盖住，英文字幕画在遮挡条上，配自绘控制条
- 韩语界面（`/ko`）：韩剧韩影韩综、韩文片名搜索；韩语字幕优先找动画字幕组（Anissia），其余由 AI 看画面里的中文字幕翻成韩语：本机 macOS Vision 识别，只把文字发给翻译接口（key 放 `.env.local`）。先快后精：先粗识别眼前几秒尽快出字幕，后台再逐段换成时间更准的精细版

## 目录

```
server/
  index.js     路由：静态页面、/api/*、/m3u8 /seg /img 中转
  net.js       直连 / 代理自动分流，拦截内网地址
  sources.js   采集接口聚合搜索、片名归一、线路合并
  douban.js    豆瓣榜单、条目详情、片名搜索（限流）
  hls.js       m3u8 去广告、地址改写、TS 分片修复
  subs.js      字幕查找（Anissia、OpenSubtitles）、片名翻译
  aisub.js     AI 字幕的调度：先快后精、跟着播放位置往前铺，边做边出
  ocrsub.js    看中文硬字幕：截字幕区 → scripts/ocr.swift 识别 → 翻译
  align.js     英文字幕自动对齐：抽两段原声识别，和字幕比对求偏移与比例
  feimao.js    TVBox 加密配置解密（取去广告规则）
  kofa.js      韩国经典电影片单
web/           单页前端，i18n.js 是中韩两套文案
scripts/       install-launchd.sh、film.sh、片单脚本
config/        sources.example.json、去广告规则快照
```
