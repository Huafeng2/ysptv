#!/bin/bash
# 组装 Windows 免安装版：写入应用代码 + 重命名主程序 + 写图标/版本信息
set -e

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${YSPTV_OUT:-$HOME/Apps/央视频TV}"
APP="$ROOT/windows"
EXE="央视频TV.exe"

echo "==> 1/5 清理默认应用"
rm -f "$OUT/resources/default_app.asar"

echo "==> 2/5 写入应用代码"
mkdir -p "$OUT/resources/app"
# 注意：player-preload.js 是页内浮层换台条回主进程的唯一通道，漏拷 = 全屏换台条点不动
cp "$APP/main.js" "$APP/preload.js" "$APP/player-preload.js" "$APP/channels.json" \
   "$APP/package.json" "$APP/icon.png" "$APP/icon.ico" "$OUT/resources/app/"
rm -rf "$OUT/resources/app/ui"
cp -r "$APP/ui" "$OUT/resources/app/ui"
for f in main.js preload.js player-preload.js channels.json package.json; do
  [ -f "$OUT/resources/app/$f" ] || { echo "!! 缺少 $f，打包中止"; exit 1; }
done

echo "==> 3/5 重命名主程序"
if [ -f "$OUT/electron.exe" ]; then
  mv -f "$OUT/electron.exe" "$OUT/$EXE"
fi
ls "$OUT/$EXE"

echo "==> 4/5 写入图标与版本信息"
env -u ELECTRON_RUN_AS_NODE NODE_PATH="$ROOT/deps/node_modules" node -e '
const rcedit=require("rcedit");
const [exe,ico]=process.argv.slice(1);
rcedit(exe,{
  icon:ico,
  "file-version":"1.0.0.0",
  "product-version":"1.0.0.0",
  "version-string":{
    CompanyName:"Home",
    FileDescription:"Yangshipin TV Live Player",
    ProductName:"YangshipinTV",
    OriginalFilename:"YangshipinTV.exe"
  }
}).then(()=>console.log("rcedit ok")).catch(e=>console.log("rcedit failed:",e.message));
' "$OUT/$EXE" "$APP/icon.ico"

echo "==> 5/5 备用启动脚本 + 安卓安装包"
rm -f "$OUT/兼容模式启动.bat"
printf '@echo off\r\nrem Try the standard Chromium sandbox (more secure; may show a blank player here).\r\nset YSP_STANDARD_SANDBOX=1\r\nstart "" "%%~dp0%s"\r\n' "$EXE" > "$OUT/标准沙箱启动.bat"
# 使用说明以 windows/ 下的副本为准（源码是唯一权威），避免应用目录里的说明成为重装即丢的孤本
cp "$APP/使用说明.txt" "$OUT/使用说明.txt"
cp "$ROOT/dist/直播电视台.apk" "$(dirname "$OUT")/央视频TV-安卓.apk"

du -sh "$OUT"
ls -la "$(dirname "$OUT")"
echo "PACK_OK"
