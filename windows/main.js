'use strict';

const { app, BrowserWindow, WebContentsView, ipcMain, shell, session, screen } = require('electron');
const path = require('path');
const fs = require('fs');

/* ------------------------------------------------------------------ *
 * 央视频 TV · Windows 桌面版
 * 左侧电台列表 + 右侧真实 Chromium 内核播放窗口（非 iframe，
 * 因为 yangshipin.cn 返回 `Content-Security-Policy: frame-ancestors 'self'`）
 * ------------------------------------------------------------------ */

// 侧栏宽度 / 标题栏高度：必须与 ui/index.html 里的 --side / --title 完全一致，
// 否则播放器视图（WebContentsView）会和侧栏错开，露出空白或压住列表。
const SIDEBAR_W = 268;
const TITLEBAR_H = 46;
const HOME = 'https://www.yangshipin.cn/tv/home?pid=';

// 去掉 UA 里的 Electron 标记，避免站点识别为非标准浏览器
const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';

app.setName('央视频TV');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

/*
 * 沙箱兼容（本机实测结论）：
 * 这台机器上 Chromium 的渲染/GPU 沙箱起不来，表现有两种，且时好时坏 ——
 *   ① 启动 4 秒后整个进程直接退出（0x80000003，GPU process isn't usable）；
 *   ② 窗口能开、侧栏能画，但播放视图整块空白（capturePage 返回空图，无任何报错）。
 * 参数矩阵实测：--disable-gpu 无效，--disable-gpu-sandbox 不够，
 * 只有 --no-sandbox 能让四种组合全部稳定渲染。硬件加速仍然保留。
 * 结论：默认就带 --no-sandbox。想用标准沙箱（更安全）就设 YSP_STANDARD_SANDBOX=1，
 * 那时才会启用下面的渲染自检，自检失败会自动落标记并降级重启一次。
 */
const compatMark = path.join(app.getPath('userData'), 'compat-no-sandbox.flag');
const wantStandard = process.env.YSP_STANDARD_SANDBOX === '1';
let useCompat = !wantStandard;
if (wantStandard) {
  try {
    useCompat = fs.existsSync(compatMark);
  } catch (_) {}
}

if (useCompat) {
  app.commandLine.appendSwitch('no-sandbox');
  app.commandLine.appendSwitch('disable-gpu-sandbox');
}

app.commandLine.appendSwitch('disable-features', 'HardwareMediaKeyHandling');
app.userAgentFallback = UA;

const CHANNELS = JSON.parse(fs.readFileSync(path.join(__dirname, 'channels.json'), 'utf8'));

// 注入到播放页的脚本：fill.js = 铺满（只改 CSS），tvui.js = 全屏时的浮层换台条
const FILL_SRC =
  fs.readFileSync(path.join(__dirname, 'ui', 'fill.js'), 'utf8') +
  '\n' +
  fs.readFileSync(path.join(__dirname, 'ui', 'tvui.js'), 'utf8');

/**
 * 扁平化频道表（顺序与侧栏「全部」分组一致），
 * 供沉浸模式下的浮层换台条做上一台/下一台。
 */
const FLAT = (() => {
  const seen = new Set();
  const out = [];
  for (const g of (CHANNELS && CHANNELS.groups) || []) {
    for (const c of g.channels || []) {
      const k = c.pid + '|' + c.name;
      if (seen.has(k)) continue;
      seen.add(k);
      out.push(c);
    }
  }
  return out;
})();

function flatIndex(pid) {
  const p = String(pid || '');
  for (let i = 0; i < FLAT.length; i++) if (String(FLAT[i].pid) === p) return i;
  return -1;
}

function isVipChannel(pid) {
  const i = flatIndex(pid);
  return i >= 0 && !!FLAT[i].vip;
}

let win = null;
let player = null;
let overlay = null; // 切台时的 loading 遮罩层（盖在播放器之上）
let immersive = false; // 全屏/沉浸模式：隐藏侧栏，播放器铺满
/**
 * 全屏"粘性"：换台时必须留在全屏里。
 * 站点播放器自带的「全屏」走 HTML5 requestFullscreen，而换台/刷新会让页面导航，
 * 全屏会被浏览器丢掉 —— 表现为"全屏下切一台就跳回小窗"。这里记住用户的意图，
 * 等新页面加载完再自己进回去；期间也不要让 immersive 掉下来。
 */
let wantHtmlFs = false; // 用户是通过站点播放器的「全屏」进来的
let fsSwitching = false; // 正在换台/刷新（这段时间掉全屏是导航导致的，不算用户操作）
let fsReenterTimer = null;
let forcePlayerUI = false; // 调试用：不沉浸也把页内换台条亮起来（YSP_TVUI_NOFS=2）
let currentPid = '';
let lastPid = '600108442';
let fillEnabled = true; // 铺满模式（默认开）
let autoFitted = false; // 是否已经自动适配过窗口比例

const stateFile = path.join(app.getPath('userData'), 'window-state.json');

function log(...a) {
  if (process.env.YSP_DEBUG) console.log('[ysp]', ...a);
}

function loadWinState() {
  const def = { width: 1360, height: 840, x: undefined, y: undefined, maximized: false };
  try {
    const s = JSON.parse(fs.readFileSync(stateFile, 'utf8'));
    if (s && s.lastPid) lastPid = String(s.lastPid);
    if (s && typeof s.fill === 'boolean') fillEnabled = s.fill;
    if (s && s.autoFitted) autoFitted = true;
    if (s && s.width > 600 && s.height > 400) {
      return { width: s.width, height: s.height, x: s.x, y: s.y, maximized: !!s.maximized };
    }
  } catch (_) {}
  return def;
}

function saveWinState() {
  if (!win || win.isDestroyed()) return;
  try {
    const b = win.getNormalBounds ? win.getNormalBounds() : win.getBounds();
    fs.writeFileSync(
      stateFile,
      JSON.stringify({
        x: b.x,
        y: b.y,
        width: b.width,
        height: b.height,
        maximized: win.isMaximized(),
        lastPid,
        fill: fillEnabled,
        autoFitted,
      })
    );
  } catch (_) {}
}

function layout() {
  if (!win || win.isDestroyed() || !player) return;
  const [w, h] = win.getContentSize();
  const box = immersive
    ? { x: 0, y: 0, width: Math.max(1, w), height: Math.max(1, h) }
    : {
        x: SIDEBAR_W,
        y: TITLEBAR_H,
        width: Math.max(1, w - SIDEBAR_W),
        height: Math.max(1, h - TITLEBAR_H),
      };
  player.setBounds(box);
  if (overlay) overlay.setBounds(box);
}

/* ------------------------------------------------------------------ *
 * 切台过渡遮罩（overlay）
 *
 * 换台/进全屏时，站点要重新拉流，中间有几秒纯黑或花屏，直接暴露出来很生硬。
 * 做法：在播放器正上方盖一层同尺寸的 WebContentsView（loading.html），
 * 黑底 + 央字标 + 旋转环 + 滑动条，视频真正出现后再淡出露出画面。
 * 遮罩只覆盖播放器区域（跟 player 同一 box），侧栏始终可点，随时能再切台。
 * ------------------------------------------------------------------ */

let overlayReady = false;
let overlayShowing = false;
let overlayPending = null; // 遮罩页还没就绪时，先把调用排一下队
let loadSeq = 0; // 每次显示/隐藏递增，防止晚到的 hide 把新遮罩一起收掉
let loadingTimer = null;
let loadingSince = 0;
let settleTimer = null; // 进/退全屏时"等播放器落位"的轮询计时器

