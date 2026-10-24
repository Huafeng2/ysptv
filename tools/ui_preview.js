'use strict';
/*
 * 外壳界面设计稿渲染器。
 *
 *   node_modules/.bin/electron tools/ui_preview.js
 *
 * 用真实的 ui/index.html + 一份 mock 的 window.tv 渲染外壳界面，截几张状态图，
 * 输出到 preview/ui-*.png。改完样式跑一遍就能肉眼验收，不用启动整个应用。
 * 与应用的差异只有一处：#stage 是空的（真实运行时那里被 WebContentsView 盖住）。
 */
const { app, BrowserWindow } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');

const ROOT = path.join(__dirname, '..');
const UI = path.join(ROOT, 'windows', 'ui');
const OUT = path.join(ROOT, 'preview');

const W = Number(process.env.PREVIEW_W || 1360);
const H = Number(process.env.PREVIEW_H || 840);

if (process.env.YSP_STANDARD_SANDBOX !== '1') {
  app.commandLine.appendSwitch('no-sandbox');
  app.commandLine.appendSwitch('disable-gpu-sandbox');
}
app.commandLine.appendSwitch('disable-features', 'HardwareMediaKeyHandling');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * 模拟悬停态：直接给元素挂上 .is-hover 钩子（源码里与 :hover 共用一份声明）。
 * 不用 sendInputEvent / CDP forcePseudoState —— 隐藏窗口收不到真实鼠标事件，
 * 而这个 Chromium 版本对 forcePseudoState 不响应（实测 computed style 不变）。
 */
async function hoverRow(win, index) {
  return win.webContents.executeJavaScript(
    '(()=>{const r=document.querySelectorAll("#list .row")[' + index + '];' +
    'if(!r)return false;r.classList.add("is-hover");return true;})()'
  );
}

/**
 * 功能自检。
 * 这次改版动了 renderFillBtn / renderLoginBtn / 沉浸态回调（原来的写法用 b.textContent
 * 和 b.className 整体覆盖，会把按钮里的 SVG 图标清掉），所以必须逐条验证行为没有回归。
 */
