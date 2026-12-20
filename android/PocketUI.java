package io.cockpit.pocket;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import org.json.*;

final class PocketUI {
  static final int INK = 0xff0a0a0c,
      GRAY = 0xff69696e,
      LIGHT = 0xffa0a0a6,
      BG = 0xfff6f6f6,
      BLUE = 0xff3482ff,
      RED = 0xffed4938,
      WHITE = 0xffffffff;
  static final int W = -1,
      A = -2,
      C = Gravity.CENTER,
      H = Gravity.CENTER_HORIZONTAL,
      V = Gravity.CENTER_VERTICAL;
  final String[] titles = {"Cockpit Pocket", "账号", "服务", "设置"},
      tabs = {"主页", "账号", "服务", "设置"},
      icons = {"home", "people", "grid", "gear"};
  final Main m;
  final SharedPreferences prefs, schedule;
  final FrameLayout root, stage, nav;
  final LinearLayout navItems;
  final View selection;
  final TextView[] badges = new TextView[4];
  int page;
  int[] offsets = new int[4];
  ScrollView sc;
  LinearLayout body, tools, list;
  TextView large, small;
  EditText input;
  boolean searching, compact, showQuota;
  String filter = "全部", query = "";

  PocketUI(Main a, int index) {
    m = a;
    page = index;
    prefs = m.getPreferences(0);
    schedule = m.getSharedPreferences("schedule", 0);
    compact = prefs.getBoolean("compact", false);
    showQuota = prefs.getBoolean("quota", true);
    root = new FrameLayout(m);
    root.setBackgroundColor(BG);
    root.setOnApplyWindowInsetsListener(
        (v, i) -> {
          v.setPadding(
              i.getSystemWindowInsetLeft(),
              i.getSystemWindowInsetTop(),
              i.getSystemWindowInsetRight(),
              i.getSystemWindowInsetBottom());
          return i;
        });
    stage =
        new FrameLayout(m) {
          float downX, downY, dx;
          boolean ignore;

          public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
              downX = e.getRawX();
              downY = e.getRawY();
              dx = 0;
              ignore = downX < d(24) || downX > getWidth() - d(24) || (page == 1 && searching);
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !ignore) {
              float x = e.getRawX() - downX, y = Math.abs(e.getRawY() - downY);
              if (y > d(14) && y > Math.abs(x)) ignore = true;
              if (Math.abs(x) > Math.max(d(14), 1.8f * y)
                  && page + (x < 0 ? 1 : -1) >= 0
                  && page + (x < 0 ? 1 : -1) < 4) {
                animate().cancel();
                setAlpha(1);
                return true;
              }
            }
            return false;
          }

