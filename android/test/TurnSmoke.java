package io.cockpit.pocket;

import java.io.*;
import org.json.*;

public class TurnSmoke {
  static void check(boolean x) {
    if (!x) throw new AssertionError();
  }

  static Chat chat() throws Exception {
    return new Chat(new JSONObject().put("model", "test"));
  }

  static JSONObject item(String type, int idx) throws Exception {
    return new JSONObject().put("type", "response." + type).put("output_index", idx);
  }

  public static void main(String[] a) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Chat c = chat();
    for (int i = 1; i <= 2; i++) {
      c.event(
          item("output_item.added", i)
              .put(
                  "item",
                  new JSONObject()
                      .put("type", "function_call")
                      .put("call_id", "call_" + i)
                      .put("name", "lookup")
                      .put("arguments", "")),
          out);
      for (String part : new String[] {"{\"n\":", i + "}"})
        c.event(item("function_call_arguments.delta", i).put("delta", part), out);
      c.event(item("function_call_arguments.done", i), out);
    }
    c.finish(
        new JSONObject()
            .put("output", new JSONArray().put(new JSONObject().put("type", "reasoning"))),
        out,
        false);
    String s = out.toString("UTF-8");
    check(
        s.contains("call_1")
            && s.contains("call_2")
            && s.contains("\"finish_reason\":\"tool_calls\"")
            && !s.contains("\"stop\""));
    out.reset();
    try {
      chat().finish(new JSONObject(), out, false);
      throw new AssertionError();
    } catch (IOException expected) {
      check(out.size() == 0);
    }
    c = chat();
    c.event(item("output_text.delta", 0).put("delta", "first"), out);
    JSONObject response =
        new JSONObject()
            .put(
                "output",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("type", "message")
                            .put(
                                "content",
                                new JSONArray()
                                    .put(
                                        new JSONObject()
                                            .put("type", "output_text")
                                            .put("text", "first last")))));
    c.finish(response, out, false);
    s = out.toString("UTF-8");
    check(s.contains(" last") && s.indexOf("first") == s.lastIndexOf("first"));
    Protocol.Timing t = new Protocol.Timing();
    t.failed("possible " + UpstreamFault.FLAG);
    check(t.outcome.equals("上游内容拦截"));
    System.out.println(
        "PASS: two split calls + reasoning-only final packet, empty stop rejected, missing text"
            + " suffix, error classification");
  }
}
