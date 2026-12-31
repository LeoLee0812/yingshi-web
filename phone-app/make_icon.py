# 生成手机桌面高清图标（512x512）：白底圆角 + 亮蓝播放键，和投影仪端风格一致
import sys
from PIL import Image, ImageDraw

out = sys.argv[1]
WHITE, SKY = (255, 255, 255), (26, 115, 232)

def make_icon(n=512, s=2):
    im = Image.new('RGBA', (n * s, n * s), WHITE)
    d = ImageDraw.Draw(im)
    cx, cy = n * s / 2, n * s / 2
    r = n * s * 0.30
    d.rounded_rectangle((cx - r, cy - r, cx + r, cy + r), radius=r * 0.42, fill=SKY)
    t = r * 0.5
    d.polygon([(cx - t * 0.65, cy - t), (cx - t * 0.65, cy + t), (cx + t * 1.05, cy)], fill=WHITE)
    return im.resize((n, n), Image.LANCZOS)

make_icon().save(f'{out}/icon.png')
