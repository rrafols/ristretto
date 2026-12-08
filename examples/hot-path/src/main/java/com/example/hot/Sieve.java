package com.example.hot;

final class Sieve {
  private Sieve() {}

  static int countPrimes(int limit) {
    boolean[] composite = new boolean[limit + 1];
    int count = 0;
    for (int i = 2; i <= limit; i++) {
      if (!isComposite(composite, i)) {
        count++;
        for (long j = (long) i * i; j <= limit; j += i) {
          mark(composite, (int) j);
        }
      }
    }
    return count;
  }

  // Tiny helpers: inlined by Ristretto, so the hot loop has no calls left.
  private static boolean isComposite(boolean[] table, int i) {
    return table[i];
  }

  private static void mark(boolean[] table, int i) {
    table[i] = true;
  }
}
