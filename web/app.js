// 前端：hash 路由的单页应用（首页 / 搜索 / 播放 / 韩国经典片）
import { T } from './i18n.js';
import { deskPlayer } from './player.js';
import { enPanel, enPanelOk } from './enpanel.js';

const LANG = location.pathname.startsWith('/ko') ? 'ko' : 'zh';
// 电视模式：投影仪 App（UA 带 YingshiTV）或链接带 ?tv，用遥控器方向键操作
const TV = /YingshiTV/.test(navigator.userAgent) || /[?&]tv\b/.test(location.search);
const PHONE = !TV && (/YingshiPhone/.test(navigator.userAgent) || !!window.YSPhone);
// 服务端配置（看剧学英语是否开启），启动时拉一次
const CFG = { enStudy: false };
// 路由切换时自己回到顶部，不要浏览器恢复旧的滚动位置
if ('scrollRestoration' in history) history.scrollRestoration = 'manual';
const t = T[LANG];
const $ = (s, el = document) => el.querySelector(s);
const view = $('#view');

document.documentElement.lang = LANG === 'ko' ? 'ko' : 'zh-CN';
document.documentElement.classList.toggle('ko', LANG === 'ko');
document.documentElement.classList.toggle('tv', TV);
document.documentElement.classList.toggle('phone', PHONE);
// 手机壳同步顶部状态栏颜色，让状态栏和主题顶栏融为一体
if (window.YSPhone?.setBarColor) {
  const syncBar = () => {
    const bg = getComputedStyle(document.documentElement).getPropertyValue('--paper').trim();
    if (bg) try { window.YSPhone.setBarColor(bg); } catch {}
  };
  syncBar();
  window.addEventListener('load', syncBar);
  new MutationObserver(syncBar).observe(document.documentElement, { attributes: true, attributeFilter: ['data-lv'] });
}
document.title = t.brand;
$('#brand').textContent = t.brand;
$('#q').placeholder = t.search;

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const img = (u) => (u ? `/img?${TV ? 's=1&' : ''}u=${encodeURIComponent(u)}` : '');
const hasHangul = (s) => /[가-힣]/.test(s || '');

async function api(path, opts) {
  const r = await fetch(path, opts);
  if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || `HTTP ${r.status}`);
  return r.json();
}

let toastTimer;
function toast(msg, ms = 2800) {
  const el = $('#toast');
  el.textContent = msg;
  el.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('show'), ms);
}

// localStorage 在无痕模式等情况下可能不可用，全部兜住
const store = {
  get(k, d) { try { const v = localStorage.getItem(k); return v == null ? d : JSON.parse(v); } catch { return d; } },
  set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch {} },
};

// 历史记录：本地先存一份（打开就有），同时同步到服务端 state/history.json（换浏览器、清缓存都还在）
let histCache = store.get('ys.history', []);
const histPost = (body) => fetch('/api/history', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) }).catch(() => {});
const byAt = (a, b) => (b.at || 0) - (a.at || 0);
const hist = {
  all: () => histCache,
  get: (key) => histCache.find((h) => h.key === key),
  put(item) {
    const it = { ...item, at: Date.now() };
    histCache = [it, ...histCache.filter((h) => h.key !== it.key)].slice(0, 300);
    store.set('ys.history', histCache);
    histPost({ item: it });
  },
  del(key) {
    histCache = histCache.filter((h) => h.key !== key);
    store.set('ys.history', histCache);
    return fetch(`/api/history?key=${encodeURIComponent(key)}`, { method: 'DELETE' }).catch(() => {});
  },
  clear() {
    histCache = [];
    store.set('ys.history', histCache);
    return fetch('/api/history?all=1', { method: 'DELETE' }).catch(() => {});
  },
  // 以服务端为准；第一次同步时把这个浏览器里原有的记录传上去；本地比服务端新的（断网时存的）也保留
  async sync() {
    const r = await api('/api/history').catch(() => null);
    if (!r) return;
    const map = new Map(r.items.map((x) => [x.key, x]));
    const first = !store.get('ys.histSynced', false);
    const up = histCache.filter((x) => (first && !map.has(x.key)) || (map.has(x.key) && (x.at || 0) > (map.get(x.key).at || 0)));
    for (const x of up) map.set(x.key, x);
    if (up.length) await histPost({ items: up });
    store.set('ys.histSynced', true);
    histCache = [...map.values()].sort(byAt).slice(0, 300);
    store.set('ys.history', histCache);
  },
};
const histDone = (h) => h.d > 0 && h.t / h.d > 0.95;
const isSeries = (h) => h.epTotal > 1 || (!h.epTotal && h.epNo > 0);
function histTag(h) {
  if (h.kind === 'kofa') return '';
  // 改版前存的旧记录没有 epTotal，不知道有没有下一集，只显示看到第几集
  if (isSeries(h)) return histDone(h) && h.epTotal ? (h.nextNo ? t.nextShort(h.nextNo) : t.finishedAll) : (h.epNo ? t.ep(h.epNo) : '');
  return histDone(h) ? t.finished : '';
}

const watchHref = (p) => {
  const sp = new URLSearchParams();
  for (const [k, v] of Object.entries(p)) if (v !== undefined && v !== null && v !== '') sp.set(k, v);
  return `#/watch?${sp}`;
};
const withParam = (href, k, v) => {
  const [path, qs] = href.split('?');
  const sp = new URLSearchParams(qs || '');
  sp.set(k, v);
  return `${path}?${sp}`;
};

// 集名：「第01集」→ 第1集 / 1화；其它（HD中字、正片）原样
function epNum(name, i) {
  const m = String(name).match(/^\s*第?\s*0*(\d{1,4})\s*[集话話期]?\s*$/) || String(name).match(/第\s*0*(\d{1,4})\s*[集话話]/);
  return m ? Number(m[1]) : i + 1;
}
function epLabel(name, i) {
  const m = String(name).match(/^\s*第?\s*0*(\d{1,4})\s*[集话話]?\s*$/);
  return m ? t.ep(Number(m[1])) : name;
}

// 韩国版：采集站给的中文地区、类型、更新状态翻成韩语
const KO_WORDS = [
  [/中国大陆|大陆|内地|国产/g, '중국'], [/香港/g, '홍콩'], [/台湾/g, '대만'], [/韩国/g, '한국'], [/日本/g, '일본'],
  [/美国/g, '미국'], [/英国/g, '영국'], [/泰国/g, '태국'], [/欧美/g, '서양'], [/日韩/g, '한일'], [/港台/g, '홍콩·대만'],
  [/动漫|动画/g, '애니'], [/综艺/g, '예능'], [/剧$/g, ' 드라마'], [/电影|片$/g, ' 영화'],
  [/更新至第?\s*(\d+(?:\.\d+)?)\s*[集话期]/g, '$1화까지'], [/全\s*(\d+)\s*[集话]/g, '전 $1화'], [/第\s*0*(\d+)\s*[集话]/g, '$1화'],
  [/已?完结|全集/g, '완결'], [/HD中字|中字|正片|HD|蓝光|高清/g, 'HD'],
];
function koMeta(s) {
  let out = s;
  for (const [re, to] of KO_WORDS) out = out.replace(re, to);
  return /[一-鿿]/.test(out) ? s : out.trim(); // 还剩中文就说明不认识，原样显示
}

// ---------- 卡片 ----------
function card({ href, cover, title, rate, tag, prog, wide, db }) {
  return `<a class="card${wide ? ' wide' : ''}" href="${esc(href)}"${db ? ` data-db="${esc(db)}"` : ''}>
    <div class="pic"><span class="noimg"></span>${cover ? `<img loading="lazy" decoding="async" ${TV ? 'data-src' : 'src'}="${esc(img(cover))}" alt="" onerror="this.remove()">` : ''}${rate ? `<span class="rate">${esc(Number(rate).toFixed(1))}</span>` : ''}${tag ? `<span class="tag">${esc(tag)}</span>` : ''}${prog ? `<span class="prog"><i style="width:${Math.round(Math.min(1, prog) * 100)}%"></i></span>` : ''}</div>
    <div class="t">${esc(title)}</div></a>`;
}
const doubanCard = (it, anime) => card({
  href: watchHref({ t: it.title, y: it.year, db: it.db, a: anime ? 1 : '' }),
  cover: it.cover, title: it.title, rate: it.rate, db: it.db,
});
const anissiaCard = (a) => card({ href: watchHref({ t: a.cn, o: a.ja, ko: a.ko, a: 1 }), cover: a.cover, title: LANG === 'ko' ? a.ko : a.cn });
const kofaCard = (f) => card({
  href: `#/classic?yt=${f.yt}`, cover: f.cover, title: f.year ? `${f.title} (${f.year})` : f.title, wide: true,
  tag: f.koSub ? t.koSubTag : '',
});
const historyCard = (h) => card({
  href: h.href, cover: h.pic, title: (LANG === 'ko' && h.ko) || h.title,
  tag: histTag(h), prog: h.d ? h.t / h.d : 0, wide: h.kind === 'kofa',
});
const histRow = (cards) => `<section class="row" data-row="history"><h2><a class="row-link" href="#/history">${esc(t.history)}<span aria-hidden="true"> ›</span></a></h2><div class="strip">${cards.join('')}</div></section>`;
const rowHtml = (key, title, cards) => `<section class="row" data-row="${esc(key)}"><h2>${esc(title)}</h2><div class="strip">${cards.join('')}</div></section>`;
const skCards = (n) => Array.from({ length: n }, () => '<div class="card"><div class="pic sk"></div></div>').join('');
const skRows = (n) => Array.from({ length: n }, () => `<section class="row"><div class="sk sk-line"></div><div class="strip">${skCards(9)}</div></section>`).join('');

