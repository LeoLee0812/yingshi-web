// 看剧学英语讲解栏：播放页截图 → 本机 Vision 认出画面上的中英字幕 → 大模型讲解，流式回到侧栏/手机面板；
// 可以接着追问。按 Shift+E 或点「收工」：模型把这一段讲过的整理成笔记，直接调 en-notes 的 add.mjs 记进英语学习记录并推送。
// 模型走 Nine 中转的 deepseek-v4.1-flash（.env.local 里 NINE_API_KEY / NINE_API_BASE）。只放行本机和局域网内网设备
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { Agent, ProxyAgent, fetch } from 'undici';
import { ROOT, CACHE_DIR } from './cache.js';

const HOME = process.env.HOME || '';
const NOTES = process.env.YS_EN_NOTES || path.join(HOME, 'personal/en-notes');
const SHOTS = path.join(ROOT, 'state/en-shots');
const STATE = path.join(ROOT, 'state/en.json');
const OCR_SRC = path.join(ROOT, 'scripts/subocr.swift');
const OCR_BIN = path.join(CACHE_DIR, 'bin/subocr');
const PROXY = process.env.YS_PROXY || process.env.HTTPS_PROXY || 'http://127.0.0.1:7897';
// Nine 在海外：走本机代理比直连快一倍；代理不通再直连
const viaProxy = PROXY === 'off' ? null : new ProxyAgent({ uri: PROXY, connect: { timeout: 5000 } });
const direct = new Agent({ connect: { timeout: 8000 } });

function env() {
  const e = {};
  try {
    for (const l of fs.readFileSync(path.join(ROOT, '.env.local'), 'utf8').split('\n')) {
      const m = l.match(/^([A-Z_]+)=(.*)$/);
      if (m) e[m[1]] = m[2].trim();
    }
  } catch {}
  const g = (k) => process.env[k] || e[k];
  return { key: g('NINE_API_KEY'), base: g('NINE_API_BASE') || 'https://plan.ninecompute.com/v1', model: g('YS_EN_MODEL') || 'deepseek-v4.1-flash' };
}

const SYSTEM = `你在用户本地影视站的「台词讲解 / 答疑」面板里。用户（词汇量约 8000）边看剧边截图提问，你收到的是片名集数、播放时刻和从画面上认出来的字幕（通常中英双语；中文是字幕组意译，和英文不逐字对应很正常；OCR 偶有错字，直接按正确的写，不要提识别问题）。
回复直接显示在窄侧栏或手机面板里：简体中文，紧凑，不寒暄，不要大标题。
如果字幕里有英文，按英语学习格式讲：
1. 第一行：英文原句 + 中文意思
2. 拆开讲重点词组或句式：意思、语气、近义说法对比，各给 1 个例句
3. 剧情背景和笑点：只有确定这一集这一刻在演什么才讲一两句，不确定就整段省略，不要猜（你看不到画面）。严禁剧透，只讲这一刻和之前演过的内容
4. 需要时加一条「可以学着用」的例句
如果只有中文字幕（没有英文），围绕这句台词简短解释语境、典故或对应地道英文表达。用户追问某个词或问题时照同样风格简短回答。`;

let log = []; // 这一段讲过的条目：{ id, img, ctx, sub, q, a, at }
try { log = JSON.parse(fs.readFileSync(STATE, 'utf8')).log || []; } catch {}
const saveState = () => {
  fs.mkdirSync(path.dirname(STATE), { recursive: true });
  fs.writeFileSync(STATE, JSON.stringify({ log }, null, 1));
};

const run = (cmd, args, opts = {}) => new Promise((ok, no) => {
  execFile(cmd, args, { timeout: 120000, ...opts }, (err, stdout, stderr) => (err ? no(new Error(String(stderr || err.message).trim().slice(-400))) : ok(String(stdout))));
});

async function ocr(file) {
  if (!fs.existsSync(OCR_BIN) || fs.statSync(OCR_BIN).mtimeMs < fs.statSync(OCR_SRC).mtimeMs) {
    fs.mkdirSync(path.dirname(OCR_BIN), { recursive: true });
    await run('/usr/bin/swiftc', ['-O', OCR_SRC, '-o', OCR_BIN]);
  }
  return (await run(OCR_BIN, [file], { timeout: 15000 })).trim();
}

