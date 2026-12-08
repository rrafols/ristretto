package io.github.rrafols.ristretto.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleFunction;

/**
 * Inline SVG charts, generated when the report is written: no script library, no network, and
 * they work from {@code file://}. Colors come from CSS variables ({@code --viz-*} in style.css), so
 * light and dark mode are handled by the stylesheet. Every mark carries {@code data-tip} for the
 * hover/focus tooltip in app.js, and every chart sits next to a table with the same numbers.
 *
 * <p>Conventions shared by all charts: gray is the original program (or "before"), blue the
 * optimized one ("after"), red an increase. Bars are at most 16px thick with 4px rounded data
 * ends; gridlines and axes are solid hairlines.
 */
final class Charts {
  private static final int WIDTH = 720;
  private static final int ROW = 28;
  private static final int BAR = 16;
  private static final int AXIS = 26;
  private static final int PAD_RIGHT = 84;

  private Charts() {}

  // ------------------------------------------------------------------ waterfall

  /**
   * One row of a waterfall or bar chart: a bar from {@code from} to {@code to}.
   *
   * @param css {@code total}, {@code save}, {@code grow} or {@code accent}
   * @param value the label printed at the bar's end
   */
  record Bar(String label, double from, double to, String css, String value, String tip) {}

  /** Horizontal waterfall: totals start at zero, steps float between running totals. */
  static String waterfall(List<Bar> rows, String title, DoubleFunction<String> axisFormat) {
    double max = 0;
    for (Bar b : rows) {
      max = Math.max(max, Math.max(b.from(), b.to()));
    }
    Frame f = new Frame(rows.stream().map(Bar::label).toList(), max, title, axisFormat);
    StringBuilder svg = f.open();
    f.grid(svg);
    for (int i = 0; i < rows.size(); i++) {
      Bar b = rows.get(i);
      double lo = Math.min(b.from(), b.to());
      double hi = Math.max(b.from(), b.to());
      double y = f.rowTop(i) + (ROW - BAR) / 2.0;
      if (i > 0) {
        // Connector from the previous row's running total.
        Bar prev = rows.get(i - 1);
        double x = f.x(prev.to());
        svg.append(line(x, f.rowTop(i) - (ROW - BAR) / 2.0, x, y, "viz-grid"));
      }
      boolean anchored = b.from() == 0;
      svg.append(mark(b.tip(), barPath(f.x(lo), y, Math.max(1, f.x(hi) - f.x(lo)), BAR, anchored), "viz-" + b.css()));
      svg.append(text(f.x(hi) + 6, y + BAR / 2.0 + 4, b.value(), "viz-value", "start"));
    }
    f.axis(svg);
    return f.close(svg);
  }

  /** Ranked horizontal bars from zero, one hue. */
  static String bars(List<Bar> rows, String title, DoubleFunction<String> axisFormat) {
    double max = 0;
    for (Bar b : rows) {
      max = Math.max(max, b.to());
    }
    Frame f = new Frame(rows.stream().map(Bar::label).toList(), max, title, axisFormat);
    StringBuilder svg = f.open();
    f.grid(svg);
    for (int i = 0; i < rows.size(); i++) {
      Bar b = rows.get(i);
      double y = f.rowTop(i) + (ROW - BAR) / 2.0;
      double w = Math.max(1, f.x(b.to()) - f.x(0));
      svg.append(mark(b.tip(), barPath(f.x(0), y, w, BAR, true), "viz-" + b.css()));
      svg.append(text(f.x(b.to()) + 6, y + BAR / 2.0 + 4, b.value(), "viz-value", "start"));
    }
    f.axis(svg);
    return f.close(svg);
  }

  // ------------------------------------------------------------------- dumbbell

  /** One row of a dumbbell chart: a value before and after. */
  record Pair(String label, double before, double after, String tip) {}

