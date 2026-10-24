/* 找出站点控制条上的「全屏」按钮位置，供真实点击测试用 */
(function () {
  var out = [];
  function push(s) { out.push(s); }
  var sel = '.y-full-control [class*=full], [class*=fullscreen], [class*=full-screen], [title*=全屏], [aria-label*=全屏]';
  var hits = [];
  document.querySelectorAll(sel).forEach(function (el) {
    var r = el.getBoundingClientRect();
    var cs = getComputedStyle(el);
    hits.push({
      tag: el.tagName, c: String(el.className).slice(0, 60), t: el.title || el.getAttribute('aria-label') || '',
      x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2),
      w: Math.round(r.width), h: Math.round(r.height), d: cs.display, v: cs.visibility,
    });
  });
  push('full_candidates=' + JSON.stringify(hits.slice(0, 15)));

  var fc = document.querySelector('.y-full-control');
  if (fc) {
    var kids = [];
    Array.prototype.slice.call(fc.children).forEach(function (k) {
      var r = k.getBoundingClientRect();
      kids.push({ c: String(k.className).slice(0, 50), x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) });
    });
    push('y_full_control=' + JSON.stringify(kids));
    var rr = fc.getBoundingClientRect();
    push('y_full_control_rect=' + JSON.stringify({ x: Math.round(rr.x), y: Math.round(rr.y), w: Math.round(rr.width), h: Math.round(rr.height) }));
  } else push('y_full_control=NONE');
  push('vw=' + innerWidth + ' vh=' + innerHeight);
  window.__yspProbeResult = out.join('\n');
  return 'ok';
})();
