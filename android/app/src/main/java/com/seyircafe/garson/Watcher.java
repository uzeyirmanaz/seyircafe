package com.seyircafe.garson;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.*;
import org.json.*;

/**
 * Mutfak fislerini sayfadan bagimsiz, telefonun kendisi dinler. Ekran kapaliyken WebView uykuya
 * gectigi icin zil ancak boyle calar. Firebase REST akisi (SSE) kullanilir.
 */
final class Watcher {
  private static Context app;
  private static final String KITCHEN = "kitchen", CALLS = "calls", ORDERS = "customerOrders";
  private static Thread thread;
  private static final Map<String, HttpURLConnection> conns = new java.util.concurrent.ConcurrentHashMap<>();
  private static JSONObject calls = new JSONObject(), orders = new JSONObject();   // musteri cagrilari ve QR siparisleri
  private static volatile long srvOff = 0;
  private static volatile JSONObject cfg;
  private static JSONObject records = new JSONObject();
  private static final Set<String> webQuiet = new HashSet<>(), userQuiet = new HashSet<>(), seen = new HashSet<>();
  private static Set<String> ringing = new HashSet<>();
  private static String idToken;
  private static long tokenUntil;
  private static String spoken;
  private static boolean first = true;
  private static final Handler ui = new Handler(Looper.getMainLooper());

  static synchronized void configure(Context c, String json) {
    app = c.getApplicationContext();
    JSONObject next = null;
    try { if (json != null && json.length() > 0) next = new JSONObject(json); } catch (JSONException e) { }
    boolean relogin = next == null || cfg == null || !next.optString("rt").equals(cfg.optString("rt"))
        || !next.optString("db").equals(cfg.optString("db"));
    cfg = next;
    if (relogin) {
      idToken = null;
      records = new JSONObject();
      calls = new JSONObject();
      orders = new JSONObject();
      first = true;
      seen.clear();
      drop();
    }
    if (next != null && thread == null) {
      thread = new Thread(() -> run(KITCHEN), "seyir-watch");
      thread.start();
      new Thread(() -> run(CALLS), "seyir-calls").start();
      new Thread(() -> run(ORDERS), "seyir-orders").start();
    }
    evaluate();
  }

  static synchronized void stop() {
    if (app == null) return;
    configure(app, "");
    webQuiet.clear();
    userQuiet.clear();
  }

  static synchronized void quiet(String json) {
    webQuiet.clear();
    try {
      JSONArray a = new JSONArray(json);
      for (int i = 0; i < a.length(); i++) webQuiet.add(a.getString(i));
    } catch (JSONException e) { }
    evaluate();
  }

  /** Bildirimdeki "Sustur": o an calan fisler susar, yeni gelen yine calar. */
  static synchronized void silence() {
    userQuiet.addAll(ringing);
    evaluate();
  }

  private static void drop() {
    for (final HttpURLConnection c : conns.values()) new Thread(c::disconnect).start();
  }

  private static boolean wanted(String path, JSONObject c) { return path.equals(KITCHEN) || c.optBoolean("desk"); }

  private static void run(String path) {
    while (true) {
      JSONObject c = cfg;
      try {
        if (c == null || !wanted(path, c)) { Thread.sleep(2000); continue; }
        listen(c, path);
      } catch (Exception e) {
        try { Thread.sleep(path.equals(KITCHEN) ? 3000 : 15000); } catch (InterruptedException x) { }
      }
    }
  }

