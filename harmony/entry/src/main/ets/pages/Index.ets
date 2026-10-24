/*
 * ============================================================================
 *  直播电视台 · 鸿蒙版主页面
 * ============================================================================
 *
 *  这一版把 Android 版（MainActivity.java，4400 行）的播放链路完整搬到鸿蒙上：
 *
 *    按下电台 → 盖遮罩 → 页面导航 → 尽早注入取流钩子 / 起播监听
 *              → onPageEnd 补注入 + 铺满 + 静音
 *              → 页面里的 video 一推帧就回调 onPlay（事件驱动，不等轮询）
 *              → 掀遮罩、Web 显形
 *
 *  Android 那边最花心思的几处（撤罩时机、防旧台冒名上报、VIP 拒播提示）
 *  在这版里一一对应保留，因为它们治的是「站点本身的问题」，跟宿主无关。
 *
 *  与 Android 的区别只有一处：**不做原生播放器**。
 *  电视端那套 MediaPlayer 硬解是为了绕开老盒子的 WebView 解码能力，
 *  手机上 ArkWeb 的 Chromium 解码完全够用，多一套播放器只会多一处出错的地方。
 * ============================================================================
 */

import { webview } from '@kit.ArkWeb';
import { util } from '@kit.ArkTS';
import { StreamBridge } from '../bridge/StreamBridge';
import * as J from '../common/Inject';
import { Ch, Group, GROUPS, DEFAULT_PID, nameOf } from '../common/Channels';

/* ---------------- 设计 token（与 Android / Windows 端同一套） ---------------- */
const C_BG: string = '#0B0E13';
const C_CHIP: string = '#331A1F29';
const C_LINE: string = '#22FFFFFF';
const C_TEXT: string = '#EDF1F7';
const C_DIM: string = '#9FA9BA';
const C_TEXT3: string = '#667187';
const C_ACCENT: string = '#FF4438';
const C_AMBER: string = '#FFB01F';

/** 遮罩上那两行默认文案 */
const MASK_SUB: string = 'SWITCHING';
const MASK_HINT: string = '正在接入直播信号…';

@Entry
@Component
struct Index {
  /* ---------------- 播放核心 ---------------- */
  private controller: webview.WebviewController = new webview.WebviewController();
  private bridge: StreamBridge = new StreamBridge();
  /** 页面铺满脚本（从 rawfile 读进来，与 Android / Windows 共用同一份） */
  private fillJs: string = '';

  /* ---------------- 界面状态 ---------------- */
  @State curPid: string = DEFAULT_PID;
  @State curName: string = nameOf(DEFAULT_PID) === '' ? J.APP_NAME : nameOf(DEFAULT_PID);
  @State groupIndex: number = 0;
  /** Web 的透明度：页面就位前压到 0，免得闪出站点那张没改造过的原始页面 */
  @State webAlpha: number = 0;

  @State maskShown: boolean = true;
  @State maskAlpha: number = 1;
  @State maskSub: string = MASK_SUB;
  @State maskHint: string = MASK_HINT;
  @State maskRing: boolean = true;

  /** 站点明说不给看的原因：''=没有 / 'vip'=会员专享 / 'off'=确实没信号 */
  @State blockReason: string = '';

  /** 底部电台区显隐（顶栏常驻，随时能把电台区叫回来） */
  @State panelOn: boolean = true;
  @State loginSigned: boolean = false;

  /* ---------------- 计时器与代际号 ---------------- */
  /**
   * 当前这一「路信号」的代际号。每次换台都 ++。
   * 所有异步回调先记下出发时的代际，回来先比一比 —— 不是当场那一代就整段丢弃。
   * 少这一步会出个很难查的毛病：上一台的视频还在播，它那轮探测返回「playing」，
   * 替新台把遮罩掀了，而新台还没加载完 —— 用户看到的就是「先露出一张网页，过会儿才出画面」。
   */
  private feedSeq: number = 0;
  private playTries: number = 0;
  private watchTimer: number = -1;
  private guardTimer: number = -1;
  private fillTimer: number = -1;
  /** 软切台通道是否可用（页面加载中不可用，__vue__ 还没建起来） */
  private softArmed: boolean = false;
  /** Web 是否已经显过形（避免重复播淡入动画） */
  private webShown: boolean = false;

  /* ======================== 生命周期 ======================== */

