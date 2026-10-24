'use strict';
const { app, BrowserWindow } = require('electron');
app.commandLine.appendSwitch('no-sandbox');
app.commandLine.appendSwitch('disable-gpu-sandbox');
app.commandLine.appendSwitch('disable-gpu');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');
app.userAgentFallback = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';

const URL_ = 'https://www.yangshipin.cn/tv/home?pid=' + (process.env.YSP_PID || '600108442');

const PROBE = `(function(){
  const out = { viewport:[innerWidth, innerHeight], devicePixelRatio:devicePixelRatio, videos:[] };
  document.querySelectorAll('video').forEach(function(v,i){
    const r = v.getBoundingClientRect();
    const chain = [];
    let el = v, depth = 0;
    while (el && el !== document.documentElement && depth < 9) {
      const rr = el.getBoundingClientRect();
      const cs = getComputedStyle(el);
      chain.push({
        i: depth,
        tag: el.tagName.toLowerCase(),
        id: el.id || '',
        cls: (el.className && el.className.toString ? el.className.toString() : '').slice(0,120),
        rect: [Math.round(rr.left), Math.round(rr.top), Math.round(rr.width), Math.round(rr.height)],
        pos: cs.position, overflow: cs.overflow, display: cs.display,
        flex: cs.flex, maxW: cs.maxWidth, maxH: cs.maxHeight
      });
      el = el.parentElement; depth++;
    }
    out.videos.push({
      i: i, rect:[Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
      w: v.videoWidth, h: v.videoHeight, paused: v.paused, readyState: v.readyState,
      objectFit: getComputedStyle(v).objectFit, chain: chain
    });
  });
  return out;
})()`;

app.whenReady().then(async () => {
  const win = new BrowserWindow({
    show: false, width: 1366, height: 846,
    webPreferences: { backgroundThrottling: false, offscreen: false },
  });
  win.webContents.setUserAgent(app.userAgentFallback);
  const wc = win.webContents;
  wc.on('console-message', (_e, _l, m) => { if (process.env.YSP_DEBUG) console.log('[page]', m); });
  try {
    await wc.loadURL(URL_);
  } catch (e) {
    console.log('LOAD_ERR', e.message);
  }
  setTimeout(async () => {
    try {
      const info = await wc.executeJavaScript(PROBE, true);
      console.log('PROBE_RESULT ' + JSON.stringify(info));
    } catch (e) {
      console.log('PROBE_ERR ' + e.message);
    }
    app.exit(0);
  }, 16000);
});
