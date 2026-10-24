# -*- coding: utf-8 -*-
"""把 d8 产出的 classes.dex 塞进 aapt2 link 生成的 APK 骨架里。"""
import shutil
import sys
import zipfile

src, dex, dst = sys.argv[1], sys.argv[2], sys.argv[3]
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")

with zipfile.ZipFile(dst) as z:
    names = z.namelist()
print("apk entries:", len(names))
print("has classes.dex:", "classes.dex" in names)
print("has AndroidManifest.xml:", "AndroidManifest.xml" in names)
print("has res:", any(n.startswith("res/") for n in names))
print("has assets:", any(n.startswith("assets/") for n in names))
