# -*- coding: utf-8 -*-
"""按窗口标题抓单个窗口（含 GPU 合成的视频层）。

用途：验证投屏镜像窗口里到底显示的是哪一台 —— 手机本地 screencap 只能证明
「手机屏幕自己是新的」，证明不了「镜像端也是新的」。要判定镜像是否冻结，
只能直接抓 Windows 上那个镜像窗口。

用法：python win_shot.py <输出png> <标题关键字> [延迟秒]
"""
import ctypes
import sys
import time

import win32gui
import win32ui
from PIL import Image

SRCCOPY = 0x00CC0020
CAPTUREBLT = 0x40000000
PW_RENDERFULLCONTENT = 0x00000002


def find(keyword):
    hits = []

    def cb(hwnd, _):
        if not win32gui.IsWindowVisible(hwnd):
            return True
        t = win32gui.GetWindowText(hwnd)
        if t and keyword.lower() in t.lower():
            hits.append((hwnd, t, win32gui.GetWindowRect(hwnd)))
        return True

    win32gui.EnumWindows(cb, None)
    return hits


def grab(hwnd, path):
    l, t, r, b = win32gui.GetWindowRect(hwnd)
    w, h = r - l, b - t
    hdc = win32gui.GetWindowDC(hwnd)
    src = win32ui.CreateDCFromHandle(hdc)
    dst = src.CreateCompatibleDC()
    bmp = win32ui.CreateBitmap()
    bmp.CreateCompatibleBitmap(src, w, h)
    dst.SelectObject(bmp)
    # CAPTUREBLT：不加会漏掉硬件覆盖层渲染的视频（拷出来是黑块）
    dst.BitBlt((0, 0), (w, h), src, (0, 0), SRCCOPY | CAPTUREBLT)
    info = bmp.GetInfo()
    bits = bmp.GetBitmapBits(True)
    img = Image.frombuffer("RGB", (info["bmWidth"], info["bmHeight"]), bits, "raw", "BGRX", 0, 1)
    img.save(path)
    win32gui.DeleteObject(bmp.GetHandle())
    dst.DeleteDC()
    src.DeleteDC()
    win32gui.ReleaseDC(hwnd, hdc)
    return img.size


if __name__ == "__main__":
    out, key = sys.argv[1], sys.argv[2]
    if len(sys.argv) > 3:
        time.sleep(float(sys.argv[3]))
    ctypes.windll.user32.SetProcessDPIAware()
    hits = find(key)
    if not hits:
        print("NOT_FOUND", key)
        sys.exit(1)
    for hwnd, title, rect in hits:
        print(f"hwnd={hwnd} rect={rect} title={title!r}")
    hwnd, title, _ = hits[0]
    print("saved", out, grab(hwnd, out))
