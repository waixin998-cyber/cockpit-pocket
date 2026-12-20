package io.cockpit.pocket;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.URL;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class Vault {
  static SecretKey key;
  static LinkedHashMap<String, JSONObject> data;
  static final Object network = new Object();

  static Cipher cipher() throws Exception {
    return Cipher.getInstance("AES/GCM/NoPadding");
  }

  private static final String FIXED_RELAY_KEY = "fixed_key";

  static synchronized String relayKey(Context ctx, List<String> pool, String generated)
      throws Exception {
    load(ctx);
    SharedPreferences p = ctx.getSharedPreferences("relay", 0);
    String fixed = p.getString(FIXED_RELAY_KEY, null);
    if (fixed != null) return readRelayKey(fixed, RelayKey.FIXED_AAD);

    String value = generated;
    String legacy = p.getString("key", null);
    if (legacy != null) {
      try {
        value = readRelayKey(legacy, RelayKey.legacyAad(pool));
      } catch (java.security.GeneralSecurityException | IllegalArgumentException ignored) {
        // Older builds can only decrypt the most recent key using its original account group.
      }
    }
    RelayKey.Sealed sealed = RelayKey.seal(key, value);
    if (!p.edit()
        .putString(
            FIXED_RELAY_KEY,
            Base64.encodeToString(sealed.iv, 2) + ":" + Base64.encodeToString(sealed.body, 2))
        .remove("key")
        .commit()) throw new IOException("Could not save the local API key");
    return value;
  }

  private static String readRelayKey(String blob, byte[] aad)
      throws java.security.GeneralSecurityException {
    String[] parts = blob.split(":", -1);
    if (parts.length != 2) throw new IllegalArgumentException("Invalid local API key record");
    return RelayKey.open(key, Base64.decode(parts[0], 2), Base64.decode(parts[1], 2), aad);
  }

  static synchronized boolean resetRelayKey(Context ctx) {
    return ctx.getSharedPreferences("relay", 0)
        .edit()
        .remove(FIXED_RELAY_KEY)
        .remove("key")
        .commit();
  }

  static synchronized LinkedHashMap<String, JSONObject> load(Context ctx) throws Exception {
    if (data == null) {
      String blob = ctx.getSharedPreferences("vault", 0).getString("data", null);
      KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
      ks.load(null);
      if (!ks.containsAlias("accounts")) {
        if (blob != null) throw new IOException();
        KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        g.init(
            new KeyGenParameterSpec.Builder("accounts", 3)
                .setBlockModes("GCM")
                .setEncryptionPaddings("NoPadding")
                .build());
        g.generateKey();
      }
      key = (SecretKey) ks.getKey("accounts", null);
      LinkedHashMap<String, JSONObject> map = new LinkedHashMap<>();
      if (blob != null) {
        String[] parts = blob.split(":");
        Cipher c = cipher();
        c.init(2, key, new GCMParameterSpec(128, Base64.decode(parts[0], 2)));
        JSONArray a = new JSONArray(new String(c.doFinal(Base64.decode(parts[1], 2)), "UTF-8"));
        for (int i = 0; i < a.length(); i++) {
          JSONObject o = a.getJSONObject(i);
          map.put(o.getString("id"), o);
        }
      }
      data = map;
    }
    return new LinkedHashMap<>(data);
  }

  static synchronized void commit(Context ctx, LinkedHashMap<String, JSONObject> map)
      throws Exception {
    Cipher c = cipher();
    c.init(1, key);
    byte[] enc = c.doFinal(new JSONArray(map.values()).toString().getBytes("UTF-8"));
    String blob = Base64.encodeToString(c.getIV(), 2) + ":" + Base64.encodeToString(enc, 2);
    if (!ctx.getSharedPreferences("vault", 0).edit().putString("data", blob).commit())
      throw new IOException();
    data = map;
  }

  static synchronized void put(Context ctx, Collection<JSONObject> batch) throws Exception {
    LinkedHashMap<String, JSONObject> map = load(ctx);
    for (JSONObject o : batch) {
      String id = o.getString("id");
      JSONObject old = map.get(id);
      if (old != null)
        for (String k : new String[] {"note", "pin"}) if (old.has(k)) o.put(k, old.get(k));
      map.put(id, o);
    }
    commit(ctx, map);
  }

  static synchronized void edit(Context ctx, String id, String field, Object value)
      throws Exception {
    LinkedHashMap<String, JSONObject> map = load(ctx);
    if (!map.containsKey(id)) return;
    if (field == null) map.remove(id);
    else map.put(id, new JSONObject(map.get(id).toString()).put(field, value));
    commit(ctx, map);
  }

  static synchronized JSONObject replace(Context ctx, JSONObject old, JSONObject next)
      throws Exception {
    LinkedHashMap<String, JSONObject> map = load(ctx);
    String id = old.getString("id");
    JSONObject current = map.get(id);
    if (current == null
        || !str(current, "token").equals(str(old, "token"))
        || !str(current, "renew").equals(str(old, "renew"))) throw new IOException();
    for (String k : new String[] {"note", "pin"}) next.put(k, current.opt(k));
    map.put(id, next);
    commit(ctx, map);
    return next;
  }

  static String read(InputStream in) throws Exception {
    try (InputStream s = in) {
      ByteArrayOutputStream b = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = s.read(buf)) != -1) {
        if (b.size() + n > 4194304) throw new IOException();
        b.write(buf, 0, n);
      }
      return b.toString("UTF-8");
    }
  }

  static String str(JSONObject o, String k) {
    return o.opt(k) instanceof String ? o.optString(k).trim() : "";
  }

  static JSONObject parse(JSONObject a, boolean renew) throws Exception {
    JSONObject t = a.optJSONObject("tokens");
    if (t == null) t = a;
    String token = str(t, "access_token"), acct = str(t, "account_id"), email = str(a, "email");
    if (acct.isEmpty()) acct = str(a, "account_id");
    try {
      JSONObject jwt =
          new JSONObject(
              new String(Base64.decode(str(t, "id_token").split("\\.")[1], 10), "UTF-8"));
      if (email.isEmpty()) email = str(jwt, "email");
      if (acct.isEmpty())
        acct = str(jwt.getJSONObject("https://api.openai.com/auth"), "chatgpt_account_id");
    } catch (Exception ignored) {
    }
    JSONObject q = a.optJSONObject("quota");
    if (q == null && token.isEmpty()) return null;
    String id = str(a, "id");
    if (id.isEmpty()) id = acct.isEmpty() ? email : acct + ":" + email;
    if (id.isEmpty()) return null;
    JSONObject o =
        new JSONObject().put("id", id).put("name", email.isEmpty() ? id : email).put("acct", acct);
    if (!token.isEmpty()) o.put("token", token);
    if (renew && !str(t, "refresh_token").isEmpty()) o.put("renew", str(t, "refresh_token"));
    if (!str(a, "plan_type").isEmpty()) o.put("plan", str(a, "plan_type"));
    if (q != null)
      for (String k : new String[] {"hourly", "weekly"})
        if (q.optBoolean(k + "_window_present", true) && !q.isNull(k + "_percentage"))
          o.put(k, clamp(q.getDouble(k + "_percentage")))
              .put(k + "At", q.optLong(k + "_reset_time"))
              .put(k + "Min", q.optInt(k + "_window_minutes"));
    return o;
  }

  static int clamp(double n) {
    return (int) Math.round(Math.max(0, Math.min(100, n)));
  }

  static JSONObject quota(JSONObject o, JSONObject response) throws Exception {
    JSONObject rate = response.getJSONObject("rate_limit"), next = new JSONObject(o.toString());
    boolean found = false;
    for (String k : new String[] {"hourly", "weekly"}) {
      next.remove(k);
      JSONObject w = rate.optJSONObject(k.equals("hourly") ? "primary_window" : "secondary_window");
      if (w == null || w.isNull("used_percent")) continue;
      found = true;
      next.put(k, clamp(100 - Math.round(w.getDouble("used_percent"))))
          .put(k + "At", w.optLong("reset_at"))
          .put(k + "Min", w.optInt("limit_window_seconds") / 60);
    }
    if (!found) throw new IOException();
    next.put("time", System.currentTimeMillis() / 1000)
        .put("plan", response.optString("plan_type", o.optString("plan", "未知套餐")));
    return next;
  }

  static class HttpError extends IOException {
    int code;

    HttpError(int n) {
      code = n;
    }
  }

  static JSONObject query(JSONObject o) throws Exception {
    HttpsURLConnection c =
        (HttpsURLConnection) new URL("https://chatgpt.com/backend-api/wham/usage").openConnection();
    try {
      c.setInstanceFollowRedirects(false);
      c.setConnectTimeout(12000);
      c.setReadTimeout(15000);
      c.setUseCaches(false);
      c.setRequestProperty("Authorization", "Bearer " + o.getString("token"));
      if (!str(o, "acct").isEmpty()) c.setRequestProperty("ChatGPT-Account-Id", str(o, "acct"));
      int status = c.getResponseCode();
      if (status != 200) throw new HttpError(status);
      return new JSONObject(read(c.getInputStream()));
    } finally {
      c.disconnect();
    }
  }

  static JSONObject renewOnce(Context ctx, JSONObject previous) throws Exception {
    synchronized (network) {
      JSONObject current = load(ctx).get(previous.getString("id"));
      if (current == null) throw new IOException();
      if (!str(current, "token").equals(str(previous, "token"))) return current;
      JSONObject t = Login.renew(current.getString("renew"));
      JSONObject next =
          new JSONObject(current.toString()).put("token", t.getString("access_token"));
      if (!str(t, "refresh_token").isEmpty()) next.put("renew", str(t, "refresh_token"));
      return replace(ctx, current, next);
    }
  }

  static JSONObject refresh(Context ctx, String id) throws Exception {
    synchronized (network) {
      JSONObject o = load(ctx).get(id);
      if (o == null) throw new IOException();
      JSONObject r;
      try {
        r = query(o);
      } catch (HttpError e) {
        if (e.code != 401 || !o.has("renew")) throw e;
        o = renewOnce(ctx, o);
        r = query(o);
      }
      return replace(ctx, o, quota(o, r));
    }
  }

  static int[] refreshAll(Context ctx, int threshold) throws Exception {
    int[] result = new int[3];
    for (JSONObject o : load(ctx).values()) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
      if (!o.has("token")) continue;
      try {
        JSONObject n = refresh(ctx, o.getString("id"));
        result[0]++;
        if (Math.min(n.optInt("hourly", 101), n.optInt("weekly", 101)) <= threshold) result[2]++;
      } catch (Exception e) {
        result[1]++;
        if (e instanceof HttpError && ((HttpError) e).code == 429) break;
      }
    }
    return result;
  }
}
