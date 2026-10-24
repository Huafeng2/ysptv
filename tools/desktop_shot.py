"""整屏抓图（含 GPU 合成的视频层）。

capturePage() 在 Electron 真全屏下会返回绿屏/空图 —— 那是抓图路径的问题，
不是画面本身的问题。要看真实效果，只能在操作系统层面抓屏：
win32gui 拿到桌面 DC，BitBlt 拷一份位图。CAPTUREBLT 是必须的，
否则用硬件覆盖层渲染的视频会丢帧（拷出黑块）。

用法：python desktop_shot.py <输出png> [延迟秒]
"""
import ctypes
import ctypes.wintypes as wt
import sys
import time

import win32gui
import win32ui
from PIL import Image

SRCCOPY = 0x00CC0020
CAPTUREBLT = 0x40000000


def grab(path):
    user32 = ctypes.windll.user32
    user32.SetProcessDPIAware()
    # 整个虚拟桌面（多显示器也一网打尽）
    x = user32.GetSystemMetrics(76)   # SM_XVIRTUALSCREEN
    y = user32.GetSystemMetrics(77)   # SM_YVIRTUALSCREEN
    w = user32.GetSystemMetrics(78)   # SM_CXVIRTUALSCREEN
    h = user32.GetSystemMetrics(79)   # SM_CYVIRTUALSCREEN

    hwnd = win32gui.GetDesktopWindow()
    hdc = win32gui.GetWindowDC(hwnd)
    src = win32ui.CreateDCFromHandle(hdc)
    dst = src.CreateCompatibleDC()
    bmp = win32ui.CreateBitmap()
    bmp.CreateCompatibleBitmap(src, w, h)
    dst.SelectObject(bmp)
    dst.BitBlt((0, 0), (w, h), src, (x, y), SRCCOPY | CAPTUREBLT)

    info = bmp.GetInfo()
    bits = bmp.GetBitmapBits(True)
    img = Image.frombuffer(
        "RGB", (info["bmWidth"], info["bmHeight"]), bits, "raw", "BGRX", 0, 1
    )
    img.save(path)

    win32gui.DeleteObject(bmp.GetHandle())
    dst.DeleteDC()
    src.DeleteDC()
    win32gui.ReleaseDC(hwnd, hdc)
    return img.size


if __name__ == "__main__":
    out = sys.argv[1]
    if len(sys.argv) > 2:
        time.sleep(float(sys.argv[2]))
    print("desktop_shot ->", out, grab(out))
