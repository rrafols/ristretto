package io.github.rrafols.ristretto.jit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.jit.JitRecording.Compilation;
import io.github.rrafols.ristretto.jit.JitRecording.Deopt;
import io.github.rrafols.ristretto.jit.JitRecording.Inlining;
import io.github.rrafols.ristretto.jit.JitReport.Finding;
import io.github.rrafols.ristretto.jit.JitReport.InlineVerdict;
import io.github.rrafols.ristretto.jit.JitReport.RuntimeComparison;
import io.github.rrafols.ristretto.jit.JitReport.Timing;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The comparison logic, on hand-made recordings: no JVM is started. */
class JitAnalysisTest {
  private static final String MAIN = "p/Main#main([Ljava/lang/String;)V";
  private static final String WORK = "p/Main#work()I";
  private static final String HELPER = "p/Main#helper(I)I";
  private static final JavaRuntime RUNTIME = new JavaRuntime(Path.of("/jdk"), Path.of("/jdk/bin/java"),
      "Vendor", "21", "VM", "21", "os", "arch");

  @Test
  void slowerBeyondNoiseIsAFinding() {
    RuntimeComparison rc = compare(rec().c2(MAIN), rec().c2(MAIN), times(100, 101, 102), times(150, 151, 152));
    assertThat(codes(rc)).contains("jit.slower");
    assertThat(rc.withinNoise()).isFalse();
  }

  @Test
  void smallDifferencesAreNoise() {
    RuntimeComparison rc = compare(rec().c2(MAIN), rec().c2(MAIN), times(100, 110, 105), times(108, 103, 106));
    assertThat(rc.withinNoise()).isTrue();
    assertThat(codes(rc)).doesNotContain("jit.slower", "jit.faster");
  }

  @Test
  void newCompileFailureIsExplained() {
    Rec after = rec().c2(WORK);
    after.compilations.add(new Compilation(99, MAIN, true, 4, true, false, 0, 0, 1, 10,
        "OSR starts with non-empty stack"));
    RuntimeComparison rc = compare(rec().c2(MAIN).c2(WORK), after, times(100), times(100));
    Finding f = finding(rc, "jit.compile-failed");
    assertThat(f.method()).isEqualTo(MAIN);
    assertThat(f.detail()).contains("operand stack");
  }

  @Test
  void lostC2AndLostInlining() {
    Rec before = rec().c2(MAIN).c2(WORK);
    before.inlinings.add(new Inlining(1, WORK, HELPER, 3, true, "inline (hot)"));
    Rec after = rec().c2(MAIN).c1(WORK);
    after.inlinings.add(new Inlining(1, MAIN, HELPER, 3, false, "too big"));
    after.inlinings.add(new Inlining(1, WORK, HELPER, 3, false, "too big"));
    // WORK -> HELPER is now refused inside a C2 compile of MAIN; only an exact pair counts.
    after.compilations.set(0, new Compilation(1, WORK, true, 4, false, true, 100, 0, 1, 1, null));
    RuntimeComparison rc = compare(before, after, times(100), times(100));
    assertThat(codes(rc)).contains("jit.inlining-lost");
  }

  @Test
  void lostC2IsReported() {
    RuntimeComparison rc = compare(rec().c2(MAIN).c2(WORK), rec().c2(MAIN).c1(WORK), times(100), times(100));
    assertThat(finding(rc, "jit.lost-c2").method()).isEqualTo(WORK);
  }

  @Test
  void oneExtraDeoptIsLowSeverityManyAreMedium() {
    Rec after = rec().c2(MAIN).deopt(MAIN);
    assertThat(finding(compare(rec().c2(MAIN), after, times(100), times(100)), "jit.new-deopt").severity())
        .isEqualTo("low");
    Rec worse = rec().c2(MAIN).deopt(MAIN).deopt(MAIN).deopt(MAIN).deopt(MAIN);
    assertThat(finding(compare(rec().c2(MAIN), worse, times(100), times(100)), "jit.new-deopt").severity())
        .isEqualTo("medium");
  }

  @Test
  void shortWorkloadSaysSo() {
    RuntimeComparison rc = compare(rec().c1(MAIN), rec().c1(MAIN), times(100), times(100));
    assertThat(codes(rc)).contains("jit.no-c2");
    assertThat(finding(rc, "jit.no-c2").title()).contains("reach C2");
  }

  @Test
  void forcedCompilationReportsNoSpeedFindings() {
    Rec before = rec().args("-Xcomp -XX:-TieredCompilation").c2(MAIN);
    Rec after = rec().args("-Xcomp -XX:-TieredCompilation").c2(MAIN).deopt(MAIN).deopt(MAIN).deopt(MAIN).deopt(MAIN);
    RuntimeComparison rc = compare(before, after, times(3000, 3010), times(3600, 3610));
    assertThat(rc.forcedCompilation()).isTrue();
    assertThat(codes(rc)).containsExactly("jit.forced");
    assertThat(compare(rec().c2(MAIN), rec().c2(MAIN), times(100), times(100)).forcedCompilation()).isFalse();
  }

