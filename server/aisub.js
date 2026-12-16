// AI 韩语字幕，边做边出，两条路：
// 1. 片源烧着中文字幕（国内片源大多是）：截字幕区本机识别 → 智谱翻成韩语，20 秒一段，几秒出第一句（见 ocrsub.js）
// 2. 没有中文字幕：ffmpeg 把音轨按 60 秒一段切出来 → whisper.cpp 逐段识别 → 翻成韩语
// 都是从当前播放位置开始往后做，做完一段就追加给前端
// 看字幕这条路分两遍：先出快版（眼前 8 秒，再补到 60 秒），10 秒内就有字幕；攒够缓冲再从头做精细版，
// 一段段替换快版，没变的句子直接沿用快版译文，不重复花翻译的钱
// 每段结果单独落盘，换线路/跳进度/重启服务都不用重做；同一时间只跑一个任务，开新的就停旧的
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
import { smartFetch, getText } from './net.js';
import { CACHE_DIR, sha1 } from './cache.js';
import { duration, filterAds, fixTs } from './hls.js';
import { OCR_CHUNK, ocrChunk, hasBurnedSubs, translateZh, sameLine } from './ocrsub.js';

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
// 被看片的人挤掉的后台任务（预翻下一集），前台空闲后自动续上
const parked = new Map();
// 任务被打断（重启、换集）会留下没删的临时切片和截图：启动时清一遍
try {
  const root = path.join(CACHE_DIR, 'aisub');
  for (const d of fs.existsSync(root) ? fs.readdirSync(root) : []) fs.rmSync(path.join(root, d, 'fast'), { recursive: true, force: true });
} catch {}
setInterval(() => {
  if (active && active.state === 'running') return;
  const [id, p] = parked.entries().next().value || [];
  if (!id) return;
  parked.delete(id);
  if (!fs.existsSync(allFile(id))) startAiSub({ ...p, from: 0, background: true });
}, 15000).unref();

// v2：改成优先看中文硬字幕，旧的听音频缓存不再复用
// v3：时间精确到 1/8 秒、补翻漏掉的句子，旧结果重做
export const aiId = (url) => sha1(`${url}|ko|v3`);

export function aiStatus(id, since = 0, rev = 0, play = null) {
  if (fs.existsSync(allFile(id))) {
    const cues = JSON.parse(fs.readFileSync(allFile(id), 'utf8'));
    // 整集做完的这份合并过跨段的句子，和边做边发的顺序对不上：整份给，前端对着换
    return { id, state: 'done', rev: -1, progress: 1, total: cues.length, cues: rev === -1 ? cues.slice(since) : cues };
  }
  const job = jobs.get(id);
  if (!job) return { id, state: 'none' };
  job.seen = Date.now();
  if (play != null) job.play = play;
  // 精细版换掉过快版的句子：前端手里的版本号旧了，就把整份重发一遍让它对着换
  if (rev !== job.rev) since = 0;
  return {
    rev: job.rev,
    id, state: job.state, stage: job.stage, pos: job.pos, error: job.error,
    mode: job.mode, progress: job.total ? Math.min(1, job.covered.size * (job.chunk || CHUNK) / job.total) : 0,
    total: job.cues.length, cues: job.cues.slice(since),
  };
}

