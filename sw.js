// Sayfayı cihazda saklar: açılışta internet beklenmeden saklanan kopya gösterilir, yenisi arkadan indirilir.
// Masa / sipariş verisi burada SAKLANMAZ; her zaman sunucudan canlı gelir.
const CACHE = 'seyir-v1';
const SDK = 'https://www.gstatic.com/firebasejs/11.10.0/';
const ONCE = [SDK + 'firebase-app.js', SDK + 'firebase-database.js', SDK + 'firebase-auth.js'];

const keyOf = u => u.origin + u.pathname.replace(/\/$/, '/index.html');
const save = async (key, res) => { if(res && res.ok) await (await caches.open(CACHE)).put(key, res.clone()); return res; };

self.addEventListener('install', e => {
  self.skipWaiting();
  const base = new URL('./', self.location.href);
  e.waitUntil(Promise.all([new URL('index.html', base).href, new URL('config.js', base).href, new URL('qr.js', base).href, ...ONCE]
    .map(u => fetch(u).then(r => save(u, r)).catch(() => {}))));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});

self.addEventListener('fetch', e => {
  const req = e.request; if(req.method !== 'GET') return;
  const u = new URL(req.url), same = u.origin === self.location.origin;
  // sunucu kitaplığı ve yazı tipleri sürümlü adreslerdir: bir kez iner
  if(u.href.startsWith(SDK) || u.origin === 'https://fonts.gstatic.com'){
    e.respondWith(caches.match(u.href).then(hit => hit || fetch(req).then(r => save(u.href, r))));
    return;
  }
  // menü fotoğrafları: adı içeriğine göre verildiği için değişmez, bir kez iner ve çevrimdışı da görünür
  if(same && /\/menuimg\/[\w-]+\.jpg$/.test(u.pathname)){
    e.respondWith(caches.match(u.href).then(hit => hit || fetch(u.href).then(r => save(u.href, r))));
    return;
  }
  const page = req.mode === 'navigate' && same && /(\/|\/index\.html|\/ekran\.html)$/.test(u.pathname);
  const conf = same && /\/(config\.js|qr\.js|configs\/[\w-]+\.js)$/.test(u.pathname);
  if(!page && !conf) return;
  const key = keyOf(u);
  const net = () => fetch(req.url, { cache: 'no-cache', credentials: 'same-origin' }).then(r => r.redirected ? r : save(key, r));
  // ?_v= / ?_t= : yeni sürüm isteniyor, önce internet
  if(u.searchParams.has('_v') || u.searchParams.has('_t')){
    e.respondWith(net().catch(() => caches.match(key).then(hit => hit || Response.error())));
    return;
  }
  const fresh = net();
  e.waitUntil(fresh.catch(() => {}));
  e.respondWith(caches.match(key).then(hit => hit || fresh));
});
