package com.ysptv.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 直播电视台 · 安卓客户端（手机 / 平板 / 安卓电视同一个包）
 *
 * 内容源是央视频官方 PC 直播页：整个界面就是一块系统 WebView，
 * 直接加载 yangshipin.cn —— 不用 iframe，因为它返回
 * `Content-Security-Policy: frame-ancestors 'self'`，iframe 会被浏览器拒绝渲染。
 *
 * 只使用 Android 框架自带 API（不依赖 AndroidX / 第三方库），
 * 这样可以用 aapt2 + javac + d8 直接构建 APK，无需 Gradle。
 *
 * 换台时盖一层过渡遮罩（字标 + 转圈 + 电台名），并且全程静音，
 * 等画面真出来再淡出、放开声音，衔接自然、不吵。
 *
 * 电视端的差别全部由 tv 开关控制（见 detectTv）：锁横屏、字号放大、
 * 遥控器键位、焦点圈、电视台浮层 —— 关掉它，行为与手机端完全一致。
 */
public class MainActivity extends Activity {

    /**
     * 应用名，也是界面里「还没选出电台」时的兜底文案（顶栏台名、全屏提示牌上会显示）。
     *
     * ⚠️ 三处必须同步，改一处漏两处就会出现「桌面叫 A、界面里叫 B」：
     *    ① 这里；② res/values/strings.xml 的 app_name（清单 android:label 用）；
     *    ③ res/drawable-xhdpi/tv_banner.png（电视启动器横幅上印的字）。
     */
    private static final String APP_NAME = "直播电视台";

    private static final String HOME = "https://www.yangshipin.cn/tv/home?pid=";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36";

    /*
     * ---------------------------- 设计 token ----------------------------
     * 与 Windows 端、设计稿共用同一套值 —— 两端才是同一个产品。
     * 铁律：红色只属于「正在播放」这一件事，其余一律走中性灰阶。
     * 分类过滤条的选中指示条也用这条红：它标的是「当前正在用的分类」，与「正在播放」同源。
     */
    private static final int C_BG = 0xFF0B0E13;       // bg_root    应用底色（暖中性炭灰，刻意不用纯黑）
    private static final int C_PANEL = 0xFF12161E;    // surface_1  顶栏 / 底栏
    private static final int C_CHIP = 0x0FFFFFFF;     // 未选电台的底色（白 6%，叠在任何底色上都对）
    private static final int C_CHIP_HI = 0x1FFFFFFF;  // 按下 / 高亮（白 12%）
    private static final int C_LINE = 0x14FFFFFF;     // 描边（白 8%，不用固定灰，避免换底色就发脏）
    private static final int C_TEXT = 0xFFEDF1F7;     // text_1
    private static final int C_DIM = 0xFF9FA9BA;      // text_2
    private static final int C_TEXT3 = 0xFF667187;    // text_3
    private static final int C_ACCENT = 0xFFFF4438;   // signal     品牌信号红
    private static final int C_ACC_HI = 0xFFFF6A5F;   // signal_hi  渐变亮端
    private static final int C_ACC_LO = 0xFFD0352B;   // signal_lo  渐变暗端
    private static final int C_AMBER = 0xFFFFB01F;    // VIP 权益标识
    private static final int C_GREEN = 0xFF2FD08A;
    private static final int C_LIVE = 0xFFFF4438;

    private static final int R_BTN = 10;   // 按钮圆角 dp
    private static final int R_CHIP = 10;  // 电台 chip 圆角 dp

    private static final int ID_STRIP = 0x7f010001;

    /**
     * 铺满脚本本体。站点 PC 页把播放器夹在「顶部导航 + 右侧栏 + 下方节目单/日期条」里，
     * 窄屏上画面只占中间一小块，上下全是黑边。这段脚本只用 CSS 把播放器整条链路撑满视口、
     * 把同级和上方那些站点自带的栏目藏掉 —— 不动 DOM 结构、不动播放器 JS，随时可一键还原。
     *
     * 源码与 Windows 端**共用同一份**（windows/ui/fill.js，构建时复制进 assets），
     * 以后改一处两端都生效。这里在运行时从 assets 读出来再注入。
     */
    private String fillJs = "";

    /** 把 __yspFill 的返回值回传给 Java，用来判断"铺满到位没有" */
    private static final String FILL_CALL_JS =
            ";window.__yspFill?window.__yspFill(%s):'no-fn'";

    /**
     * 站点在播放画面上叠的黑渐变（顶部 20% 的 status-tip、底部控制条），
     * 触屏一碰就冒出来，看着像蒙了一层灰。只清背景，按钮照旧可用。
     */
    private static final String CALM_JS =
            "(function(){if(document.getElementById('ysp-calm'))return;"
                    + "var s=document.createElement('style');s.id='ysp-calm';"
                    + "s.textContent='.video-status-tip{background:none!important;background-image:none!important;}'"
                    + "+'.y-full-control{background:none!important;background-image:none!important;}'"
                    + "+'.y-full-control-time span{text-shadow:none!important;}';"
                    + "(document.head||document.documentElement).appendChild(s);})()";

    /**
     * 切台静音：换台那几秒旧页面还在响、新页面又会提前起播，很吵。
     * 这里在页面里装一个"静音开关"，从换台开始一直按住，画面出来再放开；
     * 视频元素是站点后创建的，所以用 MutationObserver 兜住，免得漏掉。
     */
    private static final String MUTE_ON_JS =
            "(function(){if(!window.__yspMuteSet){window.__yspMuteOn=false;"
                    + "window.__yspMuteSet=function(on){window.__yspMuteOn=!!on;"
                    + "var vs=document.querySelectorAll('video');"
                    + "for(var i=0;i<vs.length;i++){vs[i].muted=!!on;}};"
                    + "try{new MutationObserver(function(){if(!window.__yspMuteOn)return;"
                    + "var vs=document.querySelectorAll('video');"
                    + "for(var i=0;i<vs.length;i++){if(!vs[i].muted)vs[i].muted=true;}})"
                    + ".observe(document.documentElement,{childList:true,subtree:true});}catch(e){}"
                    + "window.__yspMuteSet(true);})()";

    private static final String MUTE_OFF_JS =
            "(function(){try{if(window.__yspMuteSet)window.__yspMuteSet(false);"
                    + "else{var vs=document.querySelectorAll('video');"
                    + "for(var i=0;i<vs.length;i++){vs[i].muted=false;}}}catch(e){}})()";

    /**
     * 登录：有些电台要 VIP，必须先登录。站点把登录做成页面内弹窗（短信 / 微信扫码），
     * 所以直接调它自己的 SDK：window.yspLogin.default.signin()。
     */
    private static final String SIGNIN_JS =
            "(function(){try{var L=window.yspLogin&&window.yspLogin.default;"
                    + "if(L&&typeof L.signin==='function')L.signin();}catch(e){}})()";

    private static final String SIGNOUT_JS =
            "(function(){try{var L=window.yspLogin&&window.yspLogin.default;"
                    + "if(L&&typeof L.signout==='function')L.signout();}catch(e){}})()";

    /**
     * 查询登录态。isSigned() 是 Promise，evaluateJavascript 拿不到异步结果，
     * 所以先让它把结果写进 window.__yspLS，隔一小会儿再取。
     */
    private static final String LOGIN_PROBE_JS =
            "(function(){try{var L=window.yspLogin&&window.yspLogin.default;"
                    + "if(!L||typeof L.isSigned!=='function'){window.__yspLS={ready:false};return;}"
                    + "Promise.resolve(L.isSigned()).then(function(s){"
                    + "if(!s){window.__yspLS={ready:true,signed:false,nick:''};return;}"
                    + "var ws=['nickName','nickname','nick','userName','username','mobile','phone','account'];"
                    + "function dig(o){for(var k=0;k<ws.length;k++){var v=o[ws[k]];"
                    + "if(typeof v==='string'&&v)return v;}return '';}"
                    + "Promise.resolve(typeof L.info==='function'?L.info():null).then(function(i){"
                    + "var n='';try{if(i&&typeof i==='object'){n=dig(i);"
                    + "if(!n&&i.data&&typeof i.data==='object')n=dig(i.data);}}catch(e){}"
                    + "if(/^1[0-9]{10}$/.test(n))n=n.slice(0,3)+'****'+n.slice(7);"
                    + "window.__yspLS={ready:true,signed:true,nick:n};"
                    + "}).catch(function(){window.__yspLS={ready:true,signed:true,nick:''};});"
                    + "}).catch(function(){window.__yspLS={ready:true,signed:false,nick:''};});"
                    + "}catch(e){}})()";

    /**
     * 瞄一眼登录弹层在不在：'no-dom' 节点还没建 / 'hidden' 有节点但看不见 / 'shown' 可见。
     * 央视频的登录框由独立组件 yspLogin.min.js 生成，类名统一是 ysplogin-*。
     */
    private static final String LOGIN_VISIBLE_JS =
            "(function(){try{"
                    + "var els=document.querySelectorAll('[class*=\"ysplogin\"],[class*=\"ysp-login\"],[class*=\"yspLogin\"]');"
                    + "if(!els||els.length===0)return 'no-dom';"
                    + "for(var i=0;i<els.length;i++){var e=els[i];"
                    // 兜底：弹窗若被铺满规则当成「多余兄弟」藏过，先把标记摘掉
                    // （只动我们自己加的类，不碰站点样式，摘掉即恢复显示）
                    + "var n=e;while(n&&n!==document.body){"
                    + "if(n.classList&&n.classList.contains('ysp-hide-node'))n.classList.remove('ysp-hide-node');"
                    + "n=n.parentElement;}"
                    + "var cs=getComputedStyle(e);"
                    + "if(cs.display==='none'||cs.visibility==='hidden'||parseFloat(cs.opacity)<0.05)continue;"
                    + "var r=e.getBoundingClientRect();"
                    + "if(r.width<40||r.height<40)continue;"
                    + "if(r.bottom<=0||r.top>=innerHeight)continue;"
                    + "return 'shown';}"
                    + "return 'hidden';}catch(err){return 'no-dom';}})()";

    /**
     * 把铺满后的画面压到弹层下面 / 恢复。
     *
     * 这是「登录框弹不出来」的正面解法：登录框是站点自己的浮层，层级只有 99999，
     * 而铺满后的画面是 2147483000 —— 弹窗确实弹了，却被画面盖得严严实实，
     * 用户看到的就是「点登录没反应」。与其去猜它的类名，不如登录期间直接把画面让下去。
     * 只改 z-index，不动别的，随时可撤；页面一刷新（登录成功会整页重载）自然重置。
     */
    private static final String LOWER_VIDEO_ON_JS =
            "(function(){try{var id='ysp-lower-style';"
                    + "if(document.getElementById(id))return;"
                    + "var s=document.createElement('style');s.id=id;"
                    + "s.textContent='.ysp-fill-video{z-index:10!important;}"
                    + ".ysp-fill-lift{z-index:11!important;}"
                    // 画面让下去之后，站点自己的顶部导航（央视频 / 推荐 / 电视 …）就露出来了。
                    // 登录弹窗是 div 拼的，不会用到 <header>/<nav>，所以把这两个语义标签一并压下去，
                    // 画面之上只留弹窗，背景干净。
                    + "header,nav{z-index:1!important;}';"
                    + "document.documentElement.appendChild(s);}catch(e){}})()";

    private static final String LOWER_VIDEO_OFF_JS =
            "(function(){try{var e=document.getElementById('ysp-lower-style');"
                    + "if(e&&e.parentNode)e.parentNode.removeChild(e);}catch(e){}})()";

    /**
     * 画面到底开始播了没。
     *
     * 「铺满生效」只说明样式算出来了、video 元素也在，但站点这时往往还在显示它自己的
     * 灰色加载页（一片灰底 + 一个大播放三角）。这时候掀遮罩，用户看到的正是那张原页面 ——
     * 也就是「加载之前会显示原来的网页」。所以要等视频真在播、真解出了画面。
     *
     * 四个条件缺一不可，每一个都对应一种「看着像在播、其实还没出画面」的假象：
     *   readyState>=3     HAVE_FUTURE_DATA。之前写 >=2（HAVE_CURRENT_DATA）只代表解出了
     *                     一帧，下一帧还没到 —— 直播拉流时这个状态能停好几秒，屏幕上还是海报。
     *   videoWidth>0      尺寸为 0 说明解码器还没吐过真实画面，此时永远只有黑底或海报。
     *   currentTime>0     时间轴真的在走。
     *   尺寸够大          页面上还可能挂着别的装饰性小视频，别被它顶替了主画面。
     */
    private static final String PLAY_PROBE_JS =
            "(function(){try{"
                    + "var vs=document.querySelectorAll('video');"
                    + "if(!vs||vs.length===0)return 'waiting';"
                    + "for(var i=0;i<vs.length;i++){var v=vs[i];"
                    + "if(v.paused||v.ended)continue;"
                    + "if(v.readyState<3)continue;"
                    + "if(!v.videoWidth||!v.videoHeight)continue;"
                    + "if(v.currentTime<=0)continue;"
                    + "var r=v.getBoundingClientRect();"
                    + "if(r.width<160||r.height<90)continue;"
                    + "return 'playing';}"
                    + "return 'waiting';}catch(e){return 'waiting';}})()";

    /**
     * 事件驱动的「画面真出来了」信号（取代 600ms 轮询）。
     *
     * 原来靠 playWatchTask 每 600ms 问一次、还要连中两次才认 —— 光这一个就固定
     * 多等 ≥1.2 s（真机剖析：首帧 3.85 s，遮罩 5.22 s 才撤，那 1.37 s 全是白等）。
     * 现在改成在页面里挂 video 事件：站点播放器一开始推帧就立刻回调，
     * Java 侧收到就掀遮罩 —— 延迟从 ~1.2 s 掉到 ~0.25 s。
     *
     * 判据和 PLAY_PROBE_JS 完全一致（readyState>=3 才代表「有下一帧」，
     * 光 >=2 只是解出一帧、屏幕上还是海报），所以早撤不会露出站点的「▶」。
     * 用捕获阶段监听（第三参 true）：站点以后若在冒泡里 stopPropagation，冒泡会漏。
     * 200ms 的 setInterval 只是兜底（防某版站点把 video 事件全拦），
     * 事件正常时第一次命中就自己 clear。
     */
    private static final String PLAY_EVENT_JS =
            "(function(){try{"
                    + "if(window.__yspPlayHook3)return 'already';"
                    + "window.__yspPlayed=0;"
                    + "function pidOf(){try{var m=/[?&]pid=(\\d+)/.exec(location.href);"
                    + "return m?m[1]:'';}catch(e){return '';}}"
                    + "function ok(v){try{"
                    // 软切台（不重载页面）时，上一台的 video 元素可能还活着 ——
                    // 那时 location.href 已经是新 pid 了，它一「在播」就会冒名上报。
                    // 软切脚本会给旧元素打 __yspStale，这里直接拒收。
                    + "if(!v||v.__yspStale)return false;"
                    + "if(v.paused||v.ended)return false;"
                    + "if(v.readyState<3)return false;"
                    + "if(!v.videoWidth||!v.videoHeight)return false;"
                    + "if(v.currentTime<=0)return false;"
                    + "var r=v.getBoundingClientRect();"
                    + "if(r.width<160||r.height<90)return false;"
                    + "return true;}catch(e){return false;}}"
                    + "function fire(){try{"
                    + "if(window.__yspPlayed)return;"
                    + "var vs=document.querySelectorAll('video');"
                    + "for(var i=0;i<vs.length;i++){"
                    + "if(!ok(vs[i]))continue;"
                    + "var pid=pidOf();if(!pid)return;"
                    + "window.__yspPlayed=1;"
                    + "if(window.yspBridge&&yspBridge.onPlay)yspBridge.onPlay(pid);"
                    + "return;}}catch(e){}}"
                    + "function watch(root){try{"
                    + "var vs=(root&&root.querySelectorAll)?root.querySelectorAll('video'):[];"
                    + "var evs=['playing','canplay','loadeddata','timeupdate'];"
                    + "for(var i=0;i<vs.length;i++){var v=vs[i];"
                    + "if(v.__yspW)continue;v.__yspW=1;"
                    + "for(var k=0;k<evs.length;k++)v.addEventListener(evs[k],fire,true);}"
                    + "}catch(e){}}"
                    + "watch(document);"
                    // SPA：播放器是后面才插进 DOM 的，得盯着新节点
                    + "try{new MutationObserver(function(ms){"
                    + "for(var i=0;i<ms.length;i++){var n=ms[i].addedNodes||[];"
                    + "for(var j=0;j<n.length;j++){var el=n[j];"
                    + "if(!el||el.nodeType!==1)continue;"
                    + "if(el.tagName==='VIDEO')watch(el.parentNode||document);"
                    + "else watch(el);}}}).observe(document.documentElement||document,"
                    + "{childList:true,subtree:true});}catch(e){}"
                    + "var n2=0;var tm=setInterval(function(){"
                    + "if(window.__yspPlayed||++n2>150){clearInterval(tm);return;}fire();},200);"
                    + "window.__yspPlayHook3=1;"
                    + "return 'installed';}catch(e){return 'err';}})()";

    /**
     * 电视端「软切台」：**不重载页面**，改走站点自己的 vue-router。
     *
     * 为什么要这么绕：
     *
     *   电视端每次切台要 9~14 秒，实测拆出来是「页面加载 4.5 s + 站点初始化 1.2 s +
     *   拉流解码 3~5 s」。其中那 4.5 s 全是**页面重载**的代价 —— 站点是 Vue SPA，
     *   一次重载要下并解析约 3 MB 的 JS/CSS（chunk-vendors.js 一个就 1.4 MB），
     *   电视那颗 SoC 光解析执行就要 4 秒多。而我们只是换个 pid，本不该付这份钱。
     *
     *   试过两条路都走不通：
     *     ① history.pushState + popstate —— URL 变了，但站点没监听，画面纹丝不动；
     *     ② $router.push 换 query —— 同理，/tv/home 组件只在挂载时读 pid。
     *   走得通的是：**先跳到别的路由、再跳回来** —— 组件被卸载重建，pid 重新读一次，
     *   整条取流链路重跑，但页面本身一次都没重载（navigation count 恒为 1）。
     *   实测软切约 6~7 s 换完，比硬重载省 3~6 s。
     *
     * 两个必须做的细节：
     *   · 上一台的 video 元素在过渡期可能还活着，而 location.href 已经变成新 pid ——
     *     会被 PLAY_EVENT_JS 冒名上报（遮罩提前掀开、露出旧台）。所以这里把所有现存
     *     video 打上 __yspStale 并暂停，PLAY_EVENT_JS 的 ok() 会拒收它们。
     *   · 起播上报是一次性的（window.__yspPlayed），页面不重载就永远不会归零，
     *     所以每次软切前必须手动清一次。
     *
     * 返回 'ok' / 'ok-direct' 表示已发起软切；'no-router' / 'err' 由 Java 侧回退成 loadUrl。
     */
    private static final String SOFT_HOME = "/tv/home";

    /** 中转路由：只要不是 /tv/home 就行，挑一个轻量的静态页 */
    private static final String SOFT_VIA = "/protocol";

    private static String softSwitchJs(String pid) {
        String q = "'" + pid + "'";
        return "(function(pid){try{"
                + "var a=document.getElementById('app');"
                + "var vm=a&&a.__vue__;"
                + "if(!vm||!vm.$router)return 'no-router';"
                + "var R=vm.$router;"
                + "var cur=(R.currentRoute&&R.currentRoute.path)||'';"
                // 旧 video 一律作废：暂停 + 打标记，防它替新台上报起播
                + "try{var vs=document.querySelectorAll('video');"
                + "for(var i=0;i<vs.length;i++){vs[i].__yspStale=1;try{vs[i].pause();}catch(e){}}}catch(e){}"
                + "window.__yspPlayed=0;"     // 起播上报只有一次，软切后要能再来一次
                + "if(cur!=='" + SOFT_HOME + "'){"
                + "R.push({path:'" + SOFT_HOME + "',query:{pid:String(pid)}});"
                + "return 'ok-direct';}"
                + "R.push('" + SOFT_VIA + "');"   // 先离开，逼 /tv/home 组件卸载
                + "setTimeout(function(){try{"
                + "window.__yspPlayed=0;"          // 跳回来之前再清一次，确保新视频能上报
                + "R.push({path:'" + SOFT_HOME + "',query:{pid:String(pid)}});"
                + "}catch(e){}},120);"
                + "return 'ok';"
                + "}catch(e){return 'err';}})(" + q + ")";
    }

    /** 关掉站点的登录弹窗（登录模式下用户想反悔时用） */
    private static final String CLOSE_LOGIN_JS =
            "(function(){try{"
                    + "var c=document.querySelector('.ysplogin-signin-close');"
                    + "if(c){c.click();return 'clicked';}return 'no-close';"
                    + "}catch(e){return 'err';}})()";

    /**
     * 登录弹窗的窄视口适配。
     *
     * 站点这个弹窗是按桌面尺寸做的：宽度写死 480px。竖屏时 WebView 的 CSS 视口只有 384px，
     * 它居中摆下来就是 left:-53 —— 左右各切掉一大块：「+86」只剩个「86」，
     * 协议文字尾巴没了，右上角的「×」更是直接落到屏幕外，想关都点不到。
     *
     * 这几条规则让它改成跟着视口走：宽度自适应、内部输入框跟着缩、关闭按钮收回内侧。
     * 实测（模拟 384x823 视口）弹窗从 [left:-53, w:480] 变成 [left:7, w:361]，完整落进屏幕。
     */
    private static final String FIT_LOGIN_CSS =
            ".ysplogin-signin,.ysplogin-signin *{box-sizing:border-box!important;}"
                    + ".ysplogin-signin{width:auto!important;min-width:0!important;max-width:94vw!important;margin:auto!important;}"
                    + ".ysplogin-signin-close{right:8px!important;top:8px!important;}"
                    + ".ysplogin-signin-pnroot,.ysplogin-signin-pnmob{width:auto!important;min-width:0!important;max-width:100%!important;}"
                    + ".ysplogin-signin-iptmb,.ysplogin-signin-iptvc,.ysplogin-signin-ipt{width:auto!important;min-width:0!important;max-width:100%!important;}"
                    + ".ysplogin-signin-ipt input{width:100%!important;max-width:100%!important;}"
                    + ".ysplogin-signin-btn{width:auto!important;max-width:100%!important;}"
                    // 兜底：万一视口还是不够高（小屏 + 大键盘），让弹窗能滚，别把顶部裁掉。
                    // margin:auto 是 flex 居中的等价写法 —— 装得下就居中，装不下就从顶部开始并滚动。
                    + ".ysplogin-signin-box{overflow:auto!important;}";

    private static final String FIT_LOGIN_ON_JS =
            "(function(){try{var id='ysp-login-fit';"
                    + "if(document.getElementById(id))return;"
                    + "var s=document.createElement('style');s.id=id;"
                    + "s.textContent='" + FIT_LOGIN_CSS + "';"
                    + "document.documentElement.appendChild(s);}catch(e){}})()";