// 韩国版：卡片进入视口后再去拿韩文片名（豆瓣原名 / Anissia 译名），结果记在本地
const koQueue = [];
let koActive = 0;
function applyKo(el, ko) {
  const tt = $('.t', el);
  if (tt) tt.textContent = ko;
  el.setAttribute('href', withParam(el.getAttribute('href'), 'ko', ko));
}
function pumpKo() {
  while (koActive < 2 && koQueue.length) {
    const el = koQueue.shift();
    const db = el.dataset.db;
    koActive++;
    api(`/api/kotitle?db=${encodeURIComponent(db)}`)
      .then((d) => { store.set(`ys.kt.${db}`, d.ko || ''); if (d.ko) applyKo(el, d.ko); })
      .catch(() => {})
      .finally(() => { koActive--; pumpKo(); });
  }
}
const io = 'IntersectionObserver' in window
  ? new IntersectionObserver((ents) => {
    for (const en of ents) if (en.isIntersecting) { io.unobserve(en.target); koQueue.push(en.target); pumpKo(); }
  }, { rootMargin: '200px' })
  : null;
function observeKo(root) {
  if (LANG !== 'ko') return;
  root.querySelectorAll('a.card[data-db]').forEach((el) => {
    const c = store.get(`ys.kt.${el.dataset.db}`, null);
    if (c !== null) { if (c) applyKo(el, c); return; }
    if (io) io.observe(el); else { koQueue.push(el); pumpKo(); }
  });
}

// ---------- 首页 ----------
async function home() {
  view.innerHTML = skRows(4);
  let data;
  try { data = await api(`/api/home?lang=${LANG}`); } catch { view.innerHTML = `<div class="empty">${esc(t.loadFail)}</div>`; return; }
  if (TV) { tvHome(data); return; }
  const parts = [];
  const h = hist.all().filter((x) => !(TV && x.kind === 'kofa')).slice(0, 20);
  if (h.length) parts.push(histRow(h.map(historyCard)));
  for (const r of data.rows) {
    if (TV && r.kind === 'kofa') continue;
    const title = t.rows[r.key] || r.key;
    if (r.kind === 'kofa') parts.push(rowHtml(r.key, title, r.items.map(kofaCard)));
    else if (r.kind === 'anime') parts.push(rowHtml(r.key, title, r.pending ? [skCards(9)] : r.items.map(anissiaCard)));
    else parts.push(rowHtml(r.key, title, r.items.map((it) => doubanCard(it, r.anime))));
  }
  view.innerHTML = parts.join('');
  observeKo(view);
  if (data.rows.some((r) => r.pending)) fillAnissia();
}
async function fillAnissia(tries = 0) {
  const sec = $('[data-row="anissia"]');
  if (!sec) return;
  try {
    const { items } = await api('/api/anissia');
    if (!items.length) { sec.remove(); return; }
    $('.strip', sec).innerHTML = items.map(anissiaCard).join('');
  } catch {
    if (tries < 4) setTimeout(() => fillAnissia(tries + 1), 5000);
  }
}

// ---------- 搜索 ----------
async function search(q) {
  $('#q').value = q;
  const head = `<h1 class="page-h">${esc(t.resultsFor(q))}</h1>`;
  view.innerHTML = `${head}<div class="grid">${skCards(12)}</div>`;
  let d;
  try { d = await api(`/api/search?q=${encodeURIComponent(q)}&lang=${LANG}`); } catch { view.innerHTML = `${head}<div class="empty">${esc(t.loadFail)}</div>`; return; }
  const cards = [
    ...d.douban.map((it) => doubanCard(it)),
    ...d.vod.map((g) => card({
      href: watchHref({ t: g.name, y: g.year, db: g.doubanId }), cover: g.pic, title: g.name,
      tag: g.remarks, db: LANG === 'ko' ? g.doubanId : '',
    })),
  ];
  let html = head;
  if (cards.length) html += `<div class="grid">${cards.join('')}</div>`;
  if (TV) { tvWall([{ key: 'q', title: t.resultsFor(q), cards }], { empty: t.noResult }); return; }
  if (d.kofa.length) html += `<section class="row"><h2>${esc(t.classics)}</h2><div class="grid wide">${d.kofa.map(kofaCard).join('')}</div></section>`;
  if (!cards.length && !d.kofa.length) html += `<div class="empty">${esc(t.noResult)}</div>`;
  view.innerHTML = html;
  observeKo(view);
}

// ---------- 播放页 ----------
let player = null;
function destroyPlayer() {
  document.documentElement.classList.remove('tvfs-on');
  if (!player) return;
  try { player.save(); } catch {}
  player.hls?.destroy();
  clearTimeout(player.stallTimer);
  clearInterval(player.subPoll);
  player.ui?.destroy();
  player.en?.destroy();
  player = null;
}

function guessLang(m, info, anime) {
  // 先看原名用的是什么文字：合拍片国家常写好几个（我独自升级是「日本 韩国」，其实是日语配音）
  const orig = String(info?.original || '');
  if (/[\u3040-\u30ff]/.test(orig)) return 'ja';
  if (/[\uac00-\ud7a3]/.test(orig)) return 'ko';
  const c = (info?.countries || []).join(' ');
  if (anime && /日本/.test(c)) return 'ja';
  if (/韩国/.test(c)) return 'ko';
  if (/日本/.test(c)) return 'ja';
  if (/美国|英国|加拿大|澳大利亚|爱尔兰|新西兰/.test(c)) return 'en';
  if (/中国/.test(c)) return 'zh';
  const s = `${m.type} ${m.area} ${m.lang}`;
  if (/日本|日语|日韩动漫|日本动漫/.test(s) || (anime && !/国产|中国|大陆|国漫/.test(s))) return 'ja';
  if (/韩/.test(s)) return 'ko';
  if (/美国|英国|欧美|英语/.test(s)) return 'en';
  if (/国产|大陆|中国|香港|台湾|华语|国语|粤语|内地|港台/.test(s)) return 'zh';
  return 'auto';
}