// 调模型：messages 照 OpenAI 格式；onText 收流式文字（不传就整段返回）
async function chat(messages, { onText, json } = {}) {
  const { key, base, model } = env();
  if (!key) throw new Error('.env.local 里没配 NINE_API_KEY');
  const body = JSON.stringify({
    model, messages, stream: !!onText, max_tokens: json ? 6000 : 1500, thinking: { type: 'disabled' },
    ...(json ? { response_format: { type: 'json_object' } } : {}),
  });
  const go = (dispatcher) => fetch(`${base}/chat/completions`, {
    method: 'POST', dispatcher, body, headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' },
  });
  let r;
  try { r = await go(viaProxy || direct); } catch (e) { if (!viaProxy) throw e; r = await go(direct); }
  if (!r.ok) throw new Error(`模型接口 ${r.status} ${(await r.text()).slice(0, 200)}`);
  if (!onText) return (await r.json()).choices?.[0]?.message?.content || '';
  let all = '';
  let buf = '';
  const dec = new TextDecoder();
  for await (const c of r.body) {
    buf += dec.decode(c, { stream: true });
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).trim();
      buf = buf.slice(i + 1);
      if (!line.startsWith('data:') || line.includes('[DONE]')) continue;
      try {
        const d = JSON.parse(line.slice(5)).choices?.[0]?.delta?.content;
        if (d) { all += d; onText(d); }
      } catch {}
    }
  }
  return all;
}

// 一条讲过的内容在对话里怎么写（给模型看的上下文）
const asUser = (it) => (it.img ? [`截图：${it.ctx}`, `画面字幕：\n${it.sub || '（未识别出字幕）'}`, it.q || '讲讲这句'].join('\n') : it.q);

// 北京时间：日期、时刻、文件名用的时间戳
const bj = () => {
  const d = new Date(Date.now() + 8 * 3600e3).toISOString();
  return { date: d.slice(0, 10), time: d.slice(11, 16), stamp: `${d.slice(0, 10)}-${d.slice(11, 13)}${d.slice(14, 16)}${d.slice(17, 19)}` };
};

async function readBody(req, max = 8e6) {
  const chunks = [];
  let n = 0;
  for await (const c of req) { n += c.length; if (n > max) throw new Error('too big'); chunks.push(c); }
  try { return JSON.parse(Buffer.concat(chunks).toString() || '{}'); } catch { return {}; }
}

const PRIVATE_IP = /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|::1$|fe80:|f[cd][0-9a-f]{2}:)/i;
const allowed = (req) => PRIVATE_IP.test(String(req.socket.remoteAddress || '').replace(/^::ffff:/, ''));

// 收工：模型整理成笔记 → 逐条 add.mjs（前面几条 --local，最后一条提交推送）
async function finish(say) {
  const items = log.filter((it) => it.a);
  if (!items.length) { say('这一段还没讲过东西。'); return false; }
  say(`正在整理 ${items.length} 条…\n\n`);
  const list = items.map((it, i) => `【${i}】${it.img ? `截图 ${it.ctx}\n字幕：${it.sub || '（无）'}` : `追问：${it.q}`}${it.img && it.q ? `\n提问：${it.q}` : ''}\n讲解：${it.a}`).join('\n\n');
  const prompt = `下面是用户这一段看剧学英语时你讲过的内容。把它整理成学习笔记，写进用户的英语学习记录。
规则：
- 一句台词一条；同一个词的反复追问合并进它所属的那条；单独追问的词（不属于任何截图）自成一条
- title：英文原句（单独追问就写「xx 是什么意思」）
- key：一句话要点，词组用 **粗体**，格式如「**词组** = 意思；**词组2** = 意思」，不超过两行
- source：剧名用中文俗称加集数，如「老友记 S03E20」（第三季第20集），知道说话人就加「 · 说话人」，看不出就只写剧名集数；单独追问写「追问」
- body：Markdown 笔记，比讲解更精简，保留词组、意思、例句和笑点，不要标题行
- items：这条笔记用到的条目编号（数组），第一个编号的截图会配进笔记
只输出 JSON：{"notes":[{"items":[0],"title":"","key":"","source":"","body":""}]}

${list}`;
  const raw = await chat([{ role: 'user', content: prompt }], { json: true });
  let notes;
  try { notes = JSON.parse(raw.slice(raw.indexOf('{'), raw.lastIndexOf('}') + 1)).notes; } catch { throw new Error(`模型没按格式回：${raw.slice(0, 200)}`); }
  if (!Array.isArray(notes) || !notes.length) throw new Error('模型没整理出笔记');
  const tmp = path.join(CACHE_DIR, 'en-notes-tmp');
  fs.mkdirSync(tmp, { recursive: true });
  const childEnv = { ...process.env, ...(PROXY !== 'off' ? { HTTPS_PROXY: PROXY, HTTP_PROXY: PROXY } : {}) };
  for (let n = 0; n < notes.length; n++) {
    const note = notes[n];
    const first = items[(note.items || [])[0]] || {};
    const bodyFile = path.join(tmp, `${n}.md`);
    fs.writeFileSync(bodyFile, String(note.body || '').trim() || String(note.key || ''));
    const args = [path.join(NOTES, 'scripts/add.mjs'), '--title', String(note.title || '').trim(), '--key', String(note.key || ''), '--source', String(note.source || ''), '--body-file', bodyFile];
    const shot = first.img && path.join(SHOTS, first.img);
    if (shot && fs.existsSync(shot)) args.push('--image', shot);
    if (first.at) args.push('--date', first.at.date, '--time', first.at.time);
    const last = n === notes.length - 1;
    if (!last) args.push('--local');
    say(`- ${note.title}\n`);
    try {
      await run(process.execPath, args, { cwd: NOTES, env: childEnv });
    } catch (e) {
      // add.mjs 先写文件再推送：推送失败时内容已经记下了，下次推送会带上
      if (last && /push|git/i.test(e.message)) { say(`\n已记录，推送失败：${e.message.slice(0, 160)}\n稍后在 en-notes 里 git push 一下就行`); return true; }
      throw e;
    }
  }
  const today = bj().date;
  let count = 0;
  try {
    let d = '';
    for (const l of fs.readFileSync(path.join(NOTES, 'notes/学习记录.md'), 'utf8').split('\n')) {
      if (l.startsWith('## ')) d = l.slice(3).trim().split(/\s/)[0];
      else if (l.startsWith('### ') && d === today) count++;
    }
  } catch {}
  say(`\n已记入学习记录，今天共 ${count} 句`);
  return true;
}