async function selfCheck(win) {
  const js = `(function(){
  var R = [];
  var ok = function (name, cond, extra) {
    R.push((cond ? 'PASS  ' : 'FAIL  ') + name + (extra === undefined ? '' : '   → ' + extra));
  };
  var $ = function (s) { return document.querySelector(s); };
  var txt = function (s) { var e = $(s); return e ? e.textContent.trim() : null; };

  // ---- 铺满开关 ----
  window.tv.__fire('tv:fill-state', false);
  ok('铺满关：去掉 on 类', !$('#tFill').classList.contains('on'));
  ok('铺满关：aria-pressed=false', $('#tFill').getAttribute('aria-pressed') === 'false');
  ok('铺满关：按钮内 SVG 未被清掉', $('#tFill').querySelectorAll('svg').length === 1);
  window.tv.__fire('tv:fill-state', true);
  ok('铺满开：加回 on 类', $('#tFill').classList.contains('on'));

  // ---- 点击铺满 -> 透传主进程 ----
  window.tv.__resetCalls();
  $('#tFill').click();
  var c1 = window.tv.__calls();
  ok('点击铺满：调 setFill(false)', c1.length === 1 && c1[0][0] === 'setFill' && c1[0][1] === false, JSON.stringify(c1));
  $('#tFill').click();

  // ---- 全屏 / 沉浸 ----
  window.tv.__fire('tv:immersive', true);
  ok('沉浸：body.immersive', document.body.classList.contains('immersive'));
  ok('沉浸：按钮文案=退出全屏', txt('#tFull .lb') === '退出全屏', txt('#tFull .lb'));
  ok('沉浸：侧栏隐藏', getComputedStyle($('#sidebar')).display === 'none');
  window.tv.__fire('tv:immersive', false);
  ok('退出沉浸：文案=全屏', txt('#tFull .lb') === '全屏', txt('#tFull .lb'));
  ok('退出沉浸：侧栏恢复', getComputedStyle($('#sidebar')).display !== 'none');

  // ---- 登录 ----
  window.tv.__fire('tv:login-state', { signed: true, nick: '左先生' });
  ok('已登录：signed 类', $('#tLogin').classList.contains('signed'));
  ok('已登录：文字=昵称', txt('#tLogin .lb') === '左先生', txt('#tLogin .lb'));
  ok('已登录：图标换成对勾', $('#tLogin').dataset.icon === 'check');
  ok('已登录：SVG 只有一个', $('#tLogin').querySelectorAll('svg').length === 1);
  window.tv.__fire('tv:login-state', { signed: false, vip: true });
  ok('VIP 未登录：vipwatch 类', $('#tLogin').classList.contains('vipwatch'));
  ok('VIP 未登录：文字=登录看 VIP', txt('#tLogin .lb') === '登录看 VIP', txt('#tLogin .lb'));
  ok('VIP 未登录：图标换回人像', $('#tLogin').dataset.icon === 'login');
  ok('VIP 未登录：提示条出现', !$('#banner').classList.contains('hide'));
  window.tv.__fire('tv:login-state', { signed: true, nick: '左先生' });
  ok('已登录：提示条收起', $('#banner').classList.contains('hide'));

  // ---- 点列表切台 ----
  window.tv.__resetCalls();
  var rows = document.querySelectorAll('#list .row');
  rows[2].click();
  var c2 = window.tv.__calls();
  ok('点击频道：调 play(pid)', c2.some(function (c) { return c[0] === 'play'; }), JSON.stringify(c2));
  ok('点击频道：只有一个高亮行', document.querySelectorAll('#list .row.on').length === 1);

  // ---- 主进程换台同步 ----
  window.tv.__fire('tv:current', '600001859');
  ok('主进程换台：标题同步', !!txt('#nowtitle'), txt('#nowtitle'));

  // ---- 错误提示 ----
  window.tv.__fire('tv:error', { code: 'E1' });
  ok('加载失败：提示条出现', !$('#banner').classList.contains('hide'));
  ok('加载失败：提示条有文案', ($('#banner').textContent || '').length > 4);

  // ---- 与 main.js 的尺寸契约 ----
  var side = Math.round($('#sidebar').getBoundingClientRect().width);
  var bar = Math.round($('#titlebar').getBoundingClientRect().height);
  ok('侧栏宽 = main.js 的 SIDEBAR_W(268)', side === 268, side);
  ok('标题栏高 = main.js 的 TITLEBAR_H(46)', bar === 46, bar);

  return R.join('\\n');
})()`;
  const out = await win.webContents.executeJavaScript(js);
  const lines = String(out).split('\n');
  const failed = lines.filter((l) => l.startsWith('FAIL'));
  console.log('---- 功能自检 ----');
  console.log(out);
  console.log('---- ' + (lines.length - failed.length) + '/' + lines.length + ' 通过 ----');
  return failed.length;
}

async function shoot(win, name) {
  // 隐藏窗口（show:false）的合成器不提交新帧，capturePage 会拿到上一步的旧画面，
  // 拍出来的图和当前 DOM 对不上（DOM 已经改了，图还是旧的）。
  // 所以窗口用 showInactive() 真实显示（不抢焦点），这里再主动 invalidate 一次兜底。
  win.webContents.invalidate();
  await sleep(320);
  const img = await win.webContents.capturePage();
  const file = path.join(OUT, name + '.png');
  fs.writeFileSync(file, img.toPNG());
  const size = img.getSize();
  console.log('shot ->', name, size.width + 'x' + size.height);
}