// 播放器的 poster 是一张 1×1 透明图：安卓电视的 WebView 在视频没出画面前会自己画一个灰色大播放按钮，用透明封面把它顶掉
async function watch(params) {
  const shown = (LANG === 'ko' && params.get('ko')) || params.get('t') || '';
  view.innerHTML = `<div class="watch">
    <div class="player"><div class="msg"><div class="spin"></div></div></div>
    <div class="w-head"><div><h1 class="w-title">${esc(shown)}</h1><div class="w-meta">${esc(t.finding)}…</div></div></div>
  </div>`;
  let r;
  try {
    r = await api(`/api/resolve?${new URLSearchParams({ t: params.get('t') || '', y: params.get('y') || '', db: params.get('db') || '' })}`);
  } catch {
    $('.w-meta').textContent = t.loadFail;
    $('.player .msg').textContent = '';
    return;
  }
  const info = r.info;
  if (!r.match) {
    $('.player').remove();
    $('.w-meta').textContent = t.none;
    if (r.others?.length) {
      $('.watch').insertAdjacentHTML('beforeend', `<div class="w-more"><h2 class="page-h" style="margin-left:0">${esc(t.maybe)}</h2><div class="grid" style="padding:0">${r.others.map((g) => card({
        href: watchHref({ t: g.name, y: g.year, db: g.doubanId }), cover: g.pic, title: g.name, tag: g.remarks,
      })).join('')}</div></div>`);
    }
    return;
  }
  const m = r.match;
  const anime = params.get('a') === '1' || /动漫|动画|番剧/.test(m.type) || !!info?.genres?.includes('动画');
  const original = params.get('o') || info?.original || '';
  let title = m.name;
  if (LANG === 'ko') title = params.get('ko') || (hasHangul(original) ? original : '') || m.name;
  const key = `${m.n || m.name}|${m.year || ''}`;
  const lang = guessLang(m, info, anime);

  // 线路：每个站的每条 m3u8 线路拉平
  const opts = [];
  m.sources.forEach((s) => s.lines.forEach((l, li) => opts.push({ label: s.siteName + (s.lines.length > 1 ? ` ${li + 1}` : ''), eps: l.eps })));
  const h = hist.get(key);
  let oi = h ? Math.max(0, opts.findIndex((o) => o.label === h.line)) : 0;
  let ep = h ? Math.min(h.ep || 0, opts[oi].eps.length - 1) : 0;
  let startAt = h?.t || 0;
  // 上次那集已经看完：直接从下一集开头播
  if (h && histDone(h) && ep + 1 < opts[oi].eps.length) { ep += 1; startAt = 0; }
  // 链接里指定了集数（历史记录页的「下一集」按钮）
  if (params.get('ep') !== null && Number.isFinite(Number(params.get('ep')))) {
    const want = Math.min(Math.max(0, Number(params.get('ep'))), opts[oi].eps.length - 1);
    startAt = h && want === h.ep ? h.t : 0;
    ep = want;
  }

  const meta = [m.year, info?.rate ? `★ ${Number(info.rate).toFixed(1)}` : '', m.area || (info?.countries || [])[0], m.type, m.remarks]
    .filter(Boolean).map((x) => `<span>${esc(LANG === 'ko' ? koMeta(String(x)) : x)}</span>`).join('');
  const intro = info?.intro || m.content || '';
  const videoHtml = `<video${TV ? ' tabindex="0"' : ''} playsinline preload="auto" controlslist="nodownload" poster="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"></video><div class="msg"><div class="spin"></div></div>`;
  view.innerHTML = `<div class="watch">
    <div class="player">${TV ? videoHtml : `<div class="p-stage">${videoHtml}</div>`}</div>
    ${TV ? '' : '<div class="m-bar" hidden></div>'}
    <div class="w-head"><div><h1 class="w-title">${esc(title)}</h1><div class="w-meta">${meta}</div></div></div>
    <div class="subbar" hidden></div>
    <div class="chips" role="tablist" aria-label="${esc(t.lines)}"></div>
    <div class="eps" aria-label="${esc(t.eps)}"></div>
    ${intro ? `<p class="intro">${esc(intro)}</p>` : ''}
  </div>`;
  $('.intro')?.addEventListener('click', (e) => e.currentTarget.classList.toggle('open'));
  if (LANG === 'ko' && !hasHangul(title) && params.get('db')) {
    api(`/api/kotitle?db=${encodeURIComponent(params.get('db'))}`).then((d) => { if (d.ko) { title = d.ko; $('.w-title').textContent = d.ko; P.ui?.episode(); } }).catch(() => {});
  }

  const video = $('video');
  const msg = $('.player .msg');
  const tried = new Set();
  let hls = null;
  let lastSave = 0;
  let mediaRecovered = false;
  const P = (player = { video, save, hls: null, stallTimer: 0, subPoll: 0 });
  if (TV) tvPlayer(P, title);
  else {
    const mbar = $('.m-bar');
    const syncEnUi = (st) => {
      P.ui?.syncEn(st);
      if (!mbar) return;
      const qaBtn = mbar.querySelector('[data-m="qa"]');
      if (qaBtn) {
        qaBtn.classList.toggle('on', !!st.open);
        const badge = qaBtn.querySelector('.m-badge');
        if (badge) { badge.hidden = !st.count; badge.textContent = st.count > 99 ? '99' : String(st.count || ''); }
      }
      const exBtn = mbar.querySelector('[data-m="explain"]');
      if (exBtn) exBtn.disabled = !!st.busy;
    };
    // 中文版在本机或局域网手机打开时：截图讲解台词、追问答疑、收工记进英语学习记录
    if (LANG === 'zh' && enPanelOk()) {
      P.en = enPanel({
        video, root: $('.player'),
        ctx: () => ({ title: m.name, ep: opts[oi].eps.length > 1 ? epLabel(opts[oi].eps[ep].name, ep) : '', at: new Date((video.currentTime || 0) * 1000).toISOString().slice(11, 19).replace(/^00:/, '') }),
        cue: () => { const c = $('.burnmask:not([hidden]) .en-cue'); return c ? c.textContent.trim() : ''; },
        onChange: syncEnUi,
      });
    }
    P.ui = deskPlayer({
      en: P.en,
      video, root: $('.player'), t, store,
      eps: () => ({ labels: opts[oi].eps.map((e, i) => epLabel(e.name, i)), cur: ep }),
      go: (i) => { tried.clear(); load(oi, i, 0); P.ui.hint(epLabel(opts[oi].eps[i].name, i), 1500); },
      info: () => ({ title, cover: img(info?.cover || m.pic) }),
      // 控制条出来时，学英语模式的英文字幕往上让一让
      onShow: (v) => $('.burnmask')?.classList.toggle('up', v),
    });
    if (mbar) {
      const share = window.YSPhone?.shareShot ? `<button type="button" class="m-act" data-m="share">↗ ${esc(t.shareShot)}</button>` : '';
      mbar.innerHTML = `${P.en ? `<button type="button" class="m-act primary" data-m="explain">✦ ${esc(t.explain)}</button>` : ''}
        <button type="button" class="m-act" data-m="back5">−5s</button>
        ${P.en ? `<button type="button" class="m-act" data-m="qa">${esc(t.qa)}<i class="m-badge" hidden></i></button>` : ''}
        <button type="button" class="m-act" data-m="shot">${esc(t.shot)}</button>${share}`;
      mbar.hidden = false;
      mbar.addEventListener('click', (e) => {
        const act = e.target.closest('[data-m]')?.dataset.m;
        if (act === 'explain') P.en?.shot();
        else if (act === 'qa') P.en?.toggle();
        else if (act === 'back5') P.ui.seekBy(-5);
        else if (act === 'shot') P.ui.shot('save');
        else if (act === 'share') P.ui.shot('share');
      });
    }
  }

  function renderChips() {
    $('.chips').innerHTML = opts.length > 1
      ? opts.map((o, i) => `<button class="chip${i === oi ? ' on' : ''}" data-i="${i}" role="tab" aria-selected="${i === oi}">${esc(o.label)}</button>`).join('')
      : '';
  }
  function renderEps() {
    const eps = opts[oi].eps;
    $('.eps').innerHTML = eps.length > 1
      ? eps.map((e, i) => `<button class="ep${i === ep ? ' on' : ''}" data-i="${i}" title="${esc(e.name)}">${esc(epLabel(e.name, i))}</button>`).join('')
      : '';
  }
  $('.chips').addEventListener('click', (e) => {
    const b = e.target.closest('.chip');
    if (b) { tried.clear(); load(Number(b.dataset.i), Math.min(ep, opts[Number(b.dataset.i)].eps.length - 1), video.currentTime); }
  });
  $('.eps').addEventListener('click', (e) => {
    const b = e.target.closest('.ep');
    if (b) { tried.clear(); load(oi, Number(b.dataset.i), 0); }
  });

  function save(force) {
    if (!video.duration || !Number.isFinite(video.duration)) return;
    if (!force && Date.now() - lastSave < 5000) return;
    lastSave = Date.now();
    const eps = opts[oi].eps;
    const e = eps[ep];
    const nxt = eps[ep + 1];
    hist.put({
      key, kind: 'vod', title: m.name, ko: LANG === 'ko' ? title : params.get('ko') || '', year: m.year,
      pic: info?.cover || m.pic, href: watchHref({ t: m.name, y: m.year, db: params.get('db') || m.doubanId, o: original, ko: params.get('ko'), a: anime ? 1 : '' }),
      line: opts[oi].label, ep, epNo: eps.length > 1 ? epNum(e.name, ep) : 0, epTotal: eps.length,
      nextNo: nxt ? epNum(nxt.name, ep + 1) : 0, t: video.currentTime, d: video.duration,
    });
  }

  function load(i, e, at = 0) {
    oi = i;
    ep = e;
    mediaRecovered = false;
    renderChips();
    renderEps();
    P.ui?.episode();
    msg.innerHTML = '<div class="spin"></div>';
    const url = opts[oi].eps[ep].url;
    const src = `/m3u8?u=${encodeURIComponent(url)}`;
    hls?.destroy();
    hls = null;
    P.clock = null;
    clearTimeout(P.stallTimer);
    // 25 秒还没开始播就当这条线路不行
    P.stallTimer = setTimeout(() => { if (video.readyState < 3) fallback(); }, 25000);
    if (window.Hls?.isSupported()) {
      // 投影仪只有 823MB 内存：缓冲放太多，片子越放越吃内存，系统一缺内存声音就断。电脑上照旧多缓冲一点
      const tv = /YingshiTV/.test(navigator.userAgent) || /[?&]tv\b/.test(location.search);
      hls = new window.Hls(tv
        ? { maxBufferLength: 20, maxMaxBufferLength: 30, maxBufferSize: 20 * 1000 * 1000, backBufferLength: 10, fragLoadingMaxRetry: 4, manifestLoadingMaxRetry: 2, levelLoadingMaxRetry: 2 }
        : { maxBufferLength: 45, backBufferLength: 90, fragLoadingMaxRetry: 4, manifestLoadingMaxRetry: 2, levelLoadingMaxRetry: 2 });
      P.hls = hls;
      // 片源每隔几十秒有一个断点，连续播放时播放器每过一个断点就把后面的画面往后挪一点点，十几分钟能差一秒。
      // 字幕是按分片表的时间做的，所以记下每个分片原来的起点，播放器挪了多少，字幕就跟着挪多少
      P.clock = null;
      hls.on(window.Hls.Events.LEVEL_LOADED, (_, d) => {
        let at0 = 0;
        P.clock = { details: d.details, base: d.details.fragments.map((f) => { const s = at0; at0 += f.duration; return s; }) };
      });
      hls.on(window.Hls.Events.LEVEL_PTS_UPDATED, (_, d) => {
        if (P.clock && d.details.fragments.length === P.clock.base.length) { P.clock.details = d.details; subs.retime(); }
      });
      hls.on(window.Hls.Events.ERROR, (_, d) => {
        if (!d.fatal) return;
        if (d.type === window.Hls.ErrorTypes.MEDIA_ERROR && !mediaRecovered) { mediaRecovered = true; hls.recoverMediaError(); return; }
        fallback();
      });
      hls.loadSource(src);
      hls.attachMedia(video);
    } else {
      video.src = src;
    }
    video.addEventListener('loadedmetadata', () => {
      if (at > 5 && at < video.duration - 15) video.currentTime = at;
      video.play().catch((err) => { if (P.ui && err?.name === 'NotAllowedError') { msg.innerHTML = ''; P.ui.blocked(); } });
    }, { once: true });
    subs.episode();
  }

  function fallback() {
    clearTimeout(P.stallTimer);
    tried.add(oi);
    const next = opts.findIndex((_, i) => !tried.has(i));
    if (TV) fetch(`/api/tvlog?m=${encodeURIComponent(`fallback line=${opts[oi].label} rs=${video.readyState} err=${video.error ? video.error.code : ''}`)}`).catch(() => {});
    if (next < 0) { msg.textContent = t.allFailed; return; }
    toast(t.switched(opts[next].label));
    load(next, Math.min(ep, opts[next].eps.length - 1), video.currentTime || startAt);
  }

  video.addEventListener('playing', () => { msg.innerHTML = ''; clearTimeout(P.stallTimer); });
  video.addEventListener('waiting', () => { msg.innerHTML = '<div class="spin"></div>'; });
  video.addEventListener('timeupdate', () => save());
  video.addEventListener('pause', () => save(true));
  video.addEventListener('ended', () => {
    save(true);
    if (ep < opts[oi].eps.length - 1) load(oi, ep + 1, 0);
  });

  // ---------- 韩语字幕：AI 边做边出（看画面上的中文字幕翻成韩语）→ 没有中文字幕时动漫找韩国字幕组 ----------
  // 中文版看英语片时改成「英文字幕」学英语模式：只找 OpenSubtitles 英文字幕；国内片源多半烧了中英字幕，
  // 默认在画面底部盖一条模糊遮挡条，把干净的英文字幕画在遮挡条上
  const dbId = params.get('db') || m.doubanId || '';
  const subs = (() => {
    const bar = $('.subbar');
    const en = CFG.enStudy && LANG === 'zh' && lang === 'en';
    // 韩国版一律出韩语字幕（片源都烧着中文字幕，AI 照着翻）；不再按「原声是不是韩语」自作主张跳过
    const need = en || LANG === 'ko';
    const subName = en ? t.enSub : t.koSub;
    const playerEl = $('.p-stage') || $('.player');
    let mask = store.get('ys.mask', true);
    let maskH = store.get('ys.maskh', 17); // 遮挡条高度，占画面高度的百分比
    const maskEl = document.createElement('div');
    maskEl.className = 'burnmask';
    maskEl.hidden = true;
    maskEl.innerHTML = '<div class="en-cue"></div>';
    playerEl.append(maskEl);
    const cueEl = $('.en-cue', maskEl);
    // 遮挡条按视频真实画面（去掉黑边）定位
    function placeMask() {
      const vw = video.videoWidth;
      const vh = video.videoHeight;
      const W = video.clientWidth; // 讲解栏打开时视频只占左边
      const H = video.clientHeight;
      if (!vw || !vh || !W || !H) return;
      const k = Math.min(W / vw, H / vh);
      const w = vw * k;
      const h = vh * k;
      const bh = h * maskH / 100;
      Object.assign(maskEl.style, {
        left: `${(W - w) / 2}px`, width: `${w}px`, top: `${(H - h) / 2 + h - bh}px`, height: `${bh}px`, fontSize: `${Math.max(14, h * 0.04)}px`,
      });
    }
    const masking = () => en && mask && cues.length > 0;
    function syncMask() {
      maskEl.hidden = !masking();
      if (track) track.mode = !cues.length && !ai ? 'disabled' : masking() ? 'hidden' : 'showing';
      if (!maskEl.hidden) { placeMask(); showCue(); }
    }
    function showCue() {
      // 字幕文件里的换行多半只是排版折行，合成一行；对话用「-」分人的保留换行
      cueEl.textContent = track ? [...(track.activeCues || [])].map((c) => c.text.replace(/\n(?!-)/g, ' ')).join('\n') : '';
    }
    if (en) {
      new ResizeObserver(placeMask).observe(video);
      video.addEventListener('loadedmetadata', placeMask);
    }
    const offKey = `ys.off.${key}`;
    let offset = store.get(offKey, 0);
    let pos = store.get('ys.subpos', 'up');
    let cues = [];
    let who = '';
    let link = '';
    let track = null;
    // 韩国版自动出韩语字幕；中文版画面上本来就有中文字幕，韩语字幕要手动点开
    let auto = LANG === 'ko' || en;
    let aligning = false;
    let seq = 0;
    let ai = null;
    let seekTimer = 0;

    // 分片表上的第 x 秒，在播放器里实际是第几秒
    function playAt(x) {
      const k = P.clock;
      if (!k || !k.base.length) return x;
      let lo = 0;
      let hi = k.base.length - 1;
      while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (k.base[mid] <= x) lo = mid; else hi = mid - 1; }
      const d = k.details.fragments[lo].start - k.base[lo];
      return Number.isFinite(d) ? x + d : x;
    }
    // 开始和结束用同一个偏移，跨断点的句子长度不变
    const timeOf = (c) => {
      const s = playAt(c.start / 1000) + (offset + avShift) / 1000; // 画面延后了多少，字幕跟着晚多少
      return [s, s + (c.end - c.start) / 1000];
    };
    function retime() {
      for (const c of cues) {
        if (!c.q) continue;
        const [s, e2] = timeOf(c);
        if (e2 <= 0 || Math.abs(c.q.startTime - Math.max(0, s)) < 0.04) continue;
        c.q.startTime = Math.max(0, s);
        c.q.endTime = e2;
      }
    }
    const mkCue = (c) => {
      const [s, e2] = timeOf(c);
      if (e2 <= 0) return null;
      const cue = new VTTCue(Math.max(0, s), e2, c.text);
      cue.line = pos === 'up' ? -3 : -1;
      // 知道画面上烧录字幕（中文，双语时连英文）的上沿：韩语字幕整句摆在它上面，三行不打架
      const at = pos === 'up' && c.top != null ? aboveBurned(c.top, c.text) : null;
      if (at != null) { cue.snapToLines = false; cue.line = at; }
      return cue;
    };
    // 把「烧录字幕上沿离画面顶部的比例」换算成 VTTCue 的 line（离播放器顶部的百分比，指的是字幕框的上沿）
    function aboveBurned(top, text) {
      const vw = video.videoWidth;
      const vh = video.videoHeight;
      const W = video.clientWidth;
      const H = video.clientHeight;
      if (!vw || !vh || !W || !H) return null;
      const k = Math.min(W / vw, H / vh);
      const fh = vh * k;
      const burned = (H - fh) / 2 + top * fh; // 扣掉上下黑边后的实际位置
      const font = TV ? innerHeight * 0.044 : H * 0.05; // 和 ::cue 的字号一致（电视 4.4vh，网页按浏览器默认 5%）
      const perLine = Math.max(8, Math.floor((W * 0.8) / font));
      const lines = String(text).split('\n').reduce((n, l) => n + Math.max(1, Math.ceil(l.length / perLine)), 0);
      const boxH = lines * font * 1.3 + font * 0.3;
      return Math.max(2, Math.min(90, ((burned - boxH - font * 0.25) / H) * 100));
    }
    // 视频尺寸变了（全屏 / 小窗切换、元数据刚到）：字幕位置要按新尺寸重算
    let redrawTimer = 0;
    const redraw = () => { clearTimeout(redrawTimer); redrawTimer = setTimeout(() => { if (track && cues.some((c) => c.top != null)) draw(); }, 200); };
    video.addEventListener('loadedmetadata', redraw);
    if (window.ResizeObserver) new ResizeObserver(redraw).observe(video); else window.addEventListener('resize', redraw);
    function ensureTrack() {
      if (!track) {
        track = en ? video.addTextTrack('subtitles', 'English', 'en') : video.addTextTrack('subtitles', '한국어', 'ko');
        if (en) track.addEventListener('cuechange', showCue);
      }
      track.mode = masking() ? 'hidden' : 'showing';
    }
    function draw() {
      ensureTrack();
      for (const c of [...(track.cues || [])]) track.removeCue(c);
      for (const c of cues) { c.q = mkCue(c); if (c.q) track.addCue(c.q); }
    }
    function append(list) {
      ensureTrack();
      for (const c of list) { cues.push(c); c.q = mkCue(c); if (c.q) track.addCue(c.q); }
    }
    // 精细版来了：只换有变化的句子，没变的不动，正在显示的字幕不会闪
    function replace(list) {
      ensureTrack();
      const key = (c) => `${c.start}|${c.end}|${c.text}`;
      const had = new Map(cues.map((c) => [key(c), c]));
      const now = list.map((c) => had.get(key(c)) || c);
      const stay = new Set(now);
      for (const c of cues) if (!stay.has(c) && c.q) { try { track.removeCue(c.q); } catch {} }
      for (const c of now) if (!c.q) { c.q = mkCue(c); if (c.q) track.addCue(c.q); }
      cues = now;
    }
    const fmt = (ms) => `${ms > 0 ? '+' : ''}${(ms / 1000).toFixed(1)}s`;
    const tools = () => `<button class="chip" data-act="minus">−0.5s</button><span class="state">${fmt(offset)}</span><button class="chip" data-act="plus">+0.5s</button>
      ${en ? `<button class="chip${mask ? ' on' : ''}" data-act="mask">${esc(t.mask)}</button>${mask ? '<button class="chip" data-act="mlow">▾</button><button class="chip" data-act="mhigh">▴</button>' : ''}` : ''}
      ${en && mask ? '' : `<button class="chip" data-act="pos">${esc(t.pos)} ${pos === 'up' ? '↑' : '↓'}</button>`}`;
    function ui(state, extra = {}) {
      bar.hidden = !need;
      if (!need) return;
      if (state === 'on') {
        bar.innerHTML = `<button class="chip on" data-act="off">${esc(en ? t.enSubFrom(who) : t.subFrom(who))}</button>${aligning ? `<span class="state">${esc(t.aligning)}</span>` : ''}${link ? `<a class="chip" href="${esc(link)}" target="_blank" rel="noopener">↗</a>` : ''}${tools()}`;
      } else if (state === 'ai') {
        const p = Math.round((extra.progress || 0) * 100);
        bar.innerHTML = `<button class="chip on" data-act="off">${esc(t.aiMaking(p))}</button><span class="bar-fill"><i style="transform:scaleX(${(p / 100).toFixed(3)})"></i></span>${tools()}`;
      } else if (state === 'idle') {
        bar.innerHTML = `<button class="chip" data-act="load">${esc(subName)}</button>`;
      } else if (state === 'loading') {
        bar.innerHTML = `<button class="chip" disabled>${esc(subName)}…</button>`;
      } else if (state === 'missing') {
        bar.innerHTML = `${extra.note ? `<span class="state">${esc(extra.note)}</span>` : ''}${en ? `<button class="chip" data-act="load">${esc(t.retry)}</button>` : `<button class="chip" data-act="ai">${esc(t.makeAi)}</button>`}`;
      } else if (state === 'aierr') {
        bar.innerHTML = `<span class="state">${esc(t.aiFail)}</span><button class="chip" data-act="ai">${esc(t.retry)}</button>`;
      }
    }
    function apply(c, w, l = '') {
      ai = null;
      clearInterval(P.subPoll);
      cues = c.slice();
      who = w;
      link = l;
      draw();
      syncMask();
      ui('on');
    }
    const cur = () => opts[oi].eps[ep];
    async function tryLoad() {
      const my = ++seq;
      ai = null;
      aligning = false;
      clearInterval(P.subPoll);
      ui('loading');
      const e = cur();
      const n = opts[oi].eps.length > 1 ? epNum(e.name, ep) : 1;
      try {
        // 英文字幕（看剧学英语）：OpenSubtitles 加自动对齐
        if (en) {
          if (dbId && await tryOs(my, n, e)) return;
          if (my === seq) ui('missing', { note: t.enMissing });
          return;
        }
        // 韩语：AI 字幕优先（看画面上的中文字幕翻成韩语，时间轴就是画面本身）；
        // 这条线路没有中文字幕时，动漫再找韩国字幕组；OpenSubtitles 常和片源对不上，已不用
        const st = await api(`/api/subs/ai-status?u=${encodeURIComponent(e.url)}`);
        if (my !== seq) return;
        if (st.state === 'done') { apply(st.cues, t.subAi); prefetchNext(); return; }
        if (st.state === 'running') { poll(st.id, my); return; }
        if (auto) { startAi(my); return; }
        ui('missing');
      } catch {
        if (my === seq) ui('missing');
      }
    }
    async function tryOs(my, n, e) {
      const dur = Number.isFinite(video.duration) ? Math.round(video.duration) : 0;
      const r3 = await api(`/api/subs/os?${new URLSearchParams({ db: dbId, ep: String(n), dur: String(dur), lang: en ? 'eng' : 'kor' })}`).catch(() => null);
      if (my !== seq || !r3?.found) return false;
      apply(r3.cues, 'OpenSubtitles');
      if (en) autoAlign(my, n, dur, e.url);
      return true;
    }
    // AI 做不出来：有豆瓣信息就退回 OpenSubtitles，再不行才报错
    // AI 做不了（这条线路画面上没有中文字幕）：动漫找韩国字幕组，否则提示换线路
    async function aiFailed(my, nosub = false) {
      if (anime) {
        const e = cur();
        const n = opts[oi].eps.length > 1 ? epNum(e.name, ep) : 1;
        const r2 = await api(`/api/subs/fansub?${new URLSearchParams({ t: m.name, o: original, ep: String(n) })}`).catch(() => null);
        if (my !== seq) return;
        if (r2?.found) { apply(r2.cues, r2.maker, r2.blog); return; }
      }
      if (my !== seq) return;
      if (nosub) ui('missing', { note: t.noBurned });
      else ui('aierr');
    }
    // 当前集字幕做完了：后台接着把下一集也做了，点「下一集」时字幕已经在了
    let prefetched = '';
    function prefetchNext() {
      const next = opts[oi].eps[ep + 1];
      if (!next || prefetched === next.url) return;
      prefetched = next.url;
      api('/api/subs/ai', {
        method: 'POST', headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ url: next.url, lang, from: 0, title: original && original !== m.name ? `${m.name} / ${original}` : m.name, background: true }),
      }).catch(() => { prefetched = ''; });
    }
    // 英文字幕：服务端听一段原声和字幕比对，自动校正时间轴（片源和字幕版本不同常差好几秒）
    async function autoAlign(my, n, dur, url) {
      aligning = true;
      ui('on');
      const r = await api(`/api/subs/align?${new URLSearchParams({ db: dbId, ep: String(n), dur: String(dur), u: url })}`).catch(() => null);
      if (my !== seq) return;
      aligning = false;
      if (r?.ok) {
        cues = cues.map((c) => ({ ...c, start: Math.round(c.start * r.scale + r.offset), end: Math.round(c.end * r.scale + r.offset) }));
        draw();
        syncMask();
      }
      ui('on');
    }
    async function startAi(my = ++seq) {
      cues = [];
      draw();
      who = t.subAi;
      link = '';
      ui('ai', { progress: 0 });
      try {
        const st = await api('/api/subs/ai', {
          method: 'POST', headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ url: cur().url, lang, from: video.currentTime || 0, title: original && original !== m.name ? `${m.name} / ${original}` : m.name }),
        });
        if (my !== seq) return;
        if (st.state === 'done') { tryLoad(); return; }
        poll(st.id, my);
      } catch {
        if (my === seq) aiFailed(my);
      }
    }
    function poll(id, my) {
      ai = { id, since: 0, rev: 0, done: false };
      let wait = 700; // 第一句出来之前问得勤一点
      cues = [];
      draw();
      let busy = false; // 网慢时上一次还没回来就不再问，免得同一批句子加两遍
      const tick = async () => {
        if (my !== seq || !ai || busy) return;
        busy = true;
        const st = await api(`/api/subs/ai/${id}?since=${ai.since}&rev=${ai.rev}&t=${(video.currentTime || 0).toFixed(1)}`).catch(() => null);
        busy = false;
        if (!st || my !== seq || !ai) return;
        if (st.rev != null && st.rev !== ai.rev) { replace(st.cues || []); ai.rev = st.rev; ai.since = cues.length; }
        else if (st.cues?.length) { append(st.cues); ai.since += st.cues.length; }
        if (ai.since && wait < 2500) { wait = 2500; clearInterval(P.subPoll); P.subPoll = setInterval(tick, wait); }
        if (st.state === 'done') { ai.done = true; clearInterval(P.subPoll); ui('on'); prefetchNext(); return; }
        if (st.state === 'nosub') { clearInterval(P.subPoll); ai = null; aiFailed(my, true); return; }
        if (st.state === 'error') { clearInterval(P.subPoll); aiFailed(my); return; }
        if (st.state === 'stopped' || st.state === 'none') { clearInterval(P.subPoll); startAi(my); return; }
        ui('ai', { progress: st.progress });
      };
      clearInterval(P.subPoll);
      P.subPoll = setInterval(tick, wait);
      tick();
    }
    // AI 还在做的时候往后拖进度：让服务端从新位置接着做（做过的段不重复）
    video.addEventListener('seeked', () => {
      if (!ai || ai.done) return;
      clearTimeout(seekTimer);
      seekTimer = setTimeout(() => {
        api('/api/subs/ai', {
          method: 'POST', headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ url: cur().url, lang, from: video.currentTime || 0, title: m.name }),
        }).catch(() => {});
      }, 400);
    });
    bar.addEventListener('click', (ev) => {
      const act = ev.target.closest('[data-act]')?.dataset.act;
      if (!act) return;
      if (act === 'load') { auto = true; tryLoad(); }
      if (act === 'ai') startAi();
      if (act === 'off') { auto = false; seq++; ai = null; clearInterval(P.subPoll); cues = []; draw(); syncMask(); track.mode = 'disabled'; ui('idle'); }
      if (act === 'mask') { mask = !mask; store.set('ys.mask', mask); syncMask(); ui('on'); }
      if (act === 'mlow' || act === 'mhigh') { maskH = Math.min(40, Math.max(6, maskH + (act === 'mhigh' ? 2 : -2))); store.set('ys.maskh', maskH); placeMask(); }
      if (act === 'minus' || act === 'plus') { offset += act === 'plus' ? 500 : -500; store.set(offKey, offset); draw(); if (!ai || ai.done) ui('on'); }
      if (act === 'pos') { pos = pos === 'up' ? 'down' : 'up'; store.set('ys.subpos', pos); draw(); if (!ai || ai.done) ui('on'); }
    });
    return {
      retime,
      episode() {
        clearInterval(P.subPoll);
        seq++;
        ai = null;
        aligning = false;
        cues = [];
        if (track) draw();
        syncMask();
        if (!need) { ui('none'); return; }
        if (auto) {
          // 等拿到时长再查（OpenSubtitles 要按时长挑版本）
          if (Number.isFinite(video.duration) && video.duration > 0) tryLoad();
          else video.addEventListener('loadedmetadata', () => tryLoad(), { once: true });
        } else ui('idle');
      },
    };
  })();

  load(oi, ep, startAt);
}

