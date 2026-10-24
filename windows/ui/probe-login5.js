/* 探测：isSigned()/info() 的真实解析值 + 登录框内按钮清单 */
(function () {
  window.__yspProbeResult = 'pending';
  var L = window.yspLogin && window.yspLogin.default;
  if (!L) { window.__yspProbeResult = 'no-sdk'; return 'no-sdk'; }
  var out = [];
  Promise.resolve()
    .then(function () { return L.isSigned(); })
    .then(function (r) { out.push('isSigned_resolved=' + JSON.stringify(r)); })
    .catch(function (e) { out.push('isSigned_rej=' + e.message); })
    .then(function () { return L.info().catch(function (e) { return 'info_err:' + e.message; }); })
    .then(function (r) {
      out.push('info_resolved=' + JSON.stringify(r).slice(0, 400));
      // 登录框内的所有可点元素
      var btns = [];
      document.querySelectorAll('.ysplogin-signin [class*="icon"], .ysplogin-signin [class*="other"], .ysplogin-signin [class*="way"], .ysplogin-signin img').forEach(function (el) {
        var r2 = el.getBoundingClientRect();
        btns.push({ tag: el.tagName, c: String(el.className).slice(0, 50), w: Math.round(r2.width), h: Math.round(r2.height) });
      });
      out.push('signin_btn_candidates=' + JSON.stringify(btns.slice(0, 20)));
      // 顶层 SDk 类名全集
      var cls = new Set();
      document.querySelectorAll('[class*="ysplogin"]').forEach(function (el) {
        String(el.className).split(/\s+/).forEach(function (c) { if (c.indexOf('ysplogin') === 0) cls.add(c); });
      });
      out.push('ysplogin_classes=' + JSON.stringify(Array.from(cls).slice(0, 60)));
      window.__yspProbeResult = out.join('\n');
    });
  return 'ok';
})();
