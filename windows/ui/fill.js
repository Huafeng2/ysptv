/*
 * 央视频 TV · 页面铺满脚本（由主进程用 executeJavaScript 注入到播放页）
 *
 * 央视频 PC 直播页的播放器被夹在它自己的「顶部导航 + 右侧频道栏 + 下方节目单」里，
 * 实际只有 890x500，右侧和上下留一大片黑边。这里不改动播放逻辑，只用 CSS：
 *   1. 从 video 往上找出「播放器盒子」和它到页面根节点的完整链路；
 *   2. 让这条链路上的每一层都 100% 宽高（干掉 max-width / padding）；
 *   3. 隐藏链路上每一层的同级元素 —— 页面自带的右栏、节目单就都没了；
 *   4. 隐藏所有位于播放器上方的 body 子元素（站点头部），但跳过浮层/弹窗，
 *      避免把登录框也藏掉。
 * 全程只碰样式，不动 DOM 结构、不动播放器 JS，随时可以一键还原。
 *
 * 调用：window.__yspFill(true|false)  返回 'on' / 'off' / 'no-video'
 */
(function () {
  var STYLE_ID = 'ysp-fill-style';
  var CALM_ID = 'ysp-calm'; // 与安卓端注入的 CALM_JS 用同一个 id，避免重复插两条一样的规则
  var CLS_NODE = 'ysp-fill-node';
  var CLS_ROOT = 'ysp-fill-root';
  var CLS_HIDE = 'ysp-hide-node';
  var CLS_TOPBAR = 'ysp-fill-topbar';
  var CLS_VIDEO = 'ysp-fill-video'; // 直接抢到最上层的那个 <video>
  var CLS_LIFT = 'ysp-fill-lift';   // 站点自己的控制条：提到画面之上，别被盖住
  var CLS_KEEP = 'ysp-keep-layer';  // 弹层（登录框等）：不许被藏，且永远压在画面之上

  /*
   * 层级规划（都放在 int 上限附近，避免和站点自己的 z-index 打架）：
   *   2147483000  视频画面（fixed，铺满视口）
   *   2147483001  站点控制条 / 播放菜单
   *   2147483640  我们的换台条（tvui.js）
   *   2147483647  登录弹窗 —— 永远最高，不能被画面盖住
   */
  var Z_VIDEO = 2147483000;
  var Z_LIFT = 2147483001;
  var Z_LOGIN = 2147483647;

  /*
   * 「去灰」：站点在鼠标一动的时候，会在画面上叠两层黑色渐变（几秒后自己收）——
   *   .video-status-tip  顶部 20% 高，linear-gradient(#000 → rgba(0,0,0,.65) → transparent)
   *   .y-full-control    底部控制条的黑底渐变
   * 结果就是画面顶上蒙一层灰。这里只把「背景」清掉，按钮本身保持原样、照样能点。
   */
  var CALM_CSS =
    '.video-status-tip{background:none!important;background-image:none!important;}' +
    '.y-full-control{background:none!important;background-image:none!important;}' +
    '.y-full-control-time span{text-shadow:none!important;}';

  function calm() {
    if (document.getElementById(CALM_ID)) return;
    var st = document.createElement('style');
    st.id = CALM_ID;
    st.textContent = CALM_CSS;
    (document.head || document.documentElement).appendChild(st);
  }

  function all(sel, root) {
    return Array.prototype.slice.call((root || document).querySelectorAll(sel));
  }

  /*
   * 弹层识别 —— 专治「登录框弹不出来」。
   *
   * 央视频的登录框来自一个独立组件（yspLogin.min.js），它自己声明的层级只有 99999，
   * 而铺满后的画面是 2147483000 —— 弹窗其实弹了，却被画面严严实实盖住，
   * 用户看到的就是「点登录没反应」。所以：
   *   1) 弹层绝不能被当成「播放器链路的多余兄弟」藏掉（display:none）；
   *   2) 命中弹层特征的元素，层级顶到最高兜底。
   * 识别不靠单一类名：既看 class/id 关键字，也看「fixed/absolute + 高层级 / 大面积」
   * 这类浮层特征 —— 站点改命名也不会失效。
   */
  var LAYER_SEL =
    '[class*="login"],[class*="Login"],[class*="signin"],[class*="SignIn"],' +
    '[class*="modal"],[class*="Modal"],[class*="dialog"],[class*="Dialog"],' +
    '[class*="popup"],[class*="Popup"],' +
    /* 验证码弹层（腾讯 tcaptcha / 通用 captcha、verify）：发短信验证码前必过这一关，
       它比登录框更晚出现、也更矮，被画面盖住就表现为「点了获取验证码没反应」 */
    '[class*="captcha"],[class*="Captcha"],[id*="captcha"],[id*="Captcha"],' +
    '[class*="verify"],[class*="Verify"],[class*="tcaptcha"],' +
    'iframe[src*="captcha"]';

  var LAYER_RE =
    /login|signin|sign-in|modal|dialog|popup|pop-up|overlay|lightbox|captcha|verify|vcode/i;

  function isLayer(el) {
    if (!el || el.nodeType !== 1) return false;
    var tag = el.tagName;
    if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'NOSCRIPT') return false;
    var cn = typeof el.className === 'string' ? el.className : '';
    if (LAYER_RE.test(cn + ' ' + (el.id || ''))) return true;
    var cs;
    try {
      cs = getComputedStyle(el);
    } catch (e) {
      return false;
    }
    if (!cs || (cs.position !== 'fixed' && cs.position !== 'absolute')) return false;
    var z = parseInt(cs.zIndex, 10);
    if (!isNaN(z) && z >= 1000) return true;
    var r = el.getBoundingClientRect();
    return r.height >= innerHeight * 0.35;
  }

  /** 自己就是弹层、或后代里藏着弹层 —— 这种容器一个都不能藏 */
  function holdsLayer(el) {
    if (!el || el.nodeType !== 1) return false;
    if (isLayer(el)) return true;
    try {
      return !!el.querySelector(LAYER_SEL);
    } catch (e) {
      return false;
    }
  }

  /** 把已经被误藏的弹层放回来（heal 时可能又中招） */
  function rescueLayers() {
    all('.' + CLS_HIDE).forEach(function (e) {
      if (holdsLayer(e)) e.classList.remove(CLS_HIDE);
    });
    // 已经在页面上的弹层打个标记，走最高层级
    try {
      all(LAYER_SEL).forEach(function (e) {
        if (isLayer(e)) e.classList.add(CLS_KEEP);
      });
    } catch (e) {
    }
  }

  function clear() {
    var st = document.getElementById(STYLE_ID);
    if (st && st.parentNode) st.parentNode.removeChild(st);
    all(
      '.' + CLS_NODE + ',.' + CLS_ROOT + ',.' + CLS_HIDE + ',.' + CLS_TOPBAR +
        ',.' + CLS_VIDEO + ',.' + CLS_LIFT + ',.' + CLS_KEEP
    ).forEach(function (e) {
      // 逐个移除：老的 Android WebView（Chrome 50 以前）不支持多参数 remove
      e.classList.remove(CLS_NODE);
      e.classList.remove(CLS_ROOT);
      e.classList.remove(CLS_HIDE);
      e.classList.remove(CLS_TOPBAR);
      e.classList.remove(CLS_VIDEO);
      e.classList.remove(CLS_LIFT);
      e.classList.remove(CLS_KEEP);
      if (e.__yspLiftPos) {
        // 之前为了让控制条浮上来，临时改成 relative 的，现在还原
        e.style.removeProperty('position');
        e.__yspLiftPos = false;
      }
    });
  }

  /** 页面上可能有多个 video（预览小窗、广告），取画面面积最大的那个 */
  function pickVideo() {
    var vs = all('video');
    var best = null;
    var bestArea = 0;
    for (var i = 0; i < vs.length; i++) {
      var r = vs[i].getBoundingClientRect();
      var a = r.width * r.height;
      if (a > bestArea) {
        bestArea = a;
        best = vs[i];
      }
    }
    return best;
  }

  /*
   * 「自愈」：站点是 SPA，站内跳转/切栏目会把内容区整个重建，我们加在播放器链路外层上的
   * class 就跟着丢了，铺满随之失效。这里用 MutationObserver 盯着 —— DOM 有大改动时检查一次
   * 「还铺着吗」，没铺着就补一次。检查很轻（一次 querySelector），而且带 800ms 节流，
   * 不会因为弹幕、计时这类高频改动而反复重排。
   */
  var stateOn = false;
  var healTimer = null;

  function scheduleHeal() {
    if (healTimer) return;
    healTimer = setTimeout(function () {
      healTimer = null;
      if (!stateOn) return;
      var v = pickVideo();
      if (!v) return; // 播放器还没出来，交给外层的轮询去处理
      // 判断依据是「画面自己还带着硬铺满的标记」，不靠链路 —— 窄屏布局算不出链路是常态，
      // 若按链路判断就会反复重铺，画面一直抖
      if (v.classList.contains(CLS_VIDEO) && document.body.contains(v)) return; // 还铺着
      window.__yspFill(true);
    }, 800);
  }

  function watchHeal() {
    if (!window.MutationObserver || watchHeal.ob) return;
    try {
      watchHeal.ob = new MutationObserver(scheduleHeal);
      watchHeal.ob.observe(document.documentElement, { childList: true, subtree: true });
    } catch (e) {
      watchHeal.ob = null;
    }
  }

  /** 找播放器链路：从 video 往上，直到「父级明显更大」的那一层为止 */
  function findPath() {
    var v = pickVideo();
    if (!v) return null;
    var r = v.getBoundingClientRect();
    if (!r.width || !r.height) return null;

    var el = v, box = null, guard = 0;
    while (el && el.parentElement && el.parentElement !== document.body && guard++ < 20) {
      var self = el.getBoundingClientRect();
      var parent = el.parentElement.getBoundingClientRect();
      if (parent.width > self.width + 30 || parent.height > self.height + 30) {
        box = el;
        break;
      }
      el = el.parentElement;
    }
    if (!box) box = v.parentElement || v;

    var path = [], e = box;
    guard = 0;
    while (e && e !== document.body && e !== document.documentElement && guard++ < 20) {
      path.push(e);
      e = e.parentElement;
    }
    return path.length ? path.reverse() : null; // 外 -> 内
  }

  /** 藏掉「完全位于播放器上方」的同级元素（站点头部），浮层/弹窗一律放过 */
  function hideTopBars(root) {
    var rootTop = root.getBoundingClientRect().top;
    if (rootTop <= 1) return;
    var kids = root.parentElement ? root.parentElement.children : [];
    for (var i = 0; i < kids.length; i++) {
      var k = kids[i];
      if (k === root) continue;
      var tag = k.tagName;
      if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'NOSCRIPT') continue;
      var r = k.getBoundingClientRect();
      if (r.height <= 0 || r.width <= 0) continue;
      if (r.bottom > rootTop + 2) continue;          // 没完全在上面，放过
      if (isLayer(k)) continue;                      // 浮层/弹窗一律放过
      k.classList.add(CLS_HIDE);
    }
  }

  /*
   * 把站点自己的控制条、清晰度菜单提到画面之上 —— 否则画面 fixed 之后会把它们全盖住，
   * 连暂停、换清晰度都点不到。做法：从 video 往上走几层，把「不含 video 的兄弟且个头不大」
   * 的元素提上来（个头大的多半是容器，不是控制条）。
   */
  function liftControls(v) {
    var el = v;
    for (var d = 0; d < 6 && el; d++) {
      var p = el.parentElement;
      if (!p || p === document.body || p === document.documentElement) break;
      var kids = p.children;
      for (var i = 0; i < kids.length; i++) {
        var k = kids[i];
        if (k === el || k.contains(v)) continue;
        var tag = k.tagName;
        if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'NOSCRIPT') continue;
        var r = k.getBoundingClientRect();
        if (!r.width || !r.height) continue;
        if (r.height > innerHeight * 0.5) continue; // 大块容器，不是控制条
        k.classList.add(CLS_LIFT);
        // z-index 只对「有定位」的元素生效；static 的临时改成 relative，位置不变
        if (getComputedStyle(k).position === 'static') {
          k.style.setProperty('position', 'relative', 'important');
          k.__yspLiftPos = true;
        }
      }
      el = p;
    }
  }

  /*
   * 硬铺满（关键）：不管站点是什么布局，直接把 <video> 抢到最上层、铺满整个视口。
   * 之前那套「从 video 往上找父级链路再撑开」完全依赖站点结构 —— PC 端 1400px 宽的布局
   * 没问题，但手机上站点会切成另一套响应式布局，链路探测就落空了，画面仍被挤在一小块里。
   * 这一步不依赖任何结构，只要有 video 就一定铺得开。
   * 注：播放视图本身就是一个独立的视口（Windows 的 WebContentsView / 安卓的 WebView），
   *     所以 fixed + 100% 铺的是播放区，不会盖到侧栏或工具栏。
   */
  function hardFill(v) {
    v.classList.add(CLS_VIDEO);
    return true;
  }

  window.__yspFill = function (on) {
    calm(); // 无论铺满开还是关，都先把「悬停灰层」压掉
    clear();
    stateOn = !!on;
    if (!on) return 'off';

    /*
     * 先判断有没有画面。注意：链路探测（下面）失败不影响铺满 —— 手机上站点换成了
     * 另一套响应式布局，链路算不出来是常态，硬铺满照样生效。
     */
    var v = pickVideo();
    if (!v) return 'no-video';

    var st = document.createElement('style');
    st.id = STYLE_ID;
    st.textContent =
      '.' + CLS_NODE + '{width:100%!important;height:100%!important;' +
        'max-width:none!important;max-height:none!important;min-width:0!important;min-height:0!important;' +
        'padding:0!important;margin:0!important;border:0!important;overflow:hidden!important;' +
        'flex:1 1 auto!important;box-sizing:border-box!important;}' +
      '.' + CLS_ROOT + '{position:fixed!important;left:0!important;top:0!important;' +
        'width:100vw!important;height:100vh!important;z-index:6000!important;background:#000!important;}' +
      '.' + CLS_HIDE + '{display:none!important;}' +
      /* 硬铺满：把画面本身抢到最上层，铺满整个视口。object-fit:contain 保证不裁切画面 */
      '.' + CLS_VIDEO + '{position:fixed!important;left:0!important;top:0!important;' +
        'width:100%!important;height:100%!important;' +
        'max-width:none!important;max-height:none!important;min-width:0!important;min-height:0!important;' +
        'margin:0!important;padding:0!important;border:0!important;' +
        'object-fit:contain!important;background:#000!important;z-index:' + Z_VIDEO + '!important;}' +
      '.' + CLS_LIFT + '{z-index:' + Z_LIFT + '!important;}' +
      /* 弹层（登录框等）永远最上层，绝不能被画面盖住 */
      '[class*="ysplogin"],[class*="yspLogin"],[class*="ysp-login"]' +
        '{z-index:' + Z_LOGIN + '!important;}' +
      /*
       * 验证码弹层同样顶到最高。它和登录框不同：是用户点「获取验证码」之后才创建的，
       * 那一刻 rescueLayers() 早跑完了，所以不能靠打 class，只能在这里留一条常驻规则。
       */
      '[class*="tcaptcha"],[id*="tcaptcha"],[class*="captcha"],[id*="captcha"],' +
        'iframe[src*="captcha"]{z-index:' + Z_LOGIN + '!important;}' +
      '.' + CLS_KEEP + '{z-index:' + Z_LOGIN + '!important;}' +
      'html,body{margin:0!important;padding:0!important;overflow:hidden!important;background:#000!important;}';
    document.documentElement.appendChild(st);

    // 关键一步：不受布局影响的硬铺满 —— 只要有 video，就一定铺得开
    hardFill(v);
    liftControls(v); // 把站点控制条提上来，不然会被画面盖住点不到

    /*
     * 下面是「锦上添花」：把播放器链路上的容器也撑开、顺手藏掉同级栏目。
     * 目的有两个：站点会因为容器大而选更清晰的码流；栏目藏掉后页面不再有多余滚动。
     * 算不出链路（手机窄屏布局常见）也无所谓，画面已经被上面那步铺满了。
     */
    var path = findPath();
    if (path) {
      var root = path[0];
      root.classList.add(CLS_ROOT);
      root.classList.add(CLS_NODE);
      for (var i = 1; i < path.length; i++) {
        var node = path[i];
        node.classList.add(CLS_NODE);
        var sib = node.parentElement ? node.parentElement.children : [];
        for (var j = 0; j < sib.length; j++) {
          // 弹层（登录框等）不能藏 —— 它们常常就挂在播放器链路的兄弟节点里
          if (sib[j] !== node && !holdsLayer(sib[j])) sib[j].classList.add(CLS_HIDE);
        }
      }
      hideTopBars(root);
    }

    watchHeal();      // 站内重渲染把铺满冲掉时，自动补回来
    rescueLayers();   // 兜底：别把登录框之类的弹层一起藏掉了
    return 'on';
  };
})();
