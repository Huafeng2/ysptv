# -*- coding: utf-8 -*-
"""第二轮：定位「当前节目名」的 DOM 结构 + 抓 EPG 相关网络请求。

产出：tmp/epg2.json / tmp/epg2_net.txt
"""
import json
import os
import sys

from playwright.sync_api import sync_playwright

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PID = sys.argv[1] if len(sys.argv) > 1 else "600108442"
URL = "https://www.yangshipin.cn/tv/home?pid=" + PID

JS = r"""
(function(){
  function pathOf(e){
    var a=[];
    for(var p=e;p&&p.tagName!=='BODY';p=p.parentElement){
      a.unshift(p.tagName.toLowerCase()+(p.className?'.'+(''+p.className).trim().split(/\s+/).join('.'):''));
    }
    return a.join(' > ');
  }
  var out={};
  var all=document.querySelectorAll('*');
  var btn=null;
  for(var i=0;i<all.length;i++){
    var e=all[i];
    if(e.children.length===0 && (e.innerText||'').trim()==='节目单'){ btn=e; break; }
  }
  if(btn){
    out.btnPath=pathOf(btn);
    var box=btn.parentElement;
    for(var k=0;k<3&&box;k++){ out['box'+k]=box.outerHTML.slice(0,2500); box=box.parentElement; }
  }
  var cands=[];
  for(var i=0;i<all.length;i++){
    var c=(''+all[i].className);
    if(!c||c==='undefined') continue;
    if(/program|cur-?play|now|title|epg|schedule|date-?bar|list-?title/i.test(c)){
      var t=(all[i].innerText||'').trim();
      if(t && t.length<200) cands.push({cls:c, tag:all[i].tagName, txt:t.slice(0,150)});
      if(cands.length>70) break;
    }
  }
  out.cands=cands;
  return out;
})()
"""


def main():
    net = []
    with sync_playwright() as p:
        b = p.chromium.launch(channel="chrome", headless=True,
                              args=["--autoplay-policy=no-user-gesture-required"])
        pg = b.new_page(viewport={"width": 1440, "height": 810},
                        user_agent=("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                                    "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"))

        def on_resp(r):
            u = r.url
            if any(k in u for k in ("program", "epg", "schedule", "playbill", "live_info", "get_live")):
                net.append(u)

        pg.on("response", on_resp)
        pg.goto(URL, wait_until="domcontentloaded", timeout=90000)
        pg.wait_for_timeout(15000)
        data = pg.evaluate(JS)
        pg.screenshot(path=os.path.join(ROOT, "tmp", "epg2_page.png"), full_page=False)
        b.close()

    with open(os.path.join(ROOT, "tmp", "epg2.json"), "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    with open(os.path.join(ROOT, "tmp", "epg2_net.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(net))
    print("=== NET ===")
    print("\n".join(net) or "(空)")
    print("=== btnPath ===")
    print(data.get("btnPath", "(没找到节目单按钮)"))
    print("=== box0 ===")
    print((data.get("box0") or "")[:2500])


if __name__ == "__main__":
    main()
