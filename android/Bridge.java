package io.cockpit.pocket;

import android.app.AlertDialog;
import android.content.*;
import android.view.WindowManager;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class Bridge {
  static volatile Bridge live;
  final Context ctx;
  final String id, secret;
  final List<String> pool;
  private int cursor;

  synchronized String nextId() {
    String key = pool.get(cursor);
    cursor = (cursor + 1) % pool.size();
    return key;
  }

  final ServerSocket server;
  final Protocol protocol;
  final Continuity continuity = new Continuity();
  final java.util.concurrent.atomic.AtomicBoolean checking =
      new java.util.concurrent.atomic.AtomicBoolean();
  volatile String checkResult = "两轮测试：核对返回模型、发起工具调用并验证结果。会消耗少量额度。";
  volatile String svgResult = "发送一条固定的 SVG 绘图请求，不携带历史或工具。";
  volatile Protocol.Timing lastPolicyBlock;
  final ArrayDeque<Protocol.Timing> history = new ArrayDeque<>();

  synchronized void record(Protocol.Timing timing) {
    history.addFirst(timing);
    if (history.size() > 4) history.removeLast();
  }

  synchronized String summary() {
    StringBuilder s = new StringBuilder();
    for (Protocol.Timing t : history) {
      if (s.length() == 0) s.append(t.summary());
      else
        s.append("\n上一轮 · ")
            .append(t.toolReturn ? "工具回传 · " : "")
            .append(t.end < 0 ? "进行中" : t.outcome.isEmpty() ? "HTTP " + t.status : t.outcome);
    }
    return s.length() == 0 ? "等待对话请求" : s.toString();
  }

  final Set<Socket> clients = Collections.synchronizedSet(new HashSet<Socket>());
  final Set<HttpsURLConnection> upstreams =
      Collections.synchronizedSet(new HashSet<HttpsURLConnection>());
  final ExecutorService workers = Executors.newFixedThreadPool(3);
  final ScheduledThreadPoolExecutor pulses = new ScheduledThreadPoolExecutor(3);

  Bridge(Context app, String selected) throws Exception {
    this(app, Collections.singletonList(selected));
  }

  Bridge(Context app, List<String> selected) throws Exception {
    pulses.setRemoveOnCancelPolicy(true);
    ctx = app;
    pool = Collections.unmodifiableList(new ArrayList<>(new LinkedHashSet<>(selected)));
    id = pool.get(0);
    byte[] bytes = new byte[24];
    new SecureRandom().nextBytes(bytes);
    StringBuilder b = new StringBuilder("cp-");
    for (byte v : bytes) b.append(Integer.toHexString(256 + (v & 255)).substring(1));
    protocol = new Protocol();
    server = new ServerSocket();
    server.setReuseAddress(true);
    try {
      server.bind(new InetSocketAddress("127.0.0.1", app == null ? 0 : 34203), 12);
      secret = app == null ? b.toString() : Vault.relayKey(app, pool, b.toString());
    } catch (Exception e) {
      server.close();
      throw e;
    }
  }

  static void menu(Main m) {
    Bridge current = live;
    if (current != null) {
      String url = "http://127.0.0.1:" + current.server.getLocalPort() + "/v1";
      JSONObject active = m.rows.get(current.id);
      String title = active == null || m.privateMode ? "已选账号" : active.optString("name");
      AlertDialog d =
          new AlertDialog.Builder(m)
              .setTitle("本机 API · 运行中")
              .setMessage(
                  (current.pool.size() > 1 ? "按会话轮询 · " + current.pool.size() + " 个账号" : title)
                      + "\n\nBase URL\n"
                      + url
                      + "\n\n请选择 OpenAI 兼容协议。重启服务或切换账号均沿用同一密钥。模型列表："
                      + (current.protocol.catalog.contains("\"upstream\"")
                          ? "上游同步"
                          : "本地预设，实际可用性取决于账号"))
              .setPositiveButton("复制密钥", (a, i) -> copy(m, current.secret, true))
              .setNeutralButton("复制地址", (a, i) -> copy(m, url, false))
              .setNegativeButton(
                  "停止服务",
                  (a, i) -> {
                    current.close();
                    m.draw();
                    m.render();
                  })
              .create();
      d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      d.show();
      return;
    }
    List<String> ids = new ArrayList<>(), names = new ArrayList<>();
    int index = 0;
    for (JSONObject o : m.rows.values()) {
      index++;
      if (o.has("token")) {
        ids.add(o.optString("id"));
        names.add(m.privateMode ? "账号 " + index : o.optString("name") + "  " + o.optString("note"));
      }
    }
    if (ids.isEmpty()) {
      m.msg("请先登录或导入可刷新的 Codex 账号");
      return;
    }
    if (m.askNotifications(5202)) return;
    boolean[] checked = new boolean[ids.size()];
    checked[0] = ids.size() == 1;
    new AlertDialog.Builder(m)
        .setTitle("选择账号 · 多选按请求轮询")
        .setMultiChoiceItems(
            names.toArray(new String[0]),
            checked,
            (dlg, indexSelected, on) -> checked[indexSelected] = on)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "继续",
            (a, i) -> {
              List<String> selected = new ArrayList<>();
              for (int j = 0; j < ids.size(); j++) if (checked[j]) selected.add(ids.get(j));
              if (selected.isEmpty()) {
                m.msg("请至少选择一个账号");
                return;
              }
              new AlertDialog.Builder(m)
                  .setTitle("启动本机服务 · " + selected.size() + " 个账号")
                  .setMessage(
                      "持有本次密钥的本机应用可调用选中账号并消耗额度。请求内容将发往 chatgpt.com，不保存请求或回复。仅监听"
                          + " 127.0.0.1。多选时，同一对话的不同请求可能使用不同账号，请勿混用不同隐私范围的账号。前台通知可停止服务。")
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      "启动",
                      (d, k) ->
                          new Thread(
                                  () -> {
                                    try {
                                      Bridge b = new Bridge(m.getApplicationContext(), selected);
                                      m.runOnUiThread(
                                          () -> {
                                            if (m.isDestroyed() || live != null) {
                                              b.close();
                                              return;
                                            }
                                            live = b;
                                            try {
                                              RelayService.start(m);
                                            } catch (RuntimeException ex) {
                                              b.close();
                                              m.msg("无法启动前台服务");
                                              return;
                                            }
                                            new Thread(b::serve).start();
                                            m.draw();
                                            m.render();
                                            menu(m);
                                          });
                                    } catch (Exception e) {
                                      m.runOnUiThread(() -> m.msg("本机端口启动失败"));
                                    }
                                  })
                              .start())
                  .show();
            })
        .show();
  }

  static void copy(Main m, String value, boolean secret) {
    ClipboardManager cb = (ClipboardManager) m.getSystemService(Context.CLIPBOARD_SERVICE);
    ClipData clip = ClipData.newPlainText("Cockpit", value);
    if (secret && android.os.Build.VERSION.SDK_INT >= 24)
      try {
        android.os.PersistableBundle flags = new android.os.PersistableBundle();
        flags.putBoolean("android.content.extra.IS_SENSITIVE", true);
        ClipDescription.class
            .getMethod("setExtras", android.os.PersistableBundle.class)
            .invoke(clip.getDescription(), flags);
      } catch (Exception ignored) {
      }
    cb.setPrimaryClip(clip);
    m.msg(secret ? "密钥已复制，请粘贴后清理剪贴板" : "地址已复制");
  }

  synchronized void close() {
    if (live == this) {
      live = null;
      if (ctx != null) ctx.stopService(new Intent(ctx, RelayService.class));
    }
    if (server.isClosed()) return;
    try {
      server.close();
    } catch (Exception ignored) {
    }
    workers.shutdownNow();
    pulses.shutdownNow();
    new Thread(
            () -> {
              for (Socket s : clients.toArray(new Socket[0]))
                try {
                  s.close();
                } catch (Exception ignored) {
                }
              for (HttpsURLConnection c : upstreams.toArray(new HttpsURLConnection[0]))
                c.disconnect();
            })
        .start();
  }

  void serve() {
    try {
      if (ctx != null) new Thread(() -> protocol.sync(this)).start();
      server.setSoTimeout(1500);
      while (!server.isClosed()) {
        Socket s;
        try {
          s = server.accept();
        } catch (SocketTimeoutException timeout) {
          continue;
        }
        if (clients.size() >= 3) {
          s.close();
          continue;
        }
        clients.add(s);
        workers.execute(
            () -> {
              try (Socket sock = s) {
                sock.setSoTimeout(8000);
                sock.setTcpNoDelay(true);
                handle(sock);
              } catch (Exception ignored) {
              } finally {
                clients.remove(s);
              }
            });
      }
    } catch (Exception ignored) {
    } finally {
      close();
    }
  }

  static String line(InputStream in) throws IOException {
    StringBuilder b = new StringBuilder();
    while (b.length() < 4096) {
      int c = in.read();
      if (c == 13 && in.read() == 10) return b.toString();
      if (c < 32 || c > 126) throw new IOException();
      b.append((char) c);
    }
    throw new IOException();
  }

  static void reply(OutputStream out, int code, String error) throws Exception {
    String body = "{\"error\":{\"message\":\"" + error + "\"}}";
    out.write(
        ("HTTP/1.1 "
                + code
                + " Error\r\nConnection: close\r\nContent-Type: application/json\r\n\r\n"
                + body)
            .getBytes("UTF-8"));
  }

  void handle(Socket sock) throws Exception {
    InputStream in = new BufferedInputStream(sock.getInputStream());
    OutputStream out = sock.getOutputStream();
    String[] start = line(in).split(" ");
    if (start.length != 3) throw new IOException();
    String path = start[1].split("\\?", 2)[0].replaceFirst("/$", "");
    HashMap<String, String> h = new HashMap<>();
    for (int i = 0; ; i++) {
      if (i >= 64) throw new IOException();
      String s = line(in);
      if (s.isEmpty()) break;
      int k = s.indexOf(':');
      if (k <= 0
          || h.put(s.substring(0, k).toLowerCase(Locale.ROOT), s.substring(k + 1).trim()) != null)
        throw new IOException();
    }
    if (!("127.0.0.1:" + server.getLocalPort()).equals(h.get("host"))
        || h.containsKey("origin")
        || !MessageDigest.isEqual(
            ("Bearer " + secret).getBytes("UTF-8"),
            String.valueOf(h.get("authorization")).getBytes("UTF-8"))) {
      reply(out, 401, "Unauthorized");
      return;
    }
    if (start[0].equals("GET")
        && Arrays.asList("/models", "/v1/models", "/v1/v1/models").contains(path)) {
      Protocol.json(out, protocol.catalog);
      return;
    }
    boolean isChat =
        Arrays.asList("/chat/completions", "/v1/chat/completions", "/v1/v1/chat/completions")
            .contains(path);
    if (!start[0].equals("POST") || !isChat) {
      reply(out, 404, "Use OpenAI Chat Completions: POST /v1/chat/completions");
      return;
    }
    JSONObject src;
    try {
      src = new JSONObject(new String(Protocol.body(in, h), "UTF-8"));
    } catch (Exception e) {
      reply(out, 400, "Invalid JSON body");
      return;
    }
    exchange(out, src, h, new Protocol.Timing());
  }

  void exchange(OutputStream out, JSONObject src, Map<String, String> h, Protocol.Timing timing)
      throws Exception {
    Chat chat;
    String session;
    boolean stream;
    JSONObject request;
    try {
      session = Continuity.session(h, src);
      request = src;
      stream = request.optBoolean("stream", false);
      if (Vault.str(request, "model").isEmpty()) throw new IOException();
      chat = new Chat(request);
      request = Chat.convert(request);
      Protocol.prepare(request);
      String cacheKey = request.optString("prompt_cache_key", "");
      if (!cacheKey.matches("[A-Za-z0-9_-]{1,64}")) {
        cacheKey = Continuity.conversationKey(chat.model, src);
        request.put("prompt_cache_key", cacheKey);
      }
      if (session.isEmpty()) session = "k:" + cacheKey;
    } catch (Exception e) {
      reply(out, 400, "Require model, messages, n=1 and valid Chat Completions tools");
      return;
    }
    chat.account = continuity.select(this, session, request);
    protocol.adapt(chat.account, request, timing);
    timing.streaming = stream;
    chat.timing = timing;
    chat.continuity = continuity;
    timing.requested = chat.model.matches("[A-Za-z0-9_.:/-]{1,128}") ? chat.model : "自定义";
    timing.member = pool.indexOf(chat.account) + 1;
    JSONObject o = Vault.load(ctx).get(chat.account);
    if (o == null || !o.has("token")) {
      reply(out, 403, "Account unavailable");
      return;
    }
    JSONArray input = request.getJSONArray("input");
    timing.messages = src.getJSONArray("messages").length();
    JSONArray tools = request.optJSONArray("tools");
    timing.tools = tools == null ? 0 : tools.length();
    timing.toolsDisabled = "none".equals(request.optString("tool_choice"));
    for (int i = 0; i < input.length(); i++)
      if ("function_call_output".equals(input.getJSONObject(i).optString("type")))
        timing.toolResults++;
    timing.toolReturn =
        "function_call_output".equals(input.getJSONObject(input.length() - 1).optString("type"));
    record(timing);
    try (SsePipe pipe = stream ? new SsePipe(out, timing, pulses) : null) {
      forward(out, request, o, true, pipe, true, true, timing, chat);
    } finally {
      timing.reported = chat.reported;
      timing.reasoningTokens = chat.reasoningTokens;
      timing.promptTokens = chat.inputTokens;
      timing.cachedTokens = chat.cachedTokens;
      timing.gotSummary = chat.summary.length() > 0;
      if (timing.clientGone && timing.faultCode.isEmpty()) timing.outcome = "客户端已断开";
      else if (!chat.outcome.isEmpty() && timing.outcome.isEmpty()) timing.outcome = chat.outcome;
      timing.end = timing.elapsed();
      Protocol.Timing previous = lastPolicyBlock;
      if (!timing.faultCode.isEmpty()
          && (!timing.cleanProbe || previous == null || previous.cleanProbe))
        lastPolicyBlock = timing;
    }
  }

  private void forward(
      OutputStream out,
      JSONObject request,
      JSONObject o,
      boolean retry,
      SsePipe pipe,
      boolean busyRetry,
      boolean policyRetry,
      Protocol.Timing timing,
      Chat chat)
      throws Exception {
    HttpsURLConnection c =
        (HttpsURLConnection)
            new URL("https://chatgpt.com/backend-api/codex/responses").openConnection();
    upstreams.add(c);
    boolean sent = false;
    try {
      if (server.isClosed() || (pipe != null && !pipe.attach(c))) return;
      timing.phase = "连接上游";
      timing.attempts++;
      timing.status = 0;
      timing.headers = -1;
      timing.requestId = "";
      c.setInstanceFollowRedirects(false);
      c.setConnectTimeout(15000);
      c.setReadTimeout(600000);
      c.setUseCaches(false);
      c.setRequestMethod("POST");
      c.setDoOutput(true);
      c.setRequestProperty("Authorization", "Bearer " + o.getString("token"));
      if (!Vault.str(o, "acct").isEmpty())
        c.setRequestProperty("ChatGPT-Account-Id", o.getString("acct"));
      c.setRequestProperty("Content-Type", "application/json");
      c.setRequestProperty("Accept", "text/event-stream");
      byte[] post = request.toString().getBytes("UTF-8");
      c.setFixedLengthStreamingMode(post.length);
      try (OutputStream dest = c.getOutputStream()) {
        dest.write(post);
      }
      timing.phase = "等待上游响应头";
      int code = c.getResponseCode();
      timing.headers = timing.elapsed();
      timing.phase = "等待上游内容";
      timing.status = code;
      String requestId = c.getHeaderField("x-request-id");
      if (requestId != null
          && requestId.matches(
              "(?i)(?:req[-_][a-z0-9-]{6,96}|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})"))
        timing.requestId = requestId;
      Protocol.UpstreamError error =
          code == 200 ? null : Protocol.upstreamError(code, c.getErrorStream());
      if (error != null) {
        UpstreamFault fault = error.fault();
        if (fault.policy()) throw fault;
      }
      if (code == 401 && retry && o.has("renew") && !server.isClosed()) {
        c.disconnect();
        JSONObject renewed;
        try {
          renewed = Vault.renewOnce(ctx, o);
        } catch (Exception failure) {
          errorResponse(
              out,
              pipe,
              401,
              new JSONObject()
                  .put("error", new JSONObject().put("message", "Please sign in again")));
          return;
        }
        if (!server.isClosed())
          forward(out, request, renewed, false, pipe, busyRetry, policyRetry, timing, chat);
        return;
      }
      if (code != 200) {
        if (busyRetry
            && code == 503
            && !server.isClosed()
            && c.getHeaderField("Retry-After") == null
            && error.message().toLowerCase(Locale.ROOT).contains("currently overloaded")) {
          c.disconnect();
          Thread.sleep(1500);
          if (!server.isClosed())
            forward(out, request, o, retry, pipe, false, policyRetry, timing, chat);
          return;
        }
        sent = true;
        timing.failed(error.message());
        timing.outcome = "HTTP " + code + " · " + timing.outcome;
        errorResponse(out, pipe, code >= 400 ? code : 502, error.envelope());
        return;
      }
      try (InputStream src = c.getInputStream()) {
        String type = c.getContentType();
        if (type != null && type.toLowerCase(Locale.ROOT).startsWith("application/json")) {
          UpstreamFault fault = Protocol.upstreamError(code, src).fault();
          if (fault.policy()) throw fault;
          throw new IOException("Upstream returned JSON instead of an event stream");
        }
        if (pipe == null) {
          String result = Protocol.relay(src, null, timing, chat).toString();
          sent = true;
          Protocol.json(out, result);
          return;
        }
        pipe.open();
        Protocol.relay(src, pipe, timing, chat);
        sent = true;
      }
    } catch (Exception e) {
      if (policyRetry
          && !sent
          && e instanceof UpstreamFault
          && ((UpstreamFault) e).policy()
          && !chat.progressed()
          && !server.isClosed()
          && !timing.clientGone
          && timing.attempts < 3) {
        timing.policyHits++;
        timing.policyRetries++;
        forward(out, policyClean(request), o, retry, pipe, busyRetry, false, timing, chat);
        return;
      }
      if (e instanceof UpstreamFault && ((UpstreamFault) e).policy()) timing.policyHits++;
      timing.failure(e);
      if (!sent && !timing.clientGone)
        errorResponse(
            out,
            pipe,
            e instanceof SocketTimeoutException
                ? 504
                : timing.faultCode.isEmpty() ? 502 : timing.status == 403 ? 403 : 400,
            failureEnvelope(e, timing));
    } finally {
      upstreams.remove(c);
      c.disconnect();
    }
  }

  /** A fresh, replay-free attempt: a safety refusal can be sensitive to cached context. */
  static JSONObject policyClean(JSONObject request) throws Exception {
    JSONObject copy = new JSONObject(request.toString());
    copy.put("prompt_cache_key", UUID.randomUUID().toString());
    JSONArray input = copy.optJSONArray("input");
    if (input != null) {
      JSONArray kept = new JSONArray();
      for (int i = 0; i < input.length(); i++) {
        JSONObject item = input.getJSONObject(i);
        if ("reasoning".equals(item.optString("type")) || item.has("encrypted_content")) continue;
        kept.put(item);
      }
      copy.put("input", kept);
    }
    return copy;
  }

  static void errorResponse(OutputStream out, SsePipe pipe, int status, JSONObject envelope)
      throws Exception {
    if (pipe == null) writeJsonError(out, status, envelope);
    else pipe.fail(status, envelope);
  }

  static void writeFailure(OutputStream out, Exception ex) throws Exception {
    Chat.send(out, failureEnvelope(ex, null));
  }

  private static JSONObject failureEnvelope(Exception ex, Protocol.Timing timing) throws Exception {
    UpstreamFault fault = ex instanceof UpstreamFault ? (UpstreamFault) ex : null;
    JSONObject error =
        new JSONObject()
            .put(
                "message",
                ex instanceof SocketTimeoutException && timing != null
                    ? timing.phase + "超时"
                    : Protocol.safeMessage(ex.getMessage()))
            .put(
                "code",
                fault != null
                    ? fault.code
                    : ex instanceof SocketTimeoutException
                        ? "upstream_timeout"
                        : ex instanceof EOFException ? "stream_interrupted" : "upstream_error");
    JSONObject envelope =
        new JSONObject()
            .put(
                "error",
                error.put(
                    "type",
                    fault != null && fault.policy()
                        ? "content_policy_violation"
                        : "upstream_error"));
    if (fault != null && fault.policy()) {
      envelope.put("upstream_stage", fault.stage);
      if (timing != null) {
        envelope.put("upstream_status", timing.status);
        if (!timing.requestId.isEmpty()) envelope.put("upstream_request_id", timing.requestId);
      }
    }
    return envelope;
  }

  static void writeJsonError(OutputStream out, int status, JSONObject body) throws Exception {
    byte[] bytes = body.toString().getBytes("UTF-8");
    out.write(
        ("HTTP/1.1 "
                + status
                + " Error\r\n"
                + "Connection: close\r\n"
                + "Cache-Control: no-store\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: "
                + bytes.length
                + "\r\n\r\n")
            .getBytes("US-ASCII"));
    out.write(bytes);
    out.flush();
  }
}
