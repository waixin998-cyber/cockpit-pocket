package io.cockpit.pocket;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** One HTTP response, including across pre-response credential renewal or a busy retry. */
final class SsePipe extends OutputStream {
  private static final byte[] HEADER =
      ("HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: no-store, no-transform\r\n"
              + "Content-Type: text/event-stream; charset=utf-8\r\nX-Accel-Buffering: no\r\n\r\n")
          .getBytes(StandardCharsets.US_ASCII);
  private static final byte[] PING = ": keep-alive\n\n".getBytes(StandardCharsets.US_ASCII);
  private final OutputStream dest;
  private final Protocol.Timing timing;
  private final ScheduledFuture<?> task;
  private boolean committed, ended;
  private long lastWrite;
  private HttpsURLConnection upstream;

  SsePipe(OutputStream out, Protocol.Timing timing, ScheduledExecutorService scheduler) {
    this.dest = out;
    this.timing = timing;
    lastWrite = timing.elapsed();
    task = scheduler.scheduleWithFixedDelay(this::pulse, 5, 5, TimeUnit.SECONDS);
  }

  synchronized boolean attach(HttpsURLConnection connection) {
    if (ended || timing.clientGone) return false;
    upstream = connection;
    return true;
  }

  // The model may not have sent HTTP headers yet. After committing SSE, even a
  // late upstream HTTP failure must be an SSE error, never a second status line.
  private void pulse() {
    HttpsURLConnection abort;
    synchronized (this) {
      if (ended || timing.clientGone || timing.elapsed() - lastWrite < 4500) return;
      try {
        write(PING);
        timing.beats++;
        return;
      } catch (IOException disconnected) {
        abort = upstream;
        close();
      }
    }
    if (abort != null) abort.disconnect();
  }

  synchronized void open() throws IOException {
    if (ended || timing.clientGone) throw new IOException("Client disconnected");
    if (committed) return;
    committed = true;
    try {
      dest.write(HEADER);
      dest.flush();
    } catch (IOException e) {
      timing.clientGone = true;
      throw e;
    }
  }

  @Override
  public void write(int b) throws IOException {
    write(new byte[] {(byte) b}, 0, 1);
  }

  @Override
  public synchronized void write(byte[] data, int offset, int count) throws IOException {
    open();
    try {
      dest.write(data, offset, count);
      dest.flush();
      lastWrite = timing.elapsed();
    } catch (IOException e) {
      timing.clientGone = true;
      throw e;
    }
  }

  synchronized void fail(int status, JSONObject envelope) throws Exception {
    if (ended || timing.clientGone) return;
    try {
      if (committed) Chat.send(this, envelope);
      else Bridge.writeJsonError(dest, status, envelope);
    } finally {
      close();
    }
  }

  synchronized void done() throws IOException {
    try {
      Chat.send(this, "[DONE]");
    } finally {
      close();
    }
  }

  @Override
  public synchronized void close() {
    ended = true;
    upstream = null;
    task.cancel(false);
  }
}
