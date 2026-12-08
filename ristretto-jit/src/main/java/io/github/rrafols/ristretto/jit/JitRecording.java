package io.github.rrafols.ristretto.jit;

import java.util.List;
import java.util.Map;

/**
 * What the JIT did during one run, read from a JFR recording. Program methods are identified by
 * their <em>original</em> ids; other methods (JDK, libraries) by their own.
 *
 * @param compilations every compilation, in order
 * @param inlinings inlining decisions where the caller or the callee is a program method
 * @param deopts every deoptimization
 * @param samples CPU samples per program method: {self, total}
 * @param totalSamples all CPU samples, program or not
 * @param totals the JVM's own compiler statistics at the end of the run, if recorded
 */
public record JitRecording(
    Environment environment,
    List<Compilation> compilations,
    List<Inlining> inlinings,
    List<Deopt> deopts,
    Map<String, long[]> samples,
    long totalSamples,
    CompilerTotals totals) {

  /** Where the code ran: everything that can change how the JIT compiles it. */
  public record Environment(
      String jvm,
      String jvmVersion,
      String cpu,
      int hardwareThreads,
      String os,
      String gc,
      boolean compressedOops,
      String compressedOopsMode,
      Boolean compactObjectHeaders,
      boolean tieredCompilation,
      boolean jvmciCompiler,
      int compilerThreads,
      String jvmArguments) {

    /** Every method compiled on its first call ({@code -Xcomp}): no profile, no warm-up. */
    public boolean forcedCompilation() {
      return jvmArguments != null && java.util.Arrays.asList(jvmArguments.split("\\s+")).contains("-Xcomp");
    }
  }

  /**
   * One compilation.
   *
   * @param level 1–3 for C1 tiers, 4 for C2
   * @param startMillis time since JVM start
   * @param failure why it failed, or {@code null}
   */
  public record Compilation(
      int compileId,
      String method,
      boolean program,
      int level,
      boolean osr,
      boolean succeeded,
      long codeSize,
      long inlinedBytes,
      double durationMillis,
      long startMillis,
      String failure) {

    public boolean c2() {
      return level == 4;
    }
  }

  /** One inlining decision made while compiling {@code compileId}. */
  public record Inlining(
      int compileId, String caller, String callee, int bci, boolean succeeded, String message) {}

  /** One deoptimization: compiled code that was thrown away, and why. */
  public record Deopt(
      int compileId,
      String compiler,
      String method,
      boolean program,
      int bci,
      int line,
      String instruction,
      String reason,
      String action) {}

  /** Totals from {@code jdk.CompilerStatistics}. */
  public record CompilerTotals(
      long compileCount,
      long osrCompileCount,
      long bailoutCount,
      long invalidatedCount,
      double totalTimeMillis,
      long nmethodCodeSize,
      long nmethodsSize) {}
}
