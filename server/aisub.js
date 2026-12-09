// AI 韩语字幕（字幕组、字幕库都没有时兜底），边做边出：
// 从当前播放位置开始，ffmpeg 把音轨按 60 秒一段切出来 → whisper.cpp 逐段识别 → OpenLux 翻成韩语 → 追加给前端
// 每段结果单独落盘，换线路/跳进度/重启服务都不用重做；同一时间只跑一个任务，开新的就停旧的
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { smartFetch, getText } from './net.js';
import { CACHE_DIR, sha1 } from './cache.js';
import { duration, filterAds, fixTs } from './hls.js';

const CHUNK = 60;
export const MODEL = process.env.WHISPER_MODEL || path.join(os.homedir(), '.cache/whisper-cpp/ggml-large-v3-turbo-q5_0.bin');
export const WHISPER = process.env.WHISPER_BIN || '/opt/homebrew/bin/whisper-cli';
export const FFMPEG = process.env.FFMPEG_BIN || '/opt/homebrew/bin/ffmpeg';
const LLM_MODEL = process.env.OPENLUX_MODEL || 'gpt-5.4-nano';
const LANG_NAME = { ja: '日语', zh: '中文', en: '英语', ko: '韩语', auto: '原文' };
// whisper 在静音/音乐段常见的幻觉句
const HALLU = /ご視聴ありがとうございました|チャンネル登録|字幕by|请不吝点赞|订阅|打赏|明镜与点点|Thank you for watching|Subtitles by|Amara\.org/i;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const dirOf = (id) => { const d = path.join(CACHE_DIR, 'aisub', id); fs.mkdirSync(d, { recursive: true }); return d; };
const allFile = (id) => path.join(CACHE_DIR, 'aisub', id, 'all.json');
const chunkFile = (id, s) => path.join(dirOf(id), `c${String(s).padStart(6, '0')}.json`);

const jobs = new Map();
let active = null;

export const aiId = (url) => sha1(`${url}|ko`);

export function aiStatus(id, since = 0) {
  if (fs.existsSync(allFile(id))) {
    const cues = JSON.parse(fs.readFileSync(allFile(id), 'utf8'));
    return { id, state: 'done', progress: 1, total: cues.length, cues: cues.slice(since) };
  }
  const job = jobs.get(id);
  if (!job) return { id, state: 'none' };
  job.seen = Date.now();
  return {
    id, state: job.state, stage: job.stage, pos: job.pos, error: job.error,
    progress: job.total ? Math.min(1, job.covered.size * CHUNK / job.total) : 0,
    total: job.cues.length, cues: job.cues.slice(since),
  };
}

export function startAiSub({ url, lang = 'auto', from = 0, title = '', port }) {
  const id = aiId(url);
  if (fs.existsSync(allFile(id))) return { id, state: 'done' };
  const at = Math.max(0, Math.floor((Number(from) || 0) / CHUNK) * CHUNK);
  const old = jobs.get(id);
  // 同一集已经在跑：要的位置就在它正在做的范围里就不动，否则从新位置重来（做过的段有缓存）
  if (old?.state === 'running' && at >= old.pos - CHUNK && at <= old.pos + 2 * CHUNK) return { id, state: 'running' };
  if (old?.state === 'running') stop(old);
  if (active && active !== old && active.state === 'running') stop(active);
  const job = {
    id, url, lang, title, from: at, pos: at, state: 'running', stage: 'download', cues: old?.cues || [], covered: old?.covered || new Set(),
    procs: new Set(), seen: Date.now(), cancelled: false, context: [],
  };
  jobs.set(id, job);
  active = job;
  run(job, port).catch((e) => {
    if (job.cancelled) return;
    job.state = 'error';
    job.error = String(e?.message || e).slice(0, 300);
  });
  return { id, state: 'running' };
}

function stop(job) {
  job.cancelled = true;
  job.state = 'stopped';
  for (const p of job.procs) { try { p.kill('SIGKILL'); } catch {} }
}

function sh(job, bin, args) {
  return new Promise((resolve, reject) => {
    const p = spawn(bin, args, { stdio: ['ignore', 'ignore', 'pipe'] });
    job.procs.add(p);
    let err = '';
    p.stderr.on('data', (d) => { err = (err + d).slice(-1500); });
    p.on('error', reject);
    p.on('close', (code) => {
      job.procs.delete(p);
      if (code === 0 || job.cancelled) resolve();
      else reject(new Error(`${path.basename(bin)} 退出码 ${code}：${err.slice(-300)}`));
    });
  });
}

