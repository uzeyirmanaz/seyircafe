package com.seyircafe.garson;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.wifi.WifiManager;
import android.os.*;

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
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
    ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).notify(nextId++, b.build());
  }

  static void alarm(Context c, boolean on) {
    Vibrator v = (Vibrator) c.getSystemService(VIBRATOR_SERVICE);
    if (!on) {
      if (player != null) { player.release(); player = null; v.cancel(); }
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
      m.prepare();
      m.start();
      player = m;
      v.vibrate(new long[] {0, 500, 700}, 0, loud());
    } catch (Exception e) { notifyUser(c, "Yeni mutfak siparişi", "Alarm sesi açılamadı"); }
  }

  @Override public int onStartCommand(Intent i, int flags, int id) {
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

  @Override public void onTaskRemoved(Intent root) { alarm(getApplicationContext(), false); stopSelf(); }

  @Override public void onDestroy() {
    if (cpu != null && cpu.isHeld()) cpu.release();
    if (wifi != null && wifi.isHeld()) wifi.release();
    super.onDestroy();
  }

  @Override public IBinder onBind(Intent i) { return null; }
}
