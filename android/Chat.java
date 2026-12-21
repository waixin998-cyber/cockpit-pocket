package io.cockpit.pocket;

import java.io.*;
import java.util.*;
import org.json.*;

/** One Chat Completions exchange. Tool execution stays with the client. */
final class Chat {
  final String model, id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "");
  final long created = System.currentTimeMillis() / 1000;
  final boolean includeUsage;
  boolean started, hasText;
  final Map<Integer, JSONObject> items = new TreeMap<>();
  final Map<Integer, StringBuilder> arguments = new HashMap<>();
  final Set<Integer> finishedCalls = new HashSet<>();
  final StringBuilder streamed = new StringBuilder();
  final StringBuilder summary = new StringBuilder();
  String reported = "";
  long reasoningTokens = -1, inputTokens = -1, cachedTokens = -1;
  String account;

  /** True once anything reached the client; only then is a retry unsafe. */
  boolean progressed() {
    return started || hasText || summary.length() > 0 || slots.size() > 0 || streamed.length() > 0;
  }

  Continuity continuity;
  Protocol.Timing timing;
  final Map<String, StringBuilder> publicParts = new HashMap<>();
  final Map<String, ToolSlot> slots = new LinkedHashMap<>();

  static final class ToolSlot {
    final int index;
    final String name;
    final StringBuilder sent = new StringBuilder();

    ToolSlot(int index, String name) {
      this.index = index;
      this.name = name;
    }
  }

  void observe(JSONObject response) {
    if (response == null) return;
    String name = response.optString("model", "");
    if (name.matches("[A-Za-z0-9_.:/-]{1,128}") && !name.equals("null")) reported = name;
    JSONObject usage = response.optJSONObject("usage");
    JSONObject details = usage == null ? null : usage.optJSONObject("output_tokens_details");
    if (details != null) reasoningTokens = details.optLong("reasoning_tokens", -1);
    JSONObject spent = usage == null ? null : usage.optJSONObject("input_tokens_details");
    if (usage != null) inputTokens = usage.optLong("input_tokens", inputTokens);
    if (spent != null) cachedTokens = spent.optLong("cached_tokens", cachedTokens);
    if (timing != null) {
      timing.reported = reported;
      timing.reasoningTokens = reasoningTokens;
      timing.promptTokens = inputTokens;
      timing.cachedTokens = cachedTokens;
    }
  }

  String outcome = "";

  Chat(JSONObject src) throws Exception {
    model = src.getString("model");
    JSONObject options = src.optJSONObject("stream_options");
    includeUsage = options != null && options.optBoolean("include_usage");
  }

  static JSONObject convert(JSONObject src) throws Exception {
    if (src.optInt("n", 1) != 1) throw new IOException();
    JSONObject req = new JSONObject();
    for (String k :
        new String[] {
          "model",
          "reasoning",
          "prompt_cache_key",
          "persistent_reasoning",
          "parallel_tool_calls",
          "tool_choice",
          "service_tier"
        }) if (!src.isNull(k)) req.put(k, src.get(k));
    if (req.optJSONObject("reasoning") != null)
      req.put("reasoning", new JSONObject(req.getJSONObject("reasoning").toString()));
    if (!src.isNull("reasoning_effort") || !src.isNull("reasoning_summary")) {
      JSONObject reasoning = req.optJSONObject("reasoning");
      if (reasoning == null) reasoning = new JSONObject();
      if (!src.isNull("reasoning_effort"))
        reasoning.put("effort", src.getString("reasoning_effort"));
      if (!src.isNull("reasoning_summary"))
        reasoning.put("summary", src.getString("reasoning_summary"));
      req.put("reasoning", reasoning);
    }
    JSONArray input = new JSONArray(), messages = src.getJSONArray("messages");
    for (int i = 0; i < messages.length(); i++) {
      JSONObject m = messages.getJSONObject(i);
      String role = m.getString("role");
      Object content = m.opt("content");
      if (role.equals("tool")) {
        String output = m.optString("content", "");
        if (content instanceof JSONArray) {
          StringBuilder s = new StringBuilder();
          JSONArray a = (JSONArray) content;
          for (int j = 0; j < a.length(); j++) s.append(a.getJSONObject(j).getString("text"));
          output = s.toString();
        }
        input.put(
            new JSONObject()
                .put("type", "function_call_output")
                .put("call_id", m.getString("tool_call_id"))
                .put("output", output));
        continue;
      }
      if (!Arrays.asList("user", "system", "assistant", "developer").contains(role))
        throw new IOException();
      boolean assistant = role.equals("assistant");
      JSONArray parts = new JSONArray();
      if (content instanceof String && !((String) content).isEmpty())
        parts.put(
            new JSONObject()
                .put("type", assistant ? "output_text" : "input_text")
                .put("text", content));
      if (content instanceof JSONArray) {
        JSONArray a = (JSONArray) content;
        for (int j = 0; j < a.length(); j++) {
          JSONObject p = a.getJSONObject(j);
          String type = p.getString("type");
          if (type.equals("text"))
            parts.put(
                new JSONObject()
                    .put("type", assistant ? "output_text" : "input_text")
                    .put("text", p.getString("text")));
          else if (type.equals("image_url") && role.equals("user")) {
            JSONObject image = p.getJSONObject("image_url");
            parts.put(
                new JSONObject()
                    .put("type", "input_image")
                    .put("image_url", image.getString("url"))
                    .put("detail", image.optString("detail", "auto")));
          } else throw new IOException();
        }
      }
      if (parts.length() > 0) input.put(new JSONObject().put("role", role).put("content", parts));
      JSONArray calls = m.optJSONArray("tool_calls");
      if (assistant && calls != null)
        for (int j = 0; j < calls.length(); j++) {
          JSONObject c = calls.getJSONObject(j), f = c.getJSONObject("function");
          input.put(
              new JSONObject()
                  .put("type", "function_call")
                  .put("call_id", c.getString("id"))
                  .put("name", f.getString("name"))
                  .put("arguments", f.getString("arguments")));
        }
    }
    if (input.length() == 0) throw new IOException();
    req.put("input", input);
    JSONArray tools = src.optJSONArray("tools");
    if (tools != null && tools.length() > 0) {
      JSONArray flat = new JSONArray();
      for (int i = 0; i < tools.length(); i++) {
        JSONObject f = tools.getJSONObject(i).getJSONObject("function");
        JSONObject t =
            new JSONObject()
                .put("type", "function")
                .put("name", f.getString("name"))
                .put("strict", f.optBoolean("strict", false));
        for (String k : new String[] {"description", "parameters"})
          if (!f.isNull(k)) t.put(k, f.get(k));
        flat.put(t);
      }
      req.put("tools", flat);
      if (!req.has("parallel_tool_calls")) req.put("parallel_tool_calls", true);
      JSONObject choice = src.optJSONObject("tool_choice");
      if (choice != null)
        req.put(
            "tool_choice",
            new JSONObject()
                .put("type", "function")
                .put("name", choice.getJSONObject("function").getString("name")));
    } else {
      req.remove("tool_choice");
      req.remove("parallel_tool_calls");
    }
    JSONObject fmt = src.optJSONObject("response_format");
    if (fmt != null) {
      if ("json_schema".equals(fmt.optString("type")))
        fmt =
            new JSONObject(fmt.getJSONObject("json_schema").toString()).put("type", "json_schema");
      req.put("text", new JSONObject().put("format", fmt));
    }
    return req;
  }

  JSONObject packet(boolean stream, JSONObject choice) throws Exception {
    JSONArray choices = new JSONArray();
    if (choice != null) choices.put(choice.put("index", 0));
    return new JSONObject()
        .put("id", id)
        .put("object", stream ? "chat.completion.chunk" : "chat.completion")
        .put("created", created)
        .put("model", reported.isEmpty() ? model : reported)
        .put("upstream_model", reported.isEmpty() ? JSONObject.NULL : reported)
        .put("choices", choices);
  }

  static void send(OutputStream out, Object obj) throws IOException {
    out.write(("data: " + obj + "\n\n").getBytes("UTF-8"));
    out.flush();
  }

  void chunk(OutputStream out, JSONObject delta, Object finish) throws Exception {
    if (!started) {
      started = true;
      delta.put("role", "assistant");
    }
    send(out, packet(true, new JSONObject().put("delta", delta).put("finish_reason", finish)));
  }

  void summaryPart(OutputStream out, int item, int part, String text, boolean complete)
      throws Exception {
    if (text.isEmpty()) return;
    String key = item + ":" + part;
    StringBuilder prior = publicParts.get(key);
    if (prior == null) {
      prior = new StringBuilder();
      publicParts.put(key, prior);
    }
    if (complete) {
      if (!text.startsWith(prior.toString()) || text.length() == prior.length()) return;
      text = text.substring(prior.length());
    }
    prior.append(text);
    summary.append(text);
    if (timing != null) {
      timing.gotSummary = true;
      if (timing.summaryAt < 0) timing.summaryAt = timing.elapsed();
      timing.phase = "已收到摘要";
    }
    if (out != null) chunk(out, new JSONObject().put("reasoning_content", text), JSONObject.NULL);
  }

  void noteTool(int count) {
    if (timing == null) return;
    if (timing.toolAt < 0) timing.toolAt = timing.elapsed();
    timing.calls = Math.max(timing.calls, count);
    timing.phase = "生成工具参数中";
  }

  // Responses output indexes include non-tool items. Chat indexes only count calls.
  void toolPart(OutputStream out, String id, String name, String part, boolean complete)
      throws Exception {
    if (out == null || id.isEmpty() || name.isEmpty()) return;
    ToolSlot slot = slots.get(id);
    boolean first = slot == null;
    if (first) {
      slot = new ToolSlot(slots.size(), name);
      slots.put(id, slot);
      noteTool(slots.size());
    }
    if (!slot.name.equals(name)) throw new IOException("工具名称前后不一致");
    if (complete) {
      if (!part.startsWith(slot.sent.toString())) throw new IOException("工具参数前后不一致");
      part = part.substring(slot.sent.length());
    }
    if (!first && part.isEmpty()) return;
    JSONObject f = new JSONObject().put("arguments", part);
    JSONObject call = new JSONObject().put("index", slot.index).put("function", f);
    if (first) {
      call.put("id", id).put("type", "function");
      f.put("name", name);
    }
    chunk(out, new JSONObject().put("tool_calls", new JSONArray().put(call)), JSONObject.NULL);
    slot.sent.append(part);
  }

  void event(JSONObject e, OutputStream out) throws Exception {
    String type = e.optString("type");
    observe(e.optJSONObject("response"));
    int index = e.optInt("output_index", 0);
    int summaryIndex = e.optInt("summary_index", 0);
    if (type.equals("response.reasoning_summary_text.delta"))
      summaryPart(out, index, summaryIndex, e.optString("delta", ""), false);
    if (type.equals("response.reasoning_summary_text.done"))
      summaryPart(out, index, summaryIndex, e.optString("text", ""), true);
    if (type.equals("response.reasoning_summary_part.done") && e.optJSONObject("part") != null)
      summaryPart(out, index, summaryIndex, e.getJSONObject("part").optString("text", ""), true);
    if ("response.output_text.delta".equals(type)
        && items.containsKey(index)
        && "commentary".equals(items.get(index).optString("phase"))) {
      summaryPart(out, index, e.optInt("content_index", 0), e.optString("delta", ""), false);
      return;
    }
    if (type.equals("response.output_item.done") || type.equals("response.output_item.added")) {
      JSONObject item = e.getJSONObject("item");
      if ("message".equals(item.optString("type"))
          && "commentary".equals(item.optString("phase"))
          && type.endsWith(".done")) {
        JSONArray parts = item.optJSONArray("content");
        if (parts != null)
          for (int j = 0; j < parts.length(); j++) {
            JSONObject p = parts.optJSONObject(j);
            if (p != null && "output_text".equals(p.optString("type")))
              summaryPart(out, index, j, p.optString("text", ""), true);
          }
      }
      if ("reasoning".equals(item.optString("type")) && type.endsWith(".done")) {
        JSONArray parts = item.optJSONArray("summary");
        if (parts != null)
          for (int j = 0; j < parts.length(); j++) {
            JSONObject part = parts.optJSONObject(j);
            if (part != null && "summary_text".equals(part.optString("type")))
              summaryPart(out, index, j, part.optString("text", ""), true);
          }
      }
      if ("function_call".equals(item.optString("type"))) {
        noteTool(1);
        if (type.endsWith(".added"))
          toolPart(out, item.optString("call_id", ""), item.optString("name", ""), "", false);
        if (type.endsWith(".done")) finishedCalls.add(index);
        if (item.optString("arguments").isEmpty() && arguments.containsKey(index))
          item.put("arguments", arguments.get(index).toString());
        if (type.endsWith(".done")
            && !item.optString("arguments", "").isEmpty()
            && "completed".equals(item.optString("status", "completed")))
          toolPart(
              out,
              item.optString("call_id", ""),
              item.optString("name", ""),
              item.getString("arguments"),
              true);
      }
      items.put(index, item);
    }
    if (type.equals("response.function_call_arguments.delta")) {
      StringBuilder buf = arguments.get(index);
      if (buf == null) {
        buf = new StringBuilder();
        arguments.put(index, buf);
      }
      buf.append(e.getString("delta"));
      if (buf.length() > 16777216) throw new IOException("工具参数过长");
      JSONObject item = items.get(index);
      if (item != null && "function_call".equals(item.optString("type")))
        toolPart(
            out,
            item.optString("call_id", ""),
            item.optString("name", ""),
            e.getString("delta"),
            false);
    }
    if (type.equals("response.function_call_arguments.done")) {
      if (!e.isNull("arguments")) arguments.put(index, new StringBuilder(e.getString("arguments")));
      if (items.containsKey(index) && arguments.containsKey(index)) {
        items.get(index).put("arguments", arguments.get(index).toString());
        JSONObject call = items.get(index);
        if ("function_call".equals(call.optString("type")) && arguments.get(index).length() > 0)
          toolPart(
              out,
              call.optString("call_id", ""),
              call.optString("name", ""),
              arguments.get(index).toString(),
              true);
      }
      finishedCalls.add(index);
    }
    if (type.equals("response.output_text.delta") && !e.optString("delta", "").isEmpty()) {
      streamed.append(e.optString("delta"));
      if (timing != null) {
        if (timing.first < 0) timing.first = timing.elapsed();
        timing.phase = "正文输出中";
      }
    }
    if (out == null) return;
    if (type.equals("response.created"))
      chunk(out, new JSONObject().put("content", ""), JSONObject.NULL);
    if (type.equals("response.output_text.delta") && !e.optString("delta").isEmpty()) {
      hasText = true;
      chunk(out, new JSONObject().put("content", e.getString("delta")), JSONObject.NULL);
    }
  }

  JSONObject finish(JSONObject resp, OutputStream out, boolean incomplete) throws Exception {
    observe(resp);
    UpstreamFault fault = UpstreamFault.fromResponse(resp, "sse");
    if (fault != null) throw fault;
    incomplete |= "incomplete".equals(resp.optString("status"));
    JSONArray output = resp.optJSONArray("output");
    if (output == null) output = new JSONArray();
    boolean hasMessage = false;
    Map<String, JSONObject> byId = new HashMap<>();
    for (int i = 0; i < output.length(); i++) {
      JSONObject item = output.getJSONObject(i);
      if ("message".equals(item.optString("type"))) hasMessage = true;
      if ("function_call".equals(item.optString("type"))) byId.put(item.getString("call_id"), item);
    }
    for (Map.Entry<Integer, JSONObject> entry : items.entrySet()) {
      JSONObject item = entry.getValue();
      int idx = entry.getKey();
      if (!hasMessage && "message".equals(item.optString("type"))) output.put(item);
      if (!"function_call".equals(item.optString("type")) || incomplete) continue;
      String callId = item.getString("call_id");
      JSONObject target = byId.get(callId);
      if (target == null) {
        if (!finishedCalls.contains(idx)) throw new IOException("工具调用未完整返回");
        target = item;
        output.put(item);
        byId.put(callId, item);
      }
      if (target.optString("arguments").isEmpty() && arguments.containsKey(idx))
        target.put("arguments", arguments.get(idx).toString());
    }
    Set<String> seen = new HashSet<>();
    StringBuilder fullSummary = new StringBuilder();
    JSONArray calls = new JSONArray();
    StringBuilder text = new StringBuilder();
    for (int i = 0; i < output.length(); i++) {
      JSONObject item = output.getJSONObject(i);
      String type = item.optString("type");
      if (type.equals("reasoning")) {
        JSONArray parts = item.optJSONArray("summary");
        if (parts != null)
          for (int j = 0; j < parts.length(); j++) {
            JSONObject p = parts.optJSONObject(j);
            if (p != null && "summary_text".equals(p.optString("type")))
              fullSummary.append(p.optString("text", ""));
          }
      }
      if (type.equals("function_call") && !incomplete) {
        if (!seen.add(item.getString("call_id"))) continue;
        if ("incomplete".equals(item.optString("status"))
            || "failed".equals(item.optString("status"))) throw new IOException("工具调用未完成");
        try {
          new JSONObject(item.getString("arguments"));
        } catch (Exception invalid) {
          throw new IOException("工具参数不完整，已停止本轮调用");
        }
        JSONObject f =
            new JSONObject()
                .put("name", item.getString("name"))
                .put("arguments", item.getString("arguments"));
        calls.put(
            new JSONObject()
                .put("id", item.getString("call_id"))
                .put("type", "function")
                .put("function", f));
      }
      if (type.equals("message")) {
        JSONArray content = item.getJSONArray("content");
        if ("commentary".equals(item.optString("phase"))) {
          for (int j = 0; j < content.length(); j++)
            fullSummary.append(content.getJSONObject(j).optString("text", ""));
          continue;
        }
        for (int j = 0; j < content.length(); j++) {
          JSONObject p = content.getJSONObject(j);
          if ("output_text".equals(p.optString("type"))) text.append(p.optString("text"));
          else if ("refusal".equals(p.optString("type"))) text.append(p.optString("refusal"));
        }
      }
    }
    if (fullSummary.length() > summary.length()
        && fullSummary.toString().startsWith(summary.toString())) {
      String tail = fullSummary.substring(summary.length());
      summary.append(tail);
      if (timing != null) {
        timing.gotSummary = true;
        if (timing.summaryAt < 0) timing.summaryAt = timing.elapsed();
      }
      if (out != null) chunk(out, new JSONObject().put("reasoning_content", tail), JSONObject.NULL);
    }
    if (!seen.containsAll(slots.keySet())) throw new IOException("工具调用未完整返回");
    if (calls.length() > 0) noteTool(calls.length());
    if (timing != null && timing.first < 0 && text.length() > 0) timing.first = timing.elapsed();
    if (text.length() == 0) text.append(streamed);
    if (!incomplete && calls.length() == 0 && text.toString().trim().isEmpty())
      throw new IOException("上游没有返回正文或工具调用，本轮未完成");
    String reason = incomplete ? "length" : calls.length() > 0 ? "tool_calls" : "stop";
    outcome =
        reason.equals("tool_calls")
            ? "等待客户端回传工具结果 ×" + calls.length()
            : reason.equals("stop") ? "已返回正文" : reason.equals("length") ? "输出未完成" : "内容受限";
    JSONObject usage = resp.optJSONObject("usage");
    if (usage != null) {
      long in = usage.optLong("input_tokens"), gen = usage.optLong("output_tokens");
      usage =
          new JSONObject()
              .put("prompt_tokens", in)
              .put("completion_tokens", gen)
              .put("total_tokens", usage.optLong("total_tokens", in + gen))
              .put("prompt_tokens_details", usage.optJSONObject("input_tokens_details"))
              .put("completion_tokens_details", usage.optJSONObject("output_tokens_details"));
    }
    if (out == null) {
      if (continuity != null && !incomplete && calls.length() > 0)
        continuity.save(account, model, output);
      JSONObject msg =
          new JSONObject()
              .put("role", "assistant")
              .put(
                  "content",
                  text.length() == 0 && calls.length() > 0 ? JSONObject.NULL : text.toString());
      if (calls.length() > 0) msg.put("tool_calls", calls);
      if (summary.length() > 0) msg.put("reasoning_content", summary.toString());
      return packet(false, new JSONObject().put("message", msg).put("finish_reason", reason))
          .put("usage", usage);
    }
    if (!hasText && text.length() > 0)
      chunk(out, new JSONObject().put("content", text.toString()), JSONObject.NULL);
    else if (hasText
        && text.length() > streamed.length()
        && text.toString().startsWith(streamed.toString()))
      chunk(
          out, new JSONObject().put("content", text.substring(streamed.length())), JSONObject.NULL);
    for (int i = 0; i < calls.length(); i++) {
      JSONObject call = calls.getJSONObject(i), f = call.getJSONObject("function");
      toolPart(out, call.getString("id"), f.getString("name"), f.getString("arguments"), true);
    }
    if (continuity != null && !incomplete && calls.length() > 0)
      continuity.save(account, model, output);
    chunk(out, new JSONObject(), reason);
    if (includeUsage && usage != null) send(out, packet(true, null).put("usage", usage));
    if (out instanceof SsePipe) ((SsePipe) out).done();
    else send(out, "[DONE]");
    return resp;
  }
}
