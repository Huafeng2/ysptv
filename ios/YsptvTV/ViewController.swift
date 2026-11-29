import UIKit
import WebKit

/*
 * iOS 版的主屏：一块铺满的 WKWebView，只做三件事。
 *
 *   1. 把站点的 PC 播放页装进来，注入 fill.js 让画面铺满（和安卓/Windows 同一份脚本）；
 *   2. 换台时给一层自己的黑场过渡，别把站点那张未改造的原始页露出来；
 *   3. 右上角留一个入口，点开就是频道列表。
 *
 * 之所以不做原生播放器：iOS 的 WKWebView 原生支持 HLS，站点自己就会用 <video> 播 m3u8，
 * 再套一层 AVPlayer 只会多一份音画不同步的风险。安卓那边上原生是因为它的 WebView
 * 走 hls.js + MSE，每次换台要重新初始化 WASM 解码器 —— iOS 没这个问题。
 *
 * 换台走 SPA 软切（改路由参数、不重载文档）：一次软切省掉重新下载解析几 MB 的 JS，
 * 这是「换台快」的全部秘密，和安卓端同一套思路，见 softSwitchJS。
 */
final class ViewController: UIViewController {

    private static let homePrefix = "https://www.yangshipin.cn/tv/home?pid="
    private static let defaultPid = "600001859"

    /*
     * 用 iPad 的 UA。
     *
     * 站点对 iPhone UA 会降级到移动版页面（没有 /tv/home 这套结构，fill.js 也就无事可做）；
     * 对纯桌面 UA 又会走 hls.js —— 那是 MSE，iOS 的 WebKit 不支持，结果就是黑屏。
     * iPad UA 是唯一同时满足「拿到完整页面」和「走原生 HLS」的一档。
     * 万一某天站点改判据，改这一行就行。
     */
    private static let userAgent =
        "Mozilla/5.0 (iPad; CPU OS 17_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) "
        + "Version/17.1 Mobile/15E148 Safari/604.1"

    private let book = ChannelBook.load()
    private var web: WKWebView!

    private let cover = UIView()
    private let coverName = UILabel()
    private let coverHint = UILabel()
    private let spinner = UIActivityIndicatorView(style: .large)
    private let menuButton = UIButton(type: .system)

    private var currentPid = ""
    private var currentName = ""
    private var coverUntil: DispatchWorkItem?
    private var fillTimers: [DispatchWorkItem] = []

    private let C_INK = UIColor(red: 0.043, green: 0.055, blue: 0.075, alpha: 1)
    private let C_TEXT = UIColor(red: 0.918, green: 0.933, blue: 0.961, alpha: 1)
    private let C_DIM = UIColor(red: 0.420, green: 0.455, blue: 0.518, alpha: 1)