          public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
              dx = e.getRawX() - downX;
              setTranslationX(dx * .34f);
            }
            if (e.getActionMasked() == MotionEvent.ACTION_UP
                || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
              int target = page + (dx < 0 ? 1 : -1);
              if (e.getActionMasked() == MotionEvent.ACTION_UP
                  && Math.abs(dx) > d(56)
                  && target >= 0
                  && target < 4) go(target);
              else animate().translationX(0).setDuration(160).start();
            }
            return true;
          }
        };
    root.addView(stage, W, W);
    View fade = new View(m);
    fade.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {0x00f6f6f6, 0x72f6f6f6, 0xeef6f6f6}));
    root.addView(fade, fp(W, d(90), Gravity.BOTTOM));
    nav = new FrameLayout(m);
    GradientDrawable glass = bg(0xf4fcfcfc, 36);
    glass.setStroke(d(1), 0xfaffffff);
    nav.setBackground(glass);
    nav.setElevation(d(5));
    nav.setPadding(d(4), d(3), d(4), d(3));
    FrameLayout.LayoutParams np = fp(W, d(58), Gravity.BOTTOM | H);
    np.setMargins(d(22), 0, d(22), d(8));
    root.addView(nav, np);
    selection = new View(m);
    selection.setBackground(bg(0xffeaeaea, 32));
    nav.addView(selection, fp(0, W, Gravity.LEFT));
    navItems = line();
    nav.addView(navItems, W, W);
    navItems.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (r - l != or - ol) {
            selection.getLayoutParams().width = (r - l) / 4;
            selection.requestLayout();
            move(false);
          }
        });
    for (int i = 0; i < 4; i++) {
      int target = i;
      FrameLayout item = new FrameLayout(m);
      item.setContentDescription(tabs[i]);
      navItems.addView(item, new LinearLayout.LayoutParams(0, W, 1));
      LinearLayout l = col();
      l.setGravity(C);
      item.addView(l, W, W);
      l.addView(icon(icons[i], INK), d(21), d(21));
      text(l, tabs[i], 11, INK).setPadding(0, d(2), 0, 0);
      TextView badge = txt("", 10, WHITE);
      badge.setGravity(C);
      badge.setMinWidth(d(16));
      badge.setPadding(d(3), 0, d(3), 0);
      badge.setBackground(bg(i == 1 ? BLUE : RED, 10));
      FrameLayout.LayoutParams bp = fp(A, d(16), H | Gravity.TOP);
      bp.topMargin = d(1);
      item.addView(badge, bp);
      badge.setTranslationX(d(14));
      badges[i] = badge;
      item.setOnClickListener(v -> go(target));
    }
    m.setContentView(root);
  }

  int d(int n) {
    return Math.round(n * m.getResources().getDisplayMetrics().density);
  }

  FrameLayout.LayoutParams fp(int w, int h, int gravity) {
    return new FrameLayout.LayoutParams(w, h, gravity);
  }

  GradientDrawable bg(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(d(radius));
    return g;
  }

  void press(View v, int color, int radius, Runnable click) {
    v.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(0x23000000), bg(color, radius), bg(WHITE, radius)));
    v.setOnClickListener(x -> click.run());
  }

  LinearLayout col() {
    LinearLayout l = new LinearLayout(m);
    l.setOrientation(1);
    return l;
  }

  LinearLayout line() {
    LinearLayout l = new LinearLayout(m);
    l.setGravity(V);
    return l;
  }

  TextView txt(String s, int size, int color) {
    TextView t = new TextView(m);
    t.setText(s);
    t.setTextSize(size);
    t.setIncludeFontPadding(false);
    t.setTextColor(color);
    return t;
  }

  TextView text(LinearLayout l, String s, int size, int color) {
    TextView t = txt(s, size, color);
    l.addView(t, A, A);
    return t;
  }

  void medium(TextView t) {
    t.setTypeface(Typeface.create("sans-serif-medium", 0));
  }

  void single(TextView t) {
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
  }

  Glyph icon(String k, int c) {
    return new Glyph(m, k, c);
  }

  void space(LinearLayout l, int x, int y) {
    l.addView(new Space(m), d(x), d(y));
  }

  void grow(LinearLayout l, View v) {
    l.addView(v, new LinearLayout.LayoutParams(0, A, 1));
  }

  LinearLayout group(LinearLayout parent) {
    LinearLayout card = col();
    card.setBackground(bg(WHITE, 16));
    card.setClipToOutline(true);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(W, A);
    p.bottomMargin = d(12);
    parent.addView(card, p);
    return card;
  }

  FrameLayout action(String name, String desc, int color, int size, Runnable click) {
    FrameLayout f = new FrameLayout(m);
    f.setContentDescription(desc);
    f.addView(icon(name, color), fp(d(size), d(size), C));
    press(f, 0, 26, click);
    return f;
  }

  void tool(String name, String desc, Runnable action) {
    tools.addView(action(name, desc, INK, 23, action), d(48), d(48));
  }

  void move(boolean animate) {
    float x = page * navItems.getWidth() / 4f;
    selection.animate().cancel();
    if (animate)
      selection
          .animate()
          .translationX(x)
          .setDuration(230)
          .setInterpolator(new android.view.animation.DecelerateInterpolator())
          .start();
    else selection.setTranslationX(x);
    for (int i = 0; i < 4; i++) navItems.getChildAt(i).setSelected(i == page);
  }

  void hideKeyboard() {
    ((InputMethodManager) m.getSystemService(Context.INPUT_METHOD_SERVICE))
        .hideSoftInputFromWindow(root.getWindowToken(), 0);
  }

  void go(int target) {
    if (page == target) {
      if (sc != null) sc.smoothScrollTo(0, 0);
      return;
    }
    hideKeyboard();
    stage.animate().cancel();
    FrameLayout outgoing = new FrameLayout(m);
    outgoing.setTranslationX(stage.getTranslationX());
    if (sc != null) sc.setOnScrollChangeListener(null);
    while (stage.getChildCount() > 0) {
      View child = stage.getChildAt(0);
      stage.removeView(child);
      outgoing.addView(child);
    }
    root.addView(outgoing, 0, new FrameLayout.LayoutParams(W, W));
    int old = page;
    offsets[page] = sc == null ? 0 : sc.getScrollY();
    page = target;
    move(true);
    show(false);
    float distance = (target > old ? 1 : -1) * stage.getWidth();
    stage.setTranslationX(distance + outgoing.getTranslationX());
    stage.setAlpha(1f);
    outgoing
        .animate()
        .translationX(-distance)
        .setDuration(260)
        .setInterpolator(new android.view.animation.DecelerateInterpolator())
        .withEndAction(() -> root.removeView(outgoing))
        .start();
    stage
        .animate()
        .translationX(0)
        .alpha(1)
        .setDuration(260)
        .setInterpolator(new android.view.animation.DecelerateInterpolator())
        .start();
  }

  boolean back() {
    if (page == 1 && searching) {
      search(false);
      return true;
    }
    if (page == 1 && !filter.equals("全部")) {
      filter = "全部";
      show(false);
      return true;
    }
    if (page != 0) {
      go(0);
      return true;
    }
    return false;
  }

  void show(boolean keep) {
    if (m.rows == null) return;
    if (keep && sc != null) offsets[page] = sc.getScrollY();
    stage.removeAllViews();
    int[] count = {0, m.rows.size(), Bridge.live != null ? 1 : 0, 0};
    for (int i = 0; i < 4; i++) {
      badges[i].setText(count[i] > 99 ? "99+" : "" + count[i]);
      badges[i].setVisibility(count[i] > 0 ? 0 : 8);
    }
    sc = new ScrollView(m);
    sc.setVerticalScrollBarEnabled(false);
    sc.setFillViewport(true);
    sc.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
    stage.addView(sc, W, W);
    body = col();
    body.setPadding(d(12), d(49), d(12), d(page == 1 ? 148 : 86));
    sc.addView(body, W, A);
    large = text(body, titles[page], 32, INK);
    large.setPadding(d(15), d(2), 0, d(16));
    large.setMinHeight(d(60));
    large.setGravity(V);
    large.setPivotX(0);
    single(large);
    FrameLayout header = new FrameLayout(m);
    header.setBackgroundColor(BG);
    stage.addView(header, fp(W, d(48), Gravity.TOP));
    small = txt(titles[page], 19, INK);
    single(small);
    small.setAlpha(0);
    FrameLayout.LayoutParams smallPos = fp(A, A, page == 1 ? Gravity.LEFT | V : C);
    if (page == 1) smallPos.leftMargin = d(65);
    header.addView(small, smallPos);
    tools = line();
    tools.setPadding(0, 0, d(9), 0);
    header.addView(tools, fp(A, W, Gravity.RIGHT | V));
    sc.setOnScrollChangeListener(
        (v, x, y, ox, oy) -> {
          float k = Math.min(1f, y / (float) d(46));
          large.setScaleX(1 - .12f * k);
          large.setScaleY(1 - .12f * k);
          large.setAlpha(1 - k);
          small.setAlpha(Math.max(0, k * 2 - 1));
          small.setTranslationY(d(7) * (1 - k));
        });
    if (page == 0) home();
    else if (page == 1) accounts(header);
    else if (page == 2) services();
    else settings();
    int pos = offsets[page];
    ScrollView s = sc;
    s.post(() -> s.scrollTo(0, pos));
  }

  LinearLayout row(LinearLayout parent, String glyph, String title, String sub, Runnable run) {
    LinearLayout r = line();
    r.setMinimumHeight(d(compact ? 56 : 70));
    r.setPadding(d(16), d(10), d(14), d(10));
    parent.addView(r, W, A);
    if (glyph != null) {
      r.addView(icon(glyph, INK), d(21), d(21));
      space(r, 15, 0);
    }
    LinearLayout words = col();
    grow(r, words);
    text(words, title, 17, INK);
    if (sub != null && !sub.isEmpty()) text(words, sub, 14, GRAY).setPadding(0, d(3), 0, 0);
    if (run != null) {
      press(r, 0, 0, run);
      space(r, 8, 0);
      r.addView(icon("chevron", LIGHT), d(17), d(17));
    }
    return r;
  }

  void hero(String title, String sub, String bottom, int kind, Runnable click) {
    int[] fill = {0xffdef9e4, 0xffe1efff, 0xffffedd9};
    int[] tone = {0xff31ce68, BLUE, 0xffff9930};
    FrameLayout f = new FrameLayout(m);
    press(f, fill[kind], 16, click);
    f.setClipToOutline(false);
    f.setMinimumHeight(d(110));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(W, A);
    p.bottomMargin = d(12);
    body.addView(f, p);
    FrameLayout clip = new FrameLayout(m);
    clip.setBackground(bg(fill[kind], 16));
    clip.setClipToOutline(true);
    f.addView(clip, W, W);
    FrameLayout.LayoutParams q = fp(d(96), d(96), Gravity.RIGHT | Gravity.BOTTOM);
    q.rightMargin = -d(17);
    q.bottomMargin = -d(24);
    clip.addView(icon(kind == 2 ? "warn" : kind == 0 ? "check" : "api", tone[kind]), q);
    LinearLayout l = col();
    l.setPadding(d(17), d(14), d(78), d(12));
    f.addView(l, W, A);
    medium(text(l, title, 21, INK));
    text(l, sub, 15, INK).setPadding(0, d(3), 0, 0);
    text(l, bottom, 16, INK).setPadding(0, d(13), 0, 0);
  }

  String date(long sec) {
    return android.text.format.DateFormat.format("MM-dd HH:mm", sec * 1000).toString();
  }

  boolean low(JSONObject o) {
    return Math.min(o.optInt("hourly", 101), o.optInt("weekly", 101)) <= 20;
  }

  String interval() {
    int n = schedule.getInt("minutes", 0);
    return n == 0
        ? "已关闭"
        : n == 1440 ? "每天" : n % 60 == 0 ? "每 " + n / 60 + " 小时" : "每 " + n + " 分钟";
  }

  void all() {
    filter = "全部";
    searching = false;
    query = "";
    offsets[1] = 0;
    go(1);
  }

  void home() {
    tool("refresh", "刷新全部", () -> m.refresh(null));
    int online = 0, low = 0, known = 0;
    long last = 0;
    JSONObject first = null;
    for (JSONObject o : sorted()) {
      if (o.has("token")) online++;
      if (low(o)) low++;
      last = Math.max(last, o.optLong("time"));
      if (o.has("hourly") || o.has("weekly")) {
        if (first == null) first = o;
        known++;
      }
    }
    boolean empty = m.rows.isEmpty();
    String state =
        empty ? "尚未添加账号" : low > 0 ? "额度偏低" : known > 0 ? "额度概览" : online > 0 ? "等待刷新" : "离线快照";
    hero(
        state,
        empty ? "登录或导入已有账号" : "共 " + m.rows.size() + " 个账号 · " + online + " 个可刷新",
        empty
            ? "添加账号"
            : low > 0 ? low + " 个账号剩余不超过 20%" : last == 0 ? "查看全部账号" : date(last) + " 更新",
        low > 0 ? 2 : known > 0 ? 0 : 1,
        () -> {
          if (empty) add();
          else all();
        });
    LinearLayout c = group(body);
    row(
        c,
        "person",
        "账号管理",
        empty ? "添加你的第一个账号" : "可刷新 " + online + " 个  ·  离线快照 " + (m.rows.size() - online) + " 个",
        this::all);
    if (first != null && showQuota) {
      JSONObject current = first;
      row(
          c,
          "quota",
          first.optString("platform", "Codex") + " 额度",
          m.privateMode ? "已隐藏账号" : first.optString("name"),
          () -> detail(current));
      meter(c, first);
    }
    row(c, "time", "自动刷新", interval(), () -> Schedule.settings(m));
    row(c, "api", "本机 API", Bridge.live == null ? "未启动" : "运行中 · 仅本机可用", () -> go(2));
    c = group(body);
    row(c, "login", "使用 ChatGPT 登录", "浏览器登录，无需设备代码", this::login);
    row(c, "import", "导入账号", "从 JSON 文件导入账号或额度快照", m::choose);
    c = group(body);
    row(c, "shield", "本机加密存储", "账号数据由 Android Keystore 保护", null);
    row(c, "tag", "应用版本", "Cockpit Pocket  1.0", () -> go(3));
  }

  ArrayList<JSONObject> sorted() {
    ArrayList<JSONObject> a = new ArrayList<>(m.rows.values());
    Collections.sort(a, (x, y) -> Boolean.compare(y.optBoolean("pin"), x.optBoolean("pin")));
    return a;
  }

  void meter(LinearLayout parent, JSONObject o) {
    for (String k : new String[] {"hourly", "weekly"})
      if (o.has(k)) {
        LinearLayout l = col();
        l.setPadding(d(17), 0, d(17), d(14));
        parent.addView(l, W, A);
        int n = o.optInt(k), mins = o.optInt(k + "Min");
        long reset = o.optLong(k + "At");
        String title =
            mins == 10080
                ? "每周"
                : mins > 0
                    ? (mins % 60 == 0 ? mins / 60 + " 小时" : mins + " 分钟")
                    : k.equals("hourly") ? "短周期" : "周周期";
        int color = n <= 20 ? RED : BLUE;
        LinearLayout row = line();
        l.addView(row, W, A);
        TextView desc =
            txt(
                title
                    + (reset > 0
                        ? (reset * 1000L < System.currentTimeMillis()
                            ? " · 待更新"
                            : " · " + date(reset) + " 重置")
                        : ""),
                13,
                GRAY);
        grow(row, desc);
        medium(text(row, "剩余 " + n + "%", 14, color));
        space(l, 0, 7);
        FrameLayout track = new FrameLayout(m);
        track.setBackground(bg(0xffededf1, 6));
        l.addView(track, W, d(6));
        View fill = new View(m);
        fill.setBackground(bg(color, 6));
        track.addView(fill, 0, W);
        track.addOnLayoutChangeListener(
            (v, a, b, c, e, oa, ob, oc, oe) -> {
              int w = Math.round((c - a) * n / 100f);
              if (fill.getLayoutParams().width != w) {
                fill.getLayoutParams().width = w;
                fill.requestLayout();
              }
            });
      }
  }

  void login() {
    if (Bridge.live != null) m.msg("请先停止本机 API");
    else Login.start(m);
  }

  void add() {
    sheet(
        "添加账号",
        c -> {
          row(
              c,
              "login",
              "使用 ChatGPT 登录",
              "通过官方浏览器授权登录",
              () -> {
                dismiss();
                login();
              });
          row(
              c,
              "import",
              "导入 JSON",
              "选择平台并导入账号文件",
              () -> {
                dismiss();
                m.choose();
              });
        });
  }

  void accounts(FrameLayout header) {
    FrameLayout importButton = action("import", "导入账号", INK, 22, m::choose);
    FrameLayout.LayoutParams p = fp(d(48), d(48), Gravity.LEFT);
    p.leftMargin = d(10);
    header.addView(importButton, p);
    tool(searching ? "close" : "search", searching ? "关闭搜索" : "搜索账号", () -> search(!searching));
    tool("filter", "筛选账号", this::filters);
    tool(
        "more",
        "更多操作",
        () ->
            sheet(
                "账号操作",
                c -> {
                  row(
                      c,
                      "refresh",
                      "刷新全部",
                      null,
                      () -> {
                        dismiss();
                        m.refresh(null);
                      });
                  row(
                      c,
                      "login",
                      "使用 ChatGPT 登录",
                      null,
                      () -> {
                        dismiss();
                        login();
                      });
                  row(
                      c,
                      "shield",
                      m.privateMode ? "关闭隐私模式" : "开启隐私模式",
                      null,
                      () -> {
                        dismiss();
                        privacy();
                        show(true);
                      });
                }));
    if (searching) {
      input = new EditText(m);
      input.setBackground(bg(WHITE, 16));
      input.setHint("搜索账号、平台或备注");
      input.setTextSize(16);
      input.setTextColor(INK);
      input.setHintTextColor(LIGHT);
      input.setSingleLine();
      input.setPadding(d(16), 0, d(16), 0);
      input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      input.setText(query);
      input.setSelection(query.length());
      body.addView(input, W, d(48));
      space(body, 0, 10);
      input.addTextChangedListener(
          new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

            public void onTextChanged(CharSequence s, int a, int b, int c) {
              query = s.toString();
              if (list != null) items();
            }

            public void afterTextChanged(Editable e) {}
          });
    }
    if (!filter.equals("全部")) {
      LinearLayout f = group(body);
      row(
          f,
          "filter",
          filter,
          "点此清除筛选",
          () -> {
            filter = "全部";
            offsets[1] = 0;
            show(false);
          });
    }
    list = col();
    body.addView(list, W, A);
    items();
    FrameLayout fab = action("add", "添加账号", WHITE, 26, this::add);
    press(fab, BLUE, 32, this::add);
    fab.setElevation(d(6));
    FrameLayout.LayoutParams plus = fp(d(56), d(56), Gravity.BOTTOM | Gravity.RIGHT);
    plus.rightMargin = d(22);
    plus.bottomMargin = d(84);
    stage.addView(fab, plus);
  }

  void search(boolean on) {
    searching = on;
    query = "";
    offsets[1] = 0;
    if (!on) hideKeyboard();
    show(false);
    if (on) {
      input.requestFocus();
      input.post(
          () ->
              ((InputMethodManager) m.getSystemService(Context.INPUT_METHOD_SERVICE))
                  .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT));
    }
  }

  void filters() {
    sheet(
        "筛选账号",
        c -> {
          for (String f : new String[] {"全部", "已置顶", "低额度", "仅快照", "可刷新"})
            row(
                c,
                filter.equals(f) ? "check" : null,
                f,
                f.equals("低额度") ? "任一周期剩余不超过 20%" : null,
                () -> {
                  filter = f;
                  dismiss();
                  offsets[1] = 0;
                  show(false);
                });
        });
  }

  View brand(String platform) {
    int idx = Arrays.asList(Platforms.names).indexOf(platform);
    int id = m.getResources().getIdentifier("brand" + idx, "drawable", m.getPackageName());
    if (id == 0) {
      TextView t = txt(platform.substring(0, 1), 19, WHITE);
      t.setGravity(C);
      t.setBackground(bg(INK, 11));
      return t;
    }
    ImageView v = new ImageView(m);
    v.setImageResource(id);
    v.setBackground(bg(idx == 0 ? 0xff171719 : 0xfff4f4f7, 11));
    v.setClipToOutline(true);
    if (idx == 0 || idx == 4 || idx == 5 || idx == 6) {
      int p = d(6);
      v.setPadding(p, p, p, p);
      v.setColorFilter(idx == 0 ? WHITE : INK);
    }
    return v;
  }

  void items() {
    list.removeAllViews();
    int i = 0;
    for (JSONObject o : sorted()) {
      i++;
      String platform = o.optString("platform", "Codex"),
          name = o.optString("name"),
          note = o.optString("note");
      if (!(name + " " + platform + " " + note)
          .toLowerCase(Locale.ROOT)
          .contains(query.trim().toLowerCase(Locale.ROOT))) continue;
      if (filter.equals("已置顶") && !o.optBoolean("pin")
          || filter.equals("低额度") && !low(o)
          || filter.equals("仅快照") && o.has("token")
          || filter.equals("可刷新") && !o.has("token")) continue;
      LinearLayout c = group(list);
      LinearLayout r = line();
      c.addView(r, W, A);
      r.setMinimumHeight(d(compact ? 57 : 68));
      r.setPadding(d(14), d(9), d(12), d(9));
      r.addView(brand(platform), d(40), d(40));
      space(r, 13, 0);
      LinearLayout info = col();
      grow(r, info);
      TextView title =
          text(info, m.privateMode ? "账号 " + i : note.isEmpty() ? name : note, 16, INK);
      medium(title);
      single(title);
      String sub = platform + " · " + o.optString("plan", "未知套餐").replace('_', ' ');
      if (!m.privateMode && !note.isEmpty()) sub = name;
      TextView subtitle = text(info, sub, 13, GRAY);
      single(subtitle);
      subtitle.setPadding(0, d(3), 0, 0);
      space(r, 7, 0);
      if (o.optBoolean("pin")) {
        r.addView(icon("pin", BLUE), d(15), d(15));
        space(r, 4, 0);
      }
      int val = Math.min(o.optInt("hourly", 101), o.optInt("weekly", 101));
      String status = val <= 100 ? val + "%" : o.has("token") ? "可刷新" : "快照";
      TextView badge = text(r, status, 11, val <= 20 ? RED : o.has("token") ? BLUE : GRAY);
      badge.setBackground(bg(val <= 20 ? 0xffffeeee : o.has("token") ? 0xffeff5ff : 0xfff1f1f1, 5));
      badge.setPadding(d(5), d(2), d(5), d(2));
      space(r, 5, 0);
      r.addView(icon("chevron", LIGHT), d(14), d(14));
      press(r, 0, 0, () -> detail(o));
    }
    if (list.getChildCount() == 0) {
      LinearLayout c = group(list);
      row(
          c,
          "person",
          m.rows.isEmpty() ? "还没有账号" : "没有匹配的账号",
          m.rows.isEmpty() ? "使用 ChatGPT 登录 或从 JSON 文件导入" : "清除搜索和筛选条件",
          () -> {
            if (m.rows.isEmpty()) add();
            else {
              filter = "全部";
              search(false);
            }
          });
    }
  }

  void detail(JSONObject o) {
    String id = o.optString("id");
    sheet(
        o.optString("platform", "Codex"),
        c -> {
          row(
              c,
              null,
              m.privateMode ? "已隐藏账号" : o.optString("name"),
              o.optString("plan", "未知套餐").replace('_', ' ')
                  + (o.optLong("time") > 0 ? " · " + date(o.optLong("time")) + " 更新" : ""),
              null);
          meter(c, o);
          if (!m.privateMode && o.has("detail"))
            row(c, "quota", "额度快照", o.optString("detail"), null);
          if (o.has("token"))
            row(
                c,
                "refresh",
                "刷新额度",
                o.has("renew") ? "支持登录续期" : "仅使用当前访问令牌",
                () -> {
                  dismiss();
                  m.refresh(id);
                });
          row(
              c,
              "pin",
              o.optBoolean("pin") ? "取消置顶" : "置顶账号",
              null,
              () -> {
                dismiss();
                m.change(id, "pin", !o.optBoolean("pin"));
              });
          row(
              c,
              "more",
              "管理账号",
              "修改备注或移除本机账号",
              () -> {
                dismiss();
                m.manage(o);
              });
        });
  }

  void services() {
    Bridge b = Bridge.live;
    tool("power", b == null ? "启动服务" : "管理服务", () -> Bridge.menu(m));
    hero(
        b == null ? "服务未启动" : "运行中",
        b == null ? "仅允许本机访问" : "127.0.0.1:" + b.server.getLocalPort(),
        "OpenAI 兼容",
        b == null ? 1 : 0,
        () -> Bridge.menu(m));
    LinearLayout c = group(body);
    row(
        c,
        "api",
        b == null ? "启动本机 API" : "管理本机 API",
        b == null ? "单账号或按会话轮询" : "复制地址、密钥或停止服务",
        () -> Bridge.menu(m));
    row(c, "code", "聊天接口", "POST /v1/chat/completions", null);
    row(c, "file", "模型列表", "GET /v1/models", null);
    c = group(body);
    if (b != null) {
      row(c, "api", "Astra 模型与工具自检", b.checkResult, () -> Probe.start(m, b));
      row(c, "code", "SVG 对照自检", b.svgResult, () -> Probe.start(m, b, true));
      row(
          c,
          "file",
          "复制最近一次拦截诊断",
          "仅含时间、错误码、模型、上游请求 ID 和计数，不含正文或密钥。",
          () -> {
            Protocol.Timing last = b.lastPolicyBlock;
            if (last == null) m.msg("本次服务还没有记录到上游内容拦截");
            else Bridge.copy(m, last.policyDiagnostic(), false);
          });
      row(c, "file", "模型来源", b.protocol.catalogStatus, null);
    }
    if (b != null) row(c, "time", "最近请求 · 点击刷新", b.summary(), () -> show(true));
    c = group(body);
    row(c, "shield", "访问控制", "地址与密钥固定，重启服务或切换账号都无需改客户端配置。仅分享给可信客户端。", null);
    if (b == null)
      row(
          c,
          "shield",
          "重置本机密钥",
          "下次启动生成新密钥，旧密钥失效",
          () ->
              new AlertDialog.Builder(m)
                  .setMessage("确定重置本机 API 密钥？")
                  .setPositiveButton(
                      "重置",
                      (a, i) -> {
                        if (Bridge.live != null) m.msg("请先停止服务");
                        else m.msg(Vault.resetRelayKey(m) ? "密钥已重置" : "密钥重置失败");
                      })
                  .setNegativeButton("取消", null)
                  .show());
    row(c, "time", "服务生命周期", "运行时使用前台服务。允许通知后可从通知栏停止。", null);
  }

  void privacy() {
    m.privateMode = !m.privateMode;
    prefs.edit().putBoolean("private", m.privateMode).apply();
    query = "";
    searching = false;
  }

  void toggle(LinearLayout parent, String title, String sub, boolean on, Runnable action) {
    LinearLayout r = row(parent, null, title, sub, null);
    space(r, 8, 0);
    FrameLayout track = new FrameLayout(m);
    track.setBackground(bg(on ? BLUE : 0xffdddddf, 20));
    r.addView(track, d(49), d(29));
    View knob = new View(m);
    knob.setBackground(bg(WHITE, 15));
    knob.setElevation(d(1));
    FrameLayout.LayoutParams k = fp(d(23), d(23), Gravity.LEFT | V);
    k.leftMargin = d(3);
    track.addView(knob, k);
    knob.setTranslationX(on ? d(20) : 0);
    r.setContentDescription(title + (on ? "，已开启" : "，已关闭"));
    press(
        r,
        0,
        0,
        () -> {
          r.setEnabled(false);
          action.run();
          track.setBackground(bg(!on ? BLUE : 0xffdddddf, 20));
          knob.animate()
              .translationX(on ? 0 : d(20))
              .setDuration(160)
              .withEndAction(
                  () -> {
                    if (page == 3 || page == 2) show(true);
                  })
              .start();
        });
  }

  void settings() {
    LinearLayout c = group(body);
    row(c, null, "自动刷新", interval() + " · 联网时在后台查询额度", () -> Schedule.settings(m));
    int limit = schedule.getInt("limit", 10);
    row(
        c,
        null,
        "低额度提醒",
        limit == 0
            ? "不提醒"
            : (interval().equals("已关闭") ? "启用自动刷新后，" : "") + "剩余不超过 " + limit + "% 时通知",
        () -> Schedule.settings(m));
    c = group(body);
    toggle(c, "隐私模式", "隐藏账号名称、邮箱和备注", m.privateMode, this::privacy);
    toggle(
        c,
        "主页显示额度",
        "优先展示置顶账号的剩余额度",
        showQuota,
        () -> {
          showQuota = !showQuota;
          prefs.edit().putBoolean("quota", showQuota).apply();
        });
    toggle(
        c,
        "紧凑布局",
        "减小列表行间距",
        compact,
        () -> {
          compact = !compact;
          prefs.edit().putBoolean("compact", compact).apply();
        });
    c = group(body);
    row(
        c,
        null,
        "支持的平台",
        Platforms.names.length + " 种账号来源",
        () ->
            sheet(
                "支持的平台",
                group -> {
                  for (String name : Platforms.names)
                    row(
                        group,
                        null,
                        name,
                        name.equals("Codex") ? "浏览器登录、额度查询和本机服务" : "仅支持离线快照",
                        null);
                }));
    row(
        c,
        null,
        "数据与隐私",
        "查看本机存储和网络请求说明",
        () ->
            sheet(
                "数据与隐私",
                group -> {
                  row(group, "shield", "加密存储", "账号与令牌保存在应用私有目录，卸载应用会清除数据。", null);
                  row(
                      group,
                      "api",
                      "联网服务",
                      "Codex 登录与续期访问 auth.openai.com，额度查询和本机 API 请求发往 chatgpt.com。",
                      null);
                  row(group, "file", "离线快照", "其他平台仅保存账号摘要，不保存访问令牌。", null);
                }));
    c = group(body);
    row(c, "tag", "Cockpit Pocket", "1.0 · Android 非官方移植版", null);
    row(
        c,
        "book",
        "上游项目",
        "jlcodes99 / cockpit-tools",
        () -> {
          try {
            m.startActivity(
                new Intent(
                    Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/jlcodes99/cockpit-tools")));
          } catch (Exception e) {
            m.msg("未找到浏览器");
          }
        });
  }

  Dialog dialog;

  interface Content {
    void build(LinearLayout c);
  }

  void dismiss() {
    if (dialog != null) dialog.dismiss();
  }

  void sheet(String title, Content content) {
    dismiss();
    Dialog dlg = new Dialog(m, android.R.style.Theme_Material_Light_Dialog_NoActionBar);
    dialog = dlg;
    Window w = dlg.getWindow();
    w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    w.setGravity(Gravity.BOTTOM);
    w.setBackgroundDrawable(new ColorDrawable(0));
    w.setDimAmount(.25f);
    LinearLayout outer = col();
    outer.setPadding(d(12), d(8), d(12), d(18));
    outer.setBackground(bg(BG, 24));
    View handle = new View(m);
    handle.setBackground(bg(0xffd2d2d5, 5));
    LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(d(38), d(4));
    hp.gravity = H;
    outer.addView(handle, hp);
    LinearLayout top = line();
    outer.addView(top, W, A);
    space(top, 13, 0);
    TextView t = txt(title, 21, INK);
    medium(t);
    grow(top, t);
    top.addView(action("close", "关闭", GRAY, 19, this::dismiss), d(48), d(48));
    ScrollView scroll =
        new ScrollView(m) {
          protected void onMeasure(int a, int b) {
            super.onMeasure(
                a,
                MeasureSpec.makeMeasureSpec((int) (root.getHeight() * .69), MeasureSpec.AT_MOST));
          }
        };
    outer.addView(scroll, W, A);
    LinearLayout inner = col();
    scroll.addView(inner, W, A);
    content.build(group(inner));
    dlg.setContentView(outer);
    dlg.setCanceledOnTouchOutside(true);
    dlg.show();
    w.setLayout(W, A);
    outer.setTranslationY(d(50));
    outer.animate().translationY(0).setDuration(210).start();
  }
}
