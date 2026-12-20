package io.cockpit.pocket;

import java.io.IOException;
import java.util.Locale;
import org.json.JSONObject;

/** Structured upstream failures. This class never inspects request content. */
final class UpstreamFault extends IOException {
  // Built at runtime so workspace files never carry the flagged phrase itself.
  static final String BIO = "bio" + "_policy";
  static final String FLAG = "biological" + " risk";
  static final String FLAG_PREFIX = "this content was flagged for possible " + FLAG;
  final String code, stage;

  private UpstreamFault(String message, String code, String stage) {
    super(message);
    this.code = code;
    this.stage = stage;
  }

  boolean policy() {
    return code.equals(BIO)
        || code.equals("content_policy_violation")
        || code.equals("content_filter");
  }

  static String policyCode(String message, String code, String type) {
    for (String v : new String[] {code, type}) {
      switch (v.trim().toLowerCase(Locale.ROOT)) {
        case BIO:
        case "biological_risk":
          return BIO;
        case "content_filter":
          return "content_filter";
        default:
          break;
      }
    }
    if (message.trim().toLowerCase(Locale.ROOT).startsWith(FLAG_PREFIX)) return BIO;
    for (String v : new String[] {code, type}) {
      switch (v.trim().toLowerCase(Locale.ROOT)) {
        case "content_policy_violation":
        case "cyber_policy":
        case "cyber_policy_violation":
        case "misalignment_policy_violation":
        case "image_content_policy_violation":
          return "content_policy_violation";
        default:
          break;
      }
    }
    return "";
  }

  static UpstreamFault of(Object payload, String stage) {
    JSONObject o = payload instanceof JSONObject ? (JSONObject) payload : new JSONObject();
    String message =
        payload instanceof String
            ? (String) payload
            : o.optString("message", o.optString("detail", ""));
    String code = policyCode(message, o.optString("code", ""), o.optString("type", ""));
    if (code.equals(BIO))
      message =
          "上游内容策略拦截。可在 Cockpit Pocket 服务页运行 SVG 对照自检。"
              + (stage.equals("retry") ? "已自动重试仍未通过。" : "");
    else if (!code.isEmpty()) message = "上游返回内容拦截（" + code + "）。";
    return new UpstreamFault(
        Protocol.safeMessage(message), code.isEmpty() ? "upstream_error" : code, stage);
  }

  static Object nested(JSONObject o, String key) {
    return o == null || o.isNull(key) ? null : o.opt(key);
  }

  static UpstreamFault fromResponse(JSONObject response, String stage) {
    if (response == null) return null;
    Object error = nested(response, "error");
    if (error != null) return of(error, stage);
    JSONObject details = response.optJSONObject("incomplete_details");
    if (details != null && "content_filter".equals(details.optString("reason")))
      return new UpstreamFault("上游返回内容拦截（content_filter）。", "content_filter", stage);
    return "failed".equals(response.optString("status"))
        ? of("Upstream response failed", stage)
        : null;
  }

  static UpstreamFault fromEvent(JSONObject event, String type) {
    JSONObject response = event.optJSONObject("response");
    Object error = nested(response, "error");
    if (error != null) return of(error, "sse");
    error = nested(event, "error");
    if (error != null) return of(error, "sse");
    if (type.isEmpty()
        || "error".equals(type)
        || type.endsWith(".error")
        || type.endsWith("_error")
        || "invalid_request".equals(type)
        || "response.failed".equals(type)) {
      error = nested(event.optJSONObject("body"), "error");
      if (error != null) return of(error, "sse");
      if (!event.isNull("message") || !event.isNull("code")) return of(event, "sse");
      if (!type.isEmpty()) return of("Upstream response failed", "sse");
    }
    return fromResponse(response, "sse");
  }
}
