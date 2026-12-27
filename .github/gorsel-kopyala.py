# Yayındaki menüde veritabanına gömülü kalan fotoğrafları menuimg/ klasörüne kopyalar.
# Dosya adı index.html içindeki imgKey() ile aynı hesaplanır. Hiçbir dosya silinmez, veritabanına yazılmaz.
import base64, json, os, re, sys, urllib.request

PREFIX = 'data:image/jpeg;base64,'

def key(t):
    a, b = 0x811c9dc5, 0x01000193
    for ch in t:
        c = ord(ch)
        a = ((a ^ c) * 0x01000193) & 0xffffffff
        b = ((b ^ c) * 0x85ebca6b) & 0xffffffff
    return '%08x%08x-%d' % (a, b, len(t))

def walk(v):
    if isinstance(v, str):
        if v.startswith(PREFIX):
            yield v
    elif isinstance(v, dict):
        for x in v.values():
            yield from walk(x)
    elif isinstance(v, list):
        for x in v:
            yield from walk(x)

def main():
    if len(sys.argv) > 1:   # deneme: dışa aktarılmış dosyadan oku
        with open(sys.argv[1], encoding='utf-8') as f:
            data = json.load(f)
    else:
        url = re.search(r'databaseURL:\s*"([^"]+)"', open('config.js', encoding='utf-8').read()).group(1)
        with urllib.request.urlopen(url.rstrip('/') + '/public.json', timeout=60) as r:
            data = json.load(r)
    if not isinstance(data, dict) or not data.get('categories'):
        sys.exit('Menü okunamadı')

    os.makedirs('menuimg', exist_ok=True)
    new = 0
    for t in walk(data):
        path = os.path.join('menuimg', key(t) + '.jpg')
        if os.path.exists(path):
            continue
        try:
            raw = base64.b64decode(t[len(PREFIX):], validate=True)
        except ValueError:
            continue
        if not raw.startswith(b'\xff\xd8') or len(raw) > 1024 * 1024:
            continue
        with open(path, 'wb') as f:
            f.write(raw)
        new += 1

    names = sorted(n[:-4] for n in os.listdir('menuimg') if re.fullmatch(r'[0-9a-f]{16}-\d+\.jpg', n))
    with open('menuimg/liste.json', 'w', encoding='utf-8') as f:
        json.dump(names, f, separators=(',', ':'))
    print('Yeni görsel:', new, '| toplam:', len(names))

main()
