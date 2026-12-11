# 生成电视桌面横幅（320x180）和图标（192x192）：宣纸底、深棕字、一处天蓝
import sys
from PIL import Image, ImageDraw, ImageFont
out = sys.argv[1]
PAPER, INK, SKY = (243, 235, 219), (59, 42, 30), (47, 151, 220)
ko = ImageFont.truetype('/System/Library/Fonts/AppleSDGothicNeo.ttc', 64, index=6)
zh = ImageFont.truetype('/System/Library/Fonts/Hiragino Sans GB.ttc', 30, index=1)

def banner(w, h, s):
    im = Image.new('RGB', (w * s, h * s), PAPER)
    d = ImageDraw.Draw(im)
    f1 = ImageFont.truetype('/System/Library/Fonts/AppleSDGothicNeo.ttc', 64 * s, index=6)
    f2 = ImageFont.truetype('/System/Library/Fonts/Hiragino Sans GB.ttc', 28 * s, index=1)
    d.text((w * s / 2, 78 * s), '영화관', font=f1, fill=INK, anchor='mm')
    d.text((w * s / 2, 132 * s), '影 视', font=f2, fill=INK, anchor='mm')
    d.ellipse((w * s / 2 - 5 * s, 156 * s, w * s / 2 + 5 * s, 166 * s), fill=SKY)
    return im.resize((w, h), Image.LANCZOS)

def icon(n, s=4):
    im = Image.new('RGBA', (n * s, n * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, n * s, n * s), radius=36 * s, fill=PAPER)
    f = ImageFont.truetype('/System/Library/Fonts/AppleSDGothicNeo.ttc', 92 * s, index=6)
    d.text((n * s / 2, n * s * 0.46), '영', font=f, fill=INK, anchor='mm')
    d.ellipse((n * s / 2 - 8 * s, 150 * s, n * s / 2 + 8 * s, 166 * s), fill=SKY)
    return im.resize((n, n), Image.LANCZOS)

banner(320, 180, 4).save(f'{out}/banner.png')
icon(192).save(f'{out}/icon.png')
