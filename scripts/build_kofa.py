# 把韩国影像资料院 YouTube 频道（@KoreanFilm，官方免费公开）的视频列表整理成片单 data/kofa.json
# 用法：python3 -I scripts/build_kofa.py          # 用已有的 data/kofa_raw.json
#       python3 -I scripts/build_kofa.py --fetch  # 先用 yt-dlp 重新抓完整列表（要能访问 YouTube）
import json, re, sys, pathlib, subprocess

root = pathlib.Path(__file__).resolve().parent.parent
raw_path = root / 'data' / 'kofa_raw.json'
if '--fetch' in sys.argv or not raw_path.exists():
    out = subprocess.run(['yt-dlp', '--flat-playlist', '-J', 'https://www.youtube.com/@KoreanFilm/videos'],
                         capture_output=True, text=True, check=True).stdout
    raw_path.write_text(out)

# 公认的韩国影史名作，排在最前面（韩文名或英文名命中任意一个即可）
CLASSICS = ['하녀', '오발탄', 'Aimless Bullet', '서편제', 'Sopyonje', '바보들의 행진', 'March of Fools',
            '별들의 고향', 'Heavenly homecoming', '고래사냥', 'Whale Hunting', '길소뜸', 'Gilsotteum',
            '만다라', 'Mandala', '바람불어 좋은 날', 'Fine Windy Day', '꼬방동네', 'People in the Slum',
            '일그러진 영웅', 'Twisted Hero', '서울의 휴일', 'Holiday in Seoul', '자유부인', 'Madame Freedom',
            '마부', 'Coachman', '로맨스 빠빠', 'Romance Papa', '성춘향', 'Seong Chun-hyang', '사랑방 손님',
            'Houseguest', '맨발의 청춘', 'Barefooted Youth', '갯마을', 'Seashore Village', '미워도 다시한번',
            'Love Me Once Again', '화녀', 'Woman of Fire', '영자의 전성시대', "Yeong-Ja's Heydays",
            '장군의 아들', "General's Son", '남부군', 'North Korean Partisan', '은행나무 침대', 'Ginko Bed',
            '모정', "Mother's Love", '자매의 화원', "Sisters' Garden", '오부자', 'Obuja', '초우', 'Green Rain',
            '최후의 증인', 'Last Witness', '태백산맥', 'Tae Baek Mountains', '화엄경', 'Avatamska',
            '도시로 간 처녀', 'Maiden Who Went to the City', '난장이가 쏘아올린', 'Dwarf Launches',
            '젊은 날의 초상', 'Days of Youth', '임꺽정', 'Lim Kkeok-jeong', '안개', 'Mist', '세기말', 'Fin de Siecle',
            '아아 백범', 'Baekbeom', '오부자', '삼포 가는 길', 'Road to Sampo', '시장', '피막', 'The Hut']
EROTIC = ['뽕', 'Mulberry', 'Ppong', '사방지', 'Sa Bangji', 'Cruelty Towards Women', '변강쇠', '애마부인',
          'Aema', '어우동', 'Eoh Wu-dong', '매춘', 'Prostitution', '과부춤', 'Widow Dance']

def clean_en(s):
    s = re.sub(r'\(\d{4}\)', '', s)
    s = re.sub(r'\s*Restor(ed|ation)\s*Ver(sion)?\.?', '', s, flags=re.I)
    s = re.sub(r'\s*\(.*$', '', s)  # 括号里是罗马音，去掉
    s = re.sub(r'[ᐸᐳ]', '', s)
    return s.strip(' /')

entries = json.loads(raw_path.read_text()).get('entries', [])
films = {}
for e in entries:
    dur = int(e.get('duration') or 0)
    if dur < 50 * 60:  # 只要长片
        continue
    title = (e.get('title') or '').strip()
    uhd = '[4K]' in title.upper()
    t = re.sub(r'\[4K\]', '', title, flags=re.I).strip()
    commentary = t.upper().startswith('KOFA')
    t = re.sub(r'^KOFA[^:：]*[:：]\s*', '', t)
    m = re.search(r'\((\d{4})\)', t)
    year = int(m.group(1)) if m else None
    has_ko = bool(re.search(r'[가-힣]', t.split('/')[0]))
    if '/' in t and has_ko:
        ko_part, en_part = t.split('/', 1)
    elif has_ko:
        ko_part, en_part = t, ''
    else:
        ko_part, en_part = '', t
    ko = re.sub(r'\(\d{4}\)', '', ko_part)
    ko = re.sub(r'\s*\(.*?\)\s*', ' ', ko).strip()
    en = clean_en(en_part)
    key = (year, re.sub(r'[^a-z0-9]', '', en.lower()) or re.sub(r'\s', '', ko))
    item = {'id': e['id'], 'ko': ko, 'en': en, 'year': year, 'min': dur // 60,
            'views': e.get('view_count') or 0, 'uhd': uhd, 'commentary': commentary}
    names = f'{ko} {en}'
    item['classic'] = any(k in names for k in CLASSICS)
    item['adult'] = any(k in names for k in EROTIC)
    old = films.get(key)
    if old:
        # 同一部片上传过多次：优先有韩文名的、4K 的、非解说版的
        better = (bool(item['ko']), item['uhd'], not item['commentary']) > (bool(old['ko']), old['uhd'], not old['commentary'])
        views = old['views'] + item['views']
        if better:
            films[key] = item
        films[key]['views'] = views
    else:
        films[key] = item

# 合并 scripts/kofa_meta.py 查到的元数据：年龄限制片嵌入播放不了，直接不要；记下有没有官方韩语字幕
meta_path = root / 'data' / 'kofa_meta.json'
if meta_path.exists():
    meta = json.loads(meta_path.read_text())
    keep = {}
    for k, f in films.items():
        m = meta.get(f['id'])
        if m is None:
            keep[k] = f  # 还没查过的先留着
            continue
        if not m.get('ok') or m.get('age') == 18 or m.get('embed') is False:
            continue
        f['koSub'] = 'ko' in (m.get('subs') or [])
        keep[k] = f
    films = keep

out = sorted(films.values(), key=lambda f: (not f['classic'], f['adult'], not f.get('koSub'), -f['views']))
(root / 'data' / 'kofa.json').write_text(json.dumps(out, ensure_ascii=False, indent=0))
print('films', len(out), 'classics', sum(f['classic'] for f in out))
print([(f['ko'] or f['en'], f['year']) for f in out[:24]])
