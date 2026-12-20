package io.cockpit.pocket;

import java.io.*;
import org.json.*;

public class LatencySmoke {
  static void check(boolean b) {
    if (!b) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    JSONObject src =
        new JSONObject()
            .put("model", "gpt-6.3-astra")
            .put(
                "messages",
                new JSONArray().put(new JSONObject().put("role", "user").put("content", "test")));
    JSONObject req = Chat.convert(src);
    Protocol.prepare(req);
    Protocol p = new Protocol();
    p.adapt("test", req, new Protocol.Timing());
    check(!req.has("reasoning") && !req.has("service_tier"));
    for (String level : new String[] {"none", "minimal", "low", "medium", "high", "xhigh", "max"}) {
      src.put("reasoning", new JSONObject().put("summary", "auto").put("effort", level));
      req = Chat.convert(src);
      Protocol.prepare(req);
      check(Protocol.reasoning(req).equals(level));
      src.put("reasoning_effort", level).getJSONObject("reasoning").remove("effort");
      req = Chat.convert(src);
      Protocol.prepare(req);
      check(
          Protocol.reasoning(req).equals(level)
              && req.getJSONObject("reasoning").getString("summary").equals("auto"));
      src.remove("reasoning_effort");
    }
    src.remove("reasoning");
    src.put("reasoning_summary", "concise");
    req = Chat.convert(src);
    p.adapt("test", req, new Protocol.Timing());
    check(
        !req.getJSONObject("reasoning").has("effort")
            && req.getJSONObject("reasoning").getString("summary").equals("concise"));
    src.remove("reasoning_summary");
    src.put("reasoning", new JSONObject().put("mode", "persistent"));
    req = Chat.convert(src);
    Protocol.reasoning(req);
    check(!req.getJSONObject("reasoning").has("effort"));
    src.remove("reasoning");
    src.put("model", "other");
    req = Chat.convert(src);
    Protocol.reasoning(req);
    check(!req.has("reasoning"));
    Protocol.Timing t = new Protocol.Timing();
    String delta = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"测试\"}\n\n";
    String done = "data: {\"type\":\"response.completed\",\"response\":{}}\n\n";
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    InputStream in =
        new InputStream() {
          byte[] a = delta.getBytes("UTF-8"), b = done.getBytes("UTF-8");
          int pos = 0;

          public int read() {
            throw new AssertionError();
          }

          public int read(byte[] dest, int off, int len) {
            if (pos == 1) check(out.size() == a.length && t.first >= 0 && !t.done);
            if (pos >= 2) return -1;
            byte[] x = pos++ == 0 ? a : b;
            System.arraycopy(x, 0, dest, off, x.length);
            return x.length;
          }
        };
    Protocol.relay(in, out, t);
    check(t.done && out.toString("UTF-8").equals(delta + done));
    System.out.println(
        "PASS: no injected effort, explicit levels preserved, persistent and other models, first"
            + " delta forwarded before completion");
  }
}
