package io.cockpit.pocket;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class SlowSmoke {
  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  static final CountDownLatch cancelled = new CountDownLatch(1), beats = new CountDownLatch(2);

  static class Mock extends ChatSmoke.Mock {
    String scenario;

    Mock(URL u) {
      super(u);
    }

    public void disconnect() {
      if ("cancel".equals(scenario)) cancelled.countDown();
    }

    public int getResponseCode() throws IOException {
      String request = post.toString("UTF-8");
      check(!request.contains("\"effort\""));
      scenario =
          request.contains("cancel") ? "cancel" : request.contains("late") ? "late" : "timeout";
      try {
        if (scenario.equals("cancel")) check(cancelled.await(9, TimeUnit.SECONDS));
        if (scenario.equals("late")) {
          check(beats.await(9, TimeUnit.SECONDS));
          return 429;
        }
      } catch (InterruptedException e) {
        throw new IOException(e);
      }
      throw new SocketTimeoutException();
    }

    public InputStream getErrorStream() {
      return new ByteArrayInputStream("{\"error\":{\"message\":\"rate limited\"}}".getBytes());
    }
  }

  static class Client extends OutputStream {
    final ByteArrayOutputStream sink = new ByteArrayOutputStream();
    final boolean broken;

    Client(boolean broken) {
      this.broken = broken;
    }

    public void write(int b) {
      sink.write(b);
    }

    public void write(byte[] data, int offset, int count) throws IOException {
      if (data[offset] == ':') {
        beats.countDown();
        if (broken) throw new SocketException("fixture disconnect");
      }
      sink.write(data, offset, count);
    }
  }

  static void test(Bridge b, String scenario) throws Exception {
    JSONObject req =
        new JSONObject()
            .put("model", "gpt-6.3-astra")
            .put("stream", !scenario.equals("timeout"))
            .put(
                "messages",
                new JSONArray().put(new JSONObject().put("role", "user").put("content", scenario)));
    Client client = new Client(scenario.equals("cancel"));
    Protocol.Timing t = new Protocol.Timing();
    b.exchange(client, req, Collections.emptyMap(), t);
    String wire = client.sink.toString("UTF-8");
    check(
        wire.startsWith("HTTP/1.1 ")
            && wire.indexOf("HTTP/1.1 ") == wire.lastIndexOf("HTTP/1.1 ")
            && !wire.contains("[DONE]"));
    if (client.broken) check(t.clientGone && t.outcome.equals("客户端已断开"));
    else if (scenario.equals("late"))
      check(
          t.beats > 0
              && wire.contains(": keep-alive\n\n")
              && wire.contains("rate limited")
              && wire.contains("data: ")
              && t.status == 429);
    else
      check(
          t.beats == 0
              && wire.startsWith("HTTP/1.1 504")
              && wire.contains("upstream_timeout")
              && t.outcome.contains("等待上游响应头超时"));
  }

  public static void main(String[] args) throws Exception {
    URL.setURLStreamHandlerFactory(
        p ->
            p.equals("https")
                ? new URLStreamHandler() {
                  protected URLConnection openConnection(URL u) {
                    return new Mock(u);
                  }
                }
                : null);
    Vault.data = new LinkedHashMap<>();
    Vault.data.put("test", new JSONObject().put("token", "stub"));
    Bridge b = new Bridge(null, "test");
    ExecutorService executor = Executors.newFixedThreadPool(3);
    try {
      List<Future<Void>> futures = new ArrayList<>();
      for (String s : new String[] {"cancel", "late", "timeout"})
        futures.add(
            executor.submit(
                () -> {
                  test(b, s);
                  return null;
                }));
      for (Future<Void> f : futures) f.get(12, TimeUnit.SECONDS);
      check(b.upstreams.isEmpty() && b.pulses.getQueue().isEmpty());
      System.out.println(
          "PASS: idle heartbeat, client cancellation, late HTTP 429 as SSE, 504 non-stream, timer"
              + " cleanup");
    } finally {
      executor.shutdownNow();
      b.close();
    }
  }
}
