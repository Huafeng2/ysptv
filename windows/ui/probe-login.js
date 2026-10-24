/*
 * 找登录入口：站点登录是 yspLogin.min.js 的页面内弹窗。
 * 这里探 ① 全局登录 SDK 暴露了什么方法；② 页面上「登录」元素在哪、
 * 是否被我们的铺满样式藏掉了。结果写 window.__yspProbeLogin。
 */
(function () {
  function keys(o) {
    try {
      return Object.keys(o).slice(0, 40);
    } catch (e) {
      return [];
    }
  }
  function typeOf(o) {
    try {
      return typeof o;
    } catch (e) {
      return 'err';
    }
  }

  var res = {};

  // 1) 可能的登录 SDK 全局
  var names = ['yspLogin', 'YspLogin', 'yspAccount', 'YSPLogin', 'login', 'CCTVVideo', 'yspAccountLogin'];
  res.globals = {};
  names.forEach(function (n) {
    try {
      var v = window[n];
      if (v === undefined) return;
      res.globals[n] = { type: typeOf(v), keys: keys(v) };
    } catch (e) {}
  });

  // 2) 遍历 window 上所有名字里带 login / account 的对象
  res.windowLike = [];
  try {
    for (var k in window) {
      if (!/login|account|passport|ysp/i.test(k)) continue;
      var v2;
      try {
        v2 = window[k];
      } catch (e) {
        continue;
      }
      if (!v2 || (typeof v2 !== 'object' && typeof v2 !== 'function')) continue;
      res.windowLike.push({ name: k, type: typeof v2, keys: keys(v2).slice(0, 20) });
      if (res.windowLike.length > 25) break;
    }
  } catch (e) {}

  // 3) 页面上带「登录」字样的元素
  res.loginEls = [];
  var all = document.querySelectorAll('a,div,span,button,li,p,i');
  for (var i = 0; i < all.length && res.loginEls.length < 20; i++) {
    var e = all[i];
    var t = (e.textContent || '').replace(/\s+/g, '').trim();
    if (t.length === 0 || t.length > 6) continue;
    if (t !== '登录' && t !== '立即登录' && t !== '登录/注册' && t !== '注册') continue;
    if (e.children.length > 0) continue; // 只要叶子节点
    var cs = getComputedStyle(e);
    var r = e.getBoundingClientRect();
    // 找出是否被铺满隐藏（自己或祖先带 ysp-hide-node，或祖先 display:none）
    var hiddenByFill = false;
    var n = e;
    while (n && n !== document.body) {
      if (n.classList && n.classList.contains('ysp-hide-node')) { hiddenByFill = true; break; }
      n = n.parentElement;
    }
    res.loginEls.push({
      tag: e.tagName.toLowerCase(),
      cls: (typeof e.className === 'string' ? e.className : '').slice(0, 70),
      id: e.id || '',
      text: t,
      rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
      vis: cs.visibility,
      disp: cs.display,
      hiddenByFill: hiddenByFill,
      parentCls: e.parentElement && e.parentElement.className
        ? String(e.parentElement.className).slice(0, 70) : '',
    });
  }

  // 4) 站点在用的登录样式表/脚本是否已加载
  res.resources = [];
  try {
    var es = performance.getEntriesByType('resource') || [];
    for (var j = 0; j < es.length; j++) {
      var u = es[j].name || '';
      if (/login|account|passport/i.test(u)) res.resources.push(u.slice(0, 140));
      if (res.resources.length > 12) break;
    }
  } catch (e) {}

  window.__yspProbeLogin = JSON.stringify(res, null, 1);
  return 'probe-login-done';
})();
