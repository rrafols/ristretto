package io.github.rrafols.ristretto.jit;

import java.time.Duration;
import java.util.List;

/**
 * How to exercise the program: a main class with arguments, run several times.
 *
 * @param args program arguments
 * @param jvmArgs extra JVM options, the same for both versions (e.g. {@code -Xmx1g})
 * @param runs timed runs of each version
 * @param timeout limit for one run
 * @param asmMethods how many of the busiest methods to capture machine code for (0: none)
 */
public record Workload(List<String> args, List<String> jvmArgs, int runs, Duration timeout, int asmMethods) {
  public Workload(List<String> args, List<String> jvmArgs, int runs, Duration timeout) {
    this(args, jvmArgs, runs, timeout, 0);
  }

  public Workload {
    args = List.copyOf(args);
    jvmArgs = List.copyOf(jvmArgs);
    if (runs < 1) {
      throw new IllegalArgumentException("runs must be at least 1");
    }
  }

  public static Workload of(List<String> args) {
    return new Workload(args, List.of(), 5, Duration.ofMinutes(2));
  }
}