  aboutToAppear(): void {
    // 1) 读铺满脚本
    try {
      const data: Uint8Array = getContext(this).resourceManager.getRawFileContentSync('fill.js');
      const decoder = util.TextDecoder.create('utf-8');
      this.fillJs = decoder.decodeToString(data);
    } catch (err) {
      console.warn('[ysptv] 读 fill.js 失败，铺满将不可用: ' + JSON.stringify(err));
      this.fillJs = '';
    }

    // 2) 接上页面 → 原生的三条回传路
    this.bridge.onStreamFn = (pid: string, url: string, defn: string, via: string): void => {
      // 这一版不做原生播放，取到流只留日志（接口保留，方便以后接预取）
      console.info('[ysptv] stream pid=' + pid + ' defn=' + defn + ' via=' + via + ' len=' + url.length);
    };
    this.bridge.onBlockedFn = (pid: string, kind: string): void => {
      this.onStreamBlocked(pid, kind);
    };
    this.bridge.onPlayFn = (pid: string): void => {
      this.onVideoPlaying(pid);
    };

    // 3) 首次进入：盖着遮罩等画面
    this.maskShown = true;
    this.maskAlpha = 1;
    this.webAlpha = 0;
    this.armGuard();
    this.startPlayWatch();
  }

  aboutToDisappear(): void {
    this.stopPlayWatch();
    clearTimeout(this.guardTimer);
    clearTimeout(this.fillTimer);
  }

  /* ======================== 在页面里跑 JS ======================== */

  /** runJavaScript 的薄封装：辅助脚本失败不该升级成崩溃 */
  private js(code: string): void {
    try {
      this.controller.runJavaScript(code).catch((err: Error) => {
        console.warn('[ysptv] runJavaScript 失败: ' + err.message);
      });
    } catch (err) {
      console.warn('[ysptv] runJavaScript 抛异常: ' + JSON.stringify(err));
    }
  }

  /** 带结果回读的 runJavaScript */
  private jsRead(code: string, cb: (res: string) => void): void {
    try {
      this.controller.runJavaScript(code, (err, res) => {
        if (err) return;
        cb(res === undefined || res === null ? '' : String(res));
      });
    } catch (err) {
      // 控制器还没 attach 时忽略
    }
  }

  /* ======================== 切台主流程 ======================== */

  /**
   * 换到某一路信号。
   *
   * 顺序不能乱：
   *   ① 代际号 +1，把所有「在飞」的异步回调一次作废；
   *   ② 压住声音（旧页面还在响，新页面又会提前起播）；
   *   ③ 盖遮罩 + 把 Web 压透明（页面就位前别露脸 —— 否则会闪出站点原始页面）；
   *   ④ 能软切就软切，不能就 loadUrl；
   *   ⑤ 挂硬兜底 + 起动起播看护。
   */
  private play(pid: string, name: string): void {
    if (pid === '') return;
    this.curPid = pid;
    this.curName = name !== '' ? name : J.APP_NAME;

    this.feedSeq++;
    this.stopPlayWatch();
    clearTimeout(this.guardTimer);
    clearTimeout(this.fillTimer);

    this.blockReason = '';
    this.showMask(this.curName);
    this.webAlpha = 0;
    this.webShown = false;

    this.js(J.MUTE_ON_JS);   // 换台期间先按住声音

    const soft: boolean = this.trySoftSwitch(pid);
    if (!soft) {
      try {
        this.controller.loadUrl(J.HOME + pid);
      } catch (err) {
        console.warn('[ysptv] loadUrl 失败: ' + JSON.stringify(err));
      }
    }
    console.info('[ysptv] play pid=' + pid + ' name=' + this.curName + ' 切法=' + (soft ? '软切' : '重载'));

    this.armGuard();
    this.startPlayWatch();
  }

