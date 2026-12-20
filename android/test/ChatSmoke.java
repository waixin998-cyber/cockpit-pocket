package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

public class ChatSmoke {
  static volatile String upstream, body;

  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  static class Mock extends HttpsURLConnection {
    ByteArrayOutputStream post = new ByteArrayOutputStream();

    Mock(URL u) {
      super(u);
    }

    public void connect() {}

    public void disconnect() {}

    public boolean usingProxy() {
      return false;
    }

    public String getCipherSuite() {
      return "test";
    }

    public Certificate[] getLocalCertificates() {
      return null;
    }

    public Certificate[] getServerCertificates() {
      return null;
    }

    public OutputStream getOutputStream() {
      return post;
    }

    public int getResponseCode() throws IOException {
      body = post.toString("UTF-8");
      return 200;
    }

    public InputStream getInputStream() throws IOException {
      return new ByteArrayInputStream(upstream.getBytes("UTF-8"));
    }
  }

  static String post(Bridge b, JSONObject req, int code) throws Exception {
    HttpURLConnection c =
        (HttpURLConnection)
            new URL("http://127.0.0.1:" + b.server.getLocalPort() + "/v1/chat/completions")
                .openConnection(Proxy.NO_PROXY);
    c.setReadTimeout(3000);
    c.setDoOutput(true);
    c.setRequestProperty("Authorization", "Bearer " + (code == 401 ? "bad" : b.secret));
    c.setRequestProperty("Content-Type", "application/json");
    try (OutputStream out = c.getOutputStream()) {
      out.write(req.toString().getBytes("UTF-8"));
    }
    int actual = c.getResponseCode();
    if (actual != code) throw new AssertionError("status " + actual);
    if (code != 200) {
      c.disconnect();
      return "";
    }
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    try (InputStream in = c.getInputStream()) {
      int x;
      while ((x = in.read()) != -1) buf.write(x);
    }
    c.disconnect();
    return buf.toString("UTF-8");
  }

  public static void main(String[] args) throws Exception {
    URL.setURLStreamHandlerFactory(
        proto ->
            "https".equals(proto)
                ? new URLStreamHandler() {
                  protected URLConnection openConnection(URL u) {
                    return new Mock(u);
                  }
                }
                : null);
    Vault.data = new LinkedHashMap<>();
    Vault.data.put("test", new JSONObject().put("token", "fixture"));
    Bridge b = new Bridge(null, "test");
    new Thread(b::serve).start();
    try {
      JSONObject req =
          new JSONObject(
              "{\"model\":\"gpt-6.3-astra\",\"messages\":[{\"role\":\"system\",\"content\":\"test\"},{\"role\":\"user\",\"content\":\"hello\"}],\"stream\":true,\"stream_options\":{\"include_usage\":true},\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"lookup\",\"parameters\":{\"type\":\"object\"}}}],\"tool_choice\":\"auto\",\"max_tokens\":4096,\"temperature\":0.7}");
      post(b, req, 401);
      post(b, new JSONObject(), 400);
      upstream =
          "data: {\"type\":\"response.output_text.delta\",\"delta\":\"你好\"}\n\n"
              + "data:"
              + " {\"type\":\"response.completed\",\"response\":{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"你好\"}]}],\"usage\":{\"input_tokens\":3,\"output_tokens\":2}}}\n\n";
      String s = post(b, req, 200);
      check(
          s.contains("chat.completion.chunk")
              && s.indexOf("你好") == s.lastIndexOf("你好")
              && s.contains("你好")
              && s.contains("\"total_tokens\":5")
              && s.endsWith("data: [DONE]\n\n"));
      JSONObject converted = new JSONObject(body);
      check(
          converted.getJSONArray("tools").getJSONObject(0).getString("name").equals("lookup")
              && !converted.has("messages")
              && converted
                  .getJSONArray("input")
                  .getJSONObject(0)
                  .getString("role")
                  .equals("developer"));
      JSONObject normal = new JSONObject(post(b, req.put("stream", false), 200));
      check(
          normal
              .getJSONArray("choices")
              .getJSONObject(0)
              .getJSONObject("message")
              .getString("content")
              .equals("你好"));
      upstream =
          "data:"
              + " {\"type\":\"response.completed\",\"response\":{\"output\":[{\"type\":\"function_call\",\"call_id\":\"call_a\",\"name\":\"lookup\",\"arguments\":\"{}\"}]}}\n\n";
      JSONObject msg =
          new JSONObject(post(b, req, 200))
              .getJSONArray("choices")
              .getJSONObject(0)
              .getJSONObject("message");
      check(msg.getJSONArray("tool_calls").getJSONObject(0).getString("id").equals("call_a"));
      req.getJSONArray("messages")
          .put(msg)
          .put(
              new JSONObject()
                  .put("role", "tool")
                  .put("tool_call_id", "call_a")
                  .put("content", "result"));
      s = post(b, req.put("stream", true), 200);
      check(
          s.contains("\"finish_reason\":\"tool_calls\"")
              && s.contains("call_a")
              && body.contains("function_call_output")
              && body.contains("result"));
      upstream =
          "data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"message\":\"test"
              + " error\"}}}\n\n";
      s = post(b, req, 200);
      check(s.contains("test error") && !s.contains("[DONE]"));
      System.out.println(
          "PASS /v1/chat/completions loopback: 401, 400, 200 stream + JSON, usage, tools, history,"
              + " failure (mock HTTPS)");
    } finally {
      b.close();
    }
  }
}