function createOverlay() {
  overlay = new WebContentsView({
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      backgroundThrottling: false,
    },
  });
  overlay.setBackgroundColor('#0b0d11');
  overlay.setVisible(false);
  win.contentView.addChildView(overlay); // 后加 = 盖在 player 之上
  hookKeys(overlay.webContents); // 遮罩亮着时鼠标点在上面，快捷键不能失灵
  const wc = overlay.webContents;
  wc.once('did-finish-load', () => {
    overlayReady = true;
    log('overlay: ready');
    if (overlayPending) {
      const p = overlayPending;
      overlayPending = null;
      p();
    }
  });
  wc.on('did-fail-load', () => {
    overlayReady = false;
  });
  overlay.webContents.loadFile(path.join(__dirname, 'ui', 'loading.html'));
  try {
    overlay.setBorderRadius(0);
  } catch (_) {}
}

/** 往遮罩页里抛 __show / __hide / __error（页面没就绪就排队等一次） */
function overlayCall(fn, arg) {
  if (!overlay || overlay.webContents.isDestroyed()) return;
  const run = () =>
    overlay.webContents
      .executeJavaScript('window.' + fn + '(' + JSON.stringify(arg === undefined ? '' : arg) + ')', true)
      .catch(() => {});
  if (!overlayReady) {
    overlayPending = run;
    return;
  }
  run();
}

/**
 * 切台静音：换台那几秒，旧页面还在响、新页面又会提前起播，
 * 露出来很吵。从盖上遮罩开始静音，等画面真出来（遮罩收掉）再放开。
 * 只动 video 的 muted，不动音量，所以用户自己的音量设置不受影响。
 */
let playerMuted = false;
function mutePlayer(on) {
  const next = !!on;
  if (playerMuted === next) return;
  playerMuted = next;
  if (player && !player.webContents.isDestroyed()) {
    player.webContents.setAudioMuted(next);
    log('mute ->', next);
  }
}

/** 频道名（用来在遮罩上显示"正在切换到 XXX"） */
function channelName(pid) {
  const p = String(pid || '');
  const gs = (CHANNELS && CHANNELS.groups) || [];
  for (const g of gs) {
    for (const c of g.channels || []) {
      if (String(c.pid) === p) return c.name || '';
    }
  }
  return '';
}

/**
 * 显示切台/切换过渡遮罩。
 *
 * @param {string} name  电台名
 * @param {boolean} brief true 用于纯布局切换（进/退全屏）——画面一直在播、不该静音，
 *                        但也同样「等播放器落位再收」，不再固定 0.9 秒硬收，
 *                        这样跟换台的过渡是同一套节奏（YSP 一致）。
 *                        false 用于换台加载——等视频出来再收，兜底 18 秒。
 */
function showLoading(name, brief) {
  // brief 只用于进/退全屏这种纯布局切换，画面一直在播，不静音
  if (!brief) mutePlayer(true);
  if (!overlay || overlay.webContents.isDestroyed()) return;
  loadSeq++;
  clearTimeout(loadingTimer);
  clearInterval(settleTimer);
  settleTimer = null;
  loadingSince = Date.now();
  overlayShowing = true;
  overlay.setVisible(true);
  overlayCall('__show', name || '');
  log('overlay: show', name || '(无名)', brief ? 'brief' : '');
  layout(); // 可能正好在切全屏，尺寸得跟上
  loadingTimer = setTimeout(hideLoading, 18000); // 两种场景统一 18 秒兜底
  if (brief) waitPlayerSettled();                // 布局过渡：等播放器落位就收
}

/** 窗口尺寸真的变完之后，重新量一次"播放器是否落位"（进出全屏走这条路） */
function settleAfterWindowResize() {
  if (!overlayShowing) return;
  layout();
  waitPlayerSettled();
}

/**
 * 等播放器"落位"。
 * 进/退全屏只是布局变化，没有新的加载事件可等，所以直接盯 <video> 的盒子：
 * 连续两次数值一致 = 新尺寸已经生效、画面稳住了。稳住就收遮罩，
 * 跟换台"等 <video> 出现再收"是同一个思路，过渡节奏也就一致了。
 */
function waitPlayerSettled() {
  const seq = loadSeq;
  let last = '';
  let stable = 0;
  let tries = 0;
  const probe = () =>
    player.webContents
      .executeJavaScript(
        // 取面积最大的那个 <video>（页面里可能还有广告/预览的小视频）
        '(function(){var vs=document.querySelectorAll("video");if(!vs.length)return "";' +
          'var best=null,ba=0;for(var i=0;i<vs.length;i++){' +
          'var r=vs[i].getBoundingClientRect();var a=r.width*r.height;' +
          'if(a>ba){ba=a;best=r;}}' +
          'if(!best)return "";' +
          'return Math.round(best.width)+"x"+Math.round(best.height);})()',
        true
      )
      .catch(() => '');
  settleTimer = setInterval(async () => {
    if (seq !== loadSeq) {
      clearInterval(settleTimer);
      settleTimer = null;
      return; // 期间又换了台，交给那一次接管
    }
    tries++;
    const cur = await probe();
    if (cur && cur === last) stable++;
    else stable = 0;
    last = cur;
    if ((stable >= 1 && tries >= 2) || tries > 16) {
      clearInterval(settleTimer);
      settleTimer = null;
      log('overlay: player settled at', cur || '(no-video)', 'try', tries);
      hideLoading();
    }
  }, 170);
}

/**
 * 过渡遮罩的最短呈现时间。
 * loading.html 里那个转圈是 0.85 秒一圈，短于这个时长就会看起来像"闪了一下"，
 * 而不是一次过渡。换台和进/退全屏共用这个下限 —— 两种过渡的观感才一致。
 */
const OVERLAY_MIN_MS = 900;

function hideLoading() {
  mutePlayer(false); // 画面就位，声音可以放出来
  clearInterval(settleTimer); // 收遮罩了就别再轮询了
  settleTimer = null;
  if (!overlay || overlay.webContents.isDestroyed()) return;
  if (!overlayShowing) return; // 已经收掉了，别重复跑
  // 调试开关：YSP_OVERLAY_HOLD=1 时把遮罩钉住，方便截图确认（正常使用不会设）
  if (process.env.YSP_OVERLAY_HOLD) {
    log('overlay: hold (YSP_OVERLAY_HOLD)');
    return;
  }
  clearTimeout(loadingTimer);
  loadingTimer = null;
  const seq = loadSeq;
  overlayShowing = false; // 立刻置位，重复调用直接挡掉；期间若又切台，loadSeq 会变，下面的回调自动失效
  // 没转满一圈就再多等一会儿
  const wait = Math.max(0, OVERLAY_MIN_MS - (Date.now() - loadingSince));
  setTimeout(() => {
    if (seq !== loadSeq) return; // 期间又切了一次台，别收错
    overlayCall('__hide', '');
    log('overlay: hide');
    setTimeout(() => {
      if (seq !== loadSeq) return;
      if (overlay && !overlay.webContents.isDestroyed()) overlay.setVisible(false);
    }, 420); // 配合 loading.html 的 .38s 淡出
  }, wait);
}

/** 打不开时把原因写在遮罩上，不让人对着黑屏干等 */
function showLoadError(msg) {
  mutePlayer(true); // 打不开就别出声了
  if (!overlay || overlay.webContents.isDestroyed()) return;
  loadSeq++;
  clearTimeout(loadingTimer);
  loadingTimer = null;
  clearInterval(settleTimer);
  settleTimer = null;
  loadingSince = Date.now();
  overlayShowing = true;
  overlay.setVisible(true);
  overlayCall('__error', msg || '');
  log('overlay: error', msg || '');
  layout();
}

