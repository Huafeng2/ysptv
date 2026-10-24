# -*- coding: utf-8 -*-
"""把央视频 EPG 接口的 protobuf 响应按 wire format 拆开，看清字段编号与含义。

用法：python tools/epg_wire.py [pid] [yyyymmdd]
"""
import datetime
import json
import sys

import requests

PID = sys.argv[1] if len(sys.argv) > 1 else "600108442"
DAY = sys.argv[2] if len(sys.argv) > 2 else datetime.datetime.now().strftime("%Y%m%d")
URL = "https://capi.yangshipin.cn/api/yspepg/program/%s/%s" % (PID, DAY)
H = {
    "User-Agent": ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                   "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"),
    "Referer": "https://www.yangshipin.cn/",
}


def read_varint(b, i):
    r = 0
    s = 0
    while True:
        x = b[i]
        i += 1
        r |= (x & 0x7F) << s
        if not (x & 0x80):
            return r, i
        s += 7


def parse(b, depth=0, out=None):
    if out is None:
        out = []
    i = 0
    while i < len(b):
        try:
            tag, i = read_varint(b, i)
        except Exception:
            break
        f, w = tag >> 3, tag & 7
        if w == 0:
            v, i = read_varint(b, i)
            out.append((depth, f, "varint", v))
        elif w == 2:
            ln, i = read_varint(b, i)
            raw = b[i:i + ln]
            i += ln
            txt = None
            try:
                s = raw.decode("utf-8")
                if s.isprintable() and s.strip():
                    txt = s
            except Exception:
                pass
            out.append((depth, f, "len%d" % ln, txt if txt else raw[:24].hex()))
            # 尝试递归（子消息通常以 0x08/0x12 开头）
            if not txt and raw and raw[0] in (0x08, 0x12, 0x1A, 0x22, 0x2A, 0x32):
                parse(raw, depth + 1, out)
        elif w == 5:
            i += 4
            out.append((depth, f, "f32", ""))
        elif w == 1:
            i += 8
            out.append((depth, f, "f64", ""))
        else:
            break
    return out


def main():
    r = requests.get(URL, headers=H, timeout=20)
    print("status", r.status_code, "bytes", len(r.content))
    rows = parse(r.content)
    for d, f, k, v in rows[:120]:
        print("%s#%-3d %-8s %s" % ("  " * d, f, k, v))
    with open("tmp/epg_wire.txt", "wb") as fh:
        fh.write(r.content)
    print("saved tmp/epg_wire.txt")


if __name__ == "__main__":
    main()