  /** Before → after per row: a gray dot, a blue dot, and a hairline between them. */
  static String dumbbell(List<Pair> rows, String title, DoubleFunction<String> axisFormat) {
    double max = 0;
    for (Pair p : rows) {
      max = Math.max(max, Math.max(p.before(), p.after()));
    }
    Frame f = new Frame(rows.stream().map(Pair::label).toList(), max, title, axisFormat);
    StringBuilder svg = f.open();
    f.grid(svg);
    for (int i = 0; i < rows.size(); i++) {
      Pair p = rows.get(i);
      double cy = f.rowTop(i) + ROW / 2.0;
      String css = p.after() > p.before() ? "viz-grow" : "viz-accent";
      svg.append("<g class=\"viz-mark\" tabindex=\"0\" data-tip=\"").append(esc(p.tip()))
          .append("\" aria-label=\"").append(esc(p.tip())).append("\">");
      svg.append("<rect x=\"").append(n(f.x(0))).append("\" y=\"").append(n(cy - ROW / 2.0))
          .append("\" width=\"").append(n(f.plotWidth())).append("\" height=\"").append(ROW)
          .append("\" class=\"viz-hit\"/>");
      svg.append(line(f.x(p.before()), cy, f.x(p.after()), cy, "viz-link"));
      svg.append(dot(f.x(p.before()), cy, "viz-total"));
      svg.append(dot(f.x(p.after()), cy, css));
      svg.append("</g>");
    }
    f.axis(svg);
    return f.close(svg);
  }

  // ---------------------------------------------------------------------- strip

  /** One row of a strip plot: one dot per observation and a median tick. */
  record StripRow(String label, String css, List<Double> values, double median, String medianLabel, List<String> tips) {}

  /** Each run as a dot on a shared axis that starts at zero, with the median marked. */
  static String strip(List<StripRow> rows, String title, DoubleFunction<String> axisFormat) {
    double max = 0;
    for (StripRow r : rows) {
      for (double v : r.values()) {
        max = Math.max(max, v);
      }
    }
    Frame f = new Frame(rows.stream().map(StripRow::label).toList(), max, title, axisFormat);
    f.rowHeight = 40;
    StringBuilder svg = f.open();
    f.grid(svg);
    for (int i = 0; i < rows.size(); i++) {
      StripRow r = rows.get(i);
      double cy = f.rowTop(i) + f.rowHeight / 2.0;
      double mx = f.x(r.median());
      svg.append(line(mx, cy - 12, mx, cy + 12, "viz-median"));
      for (int k = 0; k < r.values().size(); k++) {
        String tip = r.tips().get(k);
        svg.append("<g class=\"viz-mark\" tabindex=\"0\" data-tip=\"").append(esc(tip))
            .append("\" aria-label=\"").append(esc(tip)).append("\">")
            .append("<circle cx=\"").append(n(f.x(r.values().get(k)))).append("\" cy=\"").append(n(cy))
            .append("\" r=\"12\" class=\"viz-hit\"/>")
            .append(dot(f.x(r.values().get(k)), cy, "viz-" + r.css()))
            .append("</g>");
      }
      svg.append(text(Math.min(mx + 8, WIDTH - 4), cy - 10, r.medianLabel(), "viz-value", "start"));
    }
    f.axis(svg);
    return f.close(svg);
  }

  // ------------------------------------------------------------------- timeline

  /**
   * A compilation on the timeline.
   *
   * @param kind {@code c1}, {@code c2} or {@code fail}
   */
  record Mark(int row, double x, String kind, boolean osr, String tip) {}

  /** One small multiple; {@code notes} are printed on empty rows (e.g. "inlined by Ristretto"). */
  record Panel(String title, List<Mark> marks, java.util.Map<Integer, String> notes) {}

  /**
   * Small multiples sharing one time axis: one panel per version, one row per method, one mark
   * per compilation. Tier is an ordinal ramp (C1 light, C2 dark); OSR compilations are diamonds;
   * failures are crosses in the status red.
   */
  static String timeline(List<String> labels, List<Panel> panels, double maxX, String title) {
    StringBuilder all = new StringBuilder();
    for (Panel p : panels) {
      Frame f = new Frame(labels, maxX, title + ": " + p.title(), v -> String.format(Locale.ROOT, "%.0f ms", v));
      f.rowHeight = 22;
      StringBuilder svg = f.open();
      svg.append(text(0, 14, p.title(), "viz-title", "start"));
      f.grid(svg);
      p.notes().forEach((row, note) -> svg.append(
          text(f.x(0) + 8, f.rowTop(row) + f.rowHeight / 2.0 + 4, note, "viz-tick", "start")));
      for (Mark m : p.marks()) {
        double cx = f.x(m.x());
        double cy = f.rowTop(m.row()) + f.rowHeight / 2.0;
        svg.append("<g class=\"viz-mark\" tabindex=\"0\" data-tip=\"").append(esc(m.tip()))
            .append("\" aria-label=\"").append(esc(m.tip())).append("\">")
            .append("<circle cx=\"").append(n(cx)).append("\" cy=\"").append(n(cy)).append("\" r=\"11\" class=\"viz-hit\"/>");
        if (m.kind().equals("fail")) {
          svg.append("<path d=\"M").append(n(cx - 5)).append(' ').append(n(cy - 5)).append("L").append(n(cx + 5)).append(' ')
              .append(n(cy + 5)).append("M").append(n(cx - 5)).append(' ').append(n(cy + 5)).append("L").append(n(cx + 5))
              .append(' ').append(n(cy - 5)).append("\" class=\"viz-fail\"/>");
        } else if (m.osr()) {
          svg.append("<path d=\"M").append(n(cx)).append(' ').append(n(cy - 6)).append("L").append(n(cx + 6)).append(' ')
              .append(n(cy)).append("L").append(n(cx)).append(' ').append(n(cy + 6)).append("L").append(n(cx - 6)).append(' ')
              .append(n(cy)).append("Z\" class=\"viz-dot viz-").append(m.kind()).append("\"/>");
        } else {
          svg.append(dot(cx, cy, "viz-" + m.kind()));
        }
        svg.append("</g>");
      }
      f.axis(svg);
      all.append(f.close(svg));
    }
    return all.toString();
  }

