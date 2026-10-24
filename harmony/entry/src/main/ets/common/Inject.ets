/*
 * ============================================================================
 *  注入脚本总集（鸿蒙 / ArkTS 侧）
 * ============================================================================
 *
 *  这些脚本原本写在 Android 版 MainActivity.java 里，逐条搬过来，**逻辑一字未改**。
 *  它们全是纯 JS，只跟「央视频那个页面」打交道，跟宿主是 Android 还是鸿蒙无关 ——
 *  所以这一层的移植成本几乎为零，两个端的行为也能保持一致。
 *
 *  两条通道（与 Android 完全对应）：
 *    ArkTS → 页面   controller.runJavaScript(js)      ＝ Android 的 evaluateJavascript
 *    页面 → ArkTS   window.yspBridge.*                 ＝ Android 的 addJavascriptInterface
 *
 *  注入时机也照搬 Android：
 *    onPageBegin   —— 尽早装 STREAM_HOOK_JS + PLAY_EVENT_JS，抢在播放器发请求/出画之前
 *    onPageEnd     —— 再补一次（document 这时才真的在），并装铺满、静音、协议守卫
 * ============================================================================
 */

/** 应用名。三处必须同步：这里、resources 里的 app_name、桌面图标名 */
export const APP_NAME: string = '直播电视台';

/** 直播页地址。站点是「一页一 pid」，换台 = 换 query */
export const HOME: string = 'https://www.yangshipin.cn/tv/home?pid=';

/**
 * 桌面 UA。
 * 站点对移动端会给一套「竖屏 + 频道下挂」的版式，播放器更小、栏目更多；
 * 用桌面 UA 拿到的 PC 版式更好铺满（fill.js 就是照桌面版式写的）。
 */
export const DESKTOP_UA: string =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';

/** 节目单接口（无需签名，返回节目名 + 起止时间） */
export const EPG_URL: string = 'https://capi.yangshipin.cn/api/yspepg/program/';

/* ---------------------------------------------------------------------------
 * 铺满
 * ------------------------------------------------------------------------- */

/** 调用页面里那份 fill.js 暴露的 __yspFill，并把结果回传出来判断「铺满到位没有」 */
export function fillCallJs(on: boolean): string {
  return ';window.__yspFill?window.__yspFill(' + (on ? 'true' : 'false') + "):'no-fn'";
}

/**
 * 去灰。站点在播放画面上叠了两层黑渐变（顶部 status-tip、底部控制条），
 * 触屏一碰就冒出来，看着像蒙了层灰。只清背景，按钮照旧可用。
 */
export const CALM_JS: string =
  "(function(){if(document.getElementById('ysp-calm'))return;" +
  "var s=document.createElement('style');s.id='ysp-calm';" +
  "s.textContent='.video-status-tip{background:none!important;background-image:none!important;}'" +
  "+'.y-full-control{background:none!important;background-image:none!important;}'" +
  "+'.y-full-control-time span{text-shadow:none!important;}';" +
  '(document.head||document.documentElement).appendChild(s);})()';

/* ---------------------------------------------------------------------------
 * 切台静音
 * ------------------------------------------------------------------------- */

/**
 * 换台那几秒旧页面还在响、新页面又会提前起播，很吵。
 * 在页面里装一个静音开关，从换台开始按住，画面出来再放开。
 * video 元素是站点后创建的，用 MutationObserver 兜住，免得漏掉。
 */
export const MUTE_ON_JS: string =
  '(function(){if(!window.__yspMuteSet){window.__yspMuteOn=false;' +
  'window.__yspMuteSet=function(on){window.__yspMuteOn=!!on;' +
  "var vs=document.querySelectorAll('video');" +
  'for(var i=0;i<vs.length;i++){vs[i].muted=!!on;}};' +
  'try{new MutationObserver(function(){if(!window.__yspMuteOn)return;' +
  "var vs=document.querySelectorAll('video');" +
  'for(var i=0;i<vs.length;i++){if(!vs[i].muted)vs[i].muted=true;}})' +
  '.observe(document.documentElement,{childList:true,subtree:true});}catch(e){}' +
  'window.__yspMuteSet(true);})()';

