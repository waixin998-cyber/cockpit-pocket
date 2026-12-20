package io.cockpit.pocket;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;

public class Schedule extends JobService {
  private static final int JOB = 7123;
  private static final String CHANNEL = "quota_low", POST = "android.permission.POST_NOTIFICATIONS";
  private static final int[] MINUTES = {0, 15, 30, 60, 180, 360, 720, 1440};
  private static final int[] LIMITS = {0, 5, 10, 15, 20, 30, 50};

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("schedule", 0);
  }

  private static int index(int[] values, int v) {
    for (int i = 0; i < values.length; i++) if (values[i] == v) return i;
    return 0;
  }

  private static Spinner choices(
      Main m, LinearLayout root, String title, String[] labels, int selected) {
    TextView t = new TextView(m);
    t.setText(title);
    root.addView(t);
    Spinner s = new Spinner(m);
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(m, android.R.layout.simple_spinner_item, labels);
    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    s.setAdapter(adapter);
    s.setSelection(selected);
    root.addView(s);
    return s;
  }

  public static void settings(Main m) {
    SharedPreferences p = prefs(m);
    LinearLayout root = new LinearLayout(m);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = (int) (20 * m.getResources().getDisplayMetrics().density);
    root.setPadding(pad, pad, pad, pad);
    Spinner interval =
        choices(
            m,
            root,
            "自动刷新频率",
            new String[] {"关闭", "15 分钟", "30 分钟", "1 小时", "3 小时", "6 小时", "12 小时", "每天"},
            index(MINUTES, p.getInt("minutes", 0)));
    Spinner threshold =
        choices(
            m,
            root,
            "低额度提醒阈值（剩余）",
            new String[] {"不提醒", "5%", "10%", "15%", "20%", "30%", "50%"},
            index(LIMITS, p.getInt("limit", 10)));
    TextView note = new TextView(m);
    note.setText("开启后会在联网时后台查询账号额度。省电策略可能推迟刷新。提醒不含账号详情，需允许通知。关闭自动刷新会同时停用提醒。");
    root.addView(note);
    ScrollView scroll = new ScrollView(m);
    scroll.addView(root);
    new AlertDialog.Builder(m)
        .setTitle("后台刷新与提醒")
        .setView(scroll)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "保存",
            (d, i) -> {
              int minutes = MINUTES[interval.getSelectedItemPosition()],
                  limit = LIMITS[threshold.getSelectedItemPosition()];
              p.edit().putInt("minutes", minutes).putInt("limit", limit).apply();
              boolean ok = configure(m, true);
              m.render();
              Toast.makeText(
                      m,
                      !ok ? "调度失败，请检查应用权限与后台限制" : minutes == 0 ? "已关闭自动刷新" : "已设置后台刷新",
                      Toast.LENGTH_LONG)
                  .show();
              if (ok && minutes > 0 && limit > 0 && !allowed(m))
                m.requestPermissions(new String[] {POST}, 7123);
            })
        .show();
  }

  public static void restore(Context c) {
    configure(c, false);
  }

  private static boolean configure(Context c, boolean changed) {
    int minutes = prefs(c).getInt("minutes", 0);
    try {
      JobScheduler js = (JobScheduler) c.getSystemService(JOB_SCHEDULER_SERVICE);
      if (changed) ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).cancel(JOB);
      if (minutes == 0) {
        js.cancel(JOB);
        return true;
      }
      long period = minutes * 60000L;
      if (!changed)
        for (JobInfo j : js.getAllPendingJobs())
          if (j.getId() == JOB && j.getIntervalMillis() == period) return true;
      JobInfo info =
          new JobInfo.Builder(JOB, new ComponentName(c, Schedule.class))
              .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
              .setPersisted(true)
              .setPeriodic(period)
              .build();
      return js.schedule(info) == JobScheduler.RESULT_SUCCESS;
    } catch (RuntimeException e) {
      return false;
    }
  }

  private static boolean allowed(Context c) {
    return Build.VERSION.SDK_INT < 33
        || c.checkSelfPermission(POST) == PackageManager.PERMISSION_GRANTED;
  }

  private void alertLow() {
    if (!allowed(this)) return;
    try {
      NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
      Notification.Builder b = new Notification.Builder(this);
      if (Build.VERSION.SDK_INT >= 26) {
        Class<?> type = Class.forName("android.app.NotificationChannel");
        Object channel =
            type.getConstructor(String.class, CharSequence.class, int.class)
                .newInstance(CHANNEL, "低额度提醒", 3);
        NotificationManager.class.getMethod("createNotificationChannel", type).invoke(nm, channel);
        Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL);
      }
      PendingIntent open =
          PendingIntent.getActivity(
              this,
              JOB,
              new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      nm.notify(
          JOB,
          b.setSmallIcon(android.R.drawable.stat_notify_more)
              .setContentTitle("低额度提醒")
              .setContentText("有账号剩余额度较低，点击打开应用查看。")
              .setContentIntent(open)
              .setAutoCancel(true)
              .setOnlyAlertOnce(true)
              .setVisibility(Notification.VISIBILITY_SECRET)
              .build());
    } catch (Exception ignored) {
      /* Notification restrictions must not break scheduled work. */
    }
  }

  private Thread worker;

  @Override
  public boolean onStartJob(JobParameters params) {
    int threshold = prefs(this).getInt("limit", 10);
    if (prefs(this).getInt("minutes", 0) == 0) return false;
    Handler main = new Handler(Looper.getMainLooper());
    worker =
        new Thread(
            () -> {
              Thread current = Thread.currentThread();
              int[] result = null;
              try {
                result = Vault.refreshAll(getApplicationContext(), threshold);
              } catch (Exception ignored) {
              }
              final int[] counts = result;
              main.post(
                  () -> {
                    if (worker != current) return;
                    worker = null;
                    try {
                      if (counts != null
                          && counts.length >= 3
                          && threshold > 0
                          && prefs(this).getInt("minutes", 0) > 0
                          && prefs(this).getInt("limit", 10) == threshold) {
                        if (counts[2] > 0) alertLow();
                        else if (counts[1] == 0)
                          ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                              .cancel(JOB);
                      }
                    } finally {
                      jobFinished(params, false);
                    }
                  });
            },
            "quota-schedule");
    worker.start();
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters params) {
    if (worker != null) worker.interrupt();
    worker = null;
    return false;
  }
}