async function run(job, port) {
  if (!fs.existsSync(MODEL)) throw new Error(`缺少 whisper 模型：${MODEL}`);
  const pl = await mediaPlaylist(job.url).catch(() => null);
  job.total = pl?.total || (await duration(job.url).catch(() => 0));
  const fast = pl && !pl.enc && pl.segs.length;
  // 先把之前做过的段读回来
  for (const f of fs.readdirSync(dirOf(job.id))) {
    const m = f.match(/^c(\d+)\.json$/);
    if (!m || job.covered.has(Number(m[1]))) continue;
    job.covered.add(Number(m[1]));
    job.cues.push(...JSON.parse(fs.readFileSync(path.join(dirOf(job.id), f), 'utf8')));
  }
  const end = job.total || Infinity;
  const go = (a, b) => (fast ? rangeFast(job, pl, a, b) : range(job, port, a, b));
  await go(job.from, end);
  if (job.from > 0 && !job.cancelled) await go(0, job.from);
  if (job.cancelled) return;
  // 每一段都做齐了才写「完成」缓存；有段失败就先不写，下次打开会只补缺的段
  const expected = job.total ? Math.ceil(job.total / CHUNK) : job.covered.size;
  if (job.covered.size >= expected) {
    const all = job.cues.slice().sort((a, b) => a.start - b.start);
    fs.writeFileSync(allFile(job.id), JSON.stringify(all));
  }
  job.state = 'done';
  if (active === job) active = null;
}

// 去广告后的分片表（时间轴和播放器看到的一致）
export async function mediaPlaylist(url) {
  let { text, url: u } = await getText(url, { prefer: 'direct', timeout: 12000 });
  for (let i = 0; i < 2 && text.includes('#EXT-X-STREAM-INF'); i++) {
    const sub = text.split(/\r?\n/).find((l) => l.trim() && !l.startsWith('#'));
    ({ text, url: u } = await getText(new URL(sub.trim(), u).href, { prefer: 'direct', timeout: 12000 }));
  }
  const f = await filterAds(text, u);
  const segs = [];
  let t = 0;
  let d = 0;
  let enc = false;
  for (const raw of f.text.split(/\r?\n/)) {
    const l = raw.trim();
    if (l.startsWith('#EXT-X-KEY') && !/METHOD=NONE/.test(l)) enc = true;
    if (l.startsWith('#EXT-X-MAP')) enc = true; // fMP4 也走 ffmpeg 老路
    if (l.startsWith('#EXTINF:')) d = parseFloat(l.slice(8)) || 0;
    else if (l && !l.startsWith('#')) { segs.push({ url: new URL(l, u).href, start: t, dur: d }); t += d; }
  }
  return { segs, total: t, enc };
}

export async function fetchSeg(url) {
  for (let i = 0; ; i++) {
    try {
      const r = await smartFetch(url, { prefer: 'direct', timeout: 30000 });
      return fixTs(Buffer.from(await r.arrayBuffer()));
    } catch (e) {
      if (i >= 2) throw e;
    }
  }
}

// 并发拉一段（60 秒）对应的切片，拼起来解码成 16k 单声道 wav；按采样数裁剪，不依赖切片里的时间戳
async function chunkWav(job, pl, s, wav) {
  const segs = pl.segs.filter((x) => x.start < s + CHUNK && x.start + x.dur > s);
  if (!segs.length) return null;
  const bufs = new Array(segs.length);
  let i = 0;
  await Promise.all(Array.from({ length: 6 }, async () => {
    while (i < segs.length && !job.cancelled) { const k = i++; bufs[k] = await fetchSeg(segs[k].url); }
  }));
  if (job.cancelled) return null;
  const ts = wav.replace(/\.wav$/, '.ts');
  fs.writeFileSync(ts, Buffer.concat(bufs));
  const off = Math.max(0, s - segs[0].start);
  await sh(job, FFMPEG, ['-y', '-nostdin', '-loglevel', 'error', '-i', ts, '-vn', '-ac', '1', '-ar', '16000',
    '-af', `asetpts=N/SR/TB,atrim=start=${off.toFixed(3)}:duration=${CHUNK},asetpts=N/SR/TB`, '-c:a', 'pcm_s16le', wav]);
  fs.rmSync(ts, { force: true });
  return job.cancelled ? null : wav;
}

