# 生成电视桌面横幅（320x180）和图标（192x192）：白底、亮蓝，配合网页的白蓝风格
import sys
from PIL import Image, ImageDraw, ImageFont
out = sys.argv[1]
WHITE, INK, SKY, SKY2 = (255, 255, 255), (15, 29, 51), (26, 115, 232), (98, 160, 255)

def play(d, cx, cy, r, s):
    """圆角方块里一个白色播放三角"""
    d.rounded_rectangle((cx - r, cy - r, cx + r, cy + r), radius=r * 0.42, fill=SKY)
    t = r * 0.5
    d.polygon([(cx - t * 0.7, cy - t), (cx - t * 0.7, cy + t), (cx + t, cy)], fill=WHITE)

def banner(w, h, s):
    im = Image.new('RGB', (w * s, h * s), WHITE)
    d = ImageDraw.Draw(im)
    d.rectangle((0, h * s - 10 * s, w * s, h * s), fill=SKY)
    play(d, 70 * s, 84 * s, 38 * s, s)
    ko = ImageFont.truetype('/System/Library/Fonts/AppleSDGothicNeo.ttc', 46 * s, index=6)
    zh = ImageFont.truetype('/System/Library/Fonts/Hiragino Sans GB.ttc', 24 * s, index=1)
    d.text((126 * s, 66 * s), '영화관', font=ko, fill=INK, anchor='lm')
    d.text((128 * s, 112 * s), '影视 · 韩语字幕', font=zh, fill=SKY, anchor='lm')
    return im.resize((w, h), Image.LANCZOS)

def icon(n, s=4):
    im = Image.new('RGBA', (n * s, n * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, n * s, n * s), radius=40 * s, fill=WHITE)
    play(d, n * s / 2, n * s / 2, 62 * s, s)
    return im.resize((n, n), Image.LANCZOS)

banner(320, 180, 4).save(f'{out}/banner.png')
icon(192).save(f'{out}/icon.png')

# 「Switch」入口：点了直接切到接游戏机的 HDMI
def hdmi_banner(w, h, s):
    im = Image.new('RGB', (w * s, h * s), (226, 58, 46))
    d = ImageDraw.Draw(im)
    f1 = ImageFont.truetype('/System/Library/Fonts/Avenir Next.ttc', 58 * s, index=0)
    f2 = ImageFont.truetype('/System/Library/Fonts/Hiragino Sans GB.ttc', 24 * s, index=1)
    d.text((w * s / 2, 80 * s), 'Switch', font=f1, fill=(255, 255, 255), anchor='mm')
    d.text((w * s / 2, 132 * s), 'HDMI 信号源', font=f2, fill=(255, 236, 230), anchor='mm')
    return im.resize((w, h), Image.LANCZOS)

if len(sys.argv) > 2: hdmi_banner(320, 180, 4).save(sys.argv[2])
