/*
 * 深度诊断：把「鼠标悬停时冒出来的那层灰」查清楚。
 * 重点看 .y-full-bg / .video-status-tip 这两个只在高亮时进入元素栈的层，
 * 以及样式表里所有带 :hover 的规则（找出是哪条规则让画面发灰）。
 * 结果写到 window.__yspProbe2，由主进程落盘。
 */
(function () {
  function st(el, depth) {
    var cs = window.getComputedStyle(el);
    var r = el.getBoundingClientRect();
    var o = {
      tag: el.tagName.toLowerCase(),
      id: el.id || '',
      cls: (typeof el.className === 'string' ? el.className : '').slice(0, 80),
      rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
      pos: cs.position,
      z: cs.zIndex,
      op: cs.opacity,
      vis: cs.visibility,
      disp: cs.display,
      bg: (cs.backgroundImage || '').slice(0, 200),
      bgc: cs.backgroundColor,
      bdf: cs.backdropFilter || cs.webkitBackdropFilter || '',
      filter: cs.filter,
      trans: cs.transition ? cs.transition.slice(0, 120) : '',
      pe: cs.pointerEvents,
    };
    if (depth > 0) {
      o.kids = [];
      for (var i = 0; i < el.children.length && i < 12; i++) {
        o.kids.push(st(el.children[i], depth - 1));
      }
    }
    return o;
  }

  function find(sel) {
    try {
      var e = document.querySelector(sel);
      return e ? st(e, 2) : null;
    } catch (err) {
      return null;
    }
  }

  function html(sel) {
    try {
      var e = document.querySelector(sel);
      return e ? e.outerHTML.replace(/\s+/g, ' ').slice(0, 1200) : null;
    } catch (err) {
      return null;
    }
  }

  // 扫样式表里所有 :hover 规则，挑出会和"变灰/遮罩"有关的
  var hoverRules = [];
  try {
    for (var i = 0; i < document.styleSheets.length; i++) {
      var ss = document.styleSheets[i];
      var rules;
      try {
        rules = ss.cssRules;
      } catch (e) {
        continue;
      }
      if (!rules) continue;
      for (var j = 0; j < rules.length; j++) {
        var r = rules[j];
        if (!r.selectorText || r.selectorText.indexOf(':hover') < 0) continue;
        var t = r.cssText || '';
        if (/opacity|background|filter|display|visibility|transform/.test(t)) {
          hoverRules.push(t.replace(/\s+/g, ' ').slice(0, 260));
        }
        if (hoverRules.length > 60) break;
      }
    }
  } catch (e) {}

  // 找所有有 backdrop-filter 或大面积半透明黑的元素
  var wash = [];
  var all = document.querySelectorAll('*');
  for (var k = 0; k < all.length; k++) {
    var e2 = all[k];
    var c = window.getComputedStyle(e2);
    var rr = e2.getBoundingClientRect();
    if (rr.width < 300 || rr.height < 150) continue;
    if (c.display === 'none' || c.visibility === 'hidden') continue;
    var bdf = c.backdropFilter || c.webkitBackdropFilter || '';
    var alphaBg = /rgba\(\s*\d+\s*,\s*\d+\s*,\s*\d+\s*,\s*0?\.\d+\)/.test(c.backgroundColor || '');
    if (bdf && bdf !== 'none') {
      wash.push({ why: 'backdrop-filter', e: st(e2, 0), bdf: bdf });
    } else if (alphaBg && rr.width * rr.height > 200000) {
      wash.push({ why: 'semi-bg', e: st(e2, 0) });
    }
  }

  var res = {
    videoRect: (function () {
      var v = document.querySelector('video');
      if (!v) return null;
      var r = v.getBoundingClientRect();
      return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
    })(),
    yFullBg: find('.y-full-bg'),
    yFullBgHtml: html('.y-full-bg'),
    statusTip: find('.video-status-tip'),
    statusTipHtml: html('.video-status-tip'),
    controlBar: find('.vjs-control-bar'),
    poster: find('.con.poster'),
    hoverRules: hoverRules,
    wash: wash.slice(0, 25),
  };
  window.__yspProbe2 = JSON.stringify(res, null, 1);
  return 'probe2-scheduled';
})();