export const MUTE_OFF_JS: string =
  '(function(){try{if(window.__yspMuteSet)window.__yspMuteSet(false);' +
  "else{var vs=document.querySelectorAll('video');" +
  'for(var i=0;i<vs.length;i++){vs[i].muted=false;}}}catch(e){}})()';

/* ---------------------------------------------------------------------------
 * 登录
 * ------------------------------------------------------------------------- */

/** 有些台要 VIP，必须先登录。站点把登录做成页面内弹窗，直接调它的 SDK */
export const SIGNIN_JS: string =
  '(function(){try{var L=window.yspLogin&&window.yspLogin.default;' +
  "if(L&&typeof L.signin==='function')L.signin();}catch(e){}})()";

export const SIGNOUT_JS: string =
  '(function(){try{var L=window.yspLogin&&window.yspLogin.default;' +
  "if(L&&typeof L.signout==='function')L.signout();}catch(e){}})()";

/**
 * 查登录态。isSigned() 是 Promise，runJavaScript 拿不到异步结果，
 * 所以让它把结果写进 window.__yspLS，隔一会儿再取。
 */
export const LOGIN_PROBE_JS: string =
  '(function(){try{var L=window.yspLogin&&window.yspLogin.default;' +
  "if(!L||typeof L.isSigned!=='function'){window.__yspLS={ready:false};return;}" +
  'Promise.resolve(L.isSigned()).then(function(s){' +
  "if(!s){window.__yspLS={ready:true,signed:false,nick:''};return;}" +
  "var ws=['nickName','nickname','nick','userName','username','mobile','phone','account'];" +
  "function dig(o){for(var k=0;k<ws.length;k++){var v=o[ws[k]];" +
  "if(typeof v==='string'&&v)return v;}return '';}" +
  "Promise.resolve(typeof L.info==='function'?L.info():null).then(function(i){" +
  "var n='';try{if(i&&typeof i==='object'){n=dig(i);" +
  "if(!n&&i.data&&typeof i.data==='object')n=dig(i.data);}}catch(e){}" +
  "if(/^1[0-9]{10}$/.test(n))n=n.slice(0,3)+'****'+n.slice(7);" +
  "window.__yspLS={ready:true,signed:true,nick:n};" +
  "}).catch(function(){window.__yspLS={ready:true,signed:true,nick:''};});" +
  "}).catch(function(){window.__yspLS={ready:true,signed:false,nick:''};});" +
  '}catch(e){}})()';

/**
 * 瞄一眼登录弹层在不在：'no-dom' 节点还没建 / 'hidden' 有节点但看不见 / 'shown' 可见。
 * 央视频登录框由独立组件 yspLogin.min.js 生成，类名统一是 ysplogin-*。
 */
export const LOGIN_VISIBLE_JS: string =
  '(function(){try{' +
  'var els=document.querySelectorAll(\'[class*="ysplogin"],[class*="ysp-login"],[class*="yspLogin"]\');' +
  "if(!els||els.length===0)return 'no-dom';" +
  'for(var i=0;i<els.length;i++){var e=els[i];' +
  'var n=e;while(n&&n!==document.body){' +
  "if(n.classList&&n.classList.contains('ysp-hide-node'))n.classList.remove('ysp-hide-node');" +
  'n=n.parentElement;}' +
  'var cs=getComputedStyle(e);' +
  "if(cs.display==='none'||cs.visibility==='hidden'||parseFloat(cs.opacity)<0.05)continue;" +
  'var r=e.getBoundingClientRect();' +
  'if(r.width<40||r.height<40)continue;' +
  'if(r.bottom<=0||r.top>=innerHeight)continue;' +
  "return 'shown';}" +
  "return 'hidden';}catch(err){return 'no-dom';}})()";

