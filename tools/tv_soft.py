# -*- coding: utf-8 -*-
"""验证 Vue 路由软切台：$router.push 换 pid，页面不重载"""
import json, time, urllib.request, sys
import websocket
PORT = 9334
NEW_PID = sys.argv[1] if len(sys.argv) > 1 else "600001817"
raw = urllib.request.urlopen("http://127.0.0.1:%d/json" % PORT, timeout=8).read()
ws_url = [t["webSocketDebuggerUrl"] for t in json.loads(raw) if t.get("type") == "page"][0]
ws = websocket.create_connection(ws_url, timeout=30, suppress_origin=True)
ws.send(json.dumps({"id": 1, "method": "Runtime.enable"})); time.sleep(0.4)

def ev(expr, i, timeout=20):
    ws.send(json.dumps({"id": i, "method": "Runtime.evaluate",
                        "params": {"expression": expr, "returnByValue": True}}))
    end = time.time() + timeout
    ws.settimeout(0.5)
    while time.time() < end:
        try:
            m = json.loads(ws.recv())
        except Exception:
            continue
        if m.get("id") == i:
            r = m.get("result", {}).get("result", {})
            return r.get("value", r.get("description"))
    return "(超时)"

STATE = """JSON.stringify({
  href: location.href,
  t: Math.round(performance.now()),
  nav: performance.getEntriesByType('navigation').length,
  v: Array.from(document.querySelectorAll('video')).map(function(v){
       return v.readyState + ':' + v.currentTime.toFixed(1) + ':' + (v.currentSrc||'').slice(-30);
     }).join(' | ')
})"""

print("[前] ", ev(STATE, 10))
t0 = time.time()
print("[动作]", ev("""(function(){
  var a = document.querySelector('#app');
  if(!a || !a.__vue__ || !a.__vue__.$router) return 'no router';
  try {
    a.__vue__.$router.push({path:'/tv/home', query:{pid:'%s'}});
    return 'pushed';
  } catch(e){ return 'err ' + e.message; }
})()""" % NEW_PID, 11))
for s in (1, 2, 3, 4, 6, 8, 11, 15):
    while time.time() - t0 < s:
        time.sleep(0.1)
    print("t+%-4s %s" % (s, ev(STATE, 20 + s)))
