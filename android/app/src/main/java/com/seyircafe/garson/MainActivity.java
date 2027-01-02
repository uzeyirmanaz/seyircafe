package com.seyircafe.garson;

import android.content.ContentValues;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import java.io.FileOutputStream;
import java.io.OutputStream;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;

public class MainActivity extends Activity {
  private static final String URL = "@@URL@@";
  private WebView web;
  private boolean askedBattery;
  private PermissionRequest micRequest;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    web = new WebView(this);
    FrameLayout root = new FrameLayout(this);
    root.setFitsSystemWindows(true);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setUserAgentString(s.getUserAgentString() + " SeyirGarson");
    // ekran kapaliyken sayfa calismaya devam etsin
    if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
    web.addJavascriptInterface(new Bridge(), "SeyirNative");
    web.setWebViewClient(new WebViewClient() {
      // kopru yalnizca kendi sitemize acik kalsin: diger adresler tarayicida acilir
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if ("https".equals(u.getScheme()) && Uri.parse(URL).getHost().equals(u.getHost())) return false;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { }
        return true;
      }
    });
    // sesli not: mikrofon yalnizca kendi sitemize acilir
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(final PermissionRequest r) {
        runOnUiThread(() -> {
          boolean audio = java.util.Arrays.asList(r.getResources()).contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
          if (!audio || !Uri.parse(URL).getHost().equals(r.getOrigin().getHost())) { r.deny(); return; }
          if (checkSelfPermission("android.permission.RECORD_AUDIO") == PackageManager.PERMISSION_GRANTED) { grantMic(r); return; }
          if (micRequest != null) micRequest.deny();
          micRequest = r;
          requestPermissions(new String[] {"android.permission.RECORD_AUDIO"}, 2);
        });
      }
    });
    root.addView(web);
    setContentView(root);
    // izinler acilista istenir: bildirim ve sesli mesaj icin mikrofon
    if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS", "android.permission.RECORD_AUDIO"}, 1);
    else if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[] {"android.permission.RECORD_AUDIO"}, 1);
    web.loadUrl(URL);
  }

  private void grantMic(PermissionRequest r) {
    r.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
  }

  @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
    if (code != 2 || micRequest == null) return;
    if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) grantMic(micRequest); else micRequest.deny();
    micRequest = null;
  }

  private void askBattery() {
    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
    if (askedBattery || pm.isIgnoringBatteryOptimizations(getPackageName())) return;
    askedBattery = true;
    try {
      startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
    } catch (Exception e) { }
  }

  class Bridge {
    @JavascriptInterface public void notify(final String title, final String text) {
      runOnUiThread(() -> AlertService.notifyUser(getApplicationContext(), title, text));
    }
    @JavascriptInterface public void alarm(final boolean on) {
      runOnUiThread(() -> AlertService.alarm(getApplicationContext(), on));
    }
    @JavascriptInterface public String version() { return "2.6"; }
    // QR kartlari: dosyayi Indirilenler klasorune kaydeder (Android 10+)
    @JavascriptInterface public boolean saveFile(String name, String mime, String base64) {
      if (Build.VERSION.SDK_INT < 29) return false;
      try {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, mime);
        Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(Base64.decode(base64, Base64.DEFAULT)); }
        return true;
      } catch (Exception e) { return false; }
    }
    // hazir PDF'i telefonun yazdirma ekranina verir
    @JavascriptInterface public void printPdf(final String name, String base64) {
      final byte[] pdf = Base64.decode(base64, Base64.DEFAULT);
      runOnUiThread(() -> {
        PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
        pm.print(name, new PrintDocumentAdapter() {
          @Override public void onLayout(PrintAttributes o, PrintAttributes n, CancellationSignal c, LayoutResultCallback cb, Bundle b) {
            if (c.isCanceled()) { cb.onLayoutCancelled(); return; }
            cb.onLayoutFinished(new PrintDocumentInfo.Builder(name + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true);
          }
          @Override public void onWrite(PageRange[] pages, ParcelFileDescriptor dst, CancellationSignal c, WriteResultCallback cb) {
            try (OutputStream o = new FileOutputStream(dst.getFileDescriptor())) { o.write(pdf); cb.onWriteFinished(new PageRange[] {PageRange.ALL_PAGES}); }
            catch (Exception e) { cb.onWriteFailed(e.toString()); }
          }
        }, new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape()).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build());
      });
    }
    @JavascriptInterface public void speak(final String text) {
      runOnUiThread(() -> AlertService.say(getApplicationContext(), text));
    }
    @JavascriptInterface public void watch(String json) { Watcher.configure(getApplicationContext(), json); }
    @JavascriptInterface public void quiet(String ids) { Watcher.quiet(ids); }
    @JavascriptInterface public void poke() { }
    @JavascriptInterface public void session(final boolean on) {
      runOnUiThread(() -> {
        Intent i = new Intent(MainActivity.this, AlertService.class);
        try {
          if (!on) { Watcher.stop(); AlertService.alarm(getApplicationContext(), false); stopService(i); return; }
          if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
          askBattery();
        } catch (Exception e) { }
      });
    }
  }

  // geri hareketi once sayfanin icinde bir adim geri gider; gidecek yer yoksa arka plana alir
  @Override public void onBackPressed() {
    web.evaluateJavascript("!!(window.appBack && window.appBack())", handled -> {
      if (!"true".equals(handled)) moveTaskToBack(true);
    });
  }

  @Override protected void onDestroy() {
    Watcher.stop();
    AlertService.alarm(getApplicationContext(), false);
    stopService(new Intent(this, AlertService.class));
    web.destroy();
    super.onDestroy();
  }
}
