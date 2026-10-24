/*
 * 页面 → 原生 的回传口（鸿蒙版）。
 *
 * 对应 Android 版的 StreamBridge（那个用 @JavascriptInterface 注解的私有类）。
 * 在鸿蒙里，它通过 Web 组件的 javaScriptProxy 注入成页面的 window.yspBridge，
 * 页面侧的调用写法一模一样：
 *
 *     window.yspBridge.onStream(pid, playurl, defn, via)
 *     window.yspBridge.onBlocked(pid, kind)
 *     window.yspBridge.onPlay(pid)
 *
 * 三条路各管一件事（与 Android 版一一对应）：
 *   onStream   —— 页面把 take 到的 playurl 交上来（STREAM_HOOK_JS 里钩的）
 *   onBlocked  —— 站点明说这台不给看（VIP 专享 / 无信号）
 *   onPlay     —— 页面里的播放器真的推出画面了（PLAY_EVENT_JS 里钩的，撤遮罩主路径）
 *
 * ⚠️ 注入对象的方法不能是异步的，参数只支持基本类型 —— 所以我们全用 string。
 *    回调进来时已在 UI 线程，可以直接改状态。
 */

export type OnStreamFn = (pid: string, url: string, defn: string, via: string) => void;
export type OnBlockedFn = (pid: string, kind: string) => void;
export type OnPlayFn = (pid: string) => void;

export class StreamBridge {
  onStreamFn: OnStreamFn | null = null;
  onBlockedFn: OnBlockedFn | null = null;
  onPlayFn: OnPlayFn | null = null;

  /** 页面拿到了当前台的取流地址 */
  onStream(pid: string, url: string, defn: string, via: string): void {
    const f = this.onStreamFn;
    if (f !== null) f(pid, url, defn, via);
  }

  /** 站点明说这台不给看 */
  onBlocked(pid: string, kind: string): void {
    const f = this.onBlockedFn;
    if (f !== null) f(pid, kind);
  }

  /** 页面里的视频真的在跑了（事件驱动） */
  onPlay(pid: string): void {
    const f = this.onPlayFn;
    if (f !== null) f(pid);
  }
}
