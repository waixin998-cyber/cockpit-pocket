package io.cockpit.pocket;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Base64;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.*;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** User-initiated Codex browser authorization. Never pass secrets to Android intents. */
final class Login {
  private static final String HOST = "https://auth.openai.com";
  private volatile BrowserAuth browser;
  private static final String CLIENT = "app_EMoamEEZ73f0CkXaXp7hrann";
  private static final long LIMIT = 900000L;
  private final Main m;
  private final AlertDialog dialog;
  private final Handler ui = new Handler();
  private final Thread worker = new Thread(this::run);
  private final long deadline = SystemClock.elapsedRealtime() + LIMIT;
  private volatile boolean cancelled;
  private volatile HttpsURLConnection active;
  private final Runnable timeout = () -> fail("浏览器授权已超时，请重新登录");

  static void start(Main m) {

    new Login(m).show();
  }

  private Login(Main main) {
    m = main;
    dialog =
        new AlertDialog.Builder(m)
            .setTitle("使用 ChatGPT 登录")
            .setMessage("正在准备本机安全回调…")
            .setNegativeButton("取消", null)
            .setPositiveButton("重新打开浏览器", null)
            .create();
  }

  private void show() {
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.setOnDismissListener(d -> stop());
    dialog.setOnCancelListener(d -> stop());
    dialog.show();
    dialog.getButton(-2).setOnClickListener(v -> stop());
    dialog.getButton(-1).setEnabled(false);
    dialog
        .getButton(-1)
        .setOnClickListener(
            v -> {
              if (!valid() || browser == null) return;
              try {
                m.startActivity(
                    new Intent(Intent.ACTION_VIEW, Uri.parse(browser.url))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
              } catch (RuntimeException e) {
                toast("无法打开系统浏览器");
              }
            });
    m.getWindow().getDecorView().addOnAttachStateChangeListener(listener);
    ui.postDelayed(timeout, LIMIT);
    worker.start();
  }

  private final android.view.View.OnAttachStateChangeListener listener =
      new android.view.View.OnAttachStateChangeListener() {
        public void onViewAttachedToWindow(android.view.View v) {}

        public void onViewDetachedFromWindow(android.view.View v) {
          stop();
        }
      };

  private void stop() {
    if (cancelled) return;
    cancelled = true;
    ui.removeCallbacksAndMessages(null);
    m.getWindow().getDecorView().removeOnAttachStateChangeListener(listener);
    worker.interrupt();
    m.stopService(new Intent(m, AuthWindow.class));
    BrowserAuth session = browser;
    if (session != null) new Thread(session::close).start();
    HttpsURLConnection c = active;
    if (c != null)
      new Thread(
              () -> {
                try {
                  c.disconnect();
                } catch (RuntimeException ignored) {
                }
              })
          .start();
    if (dialog.isShowing() && !m.isDestroyed()) dialog.dismiss();
  }

  private void toast(String text) {
    Toast.makeText(m, text, Toast.LENGTH_LONG).show();
  }

  private void fail(String text) {
    if (!cancelled && !m.isFinishing() && !m.isDestroyed()) toast(text);
    stop();
  }

  private boolean valid() {
    if (cancelled || m.isDestroyed() || m.isFinishing()) {
      stop();
      return false;
    }
    if (SystemClock.elapsedRealtime() >= deadline) {
      timeout.run();
      return false;
    }
    return true;
  }

  private void check() throws InterruptedIOException {
    if (cancelled || SystemClock.elapsedRealtime() >= deadline) throw new InterruptedIOException();
  }

  private static String required(JSONObject o, String field) throws IOException {
    Object v = o.opt(field);
    if (!(v instanceof String) || ((String) v).trim().isEmpty()) throw new IOException("授权响应不完整");
    return ((String) v).trim();
  }

  private static String enc(String s) throws Exception {
    return URLEncoder.encode(s, "UTF-8");
  }

  private void run() {
    try {
      try (BrowserAuth session = new BrowserAuth(CLIENT)) {
        browser = session;
        check();
        ui.post(
            () -> {
              if (!valid()) return;
              dialog.setMessage("请在系统浏览器完成 ChatGPT 登录和授权。无需设备代码。完成后请返回本应用，账号会自动保存。");
              dialog.getButton(-1).setEnabled(true);
              try {
                Intent i = new Intent(m, AuthWindow.class);
                if (android.os.Build.VERSION.SDK_INT >= 26) m.startForegroundService(i);
                else m.startService(i);
              } catch (RuntimeException ignored) {
              }
              dialog.getButton(-1).performClick();
            });
        String code = session.await(System.nanoTime() + LIMIT * 1000000L);
        check();
        if (code.isEmpty()) {
          ui.post(() -> fail("本次授权未获批准"));
          return;
        }
        ui.post(
            () -> {
              if (valid()) {
                dialog.getButton(-1).setEnabled(false);
                dialog.setMessage("正在确认授权…");
              }
            });
        String form =
            "grant_type=authorization_code&client_id="
                + CLIENT
                + "&redirect_uri="
                + enc(BrowserAuth.REDIRECT)
                + "&code="
                + enc(code)
                + "&code_verifier="
                + enc(session.verifier);
        JSONObject response = post("/oauth/token", form, true, this);
        String id = required(response, "id_token");
        JSONObject claims =
            new JSONObject(
                new String(
                    Base64.decode(id.split("\\.")[1], Base64.URL_SAFE | Base64.NO_WRAP), "UTF-8"));
        JSONObject tokens =
            new JSONObject()
                .put("id_token", id)
                .put("access_token", required(response, "access_token"))
                .put("refresh_token", required(response, "refresh_token"));
        JSONObject info = claims.optJSONObject("https://api.openai.com/auth");
        if (info != null && info.opt("chatgpt_account_id") instanceof String)
          tokens.put("account_id", info.getString("chatgpt_account_id"));
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        JSONObject auth =
            new JSONObject()
                .put("auth_mode", "chatgpt")
                .put("OPENAI_API_KEY", JSONObject.NULL)
                .put("tokens", tokens)
                .put("last_refresh", fmt.format(new Date()));
        check();
        session.finish(true);
        ui.post(
            () -> {
              if (valid()) {
                stop();
                m.acceptLogin(auth);
              }
            });
      }
    } catch (Exception e) {
      String msg =
          e instanceof Status
              ? e.getMessage()
              : e instanceof java.net.BindException
                  ? "本机 1455 端口已被占用，无法接收授权"
                  : "浏览器授权未完成，请检查网络或官方授权结果";
      ui.post(
          () -> {
            if (valid()) fail(msg);
          });
    }
  }

  /** Call on a worker thread; only the caller persists rotated credentials. */
  static JSONObject renew(String refreshToken) throws Exception {
    if (refreshToken == null || refreshToken.trim().isEmpty()) throw new IOException("请重新登录");
    try {
      JSONObject r =
          post(
              "/oauth/token",
              new JSONObject()
                  .put("client_id", CLIENT)
                  .put("grant_type", "refresh_token")
                  .put("refresh_token", refreshToken)
                  .toString(),
              false,
              null);
      required(r, "access_token");
      return r;
    } catch (Status e) {
      throw e;
    } catch (Exception e) {
      throw new IOException("登录续期失败");
    }
  }

  private static final class Status extends IOException {
    Status(int status) {
      super("授权服务返回 HTTP " + status);
    }
  }

  private static JSONObject post(String path, String payload, boolean form, Login login)
      throws Exception {
    HttpsURLConnection c = (HttpsURLConnection) new URL(HOST + path).openConnection();
    try {
      if (login != null) {
        login.active = c;
        login.check();
      }
      c.setInstanceFollowRedirects(false);
      c.setUseCaches(false);
      c.setConnectTimeout(12000);
      c.setReadTimeout(15000);
      c.setRequestMethod("POST");
      c.setDoOutput(true);
      c.setRequestProperty(
          "Content-Type", form ? "application/x-www-form-urlencoded" : "application/json");
      c.setRequestProperty("Accept", "application/json");
      byte[] bytes = payload.getBytes("UTF-8");
      c.setFixedLengthStreamingMode(bytes.length);
      try (OutputStream out = c.getOutputStream()) {
        if (login != null) login.check();
        out.write(bytes);
      }
      int status = c.getResponseCode();
      if (status != 200) throw new Status(status);
      try (InputStream in = c.getInputStream()) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
          if (login != null) login.check();
          if (b.size() + n > 262144) throw new IOException();
          b.write(buf, 0, n);
        }
        return new JSONObject(b.toString("UTF-8"));
      }
    } finally {
      if (login != null) login.active = null;
      c.disconnect();
    }
  }
}
