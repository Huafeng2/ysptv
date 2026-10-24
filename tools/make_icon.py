# -*- coding: utf-8 -*-
"""生成「央视频TV」应用图标：Windows .ico + Android mipmap PNG。"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MASTER = 1024
SS = 4  # 超采样


def make_master() -> Image.Image:
    S = MASTER * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # 红色圆角方块（带垂直渐变）
    radius = int(S * 0.235)
    shadow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [int(S * 0.03), int(S * 0.045), S - int(S * 0.03), S - int(S * 0.02)],
        radius=radius, fill=(0, 0, 0, 90),
    )
    from PIL import ImageFilter
    shadow = shadow.filter(ImageFilter.GaussianBlur(S * 0.022))
    img = Image.alpha_composite(img, shadow)

    grad = Image.new("RGB", (1, S))
    for y in range(S):
        t = y / (S - 1)
        grad.putpixel((0, y), (
            int(255 - 40 * t),
            int(66 - 46 * t),
            int(80 - 56 * t),
        ))
    grad = grad.resize((S, S))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=radius, fill=255)
    img.paste(grad, (0, 0), mask)

    # 顶部高光
    hl = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(hl).ellipse(
        [-int(S * 0.35), -int(S * 1.05), int(S * 1.35), int(S * 0.42)],
        fill=(255, 255, 255, 38),
    )
    img = Image.alpha_composite(img, Image.composite(hl, Image.new("RGBA", (S, S), (0, 0, 0, 0)), mask))

    # 白色播放三角
    cx, cy = S * 0.525, S * 0.5
    r = S * 0.205
    tri = [
        (cx - r * 0.62, cy - r),
        (cx - r * 0.62, cy + r),
        (cx + r * 1.02, cy),
    ]
    ImageDraw.Draw(img).polygon(tri, fill=(255, 255, 255, 255))

    return img.resize((MASTER, MASTER), Image.LANCZOS)


def main():
    master = make_master()

    # ---------- Windows .ico ----------
    win_dir = os.path.join(ROOT, "windows")
    ico = os.path.join(win_dir, "icon.ico")
    sizes = [(256, 256), (128, 128), (64, 64), (48, 48), (32, 32), (16, 16)]
    master.save(ico, format="ICO", sizes=sizes)
    print("ico ->", ico)

    # 同时放一份 png 供 Electron 窗口图标使用
    master.resize((512, 512), Image.LANCZOS).save(os.path.join(win_dir, "icon.png"))
    print("png ->", os.path.join(win_dir, "icon.png"))

    # ---------- Android mipmap ----------
    dens = {
        "mdpi": 48, "hdpi": 72, "xhdpi": 96,
        "xxhdpi": 144, "xxxhdpi": 192,
    }
    for name, px in dens.items():
        d = os.path.join(ROOT, "android", "res", "mipmap-" + name)
        os.makedirs(d, exist_ok=True)
        master.resize((px, px), Image.LANCZOS).save(os.path.join(d, "ic_launcher.png"))
    # 桌面/通知用的前景圆形版（系统圆形遮罩下也不难看）
    print("android mipmaps ->", os.path.join(ROOT, "android", "res"))


if __name__ == "__main__":
    main()
