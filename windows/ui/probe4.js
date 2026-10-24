/*
 * 不需要真实鼠标：把站点那几个"悬停才出现"的层强制显示，读它们的实际样式，
 * 同时把样式表里命中这些类名的规则原文捞出来 —— 一眼看出是哪条规则在画灰。
 * 结果写 window.__yspProbe3。
 */
(function () {
  var SELECTORS = ['.y-full-bg', '.video-status-tip', '.y-full', '.con.poster', '.tv-main-con-l-vid'];

  function ruleText(sel) {
    var key = sel.replace(/^\./, '');
    var out = [];
    for (var i = 0; i < document.styleSheets.length; i++) {
      var rules;
      try {
        rules = document.styleSheets[i].cssRules;
      } catch (e) {
        continue;
      }
      if (!rules) continue;
      for (var j = 0; j < rules.length; j++) {
        var r = rules[j];
        var t = r.cssText || '';
        if (t.indexOf(key) < 0) continue;
        if (t.indexOf('@') === 0) continue;
        out.push(t.replace(/\s+/g, ' ').slice(0, 400));
        if (out.length > 12) break;
      }
    }
    return out;
  }

  function forced(sel) {
    var e = document.querySelector(sel);
    if (!e) return null;
    var before = window.getComputedStyle(e).display;
    e.style.display = 'block';
    void e.offsetWidth;
    var cs = window.getComputedStyle(e);
    var r = e.getBoundingClientRect();
    var info = {
      sel: sel,
      beforeDisplay: before,
      rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
      bg: (cs.backgroundImage || '').slice(0, 200),
      bgc: cs.backgroundColor,
      op: cs.opacity,
      z: cs.zIndex,
      filter: cs.filter,
      bdf: cs.backdropFilter || cs.webkitBackdropFilter || '',
      html: e.outerHTML.replace(/\s+/g, ' ').slice(0, 400),
    };
    e.style.display = before === 'none' ? 'none' : before; // 还原
    return info;
  }

  var res = { items: [], rules: {} };
  SELECTORS.forEach(function (s) {
    var f = forced(s);
    if (f) res.items.push(f);
    var rr = ruleText(s);
    if (rr.length) res.rules[s] = rr;
  });

  // 统计视频上方（含播放区）所有可见且在视频范围内、宽度>60% 的元素，看谁在画背景
  var v = document.querySelector('video');
  res.overlayLike = [];
  if (v) {
    var vr = v.getBoundingClientRect();
    var all = document.querySelectorAll('body *');
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      var cs = window.getComputedStyle(e);
      if (cs.display === 'none' || cs.visibility === 'hidden') continue;
      if (parseFloat(cs.opacity) < 0.02) continue;
      var r = e.getBoundingClientRect();
      if (r.width < vr.width * 0.5) continue;
      var hasBg = (cs.backgroundImage && cs.backgroundImage !== 'none') ||
        (cs.backgroundColor && cs.backgroundColor !== 'rgba(0, 0, 0, 0)');
      if (!hasBg) continue;
      res.overlayLike.push({
        tag: e.tagName.toLowerCase(),
        cls: (typeof e.className === 'string' ? e.className : '').slice(0, 60),
        id: e.id || '',
        rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
        bgc: cs.backgroundColor,
        bg: (cs.backgroundImage || '').slice(0, 90),
        z: cs.zIndex, pos: cs.position, op: cs.opacity,
      });
      if (res.overlayLike.length > 25) break;
    }
  }

  window.__yspProbe3 = JSON.stringify(res, null, 1);
  return 'probe4-done';
})();