// ---------- 韩国经典电影（YouTube 官方频道） ----------
async function classic(params) {
  const yt = params.get('yt') || '';
  const pref = LANG === 'ko' ? 'cc_lang_pref=ko&hl=ko' : 'cc_lang_pref=zh-Hans&hl=zh-CN';
  view.innerHTML = `<div class="watch">
    <div class="player"><iframe src="https://www.youtube-nocookie.com/embed/${encodeURIComponent(yt)}?autoplay=1&rel=0&modestbranding=1&cc_load_policy=1&${pref}" allow="autoplay; fullscreen; picture-in-picture; encrypted-media" allowfullscreen title="player"></iframe></div>
    <div class="w-head"><div><h1 class="w-title"></h1><div class="w-meta"></div></div></div>
    <div class="w-more"></div>
  </div>`;
  const f = await api(`/api/kofa/${encodeURIComponent(yt)}`).catch(() => null);
  if (f?.yt) {
    $('.w-title').textContent = f.title;
    $('.w-meta').innerHTML = [f.year, f.min ? t.min(f.min) : '', f.uhd ? '4K' : '', f.en].filter(Boolean).map((x) => `<span>${esc(x)}</span>`).join('');
    hist.put({ key: `kofa:${yt}`, kind: 'kofa', title: f.title, pic: f.cover, href: location.hash, t: 0, d: 0 });
  }
  const all = await api('/api/kofa').catch(() => ({ items: [] }));
  const more = all.items.filter((x) => x.yt !== yt).slice(0, 40);
  if (more.length) $('.w-more').innerHTML = rowHtml('kofa', t.classics, more.map(kofaCard));
}


