#!/usr/bin/env python3
"""Download the full Quran (Uthmani script, with page/juz) and the Amiri Quran font,
and write them into app/src/main/assets. Soft-fails: the app can also fetch the text itself online."""
import json, os, sys, urllib.request

ASSETS = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'assets')
os.makedirs(os.path.join(ASSETS, 'fonts'), exist_ok=True)

def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'mushaf-damaa-build'})
    return urllib.request.urlopen(req, timeout=120).read()

def quran():
    data = json.loads(get('https://api.alquran.cloud/v1/quran/quran-uthmani').decode('utf-8'))
    surahs = data['data']['surahs']
    names, ay = {}, []
    for si, s in enumerate(surahs):
        names[si] = s['name']
        for a in s['ayahs']:
            ay.append([si, a['numberInSurah'], a['juz'], a['page'], a['text']])
    pages = {a[3] for a in ay}
    ok = len(surahs) == 114 and len(ay) == 6236 and min(pages) == 1 and max(pages) == 604
    print('surahs', len(surahs), 'ayahs', len(ay), 'pages', len(pages), 'OK' if ok else 'UNEXPECTED COUNTS')
    if not ok:
        sys.exit('refusing to bundle incomplete Quran data')
    out = 'window.QURAN=' + json.dumps({'names': names, 'ay': ay}, ensure_ascii=False, separators=(',', ':')) + ';'
    with open(os.path.join(ASSETS, 'quran.js'), 'w', encoding='utf-8') as f:
        f.write(out)
    print('wrote quran.js', len(out), 'chars')

def font():
    url = 'https://github.com/google/fonts/raw/main/ofl/amiriquran/AmiriQuran-Regular.ttf'
    b = get(url)
    if len(b) < 50000:
        sys.exit('font download looks wrong')
    with open(os.path.join(ASSETS, 'fonts', 'AmiriQuran-Regular.ttf'), 'wb') as f:
        f.write(b)
    print('wrote font', len(b), 'bytes')

for fn in (quran, font):
    try:
        fn()
    except Exception as e:
        print('WARNING:', fn.__name__, 'failed:', e)
