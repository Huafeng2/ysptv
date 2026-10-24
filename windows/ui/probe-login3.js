/* 探测登录 SDK：弹窗 DOM 结构、微信扫码入口、登录态接口返回形状 */
(function () {
  var out = [];
  function push(s) { out.push(s); }
  var L = window.yspLogin && window.yspLogin.default;

  push('has_sdk=' + !!L);
  try { push('isSigned=' + JSON.stringify(L.isSigned())); } catch (e) { push('isSigned_err=' + e.message); }
  try { push('info=' + JSON.stringify(L.info())); } catch (e) { push('info_err=' + e.message); }
  try { push('cookie=' + JSON.stringify(L.cookie())); } catch (e) { push('cookie_err=' + e.message); }
  try { push('checkState=' + JSON.stringify(L.checkState())); } catch (e) { push('checkState_err=' + e.message); }
  try { push('targetUrl=' + JSON.stringify(L.targetUrl)); } catch (e) { push('targetUrl_err=' + e.message); }

  // 弹窗结构
  var dlg = document.querySelector('.ysp-login, .ysp_login, [class*="login"][class*="modal"], [class*="login"][class*="dialog"], [class*="Login"]');
  if (dlg) {
    push('login_root_class=' + dlg.className);
    push('login_root_id=' + dlg.id);
    push('login_root_html_head=' + String(dlg.outerHTML).slice(0, 700));
  } else {
    push('login_root=NONE');
  }

  // 列出所有可见的 fixed 定位的大块（弹窗候选）
  var cands = [];
  var all = document.querySelectorAll('div,section,aside');
  for (var i = 0; i < all.length; i++) {
    var el = all[i];
    var cs = getComputedStyle(el);
    if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;
    var r = el.getBoundingClientRect();
    if (r.width < 200 || r.height < 150) continue;
    if (r.width > innerWidth * 0.95) continue;
    var z = parseInt(cs.zIndex || '0', 10) || 0;
    if (z < 100) continue;
    cands.push({ cls: String(el.className).slice(0, 80), id: el.id, w: Math.round(r.width), h: Math.round(r.height), z: z, pos: cs.position });
  }
  push('fixed_layers=' + JSON.stringify(cands.slice(0, 12)));

  // 扫 iframe（登录框有可能是独立 iframe）
  var ifr = [];
  document.querySelectorAll('iframe').forEach(function (f) {
    var r = f.getBoundingClientRect();
    if (r.width > 100 && r.height > 100) ifr.push({ src: f.src, cls: f.className, w: Math.round(r.width), h: Math.round(r.height) });
  });
  push('iframes=' + JSON.stringify(ifr));

  // cookie 快照
  push('cookie_ysp_uinfo_pc=' + (document.cookie.match(/ysp_uinfo_pc=([^;]+)/) || ['', ''])[1].slice(0, 120));
  push('cookie_newLogin=' + (document.cookie.match(/newLogin=([^;]+)/) || ['', ''])[1].slice(0, 120));

  window.__yspProbeResult = out.join('\n');
  return 'ok';
})();
