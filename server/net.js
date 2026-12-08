// 网络层：按域名自动选「直连」还是「走本机代理」
// - 采集站接口域名直连经常超时 → 优先走本机 HTTP 代理（按规则分流的代理客户端）
// - 视频 CDN 只认国内 IP，走境外节点会 403 → 优先直连
// 每个域名记住上一次成功的方式，下次直接用；失败了自动换另一种
import { Agent, ProxyAgent, fetch } from 'undici';
import net from 'node:net';

export const UA = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const PROXY = process.env.YS_PROXY || process.env.HTTPS_PROXY || process.env.HTTP_PROXY || 'http://127.0.0.1:7897';

const direct = new Agent({ connect: { timeout: 6000 }, headersTimeout: 15000, bodyTimeout: 30000, keepAliveTimeout: 20000 });
const proxy = PROXY && PROXY !== 'off'
  ? new ProxyAgent({ uri: PROXY, connect: { timeout: 6000 }, headersTimeout: 15000, bodyTimeout: 30000 })
  : null;

// 定时探测代理端口是否开着（代理没开时全部走直连）
let proxyUp = false;
function probeProxy() {
  if (!proxy) return;
  const u = new URL(PROXY);
  const s = net.connect({ host: u.hostname, port: Number(u.port) || 80, timeout: 800 });
  s.once('connect', () => { proxyUp = true; s.destroy(); });
  s.once('error', () => { proxyUp = false; });
  s.once('timeout', () => { proxyUp = false; s.destroy(); });
}
probeProxy();
setInterval(probeProxy, 20000).unref();
export const proxyStatus = () => ({ url: PROXY, up: proxyUp });

const hostMode = new Map(); // 域名 → 'direct' | 'proxy'

export async function smartFetch(url, opts = {}) {
  const { prefer = 'direct', timeout, headers = {}, method = 'GET', body } = opts;
  const host = new URL(url).host;
  const first = hostMode.get(host) || prefer;
  const modes = first === 'proxy' ? ['proxy', 'direct'] : ['direct', 'proxy'];
  let lastErr;
  for (const mode of modes) {
    if (mode === 'proxy' && !(proxy && proxyUp)) continue;
    try {
      const res = await fetch(url, {
        method, body, redirect: 'follow',
        dispatcher: mode === 'proxy' ? proxy : direct,
        headers: { 'user-agent': UA, accept: '*/*', ...headers },
        signal: timeout ? AbortSignal.timeout(timeout) : undefined,
      });
      if (res.status >= 400 && res.status !== 416) {
        lastErr = Object.assign(new Error(`HTTP ${res.status}`), { status: res.status });
        res.body?.cancel().catch(() => {});
        continue;
      }
      hostMode.set(host, mode);
      return res;
    } catch (e) {
      lastErr = e;
    }
  }
  throw lastErr || new Error('fetch failed');
}

export async function getText(url, opts) {
  const res = await smartFetch(url, opts);
  return { text: await res.text(), url: res.url || url, res };
}

export async function getJson(url, opts) {
  const { text } = await getText(url, opts);
  return JSON.parse(text.replace(/^﻿/, '').trim());
}

// 只允许代理公网 http(s) 地址，挡掉 localhost / 内网，防止被当跳板
export function safeUrl(raw) {
  let u;
  try { u = new URL(raw); } catch { return null; }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;
  const h = u.hostname.replace(/^\[|\]$/g, '').toLowerCase();
  if (h === 'localhost' || h.endsWith('.local') || h === '::1' || h === '0.0.0.0') return null;
  if (/^(127|10|0)\./.test(h) || /^192\.168\./.test(h) || /^169\.254\./.test(h)) return null;
  if (/^172\.(1[6-9]|2\d|3[01])\./.test(h) || /^(fc|fd|fe80)/.test(h)) return null;
  return u.href;
}