// ---------- 历史记录页 ----------
const fmtT = (sec) => {
  const x = Math.max(0, Math.floor(sec || 0));
  const hh = Math.floor(x / 3600);
  const mm = Math.floor((x % 3600) / 60);
  const ss = String(x % 60).padStart(2, '0');
  return hh ? `${hh}:${String(mm).padStart(2, '0')}:${ss}` : `${mm}:${ss}`;
};
function ago(ts) {
  const s = (Date.now() - (ts || 0)) / 1000;
  if (s < 60) return t.agoNow;
  if (s < 3600) return t.agoMin(Math.floor(s / 60));
  if (s < 86400) return t.agoHour(Math.floor(s / 3600));
  return t.agoDay(Math.floor(s / 86400));
}
function histItem(h) {
  const title = (LANG === 'ko' && h.ko) || h.title;
  const done = histDone(h);
  const series = isSeries(h);
  let where = '';
  if (h.kind !== 'kofa' && h.d) where = series ? `${t.ep(h.epNo || (h.ep || 0) + 1)} · ${fmtT(h.t)} / ${fmtT(h.d)}` : `${fmtT(h.t)} / ${fmtT(h.d)}`;
  let next = '';
  if (series && h.epTotal) next = h.nextNo ? t.nextIs(h.nextNo) : done ? t.finishedAll : t.lastEp;
  else if (done) next = t.finished;
  const nextHref = series && h.nextNo ? withParam(h.href, 'ep', String((h.ep || 0) + 1)) : '';
  const main = done && nextHref ? `<a class="chip on" href="${esc(nextHref)}">${esc(t.nextEp)}</a>`
    : `<a class="chip on" href="${esc(h.href)}">${esc(t.resume)}</a>${nextHref ? `<a class="chip" href="${esc(nextHref)}">${esc(t.nextEp)}</a>` : ''}`;
  return `<div class="hist-item${h.kind === 'kofa' ? ' wide' : ''}">
    <a class="pic" href="${esc(h.href)}" tabindex="-1">${h.pic ? `<img ${TV ? 'data-src' : 'src'}="${esc(img(h.pic))}" alt="" loading="lazy" onerror="this.remove()">` : ''}</a>
    <div class="info">
      <a class="t" href="${esc(h.href)}">${esc(title)}</a>
      <div class="m">${esc([where, ago(h.at)].filter(Boolean).join(' · '))}</div>
      ${h.d ? `<div class="pbar"><i style="transform:scaleX(${Math.min(1, h.t / h.d).toFixed(3)})"></i></div>` : ''}
      ${next ? `<div class="next${h.nextNo ? ' has' : ''}">${esc(next)}</div>` : ''}
    </div>
    <div class="acts">${main}<button class="chip del" data-del="${esc(h.key)}" aria-label="${esc(t.remove)}" title="${esc(t.remove)}">×</button></div>
  </div>`;
}
async function historyPage() {
  if (TV) {
    await hist.sync();
    tvWall([{ key: 'history', title: t.history, cards: hist.all().filter((x) => x.kind !== 'kofa').map(historyCard) }], { empty: t.historyEmpty });
    return;
  }
  view.innerHTML = `<div class="hist"><div class="hist-head"><h1>${esc(t.history)}</h1></div></div>`;
  await hist.sync();
  const draw = () => {
    const items = hist.all().filter((x) => !(TV && x.kind === 'kofa'));
    view.innerHTML = `<div class="hist">
      <div class="hist-head"><h1>${esc(t.history)}</h1>${items.length ? `<button class="chip" data-act="clear">${esc(t.clearAll)}</button>` : ''}</div>
      ${items.length ? `<div class="hist-list">${items.map(histItem).join('')}</div>` : `<div class="empty">${esc(t.historyEmpty)}</div>`}
    </div>`;
  };
  draw();
  let armed = 0;
  view.onclick = async (e) => {
    const del = e.target.closest('[data-del]');
    if (del) { await hist.del(del.dataset.del); draw(); return; }
    const clr = e.target.closest('[data-act="clear"]');
    if (!clr) return;
    // 清空要连点两下，防误触（不用浏览器弹窗）
    if (Date.now() - armed > 3000) { armed = Date.now(); clr.textContent = t.clearConfirm; return; }
    await hist.clear();
    draw();
  };
}

