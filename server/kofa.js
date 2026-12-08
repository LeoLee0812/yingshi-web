// 韩国影像资料院官方 YouTube 频道的经典韩国电影片单（scripts/build_kofa.py 生成）
import fs from 'node:fs';
import path from 'node:path';
import { ROOT } from './cache.js';

let films = [];
try { films = JSON.parse(fs.readFileSync(path.join(ROOT, 'data/kofa.json'), 'utf8')); } catch {}

const thumb = (id) => `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
const view = (f) => ({ yt: f.id, title: f.ko || f.en, en: f.en, year: f.year, min: f.min, uhd: f.uhd, koSub: !!f.koSub, cover: thumb(f.id) });

export const kofaRow = (n = 40) => films.filter((f) => !f.adult).slice(0, n).map(view);
export const kofaGet = (id) => { const f = films.find((x) => x.id === id); return f ? view(f) : null; };
export function kofaSearch(q) {
  const s = q.trim().toLowerCase().replace(/\s+/g, '');
  if (!s) return [];
  return films.filter((f) => `${f.ko}${f.en}`.toLowerCase().replace(/\s+/g, '').includes(s)).slice(0, 24).map(view);
}
