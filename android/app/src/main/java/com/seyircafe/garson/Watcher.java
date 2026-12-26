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
  private static Thread thread;
  private static volatile HttpURLConnection conn;
  private static volatile JSONObject cfg;
  private static JSONObject records = new JSONObject();
  private static final Set<String> webQuiet = new HashSet<>(), userQuiet = new HashSet<>(), seen = new HashSet<>();
  private static Set<String> ringing = new HashSet<>();
  private static String idToken;
  private static long tokenUntil;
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
      first = true;
      seen.clear();
      drop();
    }
    if (next != null && thread == null) {
      thread = new Thread(Watcher::run, "seyir-watch");
      thread.start();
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
    final HttpURLConnection c = conn;
    if (c != null) new Thread(c::disconnect).start();
  }

  private static void run() {
    while (true) {
      JSONObject c = cfg;
      try {
        if (c == null) { Thread.sleep(2000); continue; }
        listen(c);
      } catch (Exception e) {
        try { Thread.sleep(3000); } catch (InterruptedException x) { }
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

  private static void listen(JSONObject c) throws Exception {
    String t = token(c);
    HttpURLConnection h = (HttpURLConnection) new URL(c.getString("db") + "/kitchen.json?auth=" + t).openConnection();
    h.setRequestProperty("Accept", "text/event-stream");
    h.setConnectTimeout(15000);
    h.setReadTimeout(75000);   // sunucu 30 sn'de bir yoklama gonderir; gelmiyorsa baglanti olmustur
    conn = h;
    try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), "UTF-8"))) {
      String event = "";
      for (String line; (line = r.readLine()) != null; ) {
        if (cfg == null || !cfg.optString("rt").equals(c.optString("rt"))) return;
        if (line.startsWith("event:")) event = line.substring(6).trim();
        else if (line.startsWith("data:")) {
          if (event.equals("put") || event.equals("patch")) apply(event, new JSONObject(line.substring(5).trim()));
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

  private static synchronized void apply(String event, JSONObject m) throws JSONException {
    String[] p = m.getString("path").replaceAll("^/+", "").split("/");
    Object data = m.opt("data");
    int depth = p[0].length() == 0 ? 0 : p.length;
    if (event.equals("patch") && data instanceof JSONObject) {
      JSONObject d = (JSONObject) data;
      for (Iterator<String> it = d.keys(); it.hasNext(); ) {
        String k = it.next();
        String[] full = (depth == 0 ? k : m.getString("path").replaceAll("^/+", "") + "/" + k).split("/");
        set(full, full.length, d.opt(k));
      }
    } else set(p, depth, data);
    evaluate();
  }

  private static void set(String[] p, int depth, Object data) throws JSONException {
    boolean gone = data == null || data == JSONObject.NULL;
    if (depth == 0) { records = data instanceof JSONObject ? (JSONObject) data : new JSONObject(); return; }
    if (depth == 1) { if (gone) records.remove(p[0]); else records.put(p[0], data); return; }
    if (depth != 2) return;   // urun icindeki degisiklikler zili etkilemez
    JSONObject o = records.optJSONObject(p[0]);
    if (o == null) { if (gone) return; o = new JSONObject(); records.put(p[0], o); }
    if (gone) o.remove(p[1]); else o.put(p[1], data);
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

  private static synchronized void evaluate() {
    if (app == null) return;
    JSONObject c = cfg;
    Set<String> now = new HashSet<>();
    String title = null, text = null;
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
        if (!seen.contains(key)) {
          seen.add(key);
          title = ready ? "✔ Sipariş hazır" : k.has("voices") && !k.has("items") ? "🎤 Sesli mesaj" : "Yeni mutfak siparişi";
          text = k.optString("label");
        }
      }
    }
    final boolean ring = !now.isEmpty() && c != null && !c.optBoolean("mute");
    final boolean changed = !now.equals(ringing);
    ringing = now;
    final String tt = title, tx = text;
    if (first && c != null && records.length() > 0) first = false;
    final Context a = app;
    ui.post(() -> {
      if (tt != null) { AlertService.notifyUser(a, tt, tx); wake(a); }
      if (changed || !ring) AlertService.alarm(a, ring);
    });
  }

  private static void wake(Context c) {
    try {
      PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
      pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "seyir:wake").acquire(8000);
    } catch (Exception e) { }
  }
}