/* ------------------------------------------------------------------ *
 * 登录（有些电台要 VIP，必须先登录）
 *
 * 站点把登录做成一个页面内弹窗（sapi.yangshipin.cn/.../yspLogin.min.js），
 * 没有独立的登录 URL，所以直接调它自己的 SDK：
 *   window.yspLogin.default.signin()   -> 弹出「短信登录 / 微信扫码」框
 *   .isSigned() -> Promise<bool>       -> 是否已登录
 *   .info()     -> Promise<用户信息>   -> 昵称/手机号
 * 弹窗画在播放视图里，正好覆盖在画面上，侧栏不受影响、随时能继续切台。
 * 登录 Cookie 落在默认 session，播放页刷新后即为登录态，VIP 台就能看了。
 * ------------------------------------------------------------------ */

let loginSigned = false;
let loginNick = '';

/** 读取登录态（页面里没挂 SDK 时返回 null，什么都不改） */
async function readLoginState() {
  if (!player || player.webContents.isDestroyed()) return;
  let r = null;
  try {
    r = await player.webContents.executeJavaScript(
      '(function(){var L=window.yspLogin&&window.yspLogin.default;' +
        'if(!L||typeof L.isSigned!=="function")return null;' +
        'return Promise.resolve(L.isSigned()).then(function(s){' +
        'if(!s)return {signed:false,nick:""};' +
        'return Promise.resolve(typeof L.info==="function"?L.info():null).then(function(i){' +
        'var n="";var ws=["nickName","nickname","nick","userName","username","mobile","phone","account"];' +
        'function dig(o){for(var k=0;k<ws.length;k++){var v=o[ws[k]];if(typeof v==="string"&&v)return v;}return "";}' +
        'try{if(i&&typeof i==="object"){n=dig(i);if(!n&&i.data&&typeof i.data==="object")n=dig(i.data);}' +
        'if(!n&&i&&i.userInfo&&typeof i.userInfo==="object")n=dig(i.userInfo);}catch(e){}' +
        'if(/^1[0-9]{10}$/.test(n))n=n.slice(0,3)+"****"+n.slice(7);' +
        'return {signed:true,nick:n};}).catch(function(){return {signed:true,nick:""};});' +
        '}).catch(function(){return null;});})()',
      true
    );
  } catch (_) {
    return;
  }
  if (!r || typeof r !== 'object') return;
  const nick = typeof r.nick === 'string' ? r.nick : '';
  if (!!r.signed === loginSigned && nick === loginNick) return;
  loginSigned = !!r.signed;
  loginNick = nick;
  log('login ->', loginSigned, loginNick);
  broadcastLoginState();
  syncPlayerUI();
}

function broadcastLoginState(extra) {
  if (win && !win.isDestroyed()) {
    win.webContents.send('tv:login-state', {
      signed: loginSigned,
      nick: loginNick,
      vip: isVipChannel(currentPid),
      ...(extra || {}),
    });
  }
}

/** 点「登录」：调用站点 SDK 弹出登录框 */
function openLogin() {
  if (!player || player.webContents.isDestroyed()) return;
  player.webContents
    .executeJavaScript(
      '(function(){var L=window.yspLogin&&window.yspLogin.default;' +
        'if(!L||typeof L.signin!=="function")return "no-sdk";' +
        'L.signin();return "ok";})()',
      true
    )
    .then((r) => {
      log('login open ->', r);
      // 用户可能几秒内就登录好了，之后一小段时间多查几次
      [2500, 5000, 9000, 14000].forEach((ms) => setTimeout(readLoginState, ms));
      if (r !== 'ok') broadcastLoginState({ error: 'no-sdk' });
    })
    .catch((e) => log('login open failed:', e.message));
}

/** 退出登录：清掉 Cookie，再刷新一次让 VIP 遮罩重新判断 */
function logout() {
  if (!player || player.webContents.isDestroyed()) return;
  player.webContents
    .executeJavaScript(
      '(function(){var L=window.yspLogin&&window.yspLogin.default;' +
        'if(!L||typeof L.signout!=="function")return "no-sdk";L.signout();return "ok";})()',
      true
    )
    .then((r) => {
      log('logout ->', r);
      setTimeout(() => {
        if (!player || player.webContents.isDestroyed()) return;
        showLoading(channelName(currentPid), true);
        player.webContents.reload();
        setTimeout(readLoginState, 3000);
      }, 1200);
    })
    .catch(() => {});
}

/* ------------------------------------------------------------------ *
 * 沉浸（全屏）模式下的浮层换台条
 *
 * 侧栏在全屏时被隐藏，画面里必须有换台手段。控件画在页面内（见 ui/tvui.js），
 * 这里只负责把「开/关、当前电台名、序号、登录态」这几点同步进去。
 * ------------------------------------------------------------------ */
function syncPlayerUI() {
  if (!player || player.webContents.isDestroyed()) return;
  const i = flatIndex(currentPid);
  const payload = {
    on: immersive || forcePlayerUI,
    name: channelName(currentPid),
    idx: i >= 0 ? i + 1 : 0,
    total: FLAT.length,
    signed: loginSigned,
    nick: loginNick,
  };
  player.webContents
    .executeJavaScript(
      'window.__yspTvUI ? window.__yspTvUI(' + JSON.stringify(payload) + ') : "no-ui"',
      true
    )
    .then((r) => log('player-ui ->', r, JSON.stringify(payload)))
    .catch(() => {});
}

/** 沉浸模式下换台（上一台 / 下一台），顺序跟侧栏「全部」一致 */
function stepChannel(delta) {
  if (!FLAT.length) return;
  let i = flatIndex(currentPid);
  if (i < 0) i = 0;
  i = (i + delta + FLAT.length) % FLAT.length;
  play(FLAT[i].pid);
}

/** 几何自检：打印窗口/DIP/视图/页面的真实尺寸，用来定位 DPI 缩放偏差 */
function logGeometry() {
  if (!process.env.YSP_GEOM || !win || win.isDestroyed()) return;
  setTimeout(async () => {
    try {
      const disp = screen.getPrimaryDisplay();
      log('geom: scaleFactor', disp.scaleFactor, 'workArea', JSON.stringify(disp.workAreaSize));
      if (overlay) {
        log('geom: overlay.bounds', JSON.stringify(overlay.getBounds()));
        log('geom: overlay title ', overlay.webContents.getTitle());
        const ov = await overlay.webContents.capturePage();
        log('geom: overlay shot  ', JSON.stringify(ov.getSize()));
      }
      if (player) {
        const ps = await player.webContents.capturePage();
        log('geom: player shot   ', JSON.stringify(ps.getSize()));
      }
      log('geom: win.getContentSize', JSON.stringify(win.getContentSize()),
          'getBounds', JSON.stringify(win.getBounds()));
      log('geom: UI innerWidth', await win.webContents.executeJavaScript('innerWidth + "x" + innerHeight', true));
      if (player) {
        log('geom: player.bounds', JSON.stringify(player.getBounds()));
        log('geom: player innerWidth', await player.webContents.executeJavaScript('innerWidth + "x" + innerHeight', true));
      }
      if (overlay) {
        log('geom: overlay.bounds', JSON.stringify(overlay.getBounds()));
        log('geom: overlay innerWidth', await overlay.webContents.executeJavaScript('innerWidth + "x" + innerHeight', true));
      }
    } catch (e) {
      log('geom failed:', e.message);
    }
  }, 3000);
}

/**
 * 调试用：YSP_BURST=<目录> 时，从 YSP_BURST_START 起每隔 YSP_BURST_GAP
 * 连拍 N 张播放视图（capturePage 能抓到 GPU 合成的视频画面，PrintWindow 抓不到）。
 */
