# -*- coding: utf-8 -*-
"""当贝市场远程推送：把 APK 上传到电视（POST /upload，字段名 file1）"""
import sys, os, uuid, urllib.request, urllib.error

HOST = "192.168.1.24:5001"
apk = sys.argv[1]

with open(apk, "rb") as f:
    data = f.read()
print("APK: %s  %.1f KB" % (os.path.basename(apk), len(data) / 1024.0))

boundary = "----WebKitFormBoundary" + uuid.uuid4().hex
# 用 ASCII 文件名，避免 multipart 头里的中文编码问题
fname = sys.argv[2] if len(sys.argv) > 2 else "ysptv-update.apk"
body = b""
body += ("--%s\r\n" % boundary).encode()
body += ('Content-Disposition: form-data; name="file1"; filename="%s"\r\n' % fname).encode()
body += b"Content-Type: application/vnd.android.package-archive\r\n\r\n"
body += data
body += ("\r\n--%s--\r\n" % boundary).encode()

req = urllib.request.Request(
    "http://%s/upload" % HOST,
    data=body,
    headers={
        "Content-Type": "multipart/form-data; boundary=%s" % boundary,
        "Content-Length": str(len(body)),
        "User-Agent": "Mozilla/5.0",
        "Accept": "*/*",
    },
    method="POST",
)
try:
    r = urllib.request.urlopen(req, timeout=180)
    print("HTTP", r.status)
    print("resp:", r.read().decode("utf-8", "ignore")[:600])
except urllib.error.HTTPError as e:
    print("HTTPError", e.code)
    print(e.read().decode("utf-8", "ignore")[:600])
except Exception as e:
    print("ERR", type(e).__name__, e)
