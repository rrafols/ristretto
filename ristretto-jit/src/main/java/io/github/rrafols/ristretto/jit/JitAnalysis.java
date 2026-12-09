package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.jit.JitRecording.Compilation;
import io.github.rrafols.ristretto.jit.JitRecording.Deopt;
import io.github.rrafols.ristretto.jit.JitRecording.Inlining;
import io.github.rrafols.ristretto.jit.JitReport.Finding;
import io.github.rrafols.ristretto.jit.JitReport.InlineVerdict;
import io.github.rrafols.ristretto.jit.JitReport.MethodComparison;
import io.github.rrafols.ristretto.jit.JitReport.MethodTier;
import io.github.rrafols.ristretto.jit.JitReport.SideSummary;
import io.github.rrafols.ristretto.jit.JitReport.Timing;
import io.github.rrafols.ristretto.journal.JavaNames;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Compares what the JIT did with the original and the optimized program, and turns the
 * differences into findings and verdicts. Pure computation on two recordings, so it is testable
 * without running anything.
 */
public final class JitAnalysis {
  private static final int MAX_METHODS = 100;
  /** Below this relative difference, timings are treated as equal whatever the spread. */
  private static final double MIN_NOISE = 0.05;

  /** What Ristretto did, as far as the comparison needs to know. */
  public record StaticFacts(Set<String> inlinedCallees, Predicate<String> removed) {}

  private JitAnalysis() {}

  public static SideSummary summary(JitRecording r, Timing timing, int exitCode, String recordingFile) {
    int c1 = 0;
    int c2 = 0;
    int osr = 0;
    int failed = 0;
    double millis = 0;
    long code = 0;
    Set<String> programC2 = new HashSet<>();
    for (Compilation c : r.compilations()) {
      millis += c.durationMillis();
      if (!c.succeeded()) {
        failed++;
        continue;
      }
      code += c.codeSize();
      if (c.c2()) {
        c2++;
        if (c.program()) {
          programC2.add(c.method());
        }
      } else {
        c1++;
      }
      if (c.osr()) {
        osr++;
      }
    }
    if (r.totals() != null && r.totals().nmethodCodeSize() > 0) {
      code = r.totals().nmethodCodeSize();
    }
    return new SideSummary(timing, exitCode, r.compilations().size(), c1, c2, osr, failed, millis,
        code, r.deopts().size(), programC2.size(), r.totalSamples(), recordingFile);
  }

  /** Per-method view of one run, keyed by original method id. */
  static Map<String, MethodTier> tiers(JitRecording r) {
    Map<String, List<Compilation>> byMethod = new LinkedHashMap<>();
    for (Compilation c : r.compilations()) {
      if (c.program()) {
        byMethod.computeIfAbsent(c.method(), k -> new ArrayList<>()).add(c);
      }
    }
    Map<String, Integer> deopts = new HashMap<>();
    for (Deopt d : r.deopts()) {
      if (d.program()) {
        deopts.merge(d.method(), 1, Integer::sum);
      }
    }
    Set<String> all = new LinkedHashSet<>(byMethod.keySet());
    all.addAll(r.samples().keySet());
    all.addAll(deopts.keySet());
    Map<String, MethodTier> result = new HashMap<>();
    for (String id : all) {
      List<Compilation> list = byMethod.getOrDefault(id, List.of());
      int level = 0;
      for (Compilation c : list) {
        if (c.succeeded()) {
          level = Math.max(level, c.level());
        }
      }
      boolean osrOnly = level > 0;
      long firstC2 = -1;
      long c2Size = 0;
      List<String> failures = new ArrayList<>();
      for (Compilation c : list) {
        if (c.succeeded() && c.level() == level && !c.osr()) {
          osrOnly = false;
        }
        if (c.succeeded() && c.c2()) {
          if (firstC2 < 0) {
            firstC2 = c.startMillis();
          }
          c2Size = c.codeSize();
        }
        if (!c.succeeded()) {
          String f = tierName(c.level()) + (c.osr() ? " OSR" : "") + ": " + c.failure();
          if (!failures.contains(f)) {
            failures.add(f);
          }
        }
      }
      long[] s = r.samples().getOrDefault(id, new long[2]);
      result.put(id, new MethodTier(level, osrOnly, firstC2, c2Size, list.size(), failures,
          deopts.getOrDefault(id, 0), s[0], s[1]));
    }
    return result;
  }

