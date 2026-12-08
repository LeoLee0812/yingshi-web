# 影视 · 영화관

![Node](https://img.shields.io/badge/Node-22-3b2a1e?style=flat-square&logo=nodedotjs&logoColor=white)
![hls.js](https://img.shields.io/badge/hls.js-1.x-2f97dc?style=flat-square)
![只在本机](https://img.shields.io/badge/只在本机-127.0.0.1:5299-6c5543?style=flat-square)

本机自用的影视网页版：中文版 `http://127.0.0.1:5299/`，韩国版（韩语界面）`http://127.0.0.1:5299/ko`。

> 片源来自公开的苹果CMS采集站，版权归原作者。只在本机自用，不要部署到公网、不要分享出去。

## 能做什么

- **片库**：十几个采集站并发搜索、按片名+年份合并成「一部片多条线路」，一条放不了自动换下一条；广告切片按肥猫配置里的去广告规则 + 启发式剔除
- **首页**：豆瓣热门榜单（剧集/电影/综艺/动漫/高分/美剧/韩剧）；韩国版是韩剧、韩影、韩综、本季有韩语字幕的新番、韩国经典电影
- **韩语字幕**（按顺序找，找到就停）：
  1. 动漫：韩国字幕组的真人字幕（Anissia 汇总 → 字幕组 Tistory/Blogspot/Naver 博客里的 .smi/.ass，Google Drive 打包的也能拆）
  2. 电影/美剧：OpenSubtitles 上的韩语字幕（豆瓣英文名 → IMDb → 按片长挑版本，25 帧加速版自动校正时间轴）
  3. 都没有：AI 字幕，从当前播放位置开始，60 秒一段边做边出（whisper.cpp 识别原声 + OpenLux 翻译），做过的段落盘缓存
- **韩国经典电影**：韩国影像资料院官方 YouTube 频道里能嵌入播放的 73 部（年龄限制片嵌入不了，已过滤）
- 记住看到哪一集哪一秒；空格暂停、←/→ 快退快进 10 秒、f 全屏

## 运行

```bash
npm install
npm start                      # 前台跑，端口 5299，只监听 127.0.0.1
```

常驻（登录自启、崩了自动拉起）：

```bash
cp scripts/site.leolee.film.plist ~/Library/LaunchAgents/
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/site.leolee.film.plist
launchctl kickstart -k gui/$(id -u)/site.leolee.film   # 改完代码重启
bash scripts/film.sh stop                               # 停掉
```

日志在 `.cache/server.log`。`curl -s http://127.0.0.1:5299/api/status` 看代理和肥猫规则状态。

## 依赖与配置

- **网络分流**：采集站接口域名在国内被墙，优先走本机代理（默认 `http://127.0.0.1:7897`，Clash Verge）；视频 CDN 只认国内 IP，优先直连。每个域名记住上次成功的方式。可用环境变量 `YS_PROXY` 改代理地址，填 `off` 关掉
- **AI 字幕**：`/opt/homebrew/bin/whisper-cli`、`/opt/homebrew/bin/ffmpeg`，模型 `~/.cache/whisper-cpp/ggml-large-v3-turbo-q5_0.bin`；翻译用 OpenLux，key 放 `.env.local`（`OPENLUX_API_KEY`，已在 .gitignore），模型默认 `gpt-5.4-nano`（环境变量 `OPENLUX_MODEL` 可改）
- **采集站列表**：`config/sources.json`，加减站点改这里
- **KOFA 片单**：`python3 -I scripts/build_kofa.py --fetch` 重新抓；`python3 -I scripts/kofa_meta.py` 补「能否嵌入/有没有韩语字幕」后再跑一次 build

## 目录

```
server/
  index.js     路由：静态页面、/api/*、/m3u8 /seg /img 代理
  net.js       直连/代理自动分流、内网地址拦截
  sources.js   采集站聚合搜索、片名归一、线路合并
  douban.js    豆瓣榜单、条目详情、韩文/日文片名搜索（限流）
  hls.js       m3u8 去广告、地址改写、伪装成图片的 TS 分片修复
  subs.js      字幕组字幕（Anissia）、OpenSubtitles、Bangumi、Wikidata 韩语片名
  aisub.js     AI 字幕：分段抽音轨 → whisper → 翻译，边做边出
  feimao.js    肥猫配置拉取与解密（取去广告规则）
  kofa.js      韩国经典电影片单
web/           单页前端（宣纸暖色风），i18n.js 是中韩两套文案
scripts/       film.sh（/film 用）、launchd 配置、KOFA 片单脚本
config/        采集站列表、肥猫规则快照
```
