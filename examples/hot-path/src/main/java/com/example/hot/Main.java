package com.example.hot;

/**
 * A CPU-bound program for profile-guided reports: record a JFR profile while it runs, pass it to
 * Ristretto with --profile, and the "Critical methods" page ranks methods by measured CPU time.
 */
public class Main {
  public static void main(String[] args) {
    int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 400;
    long checksum = 0;
    for (int r = 0; r < rounds; r++) {
      checksum += Sieve.countPrimes(200_000);
      checksum += Matrix.multiplyTrace(120, r);
      checksum += Text.vowels(Text.repeat("ristretto", 2_000));
    }
    System.out.println("checksum " + checksum);
  }
}