// ---------- 路由 ----------
function syncLangLinks() {
  document.querySelectorAll('.lang a').forEach((a) => {
    a.classList.toggle('on', a.dataset.lang === LANG);
    a.setAttribute('href', `${a.dataset.lang === 'ko' ? '/ko' : '/'}${location.hash || '#/'}`);
  });
}

function route() {
  destroyPlayer();
  syncLangLinks();
  const h = location.hash.slice(1) || '/';
  const [path, qs] = h.split('?');
  const params = new URLSearchParams(qs || '');
  window.scrollTo(0, 0);
  view.onclick = null;
  $('#navHist')?.classList.toggle('on', path === '/history');
  document.documentElement.classList.toggle('tv-watch', TV && path === '/watch');
  document.documentElement.classList.toggle('is-watch', path === '/watch' || path === '/classic');
  wall = null;
  if (path === '/history') return historyPage();
  if (path === '/search') return search(params.get('q') || '');
  if (path === '/watch') return watch(params);
  if (path === '/classic') return classic(params);
  $('#q').value = '';
  return home();
}

window.addEventListener('hashchange', route);
window.addEventListener('pagehide', () => player?.save(true));
document.addEventListener('visibilitychange', () => { if (document.hidden) player?.save(true); });
$('#search').addEventListener('submit', (e) => {
  e.preventDefault();
  const q = $('#q').value.trim();
  if (q) location.hash = `#/search?q=${encodeURIComponent(q)}`;
});
$('#navHist').textContent = t.history;
// ---------- 电视模式：遥控器方向键找焦点、播放页全屏操作 ----------
const FOCUSABLE = 'a[href], button:not([disabled]), input, video[tabindex], [tabindex="0"]';
function focusables() {
  return Array.prototype.filter.call(document.querySelectorAll(FOCUSABLE), (el) => {
    if (el.tabIndex < 0 || el.closest('[hidden]')) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  });
}
function tvFocus(el) {
  if (!el) return;
  el.focus({ preventScroll: true });
  if (el.closest('.tvwall') || el.closest('.bar')) { window.scrollTo(0, 0); return; }
  const strip = el.closest('.strip, .eps, .chips');
  // 横向片条里左右移动只横着滚，换行时把这一排滚到屏幕中间
  // 播放详情页一屏装下，只让线路 / 选集这两排自己横着滚
  if (strip && document.documentElement.classList.contains('tv-watch')) {
    strip.scrollLeft = el.offsetLeft - strip.clientWidth / 2 + el.offsetWidth / 2;
    return;
  }
  try { el.scrollIntoView({ block: 'center', inline: strip ? 'center' : 'nearest' }); } catch (e) { el.scrollIntoView(false); }
  if (el === document.querySelector('.bar *:focus')) window.scrollTo(0, 0);
}
function tvMove(dir) {
  const cur = document.activeElement;
  const list = focusables();
  if (!cur || cur === document.body || list.indexOf(cur) < 0) {
    const inView = list.find((el) => { const r = el.getBoundingClientRect(); return r.top >= 60 && r.bottom <= innerHeight && r.left >= 0 && r.right <= innerWidth; });
    tvFocus(inView || list[0]);
    return true;
  }
  const a = cur.getBoundingClientRect();
  const ax = a.left + a.width / 2;
  const ay = a.top + a.height / 2;
  let best = null;
  let bestScore = Infinity;
  for (const el of list) {
    if (el === cur) continue;
    const b = el.getBoundingClientRect();
    const bx = b.left + b.width / 2;
    const by = b.top + b.height / 2;
    let main;
    let cross;
    if (dir === 'left' || dir === 'right') {
      main = dir === 'left' ? a.left - b.right : b.left - a.right;
      if ((dir === 'left' ? bx >= ax : bx <= ax)) continue;
      // 只在同一行里找（纵向有重叠）
      const ov = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
      if (ov < Math.min(a.height, b.height) * 0.3) continue;
      cross = Math.abs(by - ay);
    } else {
      main = dir === 'up' ? a.top - b.bottom : b.top - a.bottom;
      if ((dir === 'up' ? by >= ay - 2 : by <= ay + 2)) continue;
      // 横向超出屏幕的片条卡片按到屏幕的距离算，避免跳到看不见的地方
      const vx = Math.max(0, Math.min(innerWidth, bx));
      cross = Math.abs(vx - ax) + (bx < 0 || bx > innerWidth ? 2000 : 0);
    }
    const score = Math.max(0, main) + cross * (dir === 'left' || dir === 'right' ? 2 : 0.6);
    if (score < bestScore) { bestScore = score; best = el; }
  }
  // 跳进另一组（线路 / 选集）时，直接落到当前选中的那个
  if (best && best.parentElement !== cur.parentElement) {
    const on = best.parentElement && best.parentElement.querySelector('.on');
    if (on && (best.parentElement.classList.contains('chips') || best.parentElement.classList.contains('eps'))) best = on;
  }
  // 左右到头了（按钮被挤成两行）：在同一组按钮里按顺序跳到下一个 / 上一个
  if (!best && (dir === 'left' || dir === 'right')) {
    const group = cur.closest('.subbar, .chips, .eps, .hist-item, .tvtabs');
    if (group) {
      const g = list.filter((el) => group.contains(el));
      best = g[g.indexOf(cur) + (dir === 'right' ? 1 : -1)] || null;
    }
  }
  if (best) tvFocus(best);
  else if (dir === 'up') { window.scrollTo(0, 0); tvFocus(document.querySelector('.bar a, .bar input')); }
  return true;
}