/**
 * 把铺满后的画面压到弹层下面 / 恢复。
 * 登录框层级只有 99999，而铺满后的画面是 2147483000 —— 弹窗确实弹了，
 * 却被画面盖死，用户看到的就是「点登录没反应」。与其猜类名，不如登录期间直接让画面。
 */
export const LOWER_VIDEO_ON_JS: string =
  "(function(){try{var id='ysp-lower-style';" +
  'if(document.getElementById(id))return;' +
  "var s=document.createElement('style');s.id=id;" +
  "s.textContent='.ysp-fill-video{z-index:10!important;}'" +
  "+'.ysp-fill-lift{z-index:11!important;}'" +
  "+'header,nav{z-index:1!important;}';" +
  'document.documentElement.appendChild(s);}catch(e){}})()';

export const LOWER_VIDEO_OFF_JS: string =
  "(function(){try{var e=document.getElementById('ysp-lower-style');" +
  'if(e&&e.parentNode)e.parentNode.removeChild(e);}catch(e){}})()';

/** 关掉站点的登录弹窗（登录模式下用户想反悔时用） */
export const CLOSE_LOGIN_JS: string =
  '(function(){try{' +
  "var c=document.querySelector('.ysplogin-signin-close');" +
  "if(c){c.click();return 'clicked';}return 'no-close';" +
  "}catch(e){return 'err';}})()";

/**
 * 登录弹窗的窄视口适配。
 * 站点这个弹窗按桌面尺寸做，宽度写死 480px；竖屏 CSS 视口只有 384px 时，
 * 它居中摆下来就是 left:-53 —— 「+86」被切、右上角「×」直接落到屏幕外点不到。
 * 这几条让它改成跟着视口走。
 */
export const FIT_LOGIN_CSS: string =
  '.ysplogin-signin,.ysplogin-signin *{box-sizing:border-box!important;}' +
  '.ysplogin-signin{width:auto!important;min-width:0!important;max-width:94vw!important;margin:auto!important;}' +
  '.ysplogin-signin-close{right:8px!important;top:8px!important;}' +
  '.ysplogin-signin-pnroot,.ysplogin-signin-pnmob{width:auto!important;min-width:0!important;max-width:100%!important;}' +
  '.ysplogin-signin-iptmb,.ysplogin-signin-iptvc,.ysplogin-signin-ipt{width:auto!important;min-width:0!important;max-width:100%!important;}' +
  '.ysplogin-signin-ipt input{width:100%!important;max-width:100%!important;}' +
  '.ysplogin-signin-btn{width:auto!important;max-width:100%!important;}' +
  '.ysplogin-signin-box{overflow:auto!important;}';

export const FIT_LOGIN_ON_JS: string =
  "(function(){try{var id='ysp-login-fit';" +
  'if(document.getElementById(id))return;' +
  "var s=document.createElement('style');s.id=id;" +
  "s.textContent='" + FIT_LOGIN_CSS + "';" +
  'document.documentElement.appendChild(s);}catch(e){}})()';

export const FIT_LOGIN_OFF_JS: string =
  "(function(){try{var e=document.getElementById('ysp-login-fit');" +
  'if(e&&e.parentNode)e.parentNode.removeChild(e);}catch(e){}})()';

/**
 * 协议提示样式。第一行顺手把协议勾选框热区做大 —— 站点那个圆点只有十几 px，
 * 手指很难点准，而它就是「获取验证码 / 登录」能不能走下去的前置条件。
 */
export const AGREE_CSS: string =
  '.ysplogin-signin-agree-chickable{padding:9px!important;margin:-9px!important;}' +
  '.ysplogin-signin-agree.ysp-agree-warn .ysplogin-signin-agree-chickable' +
  '{box-shadow:0 0 0 2px #FF4438!important;border-radius:50%!important;}' +
  '.ysplogin-signin-agree.ysp-agree-warn{animation:yspAgreeShake .5s ease-in-out;}' +
  '#ysp-agree-tip{display:none;margin:8px 0 0!important;font-size:12px;' +
  'line-height:1.5;color:#FF4438;}' +
  '#ysp-agree-tip.ysp-show{display:block!important;}' +
  '@keyframes yspAgreeShake{0%,100%{transform:translateX(0)}' +
  '25%{transform:translateX(-4px)}50%{transform:translateX(4px)}' +
  '75%{transform:translateX(-2px)}}';

