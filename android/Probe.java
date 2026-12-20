package io.cockpit.pocket;

import android.app.AlertDialog;
import java.io.*;
import java.util.*;
import org.json.*;

/** Manual synthetic task; never reads chats or executes external tools. */
final class Probe {
  static void start(Main m, Bridge b) {
    start(m, b, false);
  }

  static void start(Main m, Bridge b, boolean clean) {
    if (b.checking.get()) {
      m.msg("自检进行中");
      return;
    }
    new AlertDialog.Builder(m)
        .setTitle(clean ? "SVG 对照自检" : "测试 GPT-6.3 Astra")
        .setMessage(
            clean
                ? "用一个所选账号发送固定请求：只生成一个蓝色圆形的 SVG。不读取聊天或文件，不传工具，可能消耗少量额度。"
                : "向所选账号池中的一个账号发起两轮小任务，消耗少量额度。只用临时随机数字验证工具往返，不读取聊天或文件。多账号时仅代表本次选中的账号。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "开始自检",
            (d, w) -> {
              if (Bridge.live != b || !b.checking.compareAndSet(false, true)) return;
              if (clean) b.svgResult = "自检中…";
              else b.checkResult = "自检中…";
              m.render();
              new Thread(
                      () -> {
                        try {
                          if (clean) b.svgResult = cleanSvg(b);
                          else b.checkResult = run(b);
                        } catch (Exception e) {
                          if (clean) b.svgResult = "自检未完成，请查看最近请求";
                          else b.checkResult = "自检未完成，请查看最近请求";
                        } finally {
                          b.checking.set(false);
                        }
                        m.runOnUiThread(
                            () -> {
                              if (!m.isFinishing() && !m.isDestroyed() && Bridge.live == b) {
                                m.render();
                                new AlertDialog.Builder(m)
                                    .setTitle(clean ? "SVG 对照结果" : "Astra 自检结果")
                                    .setMessage(clean ? b.svgResult : b.checkResult)
                                    .setPositiveButton("知道了", null)
                                    .show();
                              }
                            });
                      })
                  .start();
            })
        .show();
  }

  static String cleanSvg(Bridge b) throws Exception {
    Protocol.Timing timing = new Protocol.Timing();
    timing.cleanProbe = true;
    JSONObject request =
        new JSONObject()
            .put("model", "gpt-6.3-astra")
            .put(
                "messages",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("role", "user")
                            .put(
                                "content",
                                "Return only an inline SVG containing a blue circle. Use one svg"
                                    + " element and one circle element.")));
    try {
      JSONObject result = turn(b, request, timing);
      String content = result.getJSONObject("message").optString("content", "");
      boolean ok =
          "stop".equals(result.optString("finish_reason"))
              && content.contains("<svg")
              && content.contains("<circle")
              && content.contains("</svg>");
      return (ok ? "本次普通绘图请求已返回 SVG" : "请求已响应，但未返回预期 SVG") + "\n" + timing.route();
    } catch (Exception failure) {
      return timing.faultCode.isEmpty()
          ? "自检未完成，请查看最近请求"
          : "固定绘图请求也被拦截\n" + timing.policyDiagnostic();
    }
  }

  static JSONObject turn(Bridge b, JSONObject request, Protocol.Timing timing) throws Exception {
    if (b.server.isClosed()) throw new IOException();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    b.exchange(bytes, request, Collections.emptyMap(), timing);
    String http = bytes.toString("UTF-8");
    if (!http.startsWith("HTTP/1.1 200 ")) throw new IOException();
    return new JSONObject(http.substring(http.indexOf("\r\n\r\n") + 4))
        .getJSONArray("choices")
        .getJSONObject(0);
  }

  static String run(Bridge b) throws Exception {
    JSONArray messages =
        new JSONArray()
            .put(
                new JSONObject()
                    .put("role", "user")
                    .put(
                        "content",
                        "Call read_number once, then reply only with the exact number returned by"
                            + " the tool."));
    JSONObject tool =
        new JSONObject()
            .put("type", "function")
            .put(
                "function",
                new JSONObject()
                    .put("name", "read_number")
                    .put("description", "Read a random six digit number")
                    .put(
                        "parameters",
                        new JSONObject()
                            .put("type", "object")
                            .put("properties", new JSONObject())));
    JSONObject request =
        new JSONObject()
            .put("model", "gpt-6.3-astra")
            .put("messages", messages)
            .put("tools", new JSONArray().put(tool))
            .put("tool_choice", "required")
            .put("prompt_cache_key", UUID.randomUUID().toString());
    Protocol.Timing first = new Protocol.Timing(), second = new Protocol.Timing();
    String report = "";
    try {
      JSONObject choice = turn(b, request, first);
      JSONObject m = choice.getJSONObject("message");
      JSONArray calls = m.getJSONArray("tool_calls");
      if (!"tool_calls".equals(choice.optString("finish_reason"))
          || calls.length() != 1
          || !"read_number"
              .equals(calls.getJSONObject(0).getJSONObject("function").getString("name")))
        throw new IOException();
      String n = Integer.toString(100000 + new java.security.SecureRandom().nextInt(900000));
      messages
          .put(m)
          .put(
              new JSONObject()
                  .put("role", "tool")
                  .put("tool_call_id", calls.getJSONObject(0).getString("id"))
                  .put("content", n));
      request.put("tool_choice", "none");
      JSONObject result = turn(b, request, second);
      boolean pass =
          first.member == second.member
              && "stop".equals(result.optString("finish_reason"))
              && n.equals(result.getJSONObject("message").optString("content").trim());
      report = pass ? "两轮工具往返通过" : "工具结果或账号不一致";
    } catch (Exception error) {
      report = second.member == 0 ? "第一轮未取得预期工具调用" : "第二轮未取得最终答案";
    }
    return report
        + "\n第一轮："
        + first.route()
        + "\n"
        + first.outcome
        + (second.member == 0 ? "" : "\n第二轮：" + second.route() + "\n" + second.outcome);
  }
}
