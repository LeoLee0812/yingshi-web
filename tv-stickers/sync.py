#!/usr/bin/env python3
"""把 ~/Pictures/投影仪贴图/ 里的图同步到投影仪桌面（tv-home）的图库。

子文件夹「照片」是精裁过的照片，缩一下直接推，相纸由投影仪自己做；「吉伊卡哇」「圣诞」是两套主题的贴纸，自动抠图加白边（已经抠好的透明图直接用，文件名带「卡片」的整张做成拍立得）；「先不放」不同步。
选哪几张、摆在哪由投影仪自己决定，半小时换一轮（tv-home 的 Prints.java），不用电脑开着。
launchd 盯着文件夹，图变了就自动同步。手动：sync.py now（同步并立刻换一批）
"""
import fcntl, hashlib, json, pathlib, shutil, subprocess, sys, time, unicodedata
from PIL import Image, ImageDraw, ImageFilter, ImageOps
import cloud

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = pathlib.Path.home() / 'Pictures/投影仪贴图'
TMP = ROOT / '.cache/stickers'
CONF = json.loads((TMP / 'config.json').read_text())  # {"ip": 投影仪地址, "serial": 序列号}，影视站记着更新的地址就用它那个
STATE = TMP / 'synced'
DEST = '/sdcard/Android/data/site.leolee.home/files/stickers'
KINDS = {'chiikawa': '吉伊卡哇', 'xmas': '圣诞'}  # 主题贴纸，名字跟 tv-home 的 Prints.java 对应
ADB = shutil.which('adb') or str(pathlib.Path.home() / 'Library/Android/sdk/platform-tools/adb')


def cutout(f, k=1):
    """抠图加白边。k 是放大几倍，彩蛋里放大看的那份用 2"""
    im = Image.open(f).convert('RGBA')
    if im.getchannel('A').getextrema()[0] > 200:
        out, exe = TMP / 'cut.png', TMP / 'cut'
        if not exe.exists(): subprocess.run(['swiftc', '-O', ROOT / 'tv-stickers/cut.swift', '-o', exe], check=True)
        out.unlink(missing_ok=True)
        subprocess.run([exe, f, out], capture_output=True)
        if not out.exists(): return None if k > 1 else polaroid(f)  # 认不出主体就当照片贴
        im = Image.open(out).convert('RGBA')
    im = im.crop(im.getchannel('A').point(lambda v: 255 * (v > 100)).getbbox())
    s = min(400 / im.width, 290 / im.height) * k
    im = im.resize((int(im.width * s), int(im.height * s)), Image.LANCZOS)
    p = 16 * k
    a = Image.new('L', (im.width + 2 * p, im.height + 2 * p))
    a.paste(im.getchannel('A'), (p, p))
    edge = Image.new('RGBA', a.size, (255, 255, 255, 0))
    edge.putalpha(a.filter(ImageFilter.MaxFilter(14 * k + 1)).filter(ImageFilter.GaussianBlur(1.6 * k)))
    edge.alpha_composite(im, (p, p))
    return edge


def heart(size, color):
    h = Image.new('RGBA', (160, 160)); d = ImageDraw.Draw(h)
    d.ellipse((20, 21, 80, 81), fill=color); d.ellipse((80, 21, 140, 81), fill=color); d.polygon([(24, 66), (136, 66), (80, 135)], fill=color); d.rectangle((66, 52, 94, 80), fill=color)
    return h.resize((size, size), Image.LANCZOS)


