package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import org.json.*;

public class Smoke {
  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  static int request(Bridge b, String key, String path, String body) throws Exception {
    int p = b.server.getLocalPort();
    try (Socket s = new Socket("127.0.0.1", p)) {
      s.setSoTimeout(3000);
      s.getOutputStream()
          .write(
              ("POST "
                      + path
                      + " HTTP/1.1\r\nHost: 127.0.0.1:"
                      + p
                      + "\r\nAuthorization: Bearer "
                      + key
                      + "\r\nContent-Length: "
                      + body.length()
                      + "\r\n\r\n"
                      + body)
                  .getBytes("UTF-8"));
      return Integer.parseInt(Bridge.line(s.getInputStream()).split(" ")[1]);
    }
  }

  public static void main(String[] args) throws Exception {
    JSONObject a =
        new JSONObject(
            "{\"email\":\"demo@example.org\",\"id\":\"fake\",\"plan_type\":\"plus\",\"tokens\":{\"access_token\":\"FAKE_ACCESS\",\"refresh_token\":\"FAKE_REFRESH\"},\"quota\":{\"weekly_percentage\":71}}");
    JSONObject old = Vault.parse(a, false);
    check(!old.has("renew") && old.getInt("weekly") == 71);
    check(Vault.parse(a, true).has("renew"));
    JSONObject n =
        Vault.quota(
            old,
            new JSONObject(
                "{\"rate_limit\":{\"primary_window\":{\"used_percent\":11,\"limit_window_seconds\":604800}}}"));
    check(n.getInt("hourly") == 89 && n.getInt("hourlyMin") == 10080 && !n.has("weekly"));
    for (String name : Platforms.names)
      if (!name.equals("Codex")) {
        JSONObject snapshot = Platforms.parse(a, name);
        check(snapshot != null && !snapshot.toString().contains("FAKE_") && snapshot.length() == 5);
      }
    Bridge b = new Bridge(null, java.util.Arrays.asList("fake", "other", "fake"));
    check(
        b.pool.size() == 2
            && b.nextId().equals("fake")
            && b.nextId().equals("other")
            && b.nextId().equals("fake"));
    new Thread(b::serve).start();
    try {
      check(b.server.getInetAddress().isLoopbackAddress());
      check(request(b, "wrong", "/v1/chat/completions", "{}") == 401);
      check(request(b, b.secret, "/v1/chat/completions", "{}") == 400);
      for (String path :
          new String[] {
            "/responses", "/v1/responses", "/v1/v1/responses", "/v1/responses/?stream=true"
          }) check(request(b, b.secret, path, "{}") == 404);
      System.out.println("PASS: all legacy Responses routes disabled");
    } finally {
      b.close();
    }
    System.out.println(
        "PASS: round robin, offline imports, opt-in renewal, quota conversion, loopback auth and"
            + " input validation");
  }
}
