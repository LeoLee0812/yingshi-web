// 电视和输入页之间的推送通道（SSE）
// - 电视端（role=tv）：收「搜索框文字 / 搜这个 / 前端版本」
// - 输入页（role=remote，手机打开 /remote）：输入片名推给电视
// - 前端版本：web/ 下文件一改就推新版本号，电视自己刷新（遥控器没有菜单键也能热更新）
import fs from 'node:fs';
import path from 'node:path';
import { ROOT } from './cache.js';

const clients = { tv: new Set(), remote: new Set() };
const WEB = path.join(ROOT, 'web');

function webVersion() {
  let v = 0;
  for (const f of fs.readdirSync(WEB)) v = Math.max(v, fs.statSync(path.join(WEB, f)).mtimeMs);
  return String(Math.round(v));
}
let version = webVersion();
let verTimer = 0;
try {
  fs.watch(WEB, () => {
    clearTimeout(verTimer);
    verTimer = setTimeout(() => {
      const v = webVersion();
      if (v !== version) { version = v; push('tv', { v }); }
    }, 800);
  });
} catch {}

function push(role, msg) {
  const data = `data: ${JSON.stringify(msg)}\n\n`;
  for (const c of clients[role]) c.write(data);
  return clients[role].size;
}

export function events(req, res, role) {
  const set = clients[role === 'remote' ? 'remote' : 'tv'];
  res.writeHead(200, {
    'content-type': 'text/event-stream; charset=utf-8',
    'cache-control': 'no-store',
    connection: 'keep-alive',
  });
  res.write('retry: 3000\n\n');
  if (set === clients.tv) res.write(`data: ${JSON.stringify({ v: version })}\n\n`);
  set.add(res);
  // 隔一会儿发个心跳，免得热点 / 路由把空闲连接掐掉
  const beat = setInterval(() => res.write(': ping\n\n'), 25000);
  req.on('close', () => { clearInterval(beat); set.delete(res); });
}

// 输入页（手机 /remote）发来的片名：电视直接跳搜索
export function input(text) {
  return push('tv', { q: text });
}

// 推给电视（语音搜索的状态等）
export const toTv = (msg) => push('tv', msg);