    // MARK: - 生命周期

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        buildWeb()
        buildCover()
        buildMenuButton()
        start()
    }

    override var prefersStatusBarHidden: Bool { true }
    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge { .all }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        web.frame = view.bounds
        cover.frame = view.bounds
    }

    // MARK: - 视图

    private func buildWeb() {
        let conf = WKWebViewConfiguration()
        conf.allowsInlineMediaPlayback = true
        conf.mediaTypesRequiringUserActionForPlayback = []      // 自动播放，别让用户先点一下
        conf.allowsAirPlayForMediaPlayback = true
        conf.preferences.javaScriptCanOpenWindowsAutomatically = true
        conf.defaultWebpagePreferences.allowsContentJavaScript = true
        conf.websiteDataStore = .default()                      // 登录态要能留住

        let ucc = conf.userContentController

        // 1) 铺满脚本：和安卓/Windows 共用同一份源码
        if let url = Bundle.main.url(forResource: "fill", withExtension: "js"),
           let js = try? String(contentsOf: url, encoding: .utf8) {
            ucc.addUserScript(WKUserScript(source: js, injectionTime: .atDocumentEnd,
                                           forMainFrameOnly: false))
            ucc.addUserScript(WKUserScript(source: Self.fillBootJS, injectionTime: .atDocumentEnd,
                                           forMainFrameOnly: false))
        }

        // 2) 登录弹窗的窄屏适配（站点那个弹窗是按桌面 480px 写死的）
        ucc.addUserScript(WKUserScript(source: Self.loginFitJS, injectionTime: .atDocumentEnd,
                                       forMainFrameOnly: false))

        // 3) 起播回传：视频真出第一帧了才让遮罩退场
        ucc.addUserScript(WKUserScript(source: Self.playHookJS, injectionTime: .atDocumentEnd,
                                       forMainFrameOnly: false))
        ucc.add(WeakScriptHandler(self), name: "yspPlay")

        web = WKWebView(frame: view.bounds, configuration: conf)
        web.customUserAgent = Self.userAgent
        web.navigationDelegate = self
        web.uiDelegate = self
        web.backgroundColor = .black
        web.isOpaque = false
        web.scrollView.backgroundColor = .black
        web.scrollView.bounces = false
        web.scrollView.contentInsetAdjustmentBehavior = .never
        if #available(iOS 16.4, *) { web.isInspectable = true }
        view.addSubview(web)
    }

    private func buildCover() {
        cover.backgroundColor = C_INK
        cover.alpha = 0
        cover.isHidden = true
        view.addSubview(cover)

        coverName.textColor = C_TEXT
        coverName.font = .systemFont(ofSize: 26, weight: .semibold)
        coverName.textAlignment = .center
        coverName.numberOfLines = 2
        coverName.translatesAutoresizingMaskIntoConstraints = false
        cover.addSubview(coverName)

        spinner.color = UIColor.white.withAlphaComponent(0.55)
        spinner.translatesAutoresizingMaskIntoConstraints = false
        cover.addSubview(spinner)

        coverHint.text = "正在接入信号"
        coverHint.textColor = C_DIM
        coverHint.font = .systemFont(ofSize: 12, weight: .medium)
        coverHint.textAlignment = .center
        coverHint.translatesAutoresizingMaskIntoConstraints = false
        cover.addSubview(coverHint)

        NSLayoutConstraint.activate([
            coverName.centerXAnchor.constraint(equalTo: cover.centerXAnchor),
            coverName.centerYAnchor.constraint(equalTo: cover.centerYAnchor, constant: -30),
            coverName.widthAnchor.constraint(lessThanOrEqualTo: cover.widthAnchor, multiplier: 0.8),

            spinner.topAnchor.constraint(equalTo: coverName.bottomAnchor, constant: 22),
            spinner.centerXAnchor.constraint(equalTo: cover.centerXAnchor),

            coverHint.topAnchor.constraint(equalTo: spinner.bottomAnchor, constant: 14),
            coverHint.centerXAnchor.constraint(equalTo: cover.centerXAnchor)
        ])
    }

    private func buildMenuButton() {
        menuButton.setImage(UIImage(systemName: "list.bullet"), for: .normal)
        menuButton.tintColor = .white
        menuButton.backgroundColor = UIColor.black.withAlphaComponent(0.34)
        menuButton.layer.cornerRadius = 22
        menuButton.layer.borderWidth = 0.5
        menuButton.layer.borderColor = UIColor.white.withAlphaComponent(0.14).cgColor
        menuButton.alpha = 0.72
        menuButton.addTarget(self, action: #selector(openPanel), for: .touchUpInside)
        menuButton.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(menuButton)

        NSLayoutConstraint.activate([
            menuButton.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 14),
            menuButton.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -16),
            menuButton.widthAnchor.constraint(equalToConstant: 44),
            menuButton.heightAnchor.constraint(equalToConstant: 44)
        ])
    }

    // MARK: - 起播 / 换台

    private func start() {
        let saved = UserDefaults.standard.string(forKey: "lastPid") ?? Self.defaultPid
        let pid = book.channel(pid: saved) != nil ? saved : Self.defaultPid
        loadFull(pid: pid)
    }

    /// 冷启动 / 软切不可用时的整页加载
    private func loadFull(pid: String) {
        currentPid = pid
        currentName = book.channel(pid: pid)?.name ?? ""
        UserDefaults.standard.set(pid, forKey: "lastPid")
        showCover(name: currentName, immediate: true)
        guard let url = URL(string: Self.homePrefix + pid) else { return }
        web.load(URLRequest(url: url))
        armCoverFallback()
    }

    /// 换台：先试软切（不重载文档），失败再整页加载
    private func play(_ pid: String, name: String) {
        if pid == currentPid && !cover.isHidden { return }   // 正在切这一台，别叠两次
        currentPid = pid
        currentName = name
        UserDefaults.standard.set(pid, forKey: "lastPid")
        showCover(name: name, immediate: false)

        web.evaluateJavaScript(Self.softSwitchJS(pid: pid)) { [weak self] result, _ in
            guard let self = self else { return }
            let s = (result as? String) ?? ""
            if s.contains("ok") {
                NSLog("ysptv: soft switch -> \(pid)")
                self.scheduleFillRetry()
            } else {
                NSLog("ysptv: soft switch unavailable (\(s)) -> reload")
                if let url = URL(string: Self.homePrefix + pid) {
                    self.web.load(URLRequest(url: url))
                }
            }
        }
        armCoverFallback()
    }

    private func showCover(name: String, immediate: Bool) {
        coverUntil?.cancel()
        coverName.text = name.isEmpty ? "正在切换频道" : name
        cover.isHidden = false
        if immediate {
            cover.alpha = 1
            spinner.startAnimating()
        } else {
            spinner.startAnimating()
            UIView.animate(withDuration: 0.16) { self.cover.alpha = 1 }
        }
    }

    /// 最坏情况：站点一直不出画面，也要让人看见东西
    private func armCoverFallback() {
        let work = DispatchWorkItem { [weak self] in
            NSLog("ysptv: cover fallback (12s)")
            self?.hideCover()
        }
        coverUntil = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 12, execute: work)
    }

    private func hideCover() {
        coverUntil?.cancel()
        spinner.stopAnimating()
        guard cover.alpha > 0 else { cover.isHidden = true; return }
        UIView.animate(withDuration: 0.22, animations: {
            self.cover.alpha = 0
        }, completion: { _ in
            self.cover.isHidden = true
        })
    }

    /// 软切不重载文档，fill 不会自己重跑 —— 分几拍补上，命中即止
    private func scheduleFillRetry() {
        fillTimers.forEach { $0.cancel() }
        fillTimers = [0.9, 1.8, 3.0].map { delay in
            let w = DispatchWorkItem { [weak self] in
                self?.web.evaluateJavaScript("window.__yspFill&&window.__yspFill(true)", nil)
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: w)
            return w
        }
    }

    @objc private func openPanel() {
        let panel = ChannelPanelController(book: book, currentPid: currentPid) { [weak self] ch in
            self?.play(ch.pid, name: ch.name)
        }
        present(panel, animated: false)
    }

    // MARK: - 注入脚本

    /// fill.js 只负责定义 window.__yspFill，要有人叫它开工。SPA 里播放器是后插入的，所以重试。
    private static let fillBootJS = """
    (function(){
      if(window.__yspFillTick) return 'already';
      window.__yspFillTick = 1;
      var n = 0;
      var t = setInterval(function(){
        try{
          var r = window.__yspFill ? window.__yspFill(true) : 'wait';
          if(r === 'on' || r === 'off'){ clearInterval(t); }
        }catch(e){}
        if(++n >= 24) clearInterval(t);
      }, 500);
    })();
    """

    /// 站点登录弹窗按桌面 480px 写死，手机上会左右各切掉一截、连关闭按钮都在屏幕外
    private static let loginFitJS = """
    (function(){
      try{
        var id = 'ysp-login-fit';
        if(document.getElementById(id)) return 'already';
        var st = document.createElement('style');
        st.id = id;
        st.textContent = '.ysplogin-signin,.ysplogin-signin *{box-sizing:border-box!important;}' +
          '.ysplogin-signin{width:auto!important;min-width:0!important;max-width:94vw!important;margin:auto!important;}' +
          '.ysplogin-signin-close{right:8px!important;top:8px!important;}' +
          '.ysplogin-signin-pnroot,.ysplogin-signin-pnmob{width:auto!important;min-width:0!important;max-width:100%!important;}' +
          '.ysplogin-signin-iptmb,.ysplogin-signin-iptvc,.ysplogin-signin-ipt{width:auto!important;max-width:100%!important;}' +
          '.ysplogin-signin-ipt input{width:100%!important;max-width:100%!important;}' +
          '.ysplogin-signin-btn{width:auto!important;max-width:100%!important;}' +
          '.ysplogin-signin-box{overflow:auto!important;}';
        (document.head || document.documentElement).appendChild(st);
      }catch(e){}
    })();
    """

    /**
     起播回传。
     判据和安卓端 PLAY_PROBE_JS 一致：readyState>=3、尺寸非零、时间轴在走 —— 光 canplay
     只说明解出了一帧，屏幕上还是站点的海报和大播放键。
     */
    private static let playHookJS = """
    (function(){
      if(window.__yspIosPlay) return 'already';
      window.__yspIosPlay = 1;
      function pidOf(){ try{ var m = /[?&]pid=(\\d+)/.exec(location.href); return m ? m[1] : ''; }catch(e){ return ''; } }
      function ok(v){
        try{
          if(!v || v.paused || v.ended) return false;
          if(v.readyState < 3) return false;
          if(!v.videoWidth || !v.videoHeight) return false;
          if(v.currentTime <= 0) return false;
          var r = v.getBoundingClientRect();
          if(r.width < 160 || r.height < 90) return false;
          return true;
        }catch(e){ return false; }
      }
      function fire(){
        try{
          var vs = document.querySelectorAll('video');
          for(var i = 0; i < vs.length; i++){
            if(!ok(vs[i])) continue;
            var p = pidOf();
            if(!p) return;
            if(window.webkit && webkit.messageHandlers && webkit.messageHandlers.yspPlay){
              webkit.messageHandlers.yspPlay.postMessage(p);
            }
            return;
          }
        }catch(e){}
      }
      function watch(root){
        try{
          var vs = (root && root.querySelectorAll) ? root.querySelectorAll('video') : [];
          var evs = ['playing','canplay','loadeddata','timeupdate'];
          for(var i = 0; i < vs.length; i++){
            var v = vs[i];
            if(v.__yspW) continue;
            v.__yspW = 1;
            for(var k = 0; k < evs.length; k++) v.addEventListener(evs[k], fire, true);
          }
        }catch(e){}
      }
      watch(document);
      try{
        new MutationObserver(function(ms){
          for(var i = 0; i < ms.length; i++){
            var n = ms[i].addedNodes || [];
            for(var j = 0; j < n.length; j++){
              var el = n[j];
              if(!el || el.nodeType !== 1) continue;
              if(el.tagName === 'VIDEO') watch(el.parentNode || document);
              else watch(el);
            }
          }
        }).observe(document.documentElement || document, {childList:true, subtree:true});
      }catch(e){}
      setInterval(fire, 300);
    })();
    """

    /// SPA 软切：先离开再回来，逼播放组件卸载重建（站点没有 watch $route.query.pid）
    private static func softSwitchJS(pid: String) -> String {
        return """
        (function(pid){
          try{
            var a = document.getElementById('app');
            var vm = a && a.__vue__;
            if(!vm || !vm.$router) return 'no-router';
            var R = vm.$router;
            var cur = (R.currentRoute && R.currentRoute.path) || '';
            try{
              var vs = document.querySelectorAll('video');
              for(var i = 0; i < vs.length; i++){ vs[i].pause(); }
            }catch(e){}
            if(cur !== '/tv/home'){
              R.push({path:'/tv/home', query:{pid:String(pid)}});
              return 'ok-direct';
            }
            var go = function(){
              try{ R.push({path:'/tv/home', query:{pid:String(pid)}}); }catch(e){}
            };
            var p = R.push('/protocol');
            if(p && p.then){ p.then(go, go); } else { setTimeout(go, 60); }
            return 'ok';
          }catch(e){ return 'err'; }
        })(\(pid));
        """
    }
}

