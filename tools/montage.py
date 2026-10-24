# -*- coding: utf-8 -*-
"""把多张截图拼成一张带标签的网格图。

用途：切换台这种「过程」问题，单帧说明不了任何事 —— 要看的是「哪一秒
屏幕上是什么」。一次读 6~9 张图很费，拼成一张看一次就够。

用法：python montage.py <输出png> <列数> <标签1=路径1> <标签2=路径2> ...
"""
import sys

from PIL import Image, ImageDraw

if __name__ == "__main__":
    out = sys.argv[1]
    cols = int(sys.argv[2])
    items = []
    for spec in sys.argv[3:]:
        label, path = spec.split("=", 1)
        items.append((label, Image.open(path).convert("RGB")))

    cw = 360
    cw = max(1, cw)
    thumbs = []
    for label, im in items:
        r = cw / float(im.width)
        thumbs.append((label, im.resize((cw, max(1, int(im.height * r))))))

    ch = max(t[1].height for t in thumbs)
    rows = (len(thumbs) + cols - 1) // cols
    bar = 26
    canvas = Image.new("RGB", (cols * cw, rows * (ch + bar)), (24, 26, 32))
    d = ImageDraw.Draw(canvas)
    for i, (label, im) in enumerate(thumbs):
        cx = (i % cols) * cw
        cy = (i // cols) * (ch + bar)
        canvas.paste(im, (cx, cy + bar))
        d.text((cx + 6, cy + 6), label, fill=(255, 220, 120))
        d.rectangle([cx, cy, cx + cw - 1, cy + ch + bar - 1], outline=(70, 74, 84))
    canvas.save(out)
    print("montage ->", out, canvas.size)
