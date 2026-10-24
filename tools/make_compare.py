# -*- coding: utf-8 -*-
"""生成「改造前 / 改造后」对比图（给设计评审看）。

    python tools/make_compare.py

输入：preview/Windows端-实际运行.png（旧界面实拍）、preview/ui-01-default.png（新界面渲染）
输出：preview/对比-整体.png、preview/对比-侧栏细节.png
"""
import os

from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PREV = os.path.join(ROOT, "preview")

BG = (10, 11, 14)
CARD = (20, 23, 29)
LINE = (40, 45, 55)
T1 = (238, 242, 248)
T2 = (150, 160, 175)
T3 = (105, 113, 128)
BRAND = (232, 38, 45)

FONT_REG = "C:/Windows/Fonts/msyh.ttc"
FONT_BOLD = "C:/Windows/Fonts/msyhbd.ttc"


def font(size, bold=False):
    path = FONT_BOLD if bold and os.path.exists(FONT_BOLD) else FONT_REG
    return ImageFont.truetype(path, size)


def fit(img, width):
    """按宽度等比缩放（LANCZOS 保画质）"""
    h = round(img.height * width / img.width)
    return img.resize((width, h), Image.LANCZOS)


def label(draw, xy, text, color, size=22, bold=True, anchor="lt"):
    draw.text(xy, text, font=font(size, bold), fill=color, anchor=anchor)


# ---------------------------------------------------------------- 整体对比
old = Image.open(os.path.join(PREV, "Windows端-实际运行.png")).convert("RGB")
# 「改造后」用真机合成图（真实 UI 截图 + 真实视频截图拼接），
# 这样两侧都在播同一个台，对比才是同条件的。
new = Image.open(os.path.join(PREV, "真机效果.png")).convert("RGB")
# 侧栏细节用干净的设计稿渲染图（不涉及视频区域）
new_ui = Image.open(os.path.join(PREV, "ui-01-default.png")).convert("RGB")

# 两张截图都是本机 150% 缩放下的 1.5× DPI 输出（旧图实测：侧栏边界 353px÷236=1.5，
# 标题栏 66px÷44=1.5），所以都要先换算回逻辑像素，再按同一比例缩放。
DPI = 1.5
TARGET_W = 1560
old_logical = old.width / DPI
new_logical = new.width / DPI
S = TARGET_W / (old_logical + new_logical)
shot_old = fit(old, round(old_logical * S))
shot_new = fit(new, round(new_logical * S))

PAD = 44
GAP = 44
COL = max(shot_old.width, shot_new.width)
W = PAD * 2 + shot_old.width + GAP + shot_new.width
HEAD = 118
TAG = 40
BODY = max(shot_old.height, shot_new.height)
FOOT = 104
H = HEAD + TAG + BODY + FOOT

canvas = Image.new("RGB", (W, H), BG)
d = ImageDraw.Draw(canvas)

label(d, (PAD, 40), "央视频 TV · 桌面端界面重设计", T1, 34)
label(d, (PAD, 82), "同一套功能，重新建立视觉层次：品牌红只做强调、信息分级更清晰、控件密度与对齐统一。",
      T3, 19, bold=False)

for i, (shot, title, accent, note) in enumerate(
    (
        (shot_old, "改造前", (120, 128, 142), "236px 侧栏 · 红色大面积铺底 · 层次扁平 · 按钮混排"),
        (shot_new, "改造后", BRAND, "268px 侧栏 · 四层底色 · 选中指示条 · 图标化工具条"),
    )
):
    x = PAD + (0 if i == 0 else shot_old.width + GAP)
    y = HEAD
    d.rounded_rectangle((x, y, x + shot.width, y + TAG - 8), radius=8, fill=CARD, outline=LINE)
    label(d, (x + 16, y + 4), title, accent, 19)
    label(d, (x + 16 + 78, y + 6), note, T3, 15, bold=False)
    canvas.paste(shot, (x, y + TAG + (BODY - shot.height) // 2))

fy = HEAD + TAG + BODY + 22
label(d, (PAD, fy), "关键改动", T2, 19)
items = [
    "色彩：深色底分四层建立纵深，品牌红收敛为强调色",
    "列表：选中行加左侧指示条 + 播放标记，序号整列可读",
    "工具栏：铺满改为滑块开关，其余四个图标化并按功能分组",
    "状态：LIVE / 登录 / VIP 提示各有独立且可区分的视觉语言",
]
for i, it in enumerate(items):
    x = PAD + (i % 2) * (W // 2 - PAD)
    y = fy + 34 + (i // 2) * 26
    d.ellipse((x, y + 7, x + 4, y + 11), fill=BRAND)
    label(d, (x + 14, y), it, T3, 16, bold=False)

canvas.save(os.path.join(PREV, "对比-整体.png"))
print("对比-整体.png", canvas.size)

# ---------------------------------------------------------------- 侧栏细节
# 两侧都裁「逻辑尺寸」再放大到 2×，这样同一处控件占据的像素数相同，才谈得上对比。
CROP_H = 470          # 逻辑高度：到「CCTV-17」为止
old_side = old.crop((0, 0, round(236 * DPI), round(CROP_H * DPI)))
new_side = new_ui.crop((0, 0, round(268 * DPI), round(CROP_H * DPI)))
old_side = old_side.resize((236 * 2, CROP_H * 2), Image.LANCZOS)
new_side = new_side.resize((268 * 2, CROP_H * 2), Image.LANCZOS)

PAD2 = 40
GAP2 = 48
W2 = PAD2 * 2 + old_side.width + GAP2 + new_side.width
HEAD2 = 112
TAG2 = 38
H2 = HEAD2 + TAG2 + max(old_side.height, new_side.height) + PAD2

c2 = Image.new("RGB", (W2, H2), BG)
d2 = ImageDraw.Draw(c2)
label(d2, (PAD2, 34), "侧栏细节（2×）", T1, 32)
label(d2, (PAD2, 74), "间距、字号梯度、选中态与悬停态的表现方式", T3, 18, bold=False)

for i, (shot, title, accent) in enumerate(
    ((old_side, "改造前  ·  236px", (120, 128, 142)), (new_side, "改造后  ·  268px", BRAND))
):
    x = PAD2 + i * (old_side.width + GAP2)
    y = HEAD2
    d2.rounded_rectangle((x, y, x + shot.width, y + TAG2 - 8), radius=8, fill=CARD, outline=LINE)
    label(d2, (x + 16, y + 4), title, accent, 19)
    c2.paste(shot, (x, y + TAG2))

c2.save(os.path.join(PREV, "对比-侧栏细节.png"))
print("对比-侧栏细节.png", c2.size)
