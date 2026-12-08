package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.analysis.MethodMetrics;
import io.github.rrafols.ristretto.analysis.Profile;
import io.github.rrafols.ristretto.analysis.ReachabilityResult;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.jit.JitReport;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.mangle.Mapping;
import io.github.rrafols.ristretto.model.InputSummary;
import java.util.List;
import java.util.Map;

/**
 * Everything the report needs. All maps are keyed by original names.
 *
 * @param originals original class name to its origin and class file bytes
 * @param finalClasses original class name to output class file bytes (absent if removed)
 * @param codeDiffs original method id to its bytecode before/after optimization
 * @param runtime the runtime comparison, or {@code null} if it was not requested
 * @param sizeSteps every class measured before the first pass and after each pass run, in order;
 *     empty if not measured
 */
public record ReportInput(
    String toolVersion,
    String generatedAt,
    List<String> inputs,
    String output,
    String level,
    Map<String, String> settings,
    List<InputSummary> inputSummaries,
    long inputBytes,
    long outputBytes,
    Map<String, OriginalClass> originals,
    Map<String, byte[]> finalClasses,
    Map<String, CodeDiff> codeDiffs,
    Journal journal,
    ReachabilityResult reachability,
    KeepInfo keep,
    Configuration config,
    Mapping mapping,
    Map<String, MethodMetrics> metrics,
    Profile profile,
    List<String> verifyErrors,
    JitReport runtime,
    List<SizeStep> sizeSteps) {

  /** A class as it was read. */
  public record OriginalClass(String origin, byte[] bytes) {}

  /**
   * The program's class files as they were after one pass run.
   *
   * @param passRun index into the journal's pass runs; {@code -1} for the classes as read, written
   *     back unchanged (ASM rebuilds the constant pool, which already changes a few bytes)
   * @param classes original class name to its class file breakdown; removed classes are absent
   */
  public record SizeStep(int passRun, Map<String, ClassFileStats> classes) {
    public long total() {
      return classes.values().stream().mapToLong(ClassFileStats::size).sum();
    }
  }
}
