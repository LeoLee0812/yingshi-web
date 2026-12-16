"""云端相册（另一个仓库 our-album，照片存在 Cloudflare R2）。由 sync.py 调用。

照片以云端为准：群里发的、网站上传的都在那边，投影仪联网就自己拉（tv-clean 的 Cloud.java），不经过电脑。
电脑只做两件事：往 ~/Pictures/我们的相册 下载一份原图备份（只加不删），和头一次把地址、只读钥匙交给投影仪。
配置在 .cache/stickers/cloud.json：{"url": 网站地址, "token": 只读钥匙}，没有这个文件就什么都不做。
"""
import hashlib, json, pathlib, urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
CONF = ROOT / '.cache/stickers/cloud.json'
PUSHED = ROOT / '.cache/stickers/cloud.pushed'
OUT = pathlib.Path.home() / 'Pictures/我们的相册'
REMOTE = '/sdcard/Android/data/site.leolee.clean/files'


def get(c, path):
    r = urllib.request.Request(c['url'] + path, headers={'authorization': 'Bearer ' + c['token'], 'user-agent': 'our-album-mac'})
    with urllib.request.urlopen(r, timeout=60) as f: return f.headers, f.read()


def backup():
    """返回这次下载了哪些文件"""
    if not CONF.exists() or not OUT.is_dir(): return []
    c = json.loads(CONF.read_text()); have = {f.stem for f in OUT.iterdir() if not f.name.startswith('.')}; got = []
    for p in json.loads(get(c, '/api/photos')[1]):
        if p['name'] in have: continue
        h, b = get(c, '/p/orig/' + p['name'])
        name = p['name'] + '.' + h['content-disposition'].rsplit('.', 1)[1].strip('"')
        (OUT / f'.{name}.part').write_bytes(b); (OUT / f'.{name}.part').rename(OUT / name); got.append(name)
    return got


def introduce(adb):
    """把配置交给投影仪，它收进自己的私有目录后会删掉这份"""
    if not CONF.exists(): return
    sig = hashlib.md5(CONF.read_bytes()).hexdigest()
    if PUSHED.exists() and PUSHED.read_text() == sig: return
    if adb('push', str(CONF), f'{REMOTE}/cloud.json').returncode == 0: PUSHED.write_text(sig)
