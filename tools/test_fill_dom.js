/*
 * fill.js 几何逻辑验证（无浏览器环境用）
 *
 * 本机当前起不了 Chromium（Electron / Edge 都静默退出），所以用一个极简 DOM 桩
 * 把 fill.js 跑起来，按安卓竖屏窄视口下央视频 PC 页的布局建模，断言：
 *   1) 能正确定位「播放器盒子」并把它到根的整条链路撑满；
 *   2) 能隐掉链路同级的右栏/节目单；
 *   3) 能隐掉播放器上方的站点导航条；
 *   4) 关闭时把加上的 class / style 全部还原。
 *
 * 用法：node tools/test_fill_dom.js
 */
const fs = require('fs');
const vm = require('vm');
const path = require('path');

/* ------------------------------ 极简 DOM 桩 ------------------------------ */

class ClassList {
  constructor(el) {
    this.el = el;
    this.set = new Set();
  }
  add(...names) {
    names.forEach((n) => this.set.add(n));
  }
  remove(...names) {
    names.forEach((n) => this.set.delete(n));
  }
  contains(n) {
    return this.set.has(n);
  }
  toString() {
    return Array.from(this.set).join(' ');
  }
}

class Style {
  constructor() {
    this.props = new Map();
  }
  setProperty(k, v) {
    this.props.set(k, String(v).replace(/\s*!important\s*$/, ''));
  }
  removeProperty(k) {
    this.props.delete(k);
  }
  getPropertyValue(k) {
    return this.props.get(k) || '';
  }
}

class El {
  constructor(tag) {
    this.tagName = String(tag).toUpperCase();
    this.children = [];
    this.parentElement = null;
    this.classList = new ClassList(this);
    this.style = new Style();
    this.textContent = '';
    this._id = '';
    this.rect = { x: 0, y: 0, width: 0, height: 0 };
  }
  get id() {
    return this._id;
  }
  set id(v) {
    this._id = v;
  }
  appendChild(c) {
    c.parentElement = this;
    this.children.push(c);
    return c;
  }
  removeChild(c) {
    const i = this.children.indexOf(c);
    if (i >= 0) this.children.splice(i, 1);
    c.parentElement = null;
    return c;
  }
  contains(n) {
    if (n === this) return true;
    return this.children.some((c) => c.contains(n));
  }
  // 真实 DOM 里元素节点的 parentNode 就是它的父元素
  get parentNode() {
    return this.parentElement;
  }
  getBoundingClientRect() {
    const r = this.rect;
    return {
      x: r.x,
      y: r.y,
      width: r.width,
      height: r.height,
      left: r.x,
      top: r.y,
      right: r.x + r.width,
      bottom: r.y + r.height,
    };
  }
}

function walk(node, fn) {
  fn(node);
  node.children.forEach((c) => walk(c, fn));
}

function match(el, sel) {
  if (sel.startsWith('.')) return el.classList.contains(sel.slice(1));
  return el.tagName === sel.toUpperCase();
}

const docEl = new El('html');
const head = new El('head');
const body = new El('body');
docEl.appendChild(head); // head 必须挂在树上，否则 getElementById 找不到插进 head 的样式表
docEl.appendChild(body);

function qsa(sel) {
  // 只支持逗号分隔的简单选择器（类 / 标签），够 fill.js 用
  const parts = sel.split(',').map((s) => s.trim());
  const hit = [];
  walk(docEl, (el) => {
    if (parts.some((p) => match(el, p))) hit.push(el);
  });
  return hit;
}

const document = {
  documentElement: docEl,
  body,
  head,
  createElement: (t) => new El(t),
  getElementById: (id) => {
    let found = null;
    walk(docEl, (el) => {
      if (!found && el.id === id) found = el;
    });
    return found;
  },
  querySelector: (sel) => qsa(sel)[0] || null,
  querySelectorAll: (sel) => qsa(sel),
  addEventListener: () => {},
};

const sandbox = {
  document,
  window: null,
  innerWidth: 486,
  innerHeight: 835,
  getComputedStyle: () => ({ position: 'static' }),
  setTimeout: () => 0,
  clearTimeout: () => {},
  MutationObserver: undefined,
  console,
};
sandbox.window = sandbox;
vm.createContext(sandbox);

/* --------------------------- 建模：安卓竖屏布局 --------------------------- */

function box(tag, cls, x, y, w, h) {
  const el = new El(tag);
  if (cls) el.classList.add(cls);
  el.rect = { x, y, width: w, height: h };
  return el;
}

// 站点导航条（截图里那行「央视频 | 推荐 电视 赛事 更多」）
const header = box('div', 'site-header', 0, 0, 486, 56);
body.appendChild(header);

// 主内容区
const rootBox = box('div', 'tv-root', 0, 56, 486, 779);
body.appendChild(rootBox);

// 左列：播放器
const leftCol = box('div', 'player-col', 0, 56, 486, 504);
rootBox.appendChild(leftCol);
const playerBox = box('div', 'player-box', 0, 140, 486, 360);
leftCol.appendChild(playerBox);
const video = box('video', '', 0, 140, 486, 360);
playerBox.appendChild(video);