// 路由：/api/en/ask（POST，流式 NDJSON）、/api/en/finish（POST，流式）、/api/en/log、/api/en/reset、/api/en/shot/<文件名>
export async function handle(req, res, p) {
  if (!allowed(req)) { res.writeHead(403); res.end(); return; }
  const json = (code, obj) => { res.writeHead(code, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' }); res.end(JSON.stringify(obj)); };
  if (p === '/api/en/warm') return json(200, { ok: true });
  if (p === '/api/en/log') return json(200, { log: log.map(({ id, img, ctx, q, a }) => ({ id, img, ctx, q, a })) });
  if (p === '/api/en/reset' && req.method === 'POST') { log = []; saveState(); return json(200, { ok: true }); }
  if (p.startsWith('/api/en/shot/')) {
    const f = path.join(SHOTS, path.basename(decodeURIComponent(p.slice(13))));
    if (!fs.existsSync(f)) { res.writeHead(404); res.end(); return; }
    res.writeHead(200, { 'content-type': 'image/jpeg', 'cache-control': 'private, max-age=86400' });
    fs.createReadStream(f).pipe(res);
    return;
  }
  if (req.method !== 'POST' || (p !== '/api/en/ask' && p !== '/api/en/finish')) return json(404, { error: 'not found' });

  const b = await readBody(req).catch(() => null);
  if (!b) return json(413, { error: 'too big' });
  res.writeHead(200, { 'content-type': 'application/x-ndjson; charset=utf-8', 'cache-control': 'no-store' });
  const send = (o) => { try { res.write(`${JSON.stringify(o)}\n`); } catch {} };

  if (p === '/api/en/finish') {
    try {
      if (await finish((d) => send({ d }))) { log = []; saveState(); send({ reset: true }); }
    } catch (e) { send({ error: e.message.slice(0, 300) }); }
    send({ done: true });
    res.end();
    return;
  }

  const now = bj();
  const item = { id: Date.now().toString(36), q: String(b.q || '').slice(0, 2000), a: '', ctx: '', sub: '', at: { date: now.date, time: now.time } };
  if (b.img) {
    const image = String(b.img).replace(/^data:image\/\w+;base64,/, '');
    fs.mkdirSync(SHOTS, { recursive: true });
    item.img = `${now.stamp}.jpg`;
    const file = path.join(SHOTS, item.img);
    fs.writeFileSync(file, Buffer.from(image, 'base64'));
    item.ctx = [b.title, b.ep, b.at].filter(Boolean).join(' · ');
    item.sub = String(b.cue || '').trim() || (await ocr(file).catch((e) => { console.log(`[en] OCR 失败 ${e.message}`); return ''; }));
    send({ sub: item.sub });
    // 字幕间隙截到的空画面且用户没额外提问：不调模型（看图它会编剧情），让用户往回退一点再截
    if (!item.q && !/[a-z]{2}|[\u4e00-\u9fff]{2}/i.test(item.sub)) {
      fs.rmSync(file, { force: true });
      send({ d: '这一帧没认出字幕，往回退几秒、等字幕出来再截。', retry: true });
      send({ done: true });
      res.end();
      return;
    }
  } else if (!item.q) {
    send({ error: 'empty' });
    res.end();
    return;
  }
  const msgs = [{ role: 'system', content: SYSTEM }];
  for (const it of log.slice(-12)) if (it.a) msgs.push({ role: 'user', content: asUser(it) }, { role: 'assistant', content: it.a });
  // 只发认出来的字幕文字，不发图：发图慢一倍，模型还会照着画面编剧情
  msgs.push({ role: 'user', content: asUser(item) });
  try {
    item.a = await chat(msgs, { onText: (d) => send({ d }) });
  } catch (e) { send({ error: e.message.slice(0, 300) }); }
  if (item.a) { log.push(item); if (log.length > 100) log = log.slice(-100); saveState(); }
  send({ done: true });
  res.end();
}
