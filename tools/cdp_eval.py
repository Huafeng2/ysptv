# -*- coding: utf-8 -*-
"""通过 CDP 在手机端 WebView 里执行一段 JS 并打印结果。

前置：adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>
用法：python tools/cdp_eval.py "<JS 表达式>"
"""
import json
import sys
import urllib.request

import websocket

PORT = 9333


def page_ws():
    raw = urllib.request.urlopen("http://127.0.0.1:%d/json" % PORT, timeout=8).read()
    for t in json.loads(raw):
        if t.get("type") == "page":
            return t["webSocketDebuggerUrl"], t
    raise SystemExit("没有找到 page 目标")


def main():
    expr = sys.argv[1] if len(sys.argv) > 1 else "1"
    ws_url, t = page_ws()
    print("[页面] %s" % t.get("url"))
    # Chrome/WebView 会校验 Origin，必须压制，否则 403
    ws = websocket.create_connection(ws_url, timeout=20, suppress_origin=True)
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate",
                        "params": {"expression": expr,
                                   "returnByValue": True,
                                   "awaitPromise": False}}))
    while True:
        m = json.loads(ws.recv())
        if m.get("id") == 1:
            r = m.get("result", {})
            if "exceptionDetails" in r:
                print("[异常] " + json.dumps(r["exceptionDetails"], ensure_ascii=False)[:500])
            else:
                print(json.dumps(r.get("result", {}).get("value"), ensure_ascii=False, indent=2))
            break
    ws.close()


if __name__ == "__main__":
    main()
