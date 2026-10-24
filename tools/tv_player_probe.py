# -*- coding: utf-8 -*-
import json, time, urllib.request
import websocket
PORT = 9334
raw = urllib.request.urlopen("http://127.0.0.1:%d/json" % PORT, timeout=8).read()
ws_url = [t["webSocketDebuggerUrl"] for t in json.loads(raw) if t.get("type") == "page"][0]
ws = websocket.create_connection(ws_url, timeout=30, suppress_origin=True)
ws.send(json.dumps({"id": 1, "method": "Runtime.enable"})); time.sleep(0.4)

def ev(expr, i):
    ws.send(json.dumps({"id": i, "method": "Runtime.evaluate",
                        "params": {"expression": expr, "returnByValue": True}}))
    ws.settimeout(0.5)
    end = time.time() + 15
    while time.time() < end:
        try:
            m = json.loads(ws.recv())
        except Exception:
            continue
        if m.get("id") == i:
            r = m.get("result", {}).get("result", {})
            return r.get("value", r.get("description"))
    return "(超时)"

print("YspPlayer      :", ev("typeof window.YspPlayer + ' | ' + (window.YspPlayer? Object.keys(window.YspPlayer).slice(0,30).join(','):'-')", 10))
print("CNTVH5PlayerMod:", ev("typeof window.CNTVH5PlayerModule + ' | ' + (window.CNTVH5PlayerModule? Object.keys(window.CNTVH5PlayerModule).slice(0,30).join(','):'-')", 11))
print("h5-openapi     :", ev("typeof window['cctvh5-openapi'] + ' | ' + (window['cctvh5-openapi']? Object.keys(window['cctvh5-openapi']).slice(0,40).join(','):'-')", 12))
print("h5openapi      :", ev("typeof window.cctvh5openapi + ' | ' + (window.cctvh5openapi? Object.keys(window.cctvh5openapi).slice(0,40).join(','):'-')", 13))
print("CMGDecModule   :", ev("typeof window.CMGDecModule + ' | ' + (window.CMGDecModule? Object.keys(window.CMGDecModule).slice(0,20).join(','):'-')", 14))
print("openapicore    :", ev("typeof window.cctvh5openapicore + ' | ' + (window.cctvh5openapicore? Object.keys(window.cctvh5openapicore).slice(0,40).join(','):'-')", 15))
print("openapicore-pm :", ev("typeof window['cctvh5-openapicore-pm'] + ' | ' + (window['cctvh5-openapicore-pm']? Object.keys(window['cctvh5-openapicore-pm']).slice(0,40).join(','):'-')", 16))
print("Vue $options.  :", ev("""(function(){
  var a=document.querySelector('#app'); if(!a||!a.__vue__) return '-';
  var vm=a.__vue__;
  var comps=[];
  try{ if(vm.$children) vm.$children.forEach(function(c){ comps.push((c.$options&&c.$options.name)||c.$options._componentTag||'?'); }); }catch(e){}
  return 'name='+(vm.$options.name||'?')+' children='+comps.slice(0,15).join(',');
})()""", 17))
