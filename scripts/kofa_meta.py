# 给 KOFA 片单补元数据：能不能嵌入播放（年龄限制片不能）、有没有官方韩语/中文字幕
# 结果缓存在 data/kofa_meta.json，已查过的不再查；查完再跑 build_kofa.py 生效
import json, pathlib, subprocess, concurrent.futures as cf, sys

root = pathlib.Path(__file__).resolve().parent.parent
films = json.loads((root / 'data' / 'kofa.json').read_text())
meta_path = root / 'data' / 'kofa_meta.json'
meta = json.loads(meta_path.read_text()) if meta_path.exists() else {}

def probe(vid):
    r = subprocess.run(['yt-dlp', '-J', '--skip-download', '--no-warnings', f'https://www.youtube.com/watch?v={vid}'],
                       capture_output=True, text=True, timeout=90)
    if r.returncode != 0:
        err = r.stderr.strip().splitlines()[-1] if r.stderr.strip() else 'error'
        return vid, {'ok': False, 'err': err[:200], 'age': 18 if 'age' in err.lower() or 'sign in' in err.lower() else None}
    d = json.loads(r.stdout)
    subs = sorted((d.get('subtitles') or {}).keys())
    return vid, {'ok': True, 'age': d.get('age_limit') or 0, 'embed': d.get('playable_in_embed', True), 'subs': subs}

todo = [f['id'] for f in films if f['id'] not in meta]
print('todo', len(todo), flush=True)
with cf.ThreadPoolExecutor(4) as ex:
    for i, (vid, m) in enumerate(ex.map(probe, todo), 1):
        meta[vid] = m
        if i % 20 == 0:
            meta_path.write_text(json.dumps(meta, ensure_ascii=False))
            print(i, flush=True)
meta_path.write_text(json.dumps(meta, ensure_ascii=False))
ok = [m for m in meta.values() if m.get('ok')]
print('done', len(meta), 'ok', len(ok), 'age18', sum(1 for m in meta.values() if m.get('age') == 18),
      'ko-subs', sum(1 for m in ok if 'ko' in m.get('subs', [])))