    private static final String FIT_LOGIN_OFF_JS =
            "(function(){try{var e=document.getElementById('ysp-login-fit');"
                    + "if(e&&e.parentNode)e.parentNode.removeChild(e);}catch(e){}})()";

    /**
     * 协议提示的样式。
     * 第一行顺手把协议勾选框的热区做大 —— 站点那个圆点只有十几 px，手指很难点准，
     * 而它就是「获取验证码 / 登录」能不能走下去的前置条件。
     * 用 padding 扩热区、再用等量负 margin 抵消，不改变原有排版。
     */
    private static final String AGREE_CSS =
            ".ysplogin-signin-agree-chickable{padding:9px!important;margin:-9px!important;}"
                    + ".ysplogin-signin-agree.ysp-agree-warn .ysplogin-signin-agree-chickable"
                    + "{box-shadow:0 0 0 2px #FF4438!important;border-radius:50%!important;}"
                    + ".ysplogin-signin-agree.ysp-agree-warn{animation:yspAgreeShake .5s ease-in-out;}"
                    + "#ysp-agree-tip{display:none;margin:8px 0 0!important;font-size:12px;"
                    + "line-height:1.5;color:#FF4438;}"
                    + "#ysp-agree-tip.ysp-show{display:block!important;}"
                    + "@keyframes yspAgreeShake{0%,100%{transform:translateX(0)}"
                    + "25%{transform:translateX(-4px)}50%{transform:translateX(4px)}"
                    + "75%{transform:translateX(-2px)}}";

    /**
     * 「勾选协议」守卫 —— 专治「点了获取验证码没反应」。
     *
     * 站点的实现是：
     * <pre>
     *   sendCode(){ if(!this.verificationAgreement()) return; ... }
     *   mobileSignin(){ this.verificationAgreement() &amp;&amp; fn.mobileSignin() }
     * </pre>
     * 也就是说：**协议没勾选时它直接静默返回，一句提示都没有**。用户点了按钮，
     * 界面纹丝不动，看起来就是"坏了"；而真正的拼图验证（腾讯 tcaptcha）根本轮不到出现。
     *
     * 这里在点击的捕获阶段补一个有感知的反馈：协议行抖一下、勾选圈标红、
     * 下方浮出一行红字说明。只提示，绝不替用户勾选 —— 协议必须由他自己同意。
     */
    private static final String AGREE_GUARD_JS =
            "(function(){try{"
                    + "if(window.__yspAgreeGuard)return;window.__yspAgreeGuard=1;"
                    + "if(!document.getElementById('ysp-agree-style')){"
                    + "var s=document.createElement('style');s.id='ysp-agree-style';"
                    + "s.textContent='" + AGREE_CSS + "';"
                    + "document.documentElement.appendChild(s);}"
                    + "function tip(w){"
                    + "try{w.classList.remove('ysp-agree-warn');"
                    + "void w.offsetWidth;"                       // 强制重排，抖动动画才能重放
                    + "w.classList.add('ysp-agree-warn');"
                    + "var t=document.getElementById('ysp-agree-tip');"
                    + "if(!t){t=document.createElement('div');t.id='ysp-agree-tip';"
                    + "t.textContent='请先勾选并同意下方协议，再获取验证码';"
                    + "if(w.parentNode)w.parentNode.insertBefore(t,w.nextSibling);}"
                    + "t.classList.add('ysp-show');"
                    + "clearTimeout(window.__yspAgreeT);"
                    + "window.__yspAgreeT=setTimeout(function(){"
                    + "t.classList.remove('ysp-show');w.classList.remove('ysp-agree-warn');},3000);"
                    + "}catch(e){}}"
                    + "document.addEventListener('click',function(e){"
                    + "var n=e.target;if(!n||!n.closest)return;"
                    + "var b=n.closest('.ysplogin-signin-vcsend')||n.closest('.ysplogin-signin-btnmb');"
                    + "if(!b)return;"
                    // 倒计时期间按钮是隐藏的（站点换成 .vctip 显示秒数），隐藏态不提示
                    + "var bs=getComputedStyle(b);"
                    + "if(bs.display==='none'||bs.visibility==='hidden'||parseFloat(bs.opacity)<0.05)return;"
                    + "var w=document.querySelector('.ysplogin-signin-agree');"
                    + "if(!w||/ysplogin-signin-checkon/.test(w.className))return;"
                    + "tip(w);},true);"
                    + "}catch(e){}})()";

    /* ------------------------------------------------------------------
     * 取流钩子（「取流代理」的采数端）
     *
     * 站点取流是一次 POST player-api.yangshipin.cn/v1/player/get_live_info，
     * 签名由它的 WASM 现算（cKey/yspticket/yspsdkinput）。**我们不复刻任何签名**，
     * 只挂一个只读钩子，等站点自己把那次响应拿回来，再从里面读出 playurl。
     *
     * 这套写法先在 PC 版页面上用无头 Chrome 实测通过（tools/probe_hook.py）：
     * 能截到 224 位 vkey 的 m3u8 地址，因此这里只是把同一段逻辑搬进 Android。
     *
     * 三个细节：
     *   ① 幂等 —— onPageStarted 和 onPageFinished 都会注入一次，重复装没有副作用；
     *   ② 归属 —— pid 直接从 location 里取，不依赖 Java 侧「最近导航到哪」这种易错状态。
     *      旧的播放器 iframe 也会命中这个钩子，若不带 pid 就会污染缓存；
     *   ③ 回传 —— 走 addJavascriptInterface 的桥（window.yspBridge），
     *      Android 4.2+ 需要 @JavascriptInterface 注解才可见。
     * ------------------------------------------------------------------ */
    private static final String STREAM_HOOK_JS =
            "(function(){try{"
                    + "if(window.__yspHook)return 'already';window.__yspHook=1;"
                    + "function pidOf(){try{var m=/[?&]pid=(\\d+)/.exec(location.href);"
                    + "return m?m[1]:'';}catch(e){return '';}}"
                    + "function grab(txt,via){try{"
                    + "if(!txt||txt.indexOf('playurl')<0)return;"
                    + "var o=JSON.parse(txt),d=o&&o.data?o.data:null;"
                    + "if(!d||!d.playurl)return;"
                    + "var pid=pidOf();"
                    // pid 认不出来就别回传，否则会拿 A 台的地址去播 B 台
                    + "if(!pid)return;"
                    + "window.__yspGot=1;"
                    + "if(window.yspBridge&&yspBridge.onStream){"
                    + "yspBridge.onStream(pid,d.playurl,d.defn||'',via);}"
                    + "}catch(e){}}"
                    + "var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send;"
                    + "XMLHttpRequest.prototype.open=function(m,u){this.__u=u;"
                    + "return XO.apply(this,arguments);};"
                    + "XMLHttpRequest.prototype.send=function(){"
                    + "var self=this;"
                    + "this.addEventListener('load',function(){try{"
                    + "if(String(self.__u||self.responseURL||'').indexOf('get_live_info')>=0)"
                    + "grab(self.responseText,'xhr');}catch(e){}});"
                    + "return XS.apply(this,arguments);};"
                    + "if(window.fetch){var F=window.fetch;window.fetch=function(){"
                    + "var p=F.apply(this,arguments);try{p.then(function(r){try{"
                    + "if(String(r.url||'').indexOf('get_live_info')>=0)"
                    + "r.clone().text().then(function(t){grab(t,'fetch');});"
                    + "}catch(e){}});}catch(e){}return p;};}"
                    /*
                     * 站点「明确不给流」时主动报信。
                     *
                     * 央视频有一批频道是 VIP 专享：页面加载完根本不发 get_live_info，
                     * 只在播放区留一个巨大的「▶」。
                     * 不告诉上层的话，用户看到的就是「切台没成功」—— 遮罩等满超时，
                     * 然后露出那个 ▶，一直挂着。所以这里盯住页面文案，一出现就回传，
                     * 上层把遮罩换成一句人话（见 onStreamBlocked）。
                     *
                     * 判据必须是「播放器那一句完整的话」而不是「(VIP)」：
                     * 侧边频道列表里本来就写着「CCTV世界地理频道 (VIP)」，
                     * 拿 '(VIP)' 去匹配的话，任何一个含 VIP 台的页面都会误判。
                     */
                    + "function blockedText(){try{"
                    + "var t=(document.body&&document.body.innerText||'').replace(/\\s+/g,' ');"
                    + "if(t.indexOf('VIP会员专享')>=0||t.indexOf('该内容是央视频VIP')>=0)"
                    + "return 'vip';"
                    + "if(t.indexOf('暂无直播')>=0||t.indexOf('没有直播信号')>=0"
                    + "||t.indexOf('已停播')>=0||t.indexOf('直播已结束')>=0)return 'off';"
                    + "return '';}catch(e){return '';}}"
                    + "var n=0,tm=setInterval(function(){"
                    + "if(++n>28||window.__yspGot){clearInterval(tm);return;}"
                    + "var pid=pidOf();if(!pid)return;"
                    + "var b=blockedText();if(!b)return;"
                    + "clearInterval(tm);"
                    + "if(window.yspBridge&&yspBridge.onBlocked)yspBridge.onBlocked(pid,b);"
                    + "},600);"
                    + "return 'installed';}catch(e){return 'err';}})()";

    /**
     * 原生播放接管画面后，把页面里那路 video 停掉。
     *
     * 不只是「省点 CPU」：WebView 里的播放器走的正是同一路 HLS，不停它就会
     * 和原生播放器**同时**拉同一个 1080P 流 —— 带宽直接对半砍，原生反而不快。
     * 停它不是销毁：只 pause + 静音，还要留着它当兜底 —— 原生一旦失败，
     * 取消暂停，画面立刻就能自己接上，不用重新加载页面。
     * 停之前把每个 video 的原始 muted / paused 记在元素自身上（`__yspWas*`），
     * 恢复时按原样还原；`__yspYielded` 保证同一路 video 只礼让一次（可以反复调用，
     * 后出现的 video 也会被这次调用收进去 —— 起播看护期间会多叫几次）。
     */
    private static final String VIDEO_YIELD_JS =
            "(function(){try{var vs=document.querySelectorAll('video');"
                    + "for(var i=0;i<vs.length;i++){try{var v=vs[i];"
                    + "if(v.__yspYielded)continue;"
                    + "v.__yspYielded=1;v.__yspWasMuted=!!v.muted;v.__yspWasPaused=!!v.paused;"
                    + "v.muted=true;try{v.pause();}catch(e){}"
                    + "}catch(e){}}return 'ok';}catch(e){return 'err';}})()";

    /** 原生失败：把那次「礼让」按原样撤回，页面播放自己接着来（不重新加载文档） */
    private static final String VIDEO_RECLAIM_JS =
            "(function(){try{var vs=document.querySelectorAll('video');"
                    + "for(var i=0;i<vs.length;i++){try{var v=vs[i];"
                    + "if(!v.__yspYielded)continue;"
                    + "v.__yspYielded=0;"
                    + "if(!v.__yspWasMuted)v.muted=false;"
                    + "if(!v.__yspWasPaused){var p=v.play();if(p&&p.catch)p.catch(function(){});}"
                    + "}catch(e){}}return 'ok';}catch(e){return 'err';}})()";

    /** 一个电台 */
    private static class Ch {
        final String name;
        final String pid;
        final boolean vip;
        Ch(String name, String pid, boolean vip) {
            this.name = name; this.pid = pid; this.vip = vip;
        }
    }

    /** 一个分组 */
    private static class Group {
        final String name;
        final List<Ch> list = new ArrayList<Ch>();
        Group(String name) { this.name = name; }
    }

    private final List<Group> groups = new ArrayList<Group>();

    private WebView web;
    private ProgressBar bar;
    private FrameLayout loadMask;   // 切台过渡遮罩（盖在播放区上）
    /**
     * 遮罩当前是不是「该显示」。用它而不是 alpha 去判重 ——
     * 淡出动画跑到一半时 alpha 可能还有零点几，靠 alpha 判会误判成「还没收」，
     * 于是同一轮遮罩被收两遍（原生和 WebView 两条路都会来收一次）。
     */
    private boolean maskShown = false;
    private TextView loadName;

    /* 遮罩上那三块会变的：小字标签 / 转圈 / 底部提示。
     * 换台时是「SWITCHING + 转圈 + 正在接入直播信号…」；
     * 站点明确不给流时换成「VIP ONLY / NO SIGNAL + 一句人话」（见 showBlockedMask）。 */
    private TextView loadSub;
    private TextView loadHint;
    private ProgressBar loadRing;
    private static final String MASK_SUB = "SWITCHING";
    private static final String MASK_HINT = "正在接入直播信号…";
    /** 站点不让看的原因（""=没有 / "vip"=会员专享 / "off"=确实没信号） */
    private String blockReason = "";

    private final Handler ui = new Handler();
    private LinearLayout chipRow;
    private LinearLayout toolbar;
    private HorizontalScrollView stripWrap;
    private FrameLayout stage;
    private TextView brand;
    /*
     * 顶栏最右侧的登录入口（纯图标）。它同时是「登录状态」的唯一显示通道：
     * updateLoginBtn() 按 未登录 / 登录面板开着 / 已登录 / VIP 台 四种情况改图标颜色，
     * 不再有文字，所以颜色不能少 —— 它是用户判断"我登没登"的唯一线索。
     */
    private Button loginBtn;
    private LinearLayout fsBar;     // 全屏时的换台条（‹ 上一台 / 电台名 / 下一台 › / 登录 / 退出）
    private TextView fsName;
    private Button fsLogin;

    /* 频道区容器：横屏放横滑条，竖屏放两列频道网格（把原先那片死黑用起来） */
    private LinearLayout channelHost;
    private HorizontalScrollView filterWrap; // 分类过滤条（贴在播放窗正下方）
    private LinearLayout filterRow;
    private ScrollView gridScroll;
    private LinearLayout gridBox;
    private Button fullBtn;         // 「全屏」——常驻顶栏（纯图标）
    private View liveDot;           // 台名前的红点（呼吸 = 正在播）

    private int groupIndex = 0;
    private String currentPid = "600108442";
    private boolean appFullscreen = false;
    /**
     * 正在换台/刷新。页面导航会让 WebView 丢掉 HTML5 全屏（onHideCustomView），
     * 这段时间内掉全屏是导航副作用，不算用户退全屏 —— 要转成应用级全屏接着看。
     */
    private boolean switching = false;

    /**
     * 「软切台」通道可用标志（仅电视端）。
     *
     * 站点是 Vue SPA，换台本可以只换 pid、不重载页面 —— 见 softSwitchJs 的说明。
     * 页面加载中就置 false（那时 __vue__ 还没建起来），onPageFinished 置 true。
     * 一旦软切失败就置回 false 并回退成 loadUrl，不会反复空试。
     */
    private boolean softArmed = false;

    /**
     * 当前这一「路信号」的代际号。每次换台 / 刷新都 ++。
     *
     * 所有异步回调（铺满探测、起播探测、遮罩兜底）都先记下自己出发时的代际，
     * 回调进来第一件事就是比一比 —— 不是当场那一代就整段丢弃。
     *
     * 少了这一步会出一个很难查的毛病：上一台的视频还在播，它那轮起播探测返回
     * 「playing」，替**新台**把遮罩掀了；而新台的页面这时还没加载完，
     * 用户看到的就是「过渡期间先露出一张网页，过一会儿才出画面」。
     */
    private int feedSeq = 0;

    private boolean loginSigned = false;
    private String loginNick = "";
    private boolean loginPolling = false;

    /* 登录弹窗看护：弹窗一出现就把画面让到它下面（见 loginWatchTask） */
    private boolean loginWatchOn = false;
    private boolean videoLowered = false;
    private int loginWatchTries = 0;

    private final Runnable loginPollTask = new Runnable() {
        public void run() {
            refreshLoginState();
            if (loginPolling) ui.postDelayed(this, 6000);
        }
    };

    private View customView;
    private WebChromeClient.CustomViewCallback customCb;

    /** 铺满开关（默认开，记住上次选择） */
    private boolean fillEnabled = true;
    /** 换台就 ++，让上一轮的铺满轮询结果自动作废 */
    private int fillSeq = 0;
    private int fillTries = 0;
    private boolean fillFailed = false;   // 铺满一直没生效（按钮上会显示出来，方便排查）

    /**
     * 站点是 SPA，onPageFinished 时播放器往往还没渲染出来，一次注入只会拿到 'no-video'。
     * 所以要轮询重试，直到 __yspFill 报 'on' 为止（最多 20 次，约 18 秒）。
     */
    private final Runnable fillWatchTask = new Runnable() {
        public void run() { fillTick(); }
    };

    private SharedPreferences sp;

    /* ================= 原生播放层（取流代理 + 系统播放器） =================
     *
     * 提速落在这三件事上：站点页面只当「取流器」，画面交给系统原生播放器。
     *
     *   ① 取流器 fetchWeb —— 一个隐藏 WebView，加载站点页面只为让站点自己
     *      去调一次 get_live_info；STREAM_HOOK_JS 把签好名的 m3u8 读回来。
     *      它不出画面、不出声，纯干活。**不复刻站点签名**，只读它自己那次响应。
     *   ② 画面 videoView + mp —— TextureView + MediaPlayer。
     *      用 TextureView 而不是 SurfaceView：它是普通 View，能正常参与和
     *      loadMask / fsBar 的层叠（SurfaceView 会把同层其他 View 顶掉），
     *      所以现有那套遮罩、提示牌、浮层一行都不用改。
     *   ③ 缓存 + 预取 —— 地址有效期数小时，±1 台在后台先取好；换台命中缓存时
     *      只剩一次 setDataSource 的时间，这是「秒开」的来源。
     *
     * 任何一步出岔子都落回原来的 WebView 播放（nativeOk=false），
     * 最坏情况就是退回今天的表现，不会出现「播不出来」。
     */
    /**
     * 是否启用「原生播放器接管画面」（1.6 那条提速路）。
     *
     * 现在置 false —— 画面交回站点自己的播放器出（1.5 那版的观感）：没有原生
     * 叠加层，投屏镜像不会冻在上一台，也不会有「两边抢同一路流」的隐患。
     * 取流代理、预取、原生播放器这些代码全都还在、一行没拆，改成 true 就整条恢复。
     *
     * 之所以留这个开关而不是删代码：切台耗时剖析已经量出原生路的收益
     * （换台 1.5 s vs 约 4 s），但它得先把投屏和 VIP 台两件事解决干净，
     * 才适合当默认。这一版先把「撤罩」这个纯客户端收益拿到手。
     */
    private static final boolean NATIVE_PLAYER = false;

    private TextureView videoView;
    private MediaPlayer mp;
    private boolean mpLive = false;      // 原生播放此刻是否真的在出画面
    private boolean nativeOk = NATIVE_PLAYER;  // 原生通道是否还可用（判定失败后永久关闭）
    private int nativeFails = 0;         // 累计失败次数，够数就不再尝试原生
    private int mpGen = 0;               // 原生播放代际号：作废在飞的异步回调
    private int mpTries = 0;             // 起播探测已探轮数
    private long mpT0 = 0;               // 本轮 setDataSource 的时刻
    private String mpPid = "";           // 原生正在播（或在试着播）的 pid

    /** 隐藏取流器。它存在的唯一理由是「让站点自己算一次签名」 */
    private WebView fetchWeb;
    private String fetchPid = "";        // 取流器当前为哪台在取（只为日志）

    /** pid -> 签好名的 m3u8 / 抓到的时刻。命中缓存 = 换台只剩一次 setDataSource */
    private final Map<String, String> streamCache = new HashMap<String, String>();
    private final Map<String, Long> streamAt = new HashMap<String, Long>();
    private final Map<String, String> streamFetched = new HashMap<String, String>(); // 已发出取流请求的 pid

    /** m3u8 地址寿命。实测 4 小时仍可播，这里按 3 小时用，留足余量 */
    private static final long STREAM_TTL_MS = 3L * 3600L * 1000L;

    /** 原生起播最多等多久；超时即判失败 → 回落 WebView。电视解码慢，额度给宽一点 */
    private long mpReadyMs() { return tv ? 8000 : 5500; }

    /** 连续失败多少次就彻底放弃原生通道（避免每台都白等一次超时） */
    private static final int NATIVE_FAIL_LIMIT = 3;

    private Surface mpSurface;           // 原生播放用的 surface（停播时 release）
    private String webPid = "";          // 主 WebView 当前加载的是哪台
    private long playT0 = 0;             // 本次换台的起点，用来量「多久出画」
    private boolean nativeSuspended = false;  // 用户正在页面上操作（登录），原生画面暂时让开
    private boolean yieldScheduled = false;   // 原生起播期间是否已排了「礼让页面 video」的重试

    /** 取流队列：一次只加载一个，避免多个页面同时在跑播放器 */
    private final List<String> fetchQueue = new ArrayList<String>();
    private boolean fetchBusy = false;
    private String fetchBusyPid = "";

    /* ------------------------------ 电视端 ------------------------------ */

    /**
     * 跑在电视 / 盒子上：有遥控器、没触摸屏、屏幕在 3 米以外。
     * 这一位开关同时管住四件事 —— 锁横屏、字号放大、控件加焦点圈、遥控器按键映射。
     * 手机端它是 false，所有分支都不进，行为与从前一模一样。
     */
    private boolean tv = false;

    /** 电视上的字号系数。13sp 在手机上是正文，在 3 米外就是蚂蚁，统一乘上去 */
    private float tvTextScale = 1f;

    /** 「正在播放」那个 chip 的 View。进应用、换台、切分类之后都把焦点送回它身上 */
    private View curChipView;

    /** 顶栏「刷新」按钮（保留引用：焦点链和后续可能的「回到顶栏」都用得上） */
    private Button refreshBtn;

    /** 电视端的「电视台浮层」（从左侧滑出的竖排电台列表），以及它当前是不是展开着 */
    private FrameLayout tvPanel;
    private boolean tvPanelOn = false;

    /** 电视端浮层的列表标题（「电台 · 64」）与底部提示条（「选择切换电台…」） */
    private TextView tvPanelTitle;
    private TextView tvPanelHint;

    /* ------------------------ 电视端：换台信息栏 ------------------------
     *
     * 换台瞬间从画面底部升起的一条整宽信息栏，左格报「电台」（当前台名），
     * 右格报「节目信息」（这个台此刻在播什么，来自央视频的 EPG 接口）。
     * 几秒后自己淡出，平时画面上不留任何常驻控件。
     *
     * 为什么不用原来那条顶部小胶囊：电视上换台时用户最想知道的是「换到哪个台了、
     * 现在在播什么」—— 台名一条小胶囊只答了前半个问题。整宽底栏在 3 米外一眼可读，
     * 也正好把「电台 / 节目信息」两块信息一次性交代完。
     */
    private LinearLayout tvInfoBar;
    private TextView tiName;   // 左格：台名
    private TextView tiProg;   // 右格：节目名
    private boolean tvInfoOn = false;

    /** 换台信息栏亮多久。够看清两个格子，又不至于压着画面不走 */
    private static final long TV_INFO_IDLE_MS = 5000;