/**
 * 「勾选协议」守卫 —— 专治「点了获取验证码没反应」。
 * 站点实现是：协议没勾选时 sendCode() 直接静默 return，一句提示都没有，
 * 用户点了按钮界面纹丝不动，看起来就是「坏了」。
 * 这里在点击的捕获阶段补一个有感知的反馈：协议行抖一下、勾选圈标红、浮出一行红字。
 * 只提示，绝不替用户勾选 —— 协议必须由他自己同意。
 */
export const AGREE_GUARD_JS: string =
  '(function(){try{' +
  'if(window.__yspAgreeGuard)return;window.__yspAgreeGuard=1;' +
  "if(!document.getElementById('ysp-agree-style')){" +
  "var s=document.createElement('style');s.id='ysp-agree-style';" +
  "s.textContent='" + AGREE_CSS + "';" +
  'document.documentElement.appendChild(s);}' +
  'function tip(w){' +
  "try{w.classList.remove('ysp-agree-warn');" +
  'void w.offsetWidth;' +
  "w.classList.add('ysp-agree-warn');" +
  "var t=document.getElementById('ysp-agree-tip');" +
  "if(!t){t=document.createElement('div');t.id='ysp-agree-tip';" +
  "t.textContent='请先勾选并同意下方协议，再获取验证码';" +
  'if(w.parentNode)w.parentNode.insertBefore(t,w.nextSibling);}' +
  "t.classList.add('ysp-show');" +
  'clearTimeout(window.__yspAgreeT);' +
  'window.__yspAgreeT=setTimeout(function(){' +
  "t.classList.remove('ysp-show');w.classList.remove('ysp-agree-warn');},3000);" +
  '}catch(e){}}' +
  "document.addEventListener('click',function(e){" +
  'var n=e.target;if(!n||!n.closest)return;' +
  "var b=n.closest('.ysplogin-signin-vcsend')||n.closest('.ysplogin-signin-btnmb');" +
  'if(!b)return;' +
  'var bs=getComputedStyle(b);' +
  "if(bs.display==='none'||bs.visibility==='hidden'||parseFloat(bs.opacity)<0.05)return;" +
  "var w=document.querySelector('.ysplogin-signin-agree');" +
  'if(!w||/ysplogin-signin-checkon/.test(w.className))return;' +
  'tip(w);},true);' +
  '}catch(e){}})()';

/* ---------------------------------------------------------------------------
 * 取流钩子
 * ------------------------------------------------------------------------- */

/**
 * 站点取流是一次 POST player-api.yangshipin.cn/v1/player/get_live_info，
 * 签名由它的 WASM 现算。**我们不复刻任何签名**，只挂一个只读钩子，
 * 等站点自己把响应拿回来，再从里面读出 playurl。
 *
 * 三个细节：
 *   ① 幂等 —— onPageBegin / onPageEnd 都会注入一次，重复装没有副作用；
 *   ② 归属 —— pid 直接从 location 取，不依赖宿主侧「最近导航到哪」这种易错状态；
 *   ③ 回传 —— 走 window.yspBridge.onStream。
 */
