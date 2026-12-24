// Kurulan programın gerçekten açılıp siteyi yüklediğini denetler (yalnızca derleme sunucusunda)
(async () => {
  const list = await (await fetch('http://127.0.0.1:9222/json')).json();
  const page = list.find(x => x.type === 'page'); if (!page) throw new Error('pencere yok');
  const ws = new WebSocket(page.webSocketDebuggerUrl); await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = no; });
  const expr = "JSON.stringify({url:location.href, build:(document.querySelector('meta[name=build]')||{}).content, app:window.__isApp, cls:document.body.className, giris:document.getElementById('loginModal')?.classList.contains('show')})";
  ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression: expr, returnByValue: true } }));
  const msg = await new Promise(ok => { ws.onmessage = e => ok(JSON.parse(e.data)); });
  const r = JSON.parse(msg.result.result.value); console.log(r); ws.close();
  if (!r.app || !String(r.cls).includes('pc-exe') || !r.giris) throw new Error('beklenen giris ekrani acilmadi');
})().catch(e => { console.error(e); process.exit(1); });