// 播放器：选好片自动全屏播；全屏时 OK 暂停/继续、左右快退快进（按住越跳越快）、返回键退出全屏
// 音画同步（只在投影仪上）：画面要晚多少毫秒。做法是给视频那一路缓冲加时间偏移，
// 新追加进去的画面整体往后挪，声音不动；每个缓冲记着自己已经挪了多少，值变了只补差额
const AV_KEY = 'ys.tv.avShift';
let avShift = TV ? store.get(AV_KEY, 0) : 0;
if (TV && window.MediaSource && window.SourceBuffer) {
  let lastVideoBuf = null;
  // 排查用：从调试口看当前视频缓冲实际挪了多少
  window.ysAv = () => ({ shift: avShift, offset: lastVideoBuf && raw.get.call(lastVideoBuf), kernel: lastVideoBuf && lastVideoBuf.timestampOffset, video: lastVideoBuf && lastVideoBuf.buffered.length ? [lastVideoBuf.buffered.start(0), lastVideoBuf.buffered.end(lastVideoBuf.buffered.length - 1)] : null });
  const isVideo = new WeakSet();
  const applied = new WeakMap();
  const add = MediaSource.prototype.addSourceBuffer;
  MediaSource.prototype.addSourceBuffer = function (mime) {
    const sb = add.call(this, mime);
    if (/^video/.test(mime)) { isVideo.add(sb); lastVideoBuf = sb; }
    return sb;
  };
  // 播放内核自己也会写 timestampOffset（片源时间戳不从 0 开始时），所以把这个属性包一层：
  // 它写多少，视频那一路实际再多加 avShift；它读到的还是自己写的值
  const raw = Object.getOwnPropertyDescriptor(SourceBuffer.prototype, 'timestampOffset');
  Object.defineProperty(SourceBuffer.prototype, 'timestampOffset', {
    configurable: true,
    enumerable: true,
    get() { return raw.get.call(this) - (applied.get(this) || 0) / 1000; },
    set(v) {
      const sh = isVideo.has(this) ? avShift : 0;
      raw.set.call(this, v + sh / 1000);
      applied.set(this, sh);
    },
  });
  const append = SourceBuffer.prototype.appendBuffer;
  SourceBuffer.prototype.appendBuffer = function (data) {
    const was = applied.get(this) || 0;
    if (isVideo.has(this) && was !== avShift) {
      try { raw.set.call(this, raw.get.call(this) + (avShift - was) / 1000); applied.set(this, avShift); } catch (e) {}
    }
    return append.call(this, data);
  };
}
function tvPlayer(P, title) {
  const video = P.video;
  const playerEl = video.closest('.player');
  const osd = document.createElement('div');
  osd.className = 'tvosd';
  osd.innerHTML = '<div class="tvosd-t"></div><div class="tvosd-row"><span class="tvosd-st"></span><span class="tvosd-bar"><i></i></span><span class="tvosd-time"></span></div>';
  playerEl.append(osd);
  const clock = (x) => {
    x = Math.max(0, Math.floor(x || 0));
    const hh = Math.floor(x / 3600);
    const mm = Math.floor((x % 3600) / 60);
    const ss = String(x % 60).padStart(2, '0');
    return hh ? `${hh}:${String(mm).padStart(2, '0')}:${ss}` : `${mm}:${ss}`;
  };
  let hideTimer = 0;
  let pending = null; // 快进快退时先只动进度条，松手后再真正跳
  let seekTimer = 0;
  // 音画同步：蓝牙音箱自己要缓冲一会儿才出声，内核不知道，听起来画面先到、声音后到。
  // 全屏时按上 / 下键让画面晚出来几十毫秒去等声音（avShift，整机记一个值），改完重新取一遍缓冲才生效。
  const AV_STEP = 40;
  const AV_MAX = 600;
  let note = '';
  let noteTimer = 0;
  let avTimer = 0;
  P.av = (dir) => {
    avShift = Math.max(0, Math.min(AV_MAX, avShift + dir * AV_STEP));
    store.set(AV_KEY, avShift);
    note = LANG === 'ko' ? `화면 지연 +${avShift}ms` : `画面延后 +${avShift} 毫秒`;
    clearTimeout(noteTimer);
    noteTimer = setTimeout(() => { note = ''; paint(); }, 4000);
    show(4000);
    clearTimeout(avTimer);
    // 连按时等手停了再重取，免得每按一下都清一次缓冲
    avTimer = setTimeout(() => { if (P.hls) P.hls.currentLevel = P.hls.currentLevel; }, 900);
  };
  function paint() {
    const d = video.duration || 0;
    const at = pending !== null ? pending : video.currentTime;
    $('.tvosd-t', osd).textContent = note || document.querySelector('.w-title')?.textContent || title;
    $('.tvosd-st', osd).textContent = pending !== null ? (pending > video.currentTime ? '»' : '«') : video.paused ? '❚❚' : '▶';
    $('.tvosd-time', osd).textContent = `${clock(at)} / ${clock(d)}`;
    $('.tvosd-bar i', osd).style.transform = `scaleX(${d ? Math.min(1, at / d).toFixed(4) : 0})`;
  }
  function show(ms = 3500) {
    paint();
    osd.classList.add('show');
    clearTimeout(hideTimer);
    hideTimer = setTimeout(() => { if (!video.paused) osd.classList.remove('show'); }, ms);
  }
  ['timeupdate', 'durationchange'].forEach((ev) => video.addEventListener(ev, () => { if (osd.classList.contains('show')) paint(); }));
  video.addEventListener('pause', () => show());
  video.addEventListener('play', () => show(2000));
  // 跟影视一样：先在小窗里播，焦点在小窗上按 OK 才全屏
  P.isFs = () => playerEl.classList.contains('tvfs');
  P.enterFs = () => {
    playerEl.classList.add('tvfs');
    document.documentElement.classList.add('tvfs-on');
    video.focus({ preventScroll: true });
    show();
  };
  P.exitFs = () => {
    playerEl.classList.remove('tvfs');
    document.documentElement.classList.remove('tvfs-on');
    window.scrollTo(0, 0);
    video.focus({ preventScroll: true });
  };
  P.toggle = () => { if (video.paused) video.play().catch(() => {}); else video.pause(); show(); };
  P.seek = (dir, repeat) => {
    const d = video.duration || 0;
    if (!d) return;
    // 按住不放：10 秒起步，越按越快，最多一下 2 分钟
    const step = repeat ? Math.min(120, 10 + (P.rep = (P.rep || 0) + 1) * 5) : ((P.rep = 0), 10);
    const base = pending !== null ? pending : video.currentTime;
    pending = Math.max(0, Math.min(d - 3, base + dir * step));
    show();
    clearTimeout(seekTimer);
    seekTimer = setTimeout(() => { video.currentTime = pending; pending = null; P.rep = 0; show(); }, 600);
  };
  P.osd = show;
}

// ---------- 电视：分类标签 + 分页海报墙（一屏两行，不上下滚，按到边上翻页） ----------
// tabs: [{ key, title, cards: [html...], pending? }]
let wall = null;
function tvWall(tabs, opts = {}) {
  view.innerHTML = `<div class="tvwall"><nav class="tvtabs">${tabs.map((tb, i) => `<button class="tvtab" data-i="${i}">${esc(tb.title)}</button>`).join('')}</nav>
    <div class="tvgrid"></div><div class="tvdots"></div></div>`;
  const grid = $('.tvgrid');
  const W = (wall = { tabs, tab: 0, page: 0, cols: 6, rows: 2, grid, opts });
  // 按屏幕算海报尺寸：两行正好占满剩下的高度，列数按宽度能放几张算
  const top = grid.getBoundingClientRect().top;
  // 主题可以用 --tv-foot 在最下面留一条露出背景
  const foot = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--tv-foot')) || 0;
  const h = Math.max(200, innerHeight * (1 - foot / 100) - top - 26);
  const titleH = 26;
  const gap = Math.round(innerHeight * 0.03);
  const picH = Math.floor((h - gap - titleH * 2) / 2);
  const cw = Math.floor(picH / 1.34); // 比标准海报略宽，上下各裁一点点，一行 7 张才不会空
  const avail = innerWidth - 2 * 36;
  W.cols = Math.max(3, Math.min(7, Math.floor((avail + gap) / (cw + gap)))); // 一页最多 14 张，投影仪画得过来，也看得清
  grid.style.gridTemplateColumns = `repeat(${W.cols}, ${cw}px)`;
  grid.style.gridRowGap = `${gap}px`;
  grid.style.setProperty('--pic-h', `${picH}px`);
  W.size = W.cols * W.rows;
  W.show = (tabIdx, page, focusIdx) => {
    W.tab = tabIdx;
    const cards = W.tabs[tabIdx].cards || [];
    const pages = Math.max(1, Math.ceil(cards.length / W.size));
    W.page = Math.max(0, Math.min(page, pages - 1));
    W.n = Math.min(W.size, cards.length - W.page * W.size);
    document.querySelectorAll('.tvtab').forEach((b, i) => b.classList.toggle('on', i === tabIdx));
    grid.innerHTML = cards.length ? cards.slice(W.page * W.size, (W.page + 1) * W.size).join('')
      : W.tabs[tabIdx].pending ? skCards(W.size) : `<div class="empty">${esc(W.opts.empty || '')}</div>`;
    $('.tvdots').innerHTML = pages > 1 ? Array.from({ length: pages }, (_, i) => `<i${i === W.page ? ' class="on"' : ''}></i>`).join('') : '';
    observeKo(grid);
    // 这一页画完了，再把下一页的海报先取到缓存里，翻页不用等
    clearTimeout(W.ahead);
    W.ahead = setTimeout(() => {
      for (const c of cards.slice((W.page + 1) * W.size, (W.page + 2) * W.size)) {
        const m = /data-src="([^"]+)"/.exec(c);
        if (m) new Image().src = m[1].replace(/&amp;/g, '&');
      }
    }, 1500);
    if (focusIdx !== undefined && W.n) grid.children[Math.max(0, Math.min(focusIdx, W.n - 1))].focus({ preventScroll: true });
  };
  W.show(0, 0);
  return W;
}

// 首页：观看记录 + 各个榜单做成标签
function tvHome(data) {
  const tabs = [];
  const h = hist.all().filter((x) => x.kind !== 'kofa');
  if (h.length) tabs.push({ key: 'history', title: t.history, cards: h.map(historyCard) });
  for (const r of data.rows) {
    if (r.kind === 'kofa') continue;
    const title = t.rows[r.key] || r.key;
    if (r.kind === 'anime') tabs.push({ key: r.key, title, pending: r.pending, cards: r.pending ? [] : r.items.map(anissiaCard) });
    else tabs.push({ key: r.key, title, cards: r.items.map((it) => doubanCard(it, r.anime)) });
  }
  const W = tvWall(tabs);
  const ai = tabs.findIndex((tb) => tb.pending);
  if (ai >= 0) {
    api('/api/anissia').then(({ items }) => {
      if (wall !== W) return;
      tabs[ai].pending = false;
      tabs[ai].cards = items.map(anissiaCard);
      if (W.tab === ai) W.show(ai, 0);
    }).catch(() => {});
  }
}