function maybeBurstShots() {
  const dir = process.env.YSP_BURST;
  if (!dir) return;
  const n = Number(process.env.YSP_BURST_N || 12);
  const gap = Number(process.env.YSP_BURST_GAP || 1500);
  const start = Number(process.env.YSP_BURST_START || 8000);
  setTimeout(async () => {
    try { fs.mkdirSync(dir, { recursive: true }); } catch (_) {}
    const t0 = Date.now();
    for (let i = 0; i < n; i++) {
      try {
        const img = await player.webContents.capturePage();
        fs.writeFileSync(path.join(dir, 'f' + String(i).padStart(2, '0') + '.png'), img.toPNG());
        log('burst', i, 'at', Math.round((Date.now() - t0) / 100) / 10 + 's');
      } catch (e) {
        log('burst fail', i, e.message);
      }
      await new Promise((r) => setTimeout(r, gap));
    }
    log('burst done ->', dir);
    if (process.env.YSP_BURST_EXIT) app.exit(0);
  }, start);
}

/**
 * 调试用：YSP_PROBE=<输出路径> 时，把 probe.js 注入播放页，
 * 稍后把它写进 window.__yspProbeResult 的诊断结果落盘再退出。
 * 配合把鼠标真的移到播放区上（:hover 状态），用来定位鼠标悬停时出现的那层灰。
 */
function maybeProbeDom() {
  const out = process.env.YSP_PROBE;
  if (!out) return;
  const at = Number(process.env.YSP_PROBE_DELAY || 20000);
  setTimeout(async () => {
    try {
      const file = process.env.YSP_PROBE_FILE || 'probe.js';
      const varName = process.env.YSP_PROBE_VAR || '__yspProbeResult';
      const src = fs.readFileSync(path.join(__dirname, 'ui', file), 'utf8');
      const r1 = await player.webContents.executeJavaScript(src, true);
      log('probe inject ->', r1, file);
      await new Promise((res) => setTimeout(res, 2500));
      const r2 = await player.webContents.executeJavaScript('window.' + varName + ' || "null"', true);
      fs.writeFileSync(out, r2);
      log('probe saved ->', out, String(r2).length);
    } catch (e) {
      log('probe failed:', e.message);
    }
    app.exit(0);
  }, at);
}

/**
 * 调试用：YSP_SWITCH_AT="12000:600001859" 表示启动 12 秒后自动切到该电台，
 * 用来观察「切台 -> 遮罩 -> 静音 -> 画面出来 -> 恢复声音」整条链路。
 */
function maybeAutoSwitch() {
  const v = process.env.YSP_SWITCH_AT;
  if (!v) return;
  const parts = String(v).split(':');
  const ms = Number(parts[0]) || 10000;
  const pid = parts[1] || '600001859';
  setTimeout(() => {
    log('auto-switch ->', pid);
    play(pid);
  }, ms);
}

/** 调试用：YSP_MUTE_TRACE=1 时定期打印静音状态 */
function maybeMuteTrace() {
  if (!process.env.YSP_MUTE_TRACE) return;
  let n = 0;
  const t = setInterval(() => {
    n++;
    log('mute-trace', 'tick' + n, 'flag=' + playerMuted,
        'audio=' + (player && !player.webContents.isDestroyed() ? player.webContents.isAudioMuted() : 'n/a'));
    if (n >= 16) clearInterval(t);
  }, 1500);
}

/**
 * 调试用：YSP_LOGIN_AT=9000 时，启动 9 秒后在播放页里调一次站点的登录 SDK，
 * 看看 signin() 会不会弹出登录框、以及在"铺满"层之上看不看得见。
 */
function maybeLoginDemo() {
  const at = process.env.YSP_LOGIN_AT;
  if (!at) return;
  setTimeout(async () => {
    const js = '(function(){try{' +
      'var L=window.yspLogin&&window.yspLogin.default;' +
      'if(!L)return "no-sdk";' +
      'var r={isSigned:L.isSigned,typeofSignin:typeof L.signin,' +
      'hasInfo:!!L.info,keys:Object.keys(L).slice(0,20)};' +
      'if(typeof L.signin==="function"){L.signin();r.called="signin";}' +
      'return JSON.stringify(r);}catch(e){return "err:"+e.message}})()';
    const r = await player.webContents.executeJavaScript(js, true).catch((e) => 'x:' + e.message);
    log('login demo ->', r);
  }, Number(at) || 9000);
}

function createWindow() {
  const st = loadWinState();
  autoFitPending = fillEnabled && !autoFitted;

  win = new BrowserWindow({
    width: st.width,
    height: st.height,
    x: st.x,
    y: st.y,
    minWidth: 820,
    minHeight: 560,
    frame: false,
    show: false,
    backgroundColor: '#06070a',
    title: '央视频 TV',
    icon: path.join(__dirname, 'icon.ico'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
    },
  });

  win.loadFile(path.join(__dirname, 'ui', 'index.html'));

  player = new WebContentsView({
    webPreferences: {
      preload: path.join(__dirname, 'player-preload.js'), // 给页内浮层控件一条回到主进程的路
      contextIsolation: true,
      nodeIntegration: false,
      backgroundThrottling: false,
      autoplayPolicy: 'no-user-gesture-required',
    },
  });
  win.contentView.addChildView(player);

  const wc = player.webContents;
  wc.setUserAgent(UA);
  hookKeys(wc);
  hookKeys(win.webContents);

  createOverlay();

  wc.on('did-finish-load', () => {
    if (!win.isDestroyed()) win.webContents.send('tv:nav', { canGoBack: wc.canGoBack() });
    startFillWatch();
    scheduleRenderSelfCheck();
    readLoginState();
  });
  wc.on('dom-ready', () => startFillWatch());

  // 站内跳转留在播放器里，外链交给系统浏览器
  wc.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\/([a-z0-9-]+\.)*yangshipin\.cn(\/|$)/i.test(url)) {
      wc.loadURL(url);
      return { action: 'deny' };
    }
    if (/^https?:/i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });

  wc.on('will-navigate', (e, url) => {
    if (!/^https?:/i.test(url)) e.preventDefault();
  });

  // 页面内 HTML5 全屏（视频全屏按钮）
  wc.on('enter-html-full-screen', () => {
    wantHtmlFs = true;
    fsSwitching = false;
    setImmersive(true);
  });
  wc.on('leave-html-full-screen', () => {
    if (fsSwitching) {
      // 换台/刷新会导航，HTML5 全屏必然被丢掉 —— 这不是用户要退全屏，
      // 先按住不退，等新页面起来再自己进回去。
      wantHtmlFs = true;
      log('fs: html-fullscreen dropped by navigation, keep immersive');
      return;
    }
    wantHtmlFs = false;
    setImmersive(false);
  });

  // 状态回调：加载中 / 标题
  wc.on('did-start-loading', () => {
    if (!win.isDestroyed()) win.webContents.send('tv:loading', true);
  });
  wc.on('did-stop-loading', () => {
    if (!win.isDestroyed()) win.webContents.send('tv:loading', false);
    // 兜底：关了铺满时没有 <video> 检测信号，页面停稳后稍等就收遮罩
    if (!fillEnabled) {
      setTimeout(() => {
        hideLoading();
        scheduleFsReenter();
      }, 900);
    }
  });
  wc.on('did-fail-load', (_e, code, desc, url, isMainFrame) => {
    if (isMainFrame && code !== -3 && !win.isDestroyed()) {
      win.webContents.send('tv:error', { code, desc, url });
      showLoadError(desc);
    }
  });
  wc.on('page-title-updated', (_e, title) => {
    if (!win.isDestroyed()) win.webContents.send('tv:title', title);
  });

  let revealed = false;
  const reveal = () => {
    if (revealed || !win || win.isDestroyed()) return;
    revealed = true;
    log('reveal: showing window');
    if (st.maximized) win.maximize();
    win.show();
    win.focus();
    win.setAlwaysOnTop(true);
    win.setAlwaysOnTop(false);
    layout();
    // 恢复上次观看的电台，首次运行回落到用户给的默认台（CCTV-6）
    play(process.env.YSP_PID || lastPid);
  };
  win.once('ready-to-show', reveal);
  win.webContents.once('did-finish-load', () => setTimeout(reveal, 300));
  setTimeout(reveal, 2500);
  setTimeout(layout, 3200);

  win.on('resize', layout);
  win.on('maximize', () => {
    layout();
    win.webContents.send('tv:maximized', true);
  });
  win.on('unmaximize', () => {
    layout();
    win.webContents.send('tv:maximized', false);
  });
  // 进出全屏这条过渡要等窗口尺寸真的变完，再量播放器落位 —— 否则量到的是旧尺寸
  win.on('enter-full-screen', () => {
    win.webContents.send('tv:fullscreen', true);
    settleAfterWindowResize();
  });
  win.on('leave-full-screen', () => {
    win.webContents.send('tv:fullscreen', false);
    settleAfterWindowResize();
  });
  win.on('close', saveWinState);
  win.on('closed', () => {
    win = null;
    player = null;
  });
}

