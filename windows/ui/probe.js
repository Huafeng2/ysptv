/*
 * 诊断脚本：找出「鼠标移入播放区后出现的那层灰色遮罩」到底是什么元素。
 * 由主进程 executeJavaScript 注入到播放页执行，返回 JSON 字符串。
 * 只在设了 YSP_PROBE 时运行，正常使用不会加载。
 */
(function () {
  function brief(el) {
    if (!el || !el.tagName) return null;
    var cs = window.getComputedStyle(el);
    var r = el.getBoundingClientRect();
    return {
      tag: el.tagName.toLowerCase(),
      id: el.id || '',
      cls: (typeof el.className === 'string' ? el.className : '').slice(0, 120),
      rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
      pos: cs.position,
      z: cs.zIndex,
      op: cs.opacity,
      vis: cs.visibility,
      disp: cs.display,
      bg: (cs.backgroundImage || '').slice(0, 160),
      bgc: cs.backgroundColor,
      filter: cs.filter,
      pe: cs.pointerEvents,
      txt: (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60),
    };
  }

  function stackAt(x, y, n) {
    var els = document.elementsFromPoint(x, y) || [];
    var out = [];
    for (var i = 0; i < Math.min(els.length, n); i++) out.push(brief(els[i]));
    return out;
  }

  function waitVideo(cb, tries) {
    tries = tries || 0;
    var v = document.querySelector('video');
    if (v && v.getBoundingClientRect().width > 100) return cb(v);
    if (tries > 60) return cb(null);
    setTimeout(function () { waitVideo(cb, tries + 1); }, 500);
  }

  waitVideo(function (v) {
    var res = { ok: !!v };
    if (!v) return done();
    var r = v.getBoundingClientRect();
    var cx = Math.round(r.left + r.width / 2);
    var cy = Math.round(r.top + r.height / 2);
    res.video = [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];

    // 悬停前
    res.before = stackAt(cx, cy, 12);

    // 模拟鼠标移入（把常见的事件都发一遍）
    var tgt = document.elementFromPoint(cx, cy) || v;
    ['mouseover', 'mouseenter', 'mousemove', 'pointerover', 'pointermove'].forEach(function (t) {
      try {
        tgt.dispatchEvent(new MouseEvent(t, {
          bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy,
        }));
      } catch (e) {}
    });

    setTimeout(function () {
      res.after = stackAt(cx, cy, 12);

      // 再扫一遍全页面：覆盖面积大、有渐变/半透明底、并且是挂在视频附近的层
      var hits = [];
      var all = document.querySelectorAll('div,section,aside,span');
      for (var i = 0; i < all.length && hits.length < 40; i++) {
        var e = all[i];
        var cs = window.getComputedStyle(e);
        var rr = e.getBoundingClientRect();
        if (rr.width < 200 || rr.height < 120) continue;
        if (cs.display === 'none' || cs.visibility === 'hidden') continue;
        if (parseFloat(cs.opacity) < 0.01) continue;
        var hasGrad = /gradient/i.test(cs.backgroundImage || '');
        var semi = /rgba\(.+0?\.\d+\)/.test(cs.backgroundColor || '');
        if (!hasGrad && !semi) continue;
        if (rr.left > cx + rr.width || rr.left + rr.width < r.left) continue;
        hits.push(brief(e));
      }
      res.candidates = hits;
      done();
    }, 400);

    function done() {
      window.__yspProbeResult = JSON.stringify(res, null, 1);
    }
  });
  return 'probe-scheduled';
})();
