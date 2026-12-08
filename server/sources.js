// 苹果CMS 采集站聚合：并发搜索、清洗、按片名+年份归并成「一部片多条线路」
import fs from 'node:fs';
import path from 'node:path';
import { getJson } from './net.js';
import { memo, ROOT } from './cache.js';

// 采集站列表放在 config/sources.json（不进 git），格式见 config/sources.example.json
const SOURCES_FILE = ['config/sources.json', 'config/sources.example.json'].map((f) => path.join(ROOT, f)).find((f) => fs.existsSync(f));
export const SOURCES = JSON.parse(fs.readFileSync(SOURCES_FILE, 'utf8'));
if (SOURCES_FILE.endsWith('example.json')) console.warn('没找到 config/sources.json，正在用示例列表；照 config/sources.example.json 的格式填上自己的苹果CMS采集接口');

// 成人类目整类屏蔽；短剧类目在排序里往后放
const ADULT = /伦理|三级|写真|擦边|里番|两性|福利|情色|理论片|成人|无码|有码|激情|性感|热舞/;
// 不是正片的类目（解说、预告、资讯）直接不要
const NOT_FILM = /解说|预告|资讯|公告|头条|花絮/;
const SHORT = /短剧|漫剧|爽文|爽剧|反转|闪婚|总裁|重生|穿越|脑洞|女频|年代|AI/;

const CN = { 零: 0, 一: 1, 二: 2, 两: 2, 三: 3, 四: 4, 五: 5, 六: 6, 七: 7, 八: 8, 九: 9, 十: 10 };
function cn2num(s) {
  if (/^\d+$/.test(s)) return Number(s);
  if (s.length === 1) return CN[s] ?? s;
  if (s[0] === '十') return 10 + (CN[s[1]] ?? 0);
  if (s[1] === '十') return (CN[s[0]] ?? 0) * 10 + (s[2] ? CN[s[2]] ?? 0 : 0);
  return s;
}

