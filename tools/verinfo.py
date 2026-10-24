# -*- coding: utf-8 -*-
"""读取 exe 内嵌的版本资源，确认 rcedit 写入成功。"""
import ctypes
import ctypes.wintypes as wt
import sys

path = sys.argv[1]
ver = ctypes.windll.version
size = ver.GetFileVersionInfoSizeW(ctypes.c_wchar_p(path), None)
if not size:
    print("NO_VERSION_RESOURCE")
    sys.exit(0)

buf = ctypes.create_string_buffer(size)
ok = ver.GetFileVersionInfoW(ctypes.c_wchar_p(path), 0, size, buf)
if not ok:
    print("GetFileVersionInfo failed")
    sys.exit(0)

ptr = ctypes.c_void_p()
ln = ctypes.c_uint()
if ver.VerQueryValueW(buf, ctypes.c_wchar_p("\\VarFileInfo\\Translation"),
                      ctypes.byref(ptr), ctypes.byref(ln)) and ln.value:
    t = ctypes.cast(ptr, ctypes.POINTER(ctypes.c_ushort * 2)).contents
    lang, cp = t[0], t[1]
else:
    lang, cp = 0x0409, 1200

for key in ("ProductName", "FileDescription", "FileVersion", "OriginalFilename"):
    sub = "\\StringFileInfo\\%04x%04x\\%s" % (lang, cp, key)
    v = ctypes.c_void_p()
    l = ctypes.c_uint()
    if ver.VerQueryValueW(buf, ctypes.c_wchar_p(sub), ctypes.byref(v), ctypes.byref(l)) and l.value:
        s = ctypes.wstring_at(v, l.value).rstrip("\x00")
        print("%-18s = %s" % (key, s))
    else:
        print("%-18s = <none>" % key)