  private static String token(JSONObject c) throws Exception {
    synchronized (Watcher.class) { if (idToken != null && System.currentTimeMillis() < tokenUntil) return idToken; }
    HttpURLConnection h = (HttpURLConnection) new URL("https://securetoken.googleapis.com/v1/token?key=" + c.getString("key")).openConnection();
    h.setConnectTimeout(15000);
    h.setReadTimeout(20000);
    h.setDoOutput(true);
    h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
    h.setRequestProperty("Referer", c.optString("site"));
    try (OutputStream o = h.getOutputStream()) {
      o.write(("grant_type=refresh_token&refresh_token=" + URLEncoder.encode(c.getString("rt"), "UTF-8")).getBytes("UTF-8"));
    }
    StringBuilder b = new StringBuilder();
    try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), "UTF-8"))) {
      for (String l; (l = r.readLine()) != null; ) b.append(l);
    }
    JSONObject j = new JSONObject(b.toString());
    synchronized (Watcher.class) {
      idToken = j.getString("id_token");
      tokenUntil = System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 120) * 1000;
      return idToken;
    }
  }

  private static void listen(JSONObject c, String path) throws Exception {
    String t = token(c);
    HttpURLConnection h = (HttpURLConnection) new URL(c.getString("db") + "/" + path + ".json?auth=" + t).openConnection();
    h.setRequestProperty("Accept", "text/event-stream");
    h.setConnectTimeout(15000);
    h.setReadTimeout(75000);   // sunucu 30 sn'de bir yoklama gonderir; gelmiyorsa baglanti olmustur
    conns.put(path, h);
    if (h.getDate() > 0) srvOff = h.getDate() - System.currentTimeMillis();
    try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), "UTF-8"))) {
      String event = "";
      for (String line; (line = r.readLine()) != null; ) {
        if (cfg == null || !cfg.optString("rt").equals(c.optString("rt")) || !wanted(path, cfg)) return;
        if (line.startsWith("event:")) event = line.substring(6).trim();
        else if (line.startsWith("data:")) {
          if (event.equals("put") || event.equals("patch")) apply(path, event, new JSONObject(line.substring(5).trim()));
          else if (event.equals("keep-alive")) evaluate();   // suresi dolan cagri / siparis icin zil kendiliginden susar
          else if (event.equals("auth_revoked")) { synchronized (Watcher.class) { idToken = null; } return; }
          else if (event.equals("cancel")) throw new IOException("izin yok");
        }
        if (System.currentTimeMillis() > tokenUntil) return;
      }
    } finally {
      h.disconnect();
    }
    Thread.sleep(1000);
  }

  private static synchronized void apply(String path, String event, JSONObject m) throws JSONException {
    JSONObject map = path.equals(CALLS) ? calls : path.equals(ORDERS) ? orders : records;
    String[] p = m.getString("path").replaceAll("^/+", "").split("/");
    Object data = m.opt("data");
    int depth = p[0].length() == 0 ? 0 : p.length;
    if (event.equals("patch") && data instanceof JSONObject) {
      JSONObject d = (JSONObject) data;
      for (Iterator<String> it = d.keys(); it.hasNext(); ) {
        String k = it.next();
        String[] full = (depth == 0 ? k : m.getString("path").replaceAll("^/+", "") + "/" + k).split("/");
        map = set(map, full, full.length, d.opt(k));
      }
    } else map = set(map, p, depth, data);
    if (path.equals(CALLS)) calls = map; else if (path.equals(ORDERS)) orders = map; else records = map;
    evaluate();
  }

  private static JSONObject set(JSONObject records, String[] p, int depth, Object data) throws JSONException {
    boolean gone = data == null || data == JSONObject.NULL;
    if (depth == 0) return data instanceof JSONObject ? (JSONObject) data : new JSONObject();
    if (depth == 1) { if (gone) records.remove(p[0]); else records.put(p[0], data); return records; }
    Object node = records.opt(p[0]);
    if (!(node instanceof JSONObject)) { if (gone) return records; node = new JSONObject(); records.put(p[0], node); }
    for (int i = 1; i < depth - 1; i++) {
      Object next = node instanceof JSONArray ? ((JSONArray) node).opt(Integer.parseInt(p[i])) : ((JSONObject) node).opt(p[i]);
      if (!(next instanceof JSONObject) && !(next instanceof JSONArray)) {
        if (gone) return records;
        next = new JSONObject();
        if (node instanceof JSONArray) ((JSONArray) node).put(Integer.parseInt(p[i]), next); else ((JSONObject) node).put(p[i], next);
      }
      node = next;
    }
    String last = p[depth - 1];
    if (node instanceof JSONArray) ((JSONArray) node).put(Integer.parseInt(last), gone ? JSONObject.NULL : data);
    else if (gone) ((JSONObject) node).remove(last);
    else ((JSONObject) node).put(last, data);
    return records;
  }

  private static boolean shows(JSONObject k, JSONObject c) {
    String grp = k.optString("grp", "");
    if (grp.length() == 0 && !k.has("items")) return true;
    JSONArray g = c.optJSONArray("groups");
    if (g == null || g.length() == 0) return true;
    if (grp.length() == 0) grp = c.optString("defGroup");
    for (int i = 0; i < g.length(); i++) if (grp.equals(g.optString(i))) return true;
    return false;
  }

  private static List<Object> values(Object o) {
    List<Object> out = new ArrayList<>();
    if (o instanceof JSONArray) { JSONArray a = (JSONArray) o; for (int i = 0; i < a.length(); i++) if (!a.isNull(i)) out.add(a.opt(i)); }
    else if (o instanceof JSONObject) { JSONObject j = (JSONObject) o; for (Iterator<String> it = j.keys(); it.hasNext(); ) out.add(j.opt(it.next())); }
    return out;
  }

  private static String num(double d) {
    d = Math.round(d * 100) / 100.0;
    return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d).replace('.', ',');
  }

  // sayfadaki kSayText ile ayni: ayni urun tek toplam olarak soylenir
  private static String sayText(List<JSONObject> tickets) {
    Collections.sort(tickets, (a, b) -> Long.compare(a.optLong("ts"), b.optLong("ts")));
    Map<String, Double> qty = new LinkedHashMap<>();
    Map<String, Map<String, Double>> notes = new HashMap<>();
    List<String> tail = new ArrayList<>();
    boolean voice = false;
    for (JSONObject k : tickets) {
      for (Object o : values(k.opt("items"))) {
        if (!(o instanceof JSONObject)) continue;
        JSONObject x = (JSONObject) o;
        double q = x.optDouble("qty", 0) - Math.min(x.optDouble("dlv", 0), x.optDouble("qty", 0));
        if (!(q > 0)) continue;
        String name = x.optString("name"), note = x.optString("note");
        qty.merge(name, q, Double::sum);
        if (note.length() > 0) notes.computeIfAbsent(name, n -> new LinkedHashMap<>()).merge(note, q, Double::sum);
      }
      if (k.optString("note").length() > 0) tail.add(k.optString("label") + " notu: " + k.optString("note"));
      if (!values(k.opt("voices")).isEmpty()) voice = true;
    }
    List<String> parts = new ArrayList<>();
    for (Map.Entry<String, Double> e : qty.entrySet()) {
      StringBuilder b = new StringBuilder(num(e.getValue())).append(' ').append(e.getKey().replaceAll("\\s*\\(([^)]*)\\)", ", $1"));
      Map<String, Double> n = notes.get(e.getKey());
      if (n != null) for (Map.Entry<String, Double> x : n.entrySet())
        b.append(". Not: ").append(x.getValue() < e.getValue() ? num(x.getValue()) + " tanesi " : "").append(x.getKey());
      parts.add(b.toString());
    }
    if (voice) tail.add("Sesli not var");
    parts.addAll(tail);
    return String.join(". ", parts) + ".";
  }

  private static synchronized void evaluate() {
    if (app == null) return;
    JSONObject c = cfg;
    Set<String> now = new HashSet<>();
    String title = null, text = null;
    List<JSONObject> unheard = new ArrayList<>();
    if (c != null) {
      for (Iterator<String> it = records.keys(); it.hasNext(); ) {
        String id = it.next();
        JSONObject k = records.optJSONObject(id);
        if (k == null) continue;
        String status = k.optString("status");
        boolean unread = c.optBoolean("kitchen") && status.equals("hazirlaniyor") && !k.optBoolean("ack") && k.optLong("ack") == 0
            && k.optString("ack").length() == 0 && shows(k, c);
        boolean ready = c.optBoolean("ready") && status.equals("hazir");
        if (!unread && !ready) continue;
        String key = id + (ready ? ":hazir" : "");
        if (userQuiet.contains(key) || (ready && webQuiet.contains(id))) continue;
        now.add(key);
        if (unread) unheard.add(k);
        if (!seen.contains(key)) {
          seen.add(key);
          title = ready ? "✔ Sipariş hazır" : k.has("voices") && !k.has("items") ? "🎤 Sesli mesaj" : "Yeni mutfak siparişi";
          text = k.optString("label");
        }
      }
    }
    if (c != null && c.optBoolean("desk")) {
      long t = System.currentTimeMillis() + srvOff;
      for (Iterator<String> it = calls.keys(); it.hasNext(); ) {
        String id = it.next(), key = "call:" + id;
        JSONObject k = calls.optJSONObject(id);
        if (k == null || Math.abs(t - k.optLong("ts")) > 600000 || userQuiet.contains(key)) continue;
        now.add(key);
        if (seen.add(key)) { title = "hesap".equals(k.optString("type")) ? "🧾 Hesap isteniyor" : "🙋 Garson çağrıldı"; text = k.optString("label"); }
      }
      for (Iterator<String> it = orders.keys(); it.hasNext(); ) {
        String id = it.next(), key = "co:" + id;
        JSONObject k = orders.optJSONObject(id);
        if (k == null || id.startsWith("masa-") || id.startsWith("kasa-") || !"bekliyor".equals(k.optString("status"))
            || t - k.optLong("ts") > 1800000 || userQuiet.contains(key)) continue;
        now.add(key);
        if (seen.add(key)) { title = "🔔 Yeni müşteri siparişi"; text = k.optString("label"); }
      }
    }
    final boolean ring = !now.isEmpty() && c != null && !c.optBoolean("mute");
    final boolean changed = !now.equals(ringing);
    ringing = now;
    final String speech = ring && c.optBoolean("ses") && !unheard.isEmpty() ? sayText(unheard) : null;
    final boolean reword = !Objects.equals(speech, spoken);
    spoken = speech;
    final String tt = title, tx = text;
    if (first && c != null && records.length() > 0) first = false;
    final Context a = app;
    ui.post(() -> {
      if (tt != null) { AlertService.notifyUser(a, tt, tx); wake(a); }
      if (changed || reword || !ring) AlertService.alarm(a, ring, speech);
    });
  }

  private static void wake(Context c) {
    try {
      PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
      pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "seyir:wake").acquire(8000);
    } catch (Exception e) { }
  }
}
