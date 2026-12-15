#!/usr/bin/env python3
"""把 words/包名.txt（资源名|韩语）灌进对应的原版 APK，产物在 out/包名.apk。
原版 APK 放 orig/包名.apk（从投影仪拉，见 install.sh），两个目录都不进仓库。"""
import json, pathlib, subprocess, sys
H = pathlib.Path(__file__).resolve().parent
sdk = pathlib.Path.home() / 'Library/Android/sdk/build-tools'
align = sorted(sdk.iterdir(), key=lambda p: [int(x) if x.isdigit() else 0 for x in p.name.split('.')])[-1] / 'zipalign'
(H / 'out').mkdir(exist_ok=True)
for f in sorted((H / 'words').glob('*.txt')):
    words = dict(l.split('|', 1) for l in f.read_text('utf-8').splitlines() if '|' in l)
    words = {k: v.replace('\\n', '\n') for k, v in words.items()}
    tmp = H / 'out/words.json'; tmp.write_text(json.dumps({'string': words}, ensure_ascii=False), 'utf-8')
    raw, dst = H / 'out/raw.apk', H / f'out/{f.stem}.apk'
    subprocess.run([sys.executable, H / 'patch.py', H / f'orig/{f.stem}.apk', tmp, raw], check=True)
    subprocess.run([align, '-f', '-p', '4', raw, dst], check=True)
    raw.unlink(); tmp.unlink()
    print(dst, len(words), '条译文')
