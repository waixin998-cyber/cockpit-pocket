package io.cockpit.pocket;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

public class Main extends Activity {
  final int muted = PocketUI.GRAY;
  LinkedHashMap<String, JSONObject> rows;
  boolean busy, privateMode;
  String platform = "Codex";
  boolean renew;
  PocketUI ui;
  boolean offerService;

  boolean askNotifications(int code) {
    if (android.os.Build.VERSION.SDK_INT < 33
        || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == 0
        || getPreferences(0).getBoolean("askedNotifications", false)) return false;
    getPreferences(0).edit().putBoolean("askedNotifications", true).apply();
    requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, code);
    return true;
  }

  public void onRequestPermissionsResult(int code, String[] names, int[] results) {
    super.onRequestPermissionsResult(code, names, results);
    if (code == 5201) Login.start(this);
    if (code == 5202) Bridge.menu(this);
  }

  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (focus && ui != null) afterLogin();
  }

  void afterLogin() {
    if (!offerService || !hasWindowFocus() || isFinishing() || isDestroyed()) return;
    offerService = false;
    ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(512);
    ui.go(2);
    new AlertDialog.Builder(this)
        .setTitle("ChatGPT 授权成功")
        .setMessage("账号已加密保存在本机。现在选择要用于本机 API 的账号？")
        .setNegativeButton("稍后", null)
        .setPositiveButton("选择账号", (d, i) -> Bridge.menu(this))
        .show();
  }

  public void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(8192 | (android.os.Build.VERSION.SDK_INT >= 26 ? 16 : 0));
    getWindow().setStatusBarColor(PocketUI.BG);
    if (android.os.Build.VERSION.SDK_INT >= 26) getWindow().setNavigationBarColor(PocketUI.BG);
    if (b != null) {
      platform = b.getString("platform", "Codex");
      renew = b.getBoolean("renew");
    }
    privateMode = getPreferences(0).getBoolean("private", false);
    ui = new PocketUI(this, b == null ? 0 : b.getInt("page", 0));
    Schedule.restore(this);
  }

  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putInt("page", ui.page);
    b.putString("platform", platform);
    b.putBoolean("renew", renew);
  }

  protected void onResume() {
    super.onResume();
    reload();
  }

  void reload() {
    if (isDestroyed()) return;
    try {
      rows = Vault.load(this);
      render();
    } catch (Exception e) {
      new AlertDialog.Builder(this)
          .setMessage("无法打开本机加密存储，未覆盖原数据。")
          .setPositiveButton("退出", (d, i) -> finish())
          .setCancelable(false)
          .show();
    }
  }

  void msg(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  void draw() {
    if (ui == null) ui = new PocketUI(this, 0);
  }

  void render() {
    ui.show(true);
  }

  public void onBackPressed() {
    if (!ui.back()) super.onBackPressed();
  }

  TextView label(LinearLayout l, String s, int size, int color) {
    return ui.text(l, s, size, color);
  }

  void change(String id, String field, Object val) {
    if (field == null && Bridge.live != null) {
      msg("请先停止本机 API");
      return;
    }
    try {
      Vault.edit(this, id, field, val);
      reload();
    } catch (Exception e) {
      msg("保存失败");
    }
  }

  void manage(JSONObject o) {
    String id = o.optString("id");
    new AlertDialog.Builder(this)
        .setItems(
            new String[] {"修改备注", "移除本机账号"},
            (d, i) -> {
              if (i == 1) {
                new AlertDialog.Builder(this)
                    .setMessage("移除本机记录与已保存的令牌？原文件不受影响。此操作不会撤销服务端授权。")
                    .setPositiveButton("移除", (a, b) -> change(id, null, null))
                    .setNegativeButton("取消", null)
                    .show();
                return;
              }
              EditText input = new EditText(this);
              input.setText(o.optString("note"));
              input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
              new AlertDialog.Builder(this)
                  .setTitle("账号备注")
                  .setView(input)
                  .setPositiveButton(
                      "保存", (a, b) -> change(id, "note", input.getText().toString().trim()))
                  .setNegativeButton("取消", null)
                  .show();
            })
        .show();
  }

  void choose() {
    new AlertDialog.Builder(this)
        .setTitle("选择账号来源")
        .setItems(
            Platforms.names,
            (dlg, pos) -> {
              platform = Platforms.names[pos];
              boolean codex = platform.equals("Codex");
              CheckBox check = new CheckBox(this);
              check.setText("加密保存刷新令牌，过期后尝试续期（可能影响共用该令牌的其他客户端）");
              AlertDialog.Builder b =
                  new AlertDialog.Builder(this)
                      .setTitle(platform)
                      .setMessage(
                          (codex
                                  ? "支持 Cockpit 账号及 Codex auth.json。访问令牌加密存储，仅向 chatgpt.com"
                                      + " 查询额度。启用续期后会向 auth.openai.com 申请新令牌。"
                                  : "仅保存账号信息与额度快照，不导入令牌。")
                              + "同标识记录会被替换，请保管好原文件。");
              if (codex) b.setView(check);
              b.setPositiveButton(
                      "选择 JSON",
                      (d, i) -> {
                        renew = codex && check.isChecked();
                        startActivityForResult(
                            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("*/*"),
                            1);
                      })
                  .setNegativeButton("取消", null)
                  .show();
            })
        .show();
  }

  protected void onActivityResult(int r, int result, Intent data) {
    if (r != 1 || result != RESULT_OK || data == null) return;
    String source = platform;
    boolean allow = renew;
    new Thread(
            () -> {
              try {
                Object obj =
                    new JSONTokener(
                            Vault.read(getContentResolver().openInputStream(data.getData())))
                        .nextValue();
                if (obj instanceof JSONObject
                    && ((JSONObject) obj).optJSONArray("accounts") != null)
                  obj = ((JSONObject) obj).optJSONArray("accounts");
                JSONArray arr =
                    obj instanceof JSONArray ? (JSONArray) obj : new JSONArray().put(obj);
                LinkedHashMap<String, JSONObject> added = new LinkedHashMap<>();
                for (int i = 0; i < arr.length(); i++)
                  try {
                    JSONObject a = arr.getJSONObject(i);
                    JSONObject o =
                        source.equals("Codex") ? Vault.parse(a, allow) : Platforms.parse(a, source);
                    if (o != null) added.put(o.getString("id"), o);
                  } catch (Exception ignored) {
                  }
                if (Bridge.live != null) {
                  runOnUiThread(() -> msg("请先停止本机 API 再导入"));
                  return;
                }
                if (!added.isEmpty()) Vault.put(this, added.values());
                runOnUiThread(
                    () -> {
                      reload();
                      msg(
                          "导入 "
                              + added.size()
                              + " 个，跳过或重复 "
                              + (arr.length() - added.size())
                              + " 个");
                    });
              } catch (Exception e) {
                runOnUiThread(() -> msg("导入失败，请检查文件格式及大小（≤4 MB）"));
              }
            })
        .start();
  }

  void acceptLogin(JSONObject auth) {
    if (Bridge.live != null) {
      msg("请先停止本机 API 再登录");
      return;
    }
    try {
      JSONObject o = Vault.parse(auth, true);
      if (o == null) throw new Exception();
      Vault.put(this, Collections.singleton(o));
      reload();
      offerService = true;
      RelayService.loginDone(this);
      afterLogin();
      refresh(o.getString("id"));
    } catch (Exception e) {
      msg("无法保存登录结果");
    }
  }

  void refresh(String id) {
    if (busy) {
      msg("正在刷新，请稍候");
      return;
    }
    busy = true;
    msg("正在查询额度…");
    new Thread(
            () -> {
              String status;
              try {
                if (id == null) {
                  int[] n = Vault.refreshAll(this, 20);
                  status = "刷新成功 " + n[0] + " 个，失败 " + n[1] + " 个";
                } else {
                  Vault.refresh(this, id);
                  status = "额度已更新";
                }
              } catch (Vault.HttpError e) {
                status = e.code == 401 ? "登录已失效，请重新登录" : "查询失败 HTTP " + e.code;
              } catch (Exception e) {
                status = "查询或续期失败，保留原额度";
              }
              String text = status;
              runOnUiThread(
                  () -> {
                    busy = false;
                    reload();
                    msg(text);
                  });
            })
        .start();
  }
}
