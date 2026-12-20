package io.cockpit.pocket;

import java.io.*;
import org.json.*;

public final class ErrorSmoke {
  static void check(boolean x) {
    if (!x) throw new AssertionError();
  }

  public static void main(String[] a) throws Exception {
    String blocked =
        "{\"error\":{\"message\":\"This content was flagged for possible biological" + " risk\"}}";
    String output = Protocol.errorEnvelope(400, blocked).toString();
    check(output.contains(UpstreamFault.FLAG) && output.contains("upstream_status"));
    check(Protocol.safeMessage("{\"access_token\":\"secret\"}").contains("[redacted]"));
    check(
        Protocol.eventError(
                "{\"type\":\"response.failed\",\"response\":{\"error\":{\"message\":\"overloaded\"}}}")
            .equals("overloaded"));
    try {
      Protocol.complete(
          new ByteArrayInputStream(
              "data: {\"type\":\"response.failed\",\"error\":{\"message\":\"rejected\"}}\n\n"
                  .getBytes("UTF-8")));
      throw new AssertionError();
    } catch (IOException expected) {
      check(expected.getMessage().contains("rejected"));
    }
    try {
      Protocol.complete(
          new ByteArrayInputStream(
              "data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n"
                  .getBytes("UTF-8")));
      throw new AssertionError();
    } catch (IOException expected) {
    }
    JSONObject req =
        new JSONObject()
            .put("input", "你好")
            .put("truncation", "auto")
            .put("prompt_cache_retention", "24h");
    Protocol.prepare(req);
    check(
        !req.has("truncation")
            && !req.has("prompt_cache_retention")
            && req.getJSONArray("input").toString().contains("你好"));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Bridge.writeJsonError(
        out,
        400,
        Protocol.errorEnvelope(
            400,
            "{\"error\":{\"message\":\"Unsupported parameter:"
                + " test\",\"access_token\":\"secret\"}}"));
    check(
        !out.toString("UTF-8").contains("secret")
            && out.toString("UTF-8").contains("application/json"));
    out.reset();
    String delta = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"你好\"}\n\n";
    try {
      Protocol.relay(new ByteArrayInputStream(delta.getBytes("UTF-8")), out);
      throw new AssertionError();
    } catch (EOFException e) {
      Bridge.writeFailure(out, e);
    }
    check(
        out.toString("UTF-8").contains("stream_interrupted")
            && out.toString("UTF-8").startsWith(delta));
    out.reset();
    String ok = delta + "data: {\"type\":\"response.completed\",\"response\":{}}\n\n";
    Protocol.relay(new ByteArrayInputStream(ok.getBytes("UTF-8")), out);
    check(out.toString("UTF-8").equals(ok));
    System.out.println(
        "PASS: request normalization, detailed 400, redaction, failed, incomplete and successful"
            + " SSE");
  }
}
