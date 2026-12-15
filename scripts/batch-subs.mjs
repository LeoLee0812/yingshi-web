// 批量预先做好 AI 韩语字幕（看中文硬字幕那条路），看的时候直接出
// 用法：node scripts/batch-subs.mjs '片名|年份|优先线路' ...
//   例：node scripts/batch-subs.mjs '洛基第二季|2023|js' '星际穿越|2014'
// 每集按线路顺序试：抽查到有中文字幕就整集做完；没有就换下一条线路
// 要求影视服务在跑（默认 127.0.0.1:5299），日志看终端输出
const BASE = process.env.YS_BASE || 'http://127.0.0.1:5299';
const ORDER = ['lz', 'ff', 'yz', 'ik', 'bf', 'hn', 'md', 'gs', 'xl', 'jy', 'js', 'zy360'];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const log = (...a) => console.log(new Date().toTimeString().slice(0, 8), ...a);

async function api(p, init) {
  for (let i = 0; ; i++) {
    try { return await (await fetch(BASE + p, init)).json(); } catch (e) { if (i >= 20) throw e; await sleep(3000); }
  }
}

async function runOne(url, title) {
  const start = await api('/api/subs/ai', {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ url, lang: 'auto', from: 0, title, background: true }),
  });
  if (start.state === 'done') return { mode: 'ocr', cached: true };
  if (start.state === 'busy') return { mode: 'stopped' };
  const t0 = Date.now();
  let last = 0;
  for (;;) {
    await sleep(3000);
    const st = await api(`/api/subs/ai/${start.id}?since=999999`).catch(() => null);
    if (!st) continue;
    if (st.state === 'done') return { mode: 'ocr', secs: (Date.now() - t0) / 1000, total: st.total };
    if (st.mode === 'audio') return { mode: 'audio' };
    if (st.state === 'error') return { mode: 'error', error: st.error };
    if (st.state === 'stopped' || st.state === 'none') return { mode: 'stopped' };
    const p = Math.round((st.progress || 0) * 100);
    if (p >= last + 20) { last = p; log(`  ${p}%  已出 ${st.total} 句`); }
  }
}

for (const arg of process.argv.slice(2)) {
  const [t, y, prefer] = arg.split('|');
  const r = await api(`/api/resolve?${new URLSearchParams({ t, y: y || '' })}`);
  const m = r.match;
  if (!m) { log(`没找到：${t}`); continue; }
  const lines = m.sources.flatMap((s) => s.lines.map((l) => ({ site: s.site, name: s.siteName, eps: l.eps })))
    .sort((a, b) => (a.site === prefer ? -1 : b.site === prefer ? 1 : ORDER.indexOf(a.site) - ORDER.indexOf(b.site)));
  const n = Math.max(...lines.map((l) => l.eps.length));
  log(`== ${m.name}（${m.year}）共 ${n} 集，线路 ${lines.map((l) => l.name).join('/')}`);
  for (let i = 0; i < n; i++) {
    let ok = false;
    for (const l of lines) {
      const e = l.eps[i];
      if (!e) continue;
      log(` 第 ${i + 1} 集 · ${l.name}`);
      let res = await runOne(e.url, m.name);
      // 服务重启会把任务打断：原地重来（做过的段有缓存），不要因此换线路
      // 被打断（有人在看片、服务重启）就等一会儿原地重来，做过的段有缓存；不因此换线路
      while (res.mode === 'stopped') { log('  有人在看片或服务重启，1 分钟后继续'); await sleep(60000); res = await runOne(e.url, m.name).catch(() => ({ mode: 'stopped' })); }
      log(`  → ${JSON.stringify(res)}`);
      if (res.mode === 'ocr') { ok = true; console.log(`RESULT\t${m.name}\t${i + 1}\t${l.site}\t${e.url}`); break; }
    }
    if (!ok) log(` 第 ${i + 1} 集所有线路都没识别到中文字幕`);
  }
}
log('全部完成');
