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

```bash
HOST=0.0.0.0 bash scripts/install-launchd.sh   # 服务改成局域网可访问（只放行内网地址）
bash tv-app/build.sh                            # 不用 Gradle，产物 tv-app/out/yingshi-tv.apk
```

手机浏览器打开 `http://Mac的IP:5299/remote` 也能输入片名推给电视。前端代码改了投影仪会自动刷新（全屏看片时等退出再刷）。

投影仪助手：App 开着时在投影仪上开 9988 端口（只认这台 Mac），`bash scripts/tv.sh apps|install x.apk|open 包名|shot` 可以看已装应用、推 APK、打开 App、截屏。装 App 仍要在电视上点确认。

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
- 韩语界面（`/ko`）：韩剧韩影韩综、韩文片名搜索；韩语字幕依次找动画字幕组（Anissia）、OpenSubtitles，都没有时可选 AI 生成（需本机 whisper.cpp 和 OpenAI 兼容接口的 key，放 `.env.local`）

## 目录

```
server/
  index.js     路由：静态页面、/api/*、/m3u8 /seg /img 中转
  net.js       直连 / 代理自动分流，拦截内网地址
  sources.js   采集接口聚合搜索、片名归一、线路合并
  douban.js    豆瓣榜单、条目详情、片名搜索（限流）
  hls.js       m3u8 去广告、地址改写、TS 分片修复
  subs.js      字幕查找（Anissia、OpenSubtitles）、片名翻译
  aisub.js     AI 字幕：分段抽音轨 → whisper → 翻译，边做边出
  align.js     英文字幕自动对齐：抽两段原声识别，和字幕比对求偏移与比例
  feimao.js    TVBox 加密配置解密（取去广告规则）
  kofa.js      韩国经典电影片单
web/           单页前端，i18n.js 是中韩两套文案
scripts/       install-launchd.sh、film.sh、片单脚本
config/        sources.example.json、去广告规则快照
```
