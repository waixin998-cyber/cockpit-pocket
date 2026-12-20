package io.cockpit.pocket;

import android.app.*;
import android.content.*;
import android.os.*;

public final class RelayService extends Service {
  static final String CHANNEL = "local_api";
  private Bridge running;

  public IBinder onBind(Intent i) {
    return null;
  }

  static void start(Main m) {
    Intent i = new Intent(m, RelayService.class);
    if (Build.VERSION.SDK_INT >= 26) m.startForegroundService(i);
    else m.startService(i);
  }

  static PendingIntent launcher(Context c) {
    return PendingIntent.getActivity(
        c,
        4,
        new Intent(c, Main.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  static Notification.Builder builder(Context c) {
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
      nm.createNotificationChannel(
          new NotificationChannel(CHANNEL, "手机授权与本机服务", NotificationManager.IMPORTANCE_LOW));
      return new Notification.Builder(c, CHANNEL);
    }
    return new Notification.Builder(c);
  }

  static void loginDone(Main m) {
    if (m.hasWindowFocus()) return;
    try {
      NotificationManager nm = (NotificationManager) m.getSystemService(NOTIFICATION_SERVICE);
      nm.notify(
          512,
          builder(m)
              .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
              .setContentTitle("ChatGPT 授权完成")
              .setContentText("点此返回 Cockpit Pocket，选择账号启动本机 API")
              .setContentIntent(launcher(m))
              .setAutoCancel(true)
              .build());
    } catch (RuntimeException ignored) {
    }
  }

  public int onStartCommand(Intent i, int flags, int startId) {
    Bridge b = Bridge.live;
    if (b == null || i == null || "stop".equals(i.getAction())) {
      if (b != null) b.close();
      stopSelf(startId);
      return START_NOT_STICKY;
    }
    running = b;
    try {
      PendingIntent stop =
          PendingIntent.getService(
              this,
              8,
              new Intent(this, RelayService.class).setAction("stop"),
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification notification =
          builder(this)
              .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
              .setContentTitle("Cockpit Pocket · 本机 API 运行中")
              .setContentText("仅限本机 · " + b.pool.size() + " 个账号 · 点击管理")
              .setContentIntent(launcher(this))
              .setOngoing(true)
              .setOnlyAlertOnce(true)
              .addAction(android.R.drawable.ic_delete, "停止服务", stop)
              .build();
      startForeground(511, notification);
    } catch (RuntimeException e) {
      b.close();
      stopSelf(startId);
      android.widget.Toast.makeText(this, "前台服务启动失败，已关闭本机 API", android.widget.Toast.LENGTH_LONG)
          .show();
    }
    return START_NOT_STICKY;
  }

  public void onDestroy() {
    if (running != null && running == Bridge.live) running.close();
    super.onDestroy();
  }
}
