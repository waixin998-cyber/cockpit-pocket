package io.cockpit.pocket;

import org.json.*;

public class CacheSmoke {
  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  static JSONObject convo(String first, String... tail) throws Exception {
    JSONArray messages =
        new JSONArray()
            .put(new JSONObject().put("role", "system").put("content", "system prompt"))
            .put(new JSONObject().put("role", "user").put("content", first));
    for (String text : tail)
      messages.put(new JSONObject().put("role", "user").put("content", text));
    return new JSONObject().put("model", "gpt-6.3-astra").put("messages", messages);
  }

  public static void main(String[] args) throws Exception {
    String model = "gpt-6.3-astra";
    String one = Continuity.conversationKey(model, convo("first question"));
    check(one.matches("[0-9a-f]{32}"));
    check(one.equals(Continuity.conversationKey(model, convo("first question", "second turn"))));
    check(!one.equals(Continuity.conversationKey(model, convo("another question"))));
    check(!one.equals(Continuity.conversationKey("gpt-6.2-sol", convo("first question"))));
    Bridge b = new Bridge(null, "a");
    try {
      JSONObject request = Chat.convert(convo("first question"));
      Protocol.prepare(request);
      String key = Continuity.conversationKey(model, convo("first question"));
      request.put("prompt_cache_key", key);
      check(request.getString("prompt_cache_key").matches("[A-Za-z0-9_-]{1,64}"));
      check(key.length() <= 64);
    } finally {
      b.close();
    }
    System.out.println(
        "PASS: stable cache key per conversation, distinct across first message and model");
  }
}
