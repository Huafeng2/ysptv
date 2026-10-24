# -*- coding: utf-8 -*-
"""软切台 v2：先跳到别的路由，再跳回 /tv/home?pid=X，逼组件重新挂载"""
import json, time, urllib.request, sys
import websocket
PORT = 9334
NEW_PID = sys.argv[1] if len(sys.argv) > 1 else "600001817"
VIA = sys.argv[2] if len(sys.argv) > 2 else "/protocol"
raw = urllib.request.urlopen("http://127.0.0.1:%d/json" % PORT, timeout=8).read()
ws_url = [t["webSocketDebuggerUrl"] for t in json.loads(raw) if t.get("type") == "page"][0]
ws = websocket.create_connection(ws_url, timeout=30, suppress_origin=True)
ws.send(json.dumps({"id": 1, "method": "Runtime.enable"})); time.sleep(0.4)

def ev(expr, i, tmo=15):
    ws.send(json.dumps({"id": i, "method": "Runtime.evaluate",
                        "params": {"expression": expr, "returnByValue": True}}))
    ws.settimeout(0.5); end = time.time() + tmo
    while time.time() < end:
        try:
            m = json.loads(ws.recv())
        except Exception:
            continue
        if m.get("id") == i:
            r = m.get("result", {}).get("result", {})
            return r.get("value", r.get("description"))
    return "(超时)"

STATE = """JSON.stringify({href:location.href,
  v:Array.from(document.querySelectorAll('video')).map(function(v){return v.readyState+':'+v.currentTime.toFixed(1)+':'+(v.currentSrc||'').slice(-24);}).join('|')})"""

print("[前]", ev(STATE, 10))
t0 = time.time()
print("[跳走]", ev("""(function(){var a=document.querySelector('#app');
  try{a.__vue__.$router.push('%s');return 'ok';}catch(e){return 'err '+e.message;}})()""" % VIA, 11))
time.sleep(0.6)
print("[跳回]", ev("""(function(){var a=document.querySelector('#app');
  try{a.__vue__.$router.push({path:'/tv/home',query:{pid:'%s'}});return 'ok';}catch(e){return 'err '+e.message;}})()""" % NEW_PID, 12))
for s in (1, 2, 3, 5, 7, 10, 14, 18):
    while time.time() - t0 < s:
        time.sleep(0.1)
    print("t+%-4s %s" % (s, ev(STATE, 30 + s)))
