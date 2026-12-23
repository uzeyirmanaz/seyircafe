package com.seyircafe.garson;

import android.app.Activity;
import android.content.Intent;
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
    web.setWebChromeClient(new WebChromeClient());
    root.addView(web);
    setContentView(root);
    if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 1);
    web.loadUrl(URL);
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
    @JavascriptInterface public void session(final boolean on) {
      runOnUiThread(() -> {
        Intent i = new Intent(MainActivity.this, AlertService.class);
        try {
          if (!on) { stopService(i); return; }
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
    AlertService.alarm(getApplicationContext(), false);
    stopService(new Intent(this, AlertService.class));
    web.destroy();
    super.onDestroy();
  }
}
