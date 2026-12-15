// 韩语字幕：从韩国字幕组拿现成字幕
// Anissia（韩国动画字幕汇总站）→ 字幕组博客（Tistory / Blogspot / Naver）→ 附件里的 .smi/.ass/.srt → 统一转成 cue 列表
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import zlib from 'node:zlib';
import { getJson, getText, smartFetch } from './net.js';
import { cached, memo } from './cache.js';
import { norm } from './sources.js';

const API = 'https://api.anissia.net';
const HOUR = 3600e3;
const BGM_UA = { 'user-agent': 'yingshi-web/0.1 (personal use)' };

// ---------- Bangumi：日文名 ↔ 中文名、海报 ----------
export function bangumi(q) {
  if (!q) return Promise.resolve(null);
  return cached('bgm-search', q, 30 * 24 * HOUR, async () => {
    const j = await getJson(`https://api.bgm.tv/search/subject/${encodeURIComponent(q)}?type=2&responseGroup=small&max_results=8`,
      { prefer: 'proxy', timeout: 10000, headers: BGM_UA });
    const list = j.list || [];
    if (!list.length) return { none: true };
    const nq = norm(q);
    const best = list.find((x) => norm(x.name) === nq || norm(x.name_cn) === nq) || list[0];
    return {
      id: best.id, ja: best.name, cn: best.name_cn || best.name,
      cover: best.images?.common || best.images?.large || '', date: best.air_date || '',
    };
  }).then((r) => (r?.none ? null : r));
}

// ---------- Anissia ----------
const anissia = (p) => getJson(`${API}${p}`, { prefer: 'direct', timeout: 10000 }).then((j) => j.data);

// 本季正在放送、而且有韩语字幕的番（韩国版首页那一排）
export function airing() {
  return cached('anissia-airing', 'v2', 3 * HOUR, async () => {
    const weeks = await Promise.all([0, 1, 2, 3, 4, 5, 6].map((w) => anissia(`/anime/schedule/${w}`).catch(() => [])));
    const list = weeks.flat().filter((a) => a.captionCount > 0);
    const out = [];
    let i = 0;
    await Promise.all(Array.from({ length: 4 }, async () => {
      while (i < list.length) {
        const a = list[i++];
        const info = await anissia(`/anime/animeNo/${a.animeNo}`).catch(() => null);
        const ja = info?.originalSubject || '';
        const bgm = await bangumi(ja).catch(() => null);
        // Anissia 的日文原名常常不带季数，从韩文标题里的「2기」「Season2」补回中文名
        const season = Number(a.subject.match(/(\d+)\s*기|Season\s*(\d+)|(\d+)\s*期/i)?.slice(1).find(Boolean) || 1);
        let cn = bgm?.cn || '';
        if (cn && season > 1 && !/第.+[季期部]|season/i.test(cn)) cn = `${cn.replace(/[。.!！]+$/, '')} 第${season}季`;
        out.push({
          no: a.animeNo, ko: a.subject, ja, cn, cover: bgm?.cover || info?.thumbnail || '',
          genres: a.genres || '', start: info?.startDate || '', captions: a.captionCount,
        });
      }
    }));
    out.sort((a, b) => b.captions - a.captions || String(b.start).localeCompare(String(a.start)));
    return out.length ? out : null;
  });
}

// 给一部动画（中文名 + 可选日文原名）找 Anissia 条目
export function findAnime({ title, original }) {
  return cached('anissia-find', `${title}|${original || ''}`, 7 * 24 * HOUR, async () => {
    let ja = original && /[぀-ヿ一-鿿]/.test(original) ? original : '';
    if (!ja) ja = (await bangumi(title).catch(() => null))?.ja || '';
    const tries = [ja, title].filter(Boolean);
    for (const q of tries) {
      const page = await anissia(`/anime/list/0?q=${encodeURIComponent(q)}`).catch(() => null);
      const items = page?.content || [];
      if (!items.length) continue;
      const nq = norm(q);
      const hit = items.find((a) => norm(a.originalSubject) === nq)
        || items.find((a) => norm(a.subject) === nq)
        || (items.length === 1 ? items[0] : null);
      if (hit) return { no: hit.animeNo, ko: hit.subject, ja: hit.originalSubject, captions: hit.captionCount };
    }
    return { none: true };
  }).then((r) => (r?.none ? null : r));
}

