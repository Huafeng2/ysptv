/*
 * 窄视口验证：安卓 WebView 也是 Chromium，且同样用桌面 UA 打开央视频 PC 直播页。
 * 这里在 486x835（手机竖屏播放区大小）的窗口里加载同一个页面、注入同一份 fill.js，
 * 前后各截一张图，用来判断「铺满」在窄屏下到底能不能把站点的导航/节目单/日期条清掉。
 *
 * 用法：electron tools/probe_narrow.js [输出png] [宽] [高]
 */
const { app, BrowserWindow } = require('electron');
const fs = require('fs');
const path = require('path');

const FILL = fs.readFileSync(path.join(__dirname, '..', 'windows', 'ui', 'fill.js'), 'utf8');
const OUT = process.argv[2] || path.join(__dirname, '..', 'preview', 'android-narrow.png');
const W = Number(process.argv[3] || 486);
const H = Number(process.argv[4] || 835);

app.commandLine.appendSwitch('no-sandbox');
app.disableHardwareAcceleration === undefined; // noop

function log() {
  console.log('[narrow]', ...arguments);
}

app.whenReady().then(() => {
  const win = new BrowserWindow({
    width: W,
    height: H,
    useContentSize: true,
    frame: false,
    show: true,
    backgroundColor: '#000000',
    webPreferences: {
      contextIsolation: false,
      nodeIntegration: false,
      backgroundThrottling: false,
      autoplayPolicy: 'no-user-gesture-required',
    },
  });

  const wc = win.webContents;
  wc.setUserAgent(
    'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36'
  );

  const probe = () =>
    wc.executeJavaScript(
      '(function(){var v=document.querySelector("video");var out={vw:innerWidth,vh:innerHeight,video:null};' +
        'if(v){var r=v.getBoundingClientRect();out.video=[Math.round(r.x),Math.round(r.y),Math.round(r.width),Math.round(r.height)];}' +
        'var nav=document.querySelector(".win-header,.winD-header,.nav-box,header");' +
        'out.navVisible=!!(nav&&nav.getBoundingClientRect().height>0);' +
        'out.bodyH=document.body.scrollHeight;return JSON.stringify(out);})()',
      true
    );

  wc.on('did-finish-load', () => {
    log('loaded');
    setTimeout(async () => {
      try {
        log('before ->', await probe());
        fs.writeFileSync(OUT.replace(/\.png$/i, '-before.png'), (await wc.capturePage()).toPNG());

        const r = await wc.executeJavaScript(FILL + ";window.__yspFill(true)", true);
        log('fill ->', r);

        await new Promise((res) => setTimeout(res, 3500));
        log('after  ->', await probe());
        fs.writeFileSync(OUT, (await wc.capturePage()).toPNG());
        log('saved', OUT);
      } catch (e) {
        log('failed:', e.message);
      }
      app.exit(0);
    }, 9000);
  });
});