  /**
   * 试试软切台：不重载页面，走站点自己的 vue-router。
   *
   * 一次重载要下并解析约 3MB 的 JS/CSS —— 而我们只是想换个 pid，这份钱不该付。
   * 页面还没加载完（__vue__ 没建起来）或站点改版时返回 false，调用方回退 loadUrl。
   */
  private trySoftSwitch(pid: string): boolean {
    if (!this.softArmed) return false;
    try {
      this.controller.runJavaScript(J.softSwitchJs(pid), (err, res) => {
        if (err) {
          this.softArmed = false;
          return;
        }
        const r: string = res === undefined || res === null ? '' : String(res);
        if (r.indexOf('ok') >= 0) {
          // 页面不重载，onPageEnd 不会来了，铺满得自己重新起步
          this.startFillSoon();
        } else {
          console.info('[ysptv] 软切不可用 ' + r + ' → 回退重载');
          this.softArmed = false;
          if (pid === this.curPid) {
            try {
              this.controller.loadUrl(J.HOME + pid);
            } catch (e2) {
            }
          }
        }
      });
      return true;
    } catch (err) {
      return false;
    }
  }

  /* ======================== 遮罩 ======================== */

  private showMask(name: string): void {
    this.maskSub = MASK_SUB;
    this.maskHint = MASK_HINT;
    this.maskRing = true;
    this.maskAlpha = 1;
    this.maskShown = true;
  }

  /**
   * 站点明说这台不给看。
   *
   * 央视频有一批频道是会员专享，页面加载完压根不发取流请求，播放区只留一个巨大的「▶」。
   * 没有这段的话，用户看到的就是「切台没成功」：遮罩白等满超时才撤，撤出来是个不动的 ▶。
   * 所以一收到信号就停掉所有「等起播」的看护，把遮罩换成一句人话。
   * **遮罩不撤** —— 它本来就是我们的干净面板，比底下那个 ▶ 强得多。
   */
  private onStreamBlocked(pid: string, kind: string): void {
    if (pid !== this.curPid) return;    // 已经换台了，这条作废
    this.blockReason = kind === '' ? 'off' : kind;
    this.stopPlayWatch();
    clearTimeout(this.guardTimer);
    const vip: boolean = this.blockReason === 'vip';
    this.maskSub = vip ? 'VIP ONLY' : 'NO SIGNAL';
    this.maskHint = vip
      ? '该频道为央视频 VIP 专享，登录会员账号后即可观看'
      : '该频道当前没有直播信号，换一个台试试';
    this.maskRing = false;
    this.maskAlpha = 1;
    this.maskShown = true;
    console.info('[ysptv] stream: 站点拒播 pid=' + pid + ' 原因=' + this.blockReason);
  }

  /**
   * 页面里的视频真的在跑了 —— 撤遮罩的**主路径**（事件驱动，见 PLAY_EVENT_JS）。
   * 判据在 JS 侧已经卡到「readyState>=3 且时间轴真的在走」，所以这里直接撤。
   */
  private onVideoPlaying(pid: string): void {
    if (pid === '' || pid !== this.curPid) return;   // 旧页面 / 上一台，作废
    if (!this.maskShown) return;                     // 已经撤过了
    this.stopPlayWatch();
    console.info('[ysptv] reveal: 页面视频已起播 pid=' + pid + '（事件驱动）');
    this.revealStage();
  }

  /**
   * 掀遮罩、让 Web 显形。
   *
   * 「加载之前会显示原来的网页」的根子：站点是「先画原始 PC 页面、再被我们改造」，
   * 而收遮罩若按「页面加载完」来判，那会儿铺满往往还没算出来 —— 中间这段空档
   * 用户看到的就是带导航栏、侧栏的原始页面。所以掀之前再补一次铺满。
   */
  private revealStage(): void {
    clearTimeout(this.guardTimer);
    this.stopPlayWatch();
    if (this.webShown && !this.maskShown) return;

    if (this.fillJs.length > 0) {
      this.js(this.fillJs + J.fillCallJs(true));
    }
    this.webShown = true;
    this.webAlpha = 1;

    // 遮罩淡出：先降透明度再摘掉，切换才不硬
    animateTo({ duration: 220, curve: Curve.EaseOut }, () => {
      this.maskAlpha = 0;
    });
    setTimeout(() => {
      this.maskShown = false;
    }, 240);
  }

  /** 硬兜底：页面迟迟不回、或起播探测到上限，最迟把画面放出来 */
  private armGuard(): void {
    clearTimeout(this.guardTimer);
    this.guardTimer = setTimeout(() => {
      console.info('[ysptv] reveal: 硬兜底触发，强制掀遮罩');
      this.revealStage();
    }, 16000);
  }

  /* ======================== 铺满 ======================== */

