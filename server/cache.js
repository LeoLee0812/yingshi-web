// 缓存：内存里放短期结果（同一请求并发只打一次上游），磁盘里放豆瓣详情、番剧映射这类不常变的数据
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

export const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
export const CACHE_DIR = path.join(ROOT, '.cache');
fs.mkdirSync(CACHE_DIR, { recursive: true });

export const sha1 = (s) => crypto.createHash('sha1').update(String(s)).digest('hex');

const mem = new Map();
export function memo(key, ttl, fn) {
  const now = Date.now();
  const hit = mem.get(key);
  if (hit && hit.exp > now) return hit.p;
  const p = Promise.resolve().then(fn);
  mem.set(key, { exp: now + ttl, p });
  // 失败的结果不缓存
  p.catch(() => { if (mem.get(key)?.p === p) mem.delete(key); });
  if (mem.size > 4000) {
    let i = 0;
    for (const k of mem.keys()) { mem.delete(k); if (++i >= 800) break; }
  }
  return p;
}

export function diskPath(ns, key, ext = '.json') {
  const dir = path.join(CACHE_DIR, ns);
  fs.mkdirSync(dir, { recursive: true });
  return path.join(dir, sha1(key) + ext);
}

// 磁盘 JSON 缓存；fn 返回 null/undefined 时不落盘
export async function diskMemo(ns, key, ttl, fn) {
  const file = diskPath(ns, key);
  try {
    const st = fs.statSync(file);
    if (Date.now() - st.mtimeMs < ttl) return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {}
  const v = await fn();
  if (v !== undefined && v !== null) fs.writeFileSync(file, JSON.stringify(v));
  return v;
}

// 内存 + 磁盘两级
export const cached = (ns, key, ttl, fn) => memo(`${ns}:${key}`, Math.min(ttl, 3600e3), () => diskMemo(ns, key, ttl, fn));