export const STREAM_HOOK_JS: string =
  '(function(){try{' +
  "if(window.__yspHook)return 'already';window.__yspHook=1;" +
  "function pidOf(){try{var m=/[?&]pid=(\\d+)/.exec(location.href);" +
  "return m?m[1]:'';}catch(e){return '';}}" +
  'function grab(txt,via){try{' +
  "if(!txt||txt.indexOf('playurl')<0)return;" +
  'var o=JSON.parse(txt),d=o&&o.data?o.data:null;' +
  'if(!d||!d.playurl)return;' +
  'var pid=pidOf();' +
  'if(!pid)return;' +
  'window.__yspGot=1;' +
  'if(window.yspBridge&&yspBridge.onStream){' +
  'yspBridge.onStream(pid,d.playurl,d.defn||"",via);}' +
  '}catch(e){}}' +
  'var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send;' +
  'XMLHttpRequest.prototype.open=function(m,u){this.__u=u;' +
  'return XO.apply(this,arguments);};' +
  'XMLHttpRequest.prototype.send=function(){' +
  'var self=this;' +
  "this.addEventListener('load',function(){try{" +
  "if(String(self.__u||self.responseURL||'').indexOf('get_live_info')>=0)" +
  "grab(self.responseText,'xhr');}catch(e){}});" +
  'return XS.apply(this,arguments);};' +
  'if(window.fetch){var F=window.fetch;window.fetch=function(){' +
  'var p=F.apply(this,arguments);try{p.then(function(r){try{' +
  "if(String(r.url||'').indexOf('get_live_info')>=0)" +
  "r.clone().text().then(function(t){grab(t,'fetch');});" +
  '}catch(e){}});}catch(e){}return p;};}' +
  'function blockedText(){try{' +
  "var t=(document.body&&document.body.innerText||'').replace(/\\s+/g,' ');" +
  "if(t.indexOf('VIP会员专享')>=0||t.indexOf('该内容是央视频VIP')>=0)" +
  "return 'vip';" +
  "if(t.indexOf('暂无直播')>=0||t.indexOf('没有直播信号')>=0" +
  "||t.indexOf('已停播')>=0||t.indexOf('直播已结束')>=0)return 'off';" +
  "return '';}catch(e){return '';}}" +
  'var n=0,tm=setInterval(function(){' +
  'if(++n>28||window.__yspGot){clearInterval(tm);return;}' +
  'var pid=pidOf();if(!pid)return;' +
  'var b=blockedText();if(!b)return;' +
  'clearInterval(tm);' +
  'if(window.yspBridge&&yspBridge.onBlocked)yspBridge.onBlocked(pid,b);' +
  '},600);' +
  "return 'installed';}catch(e){return 'err';}})()";

/** 原生播放接管画面后，把页面里那路 video 停掉（省带宽，且留作兜底） */
export const VIDEO_YIELD_JS: string =
  "(function(){try{var vs=document.querySelectorAll('video');" +
  'for(var i=0;i<vs.length;i++){try{var v=vs[i];' +
  'if(v.__yspYielded)continue;' +
  'v.__yspYielded=1;v.__yspWasMuted=!!v.muted;v.__yspWasPaused=!!v.paused;' +
  'v.muted=true;try{v.pause();}catch(e){}' +
  "}catch(e){}}return 'ok';}catch(e){return 'err';}})()";

export const VIDEO_RECLAIM_JS: string =
  "(function(){try{var vs=document.querySelectorAll('video');" +
  'for(var i=0;i<vs.length;i++){try{var v=vs[i];' +
  'if(!v.__yspYielded)continue;' +
  'v.__yspYielded=0;' +
  'if(!v.__yspWasMuted)v.muted=false;' +
  'if(!v.__yspWasPaused){var p=v.play();if(p&&p.catch)p.catch(function(){});}' +
  "}catch(e){}}return 'ok';}catch(e){return 'err';}})()";

/* ---------------------------------------------------------------------------
 * 起播判定
 * ------------------------------------------------------------------------- */

/**
 * 画面到底开始播了没。
 *
 * 「铺满生效」只说明样式算出来了、video 元素也在，但站点这时往往还在显示它自己的
 * 灰色加载页（一片灰底 + 一个大播放三角）。这时候掀遮罩，用户看到的就是那张原页面。
 *
 * 四个条件缺一不可：
 *   readyState>=3   有下一帧了。只 >=2 代表解出了一帧、下一帧还没到 ——
 *                   直播拉流时这个状态能停好几秒，屏幕上还是海报。
 *   videoWidth>0    尺寸为 0 说明解码器还没吐过真实画面。
 *   currentTime>0   时间轴真的在走。
 *   尺寸够大        页面上可能还挂着别的装饰性小视频，别被它顶替了主画面。
 */
