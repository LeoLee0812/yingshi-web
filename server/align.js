// 英文字幕自动对齐：国内片源和字幕库的版本常常对不上（DVD 版 / 电视版、片头剪法不同、去掉了广告），差几秒很常见
// 做法：在全片 25% 和 70% 处各截 60 秒音轨，whisper 识别成英文，再和字幕原文逐句比对，
// 由匹配上的句子求出「视频时间 = 字幕时间 × 比例 + 偏移」
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { CACHE_DIR, cached, sha1 } from './cache.js';
import { mediaPlaylist, fetchSeg, FFMPEG, WHISPER, MODEL } from './aisub.js';

const WIN = 60;
const HOUR = 3600e3;

function run(bin, args) {
  return new Promise((resolve, reject) => {
    const p = spawn(bin, args, { stdio: ['ignore', 'ignore', 'pipe'] });
    let err = '';
    p.stderr.on('data', (d) => { err += d; });
    p.on('error', reject);
    p.on('close', (c) => (c === 0 ? resolve() : reject(new Error(`${path.basename(bin)} 退出码 ${c}：${err.slice(-300)}`))));
  });
}

// 截 [s, s+60) 的音轨成 16k 单声道 wav，返回识别出的句子（时间是视频里的绝对秒数）
async function hear(pl, s, dir) {
  const segs = pl.segs.filter((x) => x.start < s + WIN && x.start + x.dur > s);
  if (!segs.length) return [];
  const bufs = await Promise.all(segs.map((x) => fetchSeg(x.url)));
  const ts = path.join(dir, `${s}.ts`);
  const wav = path.join(dir, `${s}.wav`);
  fs.writeFileSync(ts, Buffer.concat(bufs));
  const off = Math.max(0, s - segs[0].start);
  await run(FFMPEG, ['-y', '-nostdin', '-loglevel', 'error', '-i', ts, '-vn', '-ac', '1', '-ar', '16000',
    '-af', `asetpts=N/SR/TB,atrim=start=${off.toFixed(3)}:duration=${WIN},asetpts=N/SR/TB`, '-c:a', 'pcm_s16le', wav]);
  const base = wav.replace(/\.wav$/, '');
  await run(WHISPER, ['-m', MODEL, '-f', wav, '-l', 'en', '-t', String(Math.max(4, os.cpus().length - 2)), '-bs', '1', '-bo', '1', '-oj', '-of', base, '-np']);
  const wj = JSON.parse(fs.readFileSync(`${base}.json`, 'utf8'));
  return (wj.transcription || []).map((x) => ({
    t: s + (x.offsets?.from ?? 0) / 1000, text: String(x.text || '').trim(),
  })).filter((x) => x.text);
}

const words = (s) => String(s).toLowerCase().replace(/[^a-z0-9' ]+/g, ' ').split(/\s+/).filter((w) => w.length > 1);

// 识别句和字幕句按词重合度配对，返回 [字幕秒, 视频秒]
function pairs(heard, cues) {
  const out = [];
  for (const h of heard) {
    const hw = new Set(words(h.text));
    if (hw.size < 3) continue;
    let best = null;
    for (const c of cues) {
      const cs = c.start / 1000;
      if (Math.abs(cs - h.t) > 120) continue;
      const cw = words(c.text);
      if (cw.length < 3) continue;
      const hit = cw.filter((w) => hw.has(w)).length;
      const score = hit / Math.max(cw.length, Math.min(hw.size, cw.length * 2));
      if (!best || score > best.score) best = { score, cs };
    }
    // whisper 的一段常常合并了好几句字幕：只取开头对得上的
    if (best && best.score >= 0.6) out.push([best.cs, h.t]);
  }
  return out;
}

const median = (a) => { const b = a.slice().sort((x, y) => x - y); return b.length ? b[b.length >> 1] : 0; };

// 返回 { ok, scale, offset(毫秒), n }
export function align({ url, cues, key }) {
  return cached('align', sha1(`${url}|${key}`), 30 * 24 * HOUR, async () => {
    const pl = await mediaPlaylist(url);
    if (pl.enc || !pl.segs.length) return { ok: false, reason: 'unsupported' };
    const dir = path.join(CACHE_DIR, 'align-work', sha1(url));
    fs.mkdirSync(dir, { recursive: true });
    try {
      const marks = [Math.max(60, pl.total * 0.25), pl.total * 0.7].map((x) => Math.floor(x));
      const groups = [];
      for (const s of marks) groups.push(pairs(await hear(pl, s, dir).catch(() => []), cues));
      const all = groups.flat();
      if (all.length < 3) return { ok: false, reason: 'no-match', n: all.length };
      // 先各段取偏移中位数；两段偏移差得多说明还有速度差，再求比例
      const offs = groups.filter((g) => g.length >= 2).map((g) => ({ x: median(g.map((p) => p[0])), d: median(g.map((p) => p[1] - p[0])) }));
      let scale = 1;
      let offset = median(all.map((p) => p[1] - p[0]));
      if (offs.length === 2 && Math.abs(offs[1].d - offs[0].d) > 1.5 && offs[1].x > offs[0].x) {
        const k = 1 + (offs[1].d - offs[0].d) / (offs[1].x - offs[0].x);
        if (k > 0.9 && k < 1.1) {
          scale = k;
          offset = median(all.map((p) => p[1] - p[0] * k));
        }
      }
      return { ok: true, scale, offset: Math.round(offset * 1000), n: all.length };
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });
}
