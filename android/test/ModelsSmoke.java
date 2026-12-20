package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

public class ModelsSmoke {
  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    Bridge b = new Bridge(null, "fake");
    new Thread(b::serve).start();
    try {
      for (String path :
          new String[] {"/v1/models", "/models", "/v1/models?limit=20", "/v1/v1/models/"}) {
        HttpURLConnection c =
            (HttpURLConnection)
                new URL("http://127.0.0.1:" + b.server.getLocalPort() + "" + path)
                    .openConnection(Proxy.NO_PROXY);
        c.setRequestProperty("Authorization", "Bearer " + b.secret);
        c.setReadTimeout(3000);
        check(c.getResponseCode() == 200);
        JSONObject obj = new JSONObject(Vault.read(c.getInputStream()));
        check(
            obj.getString("object").equals("list")
                && Protocol.ids(obj).size() == 9
                && Protocol.ids(obj).iterator().next().equals("gpt-6.3-astra"));
        c.disconnect();
        System.out.println(path + " 200 OK, 9 preset IDs, Astra first");
      }
      HttpURLConnection c =
          (HttpURLConnection)
              new URL("http://127.0.0.1:" + b.server.getLocalPort() + "/v1/models")
                  .openConnection(Proxy.NO_PROXY);
      check(c.getResponseCode() == 401);
      c.disconnect();
      check(
          Protocol.ids(
                  new JSONObject(
                      "{\"models\":[{\"slug\":\"example\"},{\"slug\":\"hidden\",\"visibility\":\"hide\"}]}"))
              .equals(Collections.singleton("example")));
      check(
          new String(
                  Protocol.body(
                      new ByteArrayInputStream("2\r\n{}\r\n0\r\n\r\n".getBytes()),
                      Collections.singletonMap("transfer-encoding", "chunked")))
              .equals("{}"));
      check(
          Protocol.complete(
                  new ByteArrayInputStream(
                      "data: {\"type\":\"response.completed\",\"response\":{\"id\":\"ok\"}}\n\n"
                          .getBytes()))
              .getString("id")
              .equals("ok"));
      System.out.println("PASS 401, catalog mapping, chunked, non-stream conversion");
    } finally {
      b.close();
    }
  }
}