  public static String tierName(int level) {
    return switch (level) {
      case 0 -> "interpreter";
      case 1, 2, 3 -> "C1";
      case 4 -> "C2";
      default -> "tier " + level;
    };
  }

  // ---------------------------------------------------------------- compare

  /** Findings that forced compilation ({@code -Xcomp}) makes meaningless. */
  private static final Set<String> FORCED_NOISE = Set.of(
      "jit.slower", "jit.faster", "jit.lost-c2", "jit.new-deopt", "jit.inlining-lost", "jit.no-c2");

  public static JitReport.RuntimeComparison compare(
      JavaRuntime runtime,
      JitRecording original,
      JitRecording optimized,
      SideSummary originalSummary,
      SideSummary optimizedSummary,
      boolean outputsMatch,
      StaticFacts facts) {
    Map<String, MethodTier> before = tiers(original);
    Map<String, MethodTier> after = tiers(optimized);
    List<Finding> findings = new ArrayList<>();

    long mb = originalSummary.timing().median();
    long ma = optimizedSummary.timing().median();
    double change = mb == 0 ? 0 : (ma - mb) / (double) mb;
    double noise = Math.max(MIN_NOISE,
        Math.max(originalSummary.timing().spread(), optimizedSummary.timing().spread()));
    boolean withinNoise = Math.abs(change) <= noise;

    if (!outputsMatch) {
      findings.add(new Finding("high", "jit.output-differs", "The two versions printed different output",
          "The optimized program's standard output or exit code differs from the original's for"
              + " this workload. This is a bug: please report it with the program.", null));
    }
    if (!withinNoise && change > 0) {
      findings.add(new Finding("high", "jit.slower",
          String.format(Locale.ROOT, "The optimized version is %.0f%% slower", change * 100),
          String.format(Locale.ROOT, "Median %d ms against %d ms over %d runs each; the runs vary"
              + " by up to %.0f%%, so this is not noise. The findings below show what changed in"
              + " the JIT's work.", ma, mb, originalSummary.timing().millis().size(), noise * 100),
          null));
    } else if (!withinNoise) {
      findings.add(new Finding("info", "jit.faster",
          String.format(Locale.ROOT, "The optimized version is %.0f%% faster", -change * 100),
          String.format(Locale.ROOT, "Median %d ms against %d ms; the runs vary by up to %.0f%%.",
              ma, mb, noise * 100), null));
    }

    // Compilations that fail only in the optimized program.
    for (Map.Entry<String, MethodTier> e : after.entrySet()) {
      MethodTier b = before.get(e.getKey());
      for (String failure : e.getValue().failures()) {
        if (b != null && b.failures().contains(failure)) {
          continue;
        }
        findings.add(new Finding("high", "jit.compile-failed",
            "HotSpot could not compile " + JavaNames.pretty(e.getKey()),
            failure + "." + explainFailure(failure), e.getKey()));
      }
    }
    // Methods that reached C2 before and no longer do.
    for (Map.Entry<String, MethodTier> e : before.entrySet()) {
      MethodTier a = after.get(e.getKey());
      if (e.getValue().level() == 4 && a != null && a.level() < 4) {
        findings.add(new Finding("medium", "jit.lost-c2",
            JavaNames.pretty(e.getKey()) + " no longer reaches C2",
            "It was compiled by C2 in the original program but only reached "
                + tierName(a.level()) + " in the optimized one.", e.getKey()));
      }
    }
    // New deoptimizations.
    for (Map.Entry<String, MethodTier> e : after.entrySet()) {
      MethodTier b = before.getOrDefault(e.getKey(), MethodTier.NONE);
      if (e.getValue().deopts() > b.deopts()) {
        Set<String> reasons = new LinkedHashSet<>();
        for (Deopt d : optimized.deopts()) {
          if (e.getKey().equals(d.method())) {
            reasons.add(d.reason() + " at " + d.instruction() + " (bci " + d.bci() + ")");
          }
        }
        // A deoptimization or two comes and goes between runs (they depend on timing and on
        // the profile collected so far); only a clear increase is worth a warning.
        int extra = e.getValue().deopts() - b.deopts();
        boolean clear = extra > 2 && e.getValue().deopts() >= 2 * Math.max(1, b.deopts());
        findings.add(new Finding(clear ? "medium" : "low", "jit.new-deopt",
            "More deoptimizations in " + JavaNames.pretty(e.getKey()),
            e.getValue().deopts() + " in the optimized program against " + b.deopts()
                + " in the original: " + String.join(", ", reasons)
                + ". Each one throws compiled code away and recompiles later."
                + (clear ? "" : " A difference this small can be run-to-run variation."),
            e.getKey()));
      }
    }
    // Calls that C2 inlined before and refuses now (usually because the caller grew).
    Map<Integer, Integer> levelsBefore = levels(original);
    Map<Integer, Integer> levelsAfter = levels(optimized);
    Set<String> inlinedBefore = new HashSet<>();
    for (Inlining i : original.inlinings()) {
      if (i.succeeded() && levelsBefore.getOrDefault(i.compileId(), 0) == 4) {
        inlinedBefore.add(i.caller() + " -> " + i.callee());
      }
    }
    Set<String> reported = new HashSet<>();
    for (Inlining i : optimized.inlinings()) {
      String pair = i.caller() + " -> " + i.callee();
      if (!i.succeeded() && levelsAfter.getOrDefault(i.compileId(), 0) == 4
          && inlinedBefore.contains(pair) && reported.add(pair)) {
        findings.add(new Finding("medium", "jit.inlining-lost",
            "C2 no longer inlines " + JavaNames.pretty(i.callee()) + " into "
                + JavaNames.pretty(i.caller()),
            "It did in the original program; now it says \"" + i.message() + "\". This usually"
                + " means Ristretto's inlining made the caller or the callee too big for C2's"
                + " limits.", i.caller()));
      }
    }
    boolean anyC2 = before.values().stream().anyMatch(t -> t.level() == 4);
    boolean anyCompiled = before.values().stream().anyMatch(t -> t.level() > 0);
    if (!anyCompiled) {
      findings.add(new Finding("info", "jit.no-c2", "The workload is too short for the JIT",
          "The JIT compiled " + originalSummary.compilations() + " methods, all of them from the"
              + " JDK: none of the program's own methods ran often enough to be compiled, so"
              + " there is no machine code to compare and these results describe startup and"
              + " the interpreter. Give the workload more to do (more iterations or data, e.g."
              + " through --jit-args) to see the JIT compilers at work.", null));
    } else if (!anyC2) {
      findings.add(new Finding("info", "jit.no-c2", "The workload is too short to reach C2",
          "No program method was compiled by C2 in the original run, so these results describe"
              + " startup, the interpreter and C1, not peak performance. Use a longer workload"
              + " (more iterations or data, e.g. through --jit-args) to see the optimizing"
              + " compiler at work.", null));
    }

    List<InlineVerdict> verdicts = new ArrayList<>();
    for (String callee : new java.util.TreeSet<>(facts.inlinedCallees())) {
      verdicts.add(verdict(callee, original, levelsBefore, before.get(callee)));
    }

    List<MethodComparison> methods = new ArrayList<>();
    Set<String> ids = new LinkedHashSet<>(before.keySet());
    ids.addAll(after.keySet());
    for (String id : ids) {
      MethodTier b = before.getOrDefault(id, MethodTier.NONE);
      MethodTier a = after.get(id);
      String note = "";
      if (a == null && facts.removed().test(id)) {
        a = null;
        note = facts.inlinedCallees().contains(id) ? "inlined by Ristretto" : "removed by Ristretto";
      } else if (a == null) {
        a = MethodTier.NONE;
      }
      methods.add(new MethodComparison(id, b, a, note));
    }
    methods.sort(Comparator
        .comparingLong((MethodComparison m) -> -(m.original().totalSamples()
            + (m.optimized() == null ? 0 : m.optimized().totalSamples())))
        .thenComparingInt(m -> -Math.max(m.original().level(), m.optimized() == null ? 0 : m.optimized().level()))
        .thenComparing(MethodComparison::method));
    if (methods.size() > MAX_METHODS) {
      methods = new ArrayList<>(methods.subList(0, MAX_METHODS));
    }
    if (original.environment() != null && original.environment().forcedCompilation()) {
      // Under -Xcomp, timings, deoptimizations and C2's inlining (without a profile, often before
      // the callee's class is loaded) say nothing about the optimized program.
      findings.removeIf(f -> FORCED_NOISE.contains(f.code()));
      findings.add(new Finding("info", "jit.forced", "Every method was compiled on its first call (-Xcomp)",
          "Use these runs to see how the bytecode is translated into machine code. They do not"
              + " show speed: the timings mostly measure compiling the whole program and the JDK,"
              + " and C2 compiled without a profile (no warm-up), so its code, inlining and"
              + " deoptimizations differ from a real run's. Compare speed without -Xcomp.", null));
    }
    findings.sort(Comparator.comparingInt(f -> List.of("high", "medium", "low", "info").indexOf(f.severity())));
    return new JitReport.RuntimeComparison(runtime, original.environment(), originalSummary,
        optimizedSummary, outputsMatch, change, withinNoise, findings, methods, verdicts,
        timeline(original), timeline(optimized), null);
  }

