"""从 Telegram 群里收照片，存进贴图文件夹和相册。由 sync.py 调用。

机器人只给留 24 小时的消息，所以电脑和投影仪（tv-clean 的 TgPhotos.java）都在取，谁先取到算谁的：
电脑取到的随图库同步过去；投影仪取到的原图先放它自己那边，等电脑连上再搬回来。文件名按发送时间和消息号起，两边取到同一张也只会有一份。
配置在 .cache/stickers/telegram.json：{"token": 机器人密钥, "chat": 群号}，没有这个文件就什么都不做。
"""
import hashlib, json, os, pathlib, shutil, subprocess, time, urllib.error, urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
CONF = ROOT / '.cache/stickers/telegram.json'
OFFSET = ROOT / '.cache/stickers/telegram.offset'
PUSHED = ROOT / '.cache/stickers/telegram.pushed'
OUT = [pathlib.Path.home() / 'Pictures/投影仪贴图/照片', pathlib.Path.home() / 'Pictures/我们的相册']
REMOTE = '/sdcard/Android/data/site.leolee.clean/files/tg'
PROXY = os.environ.get('YS_PROXY', 'http://127.0.0.1:7897')
EXT = {'image/jpeg': '.jpg', 'image/png': '.png', 'image/webp': '.webp', 'image/heic': '.heic', 'image/heif': '.heic'}


class Refused(Exception): pass  # Telegram 明确拒绝，重试也没用


def http(url):
    """报错信息里不带网址，网址里有密钥"""
    op = urllib.request.build_opener(urllib.request.ProxyHandler({'https': PROXY}))
    try:
        with op.open(url, timeout=60) as r: return r.read()
    except urllib.error.HTTPError as e:
        why = json.loads(e.read() or b'{}').get('description', '')
        raise (Refused if e.code == 400 else OSError)(f'{e.code} {why}') from None


def picked(m):
    """消息里的图：照片取最大的一档，当文件发的图取原文件"""
    if m.get('photo'): return max(m['photo'], key=lambda p: p['width'] * p['height'])['file_id'], '.jpg'
    d = m.get('document') or {}
    if d.get('mime_type') in EXT: return d['file_id'], EXT[d['mime_type']]
    return None


def save(name, src):
    """src 是临时文件。贴图和相册各放一份，苹果的 HEIC 先转成 JPG"""
    if src.suffix == '.heic':
        jpg = src.with_suffix('.jpg')
        subprocess.run(['sips', '-s', 'format', 'jpeg', src, '--out', jpg], check=True, capture_output=True)
        src.unlink(); src, name = jpg, name[:-5] + '.jpg'
    for d in OUT:
        if d.is_dir() and not (d / name).exists():
            shutil.copyfile(src, d / f'.{name}.part'); (d / f'.{name}.part').rename(d / name)
    src.unlink()


def fetch():
    """收一遍新照片，返回收到几张。哪一张没下成就停在那里，下次接着来"""
    if not CONF.exists(): return 0
    c = json.loads(CONF.read_text()); n = 0
    api = f"https://api.telegram.org/bot{c['token']}"
    while True:
        at = int(OFFSET.read_text()) if OFFSET.exists() else 0
        us = json.loads(http(f'{api}/getUpdates?offset={at}&timeout=0&allowed_updates=%5B%22message%22%5D'))['result']
        if not us: return n
        for u in us:
            m = u.get('message') or {}
            if m.get('chat', {}).get('id') == c['chat']:
                if m.get('migrate_to_chat_id'): moved(c, m['migrate_to_chat_id'])  # 普通群升级成超级群会换群号
                p = picked(m)
                if p:
                    try:
                        path = json.loads(http(f'{api}/getFile?file_id={p[0]}'))['result']['file_path']
                        tmp = ROOT / '.cache/stickers' / f'tg-tmp{p[1]}'
                        tmp.write_bytes(http(f"https://api.telegram.org/file/bot{c['token']}/{path}"))
                        save(time.strftime('tg-%Y%m%d-%H%M%S-', time.localtime(m['date'])) + f"{m['message_id']}{p[1]}", tmp); n += 1
                    except Refused as e: print(time.strftime('%F %T'), f"群里第 {m['message_id']} 条的图收不了，跳过：{e}")
            OFFSET.write_text(str(u['update_id'] + 1))


def moved(c, chat):
    c['chat'] = chat; CONF.write_text(json.dumps(c))


def pull(adb):
    """投影仪在线时：把密钥给它（它收进自己的私有目录后会删掉这份），再把它自己收到的原图搬回来。返回搬回来的文件名"""
    if not CONF.exists(): return []
    new = adb('shell', f'cat {REMOTE}/chat 2>/dev/null').stdout.strip()
    c = json.loads(CONF.read_text())
    if new.lstrip('-').isdigit() and int(new) != c['chat']: moved(c, int(new)); adb('shell', f'rm -f {REMOTE}/chat')
    sig = hashlib.md5(CONF.read_bytes()).hexdigest()
    if not PUSHED.exists() or PUSHED.read_text() != sig:
        adb('shell', f'mkdir -p {REMOTE}')
        if adb('push', str(CONF), f'{REMOTE}/config.json').returncode == 0: PUSHED.write_text(sig)
    names = [f for f in adb('shell', f'ls {REMOTE}/orig 2>/dev/null').stdout.split() if f.startswith('tg-') and not f.endswith('.part')]
    got = []
    for f in names:
        tmp = ROOT / '.cache/stickers' / ('tg-pull' + pathlib.Path(f).suffix)
        if adb('pull', f'{REMOTE}/orig/{f}', str(tmp)).returncode == 0: save(f, tmp); got.append(f)
    return got


def clean(adb, names):
    """图库同步过去之后，投影仪自己做的那份就不用留了"""
    for f in names: adb('shell', f"rm -f {REMOTE}/orig/{f} {REMOTE}/photo/{f.rsplit('.', 1)[0]}.png")