// MARK: - WKScriptMessageHandler

/// 防止 WKUserContentController 强持有 controller 造成循环引用
private final class WeakScriptHandler: NSObject, WKScriptMessageHandler {
    private weak var target: WKScriptMessageHandler?
    init(_ target: WKScriptMessageHandler) { self.target = target }
    func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) {
        target?.userContentController(c, didReceive: m)
    }
}

extension ViewController: WKScriptMessageHandler {
    func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) {
        guard m.name == "yspPlay" else { return }
        let pid = (m.body as? String) ?? "\(m.body)"
        // 旧台的 video 还在播时也会回调，认 pid 才作数
        guard pid == currentPid else { return }
        NSLog("ysptv: first frame pid=\(pid)")
        hideCover()
    }
}

// MARK: - 导航

extension ViewController: WKNavigationDelegate, WKUIDelegate {

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        // 页面重载后 fill 的启动定时器会重跑；这里再补一次，覆盖 fill.js 加载完成晚于 boot 的情况
        webView.evaluateJavaScript("window.__yspFill&&window.__yspFill(true)", nil)
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        NSLog("ysptv: nav fail \(error.localizedDescription)")
        hideCover()
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        hideCover()
    }

    /// 站点里 window.open / target=_blank 的链接，留在同一个 WebView 里
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let url = navigationAction.request.url, navigationAction.targetFrame == nil {
            webView.load(URLRequest(url: url))
        }
        return nil
    }

    /// 只让站点自己全屏，别被外链带走
    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = navigationAction.request.url else {
            decisionHandler(.allow); return
        }
        let host = url.host ?? ""
        if host.hasSuffix("yangshipin.cn") || host.hasSuffix("cctv.com") || host.isEmpty {
            decisionHandler(.allow)
        } else if navigationAction.navigationType == .linkActivated {
            // 外链在应用里没意义，直接拦掉，别把直播页顶掉
            decisionHandler(.cancel)
        } else {
            decisionHandler(.allow)
        }
    }
}