export function startAiSub({ url, lang = 'auto', from = 0, title = '', port, background = false }) {
  const id = aiId(url);
  if (fs.existsSync(allFile(id))) return { id, state: 'done' };
  const at = Math.max(0, Math.floor((Number(from) || 0) / CHUNK) * CHUNK);
  const old = jobs.get(id);
  // 同一集已经在跑：要看的位置已经有字幕、或者马上轮到就不动，否则从新位置重来（做过的段有缓存）
  if (old?.state === 'running' && ready(old, Math.max(0, Number(from) || 0), at)) {
    if (!background) old.background = false;
    return { id, state: 'running' };
  }
  // 后台批量任务（background）优先级最低：有人正在看片时不去抢，直接回「忙」让它等会儿再来；
  // 反过来有人打开片子时，正在跑的批量任务会被停掉让路
  if (background && active && active !== old && active.state === 'running' && !active.background
    && Date.now() - active.seen < 60e3) return { id, state: 'busy' };
  if (old?.state === 'running') stop(old);
  if (active && active !== old && active.state === 'running') {
    if (active.background) parked.set(active.id, { url: active.url, lang: active.lang, title: active.title, port });
    stop(active);
  }
  const job = {
    id, url, lang, title, from: at, rawFrom: Math.max(0, Number(from) || 0), pos: at, state: 'running', stage: 'download', cues: old?.cues || [], covered: old?.covered || new Set(),
    procs: new Set(), seen: Date.now(), cancelled: false, context: [], background, rev: old?.rev || 0,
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

function ready(job, raw, at) {
  if (job.mode === 'audio') return at >= job.pos - CHUNK && at <= job.pos + 2 * CHUNK;
  // 还没摸清这条线路：只有位置差不多才算
  if (job.mode !== 'ocr') return Math.abs(raw - job.rawFrom) < 4;
  const s = Math.floor(raw / OCR_CHUNK) * OCR_CHUNK;
  if (job.covered.has(s) && (job.covered.has(s + OCR_CHUNK) || s + OCR_CHUNK >= job.total)) return true;
  if (job.quick && raw >= job.quick[0] - 1 && raw < job.quick[1] + 4) return true;
  return false;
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
  const pl = await playlistOf(job.url).catch(() => null);
  job.total = pl?.total || (await duration(job.url).catch(() => 0));
  const fast = pl && !pl.enc && pl.segs.length;
  if (fast) {
    loadChunks(job);
    // 眼前这 8 秒先做了再说；认出两句以上中文，就不用再抽查别处，省好几秒
    const first = job.background ? [] : await quickPart(job, pl, job.rawFrom, job.rawFrom + QUICK_FIRST).catch((e) => { job.lastErr = e; return []; });
    if (job.cancelled) return;
    if (first.filter((c) => (c.text.match(/\p{Script=Han}/gu) || []).length >= 3).length >= 2 && !fs.existsSync(modeFile(job.id))) markOcr(job);
    // 哪怕只认出一句也马上给，不等抽查结果
    const shown = first.some((c) => (c.text.match(/\p{Script=Han}/gu) || []).length >= 3);
    const early = shown ? saveQuick(job, first, job.rawFrom + QUICK_FIRST).catch((e) => { job.lastErr = e; }) : null;
    const yes = await pickOcr(job, pl);
    await early;
    if (yes) return runOcr(job, pl);
    if (job.cues.length) { job.cues = []; job.rev++; }
  }
  // 听音频这条路默认下线（片源基本都烧着中文字幕，听音频又慢又容易听错）；YS_AUDIO_SUB=1 才开
  if (process.env.YS_AUDIO_SUB !== '1') {
    if (job.cancelled) return;
    job.state = 'nosub';
    recent.clear();
    job.error = '这条线路画面上没有中文字幕';
    if (active === job) active = null;
    return;
  }
  if (!fs.existsSync(MODEL)) throw new Error(`缺少 whisper 模型：${MODEL}`);
  job.mode = 'audio';
  job.chunk = CHUNK;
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

// ---------- 看中文硬字幕这条路 ----------
const modeFile = (id) => path.join(dirOf(id), 'mode');

/** 抽查片子 20%/40%/60%/80% 处各一个切片，有两处识别出中文字幕就走这条路；结论记下来，下次不用再查 */
async function pickOcr(job, pl) {
  try {
    const m = fs.readFileSync(modeFile(job.id), 'utf8').trim();
    if (m === 'ocr') return true;
  } catch {}
  job.stage = 'probe';
  const work = path.join(dirOf(job.id), 'fast');
  fs.mkdirSync(work, { recursive: true });
  // 当前播放位置排第一（就是马上要看的地方），再加片子里均匀的 5 处；每处拉连着的两个切片，画面够多才判得准
  const at = (t) => pl.segs.findIndex((x) => x.start + x.dur > t);
  const idx = [at(job.rawFrom + 2), ...[0.15, 0.3, 0.5, 0.7, 0.85].map((f) => at(pl.total * f))].filter((i) => i >= 0);
  const samples = await Promise.all([...new Set(idx)].map(async (i, k) => {
    try {
      const two = pl.segs.slice(i, i + 2);
      const ts = path.join(work, `probe${k}.ts`);
      fs.writeFileSync(ts, Buffer.concat(await Promise.all(two.map((x) => fetchSeg(x)))));
      return { ts, off: 0 };
    } catch { return null; }
  }));
  const ok = samples.filter(Boolean);
  const yes = ok.length ? await hasBurnedSubs({ ffmpeg: FFMPEG, samples: ok, work, procs: job.procs }).catch(() => false) : false;
  for (const x of ok) fs.rmSync(x.ts, { force: true });
  if (job.cancelled) return false;
  // 只记「有」：判成没有可能是抽到的地方刚好没人说话，下次打开再查一遍
  if (yes) {
    markOcr(job);
  }
  return yes;
}

function markOcr(job) {
  // 之前按「听音频」做过的段（60 秒一段）不能混进来，清掉重做
  for (const f of fs.readdirSync(dirOf(job.id))) if (/^c\d+\.json$/.test(f)) fs.rmSync(path.join(dirOf(job.id), f), { force: true });
  job.cues = job.cues.filter((c) => c.quick);
  job.covered = new Set();
  job.rev++;
  fs.writeFileSync(modeFile(job.id), 'ocr');
}

// 做过的精细段从磁盘读回来
function loadChunks(job) {
  if (!fs.existsSync(modeFile(job.id))) return;
  for (const f of fs.readdirSync(dirOf(job.id))) {
    const m = f.match(/^c(\d+)\.json$/);
    if (!m || job.covered.has(Number(m[1]))) continue;
    job.covered.add(Number(m[1]));
    job.cues.push(...JSON.parse(fs.readFileSync(path.join(dirOf(job.id), f), 'utf8')));
  }
}

const QUICK_FIRST = 8;
const QUICK_AHEAD = 60;

/** 快版的一小段：下载 + 粗识别，返回中文句子；这段精细版已经有了就跳过 */
async function quickPart(job, pl, a, b) {
  b = Math.min(b, pl.total);
  let have = true;
  for (let s = Math.floor(a / OCR_CHUNK) * OCR_CHUNK; s < b; s += OCR_CHUNK) if (!job.covered.has(s)) have = false;
  if (have || b - a < 0.5) return [];
  const work = path.join(dirOf(job.id), 'fast');
  fs.mkdirSync(work, { recursive: true });
  const got = await chunkTs(job, pl, a, b - a, path.join(work, `q${a.toFixed(2)}.ts`));
  if (!got || job.cancelled) return [];
  try {
    return await ocrChunk({ ffmpeg: FFMPEG, ts: got.ts, off: got.off, dur: b - a, s: a, work, procs: job.procs, tail: 0, quick: true });
  } finally { fs.rmSync(got.ts, { force: true }); }
}

async function saveQuick(job, zh, b) {
  // 一句话跨了两小段：接在上一句后面，不重复出
  const last = job.cues.filter((c) => c.quick).at(-1);
  if (last && zh[0] && Math.abs(zh[0].start * 1000 - last.end) < 600 && sameLine(last.zh, zh[0].text)) {
    last.end = Math.round(zh[0].end * 1000);
    job.rev++;
    zh = zh.slice(1);
  }
  // 这段时间里精细版已经做好的不动
  zh = zh.filter((x) => !job.covered.has(Math.floor(x.start / OCR_CHUNK) * OCR_CHUNK)
    && !job.cues.some((c) => c.start < x.end * 1000 && c.end > x.start * 1000 && sameLine(c.zh, x.text)));
  const ko = zh.length ? await translateZh(job, zh.map((x) => x.text)) : [];
  if (job.cancelled) return;
  job.cues.push(...zh.map((x, i) => ({ start: Math.round(x.start * 1000), end: Math.round(x.end * 1000), text: ko[i], zh: x.text, quick: 1, ...(x.top != null ? { top: x.top } : {}) })).filter((c) => c.text));
  job.quick = [job.rawFrom, b];
}

/** 快版：先交出眼前 8 秒，再接着补到 60 秒，给后面的精细版留出时间 */
async function runQuick(job, pl) {
  const a = job.rawFrom;
  job.stage = 'ocr';
  job.quick = [a, a + QUICK_FIRST];
  const marks = [a + QUICK_FIRST, a + 20, a + 40, a + QUICK_AHEAD];
  const fail = (e) => { job.lastErr = e; return []; };
  let next = quickPart(job, pl, marks[0], marks[1]).catch(fail);
  for (let k = 1; k < marks.length && !job.cancelled; k++) {
    const zh = await next;
    next = k + 1 < marks.length ? quickPart(job, pl, marks[k], marks[k + 1]).catch(fail) : null;
    if (job.cancelled) return;
    await saveQuick(job, zh, marks[k]).catch(fail);
  }
}

/** 快要看到没字幕的地方了（后面不足 40 秒）：先用快版往前铺，够了再回来做精细版 */
async function keepAhead(job, pl) {
  while (!job.cancelled && !job.background && job.quick && job.play != null) {
    const play = job.play + (Date.now() - job.seen) / 1000;
    if (play < job.quick[0] - 1) return;
    let edge = job.quick[1];
    while (edge < pl.total && job.covered.has(Math.floor(edge / OCR_CHUNK) * OCR_CHUNK)) edge = (Math.floor(edge / OCR_CHUNK) + 1) * OCR_CHUNK;
    if (edge >= pl.total || edge - play > 40) return;
    const b = Math.min(pl.total, (Math.floor(edge / OCR_CHUNK) + 1) * OCR_CHUNK);
    const zh = await quickPart(job, pl, edge, b);
    if (job.cancelled) return;
    await saveQuick(job, zh, b);
  }
}

async function runOcr(job, pl) {
  job.mode = 'ocr';
  job.chunk = OCR_CHUNK;
  job.from = Math.floor(job.rawFrom / OCR_CHUNK) * OCR_CHUNK;
  job.pos = job.from;
  loadChunks(job);
  if (!job.background) await runQuick(job, pl);
  // 走两遍：第二遍只补第一遍没做成的段（切片拉不动、翻译接口一时不通），都做成了就什么也不干
  for (let k = 0; k < 2 && !job.cancelled; k++) {
    await rangeOcr(job, pl, job.from, pl.total);
    if (job.from > 0 && !job.cancelled) await rangeOcr(job, pl, 0, job.from);
  }
  if (job.cancelled) return;
  if (job.covered.size >= Math.ceil(pl.total / OCR_CHUNK)) {
    const all = [];
    for (const c of job.cues.filter((x) => !x.quick).sort((a, b) => a.start - b.start)) {
      const p = all.at(-1);
      if (p && c.start - p.end < 1500 && (p.text === c.text || (p.zh && c.zh && sameLine(p.zh, c.zh)))) p.end = Math.max(p.end, c.end);
      else all.push({ ...c });
    }
    fs.writeFileSync(allFile(job.id), JSON.stringify(all));
  }
  recent.clear();
  job.state = 'done';
  if (active === job) active = null;
}

// 下载这一段 / 识别这一段 / 翻译上一段 并行；翻译按顺序排队，前文上下文才连得上
async function rangeOcr(job, pl, a, b) {
  const C = OCR_CHUNK;
  const starts = [];
  for (let s = a; s < Math.min(b, pl.total); s += C) if (!job.covered.has(s)) starts.push(s);
  if (!starts.length) return;
  const work = path.join(dirOf(job.id), 'fast');
  fs.mkdirSync(work, { recursive: true });
  const prep = (s) => chunkTs(job, pl, s, C + 3, path.join(work, `${s}.ts`));
  const pending = new Set();
  let next = prep(starts[0]);
  for (let k = 0; k < starts.length; k++) {
    const s = starts[k];
    await keepAhead(job, pl).catch((e) => { job.lastErr = e; });
    const got = await next.catch((e) => { job.lastErr = e; return null; });
    next = k + 1 < starts.length ? prep(starts[k + 1]) : null;
    if (job.cancelled) return;
    if (!job.background && Date.now() - job.seen > 5 * 60e3) { stop(job); return; }
    job.pos = s;
    if (!got) continue;
    job.stage = 'ocr';
    let zh = await ocrChunk({ ffmpeg: FFMPEG, ts: got.ts, off: got.off, dur: C, s, work, procs: job.procs }).catch((e) => { job.lastErr = e; return null; });
    fs.rmSync(got.ts, { force: true });
    if (job.cancelled) return;
    if (!zh) continue;
    // 上一段最后一句延续到这一段开头：上一段多截了 3 秒，已经出过的部分不重复；句子更长的话，剩下的接着出
    const tail = job.tails?.get(s - C);
    if (tail && zh[0] && zh[0].start <= s + 0.6 && sameLine(tail.text, zh[0].text)) {
      zh = zh[0].end - tail.end > 0.3 ? [{ ...zh[0], start: Math.max(zh[0].start, tail.end) }, ...zh.slice(1)] : zh.slice(1);
    }
    (job.tails ||= new Map()).set(s, zh.at(-1) || null);
    const t = saveOcr(job, s, zh).catch((e) => { job.lastErr = e; }).finally(() => pending.delete(t));
    pending.add(t);
    if (pending.size >= 3) await Promise.race(pending);
  }
  await Promise.all(pending);
  if (!job.covered.size && job.lastErr) throw job.lastErr;
}

async function saveOcr(job, s, zh) {
  // 快版译过、字一个没变的句子直接沿用，只翻新的和认得更准了的
  const old = job.cues.filter((c) => c.quick);
  const bare = (x) => x.replace(/[\s\p{P}\p{S}]/gu, '');
  const ko = zh.map((x) => old.find((c) => Math.abs(c.start / 1000 - x.start) < 2 && bare(c.zh) === bare(x.text))?.text || '');
  const todo = zh.flatMap((_, i) => (ko[i] ? [] : [i]));
  if (todo.length) (await translateZh(job, todo.map((i) => zh[i].text))).forEach((x, k) => { ko[todo[k]] = x; });
  if (job.cancelled) return;
  // top：画面上烧录字幕（中文行，双语时含英文行）上沿离画面顶部的比例，前端据此把韩语字幕摆在它上面
  const cues = zh.map((x, i) => ({ start: Math.round(x.start * 1000), end: Math.round(x.end * 1000), text: ko[i], zh: x.text, ...(x.top != null ? { top: x.top } : {}) }))
    .filter((c) => c.text);
  // 换掉这段时间里的快版句子；压在分界线上的同一句也一起换，免得同一句出两遍
  const keep = job.cues.filter((c) => !c.quick || !((c.start >= s * 1000 && c.start < (s + OCR_CHUNK) * 1000)
    || cues.some((n) => n.start < c.end && n.end > c.start && sameLine(n.zh, c.zh))));
  if (keep.length !== job.cues.length) { job.cues = keep; job.rev++; }
  // 两段交界处差一两张截图，前一句会压住后一句零点几秒：裁齐再存
  for (const n of cues) for (const c of job.cues) {
    const over = c.start < n.start ? c.end - n.start : 0;
    if (over > 0 && over < 500) { c.end = n.start; job.rev++; }
    const under = n.start < c.start ? n.end - c.start : 0;
    if (under > 0 && under < 500) n.end = c.start;
  }
  fs.writeFileSync(chunkFile(job.id, s), JSON.stringify(cues));
  job.cues.push(...cues);
  job.covered.add(s);
}

// 快版和精细版、相邻两段都会用到同一个切片：留最近 24 个在内存里，不重复下载
const recent = new Map();
function segOnce(x) {
  let p = recent.get(x.url);
  if (p) recent.delete(x.url);
  else { p = fetchSeg(x); p.catch(() => recent.delete(x.url)); }
  recent.set(x.url, p);
  if (recent.size > 24) recent.delete(recent.keys().next().value);
  return p;
}

/** 并发拉一段对应的切片拼成一个 ts；返回文件和这段起点在里面的偏移 */
async function chunkTs(job, pl, s, len, ts) {
  const segs = pl.segs.filter((x) => x.start < s + len && x.start + x.dur > s);
  if (!segs.length) return null;
  const bufs = new Array(segs.length);
  let i = 0;
  await Promise.all(Array.from({ length: 6 }, async () => {
    while (i < segs.length && !job.cancelled) { const k = i++; bufs[k] = await segOnce(segs[k]); }
  }));
  if (job.cancelled) return null;
  fs.writeFileSync(ts, Buffer.concat(bufs));
  return { ts, off: Math.max(0, s - segs[0].start) };
}

// 分片表留 10 分钟：播放器一来取片单就顺手先备好，等它来要字幕时不用再等
const lists = new Map();
export function playlistOf(url) {
  const hit = lists.get(url);
  if (hit && Date.now() - hit.at < 10 * 60e3) return hit.p;
  const p = mediaPlaylist(url);
  lists.set(url, { at: Date.now(), p });
  p.catch(() => { if (lists.get(url)?.p === p) lists.delete(url); });
  if (lists.size > 40) lists.delete(lists.keys().next().value);
  return p;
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
  let key = null; // AES-128 整片加密：自己拉密钥解，不算「加密走不了」
  let seq = Number((f.text.match(/#EXT-X-MEDIA-SEQUENCE:(\d+)/) || [])[1]) || 0;
  for (const raw of f.text.split(/\r?\n/)) {
    const l = raw.trim();
    if (l.startsWith('#EXT-X-KEY')) {
      const method = (l.match(/METHOD=([^,]+)/) || [])[1];
      const uri = (l.match(/URI="([^"]+)"/) || [])[1];
      const iv = (l.match(/IV=0x([0-9a-f]+)/i) || [])[1];
      if (!method || method === 'NONE') key = null;
      else if (method === 'AES-128' && uri) key = { uri: new URL(uri, u).href, iv: iv || null };
      else enc = true; // SAMPLE-AES 之类：交给 ffmpeg 老路
    }
    if (l.startsWith('#EXT-X-MAP')) enc = true; // fMP4 也走 ffmpeg 老路
    if (l.startsWith('#EXTINF:')) d = parseFloat(l.slice(8)) || 0;
    else if (l && !l.startsWith('#')) { segs.push({ url: new URL(l, u).href, start: t, dur: d, key, seq }); t += d; seq++; }
  }
  return { segs, total: t, enc };
}

const keyCache = new Map();
async function aesKey(uri) {
  if (!keyCache.has(uri)) {
    keyCache.set(uri, (async () => Buffer.from(await (await smartFetch(uri, { prefer: 'direct', timeout: 15000 })).arrayBuffer()))());
    keyCache.get(uri).catch(() => keyCache.delete(uri));
  }
  return keyCache.get(uri);
}

/** 拉一个切片：传字符串就是地址；传分片对象的话，带 AES-128 密钥的会顺手解密 */
export async function fetchSeg(x) {
  const seg = typeof x === 'string' ? { url: x } : x;
  for (let i = 0; ; i++) {
    try {
      const r = await smartFetch(seg.url, { prefer: 'direct', timeout: 30000 });
      let buf = Buffer.from(await r.arrayBuffer());
      if (seg.key) {
        const k = await aesKey(seg.key.uri);
        const iv = Buffer.alloc(16);
        if (seg.key.iv) Buffer.from(seg.key.iv.padStart(32, '0'), 'hex').copy(iv);
        else iv.writeUInt32BE(seg.seq >>> 0, 12);
        const dc = crypto.createDecipheriv('aes-128-cbc', k, iv);
        buf = Buffer.concat([dc.update(buf), dc.final()]);
      }
      return fixTs(buf);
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
    while (i < segs.length && !job.cancelled) { const k = i++; bufs[k] = await fetchSeg(segs[k]); }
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
    if (!job.background && Date.now() - job.seen > 5 * 60e3) { stop(job); return; }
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
    if (!job.background && Date.now() - job.seen > 5 * 60e3) { stop(job); return; }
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
