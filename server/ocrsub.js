// 中文硬字幕 → 韩语字幕（AI 字幕的首选做法）
// 国内片源大多把中文字幕直接烧在画面上，这些是字幕组人工翻的，意思准。
// 所以不去「听」，而是「看」：截字幕区 → 本机 Vision 识别中文 → 智谱带剧情上下文翻成韩语。
// 比听音频转写准得多（不会因为听错一个词整句跑偏），也快：一段 20 秒的画面几秒钟就出结果。
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { smartFetch } from './net.js';
import { ROOT, CACHE_DIR } from './cache.js';

export const OCR_CHUNK = 20;
// 每秒截 8 张，平时隔 4 张认一张（每秒 2 张），字幕变了才到中间细查，时间精确到 1/8 秒
const FPS = 8;
const STEP = 4;
// 截字幕区的范围（占整帧的比例）：底部 26%、中间 80% 宽。改这里要同步改 frames() 里的 crop
const CROP_TOP = 0.74;
const CROP_H = 0.26;
const SRC = path.join(ROOT, 'scripts', 'ocr.swift');
const BIN = path.join(CACHE_DIR, 'bin', 'ocr');

function run(bin, args, procs) {
  return new Promise((resolve, reject) => {
    const p = spawn(bin, args, { stdio: ['ignore', 'pipe', 'pipe'] });
    procs?.add(p);
    let out = '';
    let err = '';
    p.stdout.on('data', (d) => { out += d; });
    p.stderr.on('data', (d) => { err = (err + d).slice(-1500); });
    p.on('error', reject);
    p.on('close', (code) => {
      procs?.delete(p);
      if (code === 0) resolve(out);
      else reject(new Error(`${path.basename(bin)} 退出码 ${code}：${err.slice(-300)}`));
    });
  });
}

// 识别程序第一次用时现编译（只要 Xcode 命令行工具里的 swiftc）
let building = null;
export function ocrBin() {
  if (fs.existsSync(BIN) && fs.statSync(BIN).mtimeMs >= fs.statSync(SRC).mtimeMs) return Promise.resolve(BIN);
  building ||= (async () => {
    fs.mkdirSync(path.dirname(BIN), { recursive: true });
    await run('/usr/bin/swiftc', ['-O', SRC, '-o', BIN]);
    return BIN;
  })().finally(() => { building = null; });
  return building;
}

/** 截一段视频的字幕区：底部 26%、中间 80% 宽（避开角落水印） */
async function frames(ffmpeg, ts, off, dur, dir, procs) {
  fs.mkdirSync(dir, { recursive: true });
  await run(ffmpeg, ['-y', '-nostdin', '-loglevel', 'error', '-i', ts, '-ss', off.toFixed(3), '-t', String(dur), '-an',
    '-vf', `fps=${FPS},crop=iw*0.8:ih*0.26:iw*0.1:ih*0.74,scale=1280:-2`, '-q:v', '4', path.join(dir, 'f%04d.jpg')], procs);
  return fs.readdirSync(dir).filter((f) => f.endsWith('.jpg')).sort().map((f) => path.join(dir, f));
}

async function ocr(files, procs, quick = false) {
  if (!files.length) return [];
  const bin = await ocrBin();
  const out = await run(bin, [String(quick ? -STEP : STEP), ...files], procs);
  const texts = new Array(files.length).fill('');
  const tops = new Array(files.length).fill(null);
  for (const l of out.split('\n')) {
    const m = l.match(/^(\d+)\t([^\t]*)(?:\t([\d.]*))?$/);
    if (!m) continue;
    texts[Number(m[1])] = stripAd(m[2].trim());
    // 换算成离整帧顶部的比例
    if (m[3]) tops[Number(m[1])] = CROP_TOP + Number(m[3]) * CROP_H;
  }
  texts.tops = tops;
  return texts;
}

