package io.cockpit.pocket;

import org.json.*;

public class AccountSmoke {
  public static void main(String[] args) throws Exception {
    Protocol p = new Protocol();
    String model = "gpt-6.3-astra";
    JSONObject req = new JSONObject().put("model", model);
    p.learn(
        "a",
        new JSONObject()
            .put(
                "models",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("slug", model)
                            .put("supports_reasoning_summary_parameter", false)
                            .put(
                                "supported_reasoning_levels",
                                new JSONArray().put(new JSONObject().put("effort", "xhigh"))))));
    Protocol.Timing t = new Protocol.Timing();
    p.adapt("a", req, t);
    if (req.has("reasoning")) throw new AssertionError();
    req.put("reasoning", new JSONObject().put("effort", "max"));
    p.adapt("a", req, t);
    if (!t.effort.equals("max") || req.getJSONObject("reasoning").has("summary"))
      throw new AssertionError();
    req.remove("reasoning");
    p.adapt("b", req, t);
    if (req.has("reasoning")) throw new AssertionError();
    Bridge b = new Bridge(null, "a");
    try {
      JSONArray items = new JSONArray();
      for (String data : new String[] {"one", "two"})
        items.put(new JSONObject().put("type", "reasoning").put("encrypted_content", data));
      JSONObject call = new JSONObject().put("type", "function_call").put("call_id", "abc");
      b.continuity.save("a", model, items.put(call));
      req.put("input", new JSONArray().put(call));
      b.continuity.select(b, "", req);
      if (req.getJSONArray("input").length() != 3) throw new AssertionError();
    } finally {
      b.close();
    }
    System.out.println("PASS account capabilities, explicit effort, multi-item history");
  }
}
