// 网页端与手机端播放器外壳：照着 B 站做的控制条、快捷键、媒体键，加手机触屏手势（长按 2 倍速、左右滑进度、双击跳 5 秒、全屏上下滑亮度/音量）
// 原则是不挡画面：停下就收起，暂停时也一样；用键盘或手势操作只在提示层闪一下，不把控制条叫出来

const svg = (d, extra = '') => `<svg viewBox="0 0 24 24" aria-hidden="true"${extra}>${d}</svg>`;
const ICON = {
  play: svg('<path d="M7 4.6v14.8c0 .9 1 1.4 1.7.9l11-7.4c.6-.4.6-1.4 0-1.8l-11-7.4C8 3.200 7 3.700 7 4.600z"/>'),
  pause: svg('<rect x="5.500" y="4" width="4.500" height="16" rx="1.400"/><rect x="14" y="4" width="4.500" height="16" rx="1.400"/>'),
  prev: svg('<rect x="4.500" y="5" width="2.600" height="14" rx="1.200"/><path d="M19.500 6.300v11.400c0 .8-.9 1.300-1.600.8l-8.400-5.700a1 1 0 0 1 0-1.600l8.400-5.700c.7-.5 1.600 0 1.600.8z"/>'),
  next: svg('<rect x="16.900" y="5" width="2.600" height="14" rx="1.200"/><path d="M4.500 6.300v11.400c0 .8.9 1.300 1.600.8l8.400-5.700a1 1 0 0 0 0-1.600L6.100 5.500c-.7-.5-1.600 0-1.600.8z"/>'),
  vol: svg('<path d="M4 9v6h3.500l5 4.200V4.800L7.500 9z"/><path class="ln" d="M15.800 8.800a4.500 4.500 0 0 1 0 6.400M18.300 6.200a8.200 8.200 0 0 1 0 11.600"/>'),
  mute: svg('<path d="M4 9v6h3.500l5 4.200V4.800L7.500 9z"/><path class="ln" d="M16 9.500l5 5M21 9.500l-5 5"/>'),
  shot: svg('<path class="ln" d="M4.500 7.500h3l1.600-2.500h5.800l1.600 2.500h3A1.500 1.500 0 0 1 21 9v9a1.500 1.500 0 0 1-1.500 1.500h-15A1.500 1.500 0 0 1 3 18V9a1.500 1.500 0 0 1 1.500-1.500z"/><circle class="ln" cx="12" cy="13" r="3.500"/>'),
  share: svg('<path class="ln" d="M12 4v11M8 8l4-4 4 4M5 14v4a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-4"/>'),
  spark: svg('<path d="M12 2.5l1.9 5.6 5.6 1.9-5.6 1.9L12 17.5l-1.9-5.6-5.6-1.9 5.6-1.9L12 2.5z"/><path d="M18.5 14.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8.8-2.2z"/>'),
  qa: svg('<path class="ln" d="M5 6.5A2.5 2.5 0 0 1 7.5 4h9A2.5 2.5 0 0 1 19 6.5v7A2.5 2.5 0 0 1 16.5 16H11l-4 3.2V16h-.5A2.5 2.5 0 0 1 4 13.5v-7z"/><path class="ln" d="M8.5 8.8h7M8.5 12h4.5"/>'),
  back: svg('<path class="ln" d="M15 5l-7 7 7 7"/>'),
  pip: svg('<path class="ln" d="M20.500 11V6.500a1.500 1.500 0 0 0-1.500-1.500H5a1.500 1.500 0 0 0-1.500 1.500v11A1.500 1.500 0 0 0 5 19h5"/><rect x="12.500" y="13" width="8.500" height="6.500" rx="1.200"/>'),
  web: svg('<rect class="ln" x="3" y="5" width="18" height="14" rx="2"/><path class="ln" d="M9.500 9L6.500 12l3 3M14.500 9l3 3-3 3"/>'),
  webOff: svg('<rect class="ln" x="3" y="5" width="18" height="14" rx="2"/><path class="ln" d="M7 9l3 3-3 3M17 9l-3 3 3 3"/>'),
  fs: svg('<path class="ln" d="M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5"/>'),
  fsOff: svg('<path class="ln" d="M4 9h5V4M20 9h-5V4M4 15h5v5M20 15h-5v5"/>'),
};
const RATES = [2, 1.5, 1.25, 1, 0.75, 0.5];
const SEEK = 5; // 左右键 / 双击边缘一次跳几秒
const IDLE = 2000; // 鼠标停多久收起控制条
const IDLE_BAR = 3500; // 鼠标停在控制条上时多留一会儿

