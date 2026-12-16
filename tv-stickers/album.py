"""把 ~/Pictures/我们的相册/ 同步到投影仪本机，电脑关着也能看（tv-album 这个 App 来放）。由 sync.py 调用。

以电脑上的文件夹为准：加了就传，删了就删，改过的重传。照片先缩到长边 1920（投影仪只有 1080p）、转正方向、去掉拍摄信息。
"""
import json, pathlib, shlex, shutil, tempfile
from PIL import Image, ImageOps

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = pathlib.Path.home() / 'Pictures/我们的相册'
STATE = ROOT / '.cache/stickers/album.json'  # 传过的照片：{投影仪上的文件名: 原图大小和修改时间}
DEST = '/sdcard/Android/data/site.leolee.clean/files/album'


def sync(adb):
    """返回（传了几张，删了几张）"""
    if not SRC.is_dir(): return 0, 0
    want = {f.stem + '.jpg': f for f in sorted(SRC.iterdir()) if f.suffix.lower() in ('.jpg', '.jpeg', '.png', '.webp') and not f.name.startswith('.')}
    if not want: return 0, 0  # 文件夹空了多半是出了岔子，不跟着把投影仪上的清空
    ls = adb('shell', f'mkdir -p {DEST} && ls {DEST} && echo :ok')
    have = ls.stdout.splitlines()
    if ':ok' not in have: raise OSError('读不到投影仪上的相册')
    have = {n for n in have if n != ':ok'}
    try: done = json.loads(STATE.read_text())
    except (OSError, ValueError): done = {}
    sig = {n: f'{f.stat().st_size}-{f.stat().st_mtime_ns}' for n, f in want.items()}
    add = [n for n in want if n not in have or done.get(n) != sig[n]]
    gone = sorted(have - set(want))
    tmp = pathlib.Path(tempfile.mkdtemp(dir=STATE.parent)); sent = 0
    try:
        for n in add:
            try:
                im = ImageOps.exif_transpose(Image.open(want[n])).convert('RGB')
                im.thumbnail((1920, 1920), Image.LANCZOS); im.save(tmp / 'p.jpg', quality=88)
            except OSError as e: print(f'相册里 {want[n].name} 打不开，跳过：{e}'); continue
            # 先传成 .part 再改名，正在看相册也不会看到半张
            if adb('push', str(tmp / 'p.jpg'), f'{DEST}/{n}.part').returncode or adb('shell', f"mv {shlex.quote(f'{DEST}/{n}.part')} {shlex.quote(f'{DEST}/{n}')}").returncode: raise OSError(f'{n} 没传过去')
            done[n] = sig[n]; sent += 1
            STATE.write_text(json.dumps(done))
        for n in gone: adb('shell', 'rm -f ' + shlex.quote(f'{DEST}/{n}'))
    finally: shutil.rmtree(tmp, ignore_errors=True)
    STATE.write_text(json.dumps({n: s for n, s in done.items() if n in want}))
    return sent, len(gone)