export const PLAY_PROBE_JS: string =
  '(function(){try{' +
  "var vs=document.querySelectorAll('video');" +
  "if(!vs||vs.length===0)return 'waiting';" +
  'for(var i=0;i<vs.length;i++){var v=vs[i];' +
  'if(v.paused||v.ended)continue;' +
  'if(v.readyState<3)continue;' +
  'if(!v.videoWidth||!v.videoHeight)continue;' +
  'if(v.currentTime<=0)continue;' +
  'var r=v.getBoundingClientRect();' +
  'if(r.width<160||r.height<90)continue;' +
  "return 'playing';}" +
  "return 'waiting';}catch(e){return 'waiting';}})()";

/**
 * 事件驱动的「画面真出来了」信号（取代 600ms 轮询）。
 *
 * 轮询那套光固定等待就 ≥1.2s（每 600ms 问一次、还要连中两次）。改成在页面里挂
 * video 事件：播放器一推帧就立刻回调，延迟从 ~1.2s 掉到 ~0.25s。
 *
 * 用捕获阶段监听（第三参 true）：站点以后若在冒泡里 stopPropagation，冒泡会漏。
 * 200ms 的 setInterval 只是兜底，事件正常时第一次命中就自己 clear。
 */
export const PLAY_EVENT_JS: string =
  '(function(){try{' +
  "if(window.__yspPlayHook3)return 'already';" +
  'window.__yspPlayed=0;' +
  "function pidOf(){try{var m=/[?&]pid=(\\d+)/.exec(location.href);" +
  "return m?m[1]:'';}catch(e){return '';}}" +
  'function ok(v){try{' +
  'if(!v||v.__yspStale)return false;' +
  'if(v.paused||v.ended)return false;' +
  'if(v.readyState<3)return false;' +
  'if(!v.videoWidth||!v.videoHeight)return false;' +
  'if(v.currentTime<=0)return false;' +
  'var r=v.getBoundingClientRect();' +
  'if(r.width<160||r.height<90)return false;' +
  'return true;}catch(e){return false;}}' +
  'function fire(){try{' +
  'if(window.__yspPlayed)return;' +
  "var vs=document.querySelectorAll('video');" +
  'for(var i=0;i<vs.length;i++){' +
  'if(!ok(vs[i]))continue;' +
  "var pid=pidOf();if(!pid)return;" +
  'window.__yspPlayed=1;' +
  'if(window.yspBridge&&yspBridge.onPlay)yspBridge.onPlay(pid);' +
  'return;}}catch(e){}}' +
  'function watch(root){try{' +
  'var vs=(root&&root.querySelectorAll)?root.querySelectorAll("video"):[];' +
  "var evs=['playing','canplay','loadeddata','timeupdate'];" +
  'for(var i=0;i<vs.length;i++){var v=vs[i];' +
  'if(v.__yspW)continue;v.__yspW=1;' +
  'for(var k=0;k<evs.length;k++)v.addEventListener(evs[k],fire,true);}' +
  '}catch(e){}}' +
  'watch(document);' +
  'try{new MutationObserver(function(ms){' +
  'for(var i=0;i<ms.length;i++){var n=ms[i].addedNodes||[];' +
  'for(var j=0;j<n.length;j++){var el=n[j];' +
  'if(!el||el.nodeType!==1)continue;' +
  "if(el.tagName==='VIDEO')watch(el.parentNode||document);" +
  'else watch(el);}}}).observe(document.documentElement||document,' +
  '{childList:true,subtree:true});}catch(e){}' +
  'var n2=0;var tm=setInterval(function(){' +
  'if(window.__yspPlayed||++n2>150){clearInterval(tm);return;}fire();},200);' +
  'window.__yspPlayHook3=1;' +
  "return 'installed';}catch(e){return 'err';}})()";

