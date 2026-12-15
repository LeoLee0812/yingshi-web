// 喊片名搜索：投影仪上在搜索框按 OK → Mac 麦克风开始收音 → 说完停顿一下自动结束
// → 本地 whisper（模型常驻的 whisper-server）识别中文 / 韩文 → 推给电视填进搜索框
// 状态通过 remote.js 的推送通道发给电视：listening → thinking → done(text) / error
import fs from 'node:fs';
import path from 'node:path';
import { spawn, execFile } from 'node:child_process';
import { CACHE_DIR } from './cache.js';
import { MODEL, FFMPEG } from './aisub.js';

const WHISPER_SERVER = process.env.WHISPER_SERVER_BIN || '/opt/homebrew/bin/whisper-server';
const WS_PORT = Number(process.env.WHISPER_SERVER_PORT || 5298);
const RATE = 16000;
// 录音助手（mac-mic/build.sh 编出来的 .app）
const MIC_APP = process.env.YS_MIC_APP || path.join(path.dirname(CACHE_DIR), 'mac-mic/out/YingshiMic.app');
function readStatus(f) {
  try {
    const s = fs.readFileSync(f, 'utf8');
    if (s.startsWith('denied') || s.startsWith('error')) return { denied: true };
    const m = s.match(/pid (\d+)/);
    return m ? { pid: Number(m[1]) } : {};
  } catch { return {}; }
}
const FRAME = RATE / 10; // 100ms 一帧（采样数）

// whisper 在没人说话时常见的幻觉句
const JUNK = /^(谢谢观看|謝謝觀看|感谢观看|字幕|请不吝点赞|감사합니다|시청해 주셔서 감사합니다|thank you\.?|thanks for watching|gracias\.?|ご視聴ありがとうございました)[。.!！ ]*$/i;

let notify = () => {};
export function onVoice(fn) { notify = fn; }

// ---------- whisper-server：第一次用时拉起来，15 分钟没用就关掉省电 ----------
let ws = null;
let wsIdle = 0;
async function whisperUp() {
  clearTimeout(wsIdle);
  wsIdle = setTimeout(() => { ws?.kill(); ws = null; }, 15 * 60e3);
  if (ws && await alive()) return;
  if (!ws) {
    // 实测：M4 上缩小音频窗口到 1024 兼顾速度和韩文准确度；语言自动判断（中文 / 韩文都行）
    ws = spawn(WHISPER_SERVER, ['-m', MODEL, '--host', '127.0.0.1', '--port', String(WS_PORT), '-l', 'auto',
      '-t', '4', '-ac', '1024', '-bs', '1', '-bo', '1', '-nt'], { stdio: 'ignore' });
    ws.on('exit', () => { ws = null; });
  }
  for (let i = 0; i < 60; i++) { if (await alive()) return; await new Promise((r) => setTimeout(r, 500)); }
  throw new Error('whisper-server 没起来');
}
async function alive() {
  try { const r = await fetch(`http://127.0.0.1:${WS_PORT}/`, { signal: AbortSignal.timeout(800) }); return r.ok; } catch { return false; }
}

// ---------- 麦克风：优先 Mac 自带的，避开 Zoom 虚拟声卡和 iPhone 连续互通 ----------
function pickMic() {
  if (process.env.YS_MIC) return Promise.resolve(process.env.YS_MIC);
  return new Promise((resolve) => {
    execFile(FFMPEG, ['-hide_banner', '-f', 'avfoundation', '-list_devices', 'true', '-i', ''], (e, out, err) => {
      const lines = String(err).split('\n');
      const i = lines.findIndex((l) => /audio devices/.test(l));
      const devs = lines.slice(i + 1).map((l) => (l.match(/\[(\d+)\] (.+)$/) || [])[2]).filter(Boolean);
      const mac = devs.find((d) => /MacBook|Built-in|内建|麦克风|Microphone/i.test(d) && !/iPhone|Zoom/i.test(d));
      resolve(mac || 'default');
    });
  });
}

function wav(pcm) {
  const h = Buffer.alloc(44);
  h.write('RIFF', 0); h.writeUInt32LE(36 + pcm.length, 4); h.write('WAVE', 8); h.write('fmt ', 12);
  h.writeUInt32LE(16, 16); h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22); h.writeUInt32LE(RATE, 24);
  h.writeUInt32LE(RATE * 2, 28); h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34); h.write('data', 36); h.writeUInt32LE(pcm.length, 40);
  return Buffer.concat([h, pcm]);
}

// ---------- 一次收音 ----------
let cur = null;

// 录音进程是麦克风小应用拉起来的 ffmpeg，服务重启时不会跟着退出，曾经连录 3 天写满 6GB。
// 所以：服务启动时、每次开录前都把残留的录音进程杀掉；每次录音最多 20 秒，到点不管怎样都关掉。
function killStrayRecorders() {
  execFile('/usr/bin/pkill', ['-f', 'voice\\.pcm'], () => {});
}
killStrayRecorders();

