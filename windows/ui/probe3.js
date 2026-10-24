/*
 * 差异式诊断：鼠标一动，站点的悬停层就亮起来（几秒后自动收起）。
 * 这里在同一页面里做「快照 → 派发 mousemove → 再快照」，只报变化的元素，
 * 直接指出是哪一层把画面盖灰的。结果写到 window.__yspProbe3。
 */
(function () {
  function snap() {
    var m = {};
    var all = document.querySelectorAll('body *');
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      var cs = window.getComputedStyle(e);
      m[i] = {
        t: e.tagName.toLowerCase(),
        id: e.id || '',
        cl: (typeof e.className === 'string' ? e.className : '').slice(0, 70),
        d: cs.display, v: cs.visibility, o: cs.opacity,
        bgc: cs.backgroundColor,
        bg: (cs.backgroundImage || 'none').slice(0, 120),
        z: cs.zIndex, pos: cs.position,
        pe: cs.pointerEvents,
        r: (function () {
          var r = e.getBoundingClientRect();
          return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
        })(),
      };
    }
    return m;
  }

  var KEY = ['d', 'v', 'o', 'bgc', 'bg', 'z', 'r'];

  var v = document.querySelector('video');
  var res = { video: v ? [v.getBoundingClientRect().width, v.getBoundingClientRect().height] : null };

  var A = snap();
  var els = document.querySelectorAll('body *');
  var d = v || document.body;
  var r = (v || document.body).getBoundingClientRect();
  var cx = Math.round(r.left + r.width / 2), cy = Math.round(r.top + r.height / 2);

  // 从视频元素往上一路往父节点派发一遍鼠标事件（Vue 的悬停逻辑挂在容器上）
  var node = v || document.body;
  while (node && node !== document.body.parentNode) {
    ['mouseover', 'mouseenter', 'mousemove', 'pointermove', 'mouseout'].forEach(function (t) {
      try {
        node.dispatchEvent(new MouseEvent(t, {
          bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy,
        }));
      } catch (e) {}
    });
    node = node.parentNode;
  }

  setTimeout(function () {
    var B = snap();
    var changed = [];
    var elsB = document.querySelectorAll('body *');
    for (var i = 0; i < elsB.length; i++) {
      var a = A[i], b = B[i];
      if (!a || !b) continue;
      var diff = [];
      for (var k = 0; k < KEY.length; k++) {
        var key = KEY[k];
        var va = JSON.stringify(a[key]), vb = JSON.stringify(b[key]);
        if (va !== vb) diff.push(key + ':' + va + '->' + vb);
      }
      if (!diff.length) continue;
      changed.push({
        tag: b.t, id: b.id, cls: b.cl, rect: b.r, z: b.z,
        diff: diff,
        bg: b.bg !== 'none' ? b.bg : '',
        bgc: b.bgc,
      });
    }
    res.changed = changed;
    var vid = document.querySelector('video');
    res.videoBox = vid ? (function () {
      var rr = vid.getBoundingClientRect();
      return [Math.round(rr.left), Math.round(rr.top), Math.round(rr.width), Math.round(rr.height)];
    })() : null;
    window.__yspProbe3 = JSON.stringify(res, null, 1);
  }, 500);
  return 'probe3-scheduled';
})();