function play(pid) {
  if (!player || !pid) return;
  currentPid = String(pid);
  lastPid = currentPid;
  saveWinState();
  // 换台：先盖上过渡遮罩，等视频真正出现（fill 检测到 <video>）再淡出
  log('play ->', currentPid, channelName(currentPid), (new Error().stack || '').split('\n')[2]);
  showLoading(channelName(currentPid));
  // 换台 = 导航，站点自己的 HTML5 全屏会被浏览器丢掉。先立个旗标，
  // 告诉 leave-html-full-screen 别把这当成"用户退全屏"，等新页面起来再进回去。
  markSwitching(immersive);
  player.webContents.loadURL(HOME + encodeURIComponent(currentPid));
  if (win && !win.isDestroyed()) win.webContents.send('tv:current', currentPid);
  broadcastLoginState(); // 顺带把「这台是不是 VIP」告诉侧栏，好提示登录
}

/**
 * 键盘焦点通常落在播放器那个 WebContents 上，渲染进程的 keydown 收不到，
 * 所以在主进程用 before-input-event 统一接管切台快捷键。
 */
function hookKeys(wc) {
  wc.on('before-input-event', (event, input) => {
    if (process.env.YSP_KEY_TRACE && input.type === 'keyDown' && !input.isAutoRepeat) {
      log('key <-', input.key, (new Error().stack || '').split('\n')[2]);
    }
    if (input.type !== 'keyDown' || input.isAutoRepeat) return;
    if (input.control || input.alt || input.meta) return;
    const k = input.key;
    if (k === 'PageDown' || k === ']') {
      event.preventDefault();
      if (win && !win.isDestroyed()) win.webContents.send('tv:step', 1);
    } else if (k === 'PageUp' || k === '[') {
      event.preventDefault();
      if (win && !win.isDestroyed()) win.webContents.send('tv:step', -1);
    } else if (k === 'F11') {
      event.preventDefault();
      if (immersive) exitFullscreenByUser();
      else setImmersive(true);
    } else if (k === 'Escape' && immersive) {
      event.preventDefault();
      exitFullscreenByUser();
    }
  });
}

/**
 * 渲染自检：沙箱起不来的机器上，播放视图会整块空白但没有任何报错。
 * 播放页加载完成 10 秒后离屏截一次，空图就落标记并降级重启。
 */
let selfCheckDone = false;
function scheduleRenderSelfCheck() {
  if (selfCheckDone || useCompat || process.env.YSP_SHOT) return;
  selfCheckDone = true;
  setTimeout(async () => {
    try {
      if (!player || player.webContents.isDestroyed()) return;
      const img = await player.webContents.capturePage();
      const s = img.getSize();
      if (s.width > 0 && s.height > 0 && !img.isEmpty()) {
        log('render self-check ok', s);
        return;
      }
      log('render self-check FAILED: 空图 -> 降级为 --no-sandbox 重启');
    } catch (e) {
      log('render self-check error:', e.message);
    }
    try {
      fs.writeFileSync(compatMark, new Date().toISOString());
    } catch (_) {}
    app.relaunch();
    app.exit(0);
  }, 10000);
}
/**
 * 「铺满」：往播放页注入 fill.js，把站点自带的头部/右栏/节目单挤掉，
 * 让播放器占满整个右侧区域。视频元素出现得比 DOM 晚，所以轮询重试。
 */
function injectFill() {
  if (!player || player.webContents.isDestroyed()) return Promise.resolve('idle');
  const js = FILL_SRC + '\n;window.__yspFill(' + (fillEnabled ? 'true' : 'false') + ');';
  return player.webContents.executeJavaScript(js, true).catch((e) => 'err:' + e.message);
}

let fillTimer = null;
function stopFillWatch() {
  if (fillTimer) {
    clearInterval(fillTimer);
    fillTimer = null;
  }
}

function startFillWatch() {
  stopFillWatch();
  let tries = 0;
  const tick = () => {
    tries++;
    injectFill().then((r) => {
      log('fill ->', r, 'try', tries);
      if (r === 'on') {
        // 视频元素已经出现，画面马上就位 —— 收掉切台遮罩
        hideLoading();
        maybeAutoFit();
        syncPlayerUI(); // 页面刚重建，浮层换台条要重新画
        scheduleFsReenter(); // 全屏进来的话，把全屏接回去（不退出全屏）
        stopFillWatch();
        return;
      }
      if (r === 'off' || tries > 45) {
        stopFillWatch();
        // 完全找不到视频（比如铺满被关掉或页面结构变了），别让遮罩一直挂着
        if (r === 'off') setTimeout(hideLoading, 600);
        markSwitching(false);
      }
    });
  };
  tick();
  fillTimer = setInterval(tick, 900);
}

function broadcastFill() {
  if (win && !win.isDestroyed()) win.webContents.send('tv:fill-state', fillEnabled);
}

/** 把窗口调成视频比例，彻底消除上下黑边（优先按现有高度扩宽，屏幕放不下才压缩高度） */
async function fitWindowToVideo() {
  if (!win || win.isDestroyed() || !player) return;
  // 全屏时不做窗口适配：播放器本来就铺满整窗，改尺寸只会把全屏弄掉
  if (immersive) return;
  let aspect = 16 / 9;
  try {
    const a = await player.webContents.executeJavaScript(
      '(function(){var v=document.querySelector("video");return (v&&v.videoWidth)?(v.videoWidth/v.videoHeight):0;})()',
      true
    );
    if (a && a > 0.5 && a < 4) aspect = a;
  } catch (_) {}

  if (win.isMaximized()) win.unmaximize();
  if (immersive) setImmersive(false, true); // 后台调用，别弹过渡遮罩

  const [w, h] = win.getContentSize();
  const pw = Math.max(320, w - SIDEBAR_W);
  const ph = Math.max(200, h - TITLEBAR_H);
  if (Math.abs(pw / ph - aspect) < 0.012) return; // 已经差不多，不用动

  const area = screen.getPrimaryDisplay().workAreaSize;
  let newW = Math.round(ph * aspect) + SIDEBAR_W;   // 按高度扩宽
  let newH = h;
  const maxW = Math.max(800, Math.round(area.width) - 16);
  if (newW > maxW) {
    newW = maxW;
    newH = Math.round((newW - SIDEBAR_W) / aspect) + TITLEBAR_H;
  }
  const maxH = Math.max(500, Math.round(area.height) - 60);
  if (newH > maxH) {
    newH = maxH;
    newW = Math.round((newH - TITLEBAR_H) * aspect) + SIDEBAR_W;
  }
  win.setContentSize(newW, newH);
  setTimeout(layout, 80);
  saveWinState();
  log('fit window ->', newW, newH, 'aspect', aspect.toFixed(4));
}

