#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 assets-base64/ 里的图标还原到原始路径。

仓库里的 PNG / ICO 以 base64 文本存放（二进制不适合走文本提交流程）。
clone 之后跑一次这个脚本即可：

    python tools/restore-assets.py

还原依据是 assets-base64/manifest.json 里记录的原始路径。
"""
import base64
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MANIFEST = os.path.join(ROOT, "assets-base64", "manifest.json")


def main():
    if not os.path.isfile(MANIFEST):
        print("找不到 assets-base64/manifest.json")
        return 1

    with open(MANIFEST, encoding="utf-8") as f:
        items = json.load(f)

    for it in items:
        src = os.path.join(ROOT, it["b64"])
        dst = os.path.join(ROOT, it["path"].replace("/", os.sep))
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        with open(src, encoding="utf-8") as f:
            data = base64.b64decode(f.read())
        with open(dst, "wb") as f:
            f.write(data)
        print("  %-56s %6d bytes" % (it["path"], len(data)))

    print("\n已还原 %d 个文件。" % len(items))
    return 0


if __name__ == "__main__":
    sys.exit(main())
