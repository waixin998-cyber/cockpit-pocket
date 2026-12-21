package io.cockpit.pocket;

import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Service-lifetime routing. No message text or tool results are persisted. */
final class Continuity {
  static final class Binding {
    final String owner, sealed;

    Binding(String owner, String sealed) {
      this.owner = owner;
      this.sealed = sealed;
    }
  }

  private final LinkedHashMap<String, Binding> routes = new LinkedHashMap<>(32, 0.75f, true);
  private int size;

  private void put(String key, Binding value) {
    Binding old = routes.put(key, value);
    if (old != null) size -= old.sealed.length();
    size += value.sealed.length();
    while (routes.size() > 256 || size > 2097152) {
      String k = routes.keySet().iterator().next();
      size -= routes.remove(k).sealed.length();
    }
  }

  static String session(Map<String, String> h, JSONObject src) throws Exception {
    String key = "";
    for (String field :
        new String[] {"session-id", "session_id", "x-session-id", "thread-id", "x-thread-id"})
      if (h.get(field) != null && !h.get(field).isEmpty()) {
        key = field + ":" + h.get(field);
        break;
      }
    if (key.isEmpty())
      for (String field : new String[] {"conversation_id", "thread_id", "prompt_cache_key"})
        if (!src.isNull(field) && !src.optString(field).isEmpty()) {
          key = field + ":" + src.optString(field);
          break;
        }
    return key.isEmpty()
        ? ""
        : "s:"
            + Arrays.toString(MessageDigest.getInstance("SHA-256").digest(key.getBytes("UTF-8")));
  }

  /**
   * Stable cache key for a conversation whose client sends no identifier. Only the leading system
   * prompt and first user message take part, so appending turns keeps the same key; no text leaves
   * this method.
   */
  static String conversationKey(String model, JSONObject src) throws Exception {
    MessageDigest sha = MessageDigest.getInstance("SHA-256");
    sha.update(("cockpit-pocket-cache:" + model).getBytes("UTF-8"));
    JSONArray messages = src.optJSONArray("messages");
    if (messages != null) {
      String system = null, firstUser = null;
      for (int i = 0; i < messages.length(); i++) {
        JSONObject m = messages.optJSONObject(i);
        if (m == null) continue;
        String role = m.optString("role", "");
        if (system == null && ("system".equals(role) || "developer".equals(role)))
          system = m.opt("content").toString();
        if (firstUser == null && "user".equals(role)) {
          firstUser = m.opt("content").toString();
          break;
        }
      }
      sha.update(("|s:" + (system == null ? "" : system)).getBytes("UTF-8"));
      sha.update(("|u:" + (firstUser == null ? "" : firstUser)).getBytes("UTF-8"));
    }
    byte[] digest = sha.digest();
    StringBuilder hex = new StringBuilder();
    for (int i = 0; i < 16; i++) hex.append(String.format("%02x", digest[i]));
    return hex.toString();
  }

  private static String call(String model, String id) {
    return "c:" + model + ":" + id;
  }

  synchronized String select(Bridge b, String session, JSONObject req) throws Exception {
    String model = req.getString("model");
    JSONArray input = req.getJSONArray("input");
    Binding route = session.isEmpty() ? null : routes.get(session);
    for (int i = input.length() - 1; i >= 0; i--) {
      JSONObject item = input.getJSONObject(i);
      if ("function_call_output".equals(item.optString("type"))) {
        Binding byCall = routes.get(call(model, item.getString("call_id")));
        if (byCall != null) {
          route = byCall;
          break;
        }
      }
    }
    String owner = route == null ? b.nextId() : route.owner;
    if (!session.isEmpty()) put(session, new Binding(owner, ""));
    JSONArray rebuilt = new JSONArray();
    for (int i = 0; i < input.length(); i++) {
      JSONObject item = input.getJSONObject(i);
      if ("function_call".equals(item.optString("type"))) {
        Binding found = routes.get(call(model, item.getString("call_id")));
        if (found != null && owner.equals(found.owner) && !found.sealed.isEmpty()) {
          JSONArray saved = new JSONArray(found.sealed);
          for (int j = 0; j < saved.length(); j++) rebuilt.put(saved.getJSONObject(j));
        }
        if (item.optString("arguments").trim().isEmpty()) item.put("arguments", "{}");
      }
      rebuilt.put(item);
    }
    req.put("input", rebuilt);
    return owner;
  }

  synchronized void save(String owner, String model, JSONArray output) throws Exception {
    JSONArray saved = new JSONArray();
    int bytes = 0;
    for (int i = 0; i < output.length(); i++) {
      JSONObject item = output.getJSONObject(i);
      String type = item.optString("type");
      if (type.equals("reasoning") && !item.isNull("encrypted_content")) {
        String data = item.optString("encrypted_content");
        if (!data.isEmpty() && data.length() < 524288) {
          JSONObject r =
              new JSONObject()
                  .put("type", "reasoning")
                  .put("summary", new JSONArray())
                  .put("encrypted_content", data);
          if (!item.isNull("id")) r.put("id", item.getString("id"));
          bytes += data.length();
          if (bytes <= 524288) saved.put(r);
        }
      }
      if (type.equals("function_call")) {
        String id = item.getString("call_id");
        if (id.length() <= 256)
          put(
              call(model, id),
              new Binding(owner, bytes > 524288 || saved.length() == 0 ? "" : saved.toString()));
        saved = new JSONArray();
        bytes = 0;
      }
    }
  }
}
