# -*- coding: utf-8 -*-
"""在投屏镜像窗口里模拟一次真实鼠标点击，用于验证「鼠标点击是否真的被送进手机」。

背景：手机本地 screencap 与镜像窗口抓图都证明「切台是成功的」，但用户反馈
「切换台不成功 / 停在上一台不变」。两者唯一的差别是操作通道 ——
用户是用鼠标点电脑上的镜像窗口，我们是用 adb 直接注入触摸事件。
所以这条链路本身必须单独验一次：鼠标点下去，手机上到底有没有反应。

用法：python click_mirror.py <窗口标题关键字> <窗口内相对比例x> <窗口内相对比例y> [延迟秒]
例：  python click_mirror.py vivoScreen 0.5 0.60
"""
import ctypes
import sys
import time

import win32api
import win32con
import win32gui

MOUSEEVENTF_LEFTDOWN = 0x0002
MOUSEEVENTF_LEFTUP = 0x0004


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


if __name__ == "__main__":
    key = sys.argv[1]
    fx, fy = float(sys.argv[2]), float(sys.argv[3])
    if len(sys.argv) > 4:
        time.sleep(float(sys.argv[4]))

    ctypes.windll.user32.SetProcessDPIAware()
    hits = find(key)
    if not hits:
        print("NOT_FOUND", key)
        sys.exit(1)
    hwnd, title, (l, t, r, b) = hits[0]
    w, h = r - l, b - t
    print(f"hwnd={hwnd} rect=({l},{t},{r},{b}) size={w}x{h} title={title!r}")

    old = win32api.GetCursorPos()
    x, y = l + int(w * fx), t + int(h * fy)
    print(f"click at screen ({x},{y})  [旧光标 {old}]")

    try:
        win32gui.SetForegroundWindow(hwnd)
    except Exception as e:      # 前台窗口切换失败不致命，点下去多半还是生效
        print("setforeground warn:", e)
    time.sleep(0.35)
    win32api.SetCursorPos((x, y))
    time.sleep(0.15)
    ctypes.windll.user32.mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, 0)
    time.sleep(0.08)
    ctypes.windll.user32.mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, 0)
    time.sleep(0.25)

    win32api.SetCursorPos(old)
    print("done")
