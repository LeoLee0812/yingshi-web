// 看剧学英语讲解栏：截下当前画面，服务端认出字幕交给大模型讲解，侧栏/手机下方流式显示，可以接着追问；
// Shift+E 或点「收工」：模型把这一段整理成笔记记进英语学习记录。栏放在播放器容器里，全屏、网页全屏也看得见
// 仅限本机和局域网内网设备使用

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

// 够用的 Markdown：粗体、斜体、行内代码、标题、列表、段落
function md(src) {
  const inline = (s) => esc(s)
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>')
    .replace(/(^|[^*])\*([^*\s][^*]*)\*/g, '$1<i>$2</i>');
  const out = [];
  let list = '';
  const close = () => { if (list) { out.push(`</${list}>`); list = ''; } };
  for (const raw of String(src).split('\n')) {
    const line = raw.trimEnd();
    let m;
    if ((m = line.match(/^\s*[-*•]\s+(.*)$/))) {
      if (list !== 'ul') { close(); out.push('<ul>'); list = 'ul'; }
      out.push(`<li${/^\s{2,}/.test(line) ? ' class="sub"' : ''}>${inline(m[1])}</li>`);
    } else if ((m = line.match(/^\s*\d+[.)]\s+(.*)$/))) {
      if (list !== 'ol') { close(); out.push('<ol>'); list = 'ol'; }
      out.push(`<li>${inline(m[1])}</li>`);
    } else if ((m = line.match(/^#{1,6}\s+(.*)$/))) {
      close();
      out.push(`<p class="h">${inline(m[1])}</p>`);
    } else if (!line.trim()) {
      close();
    } else {
      close();
      out.push(`<p>${inline(line)}</p>`);
    }
  }
  close();
  return out.join('');
}

export const enPanelOk = () => /^(127\.0\.0\.1|localhost|\[::1\]|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(location.hostname);

// video 视频元素；root 播放器容器；ctx() 返回 { title, ep, at }；cue() 返回当前英文字幕文字；onChange({ open, count, busy }) 状态变化回调
export function enPanel({ video, root, ctx, cue, onChange }) {
  const ac = new AbortController();
  const on = (el, ev, fn, opt = {}) => el.addEventListener(ev, fn, { signal: ac.signal, ...opt });
  const el = document.createElement('aside');
  el.className = 'enp';
  el.setAttribute('aria-label', '台词讲解');
  el.innerHTML = `<header class="enp-h">
      <b>台词讲解</b><span class="enp-tip">Q 讲解 · E 收起 · ⇧E 收工</span>
      <button type="button" class="enp-btn enp-shot" title="截当前画面讲解（Q）">截屏</button>
      <button type="button" class="enp-btn enp-end" title="把这一段讲过的内容整理进英语学习记录（Shift+E）">收工</button>
      <button type="button" class="enp-btn enp-clear" title="不记录，清空重新开始">清空</button>
      <button type="button" class="enp-x" aria-label="收起">×</button>
    </header>
    <div class="enp-list"><p class="enp-empty">看到不懂的台词点「截屏」或按 <kbd>Q</kbd>，也可以直接在下面提问查词。</p></div>
    <form class="enp-ask">
      <textarea rows="1" placeholder="追问或查词，点发送提问…"></textarea>
      <button type="submit" class="enp-send">发送</button>
    </form>`;
  root.append(el);
  const $ = (s) => el.querySelector(s);
  const list = $('.enp-list');
  const ta = $('textarea');
  let busy = false;
  let count = 0;

  const isOpen = () => root.classList.contains('en-open');
  const emit = () => onChange?.({ open: isOpen(), count, busy });
  function open(v = !isOpen()) {
    root.classList.toggle('en-open', v);
    root.closest('.watch')?.classList.toggle('en-wide', v);
    window.dispatchEvent(new Event('resize'));
    emit();
  }
  const nearBottom = () => list.scrollHeight - list.scrollTop - list.clientHeight < 80;
  const toBottom = () => { list.scrollTop = list.scrollHeight; };

  function card(item) {
    $('.enp-empty')?.remove();
    const c = document.createElement('article');
    c.className = 'enp-item';
    c.innerHTML = `${item.img ? `<img src="${item.src || `/api/en/shot/${encodeURIComponent(item.img)}`}" alt="">` : ''}
      ${item.ctx ? `<div class="enp-ctx">${esc(item.ctx)}</div>` : ''}
      <div class="enp-sub"${item.sub ? '' : ' hidden'}>${esc(item.sub || '')}</div>
      ${item.q ? `<div class="enp-q">${esc(item.q)}</div>` : ''}
      <div class="enp-a">${item.a ? md(item.a) : '<span class="enp-dots"><i></i><i></i><i></i></span>'}</div>`;
    list.append(c);
    // 截图加载出来后卡片变高：原本在底部就跟着滚到底
    c.querySelector('img')?.addEventListener('load', () => { if (list.scrollHeight - list.scrollTop - list.clientHeight < c.offsetHeight + 80) toBottom(); }, { once: true });
    return c;
  }

  // 退回几秒等画面解码完再重截（手机上容易按晚半拍错过字幕）
  function retryBack(sec = 3) {
    if (busy) return;
    const target = Math.max(0, (video.currentTime || 0) - sec);
    if (Math.abs((video.currentTime || 0) - target) < 0.05) { shot(); return; }
    let fired = false;
    const go = () => { if (fired) return; fired = true; setTimeout(() => shot(), 180); };
    video.addEventListener('seeked', go, { once: true });
    setTimeout(go, 1400);
    video.currentTime = target;
  }

  // 发一轮：payload 是 { img, title, ep, at, cue } 或 { q }；收工时 url 换成 /api/en/finish
  async function send(payload, src, url = '/api/en/ask') {
    if (busy) return;
    busy = true;
    el.classList.add('busy');
    open(true);
    const c = card({ img: payload.img ? 'x' : '', src, ctx: payload.img ? [payload.title, payload.ep, payload.at].filter(Boolean).join(' · ') : '', q: payload.q || (url.endsWith('finish') ? '收工' : '') });
    toBottom();
    const a = c.querySelector('.enp-a');
    let text = '';
    let gotAnswer = false;
    let needRetry = false;
    let didReset = false;
    let raf = 0;
    const paint = () => {
      raf = 0;
      const stick = nearBottom();
      a.innerHTML = md(text) || '<span class="enp-dots"><i></i><i></i><i></i></span>';
      if (stick) toBottom();
    };
    try {
      const r = await fetch(url, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(payload) });
      if (!r.ok) throw new Error(r.status === 403 ? '仅限局域网内使用' : `HTTP ${r.status}`);
      const reader = r.body.getReader();
      const dec = new TextDecoder();
      let buf = '';
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        buf += dec.decode(value, { stream: true });
        let i;
        while ((i = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, i);
          buf = buf.slice(i + 1);
          let m;
          try { m = JSON.parse(line); } catch { continue; }
          if (m.d) { text += m.d; if (!m.retry) gotAnswer = true; if (!raf) raf = requestAnimationFrame(paint); }
          if (m.retry) needRetry = true;
          if (m.sub !== undefined) { const s = c.querySelector('.enp-sub'); s.textContent = m.sub || '（没认出字幕）'; s.hidden = false; }
          if (m.error) { text += `\n\n⚠️ ${m.error}`; if (!raf) raf = requestAnimationFrame(paint); }
          if (m.reset) {
            didReset = true;
            count = 0;
            list.querySelectorAll('.enp-item').forEach((x) => x.classList.add('old'));
            c.insertAdjacentHTML('afterend', '<p class="enp-sep">— 这一段已记录，下次截图开新的一段 —</p>');
          }
        }
      }
    } catch (e) {
      text += `\n\n⚠️ 没连上：${e.message}`;
    }
    cancelAnimationFrame(raf);
    paint();
    if (needRetry) {
      const acts = document.createElement('div');
      acts.className = 'enp-acts';
      acts.innerHTML = '<button type="button" class="enp-btn enp-retry">⏪ 退 3 秒再截</button>';
      acts.querySelector('.enp-retry').addEventListener('click', () => retryBack(3));
      c.append(acts);
      toBottom();
    }
    if (url === '/api/en/ask' && gotAnswer && !needRetry && !didReset) count++;
    busy = false;
    el.classList.remove('busy');
    emit();
  }

  // 截当前画面：缩到 1280 宽以内的 JPEG
  function grab() {
    if (!video.videoWidth || video.readyState < 2) return '';
    const k = Math.min(1, 1280 / video.videoWidth);
    const c = document.createElement('canvas');
    c.width = Math.round(video.videoWidth * k);
    c.height = Math.round(video.videoHeight * k);
    c.getContext('2d').drawImage(video, 0, 0, c.width, c.height);
    return c.toDataURL('image/jpeg', 0.85);
  }
  function shot() {
    if (busy) return false;
    const img = grab();
    if (!img) { open(true); return false; }
    video.pause();
    send({ img, ...ctx(), cue: cue() || '' }, img);
    return true;
  }

  on(el, 'submit', (e) => { e.preventDefault(); ask(); });
  function ask() {
    const q = ta.value.trim();
    if (!q || busy) return;
    ta.value = '';
    ta.style.height = '';
    send({ q });
  }
  on(ta, 'keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); ask(); }
    if (e.key === 'Escape') ta.blur();
    e.stopPropagation();
  });
  on(ta, 'input', () => { ta.style.height = ''; ta.style.height = `${Math.min(ta.scrollHeight, 120)}px`; });
  on($('.enp-x'), 'click', () => open(false));
  on($('.enp-shot'), 'click', () => shot());
  const finish = () => send({}, null, '/api/en/finish');
  on($('.enp-end'), 'click', finish);
  // Shift+E 收工（播放器的快捷键不管带 Shift 的，这里自己接）
  on(document, 'keydown', (e) => {
    if (e.code !== 'KeyE' || !e.shiftKey || e.metaKey || e.ctrlKey || e.altKey || e.repeat) return;
    const a = document.activeElement;
    if (/^(INPUT|TEXTAREA|SELECT)$/.test(a?.tagName || '') || a?.isContentEditable) return;
    e.preventDefault();
    finish();
  }, { capture: true });
  let clearArm = 0;
  on($('.enp-clear'), 'click', async (e) => {
    const b = e.currentTarget;
    if (!clearArm) {
      b.textContent = '再点一次清空';
      clearArm = setTimeout(() => { clearArm = 0; b.textContent = '清空'; }, 3000);
      return;
    }
    clearTimeout(clearArm);
    clearArm = 0;
    b.textContent = '清空';
    await fetch('/api/en/reset', { method: 'POST' }).catch(() => {});
    count = 0;
    list.innerHTML = '<p class="enp-empty">已清空。点「截屏」或直接在下面提问。</p>';
    emit();
  });
  // 栏里的触摸、点击和滚动别传给播放器（不然会触发快进、暂停或叫出控制条）
  ['pointerdown', 'touchstart', 'touchmove', 'touchend', 'click', 'dblclick', 'wheel'].forEach((ev) => on(el, ev, (e) => e.stopPropagation()));

  // 上次没结束的那一段：刷新页面后接着显示
  fetch('/api/en/log').then((r) => r.json()).then(({ log }) => {
    if (!log?.length || list.querySelector('.enp-item')) return;
    log.forEach(card);
    count = log.filter((x) => x.a).length;
    toBottom();
    emit();
  }).catch(() => {});

  return {
    shot,
    open,
    toggle: () => open(),
    isOpen,
    close: () => open(false),
    count: () => count,
    destroy() { ac.abort(); el.remove(); root.classList.remove('en-open'); root.closest('.watch')?.classList.remove('en-wide'); },
  };
}