  /** 注入铺满脚本并立刻打开（页面可能还没渲染出播放器，后面几拍再补） */
  private startFillSoon(): void {
    clearTimeout(this.fillTimer);
    if (this.fillJs.length === 0) return;
    this.js(this.fillJs);
    this.js(J.fillCallJs(true));
    setTimeout(() => this.js(J.fillCallJs(true)), 900);
    setTimeout(() => this.js(J.fillCallJs(true)), 2200);
    // fill.js 自带 MutationObserver 自愈，这里只是把「播放器后出现」这个常见情况推一把
    this.fillTimer = setTimeout(() => this.js(J.fillCallJs(true)), 4200);
  }

  /* ======================== 起播看护（兜底） ======================== */

  /**
   * 事件驱动是主路径，这里只做兜底 —— 万一某版站点把 video 事件全拦了。
   * 判据与 PLAY_EVENT_JS 共用同一套（PLAY_PROBE_JS），所以早撤不会露出站点的「▶」。
   */
  private startPlayWatch(): void {
    this.stopPlayWatch();
    this.playTries = 0;
    const gen: number = this.feedSeq;
    this.watchTimer = setInterval(() => {
      if (gen !== this.feedSeq) {   // 已经换到下一代信号，这一轮作废
        this.stopPlayWatch();
        return;
      }
      this.playTries++;
      if (this.playTries > 16) {    // 16 × 600ms ≈ 9.6s，够冷启动和慢网用了
        this.stopPlayWatch();
        this.revealStage();
        return;
      }
      this.jsRead(J.PLAY_PROBE_JS, (res: string) => {
        if (res.indexOf('playing') >= 0) {
          this.stopPlayWatch();
          this.revealStage();
        }
      });
    }, 600);
  }

  private stopPlayWatch(): void {
    if (this.watchTimer !== -1) {
      clearInterval(this.watchTimer);
      this.watchTimer = -1;
    }
  }

  /* ======================== 登录 ======================== */

  /**
   * 调起站点自己的登录弹窗。
   *
   * 先把画面压到弹层下面 —— 登录框层级只有 99999，而铺满后的画面是 2147483000，
   * 不压下去就是「弹了但被画面盖住」，用户看到的是「点登录没反应」。
   */
  private doLogin(): void {
    this.js(J.LOWER_VIDEO_ON_JS);
    this.js(J.FIT_LOGIN_ON_JS);   // 站点弹窗按桌面 480px 做的，窄屏会被切掉半边
    this.js(J.SIGNIN_JS);
    console.info('[ysptv] login: 调起站点登录弹窗');
  }

  private doSignOut(): void {
    this.js(J.SIGNOUT_JS);
    this.js(J.LOWER_VIDEO_OFF_JS);
    this.js(J.FIT_LOGIN_OFF_JS);
    this.loginSigned = false;
    console.info('[ysptv] login: 已退出');
  }

  /**
   * 查一次登录态。isSigned() 是 Promise，页面上拿不到异步结果，
   * 所以先让它把结果写进 window.__yspLS，隔一拍再读回来。
   */
  private queryLogin(): void {
    this.js(J.LOGIN_PROBE_JS);
    setTimeout(() => {
      this.jsRead('(window.__yspLS&&window.__yspLS.signed)?"1":"0"', (res: string) => {
        this.loginSigned = res.indexOf('1') >= 0;
      });
    }, 900);
  }

  /* ======================== 资源拦截 ======================== */

  /**
   * 把「看直播用不到」的资源换成空壳（埋点 / 调试台 / VR 模块）。
   *
   * 站点一次页面加载要下并解析约 3MB 的 JS/CSS，其中一大块是这些 ——
   * 手机那颗 SoC 光解析就要一两秒，埋点还会在切台时撒出几十个请求，
   * 和真正要紧的鉴权 / 取流抢连接。
   *
   * 返回 null 表示放行。⚠️ 这是「加速项」不是「必需项」：
   * 若某些机型 / SDK 版本上 onInterceptRequest 类型对不上，
   * 把 onInterceptRequest 那段整个删掉即可，播放链路不受影响。
   */
  private intercept(url: string): WebResourceResponse | null {
    try {
      const stub: string | null = J.blockedStub(url);
      if (stub === null) return null;
      const resp = new WebResourceResponse();
      resp.setResponseData(stub);
      resp.setResponseEncoding('utf-8');
      resp.setResponseMimeType('application/javascript');
      resp.setResponseCode(200);
      resp.setReasonMessage('OK');
      return resp;
    } catch (err) {
      return null;
    }
  }