/**
 * 首次开启铺满时自动适配一次窗口比例。
 * ⚠️ 全屏时绝不做这件事：播放器本来就铺满整窗，"适配窗口"没有意义，
 *    而 fitWindowToVideo() 会顺手退出沉浸态 —— 表现为"全屏下换个台就掉出全屏"。
 */
let autoFitPending = false;
function maybeAutoFit() {
  if (immersive) return;            // 全屏中，跳过（并保持 autoFitPending 不变）
  if (!autoFitPending || !fillEnabled) return;
  autoFitPending = false;
  autoFitted = true;
  saveWinState();
  setTimeout(() => fitWindowToVideo(), 400);
}

/**
 * 全屏 / 沉浸切换时播放器要整体重排，中间必然闪一下。
 * 默认盖个短暂遮罩过渡（quiet=true 用于自动适配窗口这类后台调用，不打扰）。
 */
function setImmersive(on, quiet) {
  const was = immersive;
  immersive = !!on;
  if (win && !win.isDestroyed()) {
    win.setFullScreen(immersive);
    win.webContents.send('tv:immersive', immersive);
  }
  layout();
  // 先落位、再盖遮罩：这样"等播放器落位"量到的是最终尺寸，收遮罩的时机才准
  if (!quiet && immersive !== was) showLoading(channelName(currentPid), true);
  syncPlayerUI(); // 全屏进出时，页内浮层换台条跟着开/关
}

/* --------------------- 换台时保住全屏 --------------------- */

let fsSwitchGuard = null;

/** 标记"正在换台/刷新"。这段时间内丢掉 HTML5 全屏属于导航副作用，不算用户退全屏。 */
function markSwitching(on) {
  fsSwitching = !!on;
  clearTimeout(fsSwitchGuard);
  fsSwitchGuard = null;
  if (on) {
    // 兜底：页面迟迟不回就放行，免得以后真的按 Esc 退不出全屏
    fsSwitchGuard = setTimeout(() => {
      fsSwitching = false;
    }, 25000);
  }
}

/**
 * 把 HTML5 全屏接回去。站点播放器的「全屏」是 requestFullscreen，
 * 导航后必须重新请求一次。优先按视频最外层容器请求（跟站点自己一致），
 * 拿不到再退回整页。主进程 executeJavaScript(js, true) 带 userGesture，
 * 且 session 已放开 fullscreen 权限，所以不用用户再点一次。
 */
const FS_REENTER_JS =
  '(function(){' +
  'if(document.fullscreenElement)return "already";' +
  'var v=document.querySelector("video");if(!v)return "no-video";' +
  'var el=v;for(var i=0;i<8&&el;i++){if(el.parentElement&&el.parentElement!==document.body)el=el.parentElement;else break;}' +
  'var t=(el&&el.requestFullscreen)?el:document.documentElement;' +
  'try{var p=t.requestFullscreen();if(p&&p.catch)p.catch(function(){});}catch(e){return "err:"+e.message;}' +
  'return "req:"+(t.className||t.tagName);})()';

function reenterHtmlFs() {
  if (!wantHtmlFs) return;
  if (!player || player.webContents.isDestroyed()) return;
  player.webContents
    .executeJavaScript(FS_REENTER_JS, true)
    .then((r) => log('fs: reenter ->', r))
    .catch((e) => log('fs: reenter failed:', e.message));
}

/** 新页面就绪后稍等一下再请求全屏（元素/播放器都稳了再进，免得被吞掉） */
function scheduleFsReenter() {
  clearTimeout(fsReenterTimer);
  fsReenterTimer = setTimeout(() => {
    markSwitching(false);
    if (!immersive || !wantHtmlFs) return;
    reenterHtmlFs();
  }, 900);
}

/** 用户自己按 Esc / F11 / 点「退出全屏」：彻底放弃全屏意图 */
function exitFullscreenByUser() {
  wantHtmlFs = false;
  markSwitching(false);
  clearTimeout(fsReenterTimer);
  // 快捷键是在 Electron 层拦下的，页面收不到 Esc，得主动帮它退 HTML5 全屏
  if (player && !player.webContents.isDestroyed()) {
    player.webContents
      .executeJavaScript('document.fullscreenElement?document.exitFullscreen():0', true)
      .catch(() => {});
  }
  setImmersive(false);
}

app.whenReady().then(() => {
  session.defaultSession.setPermissionRequestHandler((_wc, _perm, cb) => cb(true));
  createWindow();
  logGeometry();
  maybeBurstShots();
  maybeProbeDom();
  maybeAutoSwitch();
  maybeMuteTrace();
  maybeLoginDemo();
  maybeDiagnosticShot();
  maybeDiagnosticOverlay();
  maybeTvUiDemo();
  maybeTvUiDump();
  maybeUiClick();
  maybeUiDump();
  maybeFsTest();
  // 登录态轮询：登录/过期都靠它同步到侧栏按钮（页面里没有 SDK 时静默跳过）
  setInterval(readLoginState, 6000);
});

/**
 * 诊断用：设了 YSP_SHOT=<png路径> 时，延迟若干秒把播放视图与侧栏 UI
 * 各自离屏渲染成图片再退出。不受窗口遮挡 / 桌面占用影响，用来确认渲染链路。
 * 平时不设这个变量就完全不会执行。
 */
function maybeDiagnosticShot() {
  const out = process.env.YSP_SHOT;
  if (!out) return;
  const delay = Number(process.env.YSP_SHOT_DELAY || 16000);
  setTimeout(async () => {
    try {
      // 沉浸态下 capturePage 偶发 "display surface not available"，重试几次
      let shot = null;
      for (let i = 0; i < 5; i++) {
        try {
          shot = await player.webContents.capturePage();
          if (shot && shot.getSize().width > 0) break;
        } catch (e) {
          log('shot try', i, 'failed:', e.message);
          shot = null;
        }
        await new Promise((r) => setTimeout(r, 500));
      }
      if (shot && shot.getSize().width > 0) {
        fs.writeFileSync(out, shot.toPNG());
        log('diagnostic shot ->', out, shot.getSize());
      } else {
        log('diagnostic shot -> 空图，放弃');
      }
      const uiOut = out.replace(/\.png$/i, '-ui.png');
      const ui = await win.webContents.capturePage();
      fs.writeFileSync(uiOut, ui.toPNG());
      log('diagnostic ui  ->', uiOut, ui.getSize());
      if (overlay && overlayShowing) {
        const ovOut = out.replace(/\.png$/i, '-overlay.png');
        const ov = await overlay.webContents.capturePage();
        fs.writeFileSync(ovOut, ov.toPNG());
        log('diagnostic ov  ->', ovOut, ov.getSize());
      }
    } catch (e) {
      log('diagnostic shot failed:', e.message);
    }
    app.exit(0);
  }, delay);
}

/**
 * 调试用：YSP_TVUI_DUMP=1 时，把页内浮层换台条的真实几何/文案/可见性打出来，
 * 并真的点一次「下一台」按钮，验证 preload 桥 -> 主进程 -> 切台这一整条链路。
 */