  @Test
  void workloadTooShortForAnyCompilationSaysSo() {
    RuntimeComparison rc = compare(rec(), rec(), times(100), times(100));
    assertThat(finding(rc, "jit.no-c2").title()).isEqualTo("The workload is too short for the JIT");
    assertThat(finding(rc, "jit.no-c2").detail()).contains("none of the program's own methods");
  }

  @Test
  void inlinedMethodsAreMarkedAndJudged() {
    Rec before = rec().c2(MAIN).c1(HELPER);
    before.inlinings.add(new Inlining(1, MAIN, HELPER, 3, true, "inline (hot)"));
    RuntimeComparison rc = compare(before, rec().c2(MAIN), times(100), times(100));
    assertThat(rc.methods()).anyMatch(m -> m.method().equals(HELPER) && m.note().equals("inlined by Ristretto"));
    assertThat(rc.inlining()).extracting(InlineVerdict::verdict).containsExactly("already");
  }

  @Test
  void verdicts() {
    assertThat(verdict(new Inlining(1, MAIN, HELPER, 3, false, "too big"))).isEqualTo("refused");
    assertThat(verdict(new Inlining(1, MAIN, HELPER, 3, true, "ok"),
        new Inlining(1, WORK, HELPER, 3, false, "too big"))).isEqualTo("partly");
    assertThat(verdict(new Inlining(2, MAIN, HELPER, 3, true, "ok"))).isEqualTo("c1-only");
    assertThat(verdict()).isEqualTo("cold");
  }

  @Test
  void timingStatistics() {
    Timing t = new Timing(List.of(120L, 100L, 110L, 105L));
    assertThat(t.median()).isEqualTo(107);
    assertThat(t.min()).isEqualTo(100);
    assertThat(t.max()).isEqualTo(120);
    assertThat(t.spread()).isCloseTo(20 / 107.0, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void tierNames() {
    assertThat(JitAnalysis.tierName(0)).isNotBlank();
    assertThat(JitAnalysis.tierName(3)).contains("C1");
    assertThat(JitAnalysis.tierName(4)).contains("C2");
  }

  // ------------------------------------------------------------------ helpers

  private static String verdict(Inlining... inlinings) {
    Rec r = rec();
    r.compilations.add(new Compilation(1, MAIN, true, 4, false, true, 10, 0, 1, 1, null));
    r.compilations.add(new Compilation(2, MAIN, true, 3, false, true, 10, 0, 1, 1, null));
    r.inlinings.addAll(List.of(inlinings));
    return JitAnalysis.verdict(HELPER, r.build(), Map.of(1, 4, 2, 3), null).verdict();
  }

  private static RuntimeComparison compare(Rec before, Rec after, Timing tb, Timing ta) {
    JitRecording b = before.build();
    JitRecording a = after.build();
    return JitAnalysis.compare(RUNTIME, b, a,
        JitAnalysis.summary(b, tb, 0, "original.jfr"), JitAnalysis.summary(a, ta, 0, "optimized.jfr"),
        true, new JitAnalysis.StaticFacts(Set.of(HELPER), HELPER::equals));
  }

  private static Timing times(long... ms) {
    List<Long> l = new ArrayList<>();
    for (long m : ms) {
      l.add(m);
    }
    return new Timing(l);
  }

  private static List<String> codes(RuntimeComparison rc) {
    return rc.findings().stream().map(Finding::code).toList();
  }

  private static Finding finding(RuntimeComparison rc, String code) {
    return rc.findings().stream().filter(f -> f.code().equals(code)).findFirst()
        .orElseThrow(() -> new AssertionError(code + " not in " + codes(rc)));
  }

  private static Rec rec() {
    return new Rec();
  }

  private static final class Rec {
    final List<Compilation> compilations = new ArrayList<>();
    final List<Inlining> inlinings = new ArrayList<>();
    final List<Deopt> deopts = new ArrayList<>();
    String jvmArgs = "";
    int next = 1;

    Rec args(String a) {
      jvmArgs = a;
      return this;
    }

    Rec c1(String method) {
      compilations.add(new Compilation(next++, method, true, 3, false, true, 50, 0, 1, next * 10L, null));
      return this;
    }

    Rec c2(String method) {
      compilations.add(new Compilation(next++, method, true, 4, false, true, 100, 0, 2, next * 10L, null));
      return this;
    }

    Rec deopt(String method) {
      deopts.add(new Deopt(1, "c2", method, true, 5, 10, "ifeq", "unstable_if", "reinterpret"));
      return this;
    }

    JitRecording build() {
      JitRecording.Environment env = new JitRecording.Environment("VM", "21", "cpu", 8, "os", "G1",
          true, "Zero based", null, true, false, 4, jvmArgs);
      return new JitRecording(env, compilations, inlinings, deopts, Map.of(), 0, null);
    }
  }
}