// 右列：站点自带的节目单 / 日期条（截图底部那块）
const rightCol = box('div', 'side-panel', 0, 560, 486, 275);
rootBox.appendChild(rightCol);

/* ------------------------------- 跑 fill.js ------------------------------- */

const src = fs.readFileSync(path.join(__dirname, '..', 'windows', 'ui', 'fill.js'), 'utf8');
vm.runInContext(src, sandbox);

const results = [];
function check(name, cond, extra) {
  results.push({ name, ok: !!cond, extra });
}

const on = sandbox.window.__yspFill(true);
check("__yspFill(true) 返回 'on'", on === 'on', 'got=' + on);
check('主内容区成为铺满根 (.ysp-fill-root)', rootBox.classList.contains('ysp-fill-root'));
check('播放器链路每一层都加了 .ysp-fill-node',
  leftCol.classList.contains('ysp-fill-node') && playerBox.classList.contains('ysp-fill-node'));
check('同级的右栏/节目单被隐藏', rightCol.classList.contains('ysp-hide-node'));
check('播放器上方的站点导航条被隐藏', header.classList.contains('ysp-hide-node'));
check('video 走的是 class 铺满（不是内联样式，站点改内联也压不住）',
  video.classList.contains('ysp-fill-video') &&
    video.style.getPropertyValue('width') === '');
check('样式表已插入 <html>', !!document.getElementById('ysp-fill-style'));
check('去灰样式表也在', !!document.getElementById('ysp-calm'));

/* ---- 硬铺满：不依赖站点结构，只要有 video 就一定铺得开 ---- */

check('video 被加上硬铺满标记 (.ysp-fill-video)', video.classList.contains('ysp-fill-video'));
const fillStyle = document.getElementById('ysp-fill-style');
const css = fillStyle ? fillStyle.textContent : '';
check('硬铺满规则含 position:fixed + 宽高 100%',
  /\.ysp-fill-video\{[^}]*position:fixed!important/.test(css) &&
    /\.ysp-fill-video\{[^}]*width:100%!important/.test(css) &&
    /\.ysp-fill-video\{[^}]*height:100%!important/.test(css));
check('硬铺满规则含 object-fit:contain（不裁切画面）',
  /\.ysp-fill-video\{[^}]*object-fit:contain!important/.test(css));
check('控制条被提到画面之上 (.ysp-fill-lift 规则)',
  css.indexOf('.ysp-fill-lift{z-index:2147483001') >= 0);
check('登录弹窗层级最高，不会被画面盖住',
  css.indexOf('[class*="ysplogin"]{z-index:2147483647') >= 0);

const off = sandbox.window.__yspFill(false);
check("__yspFill(false) 返回 'off'", off === 'off', 'got=' + off);
check('关闭后铺满样式表被移除', !document.getElementById('ysp-fill-style'));
check('关闭后所有标记 class 被清掉',
  !rootBox.classList.contains('ysp-fill-root') &&
    !leftCol.classList.contains('ysp-fill-node') &&
    !rightCol.classList.contains('ysp-hide-node') &&
    !header.classList.contains('ysp-hide-node'));
check('关闭后硬铺满标记也被清掉', !video.classList.contains('ysp-fill-video'));

/* ------------------ 场景 B：站点换成响应式布局（链路算不出） ------------------ */

/*
 * 手机窄屏下站点会切成另一套响应式布局，「从 video 往上找父级链路」那一套
 * 很可能算不出来（这里用 video 直接挂在 body 下来模拟最坏情况：path 为空）。
 * 这种情况下绝不能因为链路失败就不铺 —— 硬铺满必须照样生效。
 */
while (body.children.length) body.removeChild(body.children[0]);

const videoB = box('video', '', 0, 120, 486, 273);
body.appendChild(videoB);
const navB = box('div', 'm-nav', 0, 0, 486, 56);
body.appendChild(navB);

const onB = sandbox.window.__yspFill(true);
check("[窄屏/链路算不出] 仍返回 'on'（旧版这里会返回 no-video）", onB === 'on', 'got=' + onB);
check('[窄屏/链路算不出] 画面照样被硬铺满', videoB.classList.contains('ysp-fill-video'));

sandbox.window.__yspFill(false);

/* ---------------------- 场景 C：多个 video 时取最大的 ---------------------- */

while (body.children.length) body.removeChild(body.children[0]);
const smallV = box('video', '', 0, 0, 160, 90);   // 预览小窗
body.appendChild(smallV);
const bigV = box('video', '', 0, 0, 486, 273);    // 真正的主画面
body.appendChild(bigV);

sandbox.window.__yspFill(true);
check('多个 video 时挑画面最大的那个铺满',
  bigV.classList.contains('ysp-fill-video') && !smallV.classList.contains('ysp-fill-video'));
sandbox.window.__yspFill(false);

/* --------------------------------- 输出 --------------------------------- */

let bad = 0;
results.forEach((r) => {
  if (!r.ok) bad++;
  console.log((r.ok ? '  PASS  ' : '  FAIL  ') + r.name + (r.extra ? '   [' + r.extra + ']' : ''));
});
console.log('\n' + (bad === 0 ? '全部通过 (' + results.length + ' 项)' : bad + ' 项失败'));
process.exit(bad === 0 ? 0 : 1);
