"""云端相册（另一个仓库 our-album，照片存在 Cloudflare R2）。由 sync.py 调用。

照片以云端为准：群里发的、网站上传的都在那边，投影仪联网就自己拉（tv-clean 的 Cloud.java），不经过电脑。
电脑只做两件事：往 ~/Pictures/我们的相册 下载一份原图备份，和头一次把地址、钥匙交给投影仪。
云端删掉的，备份挪进「已删除」子文件夹，不真删；影视里的相册就看不到了。
配置在 .cache/stickers/cloud.json：{"url": 网站地址, "token": 投影仪用的钥匙，能看能删不能传}，没有这个文件就什么都不做。
"""
import hashlib, json, pathlib, urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
CONF = ROOT / '.cache/stickers/cloud.json'
NAMES = ROOT / '.cache/stickers/cloud.names'  # 云端现在有哪些照片
PUSHED = ROOT / '.cache/stickers/cloud.pushed'
OUT = pathlib.Path.home() / 'Pictures/我们的相册'
REMOTE = '/sdcard/Android/data/site.leolee.clean/files'
# 键盘那个 App（tv-ime）也要一份：它每 15 秒问一次有没有人比心、发照片
REMOTES = (REMOTE, '/sdcard/Android/data/site.leolee.hangul/files')


def get(c, path):
    r = urllib.request.Request(c['url'] + path, headers={'authorization': 'Bearer ' + c['token'], 'user-agent': 'our-album-mac'})
    with urllib.request.urlopen(r, timeout=60) as f: return f.headers, f.read()


def backup():
    """返回这次下载了哪些文件"""
    if not CONF.exists() or not OUT.is_dir(): return []
    c = json.loads(CONF.read_text()); have = {f.stem for f in OUT.iterdir() if not f.name.startswith('.')}; got = []
    ps = json.loads(get(c, '/api/photos')[1]); now = {p['name'] for p in ps}
    if now:  # 空的多半是出了岔子。只挪以前在云端见过的，自己放进文件夹的不动
        for n in (set(NAMES.read_text().split()) if NAMES.exists() else set()) - now:
            for f in OUT.glob(n + '.*'): (OUT / '已删除').mkdir(exist_ok=True); f.rename(OUT / '已删除' / f.name)
        NAMES.write_text('\n'.join(sorted(now)))
    for p in ps:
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
    if all(adb('push', str(CONF), f'{r}/cloud.json').returncode == 0 for r in REMOTES): PUSHED.write_text(sig)
