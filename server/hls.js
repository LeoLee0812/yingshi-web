// m3u8 处理：去广告切片、把分片/密钥地址改成走本地 /seg，分片去掉伪装的图片头
import { getText, smartFetch } from './net.js';
import { feimaoConfig } from './feimao.js';

const segProxy = (abs) => `/seg?u=${encodeURIComponent(abs)}`;
const plProxy = (abs) => `/m3u8?u=${encodeURIComponent(abs)}`;
const abs = (u, base) => new URL(u.trim(), base).href;

export async function playlist(url, { ad = true } = {}) {
  const { text, url: finalUrl } = await getText(url, { prefer: 'direct', timeout: 12000 });
  if (!text.includes('#EXTM3U')) throw new Error('不是 m3u8');
  if (text.includes('#EXT-X-STREAM-INF')) return { text: rewriteMaster(text, finalUrl), removed: 0 };
  const r = ad ? await filterAds(text, finalUrl) : { text, removed: 0 };
  return { text: rewriteMedia(r.text, finalUrl), removed: r.removed, total: r.total };
}

// 总时长（秒）：主列表就跟进第一个子列表，把 EXTINF 加起来
export async function duration(url, depth = 0) {
  const { text, url: finalUrl } = await getText(url, { prefer: 'direct', timeout: 12000 });
  if (text.includes('#EXT-X-STREAM-INF') && depth < 2) {
    const sub = text.split(/\r?\n/).find((l) => l.trim() && !l.startsWith('#'));
    return sub ? duration(abs(sub, finalUrl), depth + 1) : 0;
  }
  return [...text.matchAll(/#EXTINF:([\d.]+)/g)].reduce((a, m) => a + Number(m[1]), 0);
}

function rewriteMaster(text, base) {
  return text.split(/\r?\n/).map((l) => {
    if (!l.trim()) return l;
    if (l.startsWith('#')) return l.replace(/URI="([^"]+)"/g, (_, u) => `URI="${plProxy(abs(u, base))}"`);
    return plProxy(abs(l, base));
  }).join('\n');
}

function rewriteMedia(text, base) {
  return text.split(/\r?\n/).map((l) => {
    if (!l.trim()) return l;
    if (l.startsWith('#')) {
      return /^#EXT-X-(KEY|MAP|SESSION-KEY)/.test(l)
        ? l.replace(/URI="([^"]+)"/, (_, u) => `URI="${segProxy(abs(u, base))}"`)
        : l;
    }
    return segProxy(abs(l, base));
  }).join('\n');
}

const sum = (b) => b.reduce((a, s) => a + s.dur, 0);
const dirOf = (s) => { const u = new URL(s.abs); return u.host + u.pathname.replace(/\/[^/]*$/, ''); };
const AD_URL = /adjump|\/ad\/|guanggao|\/ads\//i;