// 快速通道：下载下一段 / 识别这一段 / 翻译上一段 三件事并行
async function rangeFast(job, pl, a, b) {
  const starts = [];
  for (let s = a; s < Math.min(b, pl.total); s += CHUNK) if (!job.covered.has(s)) starts.push(s);
  if (!starts.length) return;
  const work = path.join(dirOf(job.id), 'fast');
  fs.mkdirSync(work, { recursive: true });
  const prep = (s) => chunkWav(job, pl, s, path.join(work, `${s}.wav`));
  const pending = new Set();
  let next = prep(starts[0]);
  for (let k = 0; k < starts.length; k++) {
    const s = starts[k];
    const wav = await next.catch((e) => { job.lastErr = e; return null; });
    next = k + 1 < starts.length ? prep(starts[k + 1]) : null;
    if (job.cancelled) return;
    if (Date.now() - job.seen > 5 * 60e3) { stop(job); return; }
    job.pos = s;
    if (!wav) continue;
    job.stage = 'transcribe';
    const segs = await transcribe(job, wav);
    fs.rmSync(wav, { force: true });
    if (job.cancelled) return;
    const t = saveChunk(job, s, segs).finally(() => pending.delete(t));
    pending.add(t);
    if (pending.size >= 3) await Promise.race(pending);
  }
  await Promise.all(pending);
  if (!job.covered.size && job.lastErr) throw job.lastErr;
}

async function saveChunk(job, s, segs) {
  job.stage = 'translate';
  const ko = await translateSegs(job, segs);
  if (job.cancelled) return;
  const cues = ko.map((x) => ({ start: Math.round((s + x.start) * 1000), end: Math.round((s + x.end) * 1000), text: x.text }));
  fs.writeFileSync(chunkFile(job.id, s), JSON.stringify(cues));
  job.cues.push(...cues);
  job.covered.add(s);
}

async function range(job, port, a, b) {
  const starts = [];
  for (let s = a; s < b; s += CHUNK) starts.push(s);
  const first = starts.find((s) => !job.covered.has(s));
  if (first === undefined) return;
  const work = path.join(dirOf(job.id), `w${first}`);
  fs.rmSync(work, { recursive: true, force: true });
  fs.mkdirSync(work, { recursive: true });
  const local = `http://127.0.0.1:${port}/m3u8?u=${encodeURIComponent(job.url)}`;
  const args = ['-y', '-nostdin', '-loglevel', 'error', '-extension_picky', '0', '-ss', String(first), '-i', local];
  if (Number.isFinite(b)) args.push('-t', String(b - first));
  args.push('-vn', '-ac', '1', '-ar', '16000', '-c:a', 'pcm_s16le', '-f', 'segment', '-segment_time', String(CHUNK),
    '-reset_timestamps', '1', path.join(work, '%05d.wav'));
  let ffDone = false;
  let ffErr = null;
  sh(job, FFMPEG, args).then(() => { ffDone = true; }, (e) => { ffDone = true; ffErr = e; });
  const file = (k) => path.join(work, `${String(k).padStart(5, '0')}.wav`);
  for (let k = 0; ; k++) {
    // 第 k 段写完的标志：第 k+1 段已经开始写，或者 ffmpeg 结束了
    while (!job.cancelled && !(fs.existsSync(file(k)) && (fs.existsSync(file(k + 1)) || ffDone))) {
      if (ffDone && !fs.existsSync(file(k))) break;
      await sleep(300);
    }
    if (job.cancelled) return;
    if (!fs.existsSync(file(k))) break;
    const s = first + k * CHUNK;
    if (s >= b) break;
    job.pos = s;
    // 没人看了（5 分钟没来拿进度）就停，省电
    if (Date.now() - job.seen > 5 * 60e3) { stop(job); return; }
    if (!job.covered.has(s)) {
      job.stage = 'transcribe';
      const segs = await transcribe(job, file(k));
      if (job.cancelled) return;
      job.stage = 'translate';
      const ko = await translateSegs(job, segs);
      const cues = ko.map((x) => ({ start: Math.round((s + x.start) * 1000), end: Math.round((s + x.end) * 1000), text: x.text }));
      fs.writeFileSync(chunkFile(job.id, s), JSON.stringify(cues));
      job.cues.push(...cues);
      job.covered.add(s);
      job.stage = 'download';
    }
    fs.rmSync(file(k), { force: true });
  }
  fs.rmSync(work, { recursive: true, force: true });
  if (ffErr && !job.cancelled && !job.covered.size) throw ffErr;
}

