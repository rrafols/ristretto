package io.github.rrafols.ristretto.report;

import java.util.Locale;

/** Number formatting for the report. */
public final class Fmt {
  private Fmt() {}

  public static String bytes(long b) {
    if (b < 1024) {
      return b + " B";
    }
    if (b < 1024 * 1024) {
      return String.format(Locale.ROOT, "%.1f KB", b / 1024.0);
    }
    return String.format(Locale.ROOT, "%.2f MB", b / (1024.0 * 1024.0));
  }

  /** Relative change, e.g. {@code −42.0%}. */
  public static String change(long before, long after) {
    if (before == 0) {
      return after == 0 ? "0%" : "new";
    }
    double pct = (after - before) * 100.0 / before;
    if (Math.abs(pct) < 0.05) {
      return "0%";
    }
    return (pct < 0 ? "−" : "+") + String.format(Locale.ROOT, "%.1f%%", Math.abs(pct));
  }

  public static String changeCss(long before, long after) {
    return after < before ? "good" : after > before ? "bad" : "neutral";
  }

  public static int pct(long part, long total) {
    return total <= 0 ? 0 : (int) Math.round(part * 100.0 / total);
  }

  public static String millis(long ms) {
    if (ms < 1000) {
      return ms + " ms";
    }
    return String.format(Locale.ROOT, "%.2f s", ms / 1000.0);
  }

  public static String count(long n) {
    return String.format(Locale.ROOT, "%,d", n);
  }
}
