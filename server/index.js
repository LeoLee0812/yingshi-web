// 本地影视站入口：静态页面 + 接口 + 视频/图片代理
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { ROOT, CACHE_DIR, diskPath } from './cache.js';
import { smartFetch, safeUrl, proxyStatus } from './net.js';
import * as vod from './sources.js';
import * as douban from './douban.js';
import { playlist, segment } from './hls.js';
import { fansub, airing, findAnime, opensubs, koTitleByWikidata } from './subs.js';
import { align } from './align.js';
import { startAiSub, aiStatus, aiId, playlistOf } from './aisub.js';
import { kofaRow, kofaGet, kofaSearch } from './kofa.js';
import { feimaoConfig } from './feimao.js';
import * as history from './history.js';
import { buildLegacy, buildLegacyHls } from './legacy.js';
import * as remote from './remote.js';
import * as voice from './voice.js';
import * as screen from './screen.js';

voice.onVoice(remote.toTv);

const PORT = Number(process.env.PORT || 5299);
const HOST = process.env.HOST || '127.0.0.1';
// 看剧学英语（中文版老友记一排、英文字幕遮挡条）：已下线，想恢复把环境变量 YS_EN_STUDY 设成 1
const EN_STUDY = process.env.YS_EN_STUDY === '1';

// 监听局域网时（HOST=0.0.0.0，给投影仪 App 用）只放行本机和内网地址
const PRIVATE_IP = /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|::1$|fe80:|f[cd][0-9a-f]{2}:)/i;
const isPrivate = (ip) => PRIVATE_IP.test(String(ip || '').replace(/^::ffff:/, ''));

const FILES = {
  '/': 'web/index.html', '/ko': 'web/index.html', '/index.html': 'web/index.html',
  '/app.js': 'web/app.js', '/i18n.js': 'web/i18n.js', '/player.js': 'web/player.js', '/style.css': 'web/style.css', '/tv.css': 'web/tv.css', '/remote': 'web/remote.html', '/start': 'web/start.html', '/favicon.svg': 'web/favicon.svg',
  '/vendor/hls.min.js': 'node_modules/hls.js/dist/hls.min.js',
};
const DIRS = {
  '/vendor/lxgw/': 'node_modules/lxgw-wenkai-screen-webfont/',
  '/love/': 'web/love/',
  '/vendor/gowun/': 'node_modules/@fontsource/gowun-batang/',
};
const TYPES = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml', '.jpg': 'image/jpeg', '.png': 'image/png', '.woff2': 'font/woff2', '.woff': 'font/woff', '.json': 'application/json',
};

// 可选的私人主题：本机有 web/love/ 就挂上（背景、开场封面、彩蛋），没有就是原来的白底。不进仓库
function withTheme(html) {
  if (!fs.existsSync(path.join(ROOT, 'web/love/love.js'))) return html;
  return html.replace('</head>', '  <link rel="stylesheet" href="/love/love.css">\n</head>')
    .replace('<header class="bar">', '<script src="/love/love.js"></script>\n  <header class="bar">');
}

