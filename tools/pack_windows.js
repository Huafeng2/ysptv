'use strict';
/* 把 Electron 运行时 + 应用代码打成一个免安装的「央视频TV」文件夹 */

const fs = require('fs');
const path = require('path');
const rcedit = require('rcedit');

const ROOT = path.resolve(__dirname, '..');
const SRC = path.join(ROOT, 'deps', 'node_modules', 'electron', 'dist');
const OUT = process.env.YSPTV_OUT || './央视频TV';
const APP = path.join(ROOT, 'windows');
const APK = path.join(ROOT, 'dist', '直播电视台.apk');
const APK_DST = process.env.YSPTV_APK_OUT || './央视频TV-安卓.apk';

const EXE_NAME = '央视频TV.exe';

function rm(p) {
  if (fs.existsSync(p)) fs.rmSync(p, { recursive: true, force: true });
}

(async () => {
  console.log('1) 复制 Electron 运行时 ->', OUT);
  rm(OUT);
  fs.mkdirSync(OUT, { recursive: true });
  fs.cpSync(SRC, OUT, { recursive: true });

  console.log('2) 清理默认应用');
  rm(path.join(OUT, 'resources', 'default_app.asar'));

  console.log('3) 写入应用代码');
  const appDir = path.join(OUT, 'resources', 'app');
  fs.mkdirSync(appDir, { recursive: true });
  for (const f of ['main.js', 'preload.js', 'channels.json', 'icon.png', 'icon.ico']) {
    fs.copyFileSync(path.join(APP, f), path.join(appDir, f));
  }
  fs.cpSync(path.join(APP, 'ui'), path.join(appDir, 'ui'), { recursive: true });

  const pkg = JSON.parse(fs.readFileSync(path.join(APP, 'package.json'), 'utf8'));
  delete pkg.devDependencies;
  delete pkg.scripts;
  pkg.main = 'main.js';
  fs.writeFileSync(path.join(appDir, 'package.json'), JSON.stringify(pkg, null, 2));

  console.log('4) 重命名主程序');
  const oldExe = path.join(OUT, 'electron.exe');
  const newExe = path.join(OUT, EXE_NAME);
  fs.renameSync(oldExe, newExe);

  console.log('5) 写入图标与版本信息');
  try {
    await rcedit(newExe, {
      icon: path.join(APP, 'icon.ico'),
      'file-version': '1.0.0.0',
      'product-version': '1.0.0.0',
      'version-string': {
        CompanyName: 'Home',
        FileDescription: 'Yangshipin TV Player',
        ProductName: 'YangshipinTV',
        OriginalFilename: 'YangshipinTV.exe',
      },
    });
    console.log('   rcedit ok');
  } catch (e) {
    console.log('   rcedit failed (exe 图标仍为默认):', e.message);
  }

  console.log('6) 写入兼容模式启动脚本');
  fs.writeFileSync(
    path.join(OUT, '兼容模式启动.bat'),
    [
      '@echo off',
      'rem 若正常启动画面异常，用这个（关闭硬件加速）',
      'start "" "%~dp0' + EXE_NAME + '" --disable-gpu --disable-gpu-compositing',
      '',
    ].join('\r\n'),
    { encoding: 'latin1' }
  );

  console.log('7) 复制安卓安装包');
  fs.mkdirSync(path.dirname(APK_DST), { recursive: true });
  fs.copyFileSync(APK, APK_DST);

  const size = (p) => (fs.statSync(p).size / 1024 / 1024).toFixed(1) + ' MB';
  console.log('\n=== 产出 ===');
  console.log(EXE_NAME, '->', newExe, size(newExe));
  console.log('文件夹体积:', sizeDir(OUT));
  console.log('安卓安装包 ->', APK_DST, size(APK_DST));
  console.log('PACK_OK');
})().catch((e) => {
  console.error('PACK_FAIL', e);
  process.exit(1);
});

function sizeDir(dir) {
  let total = 0;
  const stack = [dir];
  while (stack.length) {
    const d = stack.pop();
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) stack.push(p);
      else total += fs.statSync(p).size;
    }
  }
  return (total / 1024 / 1024).toFixed(1) + ' MB';
}
