package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Real local DSH provider adapter, mock Codex endpoint. No account credentials. */
public class DshSmoke {
  static final CountDownLatch headers = new CountDownLatch(1), tool = new CountDownLatch(1);
  static int turns;
  static String firstKey;

  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  static String frame(JSONObject e) {
    return "data: " + e + "\n\n";
  }

  static JSONObject event(String type) throws Exception {
    return new JSONObject().put("type", "response." + type);
  }

  static String done(JSONArray items) throws Exception {
    return frame(
        event("completed")
            .put("response", new JSONObject().put("model", "gpt-6.3-astra").put("output", items)));
  }

  static class Mock extends ChatSmoke.Mock {
    Mock(URL u) {
      super(u);
    }

    public int getResponseCode() throws IOException {
      super.getResponseCode();
      check(getReadTimeout() == 600000);
      try {
        if (++turns == 1) check(headers.await(8, TimeUnit.SECONDS));
      } catch (InterruptedException e) {
        throw new IOException(e);
      }
      return 200;
    }

    public InputStream getInputStream() throws IOException {
      try {
        JSONObject req = new JSONObject(ChatSmoke.body);
        check(req.getJSONObject("reasoning").getString("effort").equals("medium"));
        check(req.getJSONObject("reasoning").getString("summary").equals("auto"));
        check(req.getJSONArray("tools").getJSONObject(0).getString("name").equals("add_one"));
        String key = req.getString("prompt_cache_key");
        check(key.matches("[0-9a-f]{32}"));
        if (firstKey == null) firstKey = key;
        else check(firstKey.equals(key));
        if (turns == 2) {
          JSONArray input = req.getJSONArray("input");
          JSONObject result = input.getJSONObject(input.length() - 1);
          check(
              result.getString("type").equals("function_call_output")
                  && result.getString("call_id").equals("call_test")
                  && result.getString("output").equals("42"));
          JSONObject message =
              new JSONObject()
                  .put("type", "message")
                  .put(
                      "content",
                      new JSONArray()
                          .put(new JSONObject().put("type", "output_text").put("text", "42")));
          JSONObject response =
              new JSONObject()
                  .put("model", "gpt-6.3-astra")
                  .put("output", new JSONArray().put(message))
                  .put(
                      "usage",
                      new JSONObject()
                          .put("input_tokens", 100)
                          .put("output_tokens", 20)
                          .put(
                              "input_tokens_details",
                              new JSONObject().put("cached_tokens", 60)));
          return new ByteArrayInputStream(
              frame(event("completed").put("response", response)).getBytes("UTF-8"));
        }
        JSONObject call =
            new JSONObject()
                .put("type", "function_call")
                .put("name", "add_one")
                .put("call_id", "call_test")
                .put("arguments", "");
        String a =
            frame(event("reasoning_summary_text.delta").put("delta", "Checking "))
                + frame(event("reasoning_summary_text.done").put("text", "Checking numbers"))
                + frame(
                    event("reasoning_summary_part.done")
                        .put(
                            "part",
                            new JSONObject()
                                .put("type", "summary_text")
                                .put("text", "Checking numbers")))
                + frame(event("output_item.added").put("output_index", 2).put("item", call))
                + frame(
                    event("function_call_arguments.delta")
                        .put("output_index", 2)
                        .put("delta", "{\"n\":"));
        String b =
            frame(event("function_call_arguments.delta").put("output_index", 2).put("delta", "41"))
                + done(new JSONArray().put(call.put("arguments", "{\"n\":41}")));
        return new InputStream() {
          int step;

          public int read() {
            throw new AssertionError();
          }

          public int read(byte[] dest, int offset, int len) throws IOException {
            if (step > 1) return -1;
            if (step == 1)
              try {
                check(tool.await(4, TimeUnit.SECONDS));
              } catch (InterruptedException e) {
                throw new IOException(e);
              }
            byte[] bytes = (step++ == 0 ? a : b).getBytes("UTF-8");
            System.arraycopy(bytes, 0, dest, offset, bytes.length);
            return bytes.length;
          }
        };
      } catch (Exception e) {
        throw new IOException(e);
      }
    }
  }

  public static void main(String[] args) throws Exception {
    URL.setURLStreamHandlerFactory(
        p ->
            p.equals("https")
                ? new URLStreamHandler() {
                  protected URLConnection openConnection(URL u) {
                    return new Mock(u);
                  }
                }
                : null);
    Vault.data = new LinkedHashMap<>();
    Vault.data.put("fixture", new JSONObject().put("token", "stub"));
    Bridge bridge = new Bridge(null, "fixture");
    new Thread(bridge::serve).start();
    Process client =
        new ProcessBuilder("node", "test/DshSmoke.mjs")
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start();
    try {
      try (OutputStream in = client.getOutputStream()) {
        in.write(
            new JSONObject()
                .put("port", bridge.server.getLocalPort())
                .put("key", bridge.secret)
                .toString()
                .getBytes("UTF-8"));
      }
      BufferedReader lines = new BufferedReader(new InputStreamReader(client.getInputStream()));
      String line;
      boolean ok = false;
      while ((line = lines.readLine()) != null) {
        if (line.equals("headers")) headers.countDown();
        if (line.equals("tool")) tool.countDown();
        if (line.equals("complete")) ok = true;
      }
      check(client.waitFor() == 0 && ok && turns == 2);
      Protocol.Timing t = bridge.history.getLast();
      check(
          t.beats > 0
              && t.summaryAt >= 0
              && t.toolAt >= 0
              && t.calls == 1
              && t.tools == 1
              && t.first < 0);
      check(bridge.history.getFirst().toolReturn && bridge.pulses.getQueue().isEmpty());
      Protocol.Timing finished = bridge.history.getFirst();
      check(finished.promptTokens == 100 && finished.cachedTokens == 60);
      check(finished.summary().contains("60/100（60%）"));
      System.out.println(
          "PASS DSH pi-ai: headers acknowledged BEFORE upstream response; thinking_delta,"
              + " toolcall_delta BEFORE completion, local add_one(41), result 42, no duplicate"
              + " calls");
    } finally {
      client.destroyForcibly();
      bridge.close();
    }
  }
}
