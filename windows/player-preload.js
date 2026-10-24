'use strict';

/*
 * 播放页 preload（隔离世界）。
 *
 * 注入到页面里的浮层控件（全屏换台条）跑在主世界，拿不到 ipcRenderer，
 * 所以这里用 contextBridge 在主世界挂一个极小的入口 window.__yspTv，
 * 页面里的按钮一按就转成 IPC 通知主进程。
 * 只暴露一个动作字符串，不暴露任何文件/网络能力。
 */

const { contextBridge, ipcRenderer } = require('electron');

const ALLOW = ['prev', 'next', 'exitfs', 'login'];

contextBridge.exposeInMainWorld('__yspTv', {
  ui: (action) => {
    const a = String(action || '');
    if (ALLOW.indexOf(a) < 0) return;
    try {
      ipcRenderer.send('tv:player-ui', a);
    } catch (_) {}
  },
});