// 片源里烧着的赌博/网站广告：识别时已经只认居中文字，这里再按内容拦一道，绝不发去翻译
const AD_URL = /(https?:|www\.|\.(com|net|cc|vip|top|xyz|me|tv)\b|网址|注册|官网|首充|彩金|充值|下载.{0,4}app)/i;
const AD_GAME = /抢庄牛牛|龙虎斗|红黑大战|牛牛|骰宝|炸金花|麻将胡了|奔驰宝马|百家乐|德州扑克|捕鱼|老虎机|真人视讯|体育投注|彩票|博彩|棋牌|娱乐城/g;
export function isAd(t) {
  if (AD_URL.test(t)) return true;
  return (t.match(AD_GAME) || []).length >= 1 && t.replace(AD_GAME, '').replace(/[\s\p{P}]/gu, '').length < 6;
}

// 滚动广告和台词挤在同一行时会被认成一句：连着两个以上赌博词就把它们抠掉，留下台词
const stripAd = (t) => ((t.match(AD_GAME) || []).length >= 2 ? t.replace(AD_GAME, ' ').replace(/\s+/g, ' ').trim() : t);

const norm = (s) => s.replace(/[\s\p{P}\p{S}]/gu, '');
function similar(a, b) {
  a = norm(a); b = norm(b);
  if (!a || !b) return false;
  if (a === b) return true;
  // 识别抖动：同一句话偶尔差一两个字，按编辑距离算
  const m = a.length, n = b.length;
  if (Math.abs(m - n) > Math.max(m, n) * 0.3) return false;
  let prev = Array.from({ length: n + 1 }, (_, j) => j);
  for (let i = 1; i <= m; i++) {
    const cur = [i];
    for (let j = 1; j <= n; j++) cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    prev = cur;
  }
  return prev[n] <= Math.max(1, Math.floor(Math.max(m, n) * 0.25));
}

/** 逐帧文字 → 字幕条：同一句连着的帧合成一条，取出现最多的写法 */
function toCues(texts, base) {
  const runs = [];
  const tops = texts.tops || [];
  texts.forEach((t, i) => {
    if (!/\p{Script=Han}/u.test(t) || isAd(t)) return;
    const tp = tops[i] ?? null;
    const p = runs.at(-1);
    // 中间偶尔有一两张没认出来也算同一句
    if (p && i - p.end <= 3 && similar(p.texts[0], t)) {
      p.end = i; p.texts.push(t);
      if (tp != null) p.top = Math.min(p.top ?? 1, tp);
    } else runs.push({ start: i, end: i, texts: [t], top: tp });
  });
  const cues = [];
  for (const [k, c] of runs.entries()) {
    const n = c.end - c.start + 1;
    const p = cues.at(-1);
    const q = runs[k + 1];
    // 一闪而过（不到 0.4 秒）又和前后句大半相同的，是换字幕那一下的重影或认错，并进邻居
    if (n <= 3) {
      if (p && c.start - p.end <= 3 && overlap(p.texts[0], c.texts[0])) { p.end = c.end; continue; }
      if (q && q.start - c.end <= 3 && overlap(q.texts[0], c.texts[0])) { q.start = c.start; continue; }
      if (n === 1 || norm(c.texts[0]).length < 2) continue;
    }
    // 并掉中间的杂帧后，前后又是同一句
    if (p && c.start - p.end <= 3 && similar(p.texts[0], c.texts[0])) { p.end = c.end; p.texts.push(...c.texts); continue; }
    cues.push(c);
  }
  return cues.map((c) => {
    const count = new Map();
    for (const t of c.texts) count.set(t, (count.get(t) || 0) + 1);
    const text = [...count.entries()].sort((a, b) => b[1] - a[1])[0][0].replace(/^[•·●\s]+/, '');
    return { start: base + c.start / FPS, end: base + (c.end + 1) / FPS, text, top: c.top != null ? Math.round(c.top * 1000) / 1000 : null };
  }).map((c, i, all) => {
    // 只闪了一下的句子至少显示 1 秒（不压到下一句）
    const next = all[i + 1]?.start ?? Infinity;
    return { ...c, end: Math.max(c.end, Math.min(c.start + 1, next - 0.05)) };
  });
}

