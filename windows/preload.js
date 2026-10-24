'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('tv', {
  init: () => ipcRenderer.invoke('tv:init'),
  play: (pid) => ipcRenderer.send('tv:play', pid),
  reload: () => ipcRenderer.send('tv:reload'),
  hardReload: () => ipcRenderer.send('tv:hard-reload'),
  back: () => ipcRenderer.send('tv:back'),
  external: () => ipcRenderer.send('tv:external'),
  immersive: (on) => ipcRenderer.send('tv:immersive', on),
  setFill: (on) => ipcRenderer.send('tv:fill', on),
  fit: () => ipcRenderer.send('tv:fit'),
  zoom: (d) => ipcRenderer.send('tv:zoom', d),
  devtools: () => ipcRenderer.send('tv:devtools'),
  login: () => ipcRenderer.send('tv:login'),
  logout: () => ipcRenderer.send('tv:logout'),

  winMin: () => ipcRenderer.send('win:min'),
  winMax: () => ipcRenderer.send('win:max'),
  winClose: () => ipcRenderer.send('win:close'),

  on: (channel, cb) => {
    const allow = [
      'tv:current',
      'tv:loading',
      'tv:error',
      'tv:title',
      'tv:nav',
      'tv:step',
      'tv:fill-state',
      'tv:immersive',
      'tv:login-state',
      'tv:fullscreen',
      'tv:maximized',
      'tv:zoom-level',
    ];
    if (!allow.includes(channel)) return () => {};
    const h = (_e, payload) => cb(payload);
    ipcRenderer.on(channel, h);
    return () => ipcRenderer.removeListener(channel, h);
  },
});
