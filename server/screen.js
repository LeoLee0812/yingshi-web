// 网页里看投影仪的实时画面并遥控（/screen）
// 有人打开网页才用 adb 把 tv-screen 那个小程序跑起来，最后一个人关掉就停，平时不占投影仪
// 画面：/api/screen/stream 一直往下流，一条 = [1 字节类型][4 字节长度][内容]，类型 0 心跳、1 JPEG、2 状态文字、3 画面四个角在哪（梯形校正会把画面掰歪，网页照着掰正）
// 操作：POST /api/screen/input
// 局域网里谁都能打开这个地址，桌面上又有私人照片，所以要口令：存在 .cache/screen.json，一台设备输一次，本机不用
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawn, execFile } from 'node:child_process';
import { ROOT, CACHE_DIR } from './cache.js';

const JAR = path.join(ROOT, 'tv-screen/out/screen.jar');
const FAR = '/data/local/tmp/leo-screen.jar';
const SIZES = { fast: [1120, 60], sharp: [1440, 72] };
// 遥控器上各个键的扫描码
const KEYS = { up: 103, down: 108, left: 105, right: 106, ok: 28, back: 158, home: 102, menu: 139, volup: 115, voldown: 114, mute: 113 };

// ---------- 口令 ----------

const SECRET = path.join(CACHE_DIR, 'screen.json');
function secret() {
  try { const s = JSON.parse(fs.readFileSync(SECRET, 'utf8')); if (s.code && s.token) return s; } catch {}
  const s = { code: String(crypto.randomInt(100000, 1000000)), token: crypto.randomBytes(24).toString('hex') };
  fs.mkdirSync(CACHE_DIR, { recursive: true });
  fs.writeFileSync(SECRET, JSON.stringify(s), { mode: 0o600 });
  return s;
}
const same = (a, b) => { const x = Buffer.from(String(a)), y = Buffer.from(String(b)); return x.length === y.length && crypto.timingSafeEqual(x, y); };
const local = (req) => ['127.0.0.1', '::1'].includes(String(req.socket.remoteAddress).replace(/^::ffff:/, '')) && /^(localhost|127\.0\.0\.1)(:\d+)?$/.test(req.headers.host || '');
export function allowed(req) {
  if (local(req)) return true;
  const m = /(?:^|;\s*)ys_screen=([0-9a-f]+)/.exec(req.headers.cookie || '');
  return !!m && same(m[1], secret().token);
}
// 别的网站不能借着浏览器往这儿发操作
export const ownPage = (req) => { try { return new URL(req.headers.origin).host === req.headers.host; } catch { return false; } };

let wrong = 0, lockedTill = 0;
export function login(code) {
  if (Date.now() < lockedTill) return { error: 'wait' };
  if (same(String(code || '').trim(), secret().code)) { wrong = 0; return { cookie: `ys_screen=${secret().token}; Path=/; Max-Age=31536000; HttpOnly; SameSite=Strict` }; }
  if (++wrong >= 8) { wrong = 0; lockedTill = Date.now() + 5 * 60e3; }
  return { error: 'wrong' };
}

// ---------- 投影仪那头 ----------

const run = (args, ms = 8000) => new Promise((ok, no) => execFile('adb', args, { timeout: ms }, (e, out) => (e ? no(e) : ok(String(out)))));

/** 找到自己那台投影仪：上次的地址先试，不行就看 adb 里连着的 */
async function find() {
  let ip = '';
  try { ip = JSON.parse(fs.readFileSync(path.join(ROOT, 'state/tv.json'), 'utf8')).ip || ''; } catch {}
  let mine = '';
  try { mine = fs.readFileSync(path.join(CACHE_DIR, 'home/serial'), 'utf8').trim(); } catch {}
  const check = async (d) => { const s = (await run(['-s', d, 'shell', 'getprop', 'ro.serialno'], 4000)).trim(); return !mine || s === mine; };
  if (ip) {
    const d = `${ip}:5555`;
    try { if (await check(d)) return d; } catch {}
    try { await run(['disconnect', d], 3000); } catch {}
    try { await run(['connect', d], 5000); if (await check(d)) return d; } catch {}
  }
  const list = (await run(['devices', '-l'], 4000)).split('\n').filter((l) => /\bdevice\b.*model:spiderman/.test(l)).map((l) => l.split(/\s+/)[0]);
  for (const d of list) try { if (await check(d)) return d; } catch {}
  throw new Error('offline');
}

const viewers = new Set();
let child = null, starting = false, last = null, shape = null, state = 'connecting', retry = 0, stopTimer = 0, size = 'fast';

function pack(type, body) {
  const b = Buffer.isBuffer(body) ? body : Buffer.from(body || '');
  const h = Buffer.alloc(5);
  h[0] = type;
  h.writeUInt32BE(b.length, 1);
  return Buffer.concat([h, b]);
}