export async function start() {
  if (cur) return { state: 'listening' };
  killStrayRecorders();
  const job = (cur = { pcm: [], levels: [], speechAt: -1, lastLoud: -1, done: false, ff: null });
  job.cap = setTimeout(() => { if (!job.done) stop(); killStrayRecorders(); setTimeout(() => fs.rmSync(path.join(CACHE_DIR, 'voice.pcm'), { force: true }), 1000); }, 20000);
  notify({ voice: 'listening' });
  whisperUp().catch(() => {}); // 边录边把模型热起来
  const mic = await pickMic();
  if (job.done) return { state: 'cancelled' };
  // 由 영화관 마이크 小应用代为录音（它有麦克风权限），录到的 PCM 写进文件，这里每 100ms 读一次新增部分
  const pcmFile = path.join(CACHE_DIR, 'voice.pcm');
  const statusFile = path.join(CACHE_DIR, 'voice.status');
  fs.rmSync(pcmFile, { force: true });
  fs.rmSync(statusFile, { force: true });
  execFile('open', ['-n', '-g', '-a', MIC_APP, '--args', FFMPEG, mic, pcmFile, statusFile], (e) => { if (e) fail(job, 'mic'); });
  let off = 0;
  let rest = Buffer.alloc(0);
  const t0 = Date.now();
  job.ff = { kill: () => { clearInterval(job.poll); const st = readStatus(statusFile); if (st.pid) try { process.kill(st.pid, 'SIGTERM'); } catch {} } };
  job.poll = setInterval(() => {
    if (job.done) { clearInterval(job.poll); return; }
    const st = readStatus(statusFile);
    if (st.denied) { console.log('[voice] 麦克风没授权'); fail(job, 'mic'); return; }
    // 第一次要等用户在 Mac 上点「允许」，多给点时间
    if (!st.pid && Date.now() - t0 > 30000) { console.log('[voice] 录音助手没起来'); fail(job, 'mic'); return; }
    let size = 0;
    try { size = fs.statSync(pcmFile).size; } catch { return; }
    if (size <= off) return;
    const fd = fs.openSync(pcmFile, 'r');
    const buf = Buffer.alloc(size - off);
    fs.readSync(fd, buf, 0, buf.length, off);
    fs.closeSync(fd);
    off = size;
    rest = Buffer.concat([rest, buf]);
    while (rest.length >= FRAME * 2 && !job.done) {
      const fr = rest.subarray(0, FRAME * 2);
      rest = rest.subarray(FRAME * 2);
      job.pcm.push(Buffer.from(fr));
      let sum = 0;
      for (let i = 0; i < FRAME; i++) { const v = fr.readInt16LE(i * 2); sum += v * v; }
      const rms = Math.sqrt(sum / FRAME);
      job.levels.push(rms);
      tick(job, rms);
    }
  }, 100);
  return { state: 'listening' };
}

// 简单的音量判断：前 0.3 秒当底噪，比底噪响很多就算开口；开口后静了 0.9 秒算说完
function tick(job, rms) {
  const n = job.levels.length;
  const noise = job.levels.slice(0, 3).reduce((a, b) => a + b, 0) / Math.min(3, n) || 200;
  const loud = n > 3 && rms > Math.max(500, noise * 2.5);
  if (loud) { if (job.speechAt < 0) job.speechAt = n; job.lastLoud = n; }
  if (job.speechAt < 0 && n >= 80) return stop(); // 8 秒都没人说话
  if (job.speechAt >= 0 && n - job.lastLoud >= 9 && job.lastLoud - job.speechAt >= 2) return stop();
  if (n >= 120) return stop(); // 最长 12 秒
}

function fail(job, reason) {
  if (job.done) return;
  job.done = true;
  job.ff?.kill('SIGKILL');
  killStrayRecorders();
  if (cur === job) cur = null;
  notify({ voice: 'error', reason });
}

export function cancel() {
  const job = cur;
  if (!job) return;
  job.done = true;
  job.ff?.kill('SIGKILL');
  cur = null;
  notify({ voice: 'off' });
}

// 停止收音并识别（说完自动调用，或者电视上提前按了 OK）
export async function stop() {
  const job = cur;
  if (!job || job.done) return;
  job.done = true;
  cur = null;
  job.ff?.kill('SIGKILL');
  killStrayRecorders();
  setTimeout(() => fs.rmSync(path.join(CACHE_DIR, 'voice.pcm'), { force: true }), 1000);
  console.log(`[voice] 结束 帧数=${job.pcm.length} 开口=${job.speechAt} 最后出声=${job.lastLoud} 音量=${job.levels.slice(0, 40).map((x) => Math.round(x)).join(',')}`);
  if (job.speechAt < 0) { notify({ voice: 'done', text: '' }); return; }
  notify({ voice: 'thinking' });
  // 从开口前 0.3 秒截到最后一次出声后 0.4 秒
  const a = Math.max(0, job.speechAt - 4);
  const b = Math.min(job.pcm.length, job.lastLoud + 5);
  const file = path.join(CACHE_DIR, 'voice.wav');
  fs.writeFileSync(file, wav(Buffer.concat(job.pcm.slice(a, b))));
  try {
    await whisperUp();
    const fd = new FormData();
    fd.append('file', new Blob([fs.readFileSync(file)], { type: 'audio/wav' }), 'voice.wav');
    fd.append('response_format', 'json');
    const r = await fetch(`http://127.0.0.1:${WS_PORT}/inference`, { method: 'POST', body: fd, signal: AbortSignal.timeout(30000) });
    const j = await r.json();
    let text = String(j.text || '').replace(/\s+/g, ' ').trim().replace(/[。.!！?？,，、]+$/g, '').trim();
    if (JUNK.test(text)) text = '';
    notify({ voice: 'done', text });
  } catch (e) {
    notify({ voice: 'error', reason: 'asr' });
  }
}

export const listening = () => !!cur;