  // ---------------------------------------------------------------------- frame

  /** Layout shared by the row-based charts: labels on the left, plot, x axis at the bottom. */
  private static final class Frame {
    final List<String> labels;
    final double max;
    final String title;
    final DoubleFunction<String> axisFormat;
    final int labelWidth;
    int rowHeight = ROW;
    final int top = 20;
    double[] ticks;

    Frame(List<String> labels, double max, String title, DoubleFunction<String> axisFormat) {
      this.labels = labels;
      this.title = title;
      this.axisFormat = axisFormat;
      int longest = labels.stream().mapToInt(String::length).max().orElse(4);
      this.labelWidth = Math.min(240, Math.max(60, longest * 7 + 12));
      this.ticks = axisFormat == BYTES ? byteTicks(max) : ticks(max);
      this.max = ticks[ticks.length - 1];
    }

    double plotWidth() {
      return WIDTH - labelWidth - PAD_RIGHT;
    }

    double x(double v) {
      return labelWidth + (max <= 0 ? 0 : v / max * plotWidth());
    }

    double rowTop(int i) {
      return top + i * (double) rowHeight;
    }

    int height() {
      return top + labels.size() * rowHeight + AXIS;
    }

    StringBuilder open() {
      StringBuilder svg = new StringBuilder();
      svg.append("<svg class=\"viz\" viewBox=\"0 0 ").append(WIDTH).append(' ').append(height())
          .append("\" role=\"img\" aria-label=\"").append(esc(title)).append("\">");
      svg.append("<title>").append(esc(title)).append("</title>");
      for (int i = 0; i < labels.size(); i++) {
        String label = labels.get(i);
        int maxChars = (labelWidth - 12) / 7;
        String shown = label.length() > maxChars ? "…" + label.substring(label.length() - maxChars + 1) : label;
        svg.append(text(labelWidth - 10, rowTop(i) + rowHeight / 2.0 + 4, shown, "viz-label", "end"));
      }
      return svg;
    }

    void grid(StringBuilder svg) {
      double bottom = rowTop(labels.size());
      for (double t : ticks) {
        svg.append(line(x(t), top - 4, x(t), bottom, t == 0 ? "viz-axis" : "viz-grid"));
      }
    }

    void axis(StringBuilder svg) {
      double bottom = rowTop(labels.size());
      for (double t : ticks) {
        svg.append(text(x(t), bottom + 16, axisFormat.apply(t), "viz-tick", t == 0 ? "start" : "middle"));
      }
    }

    String close(StringBuilder svg) {
      return svg.append("</svg>").toString();
    }
  }

  /** Axis format for byte counts; its ticks fall on round KB or MB values. */
  static final DoubleFunction<String> BYTES = v -> Fmt.bytes(Math.round(v));

  static double[] byteTicks(double max) {
    double unit = max >= 2 * 1024 * 1024 ? 1024 * 1024 : max >= 2 * 1024 ? 1024 : 1;
    double[] t = ticks(max / unit);
    for (int i = 0; i < t.length; i++) {
      t[i] *= unit;
    }
    return t;
  }

  /** Round tick values from zero to at least {@code max}, about four steps. */
  static double[] ticks(double max) {
    if (max <= 0) {
      return new double[] {0, 1};
    }
    double raw = max / 4;
    double mag = Math.pow(10, Math.floor(Math.log10(raw)));
    double step = mag;
    for (double m : new double[] {1, 2, 2.5, 5, 10}) {
      if (m * mag >= raw) {
        step = m * mag;
        break;
      }
    }
    int count = (int) Math.ceil(max / step - 1e-9);
    double[] t = new double[count + 1];
    for (int i = 0; i <= count; i++) {
      t[i] = i * step;
    }
    return t;
  }

