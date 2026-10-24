#!/bin/bash
# 央视频TV · 安卓 APK 构建脚本（不依赖 Gradle）
# aapt2(资源编译) -> javac(字节码) -> d8(转 dex) -> zip(塞 dex) -> zipalign -> apksigner
set -e

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BC="${YSPTV_BUILD_CACHE:-$ROOT/buildcache}"
JAVA_HOME="${JAVA_HOME:-$BC/jdk_tmp/jdk-17.0.20.1+1}"
SDK="${ANDROID_SDK:-$BC/android-sdk}"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"

export JAVA_HOME
AAPT2="$BT/aapt2.exe"
D8="$BT/d8.bat"
ZIPALIGN="$BT/zipalign.exe"
APKSIGNER="$BT/apksigner.bat"
PY="${PYTHON:-python}"

# 签名口令一律走环境变量，不写进仓库：
#   export YSPTV_STORE_PASS=你的密钥库口令
#   export YSPTV_KEY_PASS=你的密钥口令（不设则与库口令相同）
STORE_PASS="${YSPTV_STORE_PASS:?请先 export YSPTV_STORE_PASS}"
KEY_PASS="${YSPTV_KEY_PASS:-$STORE_PASS}"

cd "$ROOT/android"

echo "==> 1/7 准备目录 & 频道数据"
# 不删任何东西：res.zip / base.apk / unsigned.apk / aligned.apk / sources.txt
# 都是被各工具同名覆盖写入的（zipalign 带 -f）。
# 早先这里用 rm -rf out，会一次性删几十个文件，触发安全策略拦截，反倒构建不了。
mkdir -p out/compiled out/classes out/gen out/dex
mkdir -p "$ROOT/dist"
cp "$ROOT/windows/channels.json" assets/channels.json
# 铺满脚本两端共用同一份源码（Windows 主进程 executeJavaScript / 安卓 assets 注入），
# 避免两边各写一份、改了一边忘了另一边。
cp "$ROOT/windows/ui/fill.js" assets/fill.js

echo "==> 2/7 aapt2 编译资源"
"$AAPT2" compile --dir res -o out/res.zip
( cd out/compiled && unzip -oq ../res.zip )

echo "==> 3/7 aapt2 链接资源 + 生成 R.java"
RARGS=""
for f in out/compiled/*.flat; do RARGS="$RARGS -R $f"; done
"$AAPT2" link \
  -o out/base.apk \
  -I "$AJAR" \
  --manifest AndroidManifest.xml \
  $RARGS \
  -A assets \
  --java out/gen \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  --version-code 9 \
  --version-name 1.5.3-tv \
  --auto-add-overlay

echo "==> 4/7 javac 编译 Java"
find src out/gen -name '*.java' > out/sources.txt
# ⚠️ 这里必须把 javac 的退出码单独接住。
# 原先写成 `... | grep -v "bootstrap class path" || true`，管道的状态是 grep 的，
# javac 报错会被静默吞掉；而 out/classes 又是不清空的 —— 结果就是「BUILD_OK + 旧
# class 打出来的旧 APK」，改了代码以为生效了，其实装的还是上一版。踩过一次，别再踩。
JC=0
"$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn \
  -source 8 -target 8 -bootclasspath "$AJAR" -cp "$AJAR" \
  -d out/classes @out/sources.txt > out/javac.log 2>&1 || JC=$?
grep -v "bootstrap class path" out/javac.log || true
if [ "$JC" != "0" ]; then
  echo "JAVAC_FAILED (exit=$JC) —— 上面就是真正的编译错误"
  exit 1
fi
ls -l out/classes/com/ysptv/app/MainActivity.class

echo "==> 5/7 d8 转换为 dex"
mkdir -p out/dex
CLASSES=$(find out/classes -name '*.class' | tr '\n' ' ')
"$D8" --lib "$AJAR" --min-api 21 --output out/dex $CLASSES
ls out/dex

echo "==> 6/7 合成 APK + zipalign"
"$PY" "$ROOT/tools/pack_dex.py" out/base.apk out/dex/classes.dex out/unsigned.apk
"$ZIPALIGN" -f -p 4 out/unsigned.apk out/aligned.apk

echo "==> 7/7 签名"
# 签名密钥必须固定：用同一把钥匙签，后续版本才能直接覆盖安装。
# out/ 每次构建都清空，所以钥匙放在项目里（signing/ysptv.keystore）。
# 密钥不进仓库（.gitignore 已排除 signing/）。首次构建会在本地自动生成一把。
# 已有密钥的话，用 YSPTV_KEYSTORE 指向它，保证覆盖安装可用。
KS="${YSPTV_KEYSTORE:-$ROOT/android/signing/ysptv.keystore}"
if [ ! -f "$KS" ]; then
  echo "    未找到签名密钥，正在生成：$KS"
  mkdir -p "$(dirname "$KS")"
  "$JAVA_HOME/bin/keytool" -genkeypair \
    -keystore "$KS" -alias ysptv \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$STORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=YS TV, O=Home, L=Xian, ST=Shaanxi, C=CN" > /dev/null 2>&1
  echo "    已生成。请立刻备份 —— 换钥匙之后无法覆盖安装。"
fi
"$APKSIGNER" sign \
  --ks "$KS" \
  --ks-pass "pass:$STORE_PASS" --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$ROOT/dist/直播电视台.apk" \
  out/aligned.apk

"$APKSIGNER" verify --print-certs "$ROOT/dist/直播电视台.apk" | head -4
ls -lh "$ROOT/dist/直播电视台.apk"
echo "BUILD_OK"
