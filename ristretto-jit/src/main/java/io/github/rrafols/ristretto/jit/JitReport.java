package io.github.rrafols.ristretto.jit;

import java.util.ArrayList;
import java.util.List;

/**
 * The original and optimized program compared at runtime, on one or more Java runtimes.
 *
 * @param mainClass the workload's main class (original name)
 */
public record JitReport(String mainClass, Workload workload, List<RuntimeComparison> runtimes) {

  /** Wall-clock times of the timed runs, in milliseconds. */
  public record Timing(List<Long> millis) {
    public long median() {
      List<Long> sorted = new ArrayList<>(millis);
      sorted.sort(null);
      int n = sorted.size();
      return n == 0 ? 0 : n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    public long min() {
      return millis.stream().mapToLong(Long::longValue).min().orElse(0);
    }

    public long max() {
      return millis.stream().mapToLong(Long::longValue).max().orElse(0);
    }

    /** (max − min) / median: how much the runs disagree. */
    public double spread() {
      long median = median();
      return median == 0 ? 0 : (max() - min()) / (double) median;
    }
  }

  /** One version of the program on one runtime. */
  public record SideSummary(
      Timing timing,
      int exitCode,
      int compilations,
      int c1,
      int c2,
      int osr,
      int failed,
      double compileMillis,
      long codeInstalled,
      int deopts,
      int programMethodsInC2,
      long samples,
      String recording) {}

  /**
   * What the JIT did with one program method in one run.
   *
   * @param level highest tier reached: 0 interpreted only, 1–3 C1, 4 C2
   * @param osrOnly every compilation at that tier was an on-stack replacement
   * @param firstC2Millis time since JVM start of the first C2 compilation, or -1
   * @param c2CodeSize machine code size of the last C2 compilation, or 0
   */
  public record MethodTier(
      int level,
      boolean osrOnly,
      long firstC2Millis,
      long c2CodeSize,
      int compilations,
      List<String> failures,
      int deopts,
      long selfSamples,
      long totalSamples) {

    public static final MethodTier NONE = new MethodTier(0, false, -1, 0, 0, List.of(), 0, 0, 0);
  }

  /**
   * A program method in both runs.
   *
   * @param optimized {@code null} if the method is not in the optimized program
   * @param note what Ristretto did to it, if relevant
   */
  public record MethodComparison(String method, MethodTier original, MethodTier optimized, String note) {}

  /**
   * For a method Ristretto inlined: did HotSpot inline it anyway in the original program?
   *
   * @param verdict {@code already}, {@code refused}, {@code partly}, {@code c1-only} or {@code cold}
   */
  public record InlineVerdict(String callee, String verdict, String text, List<String> evidence) {}

  /**
   * Something worth knowing about the runtime behavior.
   *
   * @param severity {@code high}, {@code medium}, {@code low} or {@code info}
   * @param method original id of the method involved, or {@code null}
   */
  public record Finding(String severity, String code, String title, String detail, String method) {}

  /** A compilation of a program method, for the timeline. */
  public record CompileMark(
      String method, long startMillis, int level, boolean osr, boolean succeeded, double durationMillis,
      long codeSize, String failure) {}

  /**
   * Both versions on one runtime.
   *
   * @param timingChange relative change of the median wall-clock time (0.1 = 10% slower)
   * @param withinNoise the change is smaller than the variation between runs
   * @param problem why the comparison is incomplete, or {@code null}
   * @param machineCode machine code of the busiest methods, or {@code null} if not captured
   */
  public record RuntimeComparison(
      JavaRuntime runtime,
      JitRecording.Environment environment,
      SideSummary original,
      SideSummary optimized,
      boolean outputsMatch,
      double timingChange,
      boolean withinNoise,
      List<Finding> findings,
      List<MethodComparison> methods,
      List<InlineVerdict> inlining,
      List<CompileMark> originalTimeline,
      List<CompileMark> optimizedTimeline,
      String problem,
      MachineCode machineCode) {

    public RuntimeComparison(JavaRuntime runtime, JitRecording.Environment environment,
        SideSummary original, SideSummary optimized, boolean outputsMatch, double timingChange,
        boolean withinNoise, List<Finding> findings, List<MethodComparison> methods,
        List<InlineVerdict> inlining, List<CompileMark> originalTimeline,
        List<CompileMark> optimizedTimeline, String problem) {
      this(runtime, environment, original, optimized, outputsMatch, timingChange, withinNoise,
          findings, methods, inlining, originalTimeline, optimizedTimeline, problem, null);
    }

    /** The runs used {@code -Xcomp}: timings measure compiling, not running. */
    public boolean forcedCompilation() {
      return environment != null && environment.forcedCompilation();
    }

    public RuntimeComparison withMachineCode(MachineCode code) {
      return new RuntimeComparison(runtime, environment, original, optimized, outputsMatch,
          timingChange, withinNoise, findings, methods, inlining, originalTimeline,
          optimizedTimeline, problem, code);
    }
  }
}
