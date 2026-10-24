/*
 * 央视频 TV · 播放页内的浮层换台条（与 fill.js 一起注入到播放页）
 *
 * 为什么放在页面里而不是主进程的 WebContentsView：
 *   全屏（沉浸）模式下侧栏被隐藏，必须在画面上给出换台手段。
 *   而"鼠标动了才浮现、几秒不动就淡出"这件事只有页面里能感知（主进程拿不到鼠标事件），
 *   所以控件画在页面内，按钮动作通过 window.__yspTv.ui() 转给主进程执行。
 *
 * 行为：
 *   - 只在沉浸模式显示；鼠标一进画面就浮现，静止 3.2 秒自动淡出；
 *   - 内容：‹ 上一台 | 电台名 idx/总数 | 下一台 › | 登录 | 退出全屏；
 *   - 未登录时才显示「登录」按钮。
 *
 * 调用：window.__yspTvUI({on,name,idx,total,signed,nick})
 */
(function () {
  if (window.__yspTvUI) return; // 已经定义过，别重复注入

  var HOST_ID = 'ysp-tvui';
  var STYLE_ID = 'ysp-tvui-style';
  var HIDE_MS = 3200;
  var CLS_SHOW = 'yspv-show';

  var st = { on: false, name: '', idx: 0, total: 0, signed: false, nick: '' };
  var hideTimer = null;

  // 配色与外壳（ui/index.html）保持一致：同一个品牌红、同一套灰阶。
  var CSS =
    '#' + HOST_ID + '{position:fixed!important;left:0!important;top:0!important;right:0!important;' +
      'height:0!important;width:auto!important;z-index:2147483640!important;pointer-events:none!important;' +
      'margin:0!important;padding:0!important;border:0!important;background:none!important;}' +
    '#' + HOST_ID + ' .yspv-bar{position:absolute!important;left:50%!important;top:18px!important;' +
      'transform:translate(-50%,-16px);display:flex!important;align-items:center!important;gap:6px!important;' +
      'padding:7px 9px!important;border-radius:999px!important;box-sizing:border-box!important;' +
      'background:rgba(11,13,17,.92)!important;border:1px solid rgba(255,255,255,.1)!important;' +
      'box-shadow:0 16px 40px rgba(0,0,0,.6),0 1px 0 rgba(255,255,255,.06) inset!important;' +
      'opacity:0;pointer-events:none!important;white-space:nowrap!important;' +
      'transition:opacity .22s cubic-bezier(.22,1,.36,1),transform .22s cubic-bezier(.22,1,.36,1)!important;' +
      'font:13px/1 "Microsoft YaHei UI","Microsoft YaHei",system-ui,sans-serif!important;color:#eaeef5!important;}' +
    '#' + HOST_ID + '.' + CLS_SHOW + ' .yspv-bar{opacity:1!important;transform:translate(-50%,0)!important;' +
      'pointer-events:auto!important;}' +
    '#' + HOST_ID + ' .yspv-btn{-webkit-appearance:none!important;appearance:none!important;' +
      'border:1px solid transparent!important;margin:0!important;display:inline-block!important;height:30px!important;' +
      'padding:0 13px!important;border-radius:999px!important;cursor:pointer!important;' +
      'background:rgba(255,255,255,.07)!important;color:#d5dbe5!important;' +
      'font:inherit!important;line-height:28px!important;vertical-align:middle!important;' +
      'transition:background .15s ease,color .15s ease,border-color .15s ease!important;}' +
    '#' + HOST_ID + ' .yspv-btn:hover{background:rgba(255,255,255,.15)!important;color:#fff!important;}' +
    '#' + HOST_ID + ' .yspv-btn:active{background:rgba(255,255,255,.22)!important;}' +
    '#' + HOST_ID + ' .yspv-btn.yspv-pri{background:#e8262d!important;border-color:rgba(255,255,255,.14)!important;color:#fff!important;}' +
    '#' + HOST_ID + ' .yspv-btn.yspv-pri:hover{background:#f5404a!important;}' +
    '#' + HOST_ID + ' .yspv-nm{max-width:44vw!important;overflow:hidden!important;text-overflow:ellipsis!important;' +
      'padding:0 10px!important;font-weight:600!important;letter-spacing:.2px!important;}' +
    '#' + HOST_ID + ' .yspv-num{color:#98a2b3!important;font-size:11.5px!important;padding-right:4px!important;' +
      'font-variant-numeric:tabular-nums!important;}' +
    '#' + HOST_ID + ' .yspv-sep{width:1px!important;height:18px!important;flex:0 0 auto!important;' +
      'background:rgba(255,255,255,.13)!important;margin:0 4px!important;}';

  function injectStyle() {
    if (document.getElementById(STYLE_ID)) return;
    var s = document.createElement('style');
    s.id = STYLE_ID;
    s.textContent = CSS;
    (document.head || document.documentElement).appendChild(s);
  }

  function fire(action) {
    try {
      if (window.__yspTv && typeof window.__yspTv.ui === 'function') window.__yspTv.ui(action);
    } catch (e) {}
  }

  function mkBtn(text, action, extra) {
    var b = document.createElement('button');
    b.type = 'button';
    b.className = 'yspv-btn' + (extra ? ' ' + extra : '');
    b.textContent = text;
    b.addEventListener('click', function (e) {
      e.preventDefault();
      e.stopPropagation();
      reveal(); // 点完别马上收，让用户看清结果
      fire(action);
    });
    return b;
  }

  var els = null;

  /**
   * 挂载点：站点自己的「全屏」走的是 HTML5 全屏，进入后只有全屏元素那一棵子树会被渲染，
   * 挂在 body 上的浮层会直接消失。所以有全屏元素时就挂进全屏元素里，退出时再挂回 body。
   */
  function mount() {
    var host = document.getElementById(HOST_ID);
    if (!host) return null;
    var target = document.fullscreenElement || document.body || document.documentElement;
    if (host.parentNode !== target) target.appendChild(host);
    return host;
  }

  function build() {
    injectStyle();
    var host = document.getElementById(HOST_ID);
    if (host) {
      mount();
      return host;
    }

    host = document.createElement('div');
    host.id = HOST_ID;

    var bar = document.createElement('div');
    bar.className = 'yspv-bar';

    var prev = mkBtn('‹ 上一台', 'prev');
    var nm = document.createElement('div');
    nm.className = 'yspv-nm';
    var num = document.createElement('div');
    num.className = 'yspv-num';
    var next = mkBtn('下一台 ›', 'next');
    var sep = document.createElement('div');
    sep.className = 'yspv-sep';
    var login = mkBtn('登录', 'login', 'yspv-pri');
    var exit = mkBtn('退出全屏', 'exitfs');

    bar.appendChild(prev);
    bar.appendChild(nm);
    bar.appendChild(num);
    bar.appendChild(next);
    bar.appendChild(sep);
    bar.appendChild(login);
    bar.appendChild(exit);
    host.appendChild(bar);
    (document.body || document.documentElement).appendChild(host);

    els = { host: host, nm: nm, num: num, login: login, sep: sep };
    mount();
    return host;
  }

  function conceal() {
    if (window.__yspTvUIHold) return; // 调试：钉住不自动收
    var host = document.getElementById(HOST_ID);
    if (host) host.classList.remove(CLS_SHOW);
  }

  function reveal() {
    if (!st.on) return;
    var host = build();
    host.classList.add(CLS_SHOW);
    clearTimeout(hideTimer);
    // 调试开关：window.__yspTvUIHold = true 时钉住不自动收（正常使用不会设）
    if (window.__yspTvUIHold) return;
    hideTimer = setTimeout(conceal, HIDE_MS);
  }

  function onMove() {
    if (!st.on) return;
    reveal();
  }

  document.addEventListener('mousemove', onMove, true);
  document.addEventListener('mousedown', onMove, true);
  document.addEventListener('touchstart', onMove, true);
  // 进出 HTML5 全屏时把浮层搬进/搬出全屏元素
  document.addEventListener('fullscreenchange', function () {
    if (!document.getElementById(HOST_ID)) return;
    mount();
    if (st.on) reveal();
  });

  window.__yspTvUI = function (o) {
    o = o || {};
    st.on = !!o.on;
    st.name = String(o.name || '');
    st.idx = Number(o.idx) || 0;
    st.total = Number(o.total) || 0;
    st.signed = !!o.signed;

    if (!st.on) {
      clearTimeout(hideTimer);
      conceal();
      return 'off';
    }
    var host = build();
    els.nm.textContent = st.name || '央视频直播';
    els.num.textContent = st.total ? st.idx + '/' + st.total : '';
    els.login.style.display = st.signed ? 'none' : '';
    els.sep.style.display = st.signed ? 'none' : '';
    host.classList.add(CLS_SHOW);
    clearTimeout(hideTimer);
    if (window.__yspTvUIHold) return 'on'; // 调试：钉住不自动收
    hideTimer = setTimeout(conceal, HIDE_MS); // 切台后先亮一下再自己收
    return 'on';
  };
})();
