package io.cockpit.pocket;

import android.widget.LinearLayout;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline projections of src/types account records. Never copy raw payloads. */
final class Platforms {
  static final String[] names = {
    "Codex",
    "Claude",
    "Antigravity",
    "Gemini Desktop",
    "GitHub Copilot",
    "Windsurf",
    "Cursor",
    "Kiro",
    "Grok CLI",
    "Qoder",
    "Qoder CN",
    "CodeBuddy",
    "CodeBuddy CN",
    "WorkBuddy",
    "Trae",
    "Trae CN",
    "TraeWork",
    "TraeWork CN",
    "Zed",
    "ZCode",
    "T3 Code"
  };

  private static String text(JSONObject a, String... keys) {
    if (a != null)
      for (String key : keys) {
        Object v = a.opt(key);
        if (!(v instanceof String || v instanceof Number)) continue;
        String s = v.toString().trim();
        if (s.length() > 0
            && s.length() <= 128
            && !s.equalsIgnoreCase("null")
            && !s.matches(
                "(?is).*(?:[\\p{Cntrl}]|bearer"
                    + " |sk-|gh[pousr]_|github_pat_|eyJ[\\w-]+\\.|://|[a-z0-9_-]{48,}).*"))
          return s;
      }
    return "";
  }

  private static JSONObject child(JSONObject a, String... keys) {
    if (a != null) for (String k : keys) if (a.optJSONObject(k) != null) return a.optJSONObject(k);
    return new JSONObject();
  }

  private static double num(JSONObject a, String... keys) {
    if (a != null)
      for (String k : keys) {
        double d = a.optDouble(k, Double.NaN);
        if (d >= 0 && d < 1e16) return d;
      }
    return Double.NaN;
  }