// 海报墙里的方向键：按位置算下一个，到边上翻页；最上一行再往上回到标签
function wallKey(dir, el) {
  const W = wall;
  if (!W || !document.contains(W.grid)) return false;
  if (el.classList.contains('tvtab')) {
    const i = Number(el.dataset.i);
    const tabs = document.querySelectorAll('.tvtab');
    if (dir === 'left' || dir === 'right') {
      const j = i + (dir === 'left' ? -1 : 1);
      if (j >= 0 && j < tabs.length) { tabs.forEach((b, n) => b.classList.toggle('on', n === j)); tabs[j].focus({ preventScroll: true }); clearTimeout(W.tabTimer); W.tabTimer = setTimeout(() => W.show(j, 0), 180); }
      return true;
    }
    if (dir === 'down') { if (W.tab !== i) W.show(i, 0); if (W.n) W.grid.children[0].focus({ preventScroll: true }); return true; }
    if (dir === 'up') { tvFocus($('#q')); return true; }
    return true;
  }
  if (el.parentElement !== W.grid) return false;
  const idx = Array.prototype.indexOf.call(W.grid.children, el);
  const { cols, rows, n } = W;
  const row = Math.floor(idx / cols);
  const col = idx % cols;
  const cards = W.tabs[W.tab].cards;
  const hasNext = (W.page + 1) * W.size < cards.length;
  if (dir === 'left') {
    if (col > 0) W.grid.children[idx - 1].focus({ preventScroll: true });
    else if (W.page > 0) W.show(W.tab, W.page - 1, row * cols + cols - 1);
  } else if (dir === 'right') {
    if (col < cols - 1 && idx + 1 < n) W.grid.children[idx + 1].focus({ preventScroll: true });
    else if (hasNext) W.show(W.tab, W.page + 1, row * cols);
  } else if (dir === 'down') {
    if (row < rows - 1 && idx + cols < n) W.grid.children[idx + cols].focus({ preventScroll: true });
    else if (row < rows - 1 && n > (row + 1) * cols) W.grid.children[n - 1].focus({ preventScroll: true });
    else if (hasNext) W.show(W.tab, W.page + 1, col);
  } else if (dir === 'up') {
    if (row > 0) W.grid.children[idx - cols].focus({ preventScroll: true });
    else if (W.page > 0) W.show(W.tab, W.page - 1, (rows - 1) * cols + col);
    else document.querySelectorAll('.tvtab')[W.tab].focus({ preventScroll: true });
  }
  return true;
}

// 搜索：喊片名。搜索框上按 OK → Mac 麦克风收音（说完停顿自动结束）→ 识别出的字填进搜索框 → 再按 OK 搜索
// 收音时按 OK 提前结束并直接搜；返回键或移走焦点取消。语音不好使时在搜索框连按两次 OK 用投影仪自带输入法
const vo = { state: 'idle', go: false, failAt: 0 };
const vpost = (act) => fetch(`/api/voice/${act}`, { method: 'POST' }).catch(() => {});
function voiceUi() {
  const q = $('#q');
  const bar = $('#search');
  bar.classList.toggle('listening', vo.state === 'listening');
  bar.classList.toggle('thinking', vo.state === 'thinking');
  if (vo.state === 'listening') { q.value = ''; q.placeholder = '🎙 …'; }
  else if (vo.state === 'thinking') q.placeholder = '…';
  else q.placeholder = t.search;
}
function voiceStart() {
  vo.state = 'listening';
  vo.go = false;
  voiceUi();
  vpost('start');
}
function voiceCancel() {
  if (vo.state === 'idle') return false;
  vo.state = 'idle';
  voiceUi();
  vpost('cancel');
  return true;
}
function voiceMsg(m) {
  const q = $('#q');
  if (m.voice === 'listening' && vo.state === 'idle') { vo.state = 'listening'; voiceUi(); }
  else if (m.voice === 'thinking') { vo.state = 'thinking'; voiceUi(); }
  else if (m.voice === 'done') {
    const go = vo.go;
    vo.state = 'idle';
    voiceUi();
    if (!m.text) { toast('没听清 · 잘 못 들었어요'); return; }
    q.value = m.text;
    if (document.activeElement !== q) tvFocus(q);
    if (go) $('#search').dispatchEvent(new Event('submit', { cancelable: true }));
  } else if (m.voice === 'error') {
    vo.state = 'idle';
    vo.failAt = Date.now();
    voiceUi();
    toast(m.reason === 'mic' ? 'Mac 麦克风打不开 · 마이크 오류' : '识别失败 · 인식 실패');
  } else if (m.voice === 'off') { vo.state = 'idle'; voiceUi(); }
}

function tvKey(e) {
  // 老内核遥控器 OK 键有时 key 是 Unidentified，按 keyCode 补上
  const k = !e.key || e.key === 'Unidentified' ? ({ 13: 'Enter', 23: 'Enter', 37: 'ArrowLeft', 38: 'ArrowUp', 39: 'ArrowRight', 40: 'ArrowDown' }[e.keyCode] || e.key) : e.key;
  const dir = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' }[k];
  const el = document.activeElement;
  if (el && el.id === 'q' && k === 'Enter') {
    // 路过搜索框时是只读的，不弹键盘；按 OK 才放开并弹出来（重新聚焦一次，系统才会叫输入法）
    if (el.readOnly) {
      e.preventDefault();
      el.readOnly = false;
      el.blur();
      el.focus({ preventScroll: true });
      return;
    }
    if (vo.state === 'listening') { e.preventDefault(); vo.go = true; vpost('stop'); return; }
    if (vo.state === 'thinking') { e.preventDefault(); vo.go = true; return; }
    if (el.value.trim()) return; // 有字：照常提交搜索
    // 空框又按了一次 OK（键盘被收起来了）：再弹出来
    e.preventDefault();
    el.blur();
    el.readOnly = false;
    el.focus({ preventScroll: true });
    return;
  }
  if (el && el.id === 'q' && dir && vo.state !== 'idle') voiceCancel();
  const P = player;
  // 播放器全屏：所有键都归播放器
  if (P && P.isFs && P.isFs()) {
    if (k === 'Enter' || k === ' ' || k === 'MediaPlayPause') P.toggle();
    else if (dir === 'left' || dir === 'right') P.seek(dir === 'left' ? -1 : 1, e.repeat);
    else if (dir === 'up' || dir === 'down') P.av(dir === 'up' ? 1 : -1);
    else if (dir || k === 'ContextMenu') P.osd();
    else return;
    e.preventDefault();
    return;
  }
  if (P && el === P.video) {
    if (k === 'Enter' || k === ' ') { e.preventDefault(); P.enterFs(); if (P.video.paused) P.video.play().catch(() => {}); return; }
    // 小窗预览时左右键是在按钮之间移动（比如移到右边的字幕按钮），只有全屏播放时才是快进快退
  }
  if (k === 'MediaPlayPause' && P) { e.preventDefault(); P.toggle(); return; }
  if (!dir) return;
  if (el && el.tagName === 'INPUT') {
    // 输入框里左右先移光标，到头了再跳出去
    const n = el.value.length;
    if (dir === 'left' && el.selectionStart > 0) return;
    if (dir === 'right' && el.selectionEnd < n) return;
  }
  e.preventDefault();
  if (el && wallKey(dir, el)) return;
  tvMove(dir);
}

// 遥控器返回键（App 壳先问这里）：全屏就退出全屏，返回 true 表示已处理
window.tvBack = () => {
  if (voiceCancel()) return true;
  if (player && player.isFs && player.isFs()) { player.exitFs(); return true; }
  return false;
};
// 手机返回手势：全屏里先收起讲解栏，再退全屏；普通模式收起讲解栏
window.phoneBack = () => {
  if (player?.en?.isOpen() && player?.ui?.isFs?.()) { player.en.close(); return true; }
  if (player?.ui?.exitFs?.()) return true;
  if (player?.en?.isOpen()) { player.en.close(); return true; }
  return false;
};

if (TV) {
  document.addEventListener('keydown', tvKey, true);
  $('#q').readOnly = true;
  // 走开就恢复只读。等一拍再看，免得按 OK 时自己那次重新聚焦也算走开
  $('#q').addEventListener('blur', () => setTimeout(() => { if (document.activeElement !== $('#q')) $('#q').readOnly = true; }, 0));
  // 换页后把焦点放到第一个能点的东西上（播放页给视频，其它页给第一张卡片）；
  // 页面还在加载时先临时放一个，等真正内容出来再挪过去
  let want = true;
  const settle = () => setTimeout(() => {
    const a = document.activeElement;
    const ok = a && a !== document.body && document.contains(a) && a.getBoundingClientRect().height;
    if (ok && !want) return;
    const list = focusables();
    const first = player ? player.video : list.find((x) => x.classList.contains('card')) || list.find((x) => !x.closest('.bar') && !x.classList.contains('row-link') && !x.classList.contains('tvtab')) || list.find((x) => x.classList.contains('tvtab'));
    if (first) { want = false; tvFocus(first); } else if (!ok) tvFocus(list[0]);
  }, 60);
  window.addEventListener('hashchange', () => { want = true; document.activeElement?.blur?.(); });
  // 旧内核不认 loading="lazy"：自己用 IntersectionObserver 只加载屏幕附近的海报，省得一次解码一两百张
  const imgIo = new IntersectionObserver((ents) => {
    for (const en of ents) {
      if (!en.isIntersecting) continue;
      imgIo.unobserve(en.target);
      en.target.src = en.target.getAttribute('data-src');
      en.target.removeAttribute('data-src');
    }
  }, { rootMargin: '300px 600px' });
  const lazyImgs = () => view.querySelectorAll('img[data-src]').forEach((im) => imgIo.observe(im));
  new MutationObserver(() => { settle(); lazyImgs(); }).observe(view, { childList: true, subtree: true });
  fetch('/api/tvhello').catch(() => {});
  // 手机发来的片名：直接跳到搜索结果
  if (window.EventSource) {
    const es = new EventSource('/api/remote/events?role=tv');
    let ver = null;
    let reloadLater = false;
    // Mac 上前端代码改了：没在全屏看片就直接刷新，在看就等退出全屏
    const maybeReload = () => {
      if (!reloadLater) return;
      if (player && player.isFs && player.isFs()) { setTimeout(maybeReload, 3000); return; }
      location.reload();
    };
    es.onmessage = (ev) => {
      let m = null;
      try { m = JSON.parse(ev.data); } catch (err) { return; }
      if (!m) return;
      if (m.v) { if (ver === null) ver = m.v; else if (m.v !== ver) { reloadLater = true; maybeReload(); } return; }
      if (m.voice) { voiceMsg(m); return; }
      if (m.q) {
        if (player && player.isFs && player.isFs()) player.exitFs();
        location.hash = `#/search?q=${encodeURIComponent(m.q)}`;
      }
    };
  }
}

Promise.all([
  api('/api/config').then((c) => Object.assign(CFG, c)).catch(() => {}),
  hist.sync(),
]).finally(route);