  // --------------------------------------------------------------------- shapes

  /** A bar; when {@code anchored} the left end sits on the baseline and stays square. */
  private static String barPath(double x, double y, double w, double h, boolean anchored) {
    double r = Math.min(4, w / 2);
    if (anchored) {
      return "M" + n(x) + " " + n(y) + "H" + n(x + w - r) + "Q" + n(x + w) + " " + n(y) + " " + n(x + w) + " " + n(y + r)
          + "V" + n(y + h - r) + "Q" + n(x + w) + " " + n(y + h) + " " + n(x + w - r) + " " + n(y + h)
          + "H" + n(x) + "Z";
    }
    return "M" + n(x + r) + " " + n(y) + "H" + n(x + w - r) + "Q" + n(x + w) + " " + n(y) + " " + n(x + w) + " " + n(y + r)
        + "V" + n(y + h - r) + "Q" + n(x + w) + " " + n(y + h) + " " + n(x + w - r) + " " + n(y + h)
        + "H" + n(x + r) + "Q" + n(x) + " " + n(y + h) + " " + n(x) + " " + n(y + h - r)
        + "V" + n(y + r) + "Q" + n(x) + " " + n(y) + " " + n(x + r) + " " + n(y) + "Z";
  }

  private static String mark(String tip, String path, String css) {
    return "<g class=\"viz-mark\" tabindex=\"0\" data-tip=\"" + esc(tip) + "\" aria-label=\"" + esc(tip) + "\">"
        + "<path d=\"" + path + "\" class=\"" + css + "\"/></g>";
  }

  private static String dot(double cx, double cy, String css) {
    return "<circle cx=\"" + n(cx) + "\" cy=\"" + n(cy) + "\" r=\"5\" class=\"viz-dot " + css + "\"/>";
  }

  private static String line(double x1, double y1, double x2, double y2, String css) {
    return "<line x1=\"" + n(x1) + "\" y1=\"" + n(y1) + "\" x2=\"" + n(x2) + "\" y2=\"" + n(y2) + "\" class=\"" + css + "\"/>";
  }

  private static String text(double x, double y, String s, String css, String anchor) {
    return "<text x=\"" + n(x) + "\" y=\"" + n(y) + "\" class=\"" + css + "\" text-anchor=\"" + anchor + "\">"
        + esc(s) + "</text>";
  }

  private static String n(double v) {
    return String.format(Locale.ROOT, "%.1f", v);
  }

  static String esc(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder b = new StringBuilder(s.length());
    for (char c : s.toCharArray()) {
      switch (c) {
        case '&' -> b.append("&amp;");
        case '<' -> b.append("&lt;");
        case '>' -> b.append("&gt;");
        case '"' -> b.append("&quot;");
        case '\'' -> b.append("&#39;");
        default -> b.append(c);
      }
    }
    return b.toString();
  }

  /** Legend entries rendered as HTML next to a chart. */
  record LegendItem(String css, String shape, String label) {}

  static String legend(List<LegendItem> items) {
    List<String> parts = new ArrayList<>();
    for (LegendItem i : items) {
      String swatch = switch (i.shape()) {
        case "line" -> "<svg width=\"16\" height=\"10\" aria-hidden=\"true\"><line x1=\"0\" y1=\"5\" x2=\"16\" y2=\"5\" class=\"" + i.css() + "\"/></svg>";
        case "diamond" -> "<svg width=\"12\" height=\"12\" aria-hidden=\"true\"><path d=\"M6 0L12 6L6 12L0 6Z\" class=\"viz-dot " + i.css() + "\"/></svg>";
        case "cross" -> "<svg width=\"12\" height=\"12\" aria-hidden=\"true\"><path d=\"M1 1L11 11M1 11L11 1\" class=\"viz-fail\"/></svg>";
        case "bar" -> "<svg width=\"14\" height=\"10\" aria-hidden=\"true\"><rect width=\"14\" height=\"10\" rx=\"2\" class=\"" + i.css() + "\"/></svg>";
        default -> "<svg width=\"12\" height=\"12\" aria-hidden=\"true\"><circle cx=\"6\" cy=\"6\" r=\"5\" class=\"viz-dot " + i.css() + "\"/></svg>";
      };
      parts.add("<span class=\"viz-key\">" + swatch + esc(i.label()) + "</span>");
    }
    return "<div class=\"viz-legend\">" + String.join("", parts) + "</div>";
  }
}
