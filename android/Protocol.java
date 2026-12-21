package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class Protocol {
  volatile String catalog;
  final Map<String, Boolean> summarySupport = new java.util.concurrent.ConcurrentHashMap<>();

  void learn(String owner, JSONObject catalog) {
    JSONArray a = catalog.optJSONArray("models");
    if (a == null) a = catalog.optJSONArray("data");
    if (a == null) return;
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o != null
          && "gpt-6.3-astra".equals(o.optString("slug", o.optString("id")))
          && !"hide".equals(o.optString("visibility"))) {
        summarySupport.put(owner, o.optBoolean("supports_reasoning_summary_parameter", true));
        return;
      }
    }
  }

  void adapt(String owner, JSONObject req, Timing t) throws Exception {
    t.effort = reasoning(req);
    // Ask for public summaries on explicit reasoning turns, never choose an effort.
    JSONObject r = req.optJSONObject("reasoning");
    if (r != null
        && !r.has("summary")
        && !Boolean.FALSE.equals(summarySupport.get(owner))
        && "gpt-6.3-astra".equals(req.optString("model"))
        && Arrays.asList("minimal", "low", "medium", "high", "xhigh", "max").contains(t.effort))
      r.put("summary", "auto");
  }

  volatile String catalogStatus = "正在同步，当前为本地预设，尚未确认账号权限";

  Protocol() throws Exception {
    catalog =
        list(
            Arrays.asList(
                "gpt-6.3-astra",
                "gpt-6.2-sol",
                "gpt-6.1-terra",
                "gpt-5.6",
                "gpt-5.5",
                "gpt-5.4",
                "gpt-5.4-mini",
                "gpt-5.3-codex",
                "gpt-5.2-codex"),
            "preset");
  }

  static String list(Collection<String> ids, String source) throws Exception {
    JSONArray models = new JSONArray();
    for (String id : ids)
      models.put(
          new JSONObject()
              .put("id", id)
              .put("object", "model")
              .put("created", 0)
              .put("owned_by", "openai"));
    return new JSONObject()
        .put("object", "list")
        .put("data", models)
        .put("source", source)
        .toString();
  }

  static Set<String> ids(JSONObject result) throws Exception {
    Set<String> ids = new LinkedHashSet<>();
    JSONArray a = result.optJSONArray("models");
    if (a == null) a = result.getJSONArray("data");
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o == null || "hide".equals(o.optString("visibility"))) continue;
      String id = o.optString("slug", o.optString("id"));
      if (id.matches("[A-Za-z0-9._:-]{1,128}")) ids.add(id);
    }
    return ids;
  }

  void sync(Bridge b) {
    if (b.ctx == null) return;
    try {
      Set<String> shared = null;
      for (String id : b.pool) {
        if (b.server.isClosed()) return;
        JSONObject o = Vault.load(b.ctx).get(id);
        HttpsURLConnection c =
            (HttpsURLConnection)
                new URL("https://chatgpt.com/backend-api/codex/models?client_version=0.178.0")
                    .openConnection();
        b.upstreams.add(c);
        try {
          c.setInstanceFollowRedirects(false);
          c.setUseCaches(false);
          c.setConnectTimeout(6000);
          c.setReadTimeout(8000);
          c.setRequestProperty("Authorization", "Bearer " + o.getString("token"));
          if (!Vault.str(o, "acct").isEmpty())
            c.setRequestProperty("ChatGPT-Account-Id", o.getString("acct"));
          int status = c.getResponseCode();
          if (status != 200) {
            catalogStatus = "目录同步 HTTP " + status + " · 当前为本地预设，权限未确认";
            return;
          }
          JSONObject metadata = new JSONObject(Vault.read(c.getInputStream()));
          learn(id, metadata);
          Set<String> next = ids(metadata);
          if (shared == null) shared = next;
          else shared.retainAll(next);
        } finally {
          b.upstreams.remove(c);
          c.disconnect();
        }
      }
      if (shared != null && !shared.isEmpty()) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (shared.contains("gpt-6.3-astra")) ordered.add("gpt-6.3-astra");
        ordered.addAll(shared);
        catalog = list(ordered, "upstream");
        catalogStatus =
            "上游目录 · 账号交集 "
                + ordered.size()
                + " 个 · "
                + (shared.contains("gpt-6.3-astra") ? "列出 Astra" : "未列出 Astra");
      } else catalogStatus = "未获取到共同模型 · 当前为本地预设，权限未确认";
    } catch (Exception ignored) {
      catalogStatus = "目录同步异常 · 当前为本地预设，权限未确认";
    }
  }

  static final class UpstreamError {
    final int status;
    final String body;

    UpstreamError(int status, String body) {
      this.status = status;
      this.body = body;
    }

    String message() {
      try {
        JSONObject root = new JSONObject(body);
        for (String path : new String[] {"error.message", "message", "detail"}) {
          Object value = root;
          for (String part : path.split("\\."))
            value = value instanceof JSONObject ? ((JSONObject) value).opt(part) : null;
          if (value instanceof String && !((String) value).trim().isEmpty())
            return safeMessage((String) value);
        }
      } catch (Exception ignored) {
      }
      return "Upstream HTTP " + status + ": no readable error details";
    }

    UpstreamFault fault() {
      try {
        JSONObject root = new JSONObject(body);
        Object error = UpstreamFault.nested(root.optJSONObject("response"), "error");
        if (error == null) error = UpstreamFault.nested(root, "error");
        if (error == null) error = UpstreamFault.nested(root.optJSONObject("body"), "error");
        return UpstreamFault.of(error == null ? root : error, "http");
      } catch (JSONException invalid) {
        return UpstreamFault.of(body.trim().isEmpty() ? message() : body, "http");
      }
    }

    JSONObject envelope() throws Exception {
      JSONObject parsed;
      try {
        parsed = new JSONObject(body);
      } catch (Exception ignored) {
        parsed = new JSONObject();
      }
      JSONObject source = parsed.optJSONObject("error");
      if (source == null) source = parsed;
      JSONObject clean = new JSONObject().put("message", message());
      for (String field : new String[] {"type", "code", "param"}) {
        String v = source.optString(field, "");
        if (v.matches("[a-zA-Z0-9_.-]{1,64}") && !v.startsWith("sk-") && !v.startsWith("cp-"))
          clean.put(field, v);
      }
      return new JSONObject().put("error", clean).put("upstream_status", status);
    }
  }

  static String safeMessage(String value) {
    if (value == null || value.trim().isEmpty()) return "Upstream returned an empty error response";
    String s =
        value
            .trim()
            .replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
            .replaceAll("(?s)<[^>]{0,512}>", " ")
            .replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", " ")
            .replaceAll(
                "(?i)(access_token|refresh_token|id_token|authorization|api[_-]?key|password|bearer\\s+|\\bsk-|\\bcp-|\\beyJ[A-Za-z0-9_-]+\\.).*",
                "[redacted]")
            .replaceAll("\\s+", " ")
            .trim();
    if (s.length() > 2048) s = s.substring(0, 2048) + "…";
    return s.isEmpty() ? "Upstream request failed" : s;
  }

  static UpstreamError upstreamError(int status, InputStream body) {
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      if (body != null) {
        byte[] buffer = new byte[2048];
        int n;
        while (bytes.size() < 32768
            && (n = body.read(buffer, 0, Math.min(buffer.length, 32768 - bytes.size()))) > 0)
          bytes.write(buffer, 0, n);
      }
      return new UpstreamError(status, new String(bytes.toByteArray(), StandardCharsets.UTF_8));
    } catch (Exception ignored) {
      return new UpstreamError(status, "");
    } finally {
      if (body != null)
        try {
          body.close();
        } catch (Exception ignored) {
        }
    }
  }

  static JSONObject errorEnvelope(int status, String body) throws Exception {
    return new UpstreamError(status, body).envelope();
  }

  static String eventError(String body) {
    try {
      JSONObject e = new JSONObject(body);
      UpstreamFault fault = UpstreamFault.fromEvent(e, e.optString("type"));
      if (fault != null) return fault.getMessage();
    } catch (Exception ignored) {
    }
    return null;
  }

  static void json(OutputStream out, String content) throws Exception {
    byte[] data = content.getBytes("UTF-8");
    out.write(
        ("HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n"
                + "Content-Length: "
                + data.length
                + "\r\n\r\n")
            .getBytes("US-ASCII"));
    out.write(data);
  }

  static byte[] body(InputStream in, Map<String, String> h) throws Exception {
    DataInputStream input = new DataInputStream(in);
    ByteArrayOutputStream result = new ByteArrayOutputStream();
    boolean chunk = h.containsKey("transfer-encoding");
    if (chunk
        && (!"chunked".equalsIgnoreCase(h.get("transfer-encoding"))
            || h.containsKey("content-length"))) throw new IOException();
    for (int count = 0; count < 8192; count++) {
      int n =
          chunk
              ? Integer.parseInt(Bridge.line(input).split(";", 2)[0], 16)
              : Integer.parseInt(h.get("content-length"));
      if (n < 0 || n > 4194304 - result.size()) throw new IOException();
      if (n == 0) {
        if (!chunk || !Bridge.line(input).isEmpty()) throw new IOException();
        return result.toByteArray();
      }
      byte[] buf = new byte[n];
      input.readFully(buf);
      result.write(buf);
      if (!chunk) return result.toByteArray();
      if (!Bridge.line(input).isEmpty()) throw new IOException();
    }
    throw new IOException();
  }

  static void prepare(JSONObject request) throws Exception {
    request.put("stream", true).put("store", false);
    for (String key :
        new String[] {
          "temperature",
          "top_p",
          "max_output_tokens",
          "max_tokens",
          "stream_options",
          "prompt_cache_retention",
          "truncation",
          "presence_penalty",
          "frequency_penalty"
        }) request.remove(key);
    if (request.isNull("instructions") || request.optString("instructions").trim().isEmpty())
      request.put("instructions", "");
    request.put("include", new JSONArray().put("reasoning.encrypted_content"));
    String tier = request.optString("service_tier", "");
    if ("fast".equals(tier)) request.put("service_tier", "priority");
    else if (!"priority".equals(tier) && !"ultrafast".equals(tier)) request.remove("service_tier");
    if (request.opt("input") instanceof String) {
      JSONObject text =
          new JSONObject().put("type", "input_text").put("text", request.getString("input"));
      JSONObject user =
          new JSONObject().put("role", "user").put("content", new JSONArray().put(text));
      request.put("input", new JSONArray().put(user));
    }
    JSONArray items = request.getJSONArray("input");
    for (int i = 0; i < items.length(); i++) {
      JSONObject item = items.optJSONObject(i);
      if (item != null && "system".equals(item.optString("role"))) item.put("role", "developer");
    }
  }

  static String reasoning(JSONObject req) throws Exception {
    JSONObject r = req.optJSONObject("reasoning");
    if (req.has("persistent_reasoning")
        || (r != null && (r.has("mode") || r.has("persistent") || r.has("type"))))
      return "Agent 自定义";
    if (r == null || r.isNull("effort")) return "未指定";
    String effort = r.optString("effort", "");
    return Arrays.asList(
                "none",
                "disabled",
                "minimal",
                "low",
                "medium",
                "high",
                "xhigh",
                "max",
                "persistent")
            .contains(effort)
        ? effort
        : "Agent 自定义";
  }

  static final class Timing {
    final long start = System.nanoTime();
    volatile long headers = -1, first = -1, end = -1;
    volatile int status, attempts;
    volatile boolean done;
    String effort = "未指定";
    volatile long summaryAt = -1, toolAt = -1;
    volatile int beats, calls;
    volatile String phase = "正在连接";
    volatile boolean clientGone;
    boolean streaming, toolsDisabled;
    volatile String outcome = "";
    String requested = "";
    volatile String reported = "";
    volatile long reasoningTokens = -1, promptTokens = -1, cachedTokens = -1;
    volatile boolean gotSummary;
    volatile String faultCode = "", faultStage = "", requestId = "";
    volatile int policyHits, policyRetries;
    final long utcMillis = System.currentTimeMillis();
    int messages, tools, toolResults;
    boolean cleanProbe;
    int member;

    String route() {
      return "账号 "
          + member
          + " · 请求 "
          + requested
          + "\n上游报告："
          + (reported.isEmpty()
              ? "未提供"
              : reported.equals(requested) ? reported + "（一致）" : reported + "（名称不同）");
    }

    boolean toolReturn;

    void failure(Exception error) {
      if (error instanceof UpstreamFault && ((UpstreamFault) error).policy()) {
        UpstreamFault fault = (UpstreamFault) error;
        faultCode = fault.code;
        faultStage = fault.stage;
        outcome = "上游内容拦截";
      } else if (clientGone) outcome = "客户端已断开";
      else if (error instanceof SocketTimeoutException) outcome = phase + "超时";
      else if (error instanceof EOFException) outcome = "上游提前断流";
      else failed(error.getMessage());
    }

    String policyDiagnostic() {
      java.text.SimpleDateFormat date =
          new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
      date.setTimeZone(TimeZone.getTimeZone("UTC"));
      return date.format(new Date(utcMillis))
          + (cleanProbe ? " · SVG 自检" : " · 客户端请求")
          + " · "
          + faultCode
          + " · "
          + faultStage
          + " · 上游 HTTP "
          + status
          + "\n"
          + route()
          + "\n消息 "
          + messages
          + " · 工具 "
          + tools
          + " · 工具结果 "
          + toolResults
          + " · 上游请求 "
          + attempts
          + " 次"
          + "\n上游请求 ID："
          + (requestId.isEmpty() ? "未提供" : requestId);
    }

    void failed(String hint) {
      String msg = hint == null ? "" : hint.toLowerCase(Locale.ROOT);
      outcome =
          msg.contains(UpstreamFault.FLAG) || msg.contains("content_filter")
              ? "上游内容拦截"
              : msg.contains("没有返回正文")
                  ? "空回复，未完成"
                  : msg.contains("工具")
                      ? "工具调用不完整"
                      : msg.contains("overloaded") ? "上游繁忙" : "上游或连接异常";
    }

    long elapsed() {
      return (System.nanoTime() - start) / 1000000L;
    }

    String seconds(long ms) {
      return ms < 0 ? "—" : String.format(Locale.ROOT, "%.2f 秒", ms / 1000.0);
    }

    String summary() {
      return route()
          + "\n推理用量："
          + (reasoningTokens < 0 ? "未提供" : reasoningTokens + " tokens")
          + " · 摘要："
          + (gotSummary ? "有" : "无")
          + "\n缓存："
          + (promptTokens < 0
              ? "上游未报告"
              : cachedTokens < 0
                  ? "命中率未报告（输入 " + promptTokens + "）"
                  : cachedTokens
                      + "/"
                      + promptTokens
                      + "（"
                      + (promptTokens == 0 ? 0 : cachedTokens * 100 / promptTokens)
                      + "%）")
          + "\n"
          + (toolReturn ? "工具回传 · " : "")
          + "Agent 推理："
          + effort
          + " · "
          + (end < 0
              ? phase
              : !outcome.isEmpty()
                  ? outcome
                  : done ? "已返回" : status >= 400 ? "HTTP " + status : "未完成")
          + "\n"
          + (tools == 0 ? "Agent 未提供工具" : toolsDisabled ? "Agent 禁用本轮调用" : "Agent 提供工具 " + tools)
          + " · 请求调用 "
          + calls
          + " · 历史结果 "
          + toolResults
          + "\n"
          + (policyHits == 0 ? "" : "策略拦截 " + policyHits + " 次（自动重试 " + policyRetries + " 次）\n")
          + (streaming ? "流式 · 保活 " + beats + " 次" : "非流式")
          + " · 上游请求 "
          + attempts
          + " 次\n响应头 "
          + seconds(headers)
          + " · 首段摘要 "
          + seconds(summaryAt)
          + "\n首次工具 "
          + seconds(toolAt)
          + " · 正文首字 "
          + seconds(first)
          + "\n总耗时 "
          + seconds(end < 0 ? elapsed() : end)
          + (faultCode.isEmpty()
              ? ""
              : "\n" + faultCode + " · " + faultStage + " · 上游 HTTP " + status);
    }
  }

  static JSONObject complete(InputStream src) throws Exception {
    return relay(src, null);
  }

  static JSONObject relay(InputStream src, OutputStream out) throws Exception {
    return relay(src, out, null);
  }

  static JSONObject relay(InputStream src, OutputStream out, Timing timing) throws Exception {
    return relay(src, out, timing, null);
  }

  static JSONObject relay(InputStream src, OutputStream out, Timing timing, Chat chat)
      throws Exception {
    BufferedReader reader = new BufferedReader(new InputStreamReader(src, "UTF-8"));
    StringBuilder frame = new StringBuilder(), data = new StringBuilder();
    String declaredType = "";
    for (; ; ) {
      String line = reader.readLine();
      boolean eof = line == null;
      if (eof && frame.length() == 0) break;
      if (eof) line = "";
      if (frame.length() + line.length() > 16777216)
        throw new IOException("Stream event too large");
      frame.append(line).append('\n');
      if (line.startsWith("data:")) data.append(line.substring(5).trim()).append('\n');
      if (line.startsWith("event:")) declaredType = line.substring(6).trim();
      if (!line.isEmpty()) continue;
      String raw = data.toString().trim();
      if (raw.equals("[DONE]")) break;
      if (!raw.isEmpty()) {
        JSONObject event = new JSONObject(raw);
        String type = event.optString("type", declaredType);
        if (timing != null
            && chat == null
            && timing.first < 0
            && "response.output_text.delta".equals(type)
            && !event.optString("delta").isEmpty()) timing.first = timing.elapsed();
        if (timing != null
            && "response.output_item.added".equals(type)
            && event.optJSONObject("item") != null) {
          String kind = event.getJSONObject("item").optString("type");
          if ("reasoning".equals(kind)) timing.phase = "上游推理中";
          if ("function_call".equals(kind)) timing.phase = "生成工具参数中";
        }
        if (!event.has("type") && !type.isEmpty()) event.put("type", type);
        if (chat != null) chat.observe(event.optJSONObject("response"));
        UpstreamFault fault = UpstreamFault.fromEvent(event, type);
        if (fault != null) throw fault;
        if (type.equals("response.completed") || type.equals("response.incomplete")) {
          JSONObject response = event.getJSONObject("response");
          if (chat != null)
            response = chat.finish(response, out, type.equals("response.incomplete"));
          else if (out != null) {
            out.write(frame.toString().getBytes("UTF-8"));
            out.flush();
          }
          if (timing != null) timing.done = type.equals("response.completed");
          return response;
        }
        if (chat != null) chat.event(event, out);
      }
      if (out != null && chat == null) {
        out.write(frame.toString().getBytes("UTF-8"));
        out.flush();
      }
      frame.setLength(0);
      data.setLength(0);
      declaredType = "";
      if (eof) break;
    }
    throw new EOFException("上游连接提前结束，未收到完成事件");
  }
}