/** 短的那句有七成以上的字都在长的那句里 */
function overlap(a, b) {
  a = norm(a); b = norm(b);
  const [x, y] = a.length < b.length ? [a, b] : [b, a];
  if (!x) return false;
  return [...x].filter((ch) => y.includes(ch)).length >= x.length * 0.7;
}

/** 两句是不是同一句（识别抖动差一两个字也算） */
export const sameLine = (a, b) => similar(a, b);

/**
 * 识别一段（ts 是这段对应的切片拼起来的文件，off 是这段起点在 ts 里的偏移）
 * 返回相对整集的秒数：[{start, end, text}]；quick = 快版，时间粗到 1/4 秒左右，识别量约少一半
 */
export async function ocrChunk({ ffmpeg, ts, off, dur, s, work, procs, tail = 3, quick = false }) {
  const dir = path.join(work, `${quick ? 'q' : 'o'}${s}`);
  try {
    const files = await frames(ffmpeg, ts, off, dur + tail, dir, procs);
    return toCues(await ocr(files, procs, quick), s).filter((c) => c.start < s + dur);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

/** 抽查几处画面，判断片源有没有烧进去的中文字幕 */
export async function hasBurnedSubs({ ffmpeg, samples, work, procs }) {
  let hit = 0;
  for (const [k, sm] of samples.entries()) {
    const dir = path.join(work, `p${k}`);
    try {
      const files = await frames(ffmpeg, sm.ts, sm.off, 12, dir, procs);
      const texts = await ocr(files, procs);
      if (texts.some((t) => norm(t).length >= 3)) hit++;
    } catch {} finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
    if (hit >= 2) return true;
  }
  return false;
}

function env() {
  const e = {};
  try {
    for (const l of fs.readFileSync(path.join(ROOT, '.env.local'), 'utf8').split('\n')) {
      const m = l.match(/^([A-Z_]+)=(.*)$/);
      if (m) e[m[1]] = m[2].trim();
    }
  } catch {}
  const g = (k) => process.env[k] || e[k];
  return {
    zhipu: g('ZHIPU_API_KEY') ? { key: g('ZHIPU_API_KEY'), base: g('ZHIPU_API_BASE') || 'https://open.bigmodel.cn/api/coding/paas/v4', model: g('ZHIPU_MODEL') || 'glm-5.2', prefer: 'direct' } : null,
    openlux: g('OPENLUX_API_KEY') ? { key: g('OPENLUX_API_KEY'), base: g('OPENLUX_API_BASE') || 'https://api.openlux.ai/v1', model: g('OPENLUX_MODEL') || 'gpt-5.4-mini', prefer: 'proxy' } : null,
  };
}

// 智谱同一把 key 并发一高就 429：翻译排队，一次只发一个
let queue = Promise.resolve();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function chat(p, system, user) {
  const body = { model: p.model, temperature: 0.3, messages: [{ role: 'system', content: system }, { role: 'user', content: user }] };
  if (p.base.includes('bigmodel')) body.thinking = { type: 'disabled' }; // 智谱：关掉思考，字幕要快
  const r = await smartFetch(`${p.base.replace(/\/$/, '')}/chat/completions`, {
    method: 'POST', prefer: p.prefer, timeout: 60000,
    headers: { authorization: `Bearer ${p.key}`, 'content-type': 'application/json' },
    body: JSON.stringify(body),
  });
  const j = await r.json();
  if (!j.choices) throw new Error(j.error?.message || `HTTP ${r.status}`);
  // 记账：每次调用的 token 数，按片名汇总就知道一部片花多少
  try {
    fs.appendFileSync(path.join(CACHE_DIR, 'llm-usage.jsonl'), JSON.stringify({
      at: Date.now(), model: j.model || p.model, via: p.base.includes('bigmodel') ? 'zhipu' : 'openlux', title: chat.title || '',
      in: j.usage?.prompt_tokens || 0, out: j.usage?.completion_tokens || 0,
    }) + '\n');
  } catch {}
  return j.choices[0].message.content || '';
}

/**
 * 中文台词 → 韩语。job.context 存前面几句的「中文<TAB>韩语」，让人名、称呼、语气前后一致
 * 中文字幕本身就是从原片台词翻过来的：原片是韩剧就尽量还原成剧里原本的韩语说法
 */
export function translateZh(job, lines) {
  const task = queue.then(() => doTranslate(job, lines));
  queue = task.catch(() => {});
  return task;
}

const HAN = /\p{Script=Han}/u;
const BLANK = '如果某行明显不是台词（网址、广告、水印、片名台标），那一行输出「序号<TAB>」留空。';

async function doTranslate(job, lines) {
  const { zhipu, openlux } = env();
  const ctx = job.context.length ? `\n前文（中文<TAB>韩语），人名和称呼保持一致：\n${job.context.join('\n')}` : '';
  const system = `你是影视字幕翻译。作品：${job.title || '未知'}。下面是这部片子画面上中文字幕的连续台词（中文字幕是从原片台词翻过来的；如果原片是韩国作品，请还原成剧里本来的韩语说法）。`
    + '把每行翻成自然、口语化、简短的韩语字幕。称呼、敬语按人物关系来。'
    + '人名、组织名、科幻/魔法术语用韩国官方或通行的译名（好莱坞片按韩国上映/流媒体字幕的叫法），同一个词全片保持一个译法；不要夹英文，不要硬音译成怪词；中文识别偶有错字，按上下文理解原意。'
    + '一行里用「-」分开的两个人的话，保持「-」分开。'
    + '每行格式「序号<TAB>中文」，输出「序号<TAB>韩语」，行数和序号完全一致，不合并不拆分，不解释。'
    + BLANK + ctx;
  const user = lines.map((t, i) => `${i + 1}\t${t}`).join('\n');
  const providers = [zhipu, openlux].filter(Boolean);
  if (!providers.length) throw new Error('没有配置 ZHIPU_API_KEY 或 OPENLUX_API_KEY');
  let last;
  for (const p of providers) {
    for (let a = 0; a < 3; a++) {
      try {
        chat.title = job.title;
        const text = await chat(p, system, user);
        const out = new Array(lines.length).fill(null);
        for (const l of text.split('\n')) {
          const m = l.match(/^\s*(\d+)\s*[\t:：.、]\s*(.*)$/);
          if (m && Number(m[1]) >= 1 && Number(m[1]) <= lines.length) out[Number(m[1]) - 1] = m[2].trim();
        }
        if (out.filter((x) => x !== null).length >= lines.length * 0.7) {
          const ko = out.map((x) => x || '');
          // 模型偶尔会漏一行、留空或原样抄回中文：挑出来单独补翻，不能悄悄丢掉
          for (let r = 0; r < 2; r++) {
            const bad = ko.flatMap((x, i) => (!x || HAN.test(x) ? [i] : []));
            if (!bad.length) break;
            const again = await chat(p, system.replace(BLANK, '这些都是确认过的台词，每行都必须翻译，不能留空，译文里不能有汉字。'),
              bad.map((i, k) => `${k + 1}\t${lines[i]}`).join('\n')).catch(() => '');
            for (const l of again.split('\n')) {
              const m = l.match(/^\s*(\d+)\s*[\t:：.、]\s*(.*)$/);
              const i = m ? bad[Number(m[1]) - 1] : undefined;
              if (i !== undefined && m[2].trim() && !HAN.test(m[2])) ko[i] = m[2].trim();
            }
          }
          job.context = lines.map((z, i) => `${z}\t${ko[i]}`).filter((l) => !l.endsWith('\t')).slice(-6);
          return ko;
        }
        last = new Error('译文行数对不上');
      } catch (e) {
        last = e;
        await sleep(1500 * (a + 1));
      }
    }
  }
  throw last;
}