/* ---------------------------------------------------------------------------
 * 软切台（不重载页面，走站点自己的 vue-router）
 * ------------------------------------------------------------------------- */

/** 直播页路由 */
export const SOFT_HOME: string = '/tv/home';
/** 中转路由：只要不是 /tv/home 就行，挑一个轻量的静态页 */
export const SOFT_VIA: string = '/protocol';

/**
 * 软切台脚本。
 *
 * 站点是 Vue SPA，一次重载要下并解析约 3MB 的 JS/CSS —— 而我们只是换个 pid。
 * 试过 pushState、$router.push 换 query 都走不通（组件只在挂载时读 pid）；
 * 走得通的是「先跳到别的路由、再跳回来」：组件被卸载重建，pid 重新读一次，
 * 整条取流链路重跑，但页面本身一次都没重载。
 *
 * 两个必须做的细节：
 *   · 上一台的 video 过渡期可能还活着，而 location.href 已是新 pid ——
 *     会被 PLAY_EVENT_JS 冒名上报。所以录入前把它们打上 __yspStale 并暂停。
 *   · 起播上报是一次性的（window.__yspPlayed），页面不重载就永不归零，
 *     所以每次软切前必须手动清一次。
 *
 * 返回含 'ok' = 已发起；'no-router' / 'err' 由宿主侧回退成 loadUrl。
 */
export function softSwitchJs(pid: string): string {
  return '(function(pid){try{' +
    "var a=document.getElementById('app');" +
    'var vm=a&&a.__vue__;' +
    "if(!vm||!vm.$router)return 'no-router';" +
    'var R=vm.$router;' +
    "var cur=(R.currentRoute&&R.currentRoute.path)||'';" +
    "try{var vs=document.querySelectorAll('video');" +
    'for(var i=0;i<vs.length;i++){vs[i].__yspStale=1;try{vs[i].pause();}catch(e){}}}catch(e){}' +
    'window.__yspPlayed=0;' +
    "if(cur!=='" + SOFT_HOME + "'){" +
    "R.push({path:'" + SOFT_HOME + "',query:{pid:String(pid)}});" +
    "return 'ok-direct';}" +
    "R.push('" + SOFT_VIA + "');" +
    'setTimeout(function(){try{' +
    'window.__yspPlayed=0;' +
    "R.push({path:'" + SOFT_HOME + "',query:{pid:String(pid)}});" +
    "}catch(e){}},120);" +
    "return 'ok';" +
    "}catch(e){return 'err';}})('" + pid + "')";
}

/* ---------------------------------------------------------------------------
 * 资源拦截：把「看直播用不到」的资源换成空壳
 * ------------------------------------------------------------------------- */

/**
 * 返回 null = 放行；返回字符串 = 用这段脚本顶替原资源（空壳，不是掐断，
 * 免得页面代码去找 window.qt / THREE 时抛异常）。
 *
 * 只掐埋点上报、调试台、埋点 SDK、VR 模块。鉴权 / 取流 / 播放器 / HLS 一个都不碰。
 */
export function blockedStub(u: string): string | null {
  if (u.indexOf('/kvcollect') >= 0) return '';
  if (u.indexOf('vconsole.min.js') >= 0) {
    return 'window.VConsole=function(){this.destroy=function(){};};';
  }
  if (u.indexOf('qt_web.umd.js') >= 0) {
    return 'window.QTWeb=function(){return{setConfig:function(){},send:function(){},' +
      'report:function(){},start:function(){},init:function(){}};};' +
      'window.qt=window.qt||{};';
  }
  if (u.indexOf('cctvh5-trace.min.js') >= 0) {
    return 'window.cctvh5Trace=window.cctvh5Trace||{send:function(){},trace:function(){}};';
  }
  if (u.indexOf('three.js') >= 0) {
    return "window.THREE=window.THREE||{REVISION:'0'};";
  }
  return null;
}
