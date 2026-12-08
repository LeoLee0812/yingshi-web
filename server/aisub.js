// AI 韩语字幕（字幕组没做时兜底）：
// ffmpeg 从本地去广告后的 m3u8 抽音轨 → whisper.cpp 识别原声 → OpenLux 大模型逐行翻成韩语
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { smartFetch } from './net.js';
import { CACHE_DIR, diskPath, sha1 } from './cache.js';
import { playlist } from './hls.js';

const MODEL = process.env.WHISPER_MODEL || path.join(os.homedir(), '.cache/whisper-cpp/ggml-large-v3-turbo-q5_0.bin');
const WHISPER = process.env.WHISPER_BIN || '/opt/homebrew/bin/whisper-cli';
const FFMPEG = process.env.FFMPEG_BIN || '/opt/homebrew/bin/ffmpeg';
const LLM_MODEL = process.env.OPENLUX_MODEL || 'gpt-5.4-nano';
const LANG_NAME = { ja: '日语', zh: '中文', en: '英语', ko: '韩语', auto: '原文' };

const jobs = new Map();

export function aiStatus(id) {
  const file = diskPath('aisub', id);
  if (fs.existsSync(file)) return { id, state: 'done', cues: JSON.parse(fs.readFileSync(file, 'utf8')) };
  return { id, ...(jobs.get(id) || { state: 'none' }) };
}

export function startAiSub({ url, lang = 'auto', port }) {
  const id = sha1(`${url}|ko`);
  const st = aiStatus(id);
  if (st.state === 'done' || (st.state !== 'none' && st.state !== 'error')) return { id, state: st.state, progress: st.progress };
  const job = { state: 'download', progress: 0, started: Date.now() };
  jobs.set(id, job);
  run(job, id, url, lang, port).catch((e) => { job.state = 'error'; job.error = String(e?.message || e).slice(0, 300); });
  return { id, state: job.state, progress: 0 };
}

function sh(bin, args, onLine) {
  return new Promise((resolve, reject) => {
    const p = spawn(bin, args, { stdio: ['ignore', 'pipe', 'pipe'] });
    let err = '';
    const feed = (d) => { for (const l of String(d).split(/\r?\n/)) if (l) onLine?.(l); };
    p.stdout.on('data', feed);
    p.stderr.on('data', (d) => { err = (err + d).slice(-2000); feed(d); });
    p.on('error', reject);
    p.on('close', (code) => (code === 0 ? resolve() : reject(new Error(`${path.basename(bin)} 退出码 ${code}：${err.slice(-300)}`))));
  });
}

async function run(job, id, url, lang, port) {
  if (!fs.existsSync(MODEL)) throw new Error('缺少 whisper 模型：' + MODEL);
  const dir = path.join(CACHE_DIR, 'aisub-work', id);
  fs.mkdirSync(dir, { recursive: true });
  const wav = path.join(dir, 'audio.wav');

  // 1. 抽音轨（ffmpeg 走本地 /m3u8，这样也是去过广告的）
  const { total } = await playlist(url).catch(() => ({ total: 0 }));
  const local = `http://127.0.0.1:${port}/m3u8?u=${encodeURIComponent(url)}`;
  await sh(FFMPEG, ['-y', '-nostdin', '-loglevel', 'error', '-progress', 'pipe:1', '-extension_picky', '0',
    '-i', local, '-vn', '-ac', '1', '-ar', '16000', '-c:a', 'pcm_s16le', wav], (l) => {
    const m = l.match(/^out_time_ms=(\d+)/);
    if (m && total) job.progress = Math.min(0.99, Number(m[1]) / 1e6 / total);
  });

  // 2. 识别
  job.state = 'transcribe';
  job.progress = 0;
  const base = path.join(dir, 'whisper');
  await sh(WHISPER, ['-m', MODEL, '-f', wav, '-l', lang || 'auto', '-t', String(Math.max(4, os.cpus().length - 2)), '-oj', '-of', base, '-pp'], (l) => {
    const m = l.match(/progress\s*=\s*(\d+)%/);
    if (m) job.progress = Number(m[1]) / 100;
  });
  const wj = JSON.parse(fs.readFileSync(`${base}.json`, 'utf8'));
  const segs = (wj.transcription || []).map((s) => ({
    start: s.offsets?.from ?? 0, end: s.offsets?.to ?? 0, text: String(s.text || '').trim(),
  })).filter((s) => s.text && s.end > s.start
    && !/^\s*[♪～~]+\s*$/.test(s.text) // 纯音乐符号
    && !/^\s*[(（[【][^)）\]】]*[)）\]】]\s*$/.test(s.text)); // 整行只是一个括号注释，比如（音乐）
  const srcLang = wj.result?.language || lang;

  // 3. 翻译成韩语（原文就是韩语就不用翻）
  job.state = 'translate';
  job.progress = 0;
  let cues = segs;
  if (srcLang !== 'ko') {
    const out = segs.map((s) => ({ ...s }));
    const size = 60;
    const batches = [];
    for (let i = 0; i < segs.length; i += size) batches.push(i);
    let done = 0;
    let next = 0;
    await Promise.all(Array.from({ length: 4 }, async () => {
      while (next < batches.length) {
        const i = batches[next++];
        const part = segs.slice(i, i + size);
        const ko = await translate(part.map((s) => s.text), LANG_NAME[srcLang] || '原文');
        ko.forEach((t, k) => { if (t) out[i + k].text = t; });
        job.progress = ++done / batches.length;
      }
    }));
    cues = out;
  }
  fs.writeFileSync(diskPath('aisub', id), JSON.stringify(cues));
  job.state = 'done';
  fs.rmSync(dir, { recursive: true, force: true });
}

function env() {
  const file = path.join(CACHE_DIR, '..', '.env.local');
  const e = {};
  try {
    for (const l of fs.readFileSync(file, 'utf8').split('\n')) {
      const m = l.match(/^([A-Z_]+)=(.*)$/);
      if (m) e[m[1]] = m[2].trim();
    }
  } catch {}
  return { key: process.env.OPENLUX_API_KEY || e.OPENLUX_API_KEY, base: process.env.OPENLUX_API_BASE || e.OPENLUX_API_BASE || 'https://api.openlux.ai/v1' };
}

async function translate(lines, from, attempt = 0) {
  const { key, base } = env();
  if (!key) throw new Error('没有配置 OPENLUX_API_KEY');
  const body = {
    model: LLM_MODEL, temperature: 0.2,
    messages: [
      { role: 'system', content: `你是影视字幕翻译。把用户给的${from}台词逐行翻成自然、口语化的韩语。每行格式是「序号<TAB>原文」，输出同样的「序号<TAB>译文」，行数和序号完全一致，不要合并或拆分，不要解释。` },
      { role: 'user', content: lines.map((t, i) => `${i + 1}\t${t.replace(/\s+/g, ' ')}`).join('\n') },
    ],
  };
  try {
    const r = await smartFetch(`${base}/chat/completions`, {
      method: 'POST', prefer: 'proxy', timeout: 90000,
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
    if (out.filter(Boolean).length < lines.length * 0.7 && attempt < 2) return translate(lines, from, attempt + 1);
    return out;
  } catch (e) {
    if (attempt < 2) return translate(lines, from, attempt + 1);
    throw e;
  }
}