/** 单独渲染一次全屏模式下浮在画面上的换台条（tvui.js） */
async function shootOverlay() {
  const tmp = path.join(os.tmpdir(), 'ysp-ui-overlay-' + Date.now() + '.html');
  fs.writeFileSync(
    tmp,
    '<!DOCTYPE html><html><head><meta charset="utf-8"></head>' +
      '<body style="margin:0;height:100vh;overflow:hidden;background:#000">' +
      '<div style="position:absolute;inset:0;background:' +
      'radial-gradient(120% 90% at 30% 30%,#1d2b3a,#0a1016 60%,#05080b)"></div></body></html>'
  );
  const w = new BrowserWindow({
    width: 1180, height: 664, show: false, frame: false,
    backgroundColor: '#000000',
    webPreferences: { contextIsolation: true, nodeIntegration: false, sandbox: false },
  });
  await w.loadFile(tmp);
  w.showInactive();
  await sleep(600);
  const src = fs.readFileSync(path.join(UI, 'tvui.js'), 'utf8');
  await w.webContents.executeJavaScript(src);
  await w.webContents.executeJavaScript(
    "window.__yspTvUIHold=true;" +
      "window.__yspTvUI({on:true,name:'CCTV-6 电影',idx:7,total:21,signed:false});"
  );
  await sleep(700);
  await shoot(w, 'ui-06-overlay');
  // 已登录时不出现「登录」按钮
  await w.webContents.executeJavaScript(
    "window.__yspTvUI({on:true,name:'湖南卫视',idx:24,total:61,signed:true,nick:'左先生'});"
  );
  await sleep(500);
  await shoot(w, 'ui-07-overlay-signed');
  w.destroy();
  try { fs.unlinkSync(tmp); } catch (e) {}
}

app.whenReady().then(async () => {
  const win = new BrowserWindow({
    width: W,
    height: H,
    show: false,
    frame: false,
    backgroundColor: '#08090c',
    webPreferences: {
      preload: path.join(__dirname, 'ui_preview_preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
    },
  });

  const errors = [];
  win.webContents.on('console-message', (_e, level, msg) => {
    if (level >= 2) errors.push(msg);
  });

  await win.loadFile(path.join(UI, 'index.html'));
  win.showInactive();   // 必须真实显示，否则合成器不产帧，截图内容会和 DOM 脱节
  await sleep(1000);

  // 若列表没渲染出来，说明 mock 或页面脚本出了问题，直接报错退出
  const rows = await win.webContents.executeJavaScript("document.querySelectorAll('#list .row').length");
  console.log('rows rendered =', rows);
  if (!rows) {
    console.error('页面脚本没有渲染列表。控制台错误：', errors);
    app.exit(1);
    return;
  }

  // 01 默认态：某台正在播，标题栏 LIVE 亮起
  await win.webContents.executeJavaScript("window.tv.__fire('tv:loading', false)");
  await sleep(400);
  await shoot(win, 'ui-01-default');

  // 02 悬停态：鼠标停在某一台上，行底色 + 收藏按钮一起出现
  if (await hoverRow(win, 6)) {
    await sleep(450);
    await shoot(win, 'ui-02-hover');
  }

  // 03 登录态：按钮换图标换色、文字变昵称
  await win.webContents.executeJavaScript(
    "window.tv.__fire('tv:login-state',{signed:true,nick:'左先生'})"
  );
  await sleep(400);
  await shoot(win, 'ui-03-signed');

  // 04 VIP 台未登录：金色呼吸按钮 + 提示条
  await win.webContents.executeJavaScript(
    "window.tv.__fire('tv:login-state',{signed:false,vip:true})"
  );
  await sleep(500);
  await shoot(win, 'ui-04-vip');

  // 05 搜索态：输入筛选 + 输入框聚焦
  const searchApplied = await win.webContents.executeJavaScript(
    '(()=>{const q=document.querySelector("#q");if(!q)return "no-input";' +
    'q.value="CCTV-1";q.dispatchEvent(new Event("input",{bubbles:true}));q.focus();' +
    'return JSON.stringify({v:q.value,rows:document.querySelectorAll("#list .row").length,' +
    'focused:document.activeElement===q});})()'
  );
  console.log('  search state =', searchApplied);
  await sleep(450);
  await shoot(win, 'ui-05-search');
  await win.webContents.executeJavaScript(
    '(()=>{const q=document.querySelector("#q");q.value="";q.dispatchEvent(new Event("input"));q.blur();return true;})()'
  );

  const failed = await selfCheck(win);
  win.hide();
  await shootOverlay();

  if (errors.length) console.log('console warnings:\n' + errors.join('\n'));
  console.log(failed ? 'PREVIEW_FAILED' : 'PREVIEW_OK');
  app.exit(failed ? 1 : 0);
});