/** 上一帧还没发完就先记着最新的，发完了直接跳到最新，不排队 */
function give(v, frame) {
  if (v.busy) { v.next = frame; return; }
  v.busy = true;
  v.res.write(frame, () => { v.busy = false; const n = v.next; v.next = null; if (n) give(v, n); });
}

function say(s) { state = s; for (const v of viewers) v.res.write(pack(2, s)); }

async function start() {
  if (child || starting || !viewers.size) return;
  starting = true;
  clearTimeout(retry);
  try {
    if (!fs.existsSync(JAR)) throw new Error('nojar');
    const d = await find();
    await run(['-s', d, 'push', JAR, FAR], 15000);
    if (!viewers.size) return;
    const [w, q] = SIZES[size];
    const c = spawn('adb', ['-s', d, 'shell', '-T', `CLASSPATH=${FAR} exec app_process / site.leolee.screen.Main ${w} ${q}`]);
    child = c;
    let parts = [], have = 0, need = -1;
    c.stdout.on('data', (b) => {
      parts.push(b);
      have += b.length;
      while (have >= (need < 0 ? 4 : need)) {
        const all = parts.length > 1 ? Buffer.concat(parts) : parts[0];
        const n = need < 0 ? 4 : need, head = all.subarray(0, n);
        parts = [all.subarray(n)];
        have -= n;
        if (need < 0) {
          need = head.readUInt32BE(0);
          if (need > 4e6) { c.kill(); return; } // 对不上了，重来
          continue;
        }
        need = -1;
        if (head[0] === 0x7b) { shape = pack(3, head); last = null; for (const v of viewers) { v.next = null; v.res.write(shape); } continue; }
        last = pack(1, head);
        if (state !== 'live') say('live');
        for (const v of viewers) give(v, last);
        c.stdin.write('a\n');
      }
    });
    c.stderr.on('data', (b) => console.log('投屏：' + String(b).trim()));
    c.stdin.on('error', () => {});
    c.on('error', () => {});
    c.on('close', () => { if (child === c) { child = null; again(); } });
  } catch (e) {
    console.log('投屏没起来：' + (e?.message || e));
    if (e?.message === 'nojar') say('nojar'); else again();
  } finally { starting = false; }
}

function again() {
  if (!viewers.size) return;
  say('offline');
  clearTimeout(retry);
  retry = setTimeout(start, 3000);
}

function stop() { const c = child; child = null; last = shape = null; state = 'connecting'; clearTimeout(retry); if (c) { c.stdin.end(); setTimeout(() => c.kill(), 1500); } }

// 投影仪掉线时 adb 会一直干等，所以有人看着就每 5 秒问一声，两次没应就断开重连
let missed = 0;
setInterval(() => {
  for (const v of viewers) v.res.write(pack(0));
  const c = child;
  if (!c || !viewers.size) { missed = 0; return; }
  const d = c.spawnargs[2];
  run(['-s', d, 'shell', 'true'], 4000).then(() => { missed = 0; }, () => { if (child === c && ++missed >= 2) { missed = 0; c.kill(); run(['disconnect', d], 3000).catch(() => {}); } });
}, 5000).unref();

export function stream(req, res, want) {
  res.writeHead(200, { 'content-type': 'application/octet-stream', 'cache-control': 'no-store', 'x-accel-buffering': 'no' });
  res.socket.setNoDelay(true);
  const v = { res, busy: false, next: null };
  viewers.add(v);
  clearTimeout(stopTimer);
  if (SIZES[want] && want !== size) { size = want; if (child) stop(); }
  res.write(pack(2, state));
  if (shape) res.write(shape);
  if (last) give(v, last);
  start();
  res.on('close', () => {
    viewers.delete(v);
    if (!viewers.size) { clearTimeout(stopTimer); stopTimer = setTimeout(() => { if (!viewers.size) stop(); }, 4000); } // 刷新页面不用重来
  });
}

const unit = (n) => Math.max(0, Math.min(1, Number(n) || 0)).toFixed(4);
const held = {};
/** 一次可以带几条，按顺序办 */
export function act(list) {
  if (!child || state !== 'live') return false;
  let s = '';
  const press = (k, down) => {
    s += `k ${KEYS[k]} ${down ? 1 : 0}\n`;
    clearTimeout(held[k]);
    // 手机突然断网，松开那一下就到不了，最多按 8 秒自己松
    if (down) { const c = child; held[k] = setTimeout(() => { if (child === c) c.stdin.write(`k ${KEYS[k]} 0\n`); }, 8000); }
  };
  for (const o of Array.isArray(list) ? list.slice(0, 60) : []) {
    if (o.k && Object.hasOwn(KEYS, o.k)) press(o.k, !!o.down);
    else if (/^[dmu]$/.test(o.t)) s += `t ${o.t} ${unit(o.x)} ${unit(o.y)}\n`;
    else if (typeof o.s === 'string' && o.s) s += `s ${Buffer.from(o.s.slice(0, 500)).toString('base64')}\n`;
  }
  if (s) child.stdin.write(s);
  return true;
}
