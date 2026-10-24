'use strict';
/*
 * 预览专用 preload：给外壳界面（ui/index.html）喂一份假的 window.tv，
 * 让它在没有主进程的情况下也能完整渲染 —— 用于设计稿截图与视觉回归。
 * 只读 channels.json，不做任何真实播放/网络操作。
 */
const fs = require('fs');
const path = require('path');
const { contextBridge } = require('electron');

const CFG_PATH = path.join(__dirname, '..', 'windows', 'channels.json');
let cfg = { groups: [], fill: true, lastPid: '600001859' };
try { cfg = JSON.parse(fs.readFileSync(CFG_PATH, 'utf8')); } catch (e) {}
cfg.fill = process.env.PREVIEW_FILL !== '0';
cfg.lastPid = process.env.PREVIEW_PID || '600001859';

const handlers = {};
const calls = [];
const noop = () => {};
const rec = (name) => (arg) => { calls.push([name, arg]); };
const on = (ch, cb) => {
  (handlers[ch] = handlers[ch] || []).push(cb);
  return () => {};
};

contextBridge.exposeInMainWorld('tv', {
  init: () => Promise.resolve(cfg),
  on,
  play: rec('play'), reload: rec('reload'), hardReload: rec('hardReload'),
  back: rec('back'), external: rec('external'), immersive: rec('immersive'),
  setFill: rec('setFill'), fit: rec('fit'), zoom: rec('zoom'), devtools: rec('devtools'),
  login: rec('login'), logout: rec('logout'),
  winMin: rec('winMin'), winMax: rec('winMax'), winClose: rec('winClose'),
  // 只有截图脚本会用：手动触发一次主进程事件 / 读回调用记录
  __fire: (ch, payload) => { (handlers[ch] || []).forEach((f) => { try { f(payload); } catch (e) {} }); },
  __calls: () => calls.slice(),
  __resetCalls: () => { calls.length = 0; },
});