  /* ======================== 视图 ======================== */

  @Builder
  topBar() {
    Row() {
      // 台名（红点 = 正在播）
      Row() {
        Row() {
        }
        .width(7)
        .height(7)
        .borderRadius(4)
        .backgroundColor(C_ACCENT)

        Text(this.curName)
          .fontSize(14)
          .fontColor(C_TEXT)
          .fontWeight(FontWeight.Medium)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .margin({ left: 7 })
          .layoutWeight(1)
      }
      .padding({ left: 12, right: 14 })
      .height(34)
      .constraintSize({ maxWidth: '58%' })
      .backgroundColor('#CC12161E')
      .borderRadius(17)
      .border({ width: 1, color: C_LINE })

      Blank()

      // 登录 / 已登录
      Text(this.loginSigned ? '已登录' : '登录')
        .fontSize(12)
        .fontColor(this.loginSigned ? C_DIM : C_AMBER)
        .padding({ left: 12, right: 12 })
        .height(32)
        .backgroundColor('#CC12161E')
        .borderRadius(16)
        .border({ width: 1, color: C_LINE })
        .textAlign(TextAlign.Center)
        .onClick(() => {
          if (this.loginSigned) {
            this.doSignOut();
          } else {
            this.doLogin();
          }
        })

      // 电台区开合
      Text(this.panelOn ? '收起' : '频道')
        .fontSize(12)
        .fontColor(C_DIM)
        .padding({ left: 12, right: 12 })
        .height(32)
        .backgroundColor('#CC12161E')
        .borderRadius(16)
        .border({ width: 1, color: C_LINE })
        .textAlign(TextAlign.Center)
        .margin({ left: 8 })
        .onClick(() => {
          this.panelOn = !this.panelOn;
        })
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 44 })
    .alignItems(VerticalAlign.Center)
  }

  @Builder
  bottomPanel() {
    Column() {
      // 分类过滤条
      Row() {
        ForEach(GROUPS, (g: Group, idx: number) => {
          Column() {
            Text(g.name)
              .fontSize(13)
              .fontColor(this.groupIndex === idx ? C_TEXT : C_DIM)
              .fontWeight(this.groupIndex === idx ? FontWeight.Medium : FontWeight.Normal)
            // 选中指示条：这条红标的是「当前正在用的分类」，与「正在播放」同源
            Row() {
            }
            .width(18)
            .height(2)
            .borderRadius(1)
            .backgroundColor(this.groupIndex === idx ? C_ACCENT : Color.Transparent)
            .margin({ top: 5 })
          }
          .padding({ left: 12, right: 12, top: 8, bottom: 6 })
          .onClick(() => {
            this.groupIndex = idx;
          })
        }, (g: Group) => g.key)
      }
      .width('100%')
      .padding({ left: 8, right: 8 })

      // 当前分类下的电台横滑条
      Scroll() {
        Row() {
          ForEach(GROUPS[this.groupIndex].list, (c: Ch) => {
            Column() {
              Text(c.name)
                .fontSize(13)
                .fontColor(c.pid === this.curPid ? '#FFFFFF' : C_TEXT)
                .fontWeight(c.pid === this.curPid ? FontWeight.Medium : FontWeight.Normal)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
              if (c.vip) {
                Text('VIP')
                  .fontSize(9)
                  .fontColor(c.pid === this.curPid ? '#FFFFFF' : C_AMBER)
                  .margin({ top: 3 })
              }
            }
            .padding({ left: 14, right: 14, top: 9, bottom: 9 })
            .backgroundColor(c.pid === this.curPid ? C_ACCENT : C_CHIP)
            .borderRadius(10)
            .margin({ right: 8 })
            .constraintSize({ maxWidth: 150 })
            .onClick(() => {
              if (c.pid !== this.curPid) {
                this.play(c.pid, c.name);
              }
            })
          }, (c: Ch) => c.pid)
        }
        .padding({ left: 14, right: 14, bottom: 16, top: 6 })
      }
      .scrollable(ScrollDirection.Horizontal)
      .scrollBar(BarState.Off)
      .width('100%')
    }
    .width('100%')
    .backgroundColor('#E60B0E13')
    .border({ width: 1, color: C_LINE })
  }

  @Builder
  loadMaskView() {
    Column() {
      // 品牌字标：取应用名首字
      Text(J.APP_NAME.substring(0, 1))
        .fontSize(24)
        .fontColor('#FFFFFF')
        .fontWeight(FontWeight.Bold)
        .textAlign(TextAlign.Center)
        .width(54)
        .height(54)
        .borderRadius(14)
        .backgroundColor(C_ACCENT)
        .margin({ bottom: 14 })

      Text(this.curName)
        .fontSize(17)
        .fontColor(C_TEXT)
        .maxLines(2)
        .textAlign(TextAlign.Center)
        .constraintSize({ maxWidth: '82%' })

      Text(this.maskSub)
        .fontSize(10)
        .fontColor(C_TEXT3)
        .letterSpacing(2.2)
        .margin({ top: 6, bottom: 16 })

      if (this.maskRing) {
        LoadingProgress()
          .width(30)
          .height(30)
          .color(C_TEXT3)
      }

      Text(this.maskHint)
        .fontSize(11)
        .fontColor(C_TEXT3)
        .textAlign(TextAlign.Center)
        .constraintSize({ maxWidth: '82%' })
        .margin({ top: 14 })
    }
    .width('100%')
    .height('100%')
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .backgroundColor(C_BG)
    .opacity(this.maskAlpha)
    .onClick(() => {
      // 点一下就能把遮罩收掉 —— 站点拒播时会一直停在屏幕上，用户可能想自己戳一下页面
      if (this.maskShown) this.revealStage();
    })
  }

  build() {
    Stack() {
      /* ---------------- 播放层 ---------------- */
      Web({ src: J.HOME + this.curPid, controller: this.controller })
        .javaScriptAccess(true)
        .domStorageAccess(true)
        .databaseAccess(true)
        .fileAccess(true)
        .imageAccess(true)
        .onlineImageAccess(true)
        .mixedMode(MixedMode.All)
        .mediaPlayGestureAccess(false)   // 直播不该等一次点击才出声
        .zoomAccess(true)
        .userAgent(J.DESKTOP_UA)
        .javaScriptProxy({
          object: this.bridge,
          name: 'yspBridge',
          methodList: ['onStream', 'onBlocked', 'onPlay'],
          controller: this.controller
        })
        .onPageBegin(() => {
          /*
           * 导航一开始就是「站点准备画原始 PC 页面」的那一刻。
           * 这里把 Web 压透明，否则在铺满生效之前会先闪一下带导航栏、侧栏的原页面。
           */
          this.softArmed = false;
          this.js(J.STREAM_HOOK_JS);   // 尽早装钩子，抢在播放器发请求之前
          this.js(J.PLAY_EVENT_JS);    // 起播事件监听，抢在播放器出画面之前
          this.webAlpha = 0;
          this.webShown = false;
          this.armGuard();
        })
        .onPageEnd(() => {
          this.js(J.STREAM_HOOK_JS);   // onPageBegin 那次可能早于 document，这里补一次
          this.js(J.PLAY_EVENT_JS);    // 同上
          this.js(J.CALM_JS);          // 压掉触碰时冒出的灰色渐变
          this.js(J.MUTE_ON_JS);       // 新文档重新装静音钩子
          this.js(J.AGREE_GUARD_JS);   // 「没勾协议」的提示守卫
          this.startFillSoon();        // 新文档重新铺满
          this.softArmed = true;       // SPA 起来了，之后换台可以走软切
          this.startPlayWatch();
          this.queryLogin();
          // 注意：不在这里收遮罩 —— 页面加载完 ≠ 画面就位，收早了会露出站点原页面
        })
        .onInterceptRequest((event) => {
          return this.intercept(event.request.getRequestUrl());
        })
        .width('100%')
        .height('100%')
        .opacity(this.webAlpha)

      /* ---------------- 覆盖式工具条 ---------------- */
      Column() {
        this.topBar()

        // 中间留空：完全是穿透的，播放区里的页面控件（暂停、清晰度）照样点得到
        Column() {
        }
        .layoutWeight(1)
        .width('100%')
        .hitTestBehavior(HitTestMode.Transparent)

        if (this.panelOn) {
          this.bottomPanel()
        }
      }
      .width('100%')
      .height('100%')

      /* ---------------- 切台遮罩 ---------------- */
      if (this.maskShown) {
        this.loadMaskView()
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(C_BG)
  }
}
