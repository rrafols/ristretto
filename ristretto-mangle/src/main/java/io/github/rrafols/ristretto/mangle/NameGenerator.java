package io.github.rrafols.ristretto.mangle;

import java.util.Set;
import java.util.function.Predicate;

/** Generates short names: a, b, ..., z, aa, ab, ... skipping reserved ones. */
public final class NameGenerator {
  /** Names that cannot be files on Windows. */
  private static final Set<String> FORBIDDEN = Set.of("con", "prn", "aux", "nul");

  private final Predicate<String> reserved;
  private int index;

  public NameGenerator(Predicate<String> reserved) {
    this.reserved = reserved;
  }

  public String next() {
    while (true) {
      String n = name(index++);
      if (!FORBIDDEN.contains(n) && !reserved.test(n)) {
        return n;
      }
    }
  }

  /** The i-th name in the sequence (bijective base 26). */
  public static String name(int i) {
    StringBuilder sb = new StringBuilder();
    int n = i + 1;
    while (n > 0) {
      n--;
      sb.append((char) ('a' + n % 26));
      n /= 26;
    }
    return sb.reverse().toString();
  }
}
