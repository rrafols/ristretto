package stress.util;

public final class MathUtil {
  private MathUtil() {}

  public static int sum(int... xs) {
    int s = 0;
    for (int x : xs) {
      s += x;
    }
    return s;
  }

  public static int clamp(int v, int lo, int hi) {
    return v < lo ? lo : v > hi ? hi : v;
  }

  public static long fib(int n) {
    long a = 0;
    long b = 1;
    for (int i = 0; i < n; i++) {
      long t = a + b;
      a = b;
      b = t;
    }
    return a;
  }

  public static void requirePositive(int v) {
    if (v <= 0) {
      throw new IllegalArgumentException("not positive: " + v);
    }
  }

  public static int hash(String s) {
    int h = 0;
    for (int i = 0; i < s.length(); i++) {
      h = 31 * h + s.charAt(i);
      h ^= h >>> 7;
    }
    return h;
  }
}
