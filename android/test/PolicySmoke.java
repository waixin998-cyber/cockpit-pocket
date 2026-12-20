package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

public final class PolicySmoke {
  static String response, mime;
  static int http, calls;
  static final java.util.List<String> sent = new java.util.ArrayList<>();

  static void check(boolean result) {
    if (!result) throw new AssertionError();
  }

  static final class Fake extends ChatSmoke.Mock {
    Fake(URL uri) {
      super(uri);
    }

    public int getResponseCode() throws IOException {
      super.getResponseCode();
      calls++;
      sent.add(ChatSmoke.body);
      return http;
    }

    public InputStream getInputStream() {
      return fixture();
    }

    public InputStream getErrorStream() {
      return fixture();
    }

    public String getContentType() {
      return mime;
    }

    public String getHeaderField(String name) {
      return "x-request-id".equals(name) ? "req_12345678" : null;
    }

    private InputStream fixture() {
      return new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
    }
  }

  static String exchange(Bridge b, boolean streaming) throws Exception {
    JSONObject req =
        new JSONObject()
            .put("model", "gpt-6.3-astra")
            .put("stream", streaming)
            .put(
                "messages",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("role", "user")
                            .put("content", "fixture_text_not_logged")));
    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    calls = 0;
    sent.clear();
    Protocol.Timing timing = new Protocol.Timing();
    b.exchange(wire, req, Collections.emptyMap(), timing);
    check(calls == 2 && timing.policyHits == 2 && timing.policyRetries == 1);
    JSONObject first = new JSONObject(sent.get(0)), second = new JSONObject(sent.get(1));
    check(
        !second.optString("prompt_cache_key").isEmpty()
            && !first.optString("prompt_cache_key").equals(second.optString("prompt_cache_key")));
    check(first.getJSONArray("input").length() == second.getJSONArray("input").length());
    check(!b.lastPolicyBlock.policyDiagnostic().contains("fixture_text_not_logged"));
    check(b.lastPolicyBlock.policyDiagnostic().contains("req_12345678"));
    return wire.toString("UTF-8");
  }

  public static void main(String[] args) throws Exception {
    URL.setURLStreamHandlerFactory(
        p ->
            p.equals("https")
                ? new URLStreamHandler() {
                  protected URLConnection openConnection(URL uri) {
                    return new Fake(uri);
                  }
                }
                : null);
    Vault.data = new LinkedHashMap<>();
    Vault.data.put("a", new JSONObject().put("token", "stub").put("renew", "not_used"));
    try (AutoCloseableBridge opened = new AutoCloseableBridge()) {
      Bridge b = opened.bridge;
      mime = "application/json";
      response =
          "{\"error\":{\"code\":\""
              + UpstreamFault.BIO
              + "\",\"message\":\"currently overloaded bearer"
              + " sensitive\"}}";
      for (int status : new int[] {400, 401, 503, 200}) {
        http = status;
        String wire = exchange(b, true);
        check(
            wire.startsWith("HTTP/1.1 400 ")
                && wire.contains("\"code\":\"" + UpstreamFault.BIO + "\""));
        check(wire.contains("\"upstream_status\":" + status) && !wire.contains("sensitive"));
      }

      mime = "text/event-stream";
      http = 200;
      response =
          "event: response.failed\n"
              + "data:"
              + " {\"response\":{\"model\":\"gpt-6.3-astra\",\"status\":\"failed\"},\"error\":{\"message\":\"This"
              + " content was flagged for possible "
              + UpstreamFault.FLAG
              + ".\"}}";
      String wire = exchange(b, true);
      check(
          wire.startsWith("HTTP/1.1 200 ")
              && wire.contains("data: {")
              && wire.contains("\"error\":"));
      check(wire.contains("\"code\":\"" + UpstreamFault.BIO + "\"") && !wire.contains("[DONE]"));
      check(
          b.lastPolicyBlock.faultStage.equals("sse")
              && b.lastPolicyBlock.reported.equals("gpt-6.3-astra"));
      wire = exchange(b, false);
      check(
          wire.startsWith("HTTP/1.1 400 ")
              && wire.contains("\"code\":\"" + UpstreamFault.BIO + "\""));

      response =
          "data: {\"type\":\"error\",\"body\":{\"error\":{\"type\":\""
              + UpstreamFault.BIO
              + "\"}}}\n\n";
      check(exchange(b, true).contains("\"code\":\"" + UpstreamFault.BIO + "\""));

      response =
          "data:"
              + " {\"type\":\"response.incomplete\",\"response\":{\"incomplete_details\":{\"reason\":\"content_filter\"}}}\n\n";
      wire = exchange(b, true);
      check(
          wire.contains("\"code\":\"content_filter\"")
              && !wire.contains("finish_reason")
              && !wire.contains("[DONE]"));

      Protocol.Timing original = b.lastPolicyBlock;
      calls = 0;
      check(
          Probe.cleanSvg(b).contains("固定绘图请求也被拦截") && calls == 2 && b.lastPolicyBlock == original);
      JSONObject probe = new JSONObject(ChatSmoke.body);
      check(
          probe.getJSONArray("input").length() == 1
              && !probe.has("tools")
              && !probe.toString().contains("fixture_text_not_logged"));
    }
    System.out.println(
        "PASS policy HTTP/SSE/JSON, error-only termination, no retry, safe diagnosis and clean SVG"
            + " probe");
  }

  private static final class AutoCloseableBridge implements AutoCloseable {
    final Bridge bridge;

    AutoCloseableBridge() throws Exception {
      bridge = new Bridge(null, "a");
    }

    public void close() {
      bridge.close();
    }
  }
}
