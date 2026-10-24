# -*- coding: utf-8 -*-
"""探央视频直播页 DOM 里的「当前节目信息」——给电视端底部信息栏找数据源。

用法：python tools/probe_epg.py [pid]
产出：tmp/epg_probe.json（候选元素 + 整页节目相关文本）
"""
import json
import os
import sys

from playwright.sync_api import sync_playwright

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "tmp", "epg_probe.json")

PID = sys.argv[1] if len(sys.argv) > 1 else "600108442"
URL = "https://www.yangshipin.cn/tv/home?pid=" + PID

SCAN = r"""
(function(){
  var kw = ['正在播','当前节目','节目单','直播中','正在直播','播出','回看','预告','今日'];
  var hits = [];
  var seen = {};
  var all = document.querySelectorAll('body *');
  for (var i = 0; i < all.length; i++) {
    var e = all[i];
    if (e.children.length) continue;
    var t = (e.innerText || e.textContent || '').trim();
    if (!t || t.length > 80) continue;
    for (var k = 0; k < kw.length; k++) {
      if (t.indexOf(kw[k]) >= 0) {
        var path = [];
        for (var p = e; p && p.tagName !== 'BODY'; p = p.parentElement) {
          path.unshift(p.tagName.toLowerCase() + (p.className ? '.' + ('' + p.className).trim().split(/\s+/).join('.') : ''));
        }
        var key = path.join('>') + '|' + t;
        if (seen[key]) break;
        seen[key] = 1;
        hits.push({txt: t, path: path.slice(-4).join(' > ')});
        break;
      }
    }
  }
  return hits.slice(0, 80);
})()
"""

DUMP = r"""
(function(){
  var out = {title: document.title, url: location.href};
  var v = document.querySelector('video');
  out.video = v ? {src: (v.currentSrc||'').slice(0,120), w: v.videoWidth, h: v.videoHeight} : null;
  var grab = ['player-info','live-info','program','epg','schedule','programme','now-play'];
  var found = [];
  var all = document.querySelectorAll('[class]');
  for (var i = 0; i < all.length && found.length < 60; i++) {
    var c = ('' + all[i].className).toLowerCase();
    for (var j = 0; j < grab.length; j++) {
      if (c.indexOf(grab[j]) >= 0) {
        found.push({cls: all[i].className, txt: (all[i].innerText||'').trim().slice(0,120)});
        break;
      }
    }
  }
  out.candidates = found;
  return out;
})()
"""


def main():
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with sync_playwright() as p:
        b = p.chromium.launch(channel="chrome", headless=True,
                              args=["--autoplay-policy=no-user-gesture-required"])
        pg = b.new_page(viewport={"width": 1440, "height": 810},
                        user_agent=("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                                    "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"))
        pg.goto(URL, wait_until="domcontentloaded", timeout=90000)
        pg.wait_for_timeout(15000)
        try:
            hits = pg.evaluate(SCAN)
        except Exception as e:
            hits = ["err: " + str(e)]
        try:
            dump = pg.evaluate(DUMP)
        except Exception as e:
            dump = {"err": str(e)}
        pg.screenshot(path=os.path.join(ROOT, "tmp", "epg_page.png"))
        b.close()

    data = {"pid": PID, "url": URL, "hits": hits, "dump": dump}
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print(json.dumps(data, ensure_ascii=False, indent=2)[:6000])


if __name__ == "__main__":
    main()