  private static List<JitReport.CompileMark> timeline(JitRecording r) {
    List<JitReport.CompileMark> marks = new ArrayList<>();
    for (Compilation c : r.compilations()) {
      if (c.program()) {
        marks.add(new JitReport.CompileMark(c.method(), c.startMillis(), c.level(), c.osr(),
            c.succeeded(), c.durationMillis(), c.codeSize(), c.failure()));
      }
    }
    return marks;
  }

  private static Map<Integer, Integer> levels(JitRecording r) {
    Map<Integer, Integer> levels = new HashMap<>();
    for (Compilation c : r.compilations()) {
      levels.put(c.compileId(), c.level());
    }
    return levels;
  }

  /** Did HotSpot inline, in the original program, a method that Ristretto inlined statically? */
  static InlineVerdict verdict(String callee, JitRecording original, Map<Integer, Integer> levels,
      MethodTier tier) {
    int c2 = 0;
    int c2ok = 0;
    int c1 = 0;
    int c1ok = 0;
    Map<String, Integer> messages = new TreeMap<>();
    for (Inlining i : original.inlinings()) {
      if (!callee.equals(i.callee())) {
        continue;
      }
      boolean isC2 = levels.getOrDefault(i.compileId(), 0) == 4;
      if (isC2) {
        c2++;
        c2ok += i.succeeded() ? 1 : 0;
      } else {
        c1++;
        c1ok += i.succeeded() ? 1 : 0;
      }
      messages.merge((isC2 ? "C2: " : "C1: ") + i.message(), 1, Integer::sum);
    }
    List<String> evidence = new ArrayList<>();
    messages.forEach((m, n) -> evidence.add(m + (n > 1 ? " ×" + n : "")));
    if (c2 > 0 && c2ok == c2) {
      return new InlineVerdict(callee, "already",
          "C2 already inlined it in the original program, so peak speed is the same. Ristretto's"
              + " inlining helps before C2 kicks in (interpreter and C1) and makes the program smaller.",
          evidence);
    }
    if (c2 > 0 && c2ok == 0) {
      return new InlineVerdict(callee, "refused",
          "C2 did not inline it in the original program. With Ristretto the call is gone from the"
              + " compiled code too: a gain at peak speed.", evidence);
    }
    if (c2 > 0) {
      return new InlineVerdict(callee, "partly",
          "C2 inlined it at some call sites and not at others. Ristretto removed the call"
              + " everywhere.", evidence);
    }
    if (c1 > 0) {
      return new InlineVerdict(callee, "c1-only",
          "Its callers only reached C1 (which inlined it " + c1ok + " of " + c1 + " times). The"
              + " gain is during warm-up.", evidence);
    }
    boolean compiled = tier != null && tier.level() > 0;
    return new InlineVerdict(callee, "cold",
        compiled
            ? "It was compiled on its own but none of its callers were, so the JIT never had to"
                + " decide. The gain is in the interpreter and in size."
            : "Its callers were never compiled by the JIT in this workload. The gain is in the"
                + " interpreter (startup) and in size.", evidence);
  }

  static String explainFailure(String failure) {
    String f = failure.toLowerCase(Locale.ROOT);
    if (f.contains("non-empty stack") || f.contains("stack not empty")) {
      return " HotSpot cannot compile a loop on the stack (OSR) while other values wait on the"
          + " operand stack, which happens when a method with a loop is inlined into the middle"
          + " of an expression. The loop then runs interpreted until the whole method is called"
          + " again. This is a Ristretto bug: please report it.";
    }
    if (f.contains("too large") || f.contains("too big") || f.contains("hugemethodlimit")) {
      return " The method is too large for the JIT (HotSpot does not compile methods over 8000"
          + " bytes of bytecode): it runs interpreted.";
    }
    return "";
  }
}