// 广告一般是夹在两个 #EXT-X-DISCONTINUITY 之间的十几秒小块，切片目录和正片不同
export async function filterAds(text, base) {
  const cfg = await feimaoConfig().catch(() => null);
  const host = new URL(base).host;
  let t = text;
  const plain = [];
  for (const r of cfg?.rules || []) {
    if (!r.hosts?.some((h) => host.includes(h))) continue;
    for (const re of r.regex || []) {
      if (re.includes('#EXT')) { try { t = t.replace(new RegExp(re, 'g'), ''); } catch {} } else plain.push(re);
    }
  }
  const adHosts = cfg?.ads || [];

  // 解析成「块」：块之间是 DISCONTINUITY；KEY/MAP 当作状态跟着分片走
  const head = [];
  const tail = [];
  const blocks = [[]];
  let pending = [];
  let key = null;
  let map = null;
  let seen = false;
  for (const raw of t.split(/\r?\n/)) {
    const l = raw.trim();
    if (!l) continue;
    if (l === '#EXT-X-DISCONTINUITY') { if (seen && blocks.at(-1).length) blocks.push([]); continue; }
    if (l.startsWith('#EXT-X-KEY')) { key = /METHOD=NONE/.test(l) ? null : l; continue; }
    if (l.startsWith('#EXT-X-MAP')) { map = l; continue; }
    if (l === '#EXT-X-ENDLIST') { tail.push(l); continue; }
    if (l.startsWith('#')) {
      const segTag = /^#(EXTINF|EXT-X-BYTERANGE|EXT-X-PROGRAM-DATE-TIME|EXT-X-GAP|EXT-X-BITRATE)/.test(l);
      if (!seen && !segTag) head.push(l); else pending.push(l);
      continue;
    }
    seen = true;
    const inf = pending.find((x) => x.startsWith('#EXTINF:'));
    blocks.at(-1).push({ tags: pending, uri: l, abs: abs(l, base), dur: inf ? parseFloat(inf.slice(8)) || 0 : 0, key, map });
    pending = [];
  }

  // 第一步：单个分片级别——广告域名、adjump 之类的直接剔掉
  let removed = 0;
  const bs = blocks.map((b) => b.filter((s) => {
    const bad = AD_URL.test(s.abs) || adHosts.some((h) => s.abs.includes(h));
    if (bad) removed += s.dur;
    return !bad;
  })).filter((b) => b.length);
  const total = bs.reduce((a, b) => a + sum(b), 0) + removed;

  // 第二步：块级别——目录不同的小块、肥猫规则命中的小块、夹在两大块中间的孤立小块
  const weight = new Map();
  for (const b of bs) for (const s of b) weight.set(dirOf(s), (weight.get(dirOf(s)) || 0) + s.dur);
  const mainDir = [...weight.entries()].sort((a, b) => b[1] - a[1])[0]?.[0];
  const flags = bs.map((b, i) => {
    const d = sum(b);
    if (d >= 120 || bs.length < 2) return false;
    const txt = b.map((s) => `${s.tags.join('\n')}\n${s.uri}`).join('\n');
    if (plain.some((p) => txt.includes(p))) return true;
    if (!b.some((s) => dirOf(s) === mainDir)) return true;
    if (i > 0 && i < bs.length - 1 && d <= 30 && b.length <= 12 && sum(bs[i - 1]) >= 120 && sum(bs[i + 1]) >= 120) return true;
    return false;
  });
  let blockRemoved = bs.reduce((a, b, i) => a + (flags[i] ? sum(b) : 0), 0);
  // 保险：判定掉的超过总时长 15% 就不信启发式，原样保留
  if (blockRemoved > total * 0.15) { flags.fill(false); blockRemoved = 0; }
  removed += blockRemoved;
  // 肥猫规则在最前面直接从文本里删掉的广告（比如暴风插在正片中间的 adjump 广告）也要算上，
  // 之前只数后面两步删的，规则删过的列表被当成「没广告」原样丢回去了
  const infSum = (x) => (x.match(/#EXTINF:([\d.]+)/g) || []).reduce((a, m) => a + parseFloat(m.slice(8)), 0);
  const ruleRemoved = Math.max(0, infSum(text) - infSum(t));
  if (!removed && !ruleRemoved) return { text, removed: 0, total };
  removed += ruleRemoved;

  const out = [...head];
  let emittedKey = null;
  let emittedMap = null;
  let first = true;
  bs.forEach((b, i) => {
    if (flags[i]) return;
    if (!first) out.push('#EXT-X-DISCONTINUITY');
    first = false;
    for (const s of b) {
      if (s.map && s.map !== emittedMap) { out.push(s.map); emittedMap = s.map; }
      if (s.key !== emittedKey) { out.push(s.key || '#EXT-X-KEY:METHOD=NONE'); emittedKey = s.key; }
      out.push(...s.tags, s.uri);
    }
  });
  out.push(...tail);
  return { text: out.join('\n'), removed: Math.round(removed), total: Math.round(total) };
}

// 有的 CDN 把 TS 分片伪装成图片（前面塞一段 PNG/JPG 头），找到 TS 同步字节再往后切
const IMG_SIG = [[0x89, 0x50, 0x4e, 0x47], [0xff, 0xd8, 0xff], [0x47, 0x49, 0x46, 0x38], [0x42, 0x4d]];
export function fixTs(buf) {
  if (buf[0] === 0x47) return buf;
  if (!IMG_SIG.some((sig) => sig.every((b, i) => buf[i] === b))) return buf;
  const lim = Math.min(buf.length - 377, 1 << 20);
  for (let i = 0; i < lim; i++) {
    if (buf[i] === 0x47 && buf[i + 188] === 0x47 && buf[i + 376] === 0x47) return buf.subarray(i);
  }
  return buf;
}

export async function segment(url, req, res) {
  const headers = {};
  if (req.headers.range) headers.range = req.headers.range;
  const up = await smartFetch(url, { prefer: 'direct', headers });
  if (req.headers.range || up.status === 206) {
    const h = { 'content-type': up.headers.get('content-type') || 'application/octet-stream', 'cache-control': 'private, max-age=3600' };
    for (const k of ['content-length', 'content-range', 'accept-ranges']) if (up.headers.get(k)) h[k] = up.headers.get(k);
    res.writeHead(up.status, h);
    for await (const chunk of up.body) res.write(chunk);
    res.end();
    return;
  }
  const out = fixTs(Buffer.from(await up.arrayBuffer()));
  const isTs = out[0] === 0x47;
  res.writeHead(200, {
    'content-type': isTs ? 'video/mp2t' : up.headers.get('content-type') || 'application/octet-stream',
    'content-length': out.length,
    'cache-control': 'private, max-age=3600',
  });
  res.end(out);
}