// 片名归一：去空格标点、「第二季」→「第2季」
export function norm(s = '') {
  return String(s).toLowerCase()
    .replace(/第([零一二两三四五六七八九十\d]+)([季部])/g, (_, n, u) => `第${cn2num(n)}${u}`)
    .replace(/season\s*(\d+)/g, '第$1季')
    .replace(/[\s·・:：,，.。!！?？'"“”‘’《》〈〉()（）[\]【】\-—_~～/\\|]/g, '');
}
const stripS1 = (s) => s.replace(/第1[季部]$/, '');

const isM3u8 = (u) => /\.m3u8(\?|$)/i.test(u);

export function parseVod(src, v) {
  const froms = String(v.vod_play_from || '').split('$$$');
  const groups = String(v.vod_play_url || '').split('$$$');
  const lines = [];
  groups.forEach((g, i) => {
    const eps = g.split('#').map((s) => s.trim()).filter(Boolean).map((s, j) => {
      const k = s.indexOf('$');
      return k >= 0
        ? { name: s.slice(0, k).trim() || String(j + 1), url: s.slice(k + 1).trim() }
        : { name: String(j + 1), url: s };
    }).filter((e) => /^https?:\/\//.test(e.url));
    const m3u8 = eps.filter((e) => isM3u8(e.url)).length;
    // 只要能直接播的 m3u8 线路；网页分享链接那种要二次解析的不要
    if (eps.length && m3u8 >= eps.length * 0.6) lines.push({ flag: froms[i] || `线路${i + 1}`, eps });
  });
  const did = String(v.vod_douban_id || '');
  return {
    site: src.key, siteName: src.name, id: v.vod_id,
    name: String(v.vod_name || '').trim(), sub: v.vod_sub || '',
    year: parseInt(v.vod_year, 10) || null, area: v.vod_area || '', lang: v.vod_lang || '',
    type: v.type_name || '', pic: v.vod_pic || '', remarks: v.vod_remarks || '',
    actor: v.vod_actor || '', director: v.vod_director || '',
    content: String(v.vod_content || '').replace(/<[^>]+>/g, '').replace(/&nbsp;|&#160;/g, ' ').replace(/\s+/g, ' ').trim(),
    score: parseFloat(v.vod_douban_score) || null, // 站点自带的 vod_score 不靠谱，只认豆瓣分
    doubanId: did && did !== '0' ? did : '',
    lines,
  };
}

async function searchOne(src, q) {
  return memo(`s:${src.key}:${q}`, 20 * 60e3, async () => {
    const j = await getJson(`${src.api}?ac=detail&wd=${encodeURIComponent(q)}`, { prefer: 'proxy', timeout: 9000 });
    return (j.list || [])
      .filter((v) => !ADULT.test(v.type_name || '') && !NOT_FILM.test(v.type_name || '') && !/\[(电影|影视)解说\]/.test(v.vod_name || ''))
      .map((v) => parseVod(src, v))
      .filter((v) => v.lines.length);
  });
}

// 并发问所有源：全部回来、或者过了 2.5 秒且回来了四分之三、或者到 wait 上限，就先返回；
// 慢的源继续在后台跑，结果进缓存，下次直接有
export async function searchAll(q, { wait = 6000 } = {}) {
  const done = [];
  const t0 = Date.now();
  const tasks = SOURCES.map((s) => searchOne(s, q).then(
    (list) => done.push({ site: s.key, list }),
    (e) => done.push({ site: s.key, list: [], err: String(e?.message || e) }),
  ));
  await new Promise((resolve) => {
    const timer = setInterval(() => {
      const el = Date.now() - t0;
      if (done.length === tasks.length || el >= wait || (el >= 2500 && done.length >= tasks.length * 0.75)) {
        clearInterval(timer);
        resolve();
      }
    }, 100);
  });
  return done.slice();
}

// 把各站结果按「归一片名 + 年份（允许差 1 年）」归并
export function group(results, q = '') {
  const groups = [];
  for (const { list } of results) {
    for (const v of list) {
      let n = norm(v.name);
      // 「来自远方2026」这种片名末尾带上映年份的，去掉年份再比
      if (v.year && n.length > 4 && n.endsWith(String(v.year))) n = n.slice(0, -4);
      let g = groups.find((x) => x.n === n && (x.year === v.year || (x.year && v.year && Math.abs(x.year - v.year) <= 1)));
      if (!g) {
        g = {
          n, name: v.name, year: v.year, pic: v.pic, type: v.type, area: v.area, lang: v.lang,
          remarks: v.remarks, score: v.score, content: v.content, actor: v.actor, director: v.director,
          doubanId: v.doubanId, sources: [],
        };
        groups.push(g);
      }
      for (const k of ['pic', 'content', 'doubanId', 'actor', 'director', 'area', 'score']) if (!g[k] && v[k]) g[k] = v[k];
      if (g.sources.some((s) => s.site === v.site)) continue; // 同一站同名多条只留第一条
      g.sources.push({ site: v.site, siteName: v.siteName, id: v.id, remarks: v.remarks, lines: v.lines });
    }
  }
  const nq = norm(q);
  const rank = (g) => (g.n === nq ? 0 : g.n.startsWith(nq) ? 1 : g.n.includes(nq) ? 2 : 3) * 10 + (SHORT.test(g.type) ? 5 : 0);
  return groups.sort((a, b) => rank(a) - rank(b) || b.sources.length - a.sources.length || (b.year || 0) - (a.year || 0));
}

// 线路排序：集数多的在前，同集数按站点优先级
function sortSources(sources) {
  const order = new Map(SOURCES.map((s, i) => [s.key, i]));
  const eps = (s) => Math.max(...s.lines.map((l) => l.eps.length));
  return sources.sort((a, b) => eps(b) - eps(a) || order.get(a.site) - order.get(b.site));
}

function merge(groups) {
  const g = { ...groups[0], sources: [] };
  for (const x of groups) {
    for (const k of ['pic', 'content', 'doubanId', 'actor', 'director', 'score']) if (!g[k] && x[k]) g[k] = x[k];
    for (const s of x.sources) if (!g.sources.some((y) => y.site === s.site)) g.sources.push(s);
  }
  g.sources = sortSources(g.sources);
  return g;
}

// 给定片名（来自豆瓣或搜索结果）找可播线路
export async function resolve({ title, year, db }) {
  const results = await searchAll(title, { wait: 6500 });
  const groups = group(results, title);
  const nt = norm(title);
  let exact = groups.filter((g) => g.n === nt || stripS1(g.n) === stripS1(nt));
  if (db) {
    const byDb = exact.filter((g) => g.doubanId === String(db));
    if (byDb.length) exact = byDb;
  }
  if (year && exact.length) {
    const near = exact.filter((g) => !g.year || Math.abs(g.year - year) <= 1);
    exact = near.length ? near : [];
  } else if (exact.length > 1) {
    // 没有年份时，同名不同年份的当作不同作品，取线路最多的那组
    exact.sort((a, b) => b.sources.length - a.sources.length);
    const y = exact[0].year;
    exact = exact.filter((g) => !y || !g.year || Math.abs(g.year - y) <= 1);
  }
  const match = exact.length ? merge(exact) : null;
  const others = groups.filter((g) => !exact.includes(g)).slice(0, 24).map(slim);
  return { match, others };
}

// 列表展示用：去掉线路明细，只留站点数
export const slim = (g) => ({
  name: g.name, year: g.year, pic: g.pic, type: g.type, remarks: g.remarks, score: g.score,
  doubanId: g.doubanId, count: g.sources.length,
});

export async function search(q) {
  const results = await searchAll(q);
  return group(results, q).slice(0, 60).map(slim);
}
