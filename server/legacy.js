// 电视端降级脚本：用 esbuild 把 web/app.js（连同 i18n.js）打成一个 IIFE，语法降到 Chrome 61，
// 给投影仪、电视里不更新的旧版 WebView 用。源文件改了会自动重新打包
import fs from 'node:fs';
import path from 'node:path';
import { ROOT } from './cache.js';

const ENTRY = path.join(ROOT, 'web/app.js');
const DEPS = [ENTRY, path.join(ROOT, 'web/i18n.js'), path.join(ROOT, 'web/player.js')];
let cached = null;

export async function buildLegacy() {
  const stamp = DEPS.map((f) => fs.statSync(f).mtimeMs).join(',');
  if (cached?.stamp === stamp) return cached.code;
  const { build } = await import('esbuild');
  const r = await build({
    entryPoints: [ENTRY], bundle: true, write: false, format: 'iife', target: ['chrome61'],
    minify: true, legalComments: 'none', charset: 'utf8',
  });
  cached = { stamp, code: r.outputFiles[0].text };
  return cached.code;
}

// hls.js 播放库同样降到 Chrome 61（投影仪实测内核是 Chrome 66，原版里有它不认的新语法）
let hlsCached = null;
export async function buildLegacyHls() {
  if (hlsCached) return hlsCached;
  const { transform } = await import('esbuild');
  const src = fs.readFileSync(path.join(ROOT, 'node_modules/hls.js/dist/hls.min.js'), 'utf8');
  hlsCached = (await transform(src, { target: 'chrome61', minify: true, legalComments: 'none' })).code;
  return hlsCached;
}
