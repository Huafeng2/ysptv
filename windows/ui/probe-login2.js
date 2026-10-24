/*
 * 深挖登录 SDK：yspLogin.default 上到底有什么方法（找 show/open/login 之类），
 * 顺便把登录态存放位置（cookie / localStorage）一并列出来，好判断"是否已登录"。
 * 结果写 window.__yspProbeLogin2。
 */
(function () {
  function methods(o, depth) {
    var out = [];
    if (!o) return out;
    var names = [];
    try {
      names = Object.getOwnPropertyNames(o);
    } catch (e) {}
    var proto = Object.getPrototypeOf(o);
    if (proto && depth > 0) {
      try {
        names = names.concat(Object.getOwnPropertyNames(proto));
      } catch (e) {}
    }
    names.forEach(function (n) {
      var v;
      try {
        v = o[n];
      } catch (e) {
        return;
      }
      if (typeof v !== 'function') return;
      if (n === 'constructor') return;
      out.push(n);
    });
    return out;
  }

  var res = {};
  var L = window.yspLogin;
  res.yspLogin_keys = L ? Object.keys(L) : null;
  res.yspLogin_default_type = L ? typeof L.default : null;
  res.yspLogin_default_methods = L && L.default ? methods(L.default, 2) : null;
  res.yspLogin_default_ownKeys = L && L.default ? Object.getOwnPropertyNames(L.default).slice(0, 40) : null;
  try {
    res.yspLogin_default_str = L && L.default ? String(L.default).slice(0, 300) : null;
  } catch (e) {}

  // 是否有现成的登录实例挂在别处
  res.candidates = [];
  for (var k in window) {
    if (!/ysp|login|account|user/i.test(k)) continue;
    var v2;
    try {
      v2 = window[k];
    } catch (e) {
      continue;
    }
    if (!v2 || typeof v2 !== 'object' || v2 === window.yspLogin) continue;
    var ms = methods(v2, 1);
    if (!ms.length) continue;
    if (!ms.some(function (m) { return /login|show|open|dialog/i.test(m); })) continue;
    res.candidates.push({ name: k, methods: ms.slice(0, 25) });
    if (res.candidates.length > 12) break;
  }

  // 登录态存放位置
  res.cookies = (document.cookie || '').split(';').map(function (s) {
    return s.split('=')[0].trim();
  }).filter(Boolean).slice(0, 30);
  try {
    res.lsKeys = Object.keys(localStorage).slice(0, 40);
  } catch (e) {
    res.lsKeys = null;
  }
  try {
    res.ssKeys = Object.keys(sessionStorage).slice(0, 30);
  } catch (e) {
    res.ssKeys = null;
  }

  window.__yspProbeLogin2 = JSON.stringify(res, null, 1);
  return 'probe-login2-done';
})();
