package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;

/** Authorization Code + S256, callback bound exclusively to loopback. */
final class BrowserAuth implements Closeable {
  static final String REDIRECT = "http://localhost:1455/auth/callback";
  final ServerSocket server;
  final String state, verifier, url;
  volatile Socket client;
  private static final SecureRandom RANDOM = new SecureRandom();

  static String random() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    StringBuilder b = new StringBuilder();
    for (byte v : bytes) b.append(Integer.toHexString(256 + (v & 255)).substring(1));
    return b.toString();
  }

  static String challenge(String verifier) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes("US-ASCII"));
    String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    StringBuilder b = new StringBuilder();
    int bits = 0, acc = 0;
    for (byte v : digest) {
      acc = (acc << 8) | (v & 255);
      bits += 8;
      while (bits >= 6) {
        bits -= 6;
        b.append(alphabet.charAt((acc >>> bits) & 63));
      }
    }
    if (bits != 0) b.append(alphabet.charAt((acc << (6 - bits)) & 63));
    return b.toString();
  }

  BrowserAuth(String app) throws Exception {
    state = random();
    verifier = random();
    url =
        "https://auth.openai.com/oauth/authorize?response_type=code&client_id="
            + app
            + "&redirect_uri="
            + URLEncoder.encode(REDIRECT, "UTF-8")
            + "&scope=openid%20profile%20email%20offline_access&code_challenge="
            + challenge(verifier)
            + "&code_challenge_method=S256&id_token_add_organizations=true&codex_cli_simplified_flow=true&state="
            + state;
    server = new ServerSocket(1455, 6, InetAddress.getByName("127.0.0.1"));
    server.setSoTimeout(1000);
  }

  static String parse(String target, String expected) throws Exception {
    URI u = new URI(target);
    if (u.isAbsolute()
        || u.getRawAuthority() != null
        || u.getRawFragment() != null
        || !"/auth/callback".equals(u.getRawPath())
        || u.getRawQuery() == null) return null;
    Map<String, String> args = new HashMap<>();
    for (String kv : u.getRawQuery().split("&")) {
      int k = kv.indexOf('=');
      if (k < 1) continue;
      String name = URLDecoder.decode(kv.substring(0, k), "UTF-8");
      if (args.put(name, URLDecoder.decode(kv.substring(k + 1), "UTF-8")) != null) return null;
    }
    if (!expected.equals(args.get("state"))) return null;
    if (args.containsKey("error")) return "";
    String code = args.get("code");
    return code == null || code.trim().isEmpty() ? null : code;
  }

  String await(long deadline) throws Exception {
    while (System.nanoTime() < deadline && !server.isClosed()) {
      Socket s;
      try {
        s = server.accept();
      } catch (SocketTimeoutException timeout) {
        continue;
      }
      client = s;
      try {
        s.setSoTimeout(1500);
        InputStream in = new BufferedInputStream(s.getInputStream());
        String[] line = Bridge.line(in).split(" ");
        boolean host = false;
        for (int i = 0; ; i++) {
          if (i > 64) throw new IOException();
          String h = Bridge.line(in);
          if (h.isEmpty()) break;
          if (h.regionMatches(true, 0, "Host:", 0, 5)) {
            if (host || !h.substring(5).trim().equalsIgnoreCase("localhost:1455"))
              throw new IOException();
            host = true;
          }
        }
        if (host && line.length == 3 && "GET".equals(line[0])) {
          String result = parse(line[1], state);
          if (result != null) {
            server.close();
            s.setSoTimeout(15000);
            return result;
          }
        }
      } catch (Exception ignored) {
      }
      finish(false);
    }
    throw new SocketTimeoutException();
  }

  void finish(boolean ok) {
    Socket s = client;
    client = null;
    if (s == null) return;
    try (Socket socket = s) {
      String body =
          "<!doctype html><meta charset=utf-8><meta name=viewport"
              + " content='width=device-width,initial-scale=1'><title>Cockpit Pocket</title><body"
              + " style='font:17px system-ui;background:#f6f6f6;padding:12% 6%'><h2>Cockpit"
              + " Pocket</h2>"
              + (ok ? "授权已完成。请返回 Cockpit Pocket 选择账号。" : "本次授权未完成，请返回应用查看状态。")
              + "</body>";
      socket
          .getOutputStream()
          .write(
              ("HTTP/1.1 "
                      + (ok ? "200 OK" : "400 Bad Request")
                      + "\r\n"
                      + "Content-Type: text/html; charset=utf-8\r\n"
                      + "Cache-Control: no-store\r\n"
                      + "Referrer-Policy: no-referrer\r\n"
                      + "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline';"
                      + " frame-ancestors 'none'\r\n"
                      + "Connection: close\r\n\r\n"
                      + body)
                  .getBytes("UTF-8"));
    } catch (Exception ignored) {
    }
  }

  public void close() {
    try {
      server.close();
    } catch (Exception ignored) {
    }
    finish(false);
  }
}
