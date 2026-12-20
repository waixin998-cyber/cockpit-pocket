package io.cockpit.pocket;

import android.app.*;
import android.content.Intent;
import android.os.*;

/** Bounded foreground task only while the browser is in front. */
public final class AuthWindow extends Service {
  final Handler h = new Handler(Looper.getMainLooper());

  public IBinder onBind(Intent i) {
    return null;
  }

  public int onStartCommand(Intent i, int flags, int startId) {
    try {
      Notification n =
          RelayService.builder(this)
              .setContentTitle("Cockpit Pocket · 正在等待授权")
              .setContentText("仅本机回调，点此返回应用")
              .setContentIntent(RelayService.launcher(this))
              .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
              .setOngoing(true)
              .build();
      startForeground(510, n);
      h.postDelayed(() -> stopSelf(startId), 150000);
    } catch (RuntimeException e) {
      stopSelf(startId);
    }
    return START_NOT_STICKY;
  }

  public void onTimeout(int startId) {
    stopSelf(startId);
  }

  public void onDestroy() {
    h.removeCallbacksAndMessages(null);
    super.onDestroy();
  }
}
