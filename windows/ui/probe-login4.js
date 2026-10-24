/* 深入探测：SDK 成员类型、登录弹窗真实宿主节点、未登录遮罩上的登录按钮 */
(function () {
  var out = [];
  function push(s) { out.push(s); }
  var L = window.yspLogin && window.yspLogin.default;
  if (!L) { window.__yspProbeResult = 'no-sdk'; return 'no-sdk'; }

  // 1) 成员类型
  var t = {};
  Object.keys(L).forEach(function (k) {
    var v = L[k];
    t[k] = typeof v + (typeof v === 'function' ? '' : '=' + (typeof v === 'object' ? (v && v.constructor && v.constructor.name) : String(v)).slice(0, 40));
  });
  push('members=' + JSON.stringify(t));

  // 2) 同步调用一遍
  ['isSigned', 'checkState', 'info', 'cookie', 'validUrl'].forEach(function (m) {
    try {
      var r = typeof L[m] === 'function' ? L[m]() : L[m];
      push('call.' + m + '=' + Object.prototype.toString.call(r) + ' ' + String(r && r.constructor && r.constructor.name).slice(0, 30));
    } catch (e) { push('call.' + m + '_err=' + e.message); }
  });

  // 3) 所有 class 含 login 的元素（含深度 + 是否在 shadow root）
  var hits = [];
  function walk(root, path) {
    var els;
    try { els = root.querySelectorAll('*'); } catch (e) { return; }
    for (var i = 0; i < els.length && hits.length < 40; i++) {
      var el = els[i];
      var cn = typeof el.className === 'string' ? el.className : '';
      if (!/login|signin|qrcode|scan/i.test(cn)) continue;
      var r = el.getBoundingClientRect();
      var cs = getComputedStyle(el);
      hits.push({
        c: cn.slice(0, 70), tag: el.tagName,
        w: Math.round(r.width), h: Math.round(r.height),
        disp: cs.display, vis: cs.visibility, pos: cs.position, z: cs.zIndex,
        txt: (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 50),
      });
    }
    // shadow roots
    for (var j = 0; j < els.length; j++) {
      if (els[j].shadowRoot) walk(els[j].shadowRoot, path + '>shadow');
    }
  }
  walk(document, 'doc');
  push('login_els=' + JSON.stringify(hits));

  // 4) 未登录遮罩上的「立即登录」按钮
  var b = document.querySelector('.winA-mask-unLogin-bottom-img, .winD-history-box-login');
  if (b) {
    var bb = b.getBoundingClientRect();
    var bc = getComputedStyle(b);
    push('login_btn=' + JSON.stringify({ cls: b.className, txt: (b.textContent || '').trim().slice(0, 30),
      w: Math.round(bb.width), h: Math.round(bb.height), disp: bc.display, vis: bc.visibility }));
  } else push('login_btn=NONE');

  push('ua=' + navigator.userAgent);
  window.__yspProbeResult = out.join('\n');
  return 'ok';
})();
