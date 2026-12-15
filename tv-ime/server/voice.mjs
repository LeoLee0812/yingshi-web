// 韩语键盘的语音识别服务：投影仪把遥控器录到的声音发过来 → 本机 whisper 识别 → 回文字
// 和影视站（5299）分开跑，重启它不会打断正在看的片子；录音只在内存里过一遍，不落盘、不写日志
// GET /ping 给投影仪找电脑用；POST /asr?lang=ko|en|zh|auto，正文是 16kHz 单声道 PCM16
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';

const PORT = Number(process.env.PORT || 5297);
const WS_PORT = Number(process.env.WHISPER_SERVER_PORT || 5296);
const WHISPER = process.env.WHISPER_SERVER_BIN || '/opt/homebrew/bin/whisper-server';
const MODEL = process.env.WHISPER_MODEL || path.join(os.homedir(), '.cache/whisper-cpp/ggml-large-v3-turbo-q5_0.bin');
const RATE = 16000;
const MAX = RATE * 2 * 20; // 最多 20 秒
const LANGS = new Set(['ko', 'en', 'zh', 'auto']);
const PRIVATE_IP = /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|::1$|fe80:|f[cd][0-9a-f]{2}:)/i;
// whisper 在没人说话时常见的幻觉句
const JUNK = /^(谢谢观看|謝謝觀看|感谢观看|字幕.*|请不吝点赞.*|감사합니다|고맙습니다|시청해 ?주셔서 감사합니다|구독과 좋아요.*|MBC 뉴스.*|자막.*|thank you|thanks for watching|you)$/i;

// ---------- whisper-server：第一次用时拉起来，15 分钟没用就关掉省内存 ----------
let ws = null;
let idle = 0;
let starting = null;
async function alive() {
  try { return (await fetch(`http://127.0.0.1:${WS_PORT}/`, { signal: AbortSignal.timeout(800) })).ok; } catch { return false; }
}
function up() {
  clearTimeout(idle);
  idle = setTimeout(() => ws?.kill(), 15 * 60e3);
  starting ||= (async () => {
    if (ws && await alive()) return;
    if (!ws) {
      const p = spawn(WHISPER, ['-m', MODEL, '--host', '127.0.0.1', '--port', String(WS_PORT), '-l', 'ko',
        '-t', '4', '-ac', '1024', '-bs', '1', '-bo', '1', '-nt'], { stdio: 'ignore' });
      p.on('error', (e) => { console.log('[voice] whisper 起不来：', e.message); if (ws === p) ws = null; });
      p.on('exit', () => { if (ws === p) ws = null; });
      ws = p;
    }
    for (let i = 0; i < 60; i++) {
      if (!ws) break;
      if (await alive()) return;
      await new Promise((r) => setTimeout(r, 250));
    }
    throw new Error('whisper-server 没起来');
  })().finally(() => { starting = null; });
  return starting;
}

/** 去掉直流偏移，声音太小就放大（最多 20 倍），再包上 wav 头 */
function toWav(pcm) {
  const n = pcm.length >> 1;
  let sum = 0;
  for (let i = 0; i < n; i++) sum += pcm.readInt16LE(i * 2);
  const dc = sum / n;
  let peak = 1;
  for (let i = 0; i < n; i++) peak = Math.max(peak, Math.abs(pcm.readInt16LE(i * 2) - dc));
  const gain = Math.min(20, Math.max(1, 22000 / peak));
  const out = Buffer.alloc(44 + n * 2);
  out.write('RIFF', 0); out.writeUInt32LE(36 + n * 2, 4); out.write('WAVEfmt ', 8);
  out.writeUInt32LE(16, 16); out.writeUInt16LE(1, 20); out.writeUInt16LE(1, 22); out.writeUInt32LE(RATE, 24);
  out.writeUInt32LE(RATE * 2, 28); out.writeUInt16LE(2, 32); out.writeUInt16LE(16, 34);
  out.write('data', 36); out.writeUInt32LE(n * 2, 40);
  for (let i = 0; i < n; i++) {
    const v = Math.round((pcm.readInt16LE(i * 2) - dc) * gain);
    out.writeInt16LE(Math.max(-32768, Math.min(32767, v)), 44 + i * 2);
  }
  return { wav: out, peak: Math.round(peak) };
}

async function recognize(pcm, lang) {
  const { wav, peak } = toWav(pcm);
  if (peak < 20) return { text: '', peak }; // 全是静音：麦克风没真正打开
  await up();
  const fd = new FormData();
  fd.append('file', new Blob([wav], { type: 'audio/wav' }), 'a.wav');
  fd.append('response_format', 'json');
  fd.append('language', lang);
  const r = await fetch(`http://127.0.0.1:${WS_PORT}/inference`, { method: 'POST', body: fd, signal: AbortSignal.timeout(30000) });
  const j = await r.json();
  if (!r.ok || j.error) throw new Error(j.error || `whisper ${r.status}`);
  const text = String(j.text || '').replace(/[\[(（][^\])）]*[\])）]/g, '').replace(/\s+/g, ' ').trim()
    .replace(/[。.!！,，、]+$/g, '').trim();
  return { text: JUNK.test(text) ? '' : text, peak };
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const parts = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > MAX) { reject(Object.assign(new Error('too long'), { code: 413 })); return; }
      parts.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(parts)));
    req.on('error', reject);
  });
}

http.createServer(async (req, res) => {
  const send = (code, obj) => {
    const b = Buffer.from(JSON.stringify(obj));
    res.writeHead(code, { 'content-type': 'application/json; charset=utf-8', 'content-length': b.length });
    res.end(b);
  };
  const ip = String(req.socket.remoteAddress || '').replace(/^::ffff:/, '');
  if (!PRIVATE_IP.test(ip)) return req.socket.destroy();
  const u = new URL(req.url, 'http://x');
  try {
    if (req.method === 'GET' && u.pathname === '/ping') return send(200, { app: 'hangul-voice' });
    // 投影仪一按麦克风键就先来这里，边录边把模型热起来
    if (req.method === 'POST' && u.pathname === '/warm') { up().catch(() => {}); return send(200, { ok: true }); }
    if (req.method === 'POST' && u.pathname === '/asr') {
      const lang = LANGS.has(u.searchParams.get('lang')) ? u.searchParams.get('lang') : 'ko';
      const pcm = await readBody(req);
      if (pcm.length < RATE / 2) return send(200, { text: '' });
      const t = Date.now();
      const { text, peak } = await recognize(pcm, lang);
      console.log(`[voice] ${new Date().toLocaleString('zh-CN')} ${ip} ${lang} ${(pcm.length / RATE / 2).toFixed(1)}秒 峰值${peak} 用时${Date.now() - t}ms ${text ? text.length + '字' : '没听清'}`);
      return send(200, { text });
    }
    send(404, { error: 'not found' });
  } catch (e) {
    console.log('[voice] 出错：', e.message);
    if (!res.headersSent) send(e.code === 413 ? 413 : 500, { error: 'asr' });
  }
}).listen(PORT, process.env.HOST || '0.0.0.0', () => console.log(`[voice] 监听 ${PORT}`));

for (const s of ['SIGTERM', 'SIGINT']) process.on(s, () => { ws?.kill(); process.exit(0); });
