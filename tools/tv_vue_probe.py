# -*- coding: utf-8 -*-
import json, time, urllib.request, sys
import websocket
PORT = 9334
raw = urllib.request.urlopen("http://127.0.0.1:%d/json" % PORT, timeout=8).read()
ws_url = [t["webSocketDebuggerUrl"] for t in json.loads(raw) if t.get("type") == "page"][0]
ws = websocket.create_connection(ws_url, timeout=30, suppress_origin=True)
ws.send(json.dumps({"id": 1, "method": "Runtime.enable"})); time.sleep(0.4)

def ev(expr, i):
    ws.send(json.dumps({"id": i, "method": "Runtime.evaluate",
                        "params": {"expression": expr, "returnByValue": True}}))
    while True:
        m = json.loads(ws.recv())
        if m.get("id") == i:
            r = m.get("result", {}).get("result", {})
            return r.get("value", r.get("description"))

print("1) Vue 版本线索:", ev("""(function(){
  var a=document.querySelector('#app');
  var out={ hasApp:!!a };
  if(a){ out.v2 = !!a.__vue__; out.v3 = !!a.__vue_app__; out.v3root = !!(a.__vue_app__&&a.__vue_app__.config); }
  out.vue2global = !!window.Vue;
  out.keys = a? Object.keys(a).filter(function(k){return k.indexOf('__')===0;}).join(',') : '';
  return JSON.stringify(out);
})()""", 10))

print("2) 能否拿到 router:", ev("""(function(){
  var a=document.querySelector('#app');
  var tries=[];
  function probe(o,label){
    try{ if(o&&o.$router){ tries.push(label+' -> $router OK'); return o.$router; } }catch(e){}
    return null;
  }
  var r=probe(a&&a.__vue__,'app.__vue__');
  if(!r && a&&a.__vue_app__){ r=probe(a.__vue_app__,'app.__vue_app__'); 
     if(!r && a.__vue_app__.config&&a.__vue_app__.config.globalProperties) r=probe(a.__vue_app__.config.globalProperties,'globalProperties'); }
  return JSON.stringify({found: !!r, detail: tries, routes: r&&r.getRoutes? r.getRoutes().map(function(x){return x.path;}).slice(0,40):null});
})()""", 11))

print("3) 全局播放器对象:", ev("""(function(){
  var ks=Object.keys(window).filter(function(k){
    return /cmg|cctv|ysp|player|hls|CCTVVideo|three|VConsole|qt|QRCode/i.test(k);
  });
  return JSON.stringify(ks);
})()""", 12))