async function transcribe(job, wav) {
  const base = wav.replace(/\.wav$/, '');
  await sh(job, WHISPER, ['-m', MODEL, '-f', wav, '-l', job.lang || 'auto', '-t', String(Math.max(4, os.cpus().length - 2)),
    '-bs', '1', '-bo', '1', '-oj', '-of', base, '-np']);
  if (job.cancelled) return [];
  const wj = JSON.parse(fs.readFileSync(`${base}.json`, 'utf8'));
  fs.rmSync(`${base}.json`, { force: true });
  if (job.lang === 'auto' && wj.result?.language) job.detected = wj.result.language;
  return (wj.transcription || []).map((x) => ({
    start: (x.offsets?.from ?? 0) / 1000, end: (x.offsets?.to ?? 0) / 1000, text: String(x.text || '').trim(),
  })).filter((x) => x.text && x.end > x.start && !HALLU.test(x.text)
    && !/^\s*[♪～~]+\s*$/.test(x.text) && !/^\s*[(（[【][^)）\]】]*[)）\]】]\s*$/.test(x.text));
}

async function translateSegs(job, segs) {
  const src = job.lang === 'auto' ? job.detected : job.lang;
  if (!segs.length || src === 'ko') return segs;
  const ko = await translate(job, segs.map((x) => x.text), LANG_NAME[src] || '原文');
  job.context = segs.slice(-4).map((x, i) => `${x.text}\t${ko[segs.length - Math.min(4, segs.length) + i] || ''}`);
  return segs.map((x, i) => ({ ...x, text: ko[i] || x.text }));
}

function env() {
  const e = {};
  try {
    for (const l of fs.readFileSync(path.join(CACHE_DIR, '..', '.env.local'), 'utf8').split('\n')) {
      const m = l.match(/^([A-Z_]+)=(.*)$/);
      if (m) e[m[1]] = m[2].trim();
    }
  } catch {}
  return { key: process.env.OPENLUX_API_KEY || e.OPENLUX_API_KEY, base: process.env.OPENLUX_API_BASE || e.OPENLUX_API_BASE || 'https://api.openlux.ai/v1' };
}

async function translate(job, lines, from, attempt = 0) {
  const { key, base } = env();
  if (!key) throw new Error('没有配置 OPENLUX_API_KEY');
  const ctx = job.context.length ? `\n前文（原文<TAB>译文），保持人名和称呼一致：\n${job.context.join('\n')}` : '';
  const body = {
    model: LLM_MODEL, temperature: 0.2,
    messages: [
      { role: 'system', content: `你是影视字幕翻译。作品：${job.title || '未知'}。把用户给的${from}台词逐行翻成自然、口语化的韩语。每行格式是「序号<TAB>原文」，输出同样的「序号<TAB>译文」，行数和序号完全一致，不要合并或拆分，不要解释。${ctx}` },
      { role: 'user', content: lines.map((t, i) => `${i + 1}\t${t.replace(/\s+/g, ' ')}`).join('\n') },
    ],
  };
  try {
    const r = await smartFetch(`${base}/chat/completions`, {
      method: 'POST', prefer: 'proxy', timeout: 60000,
      headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });
    const j = await r.json();
    const text = j.choices?.[0]?.message?.content || '';
    const out = new Array(lines.length).fill('');
    for (const l of text.split('\n')) {
      const m = l.match(/^\s*(\d+)\s*[\t:：.、]\s*(.*)$/);
      if (m && Number(m[1]) >= 1 && Number(m[1]) <= lines.length) out[Number(m[1]) - 1] = m[2].trim();
    }
    if (out.filter(Boolean).length < lines.length * 0.7 && attempt < 2) return translate(job, lines, from, attempt + 1);
    return out;
  } catch (e) {
    if (attempt < 2) return translate(job, lines, from, attempt + 1);
    throw e;
  }
}
