// 肥猫配置：在线拉取并按 FongMi 的规则解密，取其中的去广告规则（rules / ads）
// 拉不到时用仓库里的快照 config/feimao-snapshot.json
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { getText } from './net.js';
import { cached, ROOT } from './cache.js';

export const FEIMAO_URL = process.env.FEIMAO_URL || 'http://xn--z7x900a.net/'; // 即 http://肥猫.net/

// TVBox 配置的几种格式：明文 JSON / 图片里藏 base64（** 之后）/ 2423 开头的 AES-CBC 十六进制
export function decodeConfig(raw) {
  let data = String(raw).trim();
  if (data.startsWith('{')) return JSON.parse(data);
  if (data.includes('**')) {
    data = Buffer.from(data.slice(data.indexOf('**') + 2).trim(), 'base64').toString('utf8').trim();
    if (data.startsWith('{')) return JSON.parse(data);
  }
  if (data.startsWith('2423')) {
    const dec = Buffer.from(data, 'hex').toString('latin1').toLowerCase();
    const pad = (s) => (s + '0000000000000000').slice(0, 16);
    const key = pad(dec.slice(dec.indexOf('$#') + 2, dec.indexOf('#$')));
    const iv = pad(dec.slice(-13));
    const body = data.slice(data.indexOf('2324') + 4, data.length - 26);
    const d = crypto.createDecipheriv('aes-128-cbc', Buffer.from(key, 'latin1'), Buffer.from(iv, 'latin1'));
    const out = Buffer.concat([d.update(Buffer.from(body, 'hex')), d.final()]).toString('utf8');
    return JSON.parse(out);
  }
  throw new Error('不认识的配置格式');
}

const snapshot = () => JSON.parse(fs.readFileSync(path.join(ROOT, 'config/feimao-snapshot.json'), 'utf8'));

export function feimaoConfig() {
  return cached('feimao', FEIMAO_URL, 12 * 3600e3, async () => {
    try {
      const { text } = await getText(FEIMAO_URL, { prefer: 'direct', timeout: 12000, headers: { 'user-agent': 'okhttp/3.15' } });
      const c = decodeConfig(text);
      return { rules: (c.rules || []).filter((r) => r.regex), ads: c.ads || [], lives: c.lives || [], online: true };
    } catch {
      return { ...snapshot(), online: false };
    }
  });
}