    /**
     * 冷启动是否已经走完。false 期间压住「台名提示牌」的自动弹出 ——
     * 否则开机第一屏会先出现一条控件，几秒后才消失，不像「一进来就是全屏」。
     * onCreate 最后一行置 true；之后遥控器一按键就正常亮出来。
     */
    private boolean booted = false;

    /** 左/右键「短按切台、长按唤出台表」靠这个标记区分：长按已经触发过，抬起时就别再切台 */
    private boolean zapLongFired = false;

    /** 长按判定阈值。550ms —— 短了会和连按撞车，长了按着累 */
    private static final long LONG_PRESS_MS = 550;

    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 开着 WebView 远程调试：插上 USB 就能用电脑直接看页面内部（登录弹层、铺满层）的真实状态，
        // 比在黑盒外面猜靠谱得多。只在本机 USB 调试时可见，不影响日常使用。
        try {
            WebView.setWebContentsDebuggingEnabled(true);
        } catch (Throwable ignored) {
        }
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);

        sp = getSharedPreferences("ysptv", Context.MODE_PRIVATE);

        detectTv();                       // 先认设备：后面所有尺寸/焦点/按键分支都看它
        if (tv) {
            /*
             * 电视冷启动就是全屏，而且必须从「第一帧」就是 —— 所以下面三件事全部提前到
             * setContentView 之前做完，后面所有 build / 布局都按全屏态走：
             *
             *   1. 窗口去状态栏       —— 晚了会先闪一帧带系统栏的画面
             *   2. 方向锁横屏          —— 电视只有一个方向，提前定死
             *   3. appFullscreen 置位 —— 让 hideChrome / applyChromeMode / renderChips
             *                           从第一次调用就认为「已经在全屏」，顶栏与频道区
             *                           一开始就是 GONE，不会出现「先带工具条、再变全屏」
             *
             * 置位之后，末尾那次 setAppFullscreen(true) 会因 was == on 而跳过 600ms
             * 过渡遮罩（见 setAppFullscreen 里的 on != was 判断）——
             * 冷启动不该给用户看一段转场，他要的是「装好，点开，就是全屏的画面」。
             */
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            appFullscreen = true;
        }

        // 铺满已经是产品的默认形态，不再提供开关：一律开启。
        fillEnabled = true;

        loadChannels();
        loadFillScript();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        root.addView(buildToolbar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, toolH()));
        // 顶栏下面原来是条 3dp 的 SMPTE 四色彩条。删掉了：它是全屏界面里唯一一处
        // 多色高饱和，比「正在播放」那抹红还抢眼，直接把「红只属于正在播放」这条
        // 纪律稀释掉。顶栏和画面之间现在只隔背景色，不留任何装饰色块。

        /*
         * 播放区。竖屏时按 16:9 收高度 —— 播放区原本是「占满剩余空间」，
         * 竖屏下很高，16:9 的画面放进去上下就是两大条黑边，看着像"画面只占一半"。
         * 收成 16:9 之后画面正好填满播放区，多出来的空间交给下面的频道网格。
         * 全屏 / 站点自己的视频全屏时要把这个限制关掉，否则画面会被压扁。
         */
        stage = new StageFrame(this);
        root.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        /*
         * 频道区。两端形态完全不同，所以这里只把容器建好，挂到哪儿由平台决定：
         *
         *   手机 —— 跟在播放区下面（竖屏两列网格 / 横屏一条 44dp 横滑条）。竖屏有纵向空间，
         *           手指也够得着屏幕底部，贴着画面放最顺手。
         *   电视 —— 不放进 root，交给「电视台浮层」（见 buildTvPanel）。电视是横屏、视线在
         *           3 米外、只有一个遥控器：画面必须独占整屏（默认全屏），频道列表改成
         *           按需从底部升起的浮层 —— 唤出来才占地方，收起时画面一个像素都不少。
         */
        channelHost = new LinearLayout(this);
        channelHost.setOrientation(LinearLayout.VERTICAL);
        channelHost.setBackgroundColor(C_BG);

        // 分类条只服务手机（贴在播放窗下方）。电视端也照样构建一份，但从不挂到可见容器上 ——
        // 浮层里是「全部」一个网格三列铺开，没有分类（见 buildTvPanel / renderFilter）。
        filterWrap = buildFilterBar();
        gridScroll = buildGridScroll();

        if (tv) {
            // 电视端 channelHost 只是个 0 高的占位（有些方法会引用它），永远不显示。
            // 分类条和频道网格都挂到浮层里去了。
            root.addView(channelHost, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0));
        } else {
            channelHost.addView(filterWrap, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
            channelHost.addView(gridScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            stripWrap = buildStrip();
            channelHost.addView(stripWrap, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(channelHost, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        }

        buildWebView();
        stage.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        /*
         * 原生画面层紧贴 WebView 之上 —— 常驻但 alpha 0，不影响任何现有观感；
         * 一旦这个台的流地址被取到（预取命中），画面就交给它出（见 nativeReveal）。
         *
         * 放在 web 之后、进度条/提示牌/遮罩之前，层序正好是：
         *   WebView(兜底画面) < 原生画面 < 进度条 < 提示牌 < 过渡遮罩
         * 所以那三样现有 UI 一行都不用改，仍然稳稳压在画面之上。
         */
        buildNativePlayer();
        stage.addView(videoView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        // 加载进度条也统一成信号红，别用系统默认的蓝
        try {
            bar.setProgressTintList(ColorStateList.valueOf(C_ACCENT));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x14FFFFFF));
        } catch (Throwable ignored) {
        }
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        bp.gravity = Gravity.TOP;
        stage.addView(bar, bp);

        buildFsBar();
        stage.addView(fsBar, fsBarParams());

        buildLoadMask();
        stage.addView(loadMask, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (tv) {
            /*
             * 电视：外面再套一层 FrameLayout，把「电视台浮层」盖在画面之上。
             * root（顶栏 + 画面）照旧铺满整屏，浮层从底部升起 —— 两层互不挤占空间，
             * 这正是「默认全屏」需要的结构：画面永远占满，控件按需浮上来。
             */
            tvPanel = buildTvPanel();
            FrameLayout shell = new FrameLayout(this);
            shell.setBackgroundColor(C_BG);
            shell.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, tvPanelH());
            pp.gravity = Gravity.BOTTOM;
            shell.addView(tvPanel, pp);
            setContentView(shell);
        } else {
            setContentView(root);
        }

        applyChromeMode(); // 按横竖屏决定：盖住播放窗的分类过滤条 + 频道网格，还是底部横滑条

        currentPid = sp.getString("lastPid", currentPid);
        groupIndex = sp.getInt("groupIndex", 0);
        if (groupIndex < 0 || groupIndex >= groups.size()) groupIndex = 0;
        /*
         * 电视端永远停在「全部」（groups[0] 就是那个伪分组）——
         * 浮层里没有分类条，频道全在一个网格里三列铺开，换台也要按同一条顺序走
         * （stepChannel 读的正是 groups.get(groupIndex)）。只改内存不写回 sp，
         * 免得电视把手机端存下的分类选择冲掉。
         */
        if (tv) groupIndex = 0;

        renderChips();
        play(currentPid, sp.getString("lastName", ""));

        if (tv) {
            /*
             * 电视开机即全屏：要看的就是画面，顶栏和频道条不该在开机时先占掉一屏的
             * 三成高度。要控件的时候，遥控器按确定/左键长按把浮层唤出来即可。
             *
             * 上面已经把 appFullscreen 置位了，这次调用主要是把 hideChrome / syncFsBar
             * 走一遍；mask 那段因为 was == on 会自己跳过，不会再闪一次转场。
             */
            setAppFullscreen(true);
        }

        /*
         * 冷启动到此为止。上面整段里 showFsBarTemp() 都是被压住的（booted == false）——
         * 否则走 setAppFullscreen -> syncFsBar 会在开机头 3.5 秒往画面顶上挂一条
         * 「台名 + 登录 + 退出全屏」的提示牌，用户看到的就是「先出来一个带控件的界面、
         * 过几秒才变成纯全屏」。第一帧必须已经是纯画面。
         */
        // 投屏是随时开/关的，跟着显示变化实时切换播放通道（见 onDisplaysChanged）
        try {
            displayMgr = (android.hardware.display.DisplayManager)
                    getSystemService(Context.DISPLAY_SERVICE);
            if (displayMgr != null) displayMgr.registerDisplayListener(displayListener, ui);
        } catch (Throwable ignored) {
        }

        booted = true;
    }

    // ---------------------------- 频道数据 ----------------------------

    /** 播放区：竖屏时把高度收到 16:9（aspectOn=true 才生效，全屏时会关掉） */
    private static class StageFrame extends FrameLayout {
        boolean aspectOn = true;

        StageFrame(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int wms, int hms) {
            int w = MeasureSpec.getSize(wms);
            int h = MeasureSpec.getSize(hms);
            if (aspectOn && w > 0 && h > 0) {
                int ideal = w * 9 / 16;
                if (h > ideal) h = ideal;
            }
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }

    /** 竖屏且非全屏 -> 播放区收成 16:9；全屏 / 横屏 -> 照旧占满 */
    private void applyStageMode() {
        if (!(stage instanceof StageFrame)) return;
        int ori = getResources().getConfiguration().orientation;
        boolean portrait = ori == Configuration.ORIENTATION_PORTRAIT;
        boolean full = appFullscreen || customView != null;
        boolean on = portrait && !full;
        StageFrame sf = (StageFrame) stage;
        if (sf.aspectOn == on) return;
        sf.aspectOn = on;
        stage.requestLayout();
        // 播放区一变形，原生画面要按新尺寸重算 letterbox（等这一帧布局完再算）
        ui.post(new Runnable() {
            public void run() { layoutVideo(); }
        });
    }

    private void loadChannels() {
        try {
            InputStream is = getAssets().open("channels.json");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();

            JSONObject root = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            JSONArray gs = root.getJSONArray("groups");

            // 0 号是伪分组「全部」
            Group all = new Group("全部");
            groups.add(all);

            for (int i = 0; i < gs.length(); i++) {
                JSONObject g = gs.getJSONObject(i);
                Group grp = new Group(g.optString("name", "分组"));
                JSONArray cs = g.optJSONArray("channels");
                if (cs == null) continue;
                for (int j = 0; j < cs.length(); j++) {
                    JSONObject c = cs.getJSONObject(j);
                    Ch ch = new Ch(c.getString("name"), c.getString("pid"), c.optBoolean("vip", false));
                    grp.list.add(ch);
                    all.list.add(ch);
                }
                groups.add(grp);
            }
            if (all.list.isEmpty()) throw new Exception("empty");
        } catch (Exception e) {
            // 兜底：至少能看 CCTV-6
            Group all = new Group("全部");
            all.list.add(new Ch("CCTV-6 电影", "600108442", false));
            all.list.add(new Ch("CCTV-1 综合", "600001859", false));
            all.list.add(new Ch("CCTV-13 新闻", "600001811", false));
            groups.clear();
            groups.add(all);
        }
    }

    // ------------------------------ UI ------------------------------

    /**
     * 认设备：是不是电视 / 盒子。两条判据取「或」：
     *   ① 系统的 uiMode 明确报 UI_MODE_TYPE_TELEVISION；
     *   ② 整台机器根本没有触摸屏（FEATURE_TOUCHSCREEN 缺席）。
     * 单看 ① 不够稳 —— 国产电视、盒子的 uiMode 经常报成 NORMAL；
     * 单看 ② 也不够 —— 少数带触摸的智能电视两头都占。两个一起试，误判率最低。
     */
    private void detectTv() {
        boolean byMode = false;
        try {
            UiModeManager um = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
            byMode = um != null
                    && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        } catch (Throwable ignored) {
        }
        boolean noTouch = false;
        try {
            noTouch = !getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        } catch (Throwable ignored) {
        }
        tv = byMode || noTouch;
        tvTextScale = tv ? 1.25f : 1f;   // 3 米外，字必须再大一档
        fsBtnH = tv ? 40f : 30f;         // 电视上全屏条是唯一入口，给它遥控器够得着的厚度
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    /* ---------------------------- 电视端尺寸 ---------------------------- */

    /** 字号。所有 setTextSize 都从这里过一道，电视端才能整体放大而不漏掉某一处 */
    private float ts(float sp) {
        return sp * tvTextScale;
    }

    /** 顶栏高度：电视上给厚一点，遥控器选中时边框不挤 */
    private int toolH() {
        return dp(tv ? 54 : 48);
    }

    /** 底部频道条高度 */
    private int stripH() {
        return dp(tv ? 56 : 44);
    }

    /** 频道 chip 高度 */
    private int chipH() {
        return dp(tv ? 42 : 34);
    }

    /**
     * 网格里一行的行高。
     * 电视上给到 54dp 而不是手机的 44dp —— 一是字被放大了 1.25 倍要留出空间，
     * 二是行距只有 8dp，白色焦点圈（2dp）上下各留 6dp 才不会被相邻两行夹得看不清。
     */
    private int gridRowH() {
        return dp(tv ? 54 : 44);
    }

    /** 顶栏：左边「● 当前台名」，右边一排图标按钮 */
    private LinearLayout buildToolbar() {
        toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setBackgroundColor(C_PANEL);
        toolbar.setPadding(dp(13), 0, dp(9), 0);

        // 台名前面的红点：呼吸 = 正在播。顶栏只表达「当前状态」，不重复列表信息
        liveDot = new View(this);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(C_LIVE);
        liveDot.setBackground(dot);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.rightMargin = dp(8);
        toolbar.addView(liveDot, dlp);

        brand = new TextView(this);
        brand.setText(APP_NAME);
        brand.setTextColor(C_TEXT);
        brand.setTextSize(ts(15));
        brand.setTypeface(null, Typeface.BOLD);
        brand.setSingleLine(true);
        brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // 顶栏左边这块本来是 96dp，只够「CCTV-6 电影」这种长度；
        // 「CCTV-4 中文国际」在手机上就会被省略号切掉，放宽到 116dp（顶栏还留给图标 4 个位子）。
        brand.setMaxWidth(dp(tv ? 220 : 116));
        toolbar.addView(brand, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /*
         * 顶栏三个动作全部常驻、全部纯图标：刷新 · 全屏 · 登录。
         * 中间的 weight=1 空白把台名顶到最左、动作顶到最右 ——
         * 台名长短变化时，右边的三个钮不会跟着左右横跳。
         * 不再需要「⋯」：原来收在菜单里的刷新和登录现在都摆出来了，
         * 图标自解释，省下的横向空间全给频道名。
         * 「分类筛选」不占顶栏，改成贴在播放窗口正下方的一条过滤条（见 buildFilterBar）。
         */
        toolbar.addView(new View(this), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        refreshBtn = mkIconButton(R.drawable.ic_refresh, "刷新", new View.OnClickListener() {
            public void onClick(View v) { doRefresh(); }
        });
        toolbar.addView(refreshBtn);

        fullBtn = mkIconButton(R.drawable.ic_full, "全屏", new View.OnClickListener() {
            public void onClick(View v) { setAppFullscreen(!appFullscreen); }
        });
        styleIconBtn(fullBtn, C_CHIP, C_LINE, 0xFFFFFFFF); // 比同伴亮一档读作「主操作」，但仍走中性色（红只归「正在播放」）
        toolbar.addView(fullBtn);

        /*
         * 登录入口。图标颜色就是状态：
         *   白 = 可以登录 / 绿 = 已登录 / 琥珀 = 当前是 VIP 台，得先登录。
         * 按钮本身再挂一次点击（updateLoginBtn 只改色不改图标），语义见 contentDescription。
         */
        loginBtn = mkIconButton(R.drawable.ic_user, "登录", new View.OnClickListener() {
            public void onClick(View v) { onLoginClick(); }
        });
        toolbar.addView(loginBtn);
        updateLoginBtn();

        return toolbar;
    }

    /* ---------------------------- 顶栏动作 ---------------------------- */

    /**
     * 刷新当前页：走跟换台同一套过渡 —— 先静音、盖遮罩、标记「正在切换」，
     * 再重载。铺满观察先停掉，新文档在 onPageFinished 会重新起步。
     */
    private void doRefresh() {
        if (web == null) return;
        setWebMuted(true);
        showMask(currentName);
        web.setAlpha(0f);           // 跟换台一样：重载期间不能露出旧画面底下的原始页面
        beginSwitch();
        stopFillWatch();
        feedSeq++;                  // 跟换台同理，作废在飞的探测回调
        ui.removeCallbacks(playWatchTask);
        playTries = 0;
        playHits = 0;
        /*
         * 刷新跟换台同一条规矩：有缓存就交给原生直接回播（这是刷新最快的形态），
         * 没有才让页面自己重载。
         */
        stopNative();
        mpGen++;
        nativeSuspended = false;
        webPid = currentPid;
        web.reload();
        ui.removeCallbacks(revealGuardTask);
        ui.postDelayed(revealGuardTask, revealGuardMs());
        String cached = cachedStream(currentPid);
        if (nativeOk && cached != null) nativeSetSource(currentPid, cached);
    }

    /**
     * 纯图标按钮：40×34dp 的规则触摸区，图标居中，不带任何文字。
     *
     * 顶栏的三个常驻动作（刷新 / 全屏 / 登录）都用它 —— 图标本身足够自解释，
     * 省下来的宽度全部留给频道名；语义交给 contentDescription（读屏器 / 长按提示），
     * 状态交给图标颜色（绿=已登录、琥珀=该台要 VIP）。
     *
     * 图标的摆放全交给 styleIconBtn（背景层），不用 Button 自带的 compound drawable ——
     * 原因见下面那段注释，那是踩过的坑。tag 里存 {iconRes, iconDp, wDp, hDp}，
     * 换色时不用再传一遍尺寸。
     */
    private Button mkIconButton(int iconRes, String desc, View.OnClickListener l) {
        Button b = mkPlainButton("", l);
        b.setPadding(0, 0, 0, 0);
        b.setContentDescription(desc);
        b.setTag(new int[]{iconRes, 16, 40, 34}); // 图标 16dp：占按钮高度约 47%，是图标按钮的舒服比例
        styleIconBtn(b, C_CHIP, C_LINE, C_TEXT);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(34));
        p.leftMargin = dp(2);
        b.setLayoutParams(p);
        return b;
    }

    /**
     * 按钮骨架：关掉系统默认的按压阴影/位移动画（节奏由界面自己控制），
     * 并且把所有默认最小尺寸清成 0 —— 否则「刷新」这类短文字按钮会莫名变宽。
     */
    private Button mkPlainButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTypeface(null, Typeface.NORMAL);
        b.setTextColor(C_TEXT);
        b.setTextSize(ts(12.5f));
        b.setPadding(dp(11), 0, dp(12), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        try {
            b.setStateListAnimator(null);
        } catch (Throwable ignored) {
        }
        b.setOnClickListener(l);
        return b;
    }

    /* ------------------ 纯图标按钮：底板 + 居中图标 ------------------ */

    /**
     * 给纯图标按钮换底板 / 换图标色（登录按钮的全部状态都走这里）。
     *
     * 为什么不用 Button 自带的 compound drawable —— 这是踩过的坑：
     * TextView 把 drawableLeft 画在「文字排版区」的左边，而不是整个内容区的左边。
     * 文字为空时排版区宽度是 0、恰好落在按钮中线上，于是「图标 + 4dp 间距」整块
     * 被推到中线左侧，实测偏左 11dp（正好 = (18+4)/2），跟按钮多大无关。
     * gravity、padding 都救不回来 —— 因为偏移本身就是以文字区为参照算出来的。
     * 把图标挪进背景层就自由了：按按钮尺寸手工算 inset，想钉哪儿钉哪儿。
     *
     * 按钮 tag 上挂着 int[]{iconRes, iconDp, wDp, hDp}（mkIconButton/mkSmallIconBtn 里设的）。
     */
    private void styleIconBtn(Button b, int fill, int stroke, int color) {
        if (b == null) return;
        Object t = b.getTag();
        if (!(t instanceof int[])) return;
        int[] c = (int[]) t;
        StateListDrawable s = new StateListDrawable();
        // 状态顺序即优先级：聚焦 > 按下 > 常态。聚焦圈只在电视端叠（手机没有遥控器）
        if (tv) {
            s.addState(new int[]{android.R.attr.state_focused},
                    ringOn(iconPlate(focusFill(fill), stroke, c[0], color, c[1], c[2], c[3]), R_BTN));
        }
        s.addState(new int[]{android.R.attr.state_pressed},
                iconPlate(pressFill(fill), stroke, c[0], color, c[1], c[2], c[3]));
        s.addState(new int[]{},
                iconPlate(fill, stroke, c[0], color, c[1], c[2], c[3]));
        b.setBackground(s);
        b.invalidate();
    }

    /** 一层底板 + 一层图标，靠 inset 把图标钉在正中央 */
    private Drawable iconPlate(int fill, int stroke, int iconRes, int color,
                               int iconDp, int wDp, int hDp) {
        Drawable plate = makeBg(fill, stroke, R_BTN);
        Drawable icon = null;
        try {
            icon = getResources().getDrawable(iconRes).mutate(); // 各按钮各持一份，改色别互相串
        } catch (Throwable ignored) {
        }
        if (icon == null) return plate;
        try {
            icon.setTint(color);
        } catch (Throwable ignored) {
        }
        LayerDrawable ld = new LayerDrawable(new Drawable[]{plate, icon});
        /*
         * inset 圈出的那块矩形，同时是「图标画在哪」和「图标多大」——
         * LayerDrawable 会把子层的 bounds 直接覆盖成它，矢量图再等比缩放着填满。
         *
         * ⚠️ 所以这块矩形**必须是正方形**，否则图标会被拉扁。两个方向要各算各的：
         *    横竖都用一个 min(水平, 垂直) 的值 ⇒ 区域变成 (40-16)×(34-16) = 24×18dp，
         *    图标横向被拉伸 1.33 倍，一眼就能看出「扁」。
         * 这里左/上取整、右/下用「剩余量」补齐，保证区域严格等于 iconDp × iconDp，
         * 且左右（上下）两侧留白最多只差 1px。
         */
        int pw = dp(wDp), ph = dp(hDp), side = dp(iconDp);
        int ix = (pw - side) / 2, iy = (ph - side) / 2;
        ld.setLayerInset(1, ix, iy, pw - ix - side, ph - iy - side);
        return ld;
    }

    /**
     * 按下态底色：只把同一种底色的「浓度」提一档，不换色系。
     *
     * 原先按下统一换成 C_CHIP_HI（白 12%），中性底板看不出问题，但绿 / 琥珀这类
     * 带色底板一按就掉色、像是按错了。这里只加 alpha、不动 rgb：
     *   中性底 0x0F + 0x10 = 0x1F，跟原来的 C_CHIP_HI 一像素不差；
     *   带色底则原样保住色相，只是更亮一点。
     */
    private int pressFill(int fill) {
        int a = Color.alpha(fill);
        if (a >= 0xE0) return fill; // 已接近实色，反馈交给遮罩/位移动画，别硬提白
        return Color.argb(Math.min(0xFF, a + 0x10),
                Color.red(fill), Color.green(fill), Color.blue(fill));
    }

    /**
     * 聚焦态底色：比按下再亮一档。电视上是「遥控器正停在这」，
     * 反馈得比手指按下更强 —— 手指好歹知道自己在哪，遥控器不知道。
     */
    private int focusFill(int fill) {
        int a = Color.alpha(fill);
        if (a >= 0xE0) return fill;
        return Color.argb(Math.min(0xFF, a + 0x24),
                Color.red(fill), Color.green(fill), Color.blue(fill));
    }

    /**
     * 给任意背景叠一圈焦点描边：2dp 纯白、不遮底色。
     * 「正在播放」的红 chip 获得焦点时依然红、只是被白圈框住 —— 焦点是「位置信号」，
     * 不该把「正在播」这个状态信号吃掉。
     */
    private Drawable ringOn(Drawable base, float radiusDp) {
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.RECTANGLE);
        ring.setColor(0x00000000);
        ring.setCornerRadius(dp(radiusDp));
        ring.setStroke(Math.max(2, dp(2)), 0xFFFFFFFF);
        return new LayerDrawable(new Drawable[]{base, ring});
    }

    /**
     * 底板。圆角固定 R_BTN，描边只在需要时给 —— 底色一律用半透明色叠在面板上，
     * 而不是写死灰度，这样换面板底色时整排按钮跟着走，不会「发脏」。
     */
    private GradientDrawable makeBg(int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    /** 选中的电台 chip：红色垂直渐变，跟顶栏红点、全屏换台条呼应成一套 */
    private Drawable selectedChipBg() {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{C_ACC_HI, C_ACC_LO});
        d.setCornerRadius(dp(R_CHIP));
        if (!tv) return d;
        // 电视端：获得焦点时外面再套一圈白 —— 焦点只报「位置」，红本身还是「正在播」
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, ringOn(d, R_CHIP));
        s.addState(new int[]{}, d);
        return s;
    }


    /* ------------------------- 全屏时的换台条 ------------------------- */

    /**
     * 进了全屏（应用全屏或页面内 HTML5 全屏）之后，顶部工具条和电台条都被收起来了，
     * 必须在画面上留一条换台手段。这条窄条浮在画面顶部，半透明。
     *
     * 两端内容不一样，原因很实在 —— 宽度预算：
     *   手机：‹ 上一台 / 台名 / 下一台 › / 登录 / 退出全屏。横屏有 800dp 上下的宽度，放得下。
     *   电视：只有 台名 / 登录 / 退出全屏。1080p 电视报 320dpi 时屏幕只有 540dp 宽，
     *         上面那五个块加起来 550dp+ 会直接顶出屏幕边缘；而 ← / → 本来就直连换台
     *         （见 dispatchKeyEvent），屏幕上再画一对「上一台/下一台」既多余又占地方。
     *         于是电视上这条退化成一块「刚换了哪个台」的提示牌，动作全部搬进浮层。
     */
    private FrameLayout.LayoutParams fsBarParams() {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.topMargin = dp(10);
        return p;
    }

    private void buildFsBar() {
        fsBar = new LinearLayout(this);
        fsBar.setOrientation(LinearLayout.HORIZONTAL);
        fsBar.setGravity(Gravity.CENTER_VERTICAL);
        fsBar.setBackground(makeBg(0xE612161E, 0x3DFFFFFF, 22)); // 半透明面板，压住画面但不挡视线
        fsBar.setPadding(dp(6), dp(4), dp(6), dp(4));
        fsBar.setVisibility(View.GONE);

        /*
         * 电视端这条浮条只剩「台名」两个字 —— 按用户要求，换台时不要再挂登录、退出全屏。
         *
         * 手机上它还是全套（‹上一台 / 台名 / 下一台› / 登录 / 退出全屏）：手机全屏时
         * 顶栏是藏起来的，这条浮条是那些动作唯一的落脚点，少了就真够不着。
         * 电视上不必 —— 换台是 ← → 短按直连的，退出应用是返回键（电视本来就没有
         * 「非全屏」这个形态），所以它退化成一块纯粹的「刚换了哪个台」的提示牌：
         * 按一下方向键亮出来报个台名，3.5 秒后自己消失，画面上不留任何常驻控件。
         */
        if (!tv) {
            fsBar.addView(mkSmallBtn("‹ 上一台", new View.OnClickListener() {
                public void onClick(View v) { stepChannel(-1); }
            }));
        }

        fsName = new TextView(this);
        fsName.setText(APP_NAME);
        fsName.setTextColor(0xFFFFFFFF);
        fsName.setTextSize(ts(13));
        fsName.setTypeface(null, 1);
        fsName.setSingleLine(true);
        fsName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // 电视上屏幕更宽、字也更大，台名给足空间（「CCTV-4 中文国际」这类长名别动不动省略号）。
        // 260dp 是按手机的思路给的，电视实际放不下最长的台名，放宽到 460dp。
        fsName.setMaxWidth(dp(tv ? 460 : 190));
        fsName.setGravity(Gravity.CENTER);
        fsName.setPadding(dp(10), 0, dp(10), 0);
        fsBar.addView(fsName, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(fsBtnH)));

        if (!tv) {
            fsBar.addView(mkSmallBtn("下一台 ›", new View.OnClickListener() {
                public void onClick(View v) { stepChannel(1); }
            }));

            // 全屏下也要能登录 —— 有些 VIP 电台进去才发现要会员。跟顶栏保持一致，纯图标
            fsLogin = mkSmallIconBtn(R.drawable.ic_user, "登录", new View.OnClickListener() {
                public void onClick(View v) { onLoginClick(); }
            });
            fsBar.addView(fsLogin);

            fsBar.addView(mkSmallBtn("退出全屏", new View.OnClickListener() {
                public void onClick(View v) { exitFullscreen(); }
            }));
        }
    }

    private Button mkSmallBtn(String text, View.OnClickListener l) {
        Button b = mkPlainButton(text, l);
        b.setBackground(flatBg(0x14FFFFFF, 0));
        b.setPadding(dp(11), 0, dp(11), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(fsBtnH)));
        return b;
    }

    /** 全屏条上的纯图标按钮：跟顶栏同一套语义，尺寸收小跟旁边的文字按钮对齐 */
    private Button mkSmallIconBtn(int iconRes, String desc, View.OnClickListener l) {
        Button b = mkPlainButton("", l);
        b.setPadding(0, 0, 0, 0);
        b.setContentDescription(desc);
        b.setTag(new int[]{iconRes, Math.round(fsBtnH * 0.47f), 40, Math.round(fsBtnH)});
        styleIconBtn(b, 0x14FFFFFF, 0, C_TEXT);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(fsBtnH)));
        return b;
    }

    private float fsBtnH = 30f;



    /** 全屏换台：在当前分组的电台里前后翻（与顶部电台条一致） */
    private void stepChannel(int d) {
        if (groups.isEmpty()) return;
        Group g = groups.get(groupIndex);
        int n = g.list.size();
        if (n == 0) return;
        int i = -1;
        for (int k = 0; k < n; k++) {
            if (g.list.get(k).pid.equals(currentPid)) { i = k; break; }
        }
        if (i < 0) i = 0;
        i = (i + d + n) % n;
        Ch c = g.list.get(i);
        play(c.pid, c.name);
        renderChips();
    }

    private void exitFullscreen() {
        if (customView != null) {
            if (web != null) {
                web.evaluateJavascript("document.exitFullscreen&&document.exitFullscreen()", null);
            }
        } else if (appFullscreen) {
            setAppFullscreen(false);
        }
    }

    /**
     * 全屏状态变了就同步这条换台条。
     *
     * 进来时亮出并**重新计时**，几秒后自动淡出 —— 全屏是「看画面」，
     * 一条常驻的控件条会一直压在画面上。之后轻触屏幕任意处就能再唤出来
     * （见 dispatchTouchEvent），所以「藏」不等于「够不着」。
     */
    private void syncFsBar() {
        if (fsBar == null) return;
        boolean on = appFullscreen || customView != null;
        if (fsName != null) {
            fsName.setText(currentName.length() > 0 ? currentName : APP_NAME);
        }
        if (fsLogin != null) fsLogin.setVisibility(loginSigned ? View.GONE : View.VISIBLE);
        if (tv) {
            /*
             * 电视端不再用顶部那条小胶囊 —— 换台的提示已经搬到画面底部的「换台信息栏」
             * （见 buildTvInfoBar），那里一次报全「电台 + 节目信息」。
             * 两头各报半句只会互相打架，所以电视端这条一律收着。
             */
            if (!on) hideTvInfo();
            return;
        }
        if (on) {
            showFsBarTemp();
        } else {
            ui.removeCallbacks(fsBarAutoHide);
            fsBar.animate().cancel();
            fsBar.setAlpha(1f);
            fsBar.setVisibility(View.GONE);
        }
    }

    /** 全屏下闲置这么久就自动收条。够短，不至于挡画面；够长，够看清当前是哪个台 */
    private static final long FS_BAR_IDLE_MS = 3500;

    /** 亮出换台条并重新计时（换台、进全屏、轻触屏幕都会走到这） */
    private void showFsBarTemp() {
        // 电视端走底部那条整宽信息栏（电台 + 节目信息），顶部小胶囊只服务手机
        if (tv) {
            showTvInfoTemp();
            return;
        }
        if (fsBar == null) return;
        if (!(appFullscreen || customView != null)) return;
        /*
         * 电视冷启动期间不弹。onCreate 里 renderChips / setAppFullscreen -> syncFsBar
         * 都会走到这儿，如果不拦，开机的头 3.5 秒画面顶上会挂一条控件，
         * 用户读到的是「先进来一个带工具条的界面，过会儿才全屏」——
         * 而电视要的是第一帧就是纯画面。booted 在 onCreate 末尾置 true。
         */
        if (tv && !booted) return;
        ui.removeCallbacks(fsBarAutoHide);
        fsBar.animate().cancel();
        fsBar.setVisibility(View.VISIBLE);
        fsBar.setAlpha(1f);
        stage.bringChildToFront(fsBar);   // 压在过渡遮罩之上
        ui.postDelayed(fsBarAutoHide, FS_BAR_IDLE_MS);
    }

    /** 到点把换台条淡出。留 INVISIBLE（不是 GONE）—— 下次显示只需把 alpha 提回来，不用重新布局 */
    private final Runnable fsBarAutoHide = new Runnable() {
        public void run() {
            if (fsBar == null || fsBar.getVisibility() != View.VISIBLE) return;
            if (loginMode) return;   // 登录面板正开着，别把退出口一起收走
            fsBar.animate().cancel();
            /*
             * 电视端也照常收成 INVISIBLE，不需要为「焦点够不着」做任何保留 ——
             * 因为全屏下的换台、播放暂停、唤出台表全是 window 级按键（见 dispatchKeyEvent），
             * 压根不依赖焦点在哪。这条浮条在电视上退化成一块「刚换了哪个台」的提示牌：
             * 按一下方向键亮出来报个台名，几秒后自己消失，画面上不留任何常驻控件。
             */
            fsBar.animate().alpha(0f).setDuration(260).withEndAction(new Runnable() {
                public void run() {
                    if (fsBar != null && fsBar.getAlpha() < 0.05f) {
                        fsBar.setVisibility(View.INVISIBLE);
                    }
                }
            }).start();
        }
    };

    /**
     * 全屏时轻触屏幕任意处把换台条唤回来。
     * 只观察、不消费 —— 事件照常传给 WebView，画面里的播放控件不会因此失灵。
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN && (appFullscreen || customView != null)) {
            showFsBarTemp();
        }
        return super.dispatchTouchEvent(ev);
    }

    /* ========================== 遥控器（电视端） ========================== */

    /**
     * 遥控器按键地图。只在 tv 模式下生效，手机端一个字都不进。
     *
     * 分工原则：最高频的动作「一把就到位」，不要逼用户先在控件之间挪焦点。
     *
     *   ←  /  →   短按 —— 直接切上一台 / 下一台，不弹任何东西（换台是最高频动作）
     *   ←  /  →   长按 —— 唤出「电视台浮层」，想挑台的时候用
     *   确定键  / 菜单键 —— 唤出 / 收起浮层（最顺手、最好发现，所以也接一个）
     *   上 / 下 —— 先亮出台名提示；再按就落到画面顶部那条控件上（登录、退出全屏在那儿）
     *   频道+/- 、媒体键 —— 直接换台、播放暂停，同样不挑焦点
     *
     * 短按和长按共用一个键，是因为「直接切台」和「弹出台表」本来就抢同一个键 ——
     * 按一下想立刻换台，按住不放才是想挑台，这个区分用户在别的电视 App 上已经习惯了。
     *
     * 浮层一旦打开，方向键就整个交还给系统的焦点搜索：上下换行、左右换列，
     * 确定键切台并自动收起浮层，返回键收起浮层。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        if (!tv) return super.dispatchKeyEvent(ev);

        final int kc = ev.getKeyCode();
        final int act = ev.getAction();

        /*
         * 浮层打开时，左右键必须「还给」浮层去做列间移动，不能再拿去切台 ——
         * 否则用户只想在两个台之间横向挪一格，整个画面先换了一次台。
         * 所以下面那套「左右切台」只在浮层收起时生效。
         */
        if (tvPanelOn) {
            if (act == KeyEvent.ACTION_DOWN) {
                if (kc == KeyEvent.KEYCODE_CHANNEL_UP || kc == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    stepChannel(-1);
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_CHANNEL_DOWN || kc == KeyEvent.KEYCODE_MEDIA_NEXT) {
                    stepChannel(1);
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    togglePlayPause();
                    return true;
                }
            }
            return super.dispatchKeyEvent(ev);
        }

        // 焦点正停在画面顶部那条控件上时，左右/确定要交还给系统，按钮才按得动
        final boolean onBar = contains(fsBar, getCurrentFocus());

        if (act == KeyEvent.ACTION_DOWN) {
            // 全屏里任何一次按键，先把台名提示亮回来并重新计时
            if (appFullscreen || customView != null) showFsBarTemp();

            if (ev.getRepeatCount() == 0) {
                switch (kc) {
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        if (!onBar) {
                            // 先消费掉「按下」，抬起时才决定是切台还是弹台表
                            zapLongFired = false;
                            ui.postDelayed(zapLongPress, LONG_PRESS_MS);
                            return true;
                        }
                        break;
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_MENU:
                        if (!onBar) {
                            showTvPanel(true);
                            return true;
                        }
                        break;
                    case KeyEvent.KEYCODE_CHANNEL_UP:
                    case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                        stepChannel(-1);
                        return true;
                    case KeyEvent.KEYCODE_CHANNEL_DOWN:
                    case KeyEvent.KEYCODE_MEDIA_NEXT:
                        stepChannel(1);
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    case KeyEvent.KEYCODE_MEDIA_PLAY:
                    case KeyEvent.KEYCODE_MEDIA_PAUSE:
                        togglePlayPause();
                        return true;
                    default:
                        break;
                }
            }
        } else if (act == KeyEvent.ACTION_UP) {
            if (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT) {
                ui.removeCallbacks(zapLongPress);
                if (!onBar) {
                    // 长按已经弹过台表了，抬起时不能再切一次台
                    if (!zapLongFired) {
                        stepChannel(kc == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                    }
                    zapLongFired = false;
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(ev);
    }

    /** 左右键按住超过 LONG_PRESS_MS 就唤出台表（短按是切台，见 dispatchKeyEvent） */
    private final Runnable zapLongPress = new Runnable() {
        public void run() {
            zapLongFired = true;
            showTvPanel(true);
        }
    };

    /** 遥控器播放/暂停：直接操作页面里的 <video>，不依赖站点自己有没有做按钮 */
    private static final String PLAY_TOGGLE_JS =
            "(function(){try{var v=document.querySelector('video');if(!v)return 'none';"
            + "if(v.paused){v.play();return 'play';}v.pause();return 'pause';}"
            + "catch(e){return 'err';}})()";

    private void togglePlayPause() {
        if (web == null) return;
        web.evaluateJavascript(PLAY_TOGGLE_JS, null);
    }

    /** v 是不是 group 自己、或它的某个后代 */
    private static boolean contains(ViewGroup group, View v) {
        if (group == null || v == null) return false;
        for (View p = v; p != null; ) {
            if (p == group) return true;
            android.view.ViewParent vp = p.getParent();
            p = (vp instanceof View) ? (View) vp : null;
        }
        return false;
    }

    /** 把焦点交回「正在播」的那个台；没有就退而求其次，找列表里第一个能聚焦的 */
    private void focusChannelArea() {
        if (curChipView != null && curChipView.isShown() && curChipView.requestFocus()) return;
        focusFirst(gridBox);
    }

    /**
     * 深度优先找第一个能聚焦的后代并请求焦点。
     * 比记一堆 nextFocusUp/Down id 稳 —— 按钮的增减、顺序调整都不会让它失效。
     */
    private boolean focusFirst(ViewGroup group) {
        if (group == null || group.getVisibility() != View.VISIBLE) return false;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) continue;
            if (c instanceof ViewGroup && focusFirst((ViewGroup) c)) return true;
            if (c.isFocusable() && c.requestFocus()) return true;
        }
        return false;
    }

    /* --------------------------- 电视台浮层（电视端） --------------------------- */

    /**
     * 浮层高度：屏幕高度的 54%。
     * 够放下「分类条 + 三行频道网格 + 动作行」；再高就压画面了，
     * 再矮一屏只放得下两行台，翻起来累。
     */
    private int tvPanelW() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        // 竖排列表得放得下「CCTV-5+ 体育赛事」这类长名：取屏宽三成，再保底 300dp
        return Math.max(dp(300), Math.round(dm.widthPixels * 0.30f));
    }

    /** 浮层底部那条提示。照用户画的草图上那句话来 */
    private static final String TV_PANEL_HINT = "选择切换电台（上下选择 · 确定键切换）";

    /**
     * 电视端的「电视台浮层」—— 从画面**左侧**滑出的竖排电台列表。
     *
     * 手机把频道列表钉在画面下面，因为竖屏有纵向空间、手指也够得着屏幕底部。
     * 电视正好反过来：横屏、视线在 3 米外、手上只有一个遥控器 —— 所以画面独占整屏
     * （见 onCreate 里的默认全屏），频道列表改成按需从左侧滑出的浮层：
     * 唤出来才占地方，收起时画面一个像素都不少。
     *
     * 为什么是左侧竖排（用户手绘的版式）：
     *   ① 一列竖排对遥控器是天然的一维导航 —— ↑↓ 就是「上一个台 / 下一个台」，
     *      跟短按 ←→ 直接切台是同一个方向语义，不用先想「往哪边挪一格」；
     *   ② 台名长短不齐，横排要按最长的那个算宽度，一屏放不下几个；竖排一行一个，
     *      「CCTV-5+ 体育赛事」也不挤；
     *   ③ 列表贴左、画面留右，挑台时余光里画面还在，选完即切，心里有底。
     *
     * 浮层里**没有分类条、没有底部动作行**：
     *   ① 不再分「全部 / 央视 / CGTN / 卫视 / 数字」—— 用户的原话是「不需要这么多分类」。
     *      64 个台一条列表滑到底，比先选分类再选台少一步；顺序由 channels.json 决定，
     *      就是「全部」伪分组（groups[0]）的顺序。
     *   ② 底部那排「刷新 / 登录 / 退出全屏」也已撤掉 —— 浮层只承担「挑台」这一件事，
     *      只在最底下留一行「选择切换电台」的操作提示。
     *
     * 列表直接复用手机的 gridScroll / gridBox —— renderChips 照旧往里写，
     * 两端的频道数据只有一份，不会出现「手机上更新了、电视上没更新」。
     * 列数由 gridCols() 决定：电视 1 列（竖排）、手机 2 列。
     */
    private FrameLayout buildTvPanel() {
        FrameLayout panel = new FrameLayout(this);
        panel.setVisibility(View.GONE);
        // 比顶栏(C_PANEL)更实一档、右侧一圈描边 —— 浮层压在视频上，得能立起来
        panel.setBackground(makeBg(0xF512161E, 0x2EFFFFFF, 0));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(14), dp(12), dp(10));

        tvPanelTitle = new TextView(this);
        tvPanelTitle.setText("电台");
        tvPanelTitle.setTextSize(ts(12));
        tvPanelTitle.setTextColor(C_TEXT3);
        tvPanelTitle.setPadding(dp(4), 0, 0, dp(8));
        try {
            tvPanelTitle.setLetterSpacing(0.12f);
        } catch (Throwable ignored) {
        }
        col.addView(tvPanelTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        col.addView(gridScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tvPanelHint = new TextView(this);
        tvPanelHint.setText(TV_PANEL_HINT);
        tvPanelHint.setTextSize(ts(11.5f));
        tvPanelHint.setTextColor(C_DIM);
        tvPanelHint.setPadding(dp(4), dp(9), dp(4), 0);
        col.addView(tvPanelHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        panel.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return panel;
    }

    /** 列表列数：电视一列竖排（遥控器 ↑↓ 一维导航），手机两列网格 */
    private int gridCols() {
        return tv ? 1 : 2;
    }

    /** 浮层的开合。展开时把焦点放到「正在播」那个台上，遥控器一进来就能直接上下挪 */
    private void showTvPanel(boolean on) {
        if (!tv || tvPanel == null) return;
        if (tvPanelOn == on) return;
        tvPanelOn = on;
        ui.removeCallbacks(fsBarAutoHide);
        ui.removeCallbacks(tvInfoAutoHide);
        ui.removeCallbacks(zapLongPress);

        if (on) {
            hideTvInfo();     // 浮层起来了，换台信息栏让位（列表里本来就选中着那个台）
            tvPanel.setVisibility(View.VISIBLE);
            updateLoginBtn(); // 刷新登录文案与配色（可能刚登录过）
            renderChips();    // 每次开都重铺，选中态 / 登录态才是当下的
            tvPanel.post(new Runnable() {
                public void run() {
                    tvPanel.setTranslationX(-tvPanel.getWidth());
                    tvPanel.animate().translationX(0f).setDuration(180).start();
                }
            });
        } else {
            tvPanel.animate().translationX(-tvPanel.getWidth()).setDuration(150)
                    .withEndAction(new Runnable() {
                        public void run() {
                            if (tvPanel != null && !tvPanelOn) {
                                tvPanel.setVisibility(View.GONE);
                                tvPanel.setTranslationX(0f);
                            }
                        }
                    }).start();
        }
    }

    /* ==================== 电视端：换台信息栏（底栏） ==================== */

    /**
     * 换台时从画面**底部**升起的一条整宽信息栏：左格「电台」，右格「节目信息」。
     *
     * 电视上换台，用户真正想知道的是两件事 —— 「换到哪个台了」和「这个台现在在播什么」。
     * 原来顶部那条小胶囊只答了前半个问题。整宽底栏在 3 米外一眼可读，两格信息一次交代完，
     * 也正好把「站点的原始页面里那些节目单/日期条」用我们自己的版式补回来。
     *
     * 它只在换台出画的那一刻升起、几秒后自己淡出，平时画面上一个像素都不占。
     */
    private int tvInfoH() {
        return dp(58);
    }

    private void buildTvInfoBar() {
        tvInfoBar = new LinearLayout(this);
        tvInfoBar.setOrientation(LinearLayout.HORIZONTAL);
        tvInfoBar.setGravity(Gravity.CENTER_VERTICAL);
        // 整宽贴底，不要圆角；比顶栏更实一档，压得住画面但还透一点底
        tvInfoBar.setBackground(makeBg(0xF212161E, 0x2EFFFFFF, 0));
        tvInfoBar.setPadding(dp(26), 0, dp(26), 0);
        tvInfoBar.setVisibility(View.GONE);

        // 左格：红点（正在播）+ 「电台」+ 台名
        View dot = new View(this);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(C_LIVE);
        dot.setBackground(d);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(9);
        tvInfoBar.addView(dot, dlp);

        tvInfoBar.addView(mkInfoLabel("电台"));

        tiName = new TextView(this);
        tiName.setText(APP_NAME);
        tiName.setTextSize(ts(15));
        tiName.setTypeface(null, Typeface.BOLD);
        tiName.setTextColor(0xFFFFFFFF);
        tiName.setSingleLine(true);
        tiName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tiName.setMaxWidth(dp(300));
        tvInfoBar.addView(tiName);

        // 两格之间的竖分隔线
        View sep = new View(this);
        sep.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(1), dp(26));
        slp.leftMargin = dp(20);
        slp.rightMargin = dp(20);
        tvInfoBar.addView(sep, slp);

        // 右格：节目名 + 起止时间。占掉剩下的全部宽度，长了就省略号
        tvInfoBar.addView(mkInfoLabel("节目信息"));

        tiProg = new TextView(this);
        tiProg.setText("");
        tiProg.setTextSize(ts(14));
        tiProg.setTextColor(C_TEXT);
        tiProg.setSingleLine(true);
        tiProg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvInfoBar.addView(tiProg, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** 底栏里的小字标签（「电台」「节目信息」） */
    private TextView mkInfoLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(ts(11.5f));
        t.setTextColor(C_TEXT3);
        t.setPadding(0, 0, dp(10), 0);
        return t;
    }

    /** 亮出换台信息栏并重新计时（换台出画、轻触屏幕都会走到这） */
    private void showTvInfoTemp() {
        if (!tv || tvInfoBar == null || !booted || tvPanelOn) return;
        ui.removeCallbacks(tvInfoAutoHide);
        syncTvInfo();
        tvInfoOn = true;
        tvInfoBar.animate().cancel();
        tvInfoBar.setVisibility(View.VISIBLE);
        tvInfoBar.setAlpha(1f);
        ui.postDelayed(tvInfoAutoHide, TV_INFO_IDLE_MS);
    }

    /** 到点把信息栏淡出。留 INVISIBLE（不是 GONE）—— 下次显示只需把 alpha 提回来 */
    private final Runnable tvInfoAutoHide = new Runnable() {
        public void run() {
            if (tvInfoBar == null || tvInfoBar.getVisibility() != View.VISIBLE) return;
            tvInfoOn = false;
            tvInfoBar.animate().cancel();
            tvInfoBar.animate().alpha(0f).setDuration(260).withEndAction(new Runnable() {
                public void run() {
                    if (tvInfoBar != null && tvInfoBar.getAlpha() < 0.05f) {
                        tvInfoBar.setVisibility(View.INVISIBLE);
                    }
                }
            }).start();
        }
    };

    /** 立刻收起信息栏，连自动淡出的计时一起取消 */
    private void hideTvInfo() {
        if (tvInfoBar == null) return;
        ui.removeCallbacks(tvInfoAutoHide);
        tvInfoOn = false;
        tvInfoBar.animate().cancel();
        tvInfoBar.setAlpha(1f);
        tvInfoBar.setVisibility(View.GONE);
    }

    /** 把当前台名与节目名刷进信息栏 */
    private void syncTvInfo() {
        if (tvInfoBar == null) return;
        if (tiName != null) tiName.setText(currentName.length() > 0 ? currentName : APP_NAME);
        if (tiProg != null) {
            if (epgTitle.length() > 0) {
                tiProg.setText(epgRange.length() > 0 ? (epgTitle + "   " + epgRange) : epgTitle);
            } else {
                tiProg.setText("正在获取节目信息…");
            }
        }
    }

    /* ------------------------- 节目信息（EPG） -------------------------
     *
     * 央视频有个公开的节目单接口，不要签名、不用登录：
     *   https://capi.yangshipin.cn/api/yspepg/program/<pid>/<yyyyMMdd>
     * 返回是 protobuf，外层 repeated message（field 2）里每条是一个节目：
     *   field 1 = 节目 id，field 2 = 节目名，field 3 = 开始时间戳，field 4 = 结束时间戳，
     *   field 5 / 6 = "HH:mm" 形式的起止时间。
     * 这里只做一件事：找出「此刻」落在哪一条里，取它的名字（见 pickNowProgram）。
     *
     * 抓不到不影响任何事 —— 右格退化成「正在获取节目信息…」，画面照常。
     */
    private static final String EPG_URL = "https://capi.yangshipin.cn/api/yspepg/program/";
    private String epgTitle = "";
    private String epgRange = "";
    private int epgSeq = 0;

    private void fetchEpg(final String pid) {
        final int my = ++epgSeq;
        epgTitle = "";
        epgRange = "";
        if (!tv) return;                 // 只有电视端的信息栏用得上
        new Thread(new Runnable() {
            public void run() {
                String[] r = null;
                try {
                    String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                            .format(new java.util.Date());
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                            new java.net.URL(EPG_URL + pid + "/" + day).openConnection();
                    c.setRequestProperty("User-Agent", DESKTOP_UA);
                    c.setRequestProperty("Referer", "https://www.yangshipin.cn/");
                    c.setConnectTimeout(6000);
                    c.setReadTimeout(6000);
                    java.io.InputStream in = c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    r = pickNowProgram(bo.toByteArray());
                } catch (Throwable ignored) {
                }
                final String[] fr = r;
                ui.post(new Runnable() {
                    public void run() {
                        // 结果回来时用户可能又换台了 —— 代际号 + pid 双重作废
                        if (my != epgSeq || !pid.equals(currentPid)) return;
                        if (fr != null) {
                            epgTitle = fr[0];
                            epgRange = fr[1];
                            android.util.Log.i("ysptv", "epg: " + pid + " → " + fr[0] + " " + fr[1]);
                        } else {
                            android.util.Log.i("ysptv", "epg: " + pid + " → 无（跨天或接口变动）");
                        }
                        if (tvInfoOn) syncTvInfo();
                    }
                });
            }
        }).start();
    }

    /** protobuf varint 读取。越界 / 超长返回 -1 */
    private static int rv(byte[] b, int[] p) {
        int r = 0, s = 0;
        while (p[0] < b.length) {
            int x = b[p[0]++] & 0xFF;
            r |= (x & 0x7F) << s;
            if ((x & 0x80) == 0) return r;
            s += 7;
            if (s > 28) return -1;
        }
        return -1;
    }

    /** 在外层消息里逐条找「此刻正在播」的节目，返回 {节目名, "HH:mm-HH:mm"}；找不到返回 null */
    private static String[] pickNowProgram(byte[] b) {
        long now = System.currentTimeMillis() / 1000L;
        int[] p = new int[]{0};
        while (p[0] < b.length) {
            int tag = rv(b, p);
            if (tag < 0) break;
            int f = tag >>> 3, w = tag & 7;
            if (w == 0) {
                if (rv(b, p) < 0) break;
            } else if (w == 2) {
                int ln = rv(b, p);
                if (ln < 0 || p[0] + ln > b.length) break;
                if (f == 2) {
                    String[] r = matchNow(b, p[0], ln, now);
                    if (r != null) return r;
                }
                p[0] += ln;
            } else if (w == 5) {
                p[0] += 4;
            } else if (w == 1) {
                p[0] += 8;
            } else {
                break;
            }
        }
        return null;
    }

    /** 单个节目消息：取名字与起止时间，判断 now 是否落在区间里 */
    private static String[] matchNow(byte[] b, int off, int len, long now) {
        int end = off + len;
        int[] p = new int[]{off};
        String name = null, t1 = null, t2 = null;
        long st = -1, et = -1;
        while (p[0] < end) {
            int tag = rv(b, p);
            if (tag < 0) break;
            int f = tag >>> 3, w = tag & 7;
            if (w == 0) {
                int v = rv(b, p);
                if (v < 0) break;
                if (f == 3) st = v & 0xFFFFFFFFL;
                else if (f == 4) et = v & 0xFFFFFFFFL;
            } else if (w == 2) {
                int ln = rv(b, p);
                if (ln < 0 || p[0] + ln > end) break;
                try {
                    if (f == 2) name = new String(b, p[0], ln, "UTF-8");
                    else if (f == 5) t1 = new String(b, p[0], ln, "UTF-8");
                    else if (f == 6) t2 = new String(b, p[0], ln, "UTF-8");
                } catch (Throwable ignored) {
                }
                p[0] += ln;
            } else if (w == 5) {
                p[0] += 4;
            } else if (w == 1) {
                p[0] += 8;
            } else {
                break;
            }
        }
        if (name == null || st < 0 || et < 0) return null;
        if (now < st || now >= et) return null;
        String range = (t1 != null && t2 != null && t1.length() > 0 && t2.length() > 0)
                ? (t1 + "-" + t2) : "";
        return new String[]{name, range};
    }

    /** 立刻收起台名提示牌，连自动淡出的计时一起取消 */
    private void hideFsBar() {
        hideTvInfo();          // 电视端收的是底部那条信息栏，两件事一起做，调用方不用分平台
        if (fsBar == null) return;
        ui.removeCallbacks(fsBarAutoHide);
        fsBar.animate().cancel();
        fsBar.setAlpha(1f);
        fsBar.setVisibility(View.INVISIBLE);
    }

    /* ----------------------------- 登录 ----------------------------- */

    private boolean isVip(String pid) {
        if (pid == null) return false;
        for (int i = 0; i < groups.size(); i++) {
            List<Ch> l = groups.get(i).list;
            for (int j = 0; j < l.size(); j++) {
                if (l.get(j).pid.equals(pid)) return l.get(j).vip;
            }
        }
        return false;
    }

    private void onLoginClick() {
        if (web == null) return;
        /*
         * 登录得在站点页面上点。原生画面此刻盖在最上层 —— 先把它让开，
         * 同时把页面那路 video 收回来（用户得看得见自己点的是什么）。
         * 登录流程结束后再交回原生，见 setLoginMode 末尾的 resumeNativeIfPossible。
         */
        if (mpLive) {
            nativeSuspended = true;
            webVideoReclaim();
            if (videoView != null) {
                videoView.animate().cancel();
                videoView.animate().alpha(0f).setDuration(200).start();
            }
            try {
                if (mp != null && mp.isPlaying()) mp.pause();
            } catch (Throwable ignored) {
            }
        }
        if (loginMode) {
            // 再点一次就是反悔：关掉站点弹窗、把布局还原（弹窗一没，看护也会收工）
            web.evaluateJavascript(CLOSE_LOGIN_JS, null);
            stopLoginWatch();
            if (videoLowered) {
                lowerVideo(false);
                videoLowered = false;
            }
            setLoginMode(false);
            return;
        }
        if (loginSigned) {
            new AlertDialog.Builder(this)
                    .setTitle("退出登录")
                    .setMessage("退出后 VIP 电台需要重新登录，确定退出？")
                    .setPositiveButton("退出", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) {
                            web.evaluateJavascript(SIGNOUT_JS, null);
                            loginSigned = false;
                            loginNick = "";
                            updateLoginBtn();
                            ui.postDelayed(new Runnable() {
                                public void run() {
                                    if (web == null) return;
                                    setWebMuted(true);
                                    showMask(currentName);
                                    beginSwitch();
                                    stopFillWatch();
                                    web.reload();
                                }
                            }, 1200);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        /*
         * 先腾地方、再叫弹窗：登录模式把播放区撑满后视口才够大，
         * 弹窗按新视口居中才落得进屏幕。布局是下一帧生效，所以晚 250ms 再触发 signin()。
         */
        setLoginMode(true);
        ui.postDelayed(new Runnable() {
            public void run() {
                if (web != null) web.evaluateJavascript(SIGNIN_JS, null);
            }
        }, 250);
        // 用户可能很快就登好了，之后一小段时间多查几次
        final int[] ds = {2500, 5000, 9000, 14000};
        for (int i = 0; i < ds.length; i++) ui.postDelayed(new Runnable() {
            public void run() { refreshLoginState(); }
        }, ds[i]);
        // 登录框是站点自己的浮层 —— 盯着它，一出现就把画面让下去
        startLoginDialogWatch();
    }

    /**
     * 登录弹窗看护。
     *
     * 央视频的登录框由独立组件 yspLogin.min.js 生成，它自己声明的层级只有 99999，
     * 而铺满后的画面是 2147483000 —— 弹窗确实弹了，却被画面盖得严严实实，
     * 用户看到的就是「点登录没反应」。
     *
     * 这里每 0.9 秒瞄一眼：只要弹层节点出现，就把画面降到它下面；等它消失
     * （登录成功会整页刷新，取消则节点被销毁）再把画面提回来，并把铺满补上。
     */
    private final Runnable loginWatchTask = new Runnable() {
        public void run() {
            if (web == null || !loginWatchOn) return;
            // 一直没见过弹层（SDK 没起来 / 站点改版）才收工；弹层已经出现就继续等着，
            // 用户可能在慢慢输手机号和验证码，不能中途把撑着的高度收回去。
            if (loginWatchTries++ > 70 && !videoLowered) {
                stopLoginWatch();
                setLoginMode(false);
                return;
            }
            web.evaluateJavascript(LOGIN_VISIBLE_JS, new ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    if (!loginWatchOn) return;
                    String r = plain(v);
                    if ("shown".equals(r) || "hidden".equals(r)) {
                        // 节点已经建出来了（隐没隐都算）—— 先把画面让下去，保证弹窗看得见
                        if (!videoLowered) {
                            lowerVideo(true);
                            videoLowered = true;
                        }
                    } else if (videoLowered) {
                        // 弹窗没了：把画面提回来，布局也还原（登录成功会整页刷新，取消则节点被销毁）
                        lowerVideo(false);
                        videoLowered = false;
                        stopLoginWatch();
                        setLoginMode(false);
                        return;
                    }
                    if (loginWatchOn) ui.postDelayed(loginWatchTask, 900);
                }
            });
        }
    };

    private void startLoginDialogWatch() {
        ui.removeCallbacks(loginWatchTask);
        loginWatchOn = true;
        loginWatchTries = 0;
        ui.postDelayed(loginWatchTask, 900);
    }

    private void stopLoginWatch() {
        ui.removeCallbacks(loginWatchTask);
        loginWatchOn = false;
    }

    /** 把铺满后的画面临时降到弹层下面 / 恢复（只动 z-index，见 LOWER_VIDEO_ON_JS） */
    private void lowerVideo(boolean on) {
        if (web == null) return;
        try {
            web.evaluateJavascript(on ? LOWER_VIDEO_ON_JS : LOWER_VIDEO_OFF_JS, null);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 进入 / 退出「登录模式」。
     *
     * 竖屏时播放区锁在 16:9，WebView 的 CSS 视口只有约 384x216；而站点的登录弹窗
     * 是固定 480x511 —— 比整个视口还大。站点按「居中于视口」摆它，于是被推到
     * left:-48, top:-147，大半跑到屏幕外：用户只看到弹窗中间一小条，
     * 感觉就是「点了登录没反应 / 登录界面弹不出来」。
     *
     * 解法很直白：登录期间把播放区撑满、收起频道区。视口高度从 216 涨到近 800，
     * 弹窗就完整放得下了。退出时交给 applyChromeMode() 把高度分配原样还回去。
     */
    private boolean loginMode = false;

    private void setLoginMode(boolean on) {
        if (loginMode == on) return;
        loginMode = on;
        if (stage == null || channelHost == null) return;
        if (on) {
            LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) stage.getLayoutParams();
            sp.height = 0;
            sp.weight = 1;            // 播放区吃掉除顶栏外的全部高度
            stage.setLayoutParams(sp);
            if (stage instanceof StageFrame) {
                ((StageFrame) stage).aspectOn = false;   // 顺手关掉 16:9 的锁
                stage.requestLayout();
            }
            channelHost.setVisibility(View.GONE);
            // 播放区一变大，站点原始页面的顶部导航（央视频 / 推荐 / 电视 …）就露出来了。
            // 让铺满脚本按新尺寸重算一次，把这些多余部分照旧收掉，只留干净的画面给弹窗当背景。
            refreshFill();
            // 关键一步：把弹窗宽度改成跟着视口走，否则 480px 的固定宽落进 384px 的视口会被切边
            if (web != null) web.evaluateJavascript(FIT_LOGIN_ON_JS, null);
        } else {
            if (web != null) web.evaluateJavascript(FIT_LOGIN_OFF_JS, null);
            channelHost.setVisibility(View.VISIBLE);
            applyChromeMode();        // 高度分配、chip 可见性一次性还原
            refreshFill();            // 视口尺寸变了，铺满得重算
        }
        updateLoginBtn();

        // 登录面板收起后，把画面交回原生（只有缓存里有当前台地址才值得，见 resumeNativeIfPossible）
        if (!on) {
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!loginMode) resumeNativeIfPossible();
                }
            }, 500);
        }
    }

    /** 让页面查一次登录态（结果写进 window.__yspLS），稍后再取回来 */
    private void refreshLoginState() {
        if (web == null) return;
        web.evaluateJavascript(LOGIN_PROBE_JS, null);
        ui.postDelayed(new Runnable() {
            public void run() { readLoginState(); }
        }, 700);
    }

    private void readLoginState() {
        if (web == null) return;
        web.evaluateJavascript("JSON.stringify(window.__yspLS||null)", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v == null || v.equals("null") || v.length() < 3) return;
                try {
                    Object o = new JSONTokener(v).nextValue(); // 先脱掉一层 JSON 引号
                    if (!(o instanceof String)) return;
                    JSONObject j = new JSONObject((String) o);
                    if (!j.optBoolean("ready", false)) return;
                    applyLoginState(j.optBoolean("signed", false), j.optString("nick", ""));
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void applyLoginState(boolean signed, String nick) {
        boolean changed = signed != loginSigned;
        loginSigned = signed;
        loginNick = nick == null ? "" : nick;
        updateLoginBtn();
        if (changed && signed) {
            // 登录成功：紧接着的整页刷新会把降层样式和弹窗一起冲掉，看护到此为止
            stopLoginWatch();
            videoLowered = false;
            // 刚登录成功：刷新一次让 VIP 遮罩重新判断
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (web == null) return;
                    setWebMuted(true);
                    showMask(currentName);
                    beginSwitch();
                    stopFillWatch(); // 刷新/登录后刷新：旧页面不再铺
                    web.reload();
                }
            }, 1500);
        }
    }

    /**
     * 登录入口的状态现在只剩「图标颜色」这一个通道（按钮没有文字了）：
     *   白 = 可以登录 · 绿 = 已登录 · 琥珀 = 当前是 VIP 台，得先登录。
     * 登录面板开着时用中性高亮底，表示「再点一次就是收起来」。
     * 无障碍语义同步写进 contentDescription —— 视觉上省掉了文字，读屏器不能也省。
     */
    private void updateLoginBtn() {
        if (fsLogin != null) {
            fsLogin.setVisibility(loginSigned ? View.GONE : View.VISIBLE);
            styleIconBtn(fsLogin, 0x14FFFFFF, 0, loginMode ? 0xFFFFFFFF : C_TEXT);
        }
        if (loginBtn == null) return;
        if (loginSigned) {
            loginBtn.setContentDescription(loginNick.length() > 0 ? "已登录 " + loginNick : "已登录");
            styleIconBtn(loginBtn, 0x142FD08A, 0x4D2FD08A, C_GREEN);
        } else if (loginMode) {
            loginBtn.setContentDescription("取消登录");
            styleIconBtn(loginBtn, 0x1FFFFFFF, 0x4DFFFFFF, 0xFFFFFFFF);
        } else {
            boolean vip = isVip(currentPid);
            loginBtn.setContentDescription(vip ? "登录看VIP" : "登录");
            if (vip) {
                styleIconBtn(loginBtn, 0x26FFB01F, 0x59FFB01F, C_AMBER);
            } else {
                styleIconBtn(loginBtn, C_CHIP, C_LINE, C_TEXT);
            }
        }
    }

    /* ---------------------------- 频道区 ---------------------------- */

    /** 横屏的频道条：一条可横滑的 chip 列表，右缘渐隐，提示「后面还有台」 */
    private HorizontalScrollView buildStrip() {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setBackgroundColor(C_BG);
        h.setHorizontalFadingEdgeEnabled(true); // 不加这个，用户会以为「就这么几个台」
        try {
            h.setFadingEdgeLength(dp(28));
        } catch (Throwable ignored) {
        }
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(dp(10), 0, dp(10), 0);
        h.addView(chipRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return h;
    }

    /** 竖屏的频道网格：两列、可上下滚 —— 把画面下面那片空黑变成真正能用的选台区 */
    private ScrollView buildGridScroll() {
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(C_BG);
        sc.setVerticalScrollBarEnabled(false);
        gridBox = new LinearLayout(this);
        gridBox.setOrientation(LinearLayout.VERTICAL);
        gridBox.setPadding(dp(12), dp(10), dp(12), dp(14));
        sc.addView(gridBox, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sc;
    }

    /** 现在该用哪种频道区：竖屏且非全屏 -> 网格；其余 -> 横滑条 */
    private boolean useGrid() {
        // 电视端固定用网格：浮层一屏能放六个台，比一条横滑条扫得快
        if (tv) return true;
        boolean portrait = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_PORTRAIT;
        return portrait && !appFullscreen && customView == null;
    }

    /**
     * 频道列表当前是不是「看得见、能操作」的状态 —— 决定重铺之后焦点该不该落在 chip 上。
     *
     *   电视：只有浮层展开时才算（收起时列表 GONE，焦点塞进去也是白费）；
     *   手机：只要不是全屏 / 页面内全屏，网格或横滑条就在屏幕上。
     */
    private boolean chipListOnScreen() {
        if (tv) return tvPanelOn;
        return !appFullscreen && customView == null;
    }

    /**
     * 横竖屏 / 全屏切换后重新分配高度：画面和频道区谁拿剩余空间。
     * 竖屏：画面锁 16:9 固定高，剩下的全给频道网格；横屏：画面吃掉剩余，频道区固定一条。
     * 形态没变就不重建 chip（进/退全屏本来就会走这里，别每次都重铺一遍）。
     */
    private void applyChromeMode() {
        if (stage == null || channelHost == null) return;

        /*
         * 电视：画面独占整个 root，频道列表是盖在它上面的独立浮层（见 buildTvPanel），
         * 所以这里不参与任何高度分配 —— root 里只有一个 stage(weight=1)。
         * channelHost 永远收着（它只是手机那套结构的残留容器）。
         */
        if (tv) {
            LinearLayout.LayoutParams sp0 = (LinearLayout.LayoutParams) stage.getLayoutParams();
            if (sp0.height != 0 || sp0.weight != 1f) {
                sp0.height = 0;
                sp0.weight = 1f;
                stage.setLayoutParams(sp0);
            }
            channelHost.setVisibility(View.GONE);
            if (chromeMode != 1) {
                chromeMode = 1;
                renderChips();   // 浮层里的网格得先有内容，第一次唤出才不会空一下
            }
            return;
        }

        boolean grid = useGrid();
        int mode = grid ? 1 : 0;
        boolean changed = mode != chromeMode;
        chromeMode = mode;
        DisplayMetrics dm = getResources().getDisplayMetrics();

        LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) stage.getLayoutParams();
        LinearLayout.LayoutParams hp = (LinearLayout.LayoutParams) channelHost.getLayoutParams();
        if (grid) {
            sp.height = Math.round(dm.widthPixels * 9f / 16f);
            sp.weight = 0;
            hp.height = 0;
            hp.weight = 1;
        } else {
            sp.height = 0;
            sp.weight = 1;
            hp.height = stripH();
            hp.weight = 0;
        }
        stage.setLayoutParams(sp);
        channelHost.setLayoutParams(hp);
        applyStageMode(); // 16:9 的限制交给 StageFrame 一起管

        // 分类过滤条只在竖屏（有网格的时候）出现；横屏/全屏让位给画面，只留一条横滑条换台
        if (filterWrap != null) filterWrap.setVisibility(grid ? View.VISIBLE : View.GONE);
        if (stripWrap != null) stripWrap.setVisibility(grid ? View.GONE : View.VISIBLE);
        if (gridScroll != null) gridScroll.setVisibility(grid ? View.VISIBLE : View.GONE);
        if (changed) renderChips();
    }

    /** -1 未初始化 / 0 横滑条 / 1 网格 */
    private int chromeMode = -1;

    /** 一个电台 chip：台名 + 可选的 VIP 角标（角标独立成块，不再往台名里拼「·VIP」） */
    private View makeChip(final Ch c, boolean on, boolean inGrid) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setBackground(on ? (Drawable) selectedChipBg() : chipBg());
        if (tv) {
            // 遥控器导航：LinearLayout 默认不 focusable，必须显式开 ——
            // setOnClickListener 只会置 clickable，不会顺带置 focusable（这是 XML
            // 才给的行为，代码里要自己来）。手机上 tv=false，行为不变。
            chip.setFocusable(true);
            if (on) curChipView = chip;   // 「正在播」那个，是所有方向键落点的锚
        }

        TextView nm = new TextView(this);
        nm.setText(c.name);
        nm.setTextSize(ts(13f));
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setTextColor(on ? 0xFFFFFFFF : C_TEXT);
        if (on) nm.setTypeface(null, Typeface.BOLD);
        chip.addView(nm, inGrid
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        if (c.vip) {
            TextView tag = new TextView(this);
            tag.setText("VIP");
            tag.setTextSize(ts(9.5f));
            tag.setTypeface(null, Typeface.BOLD);
            // 角标落在红色选中块上时琥珀色会发浑，换成中性白，层级才干净
            tag.setTextColor(on ? 0xFFFFFFFF : C_AMBER);
            tag.setBackground(makeBg(on ? 0x38FFFFFF : 0x24FFB01F,
                    on ? 0x3AFFFFFF : 0x40FFB01F, 4));
            tag.setPadding(dp(5), dp(1), dp(5), dp(1));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.leftMargin = dp(6);
            chip.addView(tag, tp);
        }

        chip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                play(c.pid, c.name);
                // 电视：选好就收起浮层，把画面还给用户 —— 挑台的目的是看，不是留在列表里
                if (tv) showTvPanel(false);
                renderChips();
            }
        });
        return chip;
    }

    /** 未选中 chip 的背景，带按下反馈 —— 手机上「按下去有反应」比什么都重要 */
    private Drawable chipBg() {
        StateListDrawable s = new StateListDrawable();
        if (tv) s.addState(new int[]{android.R.attr.state_focused},
                ringOn(makeBg(focusFill(C_CHIP), C_LINE, R_CHIP), R_CHIP));
        s.addState(new int[]{android.R.attr.state_pressed}, makeBg(C_CHIP_HI, C_LINE, R_CHIP));
        s.addState(new int[]{}, makeBg(C_CHIP, C_LINE, R_CHIP));
        return s;
    }

    private void renderChips() {
        // 电视端没有底部横滑条（chipRow 为 null），列表全在网格里 —— 别因为横滑条缺席就整个不画
        if (gridBox == null) return;
        if (chipRow != null) chipRow.removeAllViews();
        gridBox.removeAllViews();
        currentChipIndex = -1;
        curChipView = null;   // 重铺前先清掉旧锚点，否则某个台被删掉后会指着一个已移除的 View
        renderFilter(); // 分类条的选中态跟 groupIndex 同步（切分类、切台都会走到这）
        if (groups.isEmpty()) return;

        final Group g = groups.get(groupIndex);
        boolean grid = useGrid();

        if (grid) {
            TextView head = new TextView(this);
            head.setText("频道 · " + g.list.size());
            head.setTextSize(ts(11));
            head.setTextColor(C_TEXT3);
            head.setPadding(dp(2), 0, 0, dp(9));
            try {
                head.setLetterSpacing(0.12f);
            } catch (Throwable ignored) {
            }
            gridBox.addView(head);
        }

        LinearLayout row = null;
        final int cols = gridCols();   // 电视 3 列、手机 2 列
        for (int i = 0; i < g.list.size(); i++) {
            final Ch c = g.list.get(i);
            boolean on = c.pid.equals(currentPid);
            if (on) currentChipIndex = i;   // 「正在播」那个的下标，滚动定位要用

            if (grid) {
                int col = i % cols;
                if (col == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, gridRowH());
                    rp.bottomMargin = dp(8);
                    gridBox.addView(row, rp);
                }
                LinearLayout.LayoutParams cp =
                        new LinearLayout.LayoutParams(0, gridRowH(), 1f);
                // 单元之间留 8dp 的缝：左邻右舍各出一半、首尾不出，列数再多也不会累积偏差
                if (col > 0) cp.leftMargin = dp(4);
                if (col < cols - 1) cp.rightMargin = dp(4);
                row.addView(makeChip(c, on, true), cp);
                // 最后一行不满时补占位，否则末尾几个台会被拉成整行宽
                if (i == g.list.size() - 1 && col < cols - 1) {
                    for (int k = col + 1; k < cols; k++) {
                        row.addView(new View(this),
                                new LinearLayout.LayoutParams(0, gridRowH(), 1f));
                    }
                }
            } else {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, chipH());
                p.rightMargin = dp(8);
                chipRow.addView(makeChip(c, on, false), p);
            }
        }

        if (brand != null) brand.setText(currentName.length() > 0 ? currentName : APP_NAME);
        if (fsName != null) fsName.setText(currentName.length() > 0 ? currentName : APP_NAME);
        /*
         * 换台后把台名提示亮出来几秒。
         * 电视上浮层开着的时候不亮 —— 浮层里本来就选中着那个台，名字一眼可见，
         * 再在画面顶部盖一条提示牌纯属两层信息打架。
         */
        if ((appFullscreen || customView != null) && !(tv && tvPanelOn)) showFsBarTemp();
        scrollToCurrent();

        /*
         * 列表重铺之后焦点要重新安置，否则旧 chip 被移走，焦点就悬空了。
         *   电视 —— 浮层展开时把焦点钉在「正在播」那个台上，遥控器一进来就能直接上下挪；
         *   手机 —— 只要列表在屏幕上就带过去（用户正操作网页时不抢）。
         * post 一下等这次重铺先完成布局，否则 requestFocus 可能扑空。
         */
        if (curChipView != null && chipListOnScreen()) {
            final View target = curChipView;
            target.post(new Runnable() {
                public void run() {
                    if (!chipListOnScreen() || !target.isShown()) return;
                    // 手机上还要避一手：用户正拿手指操作网页时别把焦点抢过来
                    if (!tv && web != null && web.hasFocus()) return;
                    target.requestFocus();
                }
            });
        }
    }

    /** 切台后把当前台滚进视野 —— 横滑条滚到中间偏左，网格滚到对应那一行 */
    private void scrollToCurrent() {
        if (currentChipIndex < 0) return;
        if (useGrid()) {
            if (gridScroll == null || gridBox == null) return;
            // 第 0 个孩子是「频道 · N」标题，行下标要 +1
            final View v = gridBox.getChildAt(currentChipIndex / gridCols() + 1);
            if (v == null) return;
            v.post(new Runnable() {
                public void run() {
                    gridScroll.smoothScrollTo(0, Math.max(0, v.getTop() - dp(10)));
                }
            });
            return;
        }
        if (chipRow == null || stripWrap == null) return;
        chipRow.post(new Runnable() {
            public void run() {
                View v = chipRow.getChildAt(currentChipIndex);
                if (v != null && stripWrap != null) {
                    stripWrap.smoothScrollTo(Math.max(0, v.getLeft() - dp(40)), 0);
                }
            }
        });
    }

    private int currentChipIndex = -1;
    private String currentName = "";

    /* ------------------------- 分类过滤条 ------------------------- */

    /**
     * 分类过滤条：贴在播放窗口正下方的一条横向标签栏。
     *
     * 原来「选分类」藏在顶栏的「电台」按钮后面，要点开一个对话框才知道有哪些分类 ——
     * 筛什么、正在放什么，两个信息隔着一层弹窗。挪到播放窗下方之后：
     * 分类一眼看全、一点即换，切台和筛台在同一个视线范围内完成。
     */
    private HorizontalScrollView buildFilterBar() {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setBackgroundColor(C_BG);
        h.setHorizontalFadingEdgeEnabled(true); // 右缘渐隐，提示「后面还有分类」
        try {
            h.setFadingEdgeLength(dp(24));
        } catch (Throwable ignored) {
        }
        filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.setPadding(dp(12), 0, dp(12), 0);
        h.addView(filterRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return h;
    }

    /** 重画分类标签。数量少、变动只在切分类时发生，直接整体重铺最省事 */
    private void renderFilter() {
        if (filterRow == null) return;
        /*
         * 电视端不做分类条 —— 浮层里是「全部」一个网格直接三列铺开（见 buildTvPanel）。
         * filterRow 还在，只是永远不挂到任何可见容器上；这里直接返回，
         * 省掉一次「重铺一个用户永远看不到的控件」。
         */
        if (tv) return;
        filterRow.removeAllViews();
        for (int i = 0; i < groups.size(); i++) {
            final int which = i;
            filterRow.addView(makeFilterTab(groups.get(i).name, i == groupIndex,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            if (which == groupIndex) return; // 点当前分类不做无谓重铺
                            groupIndex = which;
                            sp.edit().putInt("groupIndex", which).apply();
                            renderChips();
                        }
                    }));
        }
    }

    /**
     * 一个分类标签：无底色、只有文字 + 一条 2dp 指示条。
     *
     * 刻意不用下面频道 chip 那种「圆角色块」形态 —— 两者挨着，如果长得一样，
     * 用户会分不清「这是筛选还是频道」。筛选用轻量文字标签、频道用实心卡片，
     * 形态差得够开，层级也就清楚了。
     * 选中：白字加粗 + 品牌红指示条；未选中：三级灰字 + 透明指示条（占位，保证不跳动）。
     */
    private View makeFilterTab(String name, boolean on, View.OnClickListener l) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        col.setClickable(true);
        if (tv) col.setFocusable(true);   // 遥控器要能停到分类标签上
        col.setBackground(tabBg());
        col.setOnClickListener(l);
        col.setPadding(dp(2), dp(5), dp(2), 0);

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(ts(13f));
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setTextColor(on ? 0xFFFFFFFF : C_TEXT3);
        if (on) label.setTypeface(null, Typeface.BOLD);
        col.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View rule = new View(this);
        rule.setBackgroundColor(on ? C_ACCENT : 0x00000000);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dp(16), dp(2));
        rp.topMargin = dp(6);
        col.addView(rule, rp);

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        p.rightMargin = dp(15);
        col.setLayoutParams(p);
        return col;
    }

    /** 分类标签的按下反馈：整块轻微提亮（无边框，不跟频道 chip 抢形态） */
    private Drawable tabBg() {
        StateListDrawable s = new StateListDrawable();
        if (tv) s.addState(new int[]{android.R.attr.state_focused},
                ringOn(makeBg(0x22FFFFFF, 0, 6), 6));
        s.addState(new int[]{android.R.attr.state_pressed}, makeBg(0x14FFFFFF, 0, 6));
        s.addState(new int[]{}, makeBg(0x00000000, 0, 6));
        return s;
    }

    // ---------------------------- 铺满 ----------------------------

    /** 从 assets 读出铺满脚本（构建时由 windows/ui/fill.js 复制过来） */
    private void loadFillScript() {
        try {
            InputStream is = getAssets().open("fill.js");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            fillJs = new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            fillJs = "";
        }
    }

    /** 去掉 evaluateJavascript 回传值的 JSON 引号 */
    private static String plain(String v) {
        if (v == null) return "";
        v = v.trim();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length() - 1);
        return v;
    }

    /**
     * 按当前状态立刻刷一次铺满，并把返回值收回来。
     * 返回 'on' / 'off' 表示已经到位，可以停掉轮询；'no-video' 说明播放器还没出来，等下一轮。
     */
    private void refreshFill() {
        if (web == null || fillJs.length() == 0) return;
        final int gen = feedSeq;   // 记下出发时的代际，回调回来先验一验
        String call = String.format(FILL_CALL_JS, fillEnabled ? "true" : "false");
        web.evaluateJavascript(fillJs + call, new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (gen != feedSeq) return;   // 这一轮是上一台/上一页的，丢弃
                String r = plain(v);
                if ("on".equals(r) || "off".equals(r)) {
                    fillFailed = false;
                    stopFillWatch();
                    /*
                     * 铺满到位 ≠ 画面就位。铺满只说明样式算出来了，站点这时常常还在放它
                     * 自己的灰色加载页；此刻掀遮罩，露出来的就是那张原页面。
                     * 所以交给「起播看护」，等视频真跑起来再掀。
                     */
                    if ("on".equals(r)) startPlayWatch();
                    else revealStage();
                }
            }
        });
    }

    private void startFillWatch() {
        ui.removeCallbacks(fillWatchTask);
        fillSeq++;
        fillTries = 0;
        if (web == null || !fillEnabled || fillJs.length() == 0) return;
        ui.postDelayed(fillWatchTask, 250);
    }

    private void stopFillWatch() {
        ui.removeCallbacks(fillWatchTask);
    }

    private void fillTick() {
        if (web == null || !fillEnabled || fillJs.length() == 0) return;
        refreshFill();
        if (++fillTries < 20) ui.postDelayed(fillWatchTask, 900);
        else {
            // 试了约 18 秒还是没铺上：留日志（界面里已没有开关可显示状态了）
            fillFailed = true;
            revealStage(); // 铺不上也得让人看见画面，不能一直黑着
            android.util.Log.i("ysptv", "fill: 重试到上限，仍没找到视频");
        }
    }
    /** 单色按钮背景，按下时统一变亮一档 */
    private Drawable flatBg(int fill, int stroke) {
        StateListDrawable s = new StateListDrawable();
        if (tv) s.addState(new int[]{android.R.attr.state_focused},
                ringOn(makeBg(focusFill(fill), stroke, R_BTN), R_BTN));
        s.addState(new int[]{android.R.attr.state_pressed}, makeBg(C_CHIP_HI, stroke, R_BTN));
        s.addState(new int[]{}, makeBg(fill, stroke, R_BTN));
        return s;
    }

    /* ==================================================================
     *  原生播放层：取流器 + 系统播放器
     *
     *  这一层只做一件事 —— 把「画面」从 WebView 里搬出来。搬的理由是速度：
     *  WebView 里那套播放器每次换台都要重下约 3MB 的播放器 SDK、初始化 WASM，
     *  再按 1080P 缓冲三个分片（≈6MB）才肯出第一帧；而系统播放器拿到 m3u8
     *  就能直接起播，且地址一旦预取好，换台只剩一次 setDataSource 的时间。
     *
     *  流地址由站点自己签发 —— 我们只从它自己的响应里读结果，不复刻签名，
     *  详见 STREAM_HOOK_JS。任何一步失败都落回 WebView 播放（nativeOk=false）。
     * ================================================================== */

    /** 建原生画面层。常驻、alpha 0 —— 已布局所以 TextureView 拿得到 surface，
     *  但不可见，底下 WebView 照旧露着（这一层同时就是「回落」时的画面） */
    private void buildNativePlayer() {
        videoView = new TextureView(this);
        videoView.setAlpha(0f);
        /*
         * 千万不要给它设 background —— TextureView 明确不支持 background drawable，
         * setBackgroundColor 会直接抛 UnsupportedOperationException 把 Activity 打死
         * （真机上已经踩过一次）。
         *
         * 也不用担心「没画面时是空的」：它未就绪时本来就是透明的，
         * 露出来的正是下面 WebView 的那一路画面 —— 这恰好就是回落时要的效果。
         * 只有等原生真出画（nativeReveal）才把 alpha 抬起来。
         */
        videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                attachSurfaceIfWaiting();
            }
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                layoutVideo();
            }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
    }

    /** mp 已就绪、但当时 surface 还没算出来 —— 补上 */
    private void attachSurfaceIfWaiting() {
        if (mp == null || videoView == null || !videoView.isAvailable()) return;
        if (mpSurface != null) return;
        try {
            mpSurface = new Surface(videoView.getSurfaceTexture());
            mp.setSurface(mpSurface);
        } catch (Throwable ignored) {
        }
    }

    /** 按视频实际宽高比做 letterbox（播放区的屏幕比例未必正好是 16:9） */
    private void layoutVideo() {
        if (videoView == null) return;
        int w = videoView.getWidth(), h = videoView.getHeight();
        int vw = 0, vh = 0;
        try {
            if (mp != null) { vw = mp.getVideoWidth(); vh = mp.getVideoHeight(); }
        } catch (Throwable ignored) {
        }
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) {
            videoView.setTransform(new Matrix());
            return;
        }
        float s = Math.min((float) w / vw, (float) h / vh);
        Matrix m = new Matrix();
        m.setScale(s * vw / w, s * vh / h, w / 2f, h / 2f);
        videoView.setTransform(m);
    }

    // ---------------------------- 取流器 ----------------------------

    /**
     * 屏幕此刻是不是正被投屏 / 录制。
     *
     * 这个判断必须做，否则会出现一种很迷惑的故障：**手机上换台明明成功了，
     * 投屏出去的画面却一直停在上一台** —— 看起来就是「切台不成功」。
     *
     * 原因是投屏（vivo 投屏、系统投屏、部分录屏）走的是 MediaProjection 抓屏合成，
     * 不少机型在合成镜像时会把「视频叠加层」单独处理，镜像里只剩一帧静止画面。
     * 这种平台侧的差异没法从应用里纠正，所以检测到投屏就主动退回 WebView 播放 ——
     * 网页内容是普通 View 层，投屏一定正常；慢一点，但看得见。
     */
    private boolean isScreenMirroring() {
        /*
         * ① 先反射问系统「现在有没有活跃的屏幕捕获」。
         *
         * MediaProjectionManager.getActiveProjectionInfo() 是最直接的答案，但它是
         * @SystemApi —— 公开的 android.jar 里没有它，直接调用编译就过不去，只能反射。
         * 拿不到（厂商裁剪、或被非 SDK 接口限制拦下）就往下走。
         */
        try {
            android.media.projection.MediaProjectionManager mpm =
                    (android.media.projection.MediaProjectionManager)
                            getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm != null) {
                java.lang.reflect.Method m = android.media.projection.MediaProjectionManager.class
                        .getMethod("getActiveProjectionInfo");
                Object info = m.invoke(mpm);
                if (info != null) return true;
            }
        } catch (Throwable ignored) {
        }

        /*
         * ② 再找「系统里多出来的虚拟屏」。
         *
         * ⚠️ 这一条只是兜底：投屏/录屏挂出的虚拟屏通常是 FLAG_PRIVATE 且属于对方进程
         * （vivo 投屏是「vivomirrorscreen」、owner 是 com.vivo.pcsuite），
         * **普通应用在 getDisplays() 里根本看不到它** —— 所以别指望这条能兜住，
         * 真正管用的是 ① 的反射，以及给用户留的手动开关（长按顶栏刷新）。
         */
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                android.view.Display[] ds = dm.getDisplays();
                for (int i = 0; i < ds.length; i++) {
                    android.view.Display d = ds[i];
                    if (d.getDisplayId() != android.view.Display.DEFAULT_DISPLAY
                            && (d.getFlags() & android.view.Display.FLAG_PRESENTATION) != 0
                            && (d.getFlags() & 0x00000004 /* FLAG_PRIVATE */) == 0) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 投屏是在使用中随时开/关的，所以用显示变化监听实时跟一下：
     * 一旦投屏开始而且原生画面正在出，就立刻退回网页播放（反方向不用管 ——
     * 下次换台自然会重新判定）。
     */
    private android.hardware.display.DisplayManager displayMgr;
    private final android.hardware.display.DisplayManager.DisplayListener displayListener =
            new android.hardware.display.DisplayManager.DisplayListener() {
                public void onDisplayAdded(int id) { onDisplaysChanged(); }
                public void onDisplayRemoved(int id) { onDisplaysChanged(); }
                public void onDisplayChanged(int id) { onDisplaysChanged(); }
            };

    private void onDisplaysChanged() {
        ui.post(new Runnable() {
            public void run() {
                if (!mpLive) return;
                if (isScreenMirroring()) {
                    android.util.Log.i("ysptv", "投屏开始：原生画面让位，退回网页播放");
                    fallbackToWeb(currentPid);
                }
            }
        });
    }

    /** 建隐藏取流器。它不出画面、不出声，只为让站点自己算好一次签名 */
    private void buildFetchWeb() {
        fetchWeb = new WebView(this);
        /*
         * 它必须真的挂在视图树里、并且有尺寸 —— 未 attach 或 0 尺寸的 WebView，
         * 系统的定时器与渲染会被掐掉，站点播放器很可能因此走不到取流那一步。
         * 所以给它一块和播放区一样大的位子，再用 INVISIBLE 藏起来：
         * 已布局（有正常视口，页面按 PC 版渲染）、不绘制、也不吃触摸事件。
         */
        fetchWeb.setVisibility(View.INVISIBLE);
        WebSettings s = fetchWeb.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(DESKTOP_UA);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);   // 缓存留一份，下次取流快得多
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        try {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        } catch (Throwable ignored) {
        }
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        try {
            cm.setAcceptThirdPartyCookies(fetchWeb, true);
        } catch (Throwable ignored) {
        }

        fetchWeb.addJavascriptInterface(new StreamBridge(), "yspBridge");

        fetchWeb.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                view.evaluateJavascript(STREAM_HOOK_JS, null);
            }
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(STREAM_HOOK_JS, null);
                view.evaluateJavascript(MUTE_ON_JS, null);
                // 取到流就够了：让这台页面里的 video 别真去播，省下整路的带宽
                view.evaluateJavascript(VIDEO_YIELD_JS, null);
            }
        });
        fetchWeb.setWebChromeClient(new WebChromeClient());

        if (stage != null) {
            stage.addView(fetchWeb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    /** 站点取流结果的接收口（JS 侧是 window.yspBridge.onStream） */
    private class StreamBridge {
        @JavascriptInterface
        public void onStream(final String pid, final String url, final String defn, final String via) {
            ui.post(new Runnable() {
                public void run() { acceptStream(pid, url, defn, via); }
            });
        }

        /** 站点明说这台不给看（VIP 专享 / 无信号）。见 STREAM_HOOK_JS 里那段的说明 */
        @JavascriptInterface
        public void onBlocked(final String pid, final String kind) {
            ui.post(new Runnable() {
                public void run() { onStreamBlocked(pid, kind); }
            });
        }

        /** 页面里的播放器真的推出画面了。见 PLAY_EVENT_JS */
        @JavascriptInterface
        public void onPlay(final String pid) {
            ui.post(new Runnable() {
                public void run() { onVideoPlaying(pid); }
            });
        }
    }

    /**
     * 站点明说这台不给看。
     *
     * 为什么要单独一条路：央视频有一批频道是**会员专享**，页面加载完压根不发
     * get_live_info，播放区只留一个巨大的「▶」。
     * 没有这段的话，用户看到的是「切台没成功」：遮罩白等满超时才撤，撤出来是个
     * 一动不动的 ▶，而且切到下一个 VIP 台又是同一个 ▶ —— 台名变了、画面没变，
     * 读起来就是「停在上一台不变」。
     *
     * 所以一收到这个信号就立刻收工：停掉所有「等起播」的看护（它们等的东西不会来了），
     * 把遮罩换成一句人话，停掉转圈。**遮罩不撤** —— 它本来就是我们的干净面板，
     * 比底下那个 ▶ 强得多；用户想看的话点一下遮罩就收（见 buildLoadMask）。
     */
    private void onStreamBlocked(String pid, String kind) {
        if (pid == null || !pid.equals(currentPid)) return;   // 已经换台了，这条作废
        if (mpLive) return;                                   // 原生已经出画，页面这句话不作数
        if (cachedStream(pid) != null) return;                // 其实有流，只是文案误判
        blockReason = kind == null ? "off" : kind;

        ui.removeCallbacks(playWatchTask);     // 等不来的东西，不用再等了
        ui.removeCallbacks(revealGuardTask);   // 硬兜底同理：别再掀遮罩露出那个 ▶
        ui.removeCallbacks(hideMaskTask);
        android.util.Log.w("ysptv", "stream: 站点拒播 pid=" + pid + " 原因=" + blockReason);
        showBlockedMask();
    }

    /**
     * 页面里的视频真的在跑了（事件驱动，见 PLAY_EVENT_JS）。
     *
     * 这是撤遮罩的**主路径**：比原来的「600ms 轮询 + 连中两次」快 1 s 以上。
     * 判据在 JS 侧已经卡到「readyState>=3 且时间轴真的在走」，所以这里直接撤。
     * 轮询（playWatchTask）继续留着当兜底 —— 万一某版站点把 video 事件全拦了。
     */
    private void onVideoPlaying(String pid) {
        if (pid == null || pid.length() == 0) return;
        if (!pid.equals(currentPid)) return;   // 旧 iframe / 上一台，作废
        if (!maskShown) return;                // 已经撤过了
        if (mpLive) return;                    // 原生已在放，页面这句不算
        android.util.Log.i("ysptv", "reveal: 页面视频已起播 pid=" + pid
                + " 换台至今 " + (System.currentTimeMillis() - playT0) + "ms（事件驱动）");
        ui.removeCallbacks(playWatchTask);     // 主路径已到，轮询不必再等
        revealStage();
    }

    /** 把「正在接入」的遮罩改成一句能读懂的话（改文字、停转圈，格式不变） */
    private void showBlockedMask() {
        if (loadMask == null) return;
        if (!maskShown) fadeMask(true);
        boolean vip = "vip".equals(blockReason);
        if (loadSub != null) loadSub.setText(vip ? "VIP ONLY" : "NO SIGNAL");
        if (loadHint != null) {
            loadHint.setText(vip
                    ? "该频道为央视频 VIP 专享，登录会员账号后即可观看"
                    : "该频道当前没有直播信号，换一个台试试");
        }
        if (loadRing != null) loadRing.setVisibility(View.GONE);
    }

    /** 收到一路流：入缓存，并推进取流队列 */
    private void acceptStream(String pid, String url, String defn, String via) {
        if (pid == null || url == null || url.length() == 0) return;
        streamCache.put(pid, url);
        streamAt.put(pid, Long.valueOf(System.currentTimeMillis()));
        android.util.Log.i("ysptv", "stream: pid=" + pid + " defn=" + defn
                + " via=" + via + " len=" + url.length());
        if (pid.equals(fetchBusyPid)) finishFetch();

        /*
         * 两条路在赛跑，谁先出画用谁：
         *
         *   主 WebView 那边要下完约 3MB 的播放器 SDK、初始化 WASM、再缓冲几个
         *   分片才肯出第一帧；取流器这边只是一次接口调用 —— 所以冷启动首台、
         *   或换到一个还没预取过的台时，取流器常常反而先到。
         *
         * 判据是「遮罩还盖着」：那说明 WebView 那条路确实还没出画，此刻让原生
         * 抢先起播是净赚。一旦遮罩已经掀了（页面已经在播），就什么都不做 ——
         * 把已经在放的 WebView 换成还要重新起播的原生，反而是往后退一步。
         */
        if (nativeOk && !mpLive && pid.equals(currentPid) && maskUp()
                && !pid.equals(mpPid)          // 同一台试过就不再试（失败重试由 nativeFails 统一管）
                && !isScreenMirroring()) {     // 投屏中别用原生画面，否则镜像端会卡住不动
            nativeSetSource(pid, url);
        }
    }

    /** 过渡遮罩此刻是否还盖着（= WebView 那条路还没出画） */
    private boolean maskUp() {
        return maskShown;
    }

    /** 排一个取流任务（同一台只取一次） */
    private void fetchStream(String pid, boolean urgent) {
        if (!nativeOk || pid == null || pid.length() == 0) return;
        /*
         * 当前台不用取流器管 —— 主 WebView 正在加载它，装的是同一个钩子，
         * 截到流之后会自己把它交给原生（见 acceptStream）。这也是为什么
         * 冷启动和「换到没预取过的台」都不算慢：那条路只用一次接口调用的时间。
         */
        if (pid.equals(currentPid)) return;
        if (cachedStream(pid) != null) return;
        if (streamFetched.containsKey(pid)) return;
        if (fetchQueue.contains(pid)) return;
        if (urgent) fetchQueue.add(0, pid); else fetchQueue.add(pid);
        pumpFetch();
    }

    /** 取流队列的泵：一次只让一个页面在跑，取完（或超时）再下一个 */
    private void pumpFetch() {
        if (fetchBusy || fetchQueue.isEmpty() || !nativeOk) return;
        if (!isFinishing() && fetchWeb == null) buildFetchWeb();
        if (fetchWeb == null) return;
        final String pid = fetchQueue.remove(0);
        if (cachedStream(pid) != null) { pumpFetch(); return; }
        fetchBusy = true;
        fetchBusyPid = pid;
        fetchPid = pid;
        streamFetched.put(pid, "");
        try {
            fetchWeb.loadUrl(HOME + pid);
        } catch (Throwable ignored) {
        }
        ui.removeCallbacks(fetchTimeoutTask);
        ui.postDelayed(fetchTimeoutTask, FETCH_TIMEOUT_MS);
    }

    /** 一次取流最多给多久。超时就当这次没取到（页面慢或接口变了），别堵住队列 */
    private static final long FETCH_TIMEOUT_MS = 15000;

    private final Runnable fetchTimeoutTask = new Runnable() {
        public void run() {
            android.util.Log.i("ysptv", "stream: 取流超时 pid=" + fetchBusyPid);
            finishFetch();
        }
    };

    /** 取流收尾：把取流器清干净（about:blank 立刻掐断后续分片下载），再排下一个 */
    private void finishFetch() {
        ui.removeCallbacks(fetchTimeoutTask);
        fetchBusy = false;
        fetchBusyPid = "";
        if (fetchWeb != null) {
            try {
                fetchWeb.loadUrl("about:blank");
            } catch (Throwable ignored) {
            }
        }
        ui.postDelayed(new Runnable() {
            public void run() { pumpFetch(); }
        }, 600);
    }

    /** 预取「上一台 / 下一台」。换台时的秒开全靠这一步提前把地址备好 */
    private void prefetchAround(String pid) {
        if (!nativeOk || groups.isEmpty()) return;
        List<Ch> l = groups.get(groupIndex).list;
        int idx = indexOfPid(l, pid);
        if (idx < 0) return;
        fetchStream(l.get((idx + 1) % l.size()).pid, true);
        fetchStream(l.get((idx - 1 + l.size()) % l.size()).pid, true);
    }

    private int indexOfPid(List<Ch> l, String pid) {
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).pid.equals(pid)) return i;
        }
        return -1;
    }

    /** 缓存里的流地址（带寿命检查；过期即清，免得拿一个失效地址去播） */
    private String cachedStream(String pid) {
        if (pid == null) return null;
        String u = streamCache.get(pid);
        if (u == null || u.length() == 0) return null;
        Long t = streamAt.get(pid);
        if (t == null || System.currentTimeMillis() - t.longValue() > STREAM_TTL_MS) {
            streamCache.remove(pid);
            streamAt.remove(pid);
            streamFetched.remove(pid);
            return null;
        }
        return u;
    }

    // ---------------------------- 原生起播 ----------------------------

    /** 拿一个已签好的地址走原生播放 */
    private void nativeSetSource(final String pid, String url) {
        stopNative();
        if (url == null || url.length() == 0) { nativeFailed(pid, "no-url"); return; }
        final int gen = ++mpGen;
        mpPid = pid;
        mpT0 = System.currentTimeMillis();
        android.util.Log.i("ysptv", "native: 起播 pid=" + pid + " len=" + url.length());
        try {
            mp = new MediaPlayer();
            try {
                mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
            } catch (Throwable ignored) {
            }
            mp.setDataSource(this, Uri.parse(url));
            if (videoView != null && videoView.isAvailable()) {
                mpSurface = new Surface(videoView.getSurfaceTexture());
                mp.setSurface(mpSurface);
            }
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer m) {
                    if (gen != mpGen) return;
                    try {
                        m.setVolume(1f, 1f);
                        m.start();
                    } catch (Throwable ignored) {
                    }
                }
            });
            mp.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                public boolean onInfo(MediaPlayer m, int what, int extra) {
                    if (gen != mpGen) return false;
                    if (what == 3 /* MEDIA_INFO_VIDEO_RENDERING_START */) nativeReveal(gen);
                    return false;
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer m, int what, int extra) {
                    if (gen != mpGen) return true;
                    nativeFailed(pid, "mp" + what + "/" + extra);
                    return true;
                }
            });
            mp.setVolume(0f, 0f);   // 起播前先哑着，跟切台期间的整体静音保持一致
            mp.prepareAsync();
            ui.removeCallbacks(mpWatchTask);
            ui.postDelayed(mpWatchTask, 400);
        } catch (Throwable t) {
            nativeFailed(pid, "ex:" + t.getClass().getSimpleName());
        }
    }

    /**
     * 原生起播看护。
     *
     * 等两条中任一条先到：`MEDIA_INFO_VIDEO_RENDERING_START`（最准，但个别机型不发）
     * 或「确实在播 + 已解出视频尺寸」。都没等到、且超过 mpReadyMs()，就判失败回落。
     */
    private final Runnable mpWatchTask = new Runnable() {
        public void run() {
            if (mpLive) return;
            if (mp == null) { nativeFailed(mpPid, "gone"); return; }
            int vw = 0, vh = 0;
            boolean playing = false;
            try {
                vw = mp.getVideoWidth();
                vh = mp.getVideoHeight();
                playing = mp.isPlaying();
            } catch (Throwable ignored) {
            }
            if (playing && vw > 0 && vh > 0) { nativeReveal(mpGen); return; }
            if (System.currentTimeMillis() - mpT0 < mpReadyMs()) {
                ui.postDelayed(mpWatchTask, 400);
                return;
            }
            nativeFailed(mpPid, "timeout");
        }
    };

    /** 原生真的出画面了：亮出画面层、停掉页面那路 video、掀遮罩 */
    private void nativeReveal(int gen) {
        if (gen != mpGen || mpLive) return;
        mpLive = true;
        ui.removeCallbacks(mpWatchTask);
        /*
         * 画面已经是原生的了，WebView 那条路的看护就没必要再跑：
         * 它们最后都会去调 revealStage，虽然遮罩已经撤了、多做一次没危害，
         * 但会让日志里的「换台至今」出现好几个来源相同的值，容易误判。
         */
        ui.removeCallbacks(playWatchTask);
        ui.removeCallbacks(revealGuardTask);
        android.util.Log.i("ysptv", "native: 出画 pid=" + mpPid + " 用时 "
                + (System.currentTimeMillis() - mpT0) + "ms  换台至今 "
                + (System.currentTimeMillis() - playT0) + "ms");
        layoutVideo();
        if (videoView != null) {
            videoView.animate().cancel();
            videoView.animate().alpha(1f).setDuration(160).start();
        }
        setWebMuted(true);   // 声音归原生，页面那一路必须保持静着，否则会重音
        webVideoYield();     // 页面那路 video 可以停了（省下同一路流的带宽）
        revealStage();       // 沿用现有掀遮罩路径（含兜底补铺满）
    }

    /** 停并释放原生播放器；画面层退回不可见（底下的 WebView 立刻露出来） */
    private void stopNative() {
        mpLive = false;
        ui.removeCallbacks(mpWatchTask);
        if (mp != null) {
            try { mp.setSurface(null); } catch (Throwable ignored) {}
            try { mp.reset(); } catch (Throwable ignored) {}
            try { mp.release(); } catch (Throwable ignored) {}
            mp = null;
        }
        if (mpSurface != null) {
            try { mpSurface.release(); } catch (Throwable ignored) {}
            mpSurface = null;
        }
        if (videoView != null) {
            videoView.animate().cancel();
            videoView.setAlpha(0f);
        }
    }

    /** 原生这条路走不通：退回 WebView 播放（页面已在播就直接掀遮罩，否则重新导航） */
    private void nativeFailed(String pid, String why) {
        android.util.Log.w("ysptv", "native: 失败(" + why + ") pid=" + pid);
        stopNative();
        nativeFails++;
        if (nativeFails >= NATIVE_FAIL_LIMIT) {
            nativeOk = false;   // 这台机器不吃系统 HLS，之后一律走 WebView 播放
            android.util.Log.w("ysptv", "native: 连续失败 " + nativeFails + " 次，关闭原生通道");
        }
        if (pid != null && pid.equals(currentPid)) fallbackToWeb(pid);
    }

    private void fallbackToWeb(String pid) {
        if (web == null) return;
        webVideoReclaim();   // 把那次「礼让」撤回，页面播放自己接着来
        if (!pid.equals(webPid)) {
            webPid = pid;
            feedSeq++;
            ui.removeCallbacks(playWatchTask);
            playTries = 0;
            playHits = 0;
            web.loadUrl(HOME + pid);
        }
        ui.removeCallbacks(revealGuardTask);
        ui.postDelayed(revealGuardTask, revealGuardMs());
        startPlayWatch();
    }

    /** 用户操作完页面（登录）后，把画面交回原生（只有缓存里有地址才值得做） */
    private void resumeNativeIfPossible() {
        nativeSuspended = false;
        if (!nativeOk || mpLive) return;
        String u = cachedStream(currentPid);
        if (u == null) return;
        nativeSetSource(currentPid, u);
    }

    // --------- 原生出画面时，页面里那路 video 的「礼让」与「收回」 ---------

    private int yieldTries = 0;

    private void webVideoYield() {
        if (web == null || yieldScheduled) return;
        yieldScheduled = true;
        yieldTries = 0;
        ui.post(yieldTask);
    }

    /** 会重试几次：原生出画面那一刻，页面里的 video 可能还没被创建出来 */
    private final Runnable yieldTask = new Runnable() {
        public void run() {
            if (!mpLive || web == null) { yieldScheduled = false; return; }
            try {
                web.evaluateJavascript(VIDEO_YIELD_JS, null);
            } catch (Throwable ignored) {
            }
            if (++yieldTries < 4) ui.postDelayed(this, 900);
            else yieldScheduled = false;
        }
    };

    private void webVideoReclaim() {
        yieldScheduled = false;
        ui.removeCallbacks(yieldTask);
        if (web == null) return;
        try {
            web.evaluateJavascript(VIDEO_RECLAIM_JS, null);
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------- WebView ----------------------------

    private void buildWebView() {
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        if (tv) {
            // 电视端让 WebView 进焦点链：方向键按「下」从频道条进入网页，
            // 就能用遥控器操作页面里的控件（登录、播放条）。手机端保持原样。
            web.setFocusable(true);
            web.setFocusableInTouchMode(true);
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(DESKTOP_UA);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setAllowFileAccess(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        try {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        } catch (Throwable ignored) {
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        try {
            cm.setAcceptThirdPartyCookies(web, true);
        } catch (Throwable ignored) {
        }

        // 主页面也要装取流钩子：它加载当前台时截到的那路流会进缓存，
        // 于是「下次再回到这台」就成了秒开。桥对象与取流器共用一套。
        web.addJavascriptInterface(new StreamBridge(), "yspBridge");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url != null && url.contains("yangshipin.cn")) return false;
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Throwable ignored) {
                    }
                    return true;
                }
                return true;
            }

            /**
             * 掐掉站点那些「跟看直播无关」的资源。
             *
             * 电视端实测：一次页面加载要下并解析约 3 MB 的 JS/CSS，其中一大块是
             * 埋点 SDK、调试台、VR 模块 —— 电视那颗 SoC 光解析这些就要一两秒，
             * 而且埋点还会在切台过程中撒出几十个 /kvcollect 请求（每个 200~900 ms），
             * 和真正要紧的鉴权 / 取流请求抢连接。
             *
             * 处理方式是「给个空壳」而不是直接掐断：脚本被换掉但页面代码仍然会去
             * 找 `window.qt` / `THREE` 时不会抛异常，行为退化成「埋点什么也没上报」，
             * 而播放链路完全不碰这些全局量。万一哪天站点改版导致播放异常，
             * 把这个方法整个删掉即可恢复原状。
             */
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest req) {
                try {
                    String u = req.getUrl() == null ? "" : req.getUrl().toString();
                    String stub = blockedStub(u);
                    if (stub == null) return null;
                    if (blockLog < 12) {
                        blockLog++;
                        android.util.Log.i("ysptv", "block: " + shortUrl(u));
                    }
                    return new android.webkit.WebResourceResponse(
                            "application/javascript", "UTF-8",
                            new java.io.ByteArrayInputStream(stub.getBytes("UTF-8")));
                } catch (Throwable ignored) {
                    return null;
                }
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                /*
                 * 站点是「先画原始 PC 页面、再被我们改造」的。导航一开始就把 WebView 藏起来，
                 * 否则在铺满生效之前会先闪一下带导航栏、侧栏的原始页面 —— 这就是
                 * 「加载之前会显示原来的网页」。配合 showMask，这段时间用户看到的是我们的
                 * 「央」字过渡页，而不是站点原貌。
                 * 只认主文档：播放器 iframe 也在同一个 WebView 里加载，不能跟着它把画面藏了。
                 */
                if (!isMainDoc(url)) return;
                softArmed = false;                              // 文档在重载，__vue__ 还没建起来
                view.evaluateJavascript(STREAM_HOOK_JS, null);   // 尽早装钩子，抢在播放器发请求之前
                view.evaluateJavascript(PLAY_EVENT_JS, null);    // 起播事件监听，抢在播放器出画面之前
                view.setAlpha(0f);
                ui.removeCallbacks(revealGuardTask);
                ui.postDelayed(revealGuardTask, revealGuardMs());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                bar.setVisibility(View.GONE);
                view.evaluateJavascript(STREAM_HOOK_JS, null);   // onPageStarted 那次可能早于 document，这里再补一次
                view.evaluateJavascript(PLAY_EVENT_JS, null);    // 同上，起播监听也补一次
                view.evaluateJavascript(CALM_JS, null);    // 压掉触碰时冒出的灰色渐变
                view.evaluateJavascript(MUTE_ON_JS, null);  // 新文档重新装静音钩子
                view.evaluateJavascript(AGREE_GUARD_JS, null); // 重新装「没勾协议」的提示守卫
                startFillWatch();                           // 新文档重新铺满（播放器可能还没出来，会重试）
                if (isMainDoc(url)) softArmed = true;       // 站点 SPA 起来了，之后换台可以走软切
                /*
                 * 不在这里收遮罩。页面加载完 ≠ 画面就位 —— 铺满通常还要再等一两秒，
                 * 中间那段空档露出来的正是站点的原始页面。改成铺满生效后再由 refreshFill
                 * 收（见 revealStage）；铺满本来就关着、或脚本没读出来，才在这里收。
                 */
                if (isMainDoc(url) && (!fillEnabled || fillJs == null || fillJs.length() == 0)) {
                    revealStage();
                }
                refreshLoginState();                        // 新页面同样要认出登录态
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                bar.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
                bar.setProgress(p);
                if (p >= 100) {
                    /*
                     * 进度到 100 只说明「页面下载完了」，播放器往往还没渲染出来。
                     * 这里不再收遮罩，只补一次铺满 —— 掀遮罩的时机在 refreshFill 拿到 'on' 之后。
                     */
                    refreshFill();
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customCb = callback;
                applyChromeMode(); // 站点全屏画面要占满，先把「竖屏收 16:9」的限制关掉
                stage.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                hideChrome(true);
                syncFsBar();   // 页面内全屏时也要能换台
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                stage.removeView(customView);
                customView = null;
                applyChromeMode();
                web.setVisibility(View.VISIBLE);
                hideMaskSoon(250);
                if (switching) {
                    // 换台/刷新会引起页面导航，页面内的 HTML5 全屏必然被丢掉。
                    // 这不是用户想退全屏 —— 转成应用级全屏接着播，别把工具条放回来。
                    appFullscreen = true;
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                    hideChrome(true);
                } else {
                    hideChrome(appFullscreen);
                    // 同 setAppFullscreen：电视锁横屏，别把方向交还系统
                    setRequestedOrientation(tv
                            ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                }
                syncFsBar();
                if (customCb != null) {
                    customCb.onCustomViewHidden();
                    customCb = null;
                }
            }
        });
    }

    private void play(String pid, String name) {
        if (pid == null || pid.length() == 0) return;
        playT0 = System.currentTimeMillis();   // 从这一刻起量「多久出画」
        currentPid = pid;
        currentName = name == null ? "" : name;
        sp.edit().putString("lastPid", pid).putString("lastName", currentName).apply();
        if (brand != null) {
            brand.setText(currentName.length() > 0 ? currentName : APP_NAME);
        }
        if (loginMode) setLoginMode(false);   // 换台就退出登录面板的撑满状态，别把布局留在里头
        setWebMuted(true);          // 先按住声音，别让旧台继续响
        showMask(currentName);      // 盖上过渡遮罩
        web.setAlpha(0f);           // 画面就位前先别露脸 —— 否则会闪一下站点的原始页面
        beginSwitch();              // 导航期间掉全屏不算用户退全屏（见 onHideCustomView）
        stopFillWatch();            // 旧页面不用再铺了，新文档 onPageFinished 会重新来
        /*
         * 换台 = 换一路信号：代际号 +1，把所有「在飞」的异步回调一次性作废。
         *
         * 尤其是上一台的起播探测 —— 旧页面的视频这时多半还在播，它返回的 'playing'
         * 会替新台把遮罩掀掉，而新台还没加载完，露出来的就是原始网页。
         * 光靠 stopFillWatch 拦不住它，那是另一个任务队列。
         */
        feedSeq++;
        ui.removeCallbacks(playWatchTask);
        playTries = 0;
        playHits = 0;

        /*
         * 先把上一路原生彻底停掉，并把代际号 +1 作废在飞的起播回调 ——
         * 否则上一台的 onPrepared / 渲染回调会把新台的遮罩提前掀开。
         */
        stopNative();
        mpGen++;
        nativeSuspended = false;

        /*
         * 速度分两条路：
         *
         *   有缓存 —— 「秒开」路径。地址是后台预取好的（见 prefetchAround），
         *             原生直接起播；主页面照旧在后台加载（登录态和兜底都靠它），
         *             但它加载得多慢都不影响画面 —— 用户看到的是原生那一层。
         *   没缓存 —— 现状路径。页面自己加载、自己播，顺手把它截到的流存进
         *             缓存；下次再回到这台就走上面那条。
         *
         * 两条路都必须让主页面 loadUrl 这一次：它是登录入口，也是原生失败时的兜底。
         */
        webPid = pid;
        /*
         * 电视端优先走「软切台」：页面不重载，只让站点把播放组件重建一遍。
         *
         * 硬重载一次要下并解析约 3 MB 的 JS/CSS，电视那颗 SoC 光这项就 4 秒多，
         * 而我们只是想换个 pid —— 这份钱不该付（软切实测省 3~6 秒，见 softSwitchJs）。
         * 软切不可用（页面还没加载完、或站点改版拿不到 router）时回退成 loadUrl。
         */
        boolean softReload = !softSwitch(pid);
        if (softReload) web.loadUrl(HOME + pid);
        ui.removeCallbacks(revealGuardTask);
        ui.postDelayed(revealGuardTask, revealGuardMs());   // 最长藏这么久，别让画面永远黑着

        String cached = isScreenMirroring() ? null : cachedStream(pid);
        android.util.Log.i("ysptv", "play: pid=" + pid + " name=" + currentName
                + " 缓存=" + (cached != null ? "命中" : "无")
                + " nativeOk=" + nativeOk
                + " 切法=" + (softReload ? "重载" : "软切")
                + (cached == null && isScreenMirroring() ? " 投屏中→走网页" : ""));
        if (nativeOk && cached != null) nativeSetSource(pid, cached);

        prefetchAround(pid);        // 后台把上一台 / 下一台的地址先取好
        if (fsName != null) fsName.setText(currentName.length() > 0 ? currentName : APP_NAME);
        updateLoginBtn();           // 换到 VIP 台时按钮要变成「登录看VIP」
    }

    /**
     * 见 shouldInterceptRequest：需要被换成「空壳」的 URL → 空壳脚本内容；null = 放行。
     *
     * 只掐「看直播用不到」的：埋点上报、调试台、埋点 SDK、VR 模块。
     * 鉴权 / 取流 / 播放器 / HLS 这些一个都不碰 —— 掐错了画面就没了。
     */
    private int blockLog = 0;

    private static String blockedStub(String u) {
        if (u.indexOf("/kvcollect") >= 0) return "";                     // 埋点上报，切台时几十条
        if (u.indexOf("vconsole.min.js") >= 0)                           // 移动端调试台（280 KB）
            return "window.VConsole=function(){this.destroy=function(){};};";
        if (u.indexOf("qt_web.umd.js") >= 0)                             // 阿里 QuickTracking（181 KB）
            return "window.QTWeb=function(){return{setConfig:function(){},send:function(){},"
                    + "report:function(){},start:function(){},init:function(){}};};"
                    + "window.qt=window.qt||{};";
        if (u.indexOf("cctvh5-trace.min.js") >= 0)                       // 站点自己的埋点（105 KB）
            return "window.cctvh5Trace=window.cctvh5Trace||{send:function(){},trace:function(){}};";
        if (u.indexOf("three.js") >= 0)                                  // VR 播放器依赖（515 KB）
            return "window.THREE=window.THREE||{REVISION:'0'};";
        return null;
    }

    /** 日志里只留域名之后的部分，省得刷屏 */
    private static String shortUrl(String u) {
        int i = u.indexOf("://");
        if (i > 0) {
            int j = u.indexOf('/', i + 3);
            if (j > 0) u = u.substring(j);
        }
        int k = u.indexOf('?');
        if (k > 0) u = u.substring(0, k);
        return u.length() > 70 ? u.substring(0, 70) : u;
    }

    /**
     * 试试「软切台」。返回 true = 已发起（结果异步，失败会自动回退成 loadUrl）；
     * 返回 false = 这条路现在用不了，调用方直接 loadUrl。
     *
     * 只在电视端启用：手机端页面加载只要 0.65 s，省下来有限，不值得为此改动
     * 一条已经验证稳定的链路（手机端 1.5.1-tv 实测撤罩滞后 220 ms）。
     */
    private boolean softSwitch(final String pid) {
        if (!tv || !softArmed || web == null) return false;
        try {
            web.evaluateJavascript(softSwitchJs(pid), new android.webkit.ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    boolean ok = v != null && v.indexOf("ok") >= 0;
                    if (ok) {
                        android.util.Log.i("ysptv", "soft: 软切台 pid=" + pid + " (" + v + ")");
                        startFillWatch();   // 页面不重载，onPageFinished 不会来了，铺满得自己重新起步
                    } else {
                        android.util.Log.i("ysptv", "soft: 不可用 " + v + " → 回退重载");
                        softArmed = false;
                        if (web != null && pid.equals(currentPid)) web.loadUrl(HOME + pid);
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            android.util.Log.i("ysptv", "soft: 异常 " + t);
            return false;
        }
    }

    /**
     * 标记"正在导航（换台/刷新）"。页面跳转会丢掉 WebView 的 HTML5 全屏，
     * 全屏时这会触发 onHideCustomView —— 那不算用户要退全屏，别把工具条放回来。
     * 兜底：页面迟迟不回也要撤销标记，否则以后真按「退出全屏」会没反应。
     */
    private void beginSwitch() {
        switching = true;
        ui.removeCallbacks(switchGuardTask);
        ui.postDelayed(switchGuardTask, 25000);
    }

    // --------------------------- 切台过渡遮罩 ---------------------------

    /**
     * 换台时 WebView 要重新拉流，中间会黑一下。盖一层遮罩（字标 + 转圈 +
     * 电台名 + 提示语），等页面加载完再淡出，衔接自然一些。
     * 遮罩只盖播放区，顶部工具条与电台条仍可点，随时能再切台。
     */
    private void buildLoadMask() {
        loadMask = new FrameLayout(this);
        // 完全不透明。之前是 0xF5（96%），叠在站点那张偏白的原始页面上会透出一层灰雾 ——
        // 电视屏幕大、对比强，这层雾一眼就能看见，看着像「遮罩没盖住」。
        loadMask.setBackgroundColor(0xFF0B0E13);
        loadMask.setAlpha(0f);
        loadMask.setVisibility(View.GONE);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView logo = new TextView(this);
        // 取应用名的首字做字标（原来是「央」，跟着旧应用名走）——
        // 这是界面里唯一一处「品牌字」，必须跟桌面/横幅上的名字对得上。
        logo.setText(APP_NAME.substring(0, 1));
        logo.setTextColor(0xFFFFFFFF);
        logo.setTextSize(ts(21));
        logo.setTypeface(null, 1);
        logo.setGravity(Gravity.CENTER);
        GradientDrawable lb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{C_ACC_HI, C_ACC_LO});
        lb.setCornerRadius(dp(13));
        logo.setBackground(lb);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(50), dp(50));
        lp.bottomMargin = dp(13);
        col.addView(logo, lp);

        loadName = new TextView(this);
        loadName.setText("正在切换频道");
        loadName.setTextColor(C_TEXT);
        loadName.setTextSize(ts(17));
        /*
         * 电视上字号被整体放大 1.25 倍，像「CCTV-4 中文国际」「CCTV-16 奥林匹克」
         * 这类长台名单行会顶出可视区、尾巴被直接裁掉（不是省略号，是硬切）。
         * 所以电视端允许折成两行，并把宽度收到屏幕的 82% —— 折在哪一行才可控。
         * 手机端维持单行，那边本来就放得下。
         */
        loadName.setSingleLine(!tv);
        if (tv) {
            loadName.setMaxLines(2);
            loadName.setGravity(Gravity.CENTER);
            loadName.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.82f));
        }
        col.addView(loadName);

        /* 下面三块要能被 showMask / showBlockedMask 改（文案 + 转圈），所以留在字段上 */
        loadSub = new TextView(this);
        loadSub.setText(MASK_SUB);
        loadSub.setTextColor(C_TEXT3);
        loadSub.setTextSize(ts(10));
        try {
            loadSub.setLetterSpacing(0.22f);
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp2.topMargin = dp(4);
        sp2.bottomMargin = dp(15);
        col.addView(loadSub, sp2);

        loadRing = new ProgressBar(this);
        col.addView(loadRing, new LinearLayout.LayoutParams(dp(30), dp(30)));

        loadHint = new TextView(this);
        loadHint.setText(MASK_HINT);
        loadHint.setTextColor(C_TEXT3);
        loadHint.setTextSize(ts(11));
        loadHint.setGravity(Gravity.CENTER);
        if (tv) loadHint.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.82f));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(14);
        col.addView(loadHint, hp);

        /*
         * 遮罩点一下就能收掉。
         *
         * 出现「本站点不给你播」这类提示时，遮罩会一直停在屏幕上（见 showBlockedMask）——
         * 用户可能想自己戳一下页面里的按钮，或者就想看看底下到底什么样。
         * 没有这个手势的话，除了再切一个台就没别的出路了。
         */
        loadMask.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (maskShown) revealStage(); }
        });

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.CENTER;
        loadMask.addView(col, cp);
    }

    private final Runnable hideMaskTask = new Runnable() {
        public void run() {
            // 遮罩已经收干净了就到此为止 —— 原生与 WebView 两条路最后都会来收一次，
            // 走第二遍会把 switching 提前清掉（页面其实还在导航），也会白写一遍日志。
            if (!maskShown) return;
            /*
             * 声音归属要看谁在出画面：原生在播的时候由原生发声，页面那一路必须
             * 保持静音 —— 两边同时放开就是重音，而且两边不在同一时间轴上，听着像回声。
             */
            setWebMuted(mpLive);
            android.util.Log.i("ysptv", "reveal: 遮罩撤下 换台至今 "
                    + (System.currentTimeMillis() - playT0) + "ms 来源="
                    + (mpLive ? "原生" : "WebView"));
            fadeMask(false);
            switching = false;  // 新页面已经站稳，之后掉全屏才算用户操作
            showWeb();          // 兜底：无论从哪条路收遮罩，都顺手把 WebView 放出来
        }
    };

    /**
     * 掀遮罩、让 WebView 显形。
     *
     * 「加载之前会显示原来的网页」的根子：站点是「先画原始 PC 页面、再被我们改造」，
     * 而原来收遮罩的时机是「页面加载完」—— 那会儿铺满往往还没算出来，
     * 中间这段空档，用户看到的就是带导航栏、侧栏的原始页面。
     * 现在只有铺满真的生效（__yspFill 报 'on'）才走这里。
     */
    private void revealStage() {
        ui.removeCallbacks(revealGuardTask);
        /*
         * 已经收过了就直接走人。
         *
         * 起播看护有好几条链会跑到这里（原生一条、WebView 一条，WebView 那条在
         * 探测上限时还会再来一次），它们各自都会排一次「收遮罩」。第一条收完之后
         * 遮罩就没了，后面几条再走一遍只会把 switching 提前清掉、把铺满脚本重复注入。
         */
        if (!maskShown && (web == null || web.getAlpha() >= 1f)) return;
        /*
         * 掀遮罩之前，再铺一次。
         *
         * 走正常路径（视频真的在播）时这一下是多余的；但走兜底路径 —— 起播探测到上限、
         * 或者页面迟迟不回、revealGuard 强掀 —— 屏幕底下很可能还压着一张没改造过的原始
         * 页面，那正是「过渡期间露出网页」的来源。
         * 样式注入是异步的，所以下面把淡出往后多挪一点，给它一帧落地的时间。
         */
        if (web != null && fillEnabled && fillJs.length() > 0) {
            try {
                web.evaluateJavascript(fillJs + String.format(FILL_CALL_JS, "true"), null);
            } catch (Throwable ignored) {
            }
        }
        showWeb();
        hideMaskSoon(220);
    }

    /** 让 WebView 显形（加载期间它被设成全透明，见 play / onPageStarted） */
    private void showWeb() {
        if (web == null || web.getAlpha() >= 1f) return;
        web.animate().cancel();
        web.animate().alpha(1f).setDuration(220).start();
    }

    /**
     * 起播看护：铺满到位后再多等一步 —— 等视频真的有数据、真的解出了画面在走。
     * 站点从「铺满生效」到「画面出来」之间还有一段灰色加载页 + 一个大播放三角，
     * 那才是用户看到的原页面。
     */
    private int playTries = 0;

    /** 「探测到在播」已经连中几次。要连中两次才掀遮罩 */
    private int playHits = 0;

    /**
     * 最多探几轮（每轮 600ms）。电视拉流和解码都慢，额度给得比手机宽一截。
     *
     * 手机从 9 轮（≈5.4 s）放宽到 16 轮（≈9.6 s）：站点从「页面加载完」到
     * 「视频出第一帧」之间，播放区挂的是它自己的大「▶」。5.4 s 对冷启动、
     * 或者网慢的时候不够用 —— 一到点我们就掀遮罩，屏幕上就是那个 ▶，
     * 过两秒画面才出来，看起来像「切台先出个播放键再进播放」。
     * 宁可让遮罩多盖几秒（反正是我们自己那块干净的「正在接入直播信号…」），
     * 也别把站点那半成品的样子露给用户。
     */
    private int playWatchMax() {
        return tv ? 26 : 16;
    }

    /** 硬兜底时长。必须大于起播看护的总预算，否则兜底先跑，看护就白等了 */
    private long revealGuardMs() {
        return tv ? 22000 : 16000;
    }

    private void startPlayWatch() {
        ui.removeCallbacks(playWatchTask);
        playTries = 0;
        playHits = 0;
        if (web == null) {
            revealStage();
            return;
        }
        ui.postDelayed(playWatchTask, 300);
    }

    private final Runnable playWatchTask = new Runnable() {
        public void run() {
            final int gen = feedSeq;   // 这一轮属于哪一代信号
            if (web == null) {
                revealStage();
                return;
            }
            web.evaluateJavascript(PLAY_PROBE_JS, new ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    if (gen != feedSeq) return;   // 用户已经换台了，这轮结果作废
                    if ("playing".equals(plain(v))) {
                        /*
                         * 连中两次才认。
                         * 单次命中经常正好落在「解码器刚吐第一帧」那一瞬 —— 此时掀遮罩，
                         * 屏幕上还是站点的海报和那个大播放三角。多等 600ms 换一次确认，
                         * 画面就真的稳了。
                         */
                        if (++playHits >= 2) {
                            revealStage();
                            return;
                        }
                    } else {
                        playHits = 0;   // 中间断一下（缓冲、切清晰度）就重新计数
                    }
                    if (++playTries < playWatchMax()) ui.postDelayed(playWatchTask, 600);
                    else revealStage();   // 兜底：探到上限也得让人看见画面
                }
            });
        }
    };

    /**
     * 硬兜底：不管铺满算不算得出来、视频有没有起播，最多把画面藏这么久。
     * 网络慢或站点改版铺不满时，宁可先让人看到画面，也不能一直黑着。
     *
     * 时长由 revealGuardMs() 给（电视 17 秒、手机 9 秒），必须大于起播看护的总预算 ——
     * 否则兜底先跑，看护那套「等真起播」就全白等了。
     * 掀之前由 revealStage 补一次铺满，所以这条路也不会露出没改造的原始页面。
     */
    private final Runnable revealGuardTask = new Runnable() {
        public void run() {
            android.util.Log.i("ysptv", "reveal: 兜底到点，强制掀遮罩");
            revealStage();
        }
    };

    /** 只有主文档值得这么小心 —— 播放器 iframe 也在同一个 WebView 里加载 */
    private static boolean isMainDoc(String url) {
        return url != null && url.startsWith("https://www.yangshipin.cn/");
    }

    /** 兜底：页面迟迟不回就撤销"正在换台"标记，免得以后真按退出全屏却没反应 */
    private final Runnable switchGuardTask = new Runnable() {
        public void run() { switching = false; }
    };

    private void fadeMask(final boolean show) {
        if (loadMask == null) return;
        maskShown = show;
        loadMask.animate().cancel();
        if (show) {
            loadMask.setVisibility(View.VISIBLE);
            loadMask.animate().alpha(1f).setDuration(200).start();
        } else {
            loadMask.animate().alpha(0f).setDuration(320).withEndAction(new Runnable() {
                public void run() {
                    if (loadMask != null && loadMask.getAlpha() < 0.05f) {
                        loadMask.setVisibility(View.GONE);
                    }
                }
            }).start();
        }
    }

    /** 换台时亮起；页面加载完再收（另有 20 秒兜底，绝不让它一直挂着） */
    private void showMask(String name) {
        if (loadMask == null) return;
        loadName.setText(name != null && name.length() > 0 ? name : "正在切换频道");
        // 上一台可能是「被站点拒播」收场的，这里必须把遮罩恢复成正常的「正在接入」样子，
        // 否则换到新台后还挂着上一台那句 VIP 提示和停掉的转圈
        blockReason = "";
        if (loadSub != null) loadSub.setText(MASK_SUB);
        if (loadHint != null) loadHint.setText(MASK_HINT);
        if (loadRing != null) loadRing.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideMaskTask);
        fadeMask(true);
        // 遮罩是后加的、盖在换台条之上；全屏时把换台条提到最前，切台途中也能接着换
        if (fsBar != null && fsBar.getVisibility() == View.VISIBLE) stage.bringChildToFront(fsBar);
        /*
         * 最后一道「绝不让遮罩一直挂着」。
         * 它必须排在起播看护和硬兜底之后（否则会抢在它们前面掀遮罩，那两套就白等了），
         * 所以不再写死 20 秒，而是跟着 revealGuardMs() 走、再多留一点。
         */
        ui.postDelayed(hideMaskTask, revealGuardMs() + 3000);
    }

    private void hideMaskSoon(long ms) {
        ui.removeCallbacks(hideMaskTask);
        ui.postDelayed(hideMaskTask, ms);
    }

    /** 切台期间按住 / 放开声音 */
    private void setWebMuted(final boolean muted) {
        if (web == null) return;
        try {
            web.evaluateJavascript(muted ? MUTE_ON_JS : MUTE_OFF_JS, null);
        } catch (Throwable ignored) {
        }
    }

    private void hideChrome(boolean hide) {
        int v = hide ? View.GONE : View.VISIBLE;
        toolbar.setVisibility(v);
        // 只整块收放频道区；横滑条 / 网格谁显示由 applyChromeMode 决定，别在这里覆盖
        if (channelHost != null) channelHost.setVisibility(v);
    }

    private void setAppFullscreen(boolean on) {
        boolean was = appFullscreen;
        appFullscreen = on;
        hideChrome(on);
        applyChromeMode(); // 全屏时不收 16:9，画面要占满整个屏幕
        if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            // 电视的方向在 onCreate 里就锁死横屏了，这里不要再请求一次 ——
            // 反复请求方向哪怕只是「横 -> 横」，也可能让窗口重排一帧，看起来像闪了一下
            if (!tv) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            // 电视本来就只有一个方向，退出全屏不能顺手把方向控制权交还给系统
            setRequestedOrientation(tv
                    ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        // 进/退全屏也要有一次过渡 —— 跟换台用同一套遮罩（画面一直在播，不动声音）
        if (on != was) {
            showMask(currentName);
            hideMaskSoon(600);
        }
        syncFsBar();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 频道区形态（底部横滑条 / 两列网格）和画面高度都由这里重算
        applyChromeMode();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            /*
             * 电视端的返回键是「逐层退」：
             *   浮层开着 -> 收起浮层（回画面）
             *   页面内全屏 -> 退出页面全屏
             *   其余      -> 直接退出应用
             * 注意没有「退出应用全屏」这一步 —— 电视本来就是开机即全屏，
             * 让返回键先去脱一层全屏，用户会觉得按了没反应。
             */
            if (tv) {
                if (tvPanelOn) {
                    showTvPanel(false);
                    return true;
                }
                if (customView != null) {
                    if (web != null) {
                        web.evaluateJavascript("document.exitFullscreen&&document.exitFullscreen()", null);
                    }
                    return true;
                }
                finish();
                return true;
            }
            if (customView != null) {
                if (web != null) {
                    // 交给 WebChromeClient 自己退出 HTML5 全屏
                    web.evaluateJavascript("document.exitFullscreen&&document.exitFullscreen()", null);
                }
                return true;
            }
            if (appFullscreen) {
                setAppFullscreen(false);
                return true;
            }
            if (web != null && web.canGoBack()) {
                web.goBack();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onPause() {
        super.onPause();
        loginPolling = false;
        stopLoginWatch(); // 登录看护也停下，别在后台空转
        ui.removeCallbacks(loginPollTask);
        if (web != null) web.onPause();
        // 退到后台就别再出声。原生画面层留着（回来能立刻接上），只把播放按停。
        try {
            if (mp != null && mpLive && mp.isPlaying()) mp.pause();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        try {
            if (mp != null && mpLive && !mp.isPlaying()) mp.start();
        } catch (Throwable ignored) {
        }
        if (!loginPolling) {
            loginPolling = true;
            ui.postDelayed(loginPollTask, 3000);
        }
    }

    @Override
    protected void onDestroy() {
        stopLoginWatch();
        ui.removeCallbacks(revealGuardTask);
        ui.removeCallbacks(fetchTimeoutTask);
        ui.removeCallbacks(yieldTask);
        try {
            if (displayMgr != null) displayMgr.unregisterDisplayListener(displayListener);
        } catch (Throwable ignored) {
        }
        stopNative();
        if (fetchWeb != null) {
            try {
                stage.removeView(fetchWeb);
            } catch (Throwable ignored) {
            }
            fetchWeb.destroy();
            fetchWeb = null;
        }
        if (web != null) {
            stage.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