const clock = (x) => {
  x = Math.max(0, Math.floor(x || 0));
  const h = Math.floor(x / 3600);
  const m = Math.floor((x % 3600) / 60);
  const s = String(x % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${String(m).padStart(2, '0')}:${s}`;
};
const clamp = (x, a, b) => Math.min(b, Math.max(a, x));

// root 播放器容器；t 文案；store 本地存储；eps() 返回 { labels, cur }；go(i) 切到第 i 集；
// info() 返回 { title, cover } 给系统的「正在播放」用；onShow(shown) 控制条显隐时通知；
// en 是学英语讲解栏（enpanel.js），有它时 Q 截图讲解、E 开关讲解栏、Esc 收起讲解栏，手机上也有按钮一键触发
export function deskPlayer({ video, root, t, store, eps, go, info, onShow, en }) {
  const ac = new AbortController();
  const on = (el, ev, fn, opt = {}) => el.addEventListener(ev, fn, { signal: ac.signal, ...opt });
  const btn = (cls, icon, label) => `<button type="button" class="bp-btn ${cls}" aria-label="${label}" data-tip="${label}">${icon}</button>`;
  const stage = root.querySelector('.p-stage') || root;
  const phoneApp = !!window.YSPhone;

  const ui = document.createElement('div');
  ui.className = 'bp';
  ui.innerHTML = `<div class="bp-top">
      <button type="button" class="bp-btn bp-back" aria-label="${t.fullscreenOff}">${ICON.back}</button>
      <span class="bp-title"></span><span class="bp-gap"></span>
      ${en ? `<button type="button" class="bp-pill bp-explain-top" aria-label="${t.explain}">${ICON.spark}<span>${t.explainShort}</span></button>` : ''}
      ${en ? `<button type="button" class="bp-btn bp-qa-top" aria-label="${t.qa}">${ICON.qa}<i class="bp-badge" hidden></i></button>` : ''}
      <button type="button" class="bp-btn bp-shot-top" aria-label="${t.shot}">${ICON.shot}</button>
      ${phoneApp && window.YSPhone.shareShot ? `<button type="button" class="bp-btn bp-share-top" aria-label="${t.shareShot}">${ICON.share}</button>` : ''}
    </div>
    <div class="bp-hint" role="status" aria-live="polite"></div>
    <div class="bp-osd" aria-hidden="true"></div>
    <div class="bp-fast" aria-hidden="true"><span>${'<svg viewBox="0 0 10 12"><path d="M1.500 1.700v8.600c0 .6.700 1 1.200.6l6-4.300a.75.75 0 0 0 0-1.200l-6-4.300c-.5-.4-1.200 0-1.200.6z"/></svg>'.repeat(3)}</span>${t.fast2x}</div>
    <button type="button" class="bp-big" aria-label="${t.play}" hidden>${ICON.play}</button>
    <div class="bp-bar">
      <div class="bp-prog" role="slider" aria-label="${t.progress}" aria-valuemin="0">
        <div class="bp-rail"><i class="bp-buf"></i><i class="bp-played"></i></div><i class="bp-knob"></i><span class="bp-tip"></span>
      </div>
      <div class="bp-row">
        ${btn('bp-prev', ICON.prev, t.prevEp)}${btn('bp-play', ICON.play, t.play)}${btn('bp-next', ICON.next, t.nextEp)}
        <span class="bp-time"></span><span class="bp-gap"></span>
        ${en ? `<button type="button" class="bp-btn bp-explain" aria-label="${t.explain}" data-tip="${t.explain} (Q)">${ICON.spark}</button>` : ''}
        ${en ? `<button type="button" class="bp-btn bp-qa" aria-label="${t.qa}" data-tip="${t.qa} (E)">${ICON.qa}<i class="bp-badge" hidden></i></button>` : ''}
        <div class="bp-pop bp-eps"><button type="button" class="bp-btn bp-txt">${t.eps}</button><div class="bp-menu bp-eplist"></div></div>
        <div class="bp-pop bp-rate"><button type="button" class="bp-btn bp-txt">${t.speed}</button><div class="bp-menu">${RATES.map((r) => `<button type="button" data-r="${r}">${r.toFixed(r % 0.5 ? 2 : 1)}x</button>`).join('')}</div></div>
        <div class="bp-pop bp-vol"><button type="button" class="bp-btn" aria-label="${t.mute}">${ICON.vol}</button><div class="bp-menu"><b></b><div class="bp-vrail"><i></i></div></div></div>
        ${btn('bp-shot', ICON.shot, `${t.shot} (S)`)}
        ${!phoneApp && document.pictureInPictureEnabled ? btn('bp-pip', ICON.pip, t.pip) : ''}
        ${!phoneApp ? btn('bp-web', ICON.web, t.webFs) : ''}${btn('bp-fs', ICON.fs, t.fullscreen)}
      </div>
    </div>`;
  stage.append(ui);
  root.classList.add('bp-on');
  const $ = (s) => ui.querySelector(s);
  const bar = $('.bp-bar');
  const topBar = $('.bp-top');
  const prog = $('.bp-prog');
  const osd = $('.bp-osd');

  // ---------- 显示和收起 ----------
  let shown = false;
  let hideTimer = 0;
  let overBar = false;
  let dragging = false;
  let touch = phoneApp || matchMedia('(hover: none) and (pointer: coarse)').matches;
  const menuOpen = () => !!ui.querySelector('.bp-pop.open');
  function setShown(v) {
    if (shown === v) return;
    shown = v;
    root.classList.toggle('bp-show', v);
    if (v) paint(); else closeMenus();
    onShow?.(v);
  }
  function wake(ms = overBar ? IDLE_BAR : touch ? 3500 : IDLE) {
    root.classList.remove('bp-idle');
    setShown(true);
    clearTimeout(hideTimer);
    hideTimer = setTimeout(sleep, ms);
  }
  function sleep() {
    clearTimeout(hideTimer);
    if (dragging || menuOpen()) { hideTimer = setTimeout(sleep, 500); return; }
    root.classList.add('bp-idle'); // 鼠标指针也一起藏起来
    setShown(false);
  }
  // 画面或字幕一变，Chrome 会在鼠标没动时补发 mousemove，坐标没变的不算，否则控制条会自己冒出来
  let mx = -1;
  let my = -1;
  on(stage, 'pointermove', (e) => {
    if (e.pointerType === 'touch' || (e.screenX === mx && e.screenY === my)) return;
    mx = e.screenX;
    my = e.screenY;
    touch = false;
    overBar = bar.contains(e.target) || topBar.contains(e.target);
    wake();
  });
  on(stage, 'pointerleave', (e) => { if (e.pointerType !== 'touch') { overBar = false; clearTimeout(hideTimer); hideTimer = setTimeout(sleep, 250); } });

  // ---------- 角上的提示与居中手势提示 ----------
  let hintTimer = 0;
  function hint(text, ms = 900) {
    const el = $('.bp-hint');
    el.textContent = text;
    el.classList.add('on');
    clearTimeout(hintTimer);
    hintTimer = setTimeout(() => el.classList.remove('on'), ms);
  }
  function showOsd(html) {
    if (!html) { osd.classList.remove('on'); return; }
    osd.innerHTML = html;
    osd.classList.add('on');
  }

  // ---------- 画面 ----------
  let dragAt = 0; // 拖动时手指所在的位置（0~1）
  function paint() {
    const d = Number.isFinite(video.duration) ? video.duration : 0;
    const at = dragging ? dragAt * d : video.currentTime;
    const k = d ? clamp(at / d, 0, 1) : 0;
    let buf = 0;
    for (let i = 0; i < video.buffered.length; i++) if (video.buffered.start(i) <= at + 0.5) buf = Math.max(buf, video.buffered.end(i));
    prog.style.setProperty('--k', k.toFixed(5));
    prog.style.setProperty('--b', (d ? clamp(buf / d, 0, 1) : 0).toFixed(4));
    prog.setAttribute('aria-valuemax', String(Math.round(d)));
    prog.setAttribute('aria-valuenow', String(Math.round(at)));
    prog.setAttribute('aria-valuetext', clock(at));
    $('.bp-time').textContent = `${clock(at)} / ${clock(d)}`;
  }
  function paintPlay() {
    const b = $('.bp-play');
    b.innerHTML = video.paused ? ICON.play : ICON.pause;
    b.setAttribute('aria-label', video.paused ? t.play : t.pause);
    b.dataset.tip = video.paused ? t.play : t.pause;
    try { window.YSPhone?.keepScreenOn?.(!video.paused); } catch {}
  }
  function paintVol() {
    const v = video.muted ? 0 : video.volume;
    $('.bp-vol .bp-btn').innerHTML = v ? ICON.vol : ICON.mute;
    $('.bp-vol b').textContent = String(Math.round(v * 100));
    $('.bp-vrail').style.setProperty('--v', v.toFixed(3));
  }
  ['timeupdate', 'progress', 'durationchange', 'seeking'].forEach((ev) => on(video, ev, () => { if (shown) paint(); }));
  ['play', 'pause', 'ended'].forEach((ev) => on(video, ev, paintPlay));
  on(video, 'playing', () => { $('.bp-big').hidden = true; });

  // ---------- 播放动作 ----------
  const toggle = () => { if (video.paused) video.play().catch(() => {}); else video.pause(); };
  function seekBy(s) {
    if (!Number.isFinite(video.duration)) return;
    video.currentTime = clamp(video.currentTime + s, 0, Math.max(0, video.duration - 0.5));
    hint(`${s > 0 ? '+' : '−'}${Math.abs(s)}s  ${clock(video.currentTime)}`);
  }
  function setVol(v, tell) {
    video.volume = clamp(Math.round(v * 100) / 100, 0, 1);
    video.muted = video.volume === 0;
    if (video.volume) store.set('ys.vol', video.volume);
    if (tell) hint(`${t.volume} ${Math.round(video.volume * 100)}%`);
  }
  function mute(tell) {
    if (video.muted || !video.volume) { video.muted = false; if (!video.volume) video.volume = 0.5; } else video.muted = true;
    if (tell) hint(video.muted ? t.mute : `${t.volume} ${Math.round(video.volume * 100)}%`);
  }
  video.volume = clamp(Number(store.get('ys.vol', 1)) || 1, 0, 1);
  on(video, 'volumechange', paintVol);

  // 倍速：换集会重新装载视频，浏览器会把倍速恢复成 defaultPlaybackRate，所以两个一起设
  let rate = 1;
  function setRate(r, tell = true) {
    rate = r;
    video.defaultPlaybackRate = r;
    video.playbackRate = r;
    $('.bp-rate .bp-btn').textContent = r === 1 ? t.speed : `${r}x`;
    ui.querySelectorAll('[data-r]').forEach((b) => b.classList.toggle('on', Number(b.dataset.r) === r));
    if (tell) hint(`${r}x`);
  }

  // 切集：dir 为 -1 / 1
  function step(dir) {
    const { labels, cur } = eps();
    const to = cur + dir;
    if (to < 0 || to >= labels.length) { hint(dir > 0 ? t.lastEp : t.firstEp, 1500); return; }
    go(to);
  }
  function episode() { // 换了集或换了线路：刷新选集列表、顶栏标题、按钮和系统的「正在播放」
    const { labels, cur } = eps();
    const { title } = info();
    const many = labels.length > 1;
    $('.bp-title').textContent = many ? `${title} · ${labels[cur]}` : title;
    ['.bp-prev', '.bp-next', '.bp-eps'].forEach((s) => { $(s).hidden = !many; });
    $('.bp-prev').disabled = cur <= 0;
    $('.bp-next').disabled = cur >= labels.length - 1;
    const list = $('.bp-eplist');
    list.textContent = '';
    labels.forEach((l, i) => {
      const b = document.createElement('button');
      b.type = 'button';
      b.dataset.i = String(i);
      b.textContent = l;
      b.title = l;
      b.classList.toggle('on', i === cur);
      list.append(b);
    });
    paint();
    media();
  }

  // ---------- 键盘上的 ⏮ ⏯ ⏭（Mac 的 F7 F8 F9）、耳机按键、系统「正在播放」 ----------
  const ms = navigator.mediaSession;
  const action = (name, fn) => { try { ms?.setActionHandler(name, fn); } catch {} };
  function media() {
    if (!ms || !window.MediaMetadata) return;
    const { labels, cur } = eps();
    const { title, cover } = info();
    ms.metadata = new MediaMetadata({
      title: labels.length > 1 ? `${title} ${labels[cur]}` : title,
      artwork: cover ? [{ src: new URL(cover, location.href).href }] : [],
    });
    const many = labels.length > 1;
    action('previoustrack', many ? () => step(-1) : null);
    action('nexttrack', many ? () => step(1) : null);
  }

  // ---------- 截图：手机 App 原生存相册 / 分享识图；桌面复制到剪贴板 / 存下载 ----------
  async function shot(mode = 'save') {
    if (!video.videoWidth || video.readyState < 2) return;
    try {
      const c = document.createElement('canvas');
      c.width = video.videoWidth;
      c.height = video.videoHeight;
      c.getContext('2d').drawImage(video, 0, 0);
      const fname = `${info().title} ${clock(video.currentTime).replace(/:/g, '.')}`.replace(/[\\/:*?"<>|]/g, '_');
      if (phoneApp) {
        const dataUrl = c.toDataURL('image/jpeg', 0.94);
        if (mode === 'share' && window.YSPhone.shareShot) {
          video.pause();
          window.YSPhone.shareShot(dataUrl, `${fname}.jpg`);
          return;
        }
        if (window.YSPhone.saveShot) {
          const ok = window.YSPhone.saveShot(dataUrl, `${fname}.jpg`);
          hint(ok ? t.shotAlbum : t.shotFail, 1600);
          return;
        }
      }
      const png = new Promise((ok, no) => { c.toBlob((b) => (b ? ok(b) : no(new Error('empty'))), 'image/png'); });
      if (navigator.clipboard?.write && window.ClipboardItem) {
        // 图片以 Promise 交进去：点击后马上调用，Safari 才认是用户操作
        await navigator.clipboard.write([new ClipboardItem({ 'image/png': png })]);
        hint(t.shotDone, 1500);
        return;
      }
      // 局域网用 http 打开时浏览器不给写剪贴板，改成存文件
      const a = document.createElement('a');
      a.href = URL.createObjectURL(await png);
      a.download = `${fname}.png`;
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 10000);
      hint(t.shotSaved, 1500);
    } catch { hint(t.shotFail, 2000); }
  }

  // ---------- 全屏 ----------
  const fsEl = () => document.fullscreenElement || document.webkitFullscreenElement;
  const isWeb = () => root.classList.contains('webfs');
  function webFs(v = !isWeb()) {
    root.classList.toggle('webfs', v);
    document.documentElement.classList.toggle('webfs-on', v);
    const b = $('.bp-web');
    if (b) {
      b.innerHTML = v ? ICON.webOff : ICON.web;
      b.dataset.tip = v ? t.webFsOff : t.webFs;
      b.setAttribute('aria-label', b.dataset.tip);
    }
  }
  function fs() {
    if (fsEl()) (document.exitFullscreen || document.webkitExitFullscreen).call(document);
    else if (root.requestFullscreen) root.requestFullscreen().catch(() => {});
    else if (root.webkitRequestFullscreen) root.webkitRequestFullscreen();
    else video.webkitEnterFullscreen?.(); // iPhone 只允许视频自己全屏
  }
  function exitFs() {
    if (fsEl()) { (document.exitFullscreen || document.webkitExitFullscreen).call(document); return true; }
    if (isWeb()) { webFs(false); return true; }
    return false;
  }
  ['fullscreenchange', 'webkitfullscreenchange'].forEach((ev) => on(document, ev, () => {
    const v = !!fsEl();
    root.classList.toggle('bp-fs-on', v);
    const b = $('.bp-fs');
    b.innerHTML = v ? ICON.fsOff : ICON.fs;
    b.dataset.tip = v ? t.fullscreenOff : t.fullscreen;
    b.setAttribute('aria-label', b.dataset.tip);
  }));

  // ---------- 鼠标与触屏手势 ----------
  // 鼠标：单击暂停、双击全屏。
  // 触屏：单击开关控制条；双击左/中/右 = 退5秒 / 暂停继续 / 进5秒；长按 = 2倍速；左右滑 = 拖进度；全屏左/右上下滑 = 亮度/音量
  let clickTimer = 0;
  let suppressClick = 0;
  let holding = false; // 正在长按（右键或手指）2 倍速
  let wasPaused = false; // 长按前是暂停的：按住时播，松开再停回去
  function enterFast() {
    if (holding) return;
    holding = true;
    wasPaused = video.paused;
    video.playbackRate = 2;
    if (wasPaused) video.play().catch(() => {});
    $('.bp-hint').classList.remove('on');
    root.classList.add('bp-fasting');
  }
  function release() {
    if (!holding) return false;
    holding = false;
    video.playbackRate = rate;
    root.classList.remove('bp-fasting');
    if (wasPaused) video.pause();
    return true;
  }

  let g = null;
  let holdTimer = 0;
  on(video, 'contextmenu', (e) => { if (touch) e.preventDefault(); });
  on(video, 'touchstart', (e) => {
    touch = true;
    if (e.touches.length !== 1) { clearTimeout(holdTimer); g = null; release(); showOsd(''); return; }
    const pt = e.touches[0];
    g = { sx: pt.clientX, sy: pt.clientY, mode: null, seekStart: video.currentTime || 0, seekTo: video.currentTime || 0, dur: Number.isFinite(video.duration) ? video.duration : 0, b0: 0.5, v0: video.volume };
    clearTimeout(holdTimer);
    holdTimer = setTimeout(() => {
      if (!g || g.mode) return;
      g.mode = 'fast';
      suppressClick = Date.now() + 450;
      enterFast();
    }, 380);
  }, { passive: true });
  on(video, 'touchmove', (e) => {
    if (!g || e.touches.length !== 1) return;
    const pt = e.touches[0];
    const dx = pt.clientX - g.sx;
    const dy = pt.clientY - g.sy;
    if (!g.mode) {
      if (Math.hypot(dx, dy) < 12) return;
      clearTimeout(holdTimer);
      if (Math.abs(dx) > Math.abs(dy) * 1.15) {
        g.mode = 'seek';
      } else if (fsEl() || isWeb()) {
        const rect = video.getBoundingClientRect();
        if (g.sx < rect.left + rect.width * 0.5) {
          g.mode = 'bright';
          try { g.b0 = window.YSPhone?.getBrightness ? Number(window.YSPhone.getBrightness()) : 0.5; } catch { g.b0 = 0.5; }
          if (!(g.b0 >= 0 && g.b0 <= 1)) g.b0 = 0.5;
        } else {
          g.mode = 'vol';
          try { g.v0 = window.YSPhone?.getVolume ? Number(window.YSPhone.getVolume()) : video.volume; } catch { g.v0 = video.volume; }
          if (!(g.v0 >= 0 && g.v0 <= 1)) g.v0 = video.volume;
        }
      } else {
        g.mode = 'scroll'; // 竖屏普通模式下垂直滑留给页面滚动
        return;
      }
      suppressClick = Date.now() + 450;
    }
    if (g.mode === 'scroll') return;
    e.preventDefault();
    if (g.mode === 'seek' && g.dur > 0) {
      const span = Math.min(180, Math.max(60, g.dur * 0.15));
      const delta = Math.round((dx / Math.max(240, video.clientWidth)) * span);
      g.seekTo = clamp(g.seekStart + delta, 0, Math.max(0, g.dur - 0.5));
      const d = Math.round(g.seekTo - g.seekStart);
      showOsd(`<b>${clock(g.seekTo)}</b> / ${clock(g.dur)}<span>${d >= 0 ? '+' : '−'}${Math.abs(d)}s</span>`);
    } else if (g.mode === 'bright') {
      const b = clamp(g.b0 - dy / Math.max(180, video.clientHeight * 0.65), 0.02, 1);
      try { window.YSPhone?.setBrightness?.(b); } catch {}
      showOsd(`<b>${t.bright}</b> ${Math.round(b * 100)}%`);
    } else if (g.mode === 'vol') {
      const v = clamp(g.v0 - dy / Math.max(180, video.clientHeight * 0.65), 0, 1);
      if (window.YSPhone?.setVolume) { try { window.YSPhone.setVolume(v); } catch {} } else setVol(v, false);
      showOsd(`<b>${t.volume}</b> ${Math.round(v * 100)}%`);
    }
  }, { passive: false });
  ['touchend', 'touchcancel'].forEach((ev) => on(video, ev, () => {
    clearTimeout(holdTimer);
    if (!g) return;
    const cur = g;
    g = null;
    showOsd('');
    if (cur.mode === 'fast') { release(); suppressClick = Date.now() + 450; }
    else if (cur.mode === 'seek') {
      if (ev === 'touchend' && cur.dur > 0) video.currentTime = cur.seekTo;
      suppressClick = Date.now() + 450;
    } else if (cur.mode === 'bright' || cur.mode === 'vol') {
      suppressClick = Date.now() + 450;
    }
  }));

  on(video, 'pointerdown', (e) => { touch = e.pointerType === 'touch'; });
  on(video, 'click', (e) => {
    if (Date.now() < suppressClick) return;
    if (menuOpen()) { closeMenus(); return; }
    if (clickTimer) {
      clearTimeout(clickTimer);
      clickTimer = 0;
      if (touch) {
        const r = video.getBoundingClientRect();
        const k = (e.clientX - r.left) / Math.max(1, r.width);
        if (k < 0.28) seekBy(-SEEK);
        else if (k > 0.72) seekBy(SEEK);
        else toggle();
      } else fs();
      return;
    }
    clickTimer = setTimeout(() => {
      clickTimer = 0;
      if (!touch) toggle(); else if (shown) sleep(); else wake();
    }, 230);
  });
  on(bar, 'mousedown', (e) => e.preventDefault()); // 点按钮不抢焦点，点完空格还是暂停
  on(topBar, 'mousedown', (e) => e.preventDefault());
  const click = (s, fn) => { const el = $(s); if (el) on(el, 'click', () => { wake(); fn(); }); };
  click('.bp-play', toggle);
  click('.bp-big', toggle);
  click('.bp-prev', () => step(-1));
  click('.bp-next', () => step(1));
  click('.bp-web', () => { if (fsEl()) fs(); webFs(); });
  click('.bp-fs', fs);
  click('.bp-back', exitFs);
  click('.bp-shot', () => shot('save'));
  click('.bp-shot-top', () => shot('save'));
  click('.bp-share-top', () => shot('share'));
  click('.bp-explain', () => { sleep(); en?.shot(); });
  click('.bp-explain-top', () => { sleep(); en?.shot(); });
  click('.bp-qa', () => { sleep(); en?.toggle(); });
  click('.bp-qa-top', () => { sleep(); en?.toggle(); });
  click('.bp-pip', () => { (document.pictureInPictureElement ? document.exitPictureInPicture() : video.requestPictureInPicture()).catch(() => {}); });

  function syncEn({ open, count } = {}) {
    ui.querySelectorAll('.bp-qa, .bp-qa-top').forEach((b) => b.classList.toggle('on', !!open));
    ui.querySelectorAll('.bp-badge').forEach((b) => {
      b.hidden = !count;
      b.textContent = count > 99 ? '99' : String(count || '');
    });
  }

  // 弹出菜单：鼠标移上去打开，触屏点开；选完就收
  function closeMenus(except) { ui.querySelectorAll('.bp-pop.open').forEach((p) => { if (p !== except) p.classList.remove('open'); }); }
  function openMenu(p) {
    closeMenus(p);
    p.classList.add('open');
    const cur = p.querySelector('.bp-eplist .on');
    if (cur) cur.parentElement.scrollTop = cur.offsetTop - cur.parentElement.clientHeight / 2 + cur.offsetHeight / 2;
  }
  ui.querySelectorAll('.bp-pop').forEach((p) => {
    let timer = 0;
    on(p, 'pointerenter', (e) => { if (e.pointerType !== 'touch') { clearTimeout(timer); openMenu(p); } });
    on(p, 'pointerleave', (e) => { if (e.pointerType !== 'touch' && !dragging) timer = setTimeout(() => p.classList.remove('open'), 180); });
    on(p.querySelector('.bp-btn'), 'click', () => {
      wake();
      if (p.classList.contains('bp-vol') && !touch) mute();
      else if (touch && p.classList.contains('open')) closeMenus();
      else openMenu(p);
    });
  });
  on(bar, 'pointerdown', (e) => { touch = e.pointerType === 'touch'; }, { capture: true });
  on($('.bp-eplist'), 'click', (e) => {
    const b = e.target.closest('[data-i]');
    if (!b) return;
    closeMenus();
    if (Number(b.dataset.i) !== eps().cur) go(Number(b.dataset.i));
  });
  on($('.bp-rate .bp-menu'), 'click', (e) => {
    const b = e.target.closest('[data-r]');
    if (b) { setRate(Number(b.dataset.r)); closeMenus(); }
  });

  // 拖动：move(事件) 每次移动都调，end(是否有效) 松手时调
  function drag(el, move, end) {
    on(el, 'pointerdown', (e) => {
      if (e.button) return;
      el.setPointerCapture(e.pointerId);
      dragging = true;
      el.classList.add('drag');
      move(e);
    });
    on(el, 'pointermove', (e) => { if (el.classList.contains('drag')) move(e); });
    ['pointerup', 'pointercancel'].forEach((ev) => on(el, ev, () => {
      if (!el.classList.contains('drag')) return;
      el.classList.remove('drag');
      dragging = false;
      end?.(ev === 'pointerup');
      wake();
    }));
  }
  const ratioX = (e) => { const r = prog.getBoundingClientRect(); return clamp((e.clientX - r.left) / r.width, 0, 1); };
  function tip(k) {
    const el = $('.bp-tip');
    el.textContent = clock(k * (video.duration || 0));
    const half = el.offsetWidth / 2;
    el.style.left = `${clamp(k * prog.clientWidth, half, prog.clientWidth - half)}px`;
  }
  on(prog, 'pointermove', (e) => tip(ratioX(e)));
  drag(prog, (e) => { dragAt = ratioX(e); tip(dragAt); paint(); }, (ok) => {
    if (ok && Number.isFinite(video.duration)) video.currentTime = dragAt * video.duration;
    paint();
  });
  drag($('.bp-vrail'), (e) => { const r = $('.bp-vrail').getBoundingClientRect(); setVol((r.bottom - e.clientY) / r.height); },
    () => { if (!ui.querySelector('.bp-vol').matches(':hover')) closeMenus(); });

  // ---------- 键盘 ----------
  // 空格暂停；左右 5 秒，长按右键 2 倍速；上下音量（点过播放器或全屏时，否则留给页面滚动）；
  // F 全屏、M 静音、S 截图、Q 截图讲解（有讲解栏时）、E 开关讲解栏；[ ] 切集；F7 上一集、F8/F9 下一集（要按住 fn，直接按走上面的媒体键）
  let active = false; // 最后一次点的是不是播放器
  on(document, 'pointerdown', (e) => { active = root.contains(e.target); }, { capture: true });
  const typing = () => { const el = document.activeElement; return /^(INPUT|TEXTAREA|SELECT)$/.test(el?.tagName || '') || el?.isContentEditable; };
  let rightDown = false;
  const KEYS = {
    Space: (e) => { if (!e.repeat) toggle(); },
    ArrowLeft: () => seekBy(-SEEK),
    // 单击在松开时才快进；按住不放就切 2 倍速，不跳 5 秒
    ArrowRight: (e) => {
      rightDown = true;
      if (!e.repeat || holding) return;
      enterFast();
    },
    ArrowUp: () => setVol((video.muted ? 0 : video.volume) + 0.1, true),
    ArrowDown: () => setVol((video.muted ? 0 : video.volume) - 0.1, true),
    KeyF: (e) => { if (!e.repeat) fs(); },
    KeyS: (e) => { if (!e.repeat) shot('save'); },
    KeyM: (e) => { if (!e.repeat) mute(true); },
    ...(en ? { KeyQ: (e) => { if (!e.repeat) en.shot(); }, KeyE: (e) => { if (!e.repeat) en.toggle(); } } : {}),
    BracketLeft: (e) => { if (!e.repeat) step(-1); },
    BracketRight: (e) => { if (!e.repeat) step(1); },
  };
  KEYS.F7 = KEYS.BracketLeft;
  KEYS.F8 = KEYS.BracketRight;
  KEYS.F9 = KEYS.BracketRight;
  on(document, 'keydown', (e) => {
    if (e.metaKey || e.ctrlKey || e.altKey || e.shiftKey || typing()) return;
    if (e.code === 'Escape' && en?.isOpen() && !fsEl()) { en.close(); return; }
    if (e.code === 'Escape' && isWeb() && !fsEl()) { webFs(false); return; }
    const fn = KEYS[e.code];
    if (!fn) return;
    if ((e.code === 'ArrowUp' || e.code === 'ArrowDown') && !active && !isWeb() && !fsEl()) return;
    e.preventDefault();
    e.stopPropagation();
    fn(e);
  }, { capture: true });
  on(document, 'keyup', (e) => {
    if (e.code !== 'ArrowRight' || !rightDown) return;
    rightDown = false;
    e.preventDefault();
    e.stopPropagation();
    if (!release()) seekBy(SEEK);
  }, { capture: true });
  // 窗口失焦时松开的按键收不到 keyup，补一下恢复倍速
  on(window, 'blur', () => { rightDown = false; release(); });

  setRate(1, false);
  paintPlay();
  paintVol();
  root.classList.add('bp-idle');

  return {
    fs,
    isFs: () => !!fsEl() || isWeb(),
    exitFs,
    episode,
    hint,
    seekBy,
    shot,
    syncEn,
    // 浏览器不让自动播放（比如直接刷新页面）：中间放一个大播放键
    blocked() { $('.bp-big').hidden = false; },
    destroy() {
      ac.abort();
      clearTimeout(hideTimer);
      clearTimeout(hintTimer);
      clearTimeout(clickTimer);
      clearTimeout(holdTimer);
      try { window.YSPhone?.keepScreenOn?.(false); } catch {}
      document.documentElement.classList.remove('webfs-on');
      action('previoustrack', null);
      action('nexttrack', null);
      if (ms) ms.metadata = null;
    },
  };
}