// 可选的私人相册：文件夹里的照片按名字倒着排（新的在前）。只给本机和投影仪看，局域网里别的设备不行
const ALBUM = process.env.YS_ALBUM || path.join(process.env.HOME || '', 'Pictures/我们的相册');
function albumAllowed(req) {
  const ip = String(req.socket.remoteAddress || '').replace(/^::ffff:/, '');
  if (ip === '127.0.0.1' || ip === '::1') return true;
  try { return JSON.parse(fs.readFileSync(path.join(ROOT, 'state/tv.json'), 'utf8')).ip === ip; } catch { return false; }
}
function album() {
  try { return fs.readdirSync(ALBUM).filter((f) => /^[^.].*\.(jpe?g|png|webp)$/i.test(f)).sort().reverse(); } catch { return []; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const hasHangul = (s) => /[가-힣]/.test(s);
const hasKana = (s) => /[぀-ヿ]/.test(s);

function json(res, code, obj) {
  res.writeHead(code, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  res.end(JSON.stringify(obj));
}

function file(res, rel, immutable) {
  const p = path.join(ROOT, rel);
  if (!p.startsWith(ROOT) || !fs.existsSync(p) || fs.statSync(p).isDirectory()) { res.writeHead(404); res.end(); return; }
  const st = fs.statSync(p);
  const head = {
    'content-type': TYPES[path.extname(p)] || 'application/octet-stream',
    'cache-control': immutable ? 'public, max-age=2592000, immutable' : 'no-cache',
    'last-modified': st.mtime.toUTCString(),
  };
  // 没改过就不重发，投影仪存在本机的封面靠它判断要不要更新
  const since = Date.parse(res.req?.headers['if-modified-since'] || '');
  if (since && Math.floor(st.mtimeMs / 1000) * 1000 <= since) { res.writeHead(304, head); return res.end(); }
  res.writeHead(200, { ...head, 'content-length': st.size });
  fs.createReadStream(p).pipe(res);
}

async function body(req) {
  let s = '';
  for await (const c of req) { s += c; if (s.length > 1e6) break; }
  try { return JSON.parse(s || '{}'); } catch { return {}; }
}

// 中文版首页第一排：《老友记》十季，看剧学英语用（播放页自动挂英文字幕）
const FRIENDS = ['1393859', '3286528', '3286531', '3286536', '3286538', '3286543', '3286547', '3286548', '3286549', '3286552'];
async function friendsRow() {
  const list = await Promise.all(FRIENDS.map((id) => douban.subject(id).catch(() => null)));
  return list.filter(Boolean).map((d) => ({ db: d.db, title: d.title, year: d.year, cover: d.cover, rate: d.rate }));
}

async function home(lang) {
  const defs = lang === 'ko' ? douban.ROWS.ko : [...(EN_STUDY ? [{ key: 'friends', kind: 'friends' }] : []), ...douban.ROWS.zh];
  const rows = await Promise.all(defs.map(async (d) => {
    try {
      if (d.kind === 'friends') return { key: d.key, kind: 'douban', items: await friendsRow() };
      if (d.kind === 'kofa') return { key: d.key, kind: 'kofa', items: kofaRow() };
      if (d.kind === 'anissia') {
        // 第一次要逐个查中文名，慢；先不等，前端过会儿再来拿
        const items = await Promise.race([airing(), sleep(2500).then(() => undefined)]);
        if (items === undefined) return { key: d.key, kind: 'anime', pending: true, items: [] };
        return { key: d.key, kind: 'anime', items: (items || []).filter((a) => a.cn) };
      }
      return { key: d.key, kind: 'douban', anime: d.key === 'anime', items: (await douban.row(d)) || [] };
    } catch (e) {
      return { key: d.key, items: [], error: String(e?.message || e) };
    }
  }));
  return rows.filter((r) => r.items.length || r.pending);
}

// small：电视上的海报只有两百来像素宽，原图大的先缩到 480 再给，投影仪解码快、省内存
async function image(u, res, small) {
  const f = diskPath('img', u, '.bin');
  if (small) {
    if (!fs.existsSync(f)) await fetchImage(u, f);
    const s = `${f}.480.jpg`;
    if (!fs.existsSync(s) && fs.statSync(f).size > 60000) {
      const tmp = `${s}.${process.pid}.${Math.random().toString(36).slice(2)}.jpg`;
      const ok = await new Promise((done) => execFile('/usr/bin/sips', ['-Z', '480', '-s', 'format', 'jpeg', '-s', 'formatOptions', '80', f, '--out', tmp], (e) => done(!e)));
      if (ok && fs.existsSync(tmp)) fs.renameSync(tmp, s);
    }
    if (fs.existsSync(s)) {
      res.writeHead(200, { 'content-type': 'image/jpeg', 'cache-control': 'public, max-age=604800' });
      return fs.createReadStream(s).pipe(res);
    }
  }
  if (!fs.existsSync(f)) await fetchImage(u, f);
  res.writeHead(200, { 'content-type': fs.readFileSync(`${f}.type`, 'utf8') || 'image/jpeg', 'cache-control': 'public, max-age=604800' });
  fs.createReadStream(f).pipe(res);
}
async function fetchImage(u, f) {
  const host = new URL(u).hostname;
  const headers = /doubanio\.com$/.test(host) ? { referer: 'https://movie.douban.com/' } : {};
  const r = await smartFetch(u, { prefer: 'direct', timeout: 15000, headers });
  const type = r.headers.get('content-type') || 'image/jpeg';
  const buf = Buffer.from(await r.arrayBuffer());
  if (!/^image\//.test(type) && buf[0] !== 0xff && buf[0] !== 0x89) throw new Error('不是图片');
  fs.writeFileSync(`${f}.type`, type.startsWith('image/') ? type : 'image/jpeg');
  const tmp = `${f}.${process.pid}.${Math.random().toString(36).slice(2)}`;
  fs.writeFileSync(tmp, buf);
  fs.renameSync(tmp, f);
}

async function route(req, res) {
  const url = new URL(req.url, 'http://x');
  const p = url.pathname;
  const q = (k) => (url.searchParams.get(k) || '').trim();

  // 电视 App 打开首页：换成降级脚本，再加一份电视样式
  if (req.method === 'GET' && FILES[p] === 'web/index.html' && (/YingshiTV/.test(req.headers['user-agent'] || '') || url.searchParams.has('tv'))) {
    const html = fs.readFileSync(path.join(ROOT, 'web/index.html'), 'utf8')
      // 电视上看不到控制台：脚本报错发回服务端日志
      .replace('<script src="/vendor/hls.min.js"></script>', '<script>window.onerror=function(m,s,l,c){new Image().src="/api/tvlog?m="+encodeURIComponent(m+" @"+s+":"+l+":"+c)}</script>\n  <script src="/hls.legacy.js"></script>')
      .replace('<script type="module" src="/app.js"></script>', '<script src="/app.legacy.js"></script>')
      // 电视上不加载网页字体（太大、渲染慢），用系统自带的思源黑体
      .replace(/\s*<link rel="stylesheet" href="\/vendor\/[^"]+">/g, '')
      .replace('<link rel="stylesheet" href="/style.css">', '<link rel="stylesheet" href="/style.css">\n  <link rel="stylesheet" href="/tv.css">');
    res.writeHead(200, { 'content-type': TYPES['.html'], 'cache-control': 'no-cache' });
    return res.end(withTheme(html));
  }
  if (req.method === 'GET' && FILES[p] === 'web/index.html') {
    res.writeHead(200, { 'content-type': TYPES['.html'], 'cache-control': 'no-cache' });
    return res.end(withTheme(fs.readFileSync(path.join(ROOT, 'web/index.html'), 'utf8')));
  }
  if (req.method === 'GET' && FILES[p]) return file(res, FILES[p], p.startsWith('/vendor/'));
  // 电视端（投影仪等旧版 WebView）用的降级脚本：app.js + i18n.js 打成一个文件、语法降到老内核能跑
  if (p === '/app.legacy.js') {
    const code = await buildLegacy();
    res.writeHead(200, { 'content-type': TYPES['.js'], 'cache-control': 'no-cache' });
    return res.end(code);
  }
  if (p === '/hls.legacy.js') {
    res.writeHead(200, { 'content-type': TYPES['.js'], 'cache-control': 'public, max-age=86400' });
    return res.end(await buildLegacyHls());
  }
  if (p === '/api/config') return json(res, 200, { enStudy: EN_STUDY });
  // 电视 App 开机报一下自己的内核版本，方便排查
  // 手机扫码输入片名 → 推给电视
  if (p === '/api/remote/events') return remote.events(req, res, q('role'));
  if (p === '/api/remote' && req.method === 'POST') {
    const b = await body(req);
    const s = String(b.q || '').trim().slice(0, 100);
    if (!s) return json(res, 400, { error: 'empty' });
    return json(res, 200, { tv: remote.input(s) });
  }
  // 喊片名搜索：电视按 OK 开始收音，再按 OK 提前结束，返回 / 移走焦点取消
  if (p === '/api/voice/start' && req.method === 'POST') return json(res, 200, await voice.start());
  if (p === '/api/voice/stop' && req.method === 'POST') { voice.stop(); return json(res, 200, { ok: true }); }
  if (p === '/api/voice/cancel' && req.method === 'POST') { voice.cancel(); return json(res, 200, { ok: true }); }
  // 投影仪 App 启动时报上来的设备信息和已装应用；Mac 上 scripts/tv.sh 从这里拿投影仪地址
  if (p === '/api/tv/hello' && req.method === 'POST') {
    const b = await body(req);
    const ip = String(req.socket.remoteAddress || '').replace(/^::ffff:/, '');
    fs.mkdirSync(path.join(ROOT, 'state'), { recursive: true });
    fs.writeFileSync(path.join(ROOT, 'state/tv.json'), JSON.stringify({ ...b, ip, at: Date.now() }, null, 2));
    console.log(`[tv] 助手上线 ${ip}:${b.agent || ''} ${b.model || ''} 应用 ${(b.apps || []).length} 个`);
    return json(res, 200, { ok: true });
  }
  if (p === '/api/tv') {
    try { return json(res, 200, JSON.parse(fs.readFileSync(path.join(ROOT, 'state/tv.json'), 'utf8'))); } catch { return json(res, 404, { error: 'no tv yet' }); }
  }
  if (p === '/api/tvlog') {
    console.log(`[tv-err] ${req.socket.remoteAddress} ${q('m').slice(0, 500)}`);
    res.writeHead(204);
    return res.end();
  }
  if (p === '/api/tvhello') {
    console.log(`[tv] ${req.socket.remoteAddress} ${req.headers['user-agent'] || ''}`);
    return json(res, 200, { ok: true });
  }
  if (p === '/love/album' || p.startsWith('/love/album/')) {
    if (!albumAllowed(req)) { res.writeHead(403); return res.end(); }
    if (p === '/love/album') return json(res, 200, { items: album() });
    const name = decodeURIComponent(p.slice(12));
    if (!album().includes(name)) { res.writeHead(404); return res.end(); }
    // 投影仪内存小，照片墙和全屏都不给原图：按宽度缩好存缓存，sips 是 macOS 自带的
    const w = [480, 1280].includes(Number(q('w'))) ? Number(q('w')) : 0;
    let src = path.join(ALBUM, name);
    if (w) {
      const small = path.join(CACHE_DIR, 'album', `${w}-${Math.round(fs.statSync(src).mtimeMs)}-${name.replace(/\.\w+$/, '')}.jpg`);
      if (!fs.existsSync(small)) {
        fs.mkdirSync(path.dirname(small), { recursive: true });
        const tmp = `${small}.${process.pid}.${Math.random().toString(36).slice(2)}.jpg`;
        const ok = await new Promise((done) => execFile('/usr/bin/sips', ['-Z', String(w), '-s', 'format', 'jpeg', '-s', 'formatOptions', '82', src, '--out', tmp], (e) => done(!e)));
        if (ok && fs.existsSync(tmp)) fs.renameSync(tmp, small);
      }
      if (fs.existsSync(small)) src = small;
    }
    res.writeHead(200, { 'content-type': w ? 'image/jpeg' : TYPES[path.extname(name).toLowerCase()] || 'image/jpeg', 'cache-control': 'private, max-age=86400' });
    return fs.createReadStream(src).pipe(res);
  }
  for (const [pre, dir] of Object.entries(DIRS)) {
    if (p.startsWith(pre)) return file(res, dir + p.slice(pre.length).replace(/\.\.+/g, ''), pre !== '/love/');
  }

  if (p === '/m3u8') {
    const u = safeUrl(q('u'));
    if (!u) return json(res, 400, { error: 'bad url' });
    playlistOf(u).catch(() => {});
    const r = await playlist(u, { ad: q('ad') !== '0' });
    res.writeHead(200, {
      'content-type': 'application/vnd.apple.mpegurl', 'cache-control': 'no-store',
      'x-ad-removed': String(r.removed || 0),
    });
    return res.end(r.text);
  }
  if (p === '/seg') {
    const u = safeUrl(q('u'));
    if (!u) return json(res, 400, { error: 'bad url' });
    return segment(u, req, res);
  }
  if (p === '/img') {
    const u = safeUrl(q('u'));
    if (!u) return json(res, 400, { error: 'bad url' });
    return image(u, res, q('s') === '1');
  }

  if (p === '/api/history') {
    if (req.method === 'POST') {
      const b = await body(req);
      const items = Array.isArray(b.items) ? b.items : [b.item];
      let ok = 0;
      for (const it of items.slice(0, 300)) if (history.put(it)) ok++;
      return json(res, 200, { ok });
    }
    if (req.method === 'DELETE') {
      if (q('all') === '1') history.clear(); else if (q('key')) history.remove(q('key'));
      return json(res, 200, { ok: true });
    }
    return json(res, 200, { items: history.list() });
  }
  if (p === '/api/home') return json(res, 200, { rows: await home(q('lang') === 'ko' ? 'ko' : 'zh') });
  if (p === '/api/anissia') return json(res, 200, { items: ((await airing()) || []).filter((a) => a.cn) });
  if (p === '/api/search') {
    const s = q('q');
    if (!s) return json(res, 200, { vod: [], douban: [], kofa: [] });
    const ko = q('lang') === 'ko';
    if (hasHangul(s) || hasKana(s)) {
      // 韩文/日文片名：先让豆瓣翻成中文条目
      const [dbs, kofa] = await Promise.all([douban.searchSubjects(s).catch(() => []), kofaSearch(s)]);
      return json(res, 200, { vod: [], douban: dbs, kofa });
    }
    const [list, kofa] = await Promise.all([vod.search(s), ko ? kofaSearch(s) : []]);
    return json(res, 200, { vod: list, douban: [], kofa });
  }
  if (p === '/api/resolve') {
    const db = q('db');
    const info = db ? await douban.subject(db).catch(() => null) : null;
    const title = q('t') || info?.title;
    if (!title) return json(res, 400, { error: 'no title' });
    const year = Number(q('y')) || info?.year || null;
    const r = await vod.resolve({ title, year, db });
    return json(res, 200, { ...r, info });
  }
  if (p.startsWith('/api/douban/')) return json(res, 200, (await douban.subject(decodeURIComponent(p.slice(12)))) || {});
  if (p === '/api/kotitle') {
    // 韩国版卡片标题：韩剧用豆瓣里的韩文原名；日本动画去 Anissia 查韩文译名
    const s = await douban.subject(q('db')).catch(() => null);
    if (!s) return json(res, 200, { ko: '' });
    if (hasHangul(s.original)) return json(res, 200, { ko: s.original });
    if (hasKana(s.original) || s.genres?.includes('动画')) {
      const a = await findAnime({ title: s.title, original: s.original }).catch(() => null);
      if (a?.ko) return json(res, 200, { ko: a.ko });
    }
    return json(res, 200, { ko: await koTitleByWikidata(s) });
  }
  if (p.startsWith('/api/kofa/')) return json(res, 200, kofaGet(decodeURIComponent(p.slice(10))) || {});
  if (p === '/api/kofa') return json(res, 200, { items: kofaRow(400) });
  if (p === '/api/subs/fansub') {
    const r = await fansub({ title: q('t'), original: q('o'), ep: Number(q('ep')) || 1 });
    return json(res, 200, r);
  }
  if (p === '/api/subs/os') {
    const info = q('db') ? await douban.subject(q('db')).catch(() => null) : null;
    return json(res, 200, await opensubs({ info, ep: Number(q('ep')) || 1, dur: Number(q('dur')) || 0, lang: q('lang') === 'eng' ? 'eng' : 'kor' }));
  }
  // 英文字幕自动对齐（听一段原声和字幕比对），返回比例和偏移
  if (p === '/api/subs/align') {
    const u = safeUrl(q('u') || '');
    const info = q('db') ? await douban.subject(q('db')).catch(() => null) : null;
    if (!u || !info) return json(res, 400, { ok: false });
    const ep = Number(q('ep')) || 1;
    const r = await opensubs({ info, ep, dur: Number(q('dur')) || 0, lang: 'eng' });
    if (!r.found) return json(res, 200, { ok: false, reason: 'no-sub' });
    return json(res, 200, await align({ url: u, cues: r.cues, key: `${r.imdb}|${ep}|${r.release}|${r.scale}` }).catch((e) => ({ ok: false, reason: String(e?.message || e) })));
  }
  if (p === '/api/subs/ai' && req.method === 'POST') {
    const b = await body(req);
    const u = safeUrl(b.url || '');
    if (!u) return json(res, 400, { error: 'bad url' });
    return json(res, 200, startAiSub({ url: u, lang: b.lang || 'auto', from: b.from || 0, title: b.title || '', port: PORT, background: !!b.background }));
  }
  // 网页投屏遥控
  if (p === '/screen') return file(res, 'web/screen.html');
  if (p === '/api/screen/login' && req.method === 'POST') {
    if (!screen.ownPage(req)) return json(res, 403, { error: 'origin' });
    const r = screen.login((await body(req)).code);
    if (r.cookie) res.setHeader('set-cookie', r.cookie);
    return json(res, r.cookie ? 200 : 401, { ok: !!r.cookie, error: r.error });
  }
  if (p.startsWith('/api/screen/')) {
    if (!screen.allowed(req)) return json(res, 401, { error: 'code' });
    if (p === '/api/screen/stream') return screen.stream(req, res, q('size'));
    if (p === '/api/screen/input' && req.method === 'POST') {
      if (!screen.ownPage(req)) return json(res, 403, { error: 'origin' });
      return json(res, 200, { ok: screen.act((await body(req)).do) });
    }
  }
  if (p === '/api/subs/ai-status') {
    const u = safeUrl(q('u'));
    return json(res, 200, u ? aiStatus(aiId(u)) : { state: 'none' });
  }
  if (p.startsWith('/api/subs/ai/')) return json(res, 200, aiStatus(p.slice(13), Number(q('since')) || 0, Number(q('rev')) || 0, q('t') ? Number(q('t')) || 0 : null));
  if (p === '/api/status') {
    const fm = await feimaoConfig().catch(() => null);
    return json(res, 200, { proxy: proxyStatus(), sources: vod.SOURCES.length, feimao: { online: !!fm?.online, rules: fm?.rules?.length || 0 } });
  }
  res.writeHead(404);
  res.end();
}

// 图片缓存超过 30 天的清掉
try {
  const dir = path.join(CACHE_DIR, 'img');
  for (const f of fs.existsSync(dir) ? fs.readdirSync(dir) : []) {
    const fp = path.join(dir, f);
    if (Date.now() - fs.statSync(fp).mtimeMs > 30 * 86400e3) fs.rmSync(fp, { force: true });
  }
} catch {}

http.createServer((req, res) => {
  if (!isPrivate(req.socket.remoteAddress)) { res.writeHead(403); res.end(); return; }
  route(req, res).catch((e) => {
    if (!res.headersSent) json(res, 502, { error: String(e?.message || e) });
    else res.destroy();
  });
}).listen(PORT, HOST, () => {
  console.log(`影视已启动：http://${HOST === '0.0.0.0' ? 'localhost' : HOST}:${PORT}   韩国版：/ko${HOST === '0.0.0.0' ? '   局域网可访问（只放行内网地址）' : ''}`);
});