function maybeTvUiDump() {
  if (!process.env.YSP_TVUI_DUMP) return;
  const at = Number(process.env.YSP_TVUI_DUMP_AT || 12000);
  setTimeout(async () => {
    try {
      const r = await player.webContents.executeJavaScript(
        '(function(){var h=document.getElementById("ysp-tvui");if(!h)return "no-host";' +
          'var b=h.querySelector(".yspv-bar");var rc=b.getBoundingClientRect();var cs=getComputedStyle(b);' +
          'var out={hostClass:h.className,opacity:cs.opacity,pe:cs.pointerEvents,z:cs.zIndex,' +
          'box:[Math.round(rc.x),Math.round(rc.y),Math.round(rc.width),Math.round(rc.height)],' +
          'vw:innerWidth,vh:innerHeight,' +
          'btns:Array.prototype.map.call(h.querySelectorAll("button"),function(x){return x.textContent;}),' +
          'nm:(h.querySelector(".yspv-nm")||{}).textContent,num:(h.querySelector(".yspv-num")||{}).textContent};' +
          'return JSON.stringify(out);})()',
        true
      );
      log('tvui dump ->', r);
      if (process.env.YSP_TVUI_CLICK === 'dom') {
        const c = await player.webContents.executeJavaScript(
          '(function(){var h=document.getElementById("ysp-tvui");if(!h)return "no-host";' +
            'var bs=h.querySelectorAll("button");' +
            'var t="";for(var i=0;i<bs.length;i++)if(bs[i].textContent.indexOf("下一台")>=0)t=bs[i].textContent;' +
            'var el=null;for(var j=0;j<bs.length;j++)if(bs[j].textContent.indexOf("下一台")>=0)el=bs[j];' +
            'if(!el)return "no-btn";el.click();return "clicked:"+t;})()',
          true
        );
        log('tvui dom click ->', c);
      }
    } catch (e) {
      log('tvui dump failed:', e.message);
    }
    if (process.env.YSP_TVUI_DUMP_EXIT) app.exit(0);
  }, at);
}

/**
 * 调试用：YSP_OVERLAY_DEMO=<电台名或 1> 时，延迟若干秒强制亮一次过渡遮罩，
 * 用来截图确认遮罩层渲染正常、大小与播放器一致。
 */
function maybeDiagnosticOverlay() {
  const name = process.env.YSP_OVERLAY_DEMO;
  if (!name) return;
  const delay = Number(process.env.YSP_OVERLAY_DELAY || 6000);
  setTimeout(() => {
    log('overlay: demo fire');
    showLoading(name === '1' ? 'CCTV-6 电影' : name);
  }, delay);
}

/**
 * 调试用：YSP_UI_CLICK=tLogin 时，在侧栏里真的点一下这个按钮，
 * 验证「侧栏按钮 -> preload -> IPC -> 站点登录框」整条链路。
 */
function maybeUiClick() {
  const id = process.env.YSP_UI_CLICK;
  if (!id) return;
  const at = Number(process.env.YSP_UI_CLICK_AT || 9000);
  setTimeout(() => {
    win.webContents
      .executeJavaScript(
        '(function(){var e=document.getElementById(' + JSON.stringify(id) + ');' +
          'if(!e)return "no-el";e.click();return "clicked:"+e.textContent;})()',
        true
      )
      .then((r) => log('ui click ->', r))
      .catch((e) => log('ui click failed:', e.message));
  }, at);
}

/**
 * 调试用：YSP_UI_DUMP=1 打印侧栏 DOM 状态（登录按钮文案/样式、提示条、当前选中台）。
 */
function maybeUiDump() {
  if (!process.env.YSP_UI_DUMP) return;
  const at = Number(process.env.YSP_UI_DUMP_AT || 12000);
  setTimeout(async () => {
    try {
      const r = await win.webContents.executeJavaScript(
        '(function(){var b=document.getElementById("tLogin"),n=document.getElementById("banner");' +
          'return JSON.stringify({login:b.textContent+"|"+b.className+' +
          '"|title="+b.title,banner:n.className+"|"+n.textContent,' +
          'cur:(document.querySelector("#list .row.on")||{}).textContent,title:document.getElementById("nowtitle").textContent});})()',
        true
      );
      log('ui dump ->', r);
    } catch (e) {
      log('ui dump failed:', e.message);
    }
    if (process.env.YSP_UI_DUMP_EXIT) app.exit(0);
  }, at);
}

/**
 * 调试用：YSP_FS_TEST=1 —— 真的让播放页进一次 HTML5 全屏，看浮层换台条还在不在、
 * 有没有被自动搬进全屏元素里（站点自带的「全屏」按钮走的就是这条路）。
 */
function maybeFsTest() {
  if (!process.env.YSP_FS_TEST) return;
  const at = Number(process.env.YSP_FS_TEST_AT || 10000);
  const dump = () =>
    player.webContents.executeJavaScript(
      '(function(){var h=document.getElementById("ysp-tvui");var fe=document.fullscreenElement;' +
        'if(!h)return "no-host";var b=h.querySelector(".yspv-bar");var r=b.getBoundingClientRect();' +
        'return JSON.stringify({fullscreenEl:fe?(fe.className||fe.tagName):null,' +
        'hostParent:h.parentNode?(h.parentNode.className||h.parentNode.tagName):null,' +
        'inside:!!(fe&&fe.contains(h)),bar:[Math.round(r.x),Math.round(r.y),Math.round(r.width),Math.round(r.height)],' +
        'vw:innerWidth,vh:innerHeight});})()',
      true
    );

  /** 真实鼠标事件：先把控制条 hover 出来，再点上面的「全屏」 */
  async function realFullscreenClick() {
    const wc = player.webContents;
    const [vw, vh] = [1238, 814];
    wc.sendInputEvent({ type: 'mouseMove', x: Math.round(vw / 2), y: vh - 30 });
    await new Promise((r) => setTimeout(r, 700));
    const rect = await wc.executeJavaScript(
      '(function(){var c=document.querySelectorAll(".full,.full2,[class*=full-btn]");' +
        'for(var i=0;i<c.length;i++){var r=c[i].getBoundingClientRect();' +
        'if(r.width>8&&r.height>8)return JSON.stringify({x:Math.round(r.x+r.width/2),y:Math.round(r.y+r.height/2),c:c[i].className});}' +
        'return "none";})()',
      true
    );
    log('fs-test btn ->', rect);
    if (rect === 'none') return false;
    const b = JSON.parse(rect);
    wc.sendInputEvent({ type: 'mouseDown', x: b.x, y: b.y, button: 'left', clickCount: 1 });
    wc.sendInputEvent({ type: 'mouseUp', x: b.x, y: b.y, button: 'left', clickCount: 1 });
    return true;
  }

  setTimeout(async () => {
    try {
      forcePlayerUI = true;
      syncPlayerUI();
      await new Promise((r) => setTimeout(r, 600));
      revealPlayerUI();
      await new Promise((r) => setTimeout(r, 400));
      log('fs-test before ->', await dump());

      if (String(process.env.YSP_FS_TEST) === 'full') {
        // 完整链路：真鼠标点站点「全屏」→ 进 HTML5 全屏 → 点浮层「下一台」→
        // 检查换台之后是否仍在全屏（这是"全屏下换台不要退出全屏"的验收）。
        await realFullscreenClick();
        await new Promise((r) => setTimeout(r, 1800));
        log('fs-test after-enter ->', await dump());

        const c = await player.webContents.executeJavaScript(
          '(function(){var h=document.getElementById("ysp-tvui");if(!h)return "no-host";' +
            'var bs=h.querySelectorAll("button");var el=null;' +
            'for(var j=0;j<bs.length;j++)if(bs[j].textContent.indexOf("下一台")>=0)el=bs[j];' +
            'if(!el)return "no-btn";el.click();return "clicked";})()',
          true
        );
        log('fs-test switch click ->', c);
        await new Promise((r) => setTimeout(r, 6500));
        syncPlayerUI();
        await new Promise((r) => setTimeout(r, 400));
        log('fs-test after-switch ->', await dump(), 'immersive =', immersive, 'wantHtmlFs =', wantHtmlFs);
        // 留一段时间给外部抓屏工具（tools/desktop_shot.py）拍真实画面
        await new Promise((r) => setTimeout(r, Number(process.env.YSP_FS_TEST_HOLD || 22000)));
        app.exit(0);
        return;
      }

      if (String(process.env.YSP_FS_TEST) === 'click') {
        log('fs-test -> real click on site fullscreen button');
        await realFullscreenClick();
        await new Promise((r) => setTimeout(r, 1800));
        log('fs-test during(click) ->', await dump());
        await new Promise((r) => setTimeout(r, 300));
        revealPlayerUI();
      } else {
        const req = await player.webContents.executeJavaScript(
          '(function(){var v=document.querySelector("video");if(!v)return "no-video";' +
            'var el=v;for(var i=0;i<8&&el;i++){if(el.parentElement&&el.parentElement!==document.body)el=el.parentElement;else break;}' +
            'var t=el&&el.requestFullscreen?el:document.documentElement;' +
            't.requestFullscreen();return "req:"+(t.className||t.tagName);})()',
          true
        );
        log('fs-test request ->', req);
        await new Promise((r) => setTimeout(r, 1200));
        revealPlayerUI();
        log('fs-test during ->', await dump());
      }

      if (process.env.YSP_FS_TEST_SHOT) {
        try {
          const s = await player.webContents.capturePage();
          fs.writeFileSync(process.env.YSP_FS_TEST_SHOT, s.toPNG());
          log('fs-test shot ->', s.getSize());
        } catch (e) {
          log('fs-test shot failed:', e.message);
        }
      }
      await player.webContents
        .executeJavaScript('document.fullscreenElement?document.exitFullscreen():0', true)
        .catch(() => {});
      await new Promise((r) => setTimeout(r, 800));
      log('fs-test after ->', await dump());
    } catch (e) {
      log('fs-test failed:', e.message);
    }
    app.exit(0);
  }, at);
}

