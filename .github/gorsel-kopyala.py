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

# Yöneticinin yüklediği menü arka planını (video / görsel) menubg/ klasörüne kopyalar.
def arka_plan():
    url = re.search(r'databaseURL:\s*"([^"]+)"', open('config.js', encoding='utf-8').read()).group(1).rstrip('/')
    def get(p):
        with urllib.request.urlopen(url + '/' + p + '.json', timeout=120) as r:
            return json.load(r)
    meta = get('menuBgMeta')
    info = 'menubg/arka.json'
    old = None
    if os.path.exists(info):
        with open(info, encoding='utf-8') as f:
            old = json.load(f)
    if old and meta and old.get('ver') == meta.get('ver'):
        return   # değişmemiş: büyük dosya boşuna indirilmez
    new, keep = None, set()
    if meta:
        ver, kind = int(meta['ver']), meta['kind']
        d = get('menuBg')
        os.makedirs('menubg', exist_ok=True)
        def save(data, name):
            m = re.match(r'data:(video/mp4|video/webm|video/quicktime|image/jpeg|image/png|image/webp)[^,]*;base64,', data or '')
            if not m:
                return None
            raw = base64.b64decode(data[m.end():])
            if len(raw) > 6 * 1024 * 1024:
                return None
            ext = {'video/quicktime': 'mov', 'image/jpeg': 'jpg'}.get(m.group(1), m.group(1).split('/')[1])
            path = 'menubg/%s-%d.%s' % (name, ver, ext)
            with open(path, 'wb') as f:
                f.write(raw)
            keep.add(path)
            return path
        main_file = save(d.get('data'), 'arka')
        if not main_file or kind not in ('video', 'image'):
            print('Arka plan biçimi desteklenmiyor, kopyalanmadı')
            return
        new = {'ver': meta['ver'], 'kind': kind, 'file': main_file, 'poster': save(d.get('poster'), 'kapak') or ''}
    if os.path.isdir('menubg'):
        for n in os.listdir('menubg'):   # yalnız bu betiğin ürettiği eski kopyalar silinir
            if re.fullmatch(r'(arka|kapak)-\d+\.\w+', n) and 'menubg/' + n not in keep:
                os.remove('menubg/' + n)
    if new:
        with open(info, 'w', encoding='utf-8') as f:
            json.dump(new, f)
        print('Arka plan kopyalandı:', new['file'])
    elif os.path.exists(info):
        os.remove(info)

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
if len(sys.argv) == 1:
    arka_plan()