// ---------- 字幕组博客里的字幕附件 ----------
const SUB_EXT = /\.(smi|ass|ssa|srt|vtt|zip)$/i;

export function epOf(name) {
  const base = name.replace(/\.(smi|ass|ssa|srt|vtt|zip|7z)$/i, '');
  const pats = [
    /[\s_]-\s*(\d{1,3})(?!\d)/, /\bE[Pp]?\s*(\d{1,3})(?!\d)/, /\[(\d{1,3})(?:v\d)?\]/,
    /第\s*(\d{1,3})\s*[话話集]/, /(\d{1,3})\s*화/, /[\s_](\d{1,3})(?:v\d)?(?=[\s_.[(]|$)/,
  ];
  for (const p of pats) { const m = base.match(p); if (m) return Number(m[1]); }
  const nums = base.match(/\d{1,3}/g);
  return nums ? Number(nums.at(-1)) : null;
}

function blogFiles(url) {
  return memo(`blog:${url}`, 30 * 60e3, async () => {
    let page = url;
    // Naver 博客正文在 PostView 里
    const nv = url.match(/blog\.naver\.com\/([\w-]+)\/(\d+)/);
    if (nv) page = `https://blog.naver.com/PostView.naver?blogId=${nv[1]}&logNo=${nv[2]}`;
    const { text } = await getText(page, { prefer: 'direct', timeout: 15000 });
    const html = text.replace(/&amp;/g, '&').replace(/\\u002F/g, '/').replace(/\\\//g, '/');
    const files = new Map();
    const add = (u, name) => {
      if (!name || !SUB_EXT.test(name)) return;
      if (!files.has(u)) files.set(u, { url: u, name, ep: epOf(name), referer: page });
    };
    // Tistory：blog.kakaocdn.net/dn(a)/…/文件名.smi?…attach=1
    for (const m of html.matchAll(/https?:\/\/[^"'\s<>()]+?(?:kakaocdn|daumcdn)\.net\/[^"'\s<>()]+/g)) {
      const u = m[0];
      const name = decodeURIComponent(new URL(u).pathname.split('/').pop() || '');
      add(u, name);
    }
    // Naver 附件
    for (const m of html.matchAll(/"encodedAttachFileName"\s*:\s*"([^"]+)"[\s\S]{0,400}?"encodedAttachFileUrl"\s*:\s*"([^"]+)"/g)) {
      add(decodeURIComponent(m[2]), decodeURIComponent(m[1]));
    }
    // 直链（任何以字幕扩展名结尾的链接）
    for (const m of html.matchAll(/href="(https?:\/\/[^"]+?\.(?:smi|ass|ssa|srt|zip))(\?[^"]*)?"/gi)) {
      add(m[1] + (m[2] || ''), decodeURIComponent(m[1].split('/').pop()));
    }
    // Google Drive：链接文字可能是「xxx 3화」「xxx 1-5 SubsPlease」（打包好几集的压缩包）
    for (const m of html.matchAll(/href="(https?:\/\/drive\.google\.com\/[^"]+)"[^>]*>([\s\S]{1,400}?)<\/a>/g)) {
      const id = m[1].match(/\/d\/([\w-]{20,})/)?.[1] || m[1].match(/[?&]id=([\w-]{20,})/)?.[1];
      if (!id) continue;
      const name = m[2].replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
      const range = name.match(/(\d{1,3})\s*[-~～]\s*(\d{1,3})(?!\d)/);
      const u = `https://drive.google.com/uc?export=download&id=${id}`;
      if (!files.has(u)) {
        files.set(u, {
          url: u, name, referer: page, drive: true,
          ep: range ? null : epOf(name), range: range ? [Number(range[1]), Number(range[2])] : null,
        });
      }
    }
    return [...files.values()];
  });
}

function decodeText(buf) {
  if (buf[0] === 0xff && buf[1] === 0xfe) return new TextDecoder('utf-16le').decode(buf.subarray(2));
  if (buf[0] === 0xfe && buf[1] === 0xff) return new TextDecoder('utf-16be').decode(buf.subarray(2));
  if (buf[0] === 0xef && buf[1] === 0xbb && buf[2] === 0xbf) return buf.subarray(3).toString('utf8');
  try { return new TextDecoder('utf-8', { fatal: true }).decode(buf); } catch {}
  return new TextDecoder('euc-kr').decode(buf);
}

async function fetchSubFile(f, ep) {
  const r = await smartFetch(f.url, { prefer: f.drive ? 'proxy' : 'direct', timeout: 30000, headers: f.drive ? {} : { referer: f.referer } });
  let buf = Buffer.from(await r.arrayBuffer());
  let name = f.name;
  if (buf[0] === 0x50 && buf[1] === 0x4b) {
    // zip：挑出里面对应集数的字幕
    const tmp = path.join(os.tmpdir(), `ys-${process.pid}-${Date.now()}.zip`);
    fs.writeFileSync(tmp, buf);
    try {
      const entries = execFileSync('unzip', ['-Z1', tmp], { encoding: 'utf8' }).split('\n').filter((e) => /\.(smi|ass|ssa|srt|vtt)$/i.test(e));
      const pick = entries.find((e) => epOf(path.basename(e)) === ep) || (entries.length === 1 ? entries[0] : null);
      if (!pick) return null;
      buf = execFileSync('unzip', ['-p', tmp, pick]);
      name = pick;
    } finally { fs.rmSync(tmp, { force: true }); }
  }
  const text = decodeText(buf);
  return toCues(text, name);
}

// ---------- 各种字幕格式 → [{start, end, text}]（毫秒） ----------
const clean = (s) => s.split('\n').map((x) => x.trim()).filter(Boolean).join('\n');
const unent = (s) => s.replace(/&nbsp;/gi, ' ').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&amp;/g, '&');

function smi(text) {
  const syncs = [...text.matchAll(/<SYNC[^>]*?Start\s*=\s*["']?(\d+)[^>]*>([\s\S]*?)(?=<SYNC|<\/BODY|$)/gi)];
  const cues = [];
  syncs.forEach((m, i) => {
    let body = m[2];
    const ps = [...body.matchAll(/<P[^>]*?Class\s*=\s*["']?([\w-]+)[^>]*>([\s\S]*?)(?=<P[\s>]|$)/gi)];
    if (ps.length) body = (ps.find((p) => /KR|KO/i.test(p[1])) || ps[0])[2];
    const txt = clean(unent(body.replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, '')));
    const start = Number(m[1]);
    const end = i + 1 < syncs.length ? Number(syncs[i + 1][1]) : start + 4000;
    if (txt && end > start) cues.push({ start, end, text: txt });
  });
  return cues;
}

const ts = (s) => {
  const m = s.trim().match(/(?:(\d+):)?(\d+):(\d+)[.,](\d+)/);
  if (!m) return NaN;
  const frac = Number(`0.${m[4]}`);
  return ((Number(m[1] || 0) * 3600) + Number(m[2]) * 60 + Number(m[3]) + frac) * 1000;
};

function ass(text) {
  const lines = text.split(/\r?\n/);
  let fmt = null;
  const cues = [];
  for (const l of lines) {
    if (/^Format\s*:/i.test(l) && /Text\s*$/i.test(l)) fmt = l.slice(l.indexOf(':') + 1).split(',').map((s) => s.trim().toLowerCase());
    if (!/^Dialogue\s*:/i.test(l) || !fmt) continue;
    const parts = l.slice(l.indexOf(':') + 1).split(',');
    const f = Object.fromEntries(fmt.slice(0, -1).map((k, i) => [k, parts[i]]));
    const raw = parts.slice(fmt.length - 1).join(',');
    if (/\\p[1-9]/.test(raw)) continue; // 绘图指令
    const txt = clean(raw.replace(/\{[^}]*\}/g, '').replace(/\\N/gi, '\n').replace(/\\h/g, ' '));
    const start = ts(f.start);
    const end = ts(f.end);
    if (txt && end > start) cues.push({ start, end, text: txt });
  }
  return cues.sort((a, b) => a.start - b.start);
}

function srt(text) {
  const cues = [];
  for (const block of text.replace(/\r/g, '').split(/\n{2,}/)) {
    const m = block.match(/([\d:.,]+)\s*-->\s*([\d:.,]+)[^\n]*\n([\s\S]*)/);
    if (!m) continue;
    const txt = clean(unent(m[3].replace(/<[^>]+>/g, '')));
    const start = ts(m[1]);
    const end = ts(m[2]);
    if (txt && end > start) cues.push({ start, end, text: txt });
  }
  return cues;
}

export function toCues(text, name = '') {
  if (/\.smi$/i.test(name) || /<SAMI>/i.test(text)) return smi(text);
  if (/\.(ass|ssa)$/i.test(name) || /\[Events\]/i.test(text)) return ass(text);
  return srt(text);
}

// ---------- 对外：某部番第 ep 集的韩语字幕 ----------
export async function fansub({ title, original, ep }) {
  const anime = await findAnime({ title, original });
  if (!anime) return { found: false, reason: 'not-on-anissia' };
  const caps = (await anissia(`/anime/caption/animeNo/${anime.no}`).catch(() => [])) || [];
  if (!caps.length) return { found: false, reason: 'no-fansub', anime };
  caps.sort((a, b) => Number(b.episode) - Number(a.episode));
  for (const c of caps) {
    if (!c.website) continue;
    const files = await blogFiles(c.website).catch(() => []);
    const f = files.find((x) => x.ep === ep)
      || files.find((x) => x.range && ep >= x.range[0] && ep <= x.range[1])
      || (files.length === 1 && Number(c.episode) === ep ? files[0] : null);
    if (!f) continue;
    const cues = await cached('fansub-file', `${f.url.split('?')[0]}|${ep}`, 30 * 24 * HOUR, () => fetchSubFile(f, ep)).catch(() => null);
    if (cues?.length) return { found: true, anime, maker: c.name, blog: c.website, file: f.name, cues };
  }
  return { found: false, reason: 'episode-missing', anime, makers: caps.map((c) => ({ name: c.name, episode: c.episode, blog: c.website })) };
}

// ---------- 电影 / 美剧：OpenSubtitles 上现成的韩语字幕（真人翻译） ----------

// OpenSubtitles 塞在片头片尾的广告句
const OS_ADS = /osdb\.link|opensubtitles|rate this subtitle|%url%|advertise your product|support us and become vip|subtitles? (by|downloaded)|www\./i;
const OS_HEADERS = { 'x-user-agent': 'TemporaryUserAgent', 'user-agent': 'TemporaryUserAgent' };
const isLatin = (s) => !!s && /^[\x20-\x7eÀ-ɏ]+$/.test(s) && /[a-z]/i.test(s);

// 用 IMDb 的联想搜索把英文片名对到 tt 编号
function imdbFind(names, year, tv) {
  return cached('imdb-find', `${names.join('|')}|${year}|${tv ? 1 : 0}`, 30 * 24 * HOUR, async () => {
    for (const name of names) {
      const q = `${name}${year && !tv ? ` ${year}` : ''}`.toLowerCase();
      const j = await getJson(`https://v3.sg.media-imdb.com/suggestion/x/${encodeURIComponent(q)}.json`, { prefer: 'proxy', timeout: 10000 }).catch(() => null);
      const kinds = tv ? ['tvSeries', 'tvMiniSeries'] : ['movie', 'tvMovie'];
      const list = (j?.d || []).filter((x) => /^tt\d+$/.test(x.id) && kinds.includes(x.qid));
      const same = (x) => norm(x.l) === norm(name);
      const near = (x) => !year || !x.y || Math.abs(x.y - year) <= 1;
      const hit = list.find((x) => same(x) && (tv || near(x))) || list.find((x) => tv || near(x));
      if (hit) return { id: hit.id, title: hit.l, year: hit.y };
    }
    return { none: true };
  }).then((r) => (r?.none ? null : r));
}

// 片长 dur 和字幕最后一句 last 对不上时，试常见的帧率换算；返回缩放比例，都不合理返回 0
function fitScale(dur, last) {
  if (!last) return 1;
  // 字幕比视频长一点不算错：采集站片源常把片尾字幕掐掉一两分钟。容差按时长的 2.5% 算，
  // 真正的 PAL 版（快 4%）一集也会差出 110 秒以上，仍能和「掐片尾」区分开
  const ok = (k) => { const g = dur - last * k; return g >= -Math.max(20, dur * 0.025) && g <= 900; };
  for (const k of [1, 23.976 / 25, 25 / 23.976, 24 / 25, 25 / 24]) if (ok(k)) return k;
  return 0;
}
const lastTs = (s) => { const m = String(s || '').match(/(\d+):(\d+):(\d+)/); return m ? Number(m[1]) * 3600 + Number(m[2]) * 60 + Number(m[3]) : 0; };

// info：豆瓣条目（title / original / aka / year / type）；ep：第几集；dur：视频时长（秒，可选）；lang：kor 韩语 / eng 英语
export async function opensubs({ info, ep = 1, dur = 0, lang = 'kor' }) {
  if (!['kor', 'eng'].includes(lang)) lang = 'kor';
  if (!info) return { found: false, reason: 'no-info' };
  const tv = info.type === 'tv';
  const season = tv ? Number(norm(info.title).match(/第(\d+)季/)?.[1] || String(info.original).match(/Season\s*(\d+)/i)?.[1] || 1) : 0;
  const names = [info.original, ...(info.aka || [])]
    .map((s) => String(s || '').replace(/\s*Season\s*\d+\s*$/i, '').replace(/\s*第.+季\s*$/, '').trim())
    .filter(isLatin);
  if (!names.length) return { found: false, reason: 'no-english-title' };
  const imdb = await imdbFind([...new Set(names)].slice(0, 3), info.year, tv);
  if (!imdb) return { found: false, reason: 'no-imdb' };
  const num = imdb.id.slice(2);
  const path_ = tv ? `episode-${ep}/imdbid-${num}/season-${season}/sublanguageid-${lang}` : `imdbid-${num}/sublanguageid-${lang}`;
  const list = await cached('os-search', path_, 3 * 24 * HOUR, () =>
    getJson(`https://rest.opensubtitles.org/search/${path_}`, { prefer: 'proxy', timeout: 15000, headers: OS_HEADERS })).catch(() => []);
  let cands = (list || []).filter((x) => String(x.SubSumCD) === '1' && String(x.SubForeignPartsOnly) !== '1'
    && /^(srt|smi|ass|ssa|vtt)$/i.test(x.SubFormat || ''));
  if (!cands.length) return { found: false, reason: lang === 'eng' ? 'no-english-sub' : 'no-korean-sub', imdb: imdb.id };
  // 有视频时长就挑「最后一句 + 片尾演职员表」最贴近片长的版本；帧率不同（PAL 25 帧加速版很常见）就按比例缩放时间轴
  const pick = (x) => {
    const n = Number(x.SubDownloadsCnt) || 0;
    if (!dur) return { k: 1, score: n };
    const k = fitScale(dur, lastTs(x.SubLastTS));
    if (!k) return { k: 1, score: -1e9 };
    const gap = dur - lastTs(x.SubLastTS) * k;
    // 影院偷拍版（CAM/TS）时间轴和正片对不上，能不用就不用
    const cam = /\b(HD)?(CAM|TS|TC|TELESYNC|TELECINE)(RIP)?\b|HDTS|枪版/i.test(String(x.MovieReleaseName || '') + ' ' + String(x.SubFileName || ''));
    return { k, score: -Math.abs(gap - 180) * 10 - (k === 1 ? 0 : 500) + Math.log10(n + 1) * 50 - (cam ? 1e6 : 0) };
  };
  cands = cands.map((x) => ({ x, ...pick(x) })).sort((a, b) => b.score - a.score);
  for (const { x, k } of cands.slice(0, 3)) {
    const cues = await cached('os-file', `${x.IDSubtitleFile}${lang === 'eng' ? '|eng3' : ''}`, 30 * 24 * HOUR, async () => {
      const r = await smartFetch(x.SubDownloadLink, { prefer: 'proxy', timeout: 20000, headers: OS_HEADERS });
      let buf = Buffer.from(await r.arrayBuffer());
      if (buf[0] === 0x1f && buf[1] === 0x8b) buf = zlib.gunzipSync(buf);
      const enc = String(x.SubEncoding || '').toUpperCase();
      const text = /949|EUC-KR|KS_C/.test(enc) ? new TextDecoder('euc-kr').decode(buf) : decodeText(buf);
      let c = toCues(text, x.SubFileName || `x.${x.SubFormat}`);
      // 英文字幕常带听障标注（[laughs]、(door closes)），学口语用不上，去掉
      if (lang === 'eng') c = c.map((q) => ({ ...q, text: q.text.replace(/\[[^\]]*\]|\([^)]*\)/g, '').replace(/^[ \t]*-?[ \t]*[A-Z][A-Z .']+:\s*/gm, '').split('\n').map((l) => l.trim()).filter((l) => l && l !== '-').join('\n') })).filter((q) => q.text && !OS_ADS.test(q.text));
      return c.length ? c : null;
    }).catch(() => null);
    if (!cues?.length) continue;
    // 用字幕真实的最后一句再校一次比例
    const scale = dur ? (fitScale(dur, cues.at(-1).end / 1000) || k) : 1;
    const out = scale === 1 ? cues : cues.map((c) => ({ ...c, start: Math.round(c.start * scale), end: Math.round(c.end * scale) }));
    return { found: true, source: 'OpenSubtitles', release: x.MovieReleaseName?.trim() || x.SubFileName, imdb: imdb.id, scale, cues: out };
  }
  return { found: false, reason: 'download-failed', imdb: imdb.id };
}

// ---------- 韩国版片名：外语片用 IMDb 编号去 Wikidata 查韩语片名（如《肖申克的救赎》→ 쇼생크 탈출） ----------
const WD_UA = { 'user-agent': 'yingshi-web/0.1 (personal use)' };
export function koTitleByWikidata(info) {
  if (!info) return Promise.resolve('');
  return cached('wd-ko', String(info.db || info.title), 30 * 24 * HOUR, async () => {
    const tv = info.type === 'tv';
    const names = [info.original, ...(info.aka || [])]
      .map((s) => String(s || '').replace(/\s*Season\s*\d+\s*$/i, '').trim()).filter(isLatin);
    if (!names.length) return { ko: '' };
    const imdb = await imdbFind([...new Set(names)].slice(0, 3), info.year, tv);
    if (!imdb) return { ko: '' };
    const s = await getJson(`https://www.wikidata.org/w/api.php?action=query&list=search&srsearch=haswbstatement:P345=${imdb.id}&format=json`,
      { prefer: 'proxy', timeout: 10000, headers: WD_UA });
    const qid = s?.query?.search?.[0]?.title;
    if (!qid) return { ko: '' };
    const e = await getJson(`https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${qid}&props=labels&languages=ko&format=json`,
      { prefer: 'proxy', timeout: 10000, headers: WD_UA });
    let ko = e?.entities?.[qid]?.labels?.ko?.value || '';
    // 剧集季标题补上「시즌 N」
    const season = tv ? Number(norm(info.title).match(/第(\d+)季/)?.[1] || 0) : 0;
    if (ko && season > 1) ko = `${ko} 시즌 ${season}`;
    return { ko };
  }).then((r) => r?.ko || '').catch(() => '');
}
