# iOS 版（未签名 IPA）

央视频直播页的 iOS 外壳：WKWebView + 铺满脚本 + 换台面板。
与 `android/`、`windows/` 共用同一份 `fill.js` 和频道表。

## 为什么仓库里没有 .xcodeproj

工程由 [XcodeGen](https://github.com/yonaskolb/XcodeGen) 从 `project.yml` 现生成。
`.xcodeproj/project.pbxproj` 是上百行的 plist，多人改必冲突；而 `project.yml` 一眼能读完，
加文件、改包名、调版本都只改一处。

## 构建

IPA 只能由 macOS 上的 Xcode 产出，Windows / Linux 编不出来。

**方式一：GitHub Actions（推荐，不用 Mac）**

推送到 `main` 且改到 `ios/**` 时自动跑，也可以在 Actions 页面手动 `Run workflow`。
产物在 workflow 的 Artifacts 里：`ysptv-ipa` → `ysptv-x.y.z-unsigned.ipa`。

**方式二：本机 Mac**

```bash
brew install xcodegen
cd ios
xcodegen generate
open YsptvTV.xcodeproj      # Xcode 里选自己的开发者账号，直接跑真机
```

命令行出未签名包：

```bash
xcodebuild -project YsptvTV.xcodeproj -scheme YsptvTV \
  -configuration Release -sdk iphoneos -derivedDataPath build \
  CODE_SIGNING_ALLOWED=NO build
mkdir -p Payload && cp -R build/Build/Products/Release-iphoneos/YsptvTV.app Payload/
zip -qry ysptv-unsigned.ipa Payload
```

## 装到 iPhone / iPad

未签名包不能直接装，需要用自己的 Apple ID 签一次：

1. **爱思助手**（Windows 就有）：工具箱 → IPA 签名 → 选包 → 登录 Apple ID → 签名 → 安装。
   免费账号签出来的有效期 7 天，到期重签。
2. **Sideloadly**（Win/Mac）：拖入 ipa，填 Apple ID，Start。
3. 有付费开发者账号（$99/年）的话，Xcode 里直接 `Command + R` 装，有效期 1 年。

签完首次打开若提示「不受信任的开发者」：
`设置 → 通用 → VPN与设备管理 → 开发者App → 信任`。

## 实现要点

| 位置 | 作用 |
|---|---|
| `ViewController.swift` | WKWebView 全屏、注入脚本、换台遮罩、起播回传 |
| `ChannelPanel.swift` | 右侧滑出的频道面板（4 组 61 台） |
| `Channels.swift` | 频道表模型，`channels.json` 跟包走 |
| `fill.js` | 与安卓/Windows **同一份**，把播放器铺满并藏掉站点侧栏 |
| `Info.plist` | 允许 http 媒体流、后台音频、全向旋转 |

换台走 SPA 软切：只改路由的 `pid` 参数，不重载文档。整页重载要重新下载解析几 MB 的
JS，电视上实测 4 秒多；软切只有网页自己换台的时间。

UA 用的是 **iPad Safari**。iPhone UA 会被站点降级到移动版（没有 `/tv/home` 结构），
纯桌面 UA 又会走 hls.js（MSE，iOS 不支持）。iPad 是唯一同时满足「拿到完整页面」和
「走原生 HLS」的一档 —— 见 `ViewController.userAgent`。

## 已知限制

- 未签名，必须自行签名安装。
- 站点改版可能让 `fill.js` 的 DOM 判据失效（表现：画面不铺满）。此时 `fill.js` 返回
  `no-video`，播放本身不受影响。
- 登录态的 Cookie 存在 WKWebsiteDataStore，卸载即丢。
