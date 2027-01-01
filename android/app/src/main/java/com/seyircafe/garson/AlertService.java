package com.seyircafe.garson;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.wifi.WifiManager;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

/** Personel girisi acikken cihazi uyanik tutar; bildirim ve mutfak alarmini calar. */
public class AlertService extends Service {
  private static final String LISTEN = "listen", ALERT = "alert";
  private static MediaPlayer player;
  private static int nextId = 100;
  private PowerManager.WakeLock cpu;
  private WifiManager.WifiLock wifi;

  private static AudioAttributes loud() {
    return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
  }

  private static void channels(Context c) {
    if (Build.VERSION.SDK_INT < 26) return;
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    nm.createNotificationChannel(new NotificationChannel(LISTEN, "Arka planda dinleme", NotificationManager.IMPORTANCE_LOW));
    NotificationChannel a = new NotificationChannel(ALERT, "Sipariş uyarıları", NotificationManager.IMPORTANCE_HIGH);
    a.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), loud());
    a.enableVibration(true);
    a.setVibrationPattern(new long[] {0, 400, 200, 400});
    a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
    nm.createNotificationChannel(a);
  }

  private static Notification.Builder builder(Context c, String channel) {
    channels(c);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, channel) : new Notification.Builder(c);
    PendingIntent open = PendingIntent.getActivity(c, 0,
        new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
    return b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(open);
  }

  static void notifyUser(Context c, String title, String text) {
    Notification.Builder b = builder(c, ALERT).setContentTitle(title).setContentText(text)
        .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PUBLIC);
    b.addAction(android.R.drawable.ic_lock_silent_mode, "Sustur", PendingIntent.getService(c, 1,
        new Intent(c, AlertService.class).setAction("quiet"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
    ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).notify(nextId++, b.build());
  }

  private static int oldVolume = -1;

  // zil calarken alarm sesi sonuna kadar acilir, susunca eski haline doner
  private static void volume(Context c, boolean up) {
    try {
      AudioManager am = (AudioManager) c.getSystemService(AUDIO_SERVICE);
      if (up) {
        if (oldVolume < 0) oldVolume = am.getStreamVolume(AudioManager.STREAM_ALARM);
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
      } else if (oldVolume >= 0) {
        am.setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0);
        oldVolume = -1;
      }
    } catch (Exception e) { }
  }

  // ---- zil yerine sesli okuma (yalnizca ana is parcaciginda kullanilir) ----
  private static final Handler main = new Handler(Looper.getMainLooper());
  private static TextToSpeech tts;
  private static boolean ttsReady, ttsBroken;
  private static String words, once;   // tekrar edilen siparis metni / bir kez soylenecek deneme
  private static int turn;

  private static AudioAttributes talk() {
    return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
  }

  private static void engine(final Context c) {
    if (tts != null) return;
    tts = new TextToSpeech(c.getApplicationContext(), status -> main.post(() -> {
      if (tts == null) return;
      if (status != TextToSpeech.SUCCESS || tts.setLanguage(new Locale("tr", "TR")) < TextToSpeech.LANG_AVAILABLE) { failed(c); return; }
      tts.setAudioAttributes(talk());
      tts.setSpeechRate(0.95f);
      tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
        @Override public void onStart(String id) { main.post(() -> started = id); }
        @Override public void onDone(String id) { main.postDelayed(() -> { if (id.equals("s" + turn)) play(c); }, 2500); }
        @Override public void onError(String id) { main.post(() -> { if (id.equals("s" + turn)) failed(c); }); }
      });
      ttsReady = true;
      play(c);
    }));
    main.postDelayed(() -> { if (!ttsReady) failed(c); }, 8000);
  }

  private static String started = "";

  private static void play(final Context c) {
    if (!ttsReady) return;
    final String text = words != null ? words : once;
    if (text == null) return;
    once = null;
    final String id = "s" + (++turn);
    String t = text.length() > 3900 ? text.substring(0, 3900) : text;
    if (tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) { failed(c); return; }
    if (words != null) ((Vibrator) c.getSystemService(VIBRATOR_SERVICE)).vibrate(new long[] {0, 400, 200, 400}, -1, loud());
    main.postDelayed(() -> { if (id.equals("s" + turn) && !id.equals(started)) failed(c); }, 6000);
  }

  // ses motoru calismazsa siparis sessiz kalmasin: zile donulur
  private static void failed(Context c) {
    ttsBroken = true;
    boolean pending = words != null;
    hush(c);
    if (tts != null) { tts.shutdown(); tts = null; ttsReady = false; }
    if (pending) bell(c);
  }

  private static void hush(Context c) {
    once = null;
    if (words == null) return;
    words = null;
    turn++;
    if (tts != null && ttsReady) tts.stop();
    ((Vibrator) c.getSystemService(VIBRATOR_SERVICE)).cancel();
    if (player == null) volume(c, false);
  }

  static void say(Context c, String text) {
    ttsBroken = false;
    once = text;
    if (tts == null) engine(c); else if (words == null) play(c);
  }

  /** ring: uyari calsin mi; speech: doluysa zil yerine bu metin tekrar tekrar okunur. */
  static void alarm(Context c, boolean ring, String speech) {
    if (!ring || speech == null || ttsBroken) {
      hush(c);
      bell(c, ring);
      return;
    }
    bell(c, false);
    if (speech.equals(words)) return;
    words = speech;
    turn++;
    volume(c, true);
    if (tts == null) engine(c); else play(c);
  }

  static void alarm(Context c, boolean on) { alarm(c, on, null); }

  private static void bell(Context c) { bell(c, true); }

  private static void bell(Context c, boolean on) {
    Vibrator v = (Vibrator) c.getSystemService(VIBRATOR_SERVICE);
    if (!on) {
      if (player != null) { player.release(); player = null; v.cancel(); if (words == null) volume(c, false); }
      return;
    }
    if (player != null) return;
    try {
      MediaPlayer m = new MediaPlayer();
      m.setAudioAttributes(loud());
      android.net.Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
      if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
      m.setDataSource(c, u);
      m.setLooping(true);
      m.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK);
      volume(c, true);
      m.prepare();
      m.start();
      player = m;
      v.vibrate(new long[] {0, 900, 300, 900, 600}, 0, loud());
    } catch (Exception e) { notifyUser(c, "Yeni mutfak siparişi", "Alarm sesi açılamadı"); }
  }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    if (i != null && "quiet".equals(i.getAction())) { Watcher.silence(); alarm(getApplicationContext(), false); }
    Notification n = builder(this, LISTEN).setContentTitle("SEYİR CAFE açık")
        .setContentText("Siparişler dinleniyor").setOngoing(true).build();
    if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    else startForeground(1, n);
    if (cpu == null) {
      cpu = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "seyir:alerts");
      cpu.acquire();
      wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "seyir:wifi");
      wifi.acquire();
    }
    return START_NOT_STICKY;
  }

  @Override public void onTaskRemoved(Intent root) { Watcher.stop(); alarm(getApplicationContext(), false); stopSelf(); }

  @Override public void onDestroy() {
    if (cpu != null && cpu.isHeld()) cpu.release();
    if (wifi != null && wifi.isHeld()) wifi.release();
    super.onDestroy();
  }

  @Override public IBinder onBind(Intent i) { return null; }
}
