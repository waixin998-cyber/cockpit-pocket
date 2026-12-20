package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

public class RouteSmoke {
  static int turns;
  static String member;

  static void check(boolean b) {
    if (!b) throw new AssertionError();
  }

  static class Fake extends ChatSmoke.Mock {
    Fake(URL u) {
      super(u);
    }

    public InputStream getInputStream() throws IOException {
      try {
        JSONObject req = new JSONObject(ChatSmoke.body);
        check("gpt-6.3-astra".equals(req.getString("model")));
        check(!req.has("reasoning"));
        check(req.getJSONArray("include").getString(0).equals("reasoning.encrypted_content"));
        JSONArray output = new JSONArray();
        String auth = getRequestProperty("Authorization");
        if (++turns == 1) {
          member = auth;
          output.put(
              new JSONObject().put("type", "reasoning").put("encrypted_content", "opaque_fixture"));
          output.put(
              new JSONObject()
                  .put("type", "function_call")
                  .put("call_id", "call_1")
                  .put("name", "read_number")
                  .put("arguments", "{}"));
        } else {
          check(member.equals(auth));
          JSONArray input = req.getJSONArray("input");
          check(input.getJSONObject(1).getString("encrypted_content").equals("opaque_fixture"));
          String value = input.getJSONObject(3).getString("output");
          output.put(
              new JSONObject()
                  .put("type", "message")
                  .put(
                      "content",
                      new JSONArray()
                          .put(new JSONObject().put("type", "output_text").put("text", value))));
        }
        JSONObject response = new JSONObject().put("model", "gpt-6.3-astra").put("output", output);
        return new ByteArrayInputStream(
            ("data: "
                    + new JSONObject().put("type", "response.completed").put("response", response)
                    + "\n\n")
                .getBytes("UTF-8"));
      } catch (Exception ex) {
        throw new IOException(ex);
      }
    }
  }

  public static void main(String[] args) throws Exception {
    URL.setURLStreamHandlerFactory(
        p ->
            p.equals("https")
                ? new URLStreamHandler() {
                  protected URLConnection openConnection(URL u) {
                    return new Fake(u);
                  }
                }
                : null);
    Vault.data = new LinkedHashMap<>();
    for (String a : new String[] {"a", "b"}) Vault.data.put(a, new JSONObject().put("token", a));
    Bridge b = new Bridge(null, Arrays.asList("a", "b"));
    try {
      String result = Probe.run(b);
      System.out.println(result);
      check(result.contains("往返通过") && turns == 2 && b.nextId().equals("b"));
      JSONObject src = new JSONObject().put("model", "requested");
      Chat chat = new Chat(src);
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      chat.event(
          new JSONObject()
              .put("type", "response.created")
              .put("response", new JSONObject().put("model", "reported")),
          buf);
      chat.event(
          new JSONObject()
              .put("type", "response.reasoning_summary_text.delta")
              .put("delta", "public_summary"),
          buf);
      JSONObject resp =
          new JSONObject()
              .put("model", "reported")
              .put(
                  "output",
                  new JSONArray()
                      .put(
                          new JSONObject()
                              .put("type", "reasoning")
                              .put("encrypted_content", "opaque_fixture")
                              .put(
                                  "summary",
                                  new JSONArray()
                                      .put(
                                          new JSONObject()
                                              .put("type", "summary_text")
                                              .put("text", "public_summary"))))
                      .put(
                          new JSONObject()
                              .put("type", "message")
                              .put(
                                  "content",
                                  new JSONArray()
                                      .put(
                                          new JSONObject()
                                              .put("type", "output_text")
                                              .put("text", "answer")))));
      chat.finish(resp, buf, false);
      String wire = buf.toString("UTF-8");
      check(
          wire.contains("reasoning_content")
              && !wire.contains("opaque_fixture")
              && wire.contains("reported")
              && !wire.contains("requested")
              && wire.indexOf("public_summary") == wire.lastIndexOf("public_summary"));
      check(
          new Chat(src)
              .finish(resp, null, false)
              .getJSONArray("choices")
              .getJSONObject(0)
              .getJSONObject("message")
              .getString("reasoning_content")
              .equals("public_summary"));
      check(new Chat(src).packet(false, null).isNull("upstream_model"));
      System.out.println(
          "PASS: simulated two-turn probe, session affinity, encrypted continuity, model mismatch"
              + " and missing ID, summary streaming + JSON");
    } finally {
      b.close();
    }
  }
}
