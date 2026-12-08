// 历史记录：存在 state/history.json（不进 git），换浏览器、清浏览器缓存都还在
import fs from 'node:fs';
import path from 'node:path';
import { ROOT } from './cache.js';

const FILE = path.join(ROOT, 'state', 'history.json');
const MAX = 300;

// 只收这些字段，字符串截短、数字必须是有限数
const STR = { key: 200, kind: 10, title: 200, ko: 200, year: 8, pic: 1000, href: 2000, line: 60 };
const NUM = ['ep', 'epNo', 'epTotal', 'nextNo', 't', 'd', 'at'];

function clean(item) {
  if (!item || typeof item !== 'object' || typeof item.key !== 'string' || !item.key) return null;
  const out = {};
  for (const [k, n] of Object.entries(STR)) if (item[k] != null) out[k] = String(item[k]).slice(0, n);
  for (const k of NUM) if (Number.isFinite(Number(item[k]))) out[k] = Number(item[k]);
  if (!out.at) out.at = Date.now();
  return out;
}

export function list() {
  try { return JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch { return []; }
}

function write(items) {
  fs.mkdirSync(path.dirname(FILE), { recursive: true });
  const tmp = `${FILE}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(items));
  fs.renameSync(tmp, FILE);
}

// 同一部片只留一条；时间更新的覆盖旧的
export function put(raw) {
  const item = clean(raw);
  if (!item) return false;
  const items = list();
  const old = items.find((x) => x.key === item.key);
  if (old && old.at > item.at) return true;
  const next = [item, ...items.filter((x) => x.key !== item.key)].sort((a, b) => b.at - a.at).slice(0, MAX);
  write(next);
  return true;
}

export function remove(key) {
  write(list().filter((x) => x.key !== key));
}

export function clear() {
  write([]);
}
