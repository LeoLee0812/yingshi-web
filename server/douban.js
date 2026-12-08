// 豆瓣：首页榜单、条目详情（拿韩文原名）、韩文片名搜索（转成中文片名）
import { getJson } from './net.js';
import { cached } from './cache.js';

const PC = { referer: 'https://movie.douban.com/' };
const MOBILE = {
  referer: 'https://m.douban.com/',
  'user-agent': 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148',
};

// 豆瓣限流：同时最多 2 个请求，两次之间至少隔 250ms
let active = 0;
let last = 0;
let timer = null;
const queue = [];
function throttle(fn) {
  return new Promise((resolve, reject) => { queue.push({ fn, resolve, reject }); pump(); });
}
function pump() {
  if (timer || active >= 2 || !queue.length) return;
  const wait = last + 250 - Date.now();
  if (wait > 0) { timer = setTimeout(() => { timer = null; pump(); }, wait); return; }
  const { fn, resolve, reject } = queue.shift();
  active++;
  last = Date.now();
  fn().then(resolve, reject).finally(() => { active--; pump(); });
  pump();
}
const dget = (url, headers) => throttle(() => getJson(url, { prefer: 'direct', timeout: 9000, headers }));

const HOUR = 3600e3;

// 首页各排：col = m.douban.com 的榜单（带年份），tag = movie.douban.com 的标签筛选
export const ROWS = {
  zh: [
    { key: 'tv_hot', col: 'tv_hot', type: 'tv' },
    { key: 'movie_hot', col: 'movie_hot_gaia', type: 'movie' },
    { key: 'show_hot', col: 'show_hot', type: 'tv' },
    { key: 'anime', col: 'tv_animation', type: 'tv' },
    { key: 'movie_top', tag: '豆瓣高分', type: 'movie', sort: 'recommend' },
    { key: 'tv_us', col: 'tv_american', type: 'tv' },
    { key: 'tv_kr', col: 'tv_korean', type: 'tv' },
  ],
  ko: [
    { key: 'kr_now', col: 'tv_korean', type: 'tv' },
    { key: 'anissia', kind: 'anissia' },
    { key: 'kr_best', tag: '韩剧', type: 'tv', sort: 'rank' },
    { key: 'kr_movie', tag: '韩国', type: 'movie', sort: 'recommend' },
    { key: 'kr_movie_best', tag: '韩国', type: 'movie', sort: 'rank' },
    { key: 'kr_show', col: 'show_foreign', type: 'tv', only: '韩国' },
    { key: 'anime', col: 'tv_animation', type: 'tv' },
    { key: 'kofa', kind: 'kofa' },
  ],
};

const pick = (o, ...ks) => { for (const k of ks) if (o?.[k]) return o[k]; return ''; };

async function collection(col, count = 30) {
  const j = await dget(`https://m.douban.com/rexxar/api/v2/subject_collection/${col}/items?start=0&count=${count}`, MOBILE);
  return (j.subject_collection_items || []).map((x) => ({
    db: String(x.id), title: x.title, year: parseInt(x.year, 10) || null,
    cover: pick(x.pic, 'normal', 'large') || x.cover?.url || '',
    rate: x.rating?.value || null, type: x.type === 'movie' ? 'movie' : 'tv',
    sub: x.card_subtitle || '',
  }));
}

async function byTag(type, tag, sort = 'recommend', limit = 30) {
  const url = `https://movie.douban.com/j/search_subjects?type=${type}&tag=${encodeURIComponent(tag)}&sort=${sort}&page_limit=${limit}&page_start=0`;
  const j = await dget(url, PC);
  return (j.subjects || []).map((x) => ({
    db: String(x.id), title: x.title, year: null, cover: x.cover || '',
    rate: parseFloat(x.rate) || null, type, sub: x.episodes_info || '',
  }));
}

export function row(def) {
  return cached('douban-row', JSON.stringify(def), 3 * HOUR, async () => {
    let items = def.col ? await collection(def.col) : await byTag(def.type, def.tag, def.sort);
    if (def.only) items = items.filter((x) => x.sub.includes(def.only));
    return items.length ? items : null;
  });
}

// 条目详情：标题、韩文原名、年份、简介、评分
export function subject(id) {
  return cached('douban-subject-v2', id, 7 * 24 * HOUR, async () => {
    const d = await dget(`https://m.douban.com/rexxar/api/v2/subject/${encodeURIComponent(id)}`, MOBILE);
    if (!d?.title) return null;
    return {
      db: String(d.id || id), title: d.title, original: d.original_title || '',
      year: parseInt(d.year, 10) || null, type: d.is_tv || d.type === 'tv' ? 'tv' : 'movie',
      intro: d.intro || '', rate: d.rating?.value || null, sub: d.card_subtitle || '',
      cover: pick(d.pic, 'normal', 'large'), countries: d.countries || [], genres: d.genres || [],
      episodes: d.episodes_count || 0, aka: d.aka || [],
    };
  });
}

// 豆瓣搜索（支持韩文/日文/英文原名）→ 中文条目
export function searchSubjects(q) {
  return cached('douban-search', q, 24 * HOUR, async () => {
    const j = await dget(`https://m.douban.com/rexxar/api/v2/search/movie?q=${encodeURIComponent(q)}&count=24`, MOBILE);
    return (j.items || [])
      .filter((it) => it.target_type === 'movie' || it.target_type === 'tv')
      .map((it) => {
        const t = it.target || {};
        return {
          db: String(t.id), title: t.title, year: parseInt(t.year, 10) || null,
          cover: t.cover_url || pick(t.pic, 'normal', 'large'), rate: t.rating?.value || null,
          type: it.target_type, sub: t.card_subtitle || '',
        };
      });
  });
}
