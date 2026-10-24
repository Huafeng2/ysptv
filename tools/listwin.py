# -*- coding: utf-8 -*-
"""枚举当前桌面上所有可见顶层窗口（标题 + 位置），用于诊断 GUI 是否真的显示。"""
import ctypes
import ctypes.wintypes as wt

user32 = ctypes.windll.user32

EnumWindows = user32.EnumWindows
EnumWindowsProc = ctypes.WINFUNCTYPE(ctypes.c_bool, wt.HWND, wt.LPARAM)

IsWindowVisible = user32.IsWindowVisible
GetWindowTextW = user32.GetWindowTextW
GetWindowTextLengthW = user32.GetWindowTextLengthW
GetWindowRect = user32.GetWindowRect


class RECT(ctypes.Structure):
    _fields_ = [("left", ctypes.c_long), ("top", ctypes.c_long),
                ("right", ctypes.c_long), ("bottom", ctypes.c_long)]


rows = []


def cb(hwnd, lparam):
    if not IsWindowVisible(hwnd):
        return True
    n = GetWindowTextLengthW(hwnd)
    if n == 0:
        return True
    buf = ctypes.create_unicode_buffer(n + 1)
    GetWindowTextW(hwnd, buf, n + 1)
    r = RECT()
    GetWindowRect(hwnd, ctypes.byref(r))
    rows.append((buf.value, r.left, r.top, r.right - r.left, r.bottom - r.top))
    return True


EnumWindows(EnumWindowsProc(cb), 0)
for t, x, y, w, h in rows:
    print(f"{x:>6},{y:>6}  {w:>5}x{h:<5}  {t[:80]}")
print(f"--- total visible titled windows: {len(rows)}")
