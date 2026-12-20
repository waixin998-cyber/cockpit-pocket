package io.cockpit.pocket;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small monochrome glyphs. All coordinates use a 24-unit grid. */
final class Glyph extends View {
  final String key;
  final int color;
  final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  final Path path = new Path();

  Glyph(Context c, String key, int color) {
    super(c);
    this.key = key;
    this.color = color;
    p.setStrokeCap(Paint.Cap.ROUND);
    p.setStrokeJoin(Paint.Join.ROUND);
  }

  void stroke(Canvas g, float... pts) {
    path.reset();
    path.moveTo(pts[0], pts[1]);
    for (int i = 2; i < pts.length; i += 2) path.lineTo(pts[i], pts[i + 1]);
    g.drawPath(path, p);
  }

  void dot(Canvas g, float x, float y, float r) {
    p.setStyle(Paint.Style.FILL);
    g.drawCircle(x, y, r, p);
    p.setStyle(Paint.Style.STROKE);
  }

  protected void onDraw(Canvas g) {
    super.onDraw(g);
    float s = Math.min(getWidth(), getHeight()) / 24f;
    g.translate((getWidth() - 24 * s) / 2, (getHeight() - 24 * s) / 2);
    g.scale(s, s);
    p.setColor(color);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(1.85f);
    switch (key) {
      case "home":
        path.reset();
        path.moveTo(2.4f, 10);
        path.quadTo(2, 9, 3.5f, 7.7f);
        path.lineTo(10.4f, 2);
        path.quadTo(12, 0.6f, 13.6f, 2);
        path.lineTo(20.5f, 7.7f);
        path.quadTo(22, 9, 21.6f, 10);
        path.lineTo(21.6f, 19);
        path.quadTo(21.6f, 22, 19, 22);
        path.lineTo(14.6f, 22);
        path.lineTo(14.6f, 16);
        path.cubicTo(14.6f, 12.5f, 9.4f, 12.5f, 9.4f, 16);
        path.lineTo(9.4f, 22);
        path.lineTo(5, 22);
        path.quadTo(2.4f, 22, 2.4f, 19);
        path.close();
        p.setStyle(Paint.Style.FILL);
        g.drawPath(path, p);
        break;
      case "people":
        dot(g, 10, 7, 5);
        p.setStyle(Paint.Style.FILL);
        g.drawRoundRect(1, 13, 19, 22, 5, 5, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        g.drawArc(11, 4, 21, 12, -54, 112, false, p);
        g.drawArc(11, 14, 22, 21, -60, 107, false, p);
        break;
      case "grid":
        p.setStyle(Paint.Style.FILL);
        for (int x : new int[] {2, 13})
          for (int y : new int[] {2, 13}) g.drawRoundRect(x, y, x + 9, y + 9, 3, 3, p);
        break;
      case "gear":
        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        for (int i = 0; i < 6; i++) {
          double a = Math.PI * i / 3;
          float x = 12 + (float) Math.sin(a) * 11.5f, y = 12 + (float) Math.cos(a) * 11.5f;
          if (i == 0) path.moveTo(x, y);
          else path.lineTo(x, y);
        }
        path.close();
        path.addCircle(12, 12, 5.5f, Path.Direction.CW);
        p.setStyle(Paint.Style.FILL);
        g.drawPath(path, p);
        g.drawCircle(12, 12, 3.4f, p);
        break;
      case "power":
        g.drawArc(2, 2, 22, 22, -55, 290, false, p);
        stroke(g, 12, 1, 12, 12);
        break;
      case "check":
        p.setStrokeWidth(2.45f);
        g.drawCircle(12, 12, 10.5f, p);
        stroke(g, 6.7f, 12.7f, 10.2f, 16.2f, 17.6f, 8.7f);
        break;
      case "warn":
        g.drawCircle(12, 12, 10.5f, p);
        stroke(g, 12, 6, 12, 13);
        dot(g, 12, 17, 1.25f);
        break;
      case "chevron":
        p.setStrokeWidth(1.8f);
        stroke(g, 9, 4, 17, 12, 9, 20);
        break;
      case "search":
        g.drawCircle(10, 10, 7.5f, p);
        stroke(g, 15.5f, 15.5f, 22, 22);
        break;
      case "filter":
        stroke(g, 5, 3, 5, 21);
        stroke(g, 2, 18, 5, 21, 8, 18);
        stroke(g, 10, 5, 22, 5);
        stroke(g, 10, 12, 19, 12);
        stroke(g, 10, 19, 22, 19);
        break;
      case "more":
        g.drawCircle(12, 12, 10.4f, p);
        for (int x : new int[] {7, 12, 17}) dot(g, x, 12, 1.15f);
        break;
      case "add":
        p.setStrokeWidth(1.6f);
        stroke(g, 4, 12, 20, 12);
        stroke(g, 12, 4, 12, 20);
        break;
      case "close":
        stroke(g, 5, 5, 19, 19);
        stroke(g, 19, 5, 5, 19);
        break;
      case "tag":
        stroke(g, 3, 4, 12, 3, 22, 13, 13, 22, 3, 12, 3, 4);
        g.drawCircle(8, 8, 1.6f, p);
        break;
      case "person":
        g.drawCircle(12, 7, 4.4f, p);
        g.drawRoundRect(3, 14, 21, 22, 4, 4, p);
        break;
      case "quota":
        g.drawRoundRect(3, 3, 21, 21, 4, 4, p);
        stroke(g, 8, 16, 8, 13);
        stroke(g, 12, 16, 12, 7);
        stroke(g, 16, 16, 16, 10);
        break;
      case "refresh":
        g.drawArc(3, 3, 21, 21, -45, 140, false, p);
        g.drawArc(3, 3, 21, 21, 135, 140, false, p);
        stroke(g, 15, 6, 20, 6, 20, 1);
        stroke(g, 4, 23, 4, 18, 9, 18);
        break;
      case "time":
        g.drawCircle(12, 12, 9.8f, p);
        stroke(g, 12, 6, 12, 12, 16, 14);
        break;
      case "shield":
        path.reset();
        path.moveTo(12, 2);
        path.lineTo(21, 5);
        path.quadTo(22, 19, 12, 22);
        path.quadTo(2, 19, 3, 5);
        path.close();
        g.drawPath(path, p);
        stroke(g, 8, 12, 11, 15, 16, 9);
        break;
      case "api":
        g.drawRoundRect(2, 3, 22, 10, 2, 2, p);
        g.drawRoundRect(2, 14, 22, 21, 2, 2, p);
        dot(g, 6, 6.5f, 1.1f);
        dot(g, 6, 17.5f, 1.1f);
        break;
      case "file":
        g.drawRoundRect(4, 2, 20, 22, 2, 2, p);
        stroke(g, 8, 7, 16, 7);
        stroke(g, 8, 12, 16, 12);
        stroke(g, 8, 17, 13, 17);
        break;
      case "import":
        stroke(g, 12, 2, 12, 16);
        stroke(g, 7, 11, 12, 16, 17, 11);
        stroke(g, 7, 6, 3, 6, 3, 21, 21, 21, 21, 6, 17, 6);
        break;
      case "login":
        stroke(g, 13, 3, 21, 3, 21, 21, 13, 21);
        stroke(g, 2, 12, 15, 12);
        stroke(g, 10, 7, 15, 12, 10, 17);
        break;
      case "book":
        stroke(
            g, 12, 6, 8, 4, 2, 4, 2, 19, 8, 19, 12, 21, 16, 19, 22, 19, 22, 4, 16, 4, 12, 6, 12,
            21);
        break;
      case "pin":
        stroke(g, 8, 3, 16, 3, 16, 10, 20, 15, 4, 15, 8, 10, 8, 3);
        stroke(g, 12, 15, 12, 22);
        break;
      case "code":
        stroke(g, 8, 6, 2, 12, 8, 18);
        stroke(g, 16, 6, 22, 12, 16, 18);
        break;
      default:
        g.drawCircle(12, 12, 10, p);
        dot(g, 12, 7, 1.2f);
        stroke(g, 12, 11, 12, 17);
    }
  }
}
