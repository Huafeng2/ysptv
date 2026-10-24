# 直播电视台

央视频电视台直播客户端。**一套 JS 资产，三端复用**。

换台面板、取流钩子、铺满脚本、频道表全是纯 JS，三端共用同一份源码——改一处，三端同时生效。资产复用的完整对照表在 `harmony/鸿蒙版-编译安装说明.md` 里。

## 三端

| 端 | 技术栈 | 目录 | 产物 |
|---|---|---|---|
| 安卓手机 / 安卓 TV | Java + WebView，不走 Gradle | `android/` | `dist/直播电视台.apk` |
| Windows 桌面 | Electron | `windows/` | 免安装便携目录 |
| 鸿蒙 | ArkTS（HarmonyOS NEXT） | `harmony/` | `.hap` |

纯血鸿蒙不再带 AOSP 兼容层，APK 装不上去，所以鸿蒙版是原生重写而不是换壳。为什么能低成本平移，见 `harmony/鸿蒙版-编译安装说明.md`。

## 目录

```
android/     Java 源码、资源、assets（频道表 / 注入脚本）
windows/     Electron 主进程、preload、UI、使用说明
harmony/     ArkTS 工程
tools/       构建脚本与调试工具
assets-base64/  图标资源，见下节
```

## 图标资源

仓库里的 PNG / ICO 存成了 base64 文本，放在 `assets-base64/`。二进制文件不适合走文本提交流程，所以换了个形式存。clone 之后跑一次：

```bash
python tools/restore-assets.py
```

图标会还原到各自原始路径，`manifest.json` 里记着路径、字节数和校验值。

## 构建

### 安卓 APK（不依赖 Gradle）

一条链走到头：aapt2 编译资源 → javac 编字节码 → d8 转 dex → 塞进 APK → zipalign → apksigner。

```bash
export ANDROID_SDK=/path/to/android-sdk   # 需 build-tools 34.0.0 与 platform 34
export JAVA_HOME=/path/to/jdk-17
export YSPTV_STORE_PASS=你的密钥库口令
./tools/build_apk.sh
```

几个约定：

- 签名密钥**不在仓库里**。首次构建会在 `android/signing/` 下自动生成一把，之后务必备份——换钥匙会让已装的版本无法覆盖升级。
- 已经有密钥的话，用 `YSPTV_KEYSTORE` 指过去。
- 构建缓存默认放在 `buildcache/`，需要另置时用 `YSPTV_BUILD_CACHE`。

### Windows

```bash
cd windows && npm install
```

打包用 `tools/pack_windows.sh`（或 `tools/pack_windows.js`）。快捷键、登录、卸载等说明在 `windows/使用说明.txt`。

### 鸿蒙

用 DevEco Studio 打开 `harmony/`，具体步骤见 `harmony/鸿蒙版-编译安装说明.md`。

## 说明

- 本工具只是把官网页面装进一个应用窗口，外加一个换台面板；不解析、不转存、不代理任何视频流。
- 需要会员的频道，在应用内登录后观看。
- `buildcache/`、`deps/`、`out/`、`dist/` 这些构建中间产物不入库。
- 部分开发期本机调试脚本（adb 探针、桌面截图工具）依赖具体环境，未随仓库发布。