app.on('window-all-closed', () => app.quit());

/**
 * 调试用：YSP_TVUI_DEMO=1 时，启动后延迟若干秒进全屏并亮出浮层换台条，
 * 用来截图确认全屏下换台条的位置、内容、按钮是否正常。
 * YSP_TVUI_CLICK=next|prev|login|exitfs 时再自动点一下对应按钮。
 */
function maybeTvUiDemo() {
  if (!process.env.YSP_TVUI_DEMO) return;
  const delay = Number(process.env.YSP_TVUI_DELAY || 9000);
  setTimeout(() => {
    log('tvui: demo -> enter immersive');
    if (process.env.YSP_TVUI_NOFS === '2') {
      // 只把换台条点亮、窗口/布局一概不动（沉浸态下 capturePage 抓不到画面，只能这样截图）
      forcePlayerUI = true;
      syncPlayerUI();
    } else if (process.env.YSP_TVUI_NOFS) {
      // 只把「沉浸」这个标记打开、不真的进全屏、也不动播放器位置。
      // 原因：播放器铺满整窗时 capturePage 会返回空图，没法自检截图。
      immersive = true;
      if (win && !win.isDestroyed()) win.webContents.send('tv:immersive', true);
      syncPlayerUI();
    } else {
      setImmersive(true);
    }
    setTimeout(() => {
      revealPlayerUI();
      const click = process.env.YSP_TVUI_CLICK;
      if (click) {
        setTimeout(() => {
          log('tvui: demo click ->', click);
          if (click === 'next') stepChannel(1);
          else if (click === 'prev') stepChannel(-1);
          else if (click === 'login') openLogin();
          else if (click === 'exitfs') setImmersive(false);
        }, 1200);
      }
    }, 800);
  }, delay);
}

/** 让页内浮层换台条立刻浮现（不依赖鼠标移动），调试/演示用 */
function revealPlayerUI() {
  if (!player || player.webContents.isDestroyed()) return;
  const hold = process.env.YSP_TVUI_HOLD ? 'window.__yspTvUIHold=true;' : '';
  player.webContents
    .executeJavaScript(
      '(function(){' + hold +
        'var h=document.getElementById("ysp-tvui");if(h)h.classList.add("yspv-show");return h?"ok":"none";})()',
      true
    )
    .then((r) => log('player-ui reveal ->', r))
    .catch(() => {});
}

/* ------------------------------- IPC ------------------------------- */

ipcMain.handle('tv:init', () => ({
  groups: CHANNELS.groups,
  lastPid,
  fill: fillEnabled,
  platform: process.platform,
}));

ipcMain.on('tv:fill', (_e, on) => {
  fillEnabled = !!on;
  saveWinState();
  broadcastFill();
  if (fillEnabled) {
    autoFitPending = !autoFitted;
    startFillWatch();
  } else {
    injectFill();
  }
});

ipcMain.on('tv:fit', () => fitWindowToVideo());

ipcMain.on('tv:play', (_e, pid) => play(pid));

ipcMain.on('tv:reload', () => {
  if (!player) return;
  showLoading(channelName(currentPid)); // 刷新期间同样盖遮罩 + 静音
  markSwitching(immersive);             // 刷新也会丢 HTML5 全屏，别当成用户退全屏
  player.webContents.reload();
});
ipcMain.on('tv:hard-reload', () => {
  if (!player) return;
  showLoading(channelName(currentPid));
  markSwitching(immersive);
  player.webContents.reloadIgnoringCache();
});
ipcMain.on('tv:back', () => {
  const wc = player && player.webContents;
  if (wc && wc.canGoBack()) wc.goBack();
});
ipcMain.on('tv:external', () => {
  if (currentPid) shell.openExternal(HOME + currentPid);
});

ipcMain.on('tv:immersive', (_e, on) => {
  if (on) setImmersive(true);
  else exitFullscreenByUser();
});

/* 页内浮层换台条（ui/tvui.js）经 player-preload.js 发回来的动作 */
ipcMain.on('tv:player-ui', (e, action) => {
  if (!player || player.webContents.isDestroyed() || e.sender !== player.webContents) return;
  log('player-ui action <-', action);
  if (action === 'next') stepChannel(1);
  else if (action === 'prev') stepChannel(-1);
  else if (action === 'exitfs') {
    exitFullscreenByUser(); // 含"帮页面退掉 HTML5 全屏"，否则画面仍被它占满
  } else if (action === 'login') openLogin();
});

ipcMain.on('tv:login', () => openLogin());
ipcMain.on('tv:logout', () => logout());

ipcMain.on('tv:zoom', (_e, delta) => {
  if (!player) return;
  const wc = player.webContents;
  let z = wc.getZoomLevel() + delta;
  z = Math.max(-3, Math.min(4, z));
  wc.setZoomLevel(z);
  if (win && !win.isDestroyed()) win.webContents.send('tv:zoom-level', z);
});

ipcMain.on('tv:devtools', () => player && player.webContents.openDevTools({ mode: 'detach' }));

ipcMain.on('win:min', () => win && win.minimize());
ipcMain.on('win:max', () => {
  if (!win) return;
  win.isMaximized() ? win.unmaximize() : win.maximize();
});
ipcMain.on('win:close', () => win && win.close());
