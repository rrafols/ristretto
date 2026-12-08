package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.journal.PassRun;
import io.github.rrafols.ristretto.report.ReportInput.SizeStep;
import io.github.rrafols.ristretto.report.Views.ClassStepRow;
import io.github.rrafols.ristretto.report.Views.StepRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Exact size changes per pass run, from the class files measured after each run
 * ({@link ReportInput#sizeSteps()}): what each pass was worth, for the whole program and for each
 * class.
 */
final class StepsBuilder {
  private static final String[] PARTS = {
    "code", "stack maps", "constant pool", "debug info", "annotations", "other attributes", "structure"
  };

  private final ReportContext ctx;
  private final List<SizeStep> steps;
  private final List<PassRun> runs;
  private final IntFunction<String> roundLabel;

  StepsBuilder(ReportContext ctx, IntFunction<String> roundLabel) {
    this.ctx = ctx;
    this.steps = ctx.in.sizeSteps() == null ? List.of() : ctx.in.sizeSteps();
    this.runs = ctx.in.journal().passRuns();
    this.roundLabel = roundLabel;
  }

  boolean measured() {
    return steps.size() > 1;
  }

  private long inputTotal() {
    long total = 0;
    for (String cls : ctx.in.originals().keySet()) {
      total += ctx.statsBefore(cls).size();
    }
    return total;
  }

  /** Size change of each pass run, keyed by its index in the journal. */
  Map<Integer, Long> runDeltas() {
    Map<Integer, Long> deltas = new LinkedHashMap<>();
    for (int i = 1; i < steps.size(); i++) {
      deltas.put(steps.get(i).passRun(), steps.get(i).total() - steps.get(i - 1).total());
    }
    return deltas;
  }

  /** "−1.2 KB: code −800 B, constant pool −410 B" for the runs of one pass, or "" if unmeasured. */
  String passTotal(String pass) {
    if (!measured()) {
      return "";
    }
    long[] parts = new long[PARTS.length];
    long total = 0;
    for (int i = 1; i < steps.size(); i++) {
      int run = steps.get(i).passRun();
      if (run >= 0 && runs.get(run).pass().equals(pass)) {
        long[] p = partDeltas(steps.get(i - 1).classes(), steps.get(i).classes());
        for (int k = 0; k < parts.length; k++) {
          parts[k] += p[k];
        }
        total += steps.get(i).total() - steps.get(i - 1).total();
      }
    }
    String detail = parts(parts);
    return signed(total) + (detail.isEmpty() ? "" : ": " + detail);
  }

  /** One row per pass run, in order. */
  List<StepRow> rows() {
    List<StepRow> rows = new ArrayList<>();
    if (!measured()) {
      return rows;
    }
    for (int i = 1; i < steps.size(); i++) {
      SizeStep prev = steps.get(i - 1);
      SizeStep step = steps.get(i);
      PassRun r = runs.get(step.passRun());
      int changedClasses = 0;
      for (String cls : union(prev.classes(), step.classes())) {
        ClassFileStats a = prev.classes().get(cls);
        ClassFileStats b = step.classes().get(cls);
        if (a == null || b == null || a.size() != b.size()) {
          changedClasses++;
        }
      }
      long delta = step.total() - prev.total();
      rows.add(new StepRow(r.pass(), roundLabel.apply(r.round()), Fmt.bytes(step.total()),
          delta == 0 ? "0" : signed(delta), css(delta),
          parts(partDeltas(prev.classes(), step.classes())), changedClasses));
    }
    return rows;
  }

  /** Waterfall: input, re-encoding, then each pass (all its runs together), then output. */
  String chart() {
    if (!measured()) {
      return "";
    }
    long input = inputTotal();
    Map<String, Long> byPass = new LinkedHashMap<>();
    for (int i = 1; i < steps.size(); i++) {
      PassRun r = runs.get(steps.get(i).passRun());
      byPass.merge(r.pass(), steps.get(i).total() - steps.get(i - 1).total(), Long::sum);
    }
    List<Charts.Bar> bars = new ArrayList<>();
    bars.add(new Charts.Bar("Input", 0, input, "total", Fmt.bytes(input),
        "Input: " + Fmt.bytes(input) + " of class files"));
    double running = input;
    long reencode = steps.get(0).total() - input;
    if (reencode != 0) {
      bars.add(step("re-encoding", running, reencode, input,
          "class files written back before any change (ASM rebuilds the constant pool)"));
      running += reencode;
    }
    for (Map.Entry<String, Long> e : byPass.entrySet()) {
      if (e.getValue() == 0) {
        continue;
      }
      bars.add(step(e.getKey(), running, e.getValue(), input, passTotal(e.getKey())));
      running += e.getValue();
    }
    long output = steps.get(steps.size() - 1).total();
    bars.add(new Charts.Bar("Output", 0, output, "total", Fmt.bytes(output),
        "Output: " + Fmt.bytes(output) + " of class files (" + Fmt.change(input, output) + ")"));
    return Charts.legend(List.of(
            new Charts.LegendItem("viz-total", "bar", "total"),
            new Charts.LegendItem("viz-save", "bar", "reduction"),
            new Charts.LegendItem("viz-grow", "bar", "growth")))
        + Charts.waterfall(bars, "Class file size after each pass (all rounds of a pass together)",
            Charts.BYTES);
  }

  private static Charts.Bar step(String label, double from, long delta, long input, String detail) {
    String value = signed(delta);
    return new Charts.Bar(label, from, from + delta, delta < 0 ? "save" : "grow", value,
        label + ": " + value + " (" + Fmt.pct(Math.abs(delta), Math.max(1, input)) + "% of the input)"
            + (detail.isEmpty() ? "" : ". " + detail));
  }

  /** How one class changed size, pass run by pass run (only runs that changed it). */
  List<ClassStepRow> classSteps(String cls) {
    List<ClassStepRow> rows = new ArrayList<>();
    if (!measured()) {
      return rows;
    }
    ClassFileStats original = ctx.statsBefore(cls);
    rows.add(new ClassStepRow("as read", "", Fmt.bytes(original.size()), "", "neutral", ""));
    ClassFileStats prev = original;
    for (int i = 0; i < steps.size(); i++) {
      SizeStep step = steps.get(i);
      ClassFileStats now = step.classes().get(cls);
      String name = step.passRun() < 0 ? "re-encoding" : runs.get(step.passRun()).pass();
      String round = step.passRun() < 0 ? "" : roundLabel.apply(runs.get(step.passRun()).round());
      if (now == null) {
        if (step.passRun() >= 0 && steps.get(i - 1).classes().containsKey(cls)) {
          rows.add(new ClassStepRow(name, round, "removed", signed(-prev.size()), "good", ""));
        }
        if (prev != null && step.passRun() >= 0) {
          break;
        }
        continue;
      }
      if (now.size() != prev.size()) {
        long delta = now.size() - prev.size();
        rows.add(new ClassStepRow(name, round, Fmt.bytes(now.size()), signed(delta), css(delta),
            parts(partDeltas(Map.of(cls, prev), Map.of(cls, now)))));
      }
      prev = now;
    }
    return rows.size() > 1 ? rows : List.of();
  }

  // ------------------------------------------------------------------ helpers

  private static long[] partDeltas(Map<String, ClassFileStats> before, Map<String, ClassFileStats> after) {
    ClassFileStats a = ClassFileStats.EMPTY;
    for (ClassFileStats s : before.values()) {
      a = a.plus(s);
    }
    ClassFileStats b = ClassFileStats.EMPTY;
    for (ClassFileStats s : after.values()) {
      b = b.plus(s);
    }
    return new long[] {
      b.code() - a.code(),
      b.stackMaps() - a.stackMaps(),
      b.constantPool() - a.constantPool(),
      b.debug() - a.debug(),
      b.annotations() - a.annotations(),
      b.otherAttributes() - a.otherAttributes(),
      b.structure() - a.structure()
    };
  }

  /** "code −800 B, constant pool −410 B", largest change first. */
  private static String parts(long[] deltas) {
    List<Integer> order = new ArrayList<>();
    for (int k = 0; k < deltas.length; k++) {
      if (deltas[k] != 0) {
        order.add(k);
      }
    }
    order.sort((x, y) -> Long.compare(Math.abs(deltas[y]), Math.abs(deltas[x])));
    List<String> out = new ArrayList<>();
    for (int k : order) {
      out.add(PARTS[k] + " " + signed(deltas[k]));
    }
    return String.join(", ", out);
  }

  static String signed(long delta) {
    return delta < 0 ? "−" + Fmt.bytes(-delta) : delta > 0 ? "+" + Fmt.bytes(delta) : "0 B";
  }

  private static String css(long delta) {
    return delta < 0 ? "good" : delta > 0 ? "bad" : "neutral";
  }

  private static java.util.Set<String> union(Map<String, ?> a, Map<String, ?> b) {
    java.util.Set<String> all = new java.util.TreeSet<>(a.keySet());
    all.addAll(b.keySet());
    return all;
  }
}