def polaroid(f, style=0):
    """照片相框，五种轮着用：经典拍立得、和纸胶带、粉色相框、胶片、邮票"""
    im = Image.open(f).convert('RGB')
    s = 330 / max(im.size)
    im = im.resize((int(im.width * s), int(im.height * s)), Image.LANCZOS)
    w, h = im.size
    pink, white, cream = (244, 110, 140, 255), (255, 255, 255, 255), (255, 252, 246, 255)
    if style == 2:  # 粉色圆角相框，四角小心心
        fr = Image.new('RGBA', ((w + 44) * 3, (h + 44) * 3)); ImageDraw.Draw(fr).rounded_rectangle((0, 0, fr.width - 1, fr.height - 1), 78, fill=(255, 190, 208, 255))
        fr = fr.resize((w + 44, h + 44), Image.LANCZOS)
        m = Image.new('L', (w * 3, h * 3)); ImageDraw.Draw(m).rounded_rectangle((0, 0, w * 3 - 1, h * 3 - 1), 42, fill=255)
        fr.paste(im, (22, 22), m.resize((w, h), Image.LANCZOS))
        fr.alpha_composite(heart(38, white), (w + 2, h + 2)); fr.alpha_composite(heart(26, white), (4, 4))
        return fr
    if style == 3:  # 胶片：上下两排齿孔
        fr = Image.new('RGBA', (w + 20, h + 68), (28, 24, 24, 255)); fr.paste(im, (10, 34)); d = ImageDraw.Draw(fr)
        for x in range(12, fr.width - 18, 27):
            for y in (9, fr.height - 25): d.rounded_rectangle((x, y, x + 14, y + 16), 4, fill=(250, 240, 222, 255))
        return fr
    if style == 4:  # 邮票：一圈齿边
        p, r, W, H = 22, 7, w + 44, h + 44
        a = Image.new('L', (W * 3, H * 3), 255); d = ImageDraw.Draw(a)
        for n, horiz in ((round(W / 22), True), (round(H / 22), False)):
            step = (W if horiz else H) * 3 / n
            for i in range(n + 1):
                for e in (0, (H if horiz else W) * 3):
                    x, y = (i * step, e) if horiz else (e, i * step)
                    d.ellipse((x - r * 3, y - r * 3, x + r * 3, y + r * 3), fill=0)
        fr = Image.new('RGBA', (W, H), cream); fr.paste(im, (p, p)); fr.putalpha(a.resize((W, H), Image.LANCZOS))
        fr.alpha_composite(heart(34, pink), (W - p - 42, H - p - 42))
        return fr
    fr = Image.new('RGBA', (w + 34, h + 78), cream); fr.paste(im, (17, 17))
    if style == 0:
        fr.alpha_composite(heart(36, pink), (fr.width // 2 - 18, h + 29))
        return fr
    fr.alpha_composite(heart(34, pink), (fr.width - 52, h + 30))  # 胶带款：爱心在右下角
    c = Image.new('RGBA', (fr.width, fr.height + 18)); c.alpha_composite(fr, (0, 18))
    t = Image.new('RGBA', (128, 34), (255, 206, 120, 215)); d = ImageDraw.Draw(t)
    for x in range(-34, 128, 18): d.line((x, 34, x + 34, 0), fill=(255, 255, 255, 120), width=6)
    t = t.rotate(-4, expand=True, resample=Image.BICUBIC); c.alpha_composite(t, (c.width // 2 - t.width // 2, 0))
    return c


def shadow(im, m=30):
    """四周留边并带上投影，投影仪上只管转角度和摆放"""
    c = Image.new('RGBA', (im.width + 2 * m, im.height + 2 * m)); a = Image.new('L', c.size); a.paste(im.getchannel('A'), (m, m + 7))
    c.putalpha(a.filter(ImageFilter.GaussianBlur(11)).point(lambda v: v // 2)); c.alpha_composite(im, (m, m))
    return c


def adb(*a, **k): return subprocess.run([ADB, '-s', dev, *a], capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=90, **k)


def style(f): return int(hashlib.md5(f.name.encode()).hexdigest(), 16) % 5  # 同一张照片固定一种相框


def original(f):
    """精裁的照片对应相册里哪一张：.cache/stickers/crops.json 里记着 {裁好的文件名: 相册里的名字}，没记就是 None"""
    p = TMP / 'crops.json'
    return (json.loads(p.read_text()) if p.exists() else {}).get(unicodedata.normalize('NFC', f.name))


def alive(f):
    """原图在云端删掉了，裁的这张也别再上桌面"""
    return not original(f) or not cloud.NAMES.exists() or original(f) in cloud.NAMES.read_text().split()


def files(d): return sorted(f for f in (SRC / d).glob('*') if f.suffix.lower() in ('.png', '.jpg', '.jpeg', '.webp') and not f.name.startswith('.'))


def label(i, f): return original(f) or f'x{i:02d}'  # 跟相册同名，投影仪上删照片时能一起删掉


def connect():
    global dev
    try: ip = json.loads((ROOT / 'state/tv.json').read_text())['ip']  # 影视站记着投影仪最近的地址
    except (OSError, ValueError, KeyError): ip = CONF['ip']
    dev = f'{ip}:5555'
    try:
        subprocess.run([ADB, 'connect', dev], capture_output=True, timeout=20)
        if adb('get-state').stdout.strip() != 'device': return False
        # 只认自己那台：config.json 里记着它的序列号，别的投影仪就算地址碰巧一样也不推
        return adb('shell', 'getprop', 'ro.serialno').stdout.strip() == CONF.get('serial', '')
    except subprocess.TimeoutExpired: return False


if __name__ == '__main__':
    lock = open(TMP / 'sync.lock', 'w'); fcntl.flock(lock, fcntl.LOCK_EX)  # 手动和自动撞上时排队，免得互相删对方正在传的图
    try:
        new = cloud.backup()
        if new: print(time.strftime('%F %T'), f'从云端备份了 {len(new)} 张照片')
    except Exception as e: print(time.strftime('%F %T'), '云端的照片这次没备份成，下次再试：', e)
    online = connect()
    if online: cloud.introduce(adb)
    sets = {'photo': ([f for f in files('照片') if alive(f)], None), **{k: (files(d), lambda f: polaroid(f, (0, 1, 2, 4)[style(f) % 4]) if '卡片' in f.stem else cutout(f)) for k, d in KINDS.items()}}
    sig = hashlib.md5(''.join(f'{f}{f.stat().st_size}{int(f.stat().st_mtime)}' for fs in [v[0] for v in sets.values()] + [sorted(TMP.glob('tile/*')), sorted(TMP.glob('theme/*')), [TMP / 'config.json', pathlib.Path(__file__)]] for f in fs).encode()).hexdigest()
    force = 'now' in sys.argv[1:]
    if not force and STATE.exists() and STATE.read_text() == sig: sys.exit()
    if not online: sys.exit('投影仪没开，下次再同步' if force else 0)
    out = TMP / 'stickers'; shutil.rmtree(out, ignore_errors=True)
    for name, (fs, make) in sets.items():
        if not make: continue
        (out / name).mkdir(parents=True)
        for i, f in enumerate(fs): shadow(make(f)).save(out / name / f'{label(i, f)}.png')
    (out / 'full').mkdir()  # 精裁过的照片，桌面拿它做相纸，放大也看它；跟相册同名
    for i, f in enumerate(sets['photo'][0]):
        im = ImageOps.exif_transpose(Image.open(f)).convert('RGB'); im.thumbnail((1600, 1600), Image.LANCZOS); im.save(out / 'full' / f'{label(i, f)}.jpg', quality=88)
    for k in KINDS:
        (out / f'full-{k}').mkdir()
        for i, f in enumerate(sets[k][0]):
            im = None if '卡片' in f.stem else cutout(f, 2)
            if im: im.save(out / f'full-{k}' / f'{label(i, f)}.png')
    if (TMP / 'tile').is_dir(): shutil.copytree(TMP / 'tile', out / 'tile')  # 影视的三张桌面封面：0 1 2.png
    if (TMP / 'theme').is_dir(): shutil.copytree(TMP / 'theme', out / 'theme')  # 主题：bg1.jpg bg3.jpg 底图（想多几张轮着用就加 bg3-随便.jpg），p1 p3 p4.jpg 选择页的预览
    adb('shell', f'rm -rf {DEST}; mkdir -p {DEST}')
    adb('push', f'{out}/.', DEST, check=True)
    adb('shell', 'am broadcast -a site.leolee.STICKERS')
    STATE.write_text(sig)
    print(time.strftime('%F %T'), '已同步：' + '，'.join(f'{k} {len(v[0])} 张' for k, v in sets.items()))