  private static String fmt(double d) {
    return BigDecimal.valueOf(d)
        .setScale(2, java.math.RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString();
  }

  private final StringBuilder lines = new StringBuilder();

  private void line(String s) {
    if (lines.length() > 0) lines.append('\n');
    lines.append(s);
  }

  private void pct(String label, double d, boolean used) {
    if (d >= 0 && d <= 100) line(label + (used ? " 已用 " : " 剩余 ") + fmt(d) + "%");
  }

  private void units(String label, double used, double total, double left) {
    if (left >= 0) line(label + " 剩余 " + fmt(left) + (total >= 0 ? " / " + fmt(total) : ""));
    else if (used >= 0) line(label + " 已用 " + fmt(used) + (total >= 0 ? " / " + fmt(total) : ""));
    else if (total >= 0) line(label + " 总量 " + fmt(total));
  }

  private void resource(String label, JSONObject r) {
    if (r.optBoolean("unlimited")) {
      line(label + " 不限量");
      return;
    }
    int before = lines.length();
    units(
        label,
        num(r, "used"),
        num(r, "total", "entitlement", "cap"),
        num(r, "remaining", "remain"));
    if (lines.length() == before) {
      pct(label, num(r, "percent_remaining", "remainPercent"), false);
      if (lines.length() == before)
        pct(label, num(r, "pct_used", "usedPercent", "usagePercent"), true);
    }
  }

  private void resources(JSONArray ar) {
    if (ar == null) return;
    for (int i = 0; i < Math.min(25, ar.length()); i++) {
      JSONObject r = ar.optJSONObject(i);
      if (r == null) continue;
      String n = text(r, "packageName", "product", "packageCode");
      resource(n.isEmpty() ? "资源 " + (i + 1) : n, r);
    }
  }

  private void summarize(JSONObject a, String p) {
    JSONObject q = child(a, "quota");
    switch (p) {
      case "Claude":
        pct("5 小时", num(q, "five_hour_percentage"), true);
        pct("7 天", num(q, "seven_day_percentage"), true);
        pct("Sonnet 周额度", num(q, "seven_day_sonnet_percentage"), true);
        units(
            "额外用量（美分）",
            num(q, "extra_usage_used_cents"),
            num(q, "extra_usage_limit_cents"),
            Double.NaN);
        break;
      case "Antigravity":
        JSONArray models = q.optJSONArray("models");
        if (models != null)
          for (int i = 0; i < Math.min(40, models.length()); i++) {
            JSONObject m = models.optJSONObject(i);
            String n = text(m, "display_name", "name");
            if (!n.isEmpty()) pct(n, num(m, "percentage"), false);
          }
        break;
      case "Gemini Desktop":
        JSONObject u = child(a, "usage");
        resource("5 小时", child(u, "five_hour"));
        resource("周额度", child(u, "weekly"));
        break;
      case "GitHub Copilot":
        JSONObject snap = child(a, "copilot_quota_snapshots");
        resource("高级请求", child(snap, "premium_models", "premium_interactions"));
        resource("对话", child(snap, "chat"));
        resource("补全", child(snap, "completions"));
        break;
      case "Windsurf":
        JSONObject w = child(a, "windsurf_plan_status");
        if (w.length() == 0)
          w = child(child(a, "windsurf_user_status"), "planStatus", "plan_status");
        pct("日额度", num(w, "dailyQuotaRemainingPercent", "daily_quota_remaining_percent"), false);
        pct("周额度", num(w, "weeklyQuotaRemainingPercent", "weekly_quota_remaining_percent"), false);
        break;
      case "Cursor":
        JSONObject raw = child(a, "cursor_usage_raw"), plan = child(raw, "planUsage", "plan_usage");
        if (plan.length() == 0)
          plan = child(child(raw, "individualUsage", "individual_usage"), "plan");
        pct("套餐", num(plan, "totalPercentUsed", "total_percent_used"), true);
        pct("Auto", num(plan, "autoPercentUsed", "auto_percent_used"), true);
        pct("API", num(plan, "apiPercentUsed", "api_percent_used"), true);
        pct("Sand", num(child(a, "sand_usage"), "percent_used"), true);
        break;
      case "Kiro":
      case "Qoder":
      case "Qoder CN":
        units("积分", num(a, "credits_used"), num(a, "credits_total"), num(a, "credits_remaining"));
        if (lines.length() == 0) pct("积分", num(a, "credits_usage_percent"), true);
        units("奖励积分", num(a, "bonus_used"), num(a, "bonus_total"), Double.NaN);
        break;
      case "Grok CLI":
        units(
            "周额度",
            num(q, "weeklyUsed", "weekly_used"),
            num(q, "weeklyTotal", "weekly_total"),
            Double.NaN);
        units("按量计费", num(q, "onDemandUsed"), num(q, "onDemandCap"), Double.NaN);
        resources(q.optJSONArray("products"));
        break;
      case "CodeBuddy":
      case "CodeBuddy CN":
      case "WorkBuddy":
        JSONObject b = child(a, "quota_raw");
        resources(b.optJSONArray("resources"));
        if (lines.length() == 0) resources(child(b, "data").optJSONArray("resources"));
        if (lines.length() == 0) resources(a.optJSONArray("quota_raw"));
        break;
      case "Trae":
      case "Trae CN":
      case "TraeWork":
      case "TraeWork CN":
        JSONObject tr = child(a, "trae_usage_raw");
        JSONArray packs = null;
        boolean credits = false;
        for (String k :
            new String[] {
              "",
              "data",
              "Result",
              "result",
              "payload",
              "user_current_entitlement_list",
              "ide_user_ent_usage"
            }) {
          JSONObject root = k.isEmpty() ? tr : child(tr, k);
          if (root.optInt("code", 0) != 0) return;
          credits |= root.optBoolean("is_credits_billing");
          if (packs == null) packs = root.optJSONArray("user_entitlement_pack_list");
        }
        if (credits && packs != null)
          for (int i = 0; i < Math.min(32, packs.length()); i++) {
            JSONObject pack = packs.optJSONObject(i),
                base = child(pack, "entitlement_base_info"),
                limit = child(base, "quota");
            if (limit.length() == 0)
              limit =
                  child(
                      child(child(base, "product_extra"), "subscription_extra", "package_extra"),
                      "quota");
            double cap = limit.optDouble("credits_limit", 0),
                spent = num(child(pack, "usage"), "credits_amount");
            if (cap == -1) line("积分包 " + (i + 1) + " 不限量");
            else if (cap > 0 && cap < 1e16)
              units("积分包 " + (i + 1), spent, cap, Math.max(0, cap - spent));
          }
        break;
      case "Zed":
        units(
            "Token（美分）",
            num(a, "token_spend_used_cents"),
            num(a, "token_spend_limit_cents"),
            num(a, "token_spend_remaining_cents"));
        units(
            "编辑预测",
            num(a, "edit_predictions_used"),
            num(a, "edit_predictions_limit_raw"),
            num(a, "edit_predictions_remaining_raw"));
        break;
      case "ZCode":
      case "T3 Code":
        units("额度", num(a, "quota_used"), num(a, "quota_total"), num(a, "quota_remaining"));
        break;
      default:
        break;
    }
    if (lines.length() == 0) {
      if (q.optBoolean("hourly_window_present", true))
        pct("短周期", num(q, "hourly_percentage"), false);
      if (q.optBoolean("weekly_window_present", true))
        pct("周周期", num(q, "weekly_percentage"), false);
    }
  }

  static JSONObject parse(JSONObject a, String platform) throws Exception {
    if (a == null || !Arrays.asList(names).contains(platform)) return null;
    String name =
        text(
            a,
            "email",
            "github_email",
            "github_login",
            "display_name",
            "username",
            "nickname",
            "name",
            "first_name",
            "account_name");
    String id =
        text(a, "id", "user_id", "account_uuid", "gaia_id", "github_id", "uid", "account_id");
    if (name.isEmpty() && id.isEmpty()) return null;
    JSONObject q = child(a, "quota");
    String plan =
        text(
            a,
            "plan_name",
            "plan_type",
            "plan_tier",
            "copilot_plan",
            "membership_type",
            "team_plan",
            "plan_raw",
            "subscription_status");
    if (plan.isEmpty()) plan = text(q, "subscription_tier", "subscriptionTier", "tier_id");
    Platforms summary = new Platforms();
    summary.summarize(a, platform);
    if (summary.lines.length() == 0 && plan.isEmpty() && (id.isEmpty() || name.isEmpty()))
      return null;
    if (name.isEmpty()) name = platform + " 账号";
    if (id.isEmpty()) id = name;
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(id.getBytes("UTF-8"));
    StringBuilder key = new StringBuilder(platform + ":");
    for (int i = 0; i < 16; i++)
      key.append(Integer.toHexString(256 + (hash[i] & 255)).substring(1));
    return new JSONObject()
        .put("id", key.toString())
        .put("name", name)
        .put("platform", platform)
        .put("plan", plan.isEmpty() ? "未知套餐" : plan)
        .put("detail", summary.lines.length() == 0 ? "暂无可识别的额度快照" : summary.lines.toString());
  }

  static void render(Main m, LinearLayout card, JSONObject o) {
    m.label(card, o.optString("detail"), 14, m.muted);
  }
}
