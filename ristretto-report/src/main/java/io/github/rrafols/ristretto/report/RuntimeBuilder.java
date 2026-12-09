package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.jit.JitAnalysis;
import io.github.rrafols.ristretto.jit.JitRecording.Environment;
import io.github.rrafols.ristretto.jit.MachineCode;
import io.github.rrafols.ristretto.jit.JitReport;
import io.github.rrafols.ristretto.jit.JitReport.Finding;
import io.github.rrafols.ristretto.jit.JitReport.InlineVerdict;
import io.github.rrafols.ristretto.jit.JitReport.MethodComparison;
import io.github.rrafols.ristretto.jit.JitReport.MethodTier;
import io.github.rrafols.ristretto.jit.JitReport.RuntimeComparison;
import io.github.rrafols.ristretto.jit.JitReport.SideSummary;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.mangle.Mapping;
import io.github.rrafols.ristretto.opt.InlineFrames;
import io.github.rrafols.ristretto.report.Views.ComparisonRow;
import io.github.rrafols.ristretto.report.Views.FindingView;
import io.github.rrafols.ristretto.report.Views.InlineVerdictView;
import io.github.rrafols.ristretto.report.Views.JitMethodRow;
import io.github.rrafols.ristretto.report.Views.KeyValue;
import io.github.rrafols.ristretto.report.Views.KindCount;
import io.github.rrafols.ristretto.report.Views.Link;
import io.github.rrafols.ristretto.report.Views.RuntimeLine;
import io.github.rrafols.ristretto.report.Views.RuntimePage;
import io.github.rrafols.ristretto.report.Views.RuntimeSection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builds the Runtime page and the runtime parts of other pages from the JIT comparison. */
final class RuntimeBuilder {
  private final ReportContext ctx;
  private final JitReport jit;

  RuntimeBuilder(ReportContext ctx) {
    this.ctx = ctx;
    this.jit = ctx.in.runtime();
  }

  RuntimePage page() {
    if (jit == null) {
      return new RuntimePage(false, "", List.of(), List.of());
    }
    String workload = jit.mainClass()
        + (jit.workload().args().isEmpty() ? "" : " " + String.join(" ", jit.workload().args()))
        + (jit.workload().jvmArgs().isEmpty() ? "" : " (JVM options: " + String.join(" ", jit.workload().jvmArgs()) + ")");
    List<RuntimeSection> sections = new ArrayList<>();
    List<Views.CodePage> codePages = new ArrayList<>();
    int n = 0;
    for (RuntimeComparison rc : jit.runtimes()) {
      sections.add(section(rc, ++n, codePages));
    }
    return new RuntimePage(true, workload, sections, codePages);
  }

  /** One line per runtime for the overview. */
  List<RuntimeLine> overview() {
    if (jit == null) {
      return List.of();
    }
    List<RuntimeLine> lines = new ArrayList<>();
    for (RuntimeComparison rc : jit.runtimes()) {
      if (rc.problem() != null) {
        lines.add(new RuntimeLine(rc.runtime().label(), "Incomplete", "warning",
            rc.problem().lines().findFirst().orElse(""), 0));
        continue;
      }
      int serious = (int) rc.findings().stream()
          .filter(f -> f.severity().equals("high") || f.severity().equals("medium")).count();
      lines.add(new RuntimeLine(rc.runtime().label(), verdict(rc), verdictCss(rc), timingText(rc), serious));
    }
    return lines;
  }

  /** Runtime rows for the methods of one class. */
  List<JitMethodRow> classMethods(String cls, String root) {
    if (jit == null || jit.runtimes().isEmpty() || jit.runtimes().get(0).problem() != null) {
      return List.of();
    }
    List<JitMethodRow> rows = new ArrayList<>();
    for (MethodComparison m : jit.runtimes().get(0).methods()) {
      if (Ids.owner(m.method()).equals(cls)) {
        rows.add(methodRow(m, root));
      }
    }
    return rows;
  }

  // ------------------------------------------------------------------- section

  private RuntimeSection section(RuntimeComparison rc, int n, List<Views.CodePage> codePages) {
    String id = "runtime-" + n;
    if (rc.problem() != null) {
      return new RuntimeSection(id, rc.runtime().label(), rc.problem(), "Incomplete", "warning", "",
          List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "", "", null, "", "");
    }
    SideSummary b = rc.original();
    SideSummary a = rc.optimized();
    List<ComparisonRow> rows = new ArrayList<>();
    String timeChange = rc.forcedCompilation() ? "not comparable" : rc.withinNoise() ? "within noise" : Fmt.change(b.timing().median(), a.timing().median());
    rows.add(new ComparisonRow("Wall-clock time",
        "median of " + b.timing().millis().size() + " runs, whole process including JVM startup",
        timing(b), timing(a), timeChange,
        rc.forcedCompilation() || rc.withinNoise() ? "neutral" : Fmt.changeCss(b.timing().median(), a.timing().median())));
    rows.add(count("JIT compilations", "C1 / C2 / on-stack replacement",
        b.compilations(), a.compilations(),
        b.c1() + " / " + b.c2() + " / " + b.osr(), a.c1() + " / " + a.c2() + " / " + a.osr()));
    rows.add(count("Failed compilations", "methods the JIT gave up on", b.failed(), a.failed(), null, null));
    rows.add(new ComparisonRow("Compilation time", "time spent in the JIT compilers",
        millis(b.compileMillis()), millis(a.compileMillis()),
        Fmt.change(Math.round(b.compileMillis()), Math.round(a.compileMillis())),
        Fmt.changeCss(Math.round(b.compileMillis()), Math.round(a.compileMillis()))));
    rows.add(new ComparisonRow("Machine code installed", "size of the compiled code in the code cache",
        Fmt.bytes(b.codeInstalled()), Fmt.bytes(a.codeInstalled()),
        Fmt.change(b.codeInstalled(), a.codeInstalled()), Fmt.changeCss(b.codeInstalled(), a.codeInstalled())));
    rows.add(count("Deoptimizations", "compiled code thrown away and recompiled", b.deopts(), a.deopts(), null, null));
    rows.add(new ComparisonRow("Program methods compiled by C2", "methods that reached the optimizing compiler",
        String.valueOf(b.programMethodsInC2()), String.valueOf(a.programMethodsInC2()), "", "neutral"));
    rows.add(new ComparisonRow("CPU samples", "every 10 ms during the recorded run",
        Fmt.count(b.samples()), Fmt.count(a.samples()), Fmt.change(b.samples(), a.samples()), "neutral"));

    List<FindingView> findings = new ArrayList<>();
    for (Finding f : rc.findings()) {
      findings.add(new FindingView(f.severity(), f.code(), f.title(), f.detail(),
          f.method() == null ? null : ctx.link(f.method(), "")));
    }
    List<InlineVerdictView> inlining = new ArrayList<>();
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String v : List.of("refused", "partly", "already", "c1-only", "cold")) {
      counts.put(v, 0);
    }
    for (InlineVerdict v : rc.inlining()) {
      inlining.add(new InlineVerdictView(ctx.link(v.callee(), ""), verdictLabel(v.verdict()),
          verdictCss(v.verdict()), v.text(), v.evidence()));
      counts.merge(v.verdict(), 1, Integer::sum);
    }
    List<KindCount> inliningCounts = new ArrayList<>();
    counts.forEach((k, c) -> {
      if (c > 0) {
        inliningCounts.add(new KindCount(verdictLabel(k), verdictCss(k), c));
      }
    });
    List<JitMethodRow> methods = rc.methods().stream().map(m -> methodRow(m, "")).toList();
    List<Link> recordings = new ArrayList<>();
    recordings.add(recording("original.jfr", b.recording(), n));
    recordings.add(recording("optimized.jfr", a.recording(), n));
    return new RuntimeSection(id, rc.runtime().label(), null, verdict(rc), verdictCss(rc),
        timingText(rc), environment(rc), rows, findings, inlining, inliningCounts, methods, recordings,
        timingChart(rc), timelineChart(rc), machineCode(rc, id, codePages), warmupChart(rc), warmupText(rc));
  }

  // ---------------------------------------------------------------- warm-up

  private static final int WARMUP_ROWS = 15;

  /** Hot methods that reached C2 in both versions, busiest first. */
  private static List<MethodComparison> warmupMethods(RuntimeComparison rc) {
    if (rc.forcedCompilation()) {
      return List.of(); // everything is compiled on its first call
    }
    return rc.methods().stream()
        .filter(m -> m.original().firstC2Millis() >= 0 && m.optimized() != null && m.optimized().firstC2Millis() >= 0)
        .limit(WARMUP_ROWS)
        .toList();
  }

  private static String warmupChart(RuntimeComparison rc) {
    List<MethodComparison> methods = warmupMethods(rc);
    if (methods.isEmpty()) {
      return "";
    }
    List<Charts.Pair> rows = new ArrayList<>();
    for (MethodComparison m : methods) {
      long b = m.original().firstC2Millis();
      long a = m.optimized().firstC2Millis();
      rows.add(new Charts.Pair(shortName(m.method()), b, a, JavaNames.pretty(m.method()) + ": C2 at " + b
          + " ms → " + a + " ms (" + signedMillis(a - b) + ")"));
    }
    return Charts.legend(List.of(
            new Charts.LegendItem("viz-total", "dot", "original"),
            new Charts.LegendItem("viz-accent", "dot", "optimized, earlier or same"),
            new Charts.LegendItem("viz-grow", "dot", "optimized, later")))
        + Charts.dumbbell(rows, "Time since JVM start when each hot method was first compiled by C2",
            x -> Math.round(x) + " ms");
  }

  private String warmupText(RuntimeComparison rc) {
    if (rc.forcedCompilation()) {
      return "";
    }
    List<MethodComparison> methods = warmupMethods(rc);
    List<String> inlined = new ArrayList<>();
    List<String> lost = new ArrayList<>();
    for (MethodComparison m : rc.methods()) {
      if (m.original().firstC2Millis() < 0) {
        continue;
      }
      if (m.optimized() == null) {
        inlined.add(shortName(m.method()));
      } else if (m.optimized().firstC2Millis() < 0) {
        lost.add(shortName(m.method()));
      }
    }
    StringBuilder sb = new StringBuilder();
    if (!methods.isEmpty()) {
      long readyB = methods.stream().mapToLong(m -> m.original().firstC2Millis()).max().orElse(0);
      long readyA = methods.stream().mapToLong(m -> m.optimized().firstC2Millis()).max().orElse(0);
      List<Long> diffs = methods.stream()
          .map(m -> m.optimized().firstC2Millis() - m.original().firstC2Millis()).sorted().toList();
      long median = diffs.get(diffs.size() / 2);
      sb.append("The ").append(methods.size() == 1 ? "hot method reached" : methods.size() + " hot methods had all reached")
          .append(" C2 by ").append(readyB).append(" ms in the original and ").append(readyA)
          .append(" ms in the optimized program; the median method got there ")
          .append(median == 0 ? "at the same time" : Math.abs(median) + " ms " + (median < 0 ? "earlier" : "later"))
          .append(". One recorded run of each, so differences of a few milliseconds can be noise.");
    }
    if (!inlined.isEmpty()) {
      sb.append(sb.isEmpty() ? "" : " ").append("Not shown, inlined by Ristretto and compiled with their callers: ")
          .append(String.join(", ", inlined)).append('.');
    }
    if (!lost.isEmpty()) {
      sb.append(sb.isEmpty() ? "" : " ").append("Not shown, never reached C2 in the optimized run: ")
          .append(String.join(", ", lost)).append('.');
    }
    return sb.toString();
  }

  private static String signedMillis(long d) {
    return d == 0 ? "same" : (d > 0 ? "+" : "−") + Math.abs(d) + " ms";
  }

  // ---------------------------------------------------------------- machine code

  private Views.MachineCodeView machineCode(RuntimeComparison rc, String sectionId, List<Views.CodePage> codePages) {
    MachineCode mc = rc.machineCode();
    if (mc == null) {
      return null;
    }
    List<Views.AsmMethodView> methods = new ArrayList<>();
    for (MachineCode.Method m : mc.methods()) {
      MachineCode.Compiled b = m.original();
      MachineCode.Compiled a = m.optimized();
      List<ComparisonRow> rows = new ArrayList<>();
      if (b != null || a != null) {
        rows.add(asmRow("Machine code", "main code of the last compilation", b, a, c -> c.codeSize(), true));
        rows.add(asmRow("Bytecode", "size of the method's bytecode", b, a, c -> c.bytecodeSize(), true));
        rows.add(asmRow("Java calls left", "calls the compiler did not inline", b, a, c -> c.javaCalls().size(), false));
        rows.add(asmRow("Methods inlined", "by the JIT, into this code", b, a, c -> c.inlined().size(), false));
        rows.add(asmRow("Uncommon traps", "exits to the interpreter for cases assumed not to happen", b, a, c -> c.uncommonTraps(), false));
        rows.add(asmRow("Safepoint polls", "on loop back-edges and returns", b, a, c -> c.polls(), false));
        rows.add(asmRow("Implicit checks", "null and range checks done by a hardware fault", b, a, c -> c.implicitChecks(), false));
        rows.add(asmRow("Runtime calls", "into the VM: allocation, exceptions, counters", b, a, c -> c.runtimeCalls().size(), false));
      }
      String anchor = "asm-" + Integer.toHexString(m.method().hashCode());
      Views.CodePage page = codePage(rc, sectionId, anchor, m, mc.disassembler());
      if (page != null) {
        codePages.add(page);
      }
      methods.add(new Views.AsmMethodView(anchor,
          ctx.link(m.method(), ""), m.note(),
          b == null ? "—" : b.label(), a == null ? "—" : a.label(), rows,
          b == null ? List.of() : b.javaCalls(), a == null ? List.of() : a.javaCalls(),
          b == null ? List.of() : b.inlined(), a == null ? List.of() : a.inlined(),
          listing(b), listing(a), page == null ? "" : page.file()));
    }
    return new Views.MachineCodeView(mc.disassembler(), mc.note(), methods);
  }

  /** The method's bytecode next to its machine code, or {@code null} without either. */
  private Views.CodePage codePage(RuntimeComparison rc, String sectionId, String anchor,
      MachineCode.Method m, String disassembler) {
    List<Views.CodeSide> sides = new ArrayList<>();
    if (m.original() != null && !m.bytecodeOriginal().isEmpty()) {
      sides.add(codeSide("original", "Original", m.original(), m.bytecodeOriginal(), m.method(), false));
    }
    if (m.optimized() != null && !m.bytecodeOptimized().isEmpty()) {
      sides.add(codeSide("optimized", "Optimized", m.optimized(), m.bytecodeOptimized(), m.method(), true));
    }
    if (sides.isEmpty()) {
      return null;
    }
    return new Views.CodePage("code/" + sectionId + "-" + anchor + ".html", JavaNames.pretty(m.method()),
        ctx.link(m.method(), "../"), rc.runtime().label(), disassembler,
        "../runtime.html#" + anchor, sides);
  }

  private Views.CodeSide codeSide(String id, String label, MachineCode.Compiled c,
      List<MachineCode.Insn> bytecode, String methodId, boolean optimized) {
    Map<Integer, java.util.Set<String>> marks = new HashMap<>();
    Map<Integer, Integer> points = new HashMap<>();
    for (MachineCode.Line l : c.lines()) {
      for (int bci : l.bcis()) {
        points.merge(bci, 1, Integer::sum);
        if (!l.kind().isEmpty()) {
          marks.computeIfAbsent(bci, k -> new java.util.TreeSet<>()).add(l.kind());
        }
      }
    }
    Mapping.MethodLines lines = optimized && ctx.in.mapping() != null ? ctx.in.mapping().lines().get(methodId) : null;
    List<Views.BcLineView> bc = new ArrayList<>(bytecode.size());
    int lastLine = Integer.MIN_VALUE;
    int linked = 0;
    for (MachineCode.Insn i : bytecode) {
      String source = "";
      if (i.line() != lastLine) {
        lastLine = i.line();
        source = sourceLine(i.line(), lines);
      }
      int p = points.getOrDefault(i.bci(), 0);
      if (p > 0) {
        linked++;
      }
      bc.add(new Views.BcLineView(i.bci(), source, i.text(),
          List.copyOf(marks.getOrDefault(i.bci(), java.util.Set.of())), p));
    }
    String coverage = linked + " of " + bytecode.size() + " bytecode instructions have machine code"
        + " pointing back at them. HotSpot records the bytecode position where it needs it at"
        + " runtime: calls, uncommon traps, safepoint polls and implicit checks; code the JIT"
        + " inlined points at its call site.";
    return new Views.CodeSide(id, label, c.label(), bc, listing(c), coverage);
  }

  /** "line 17", or for a line of code Ristretto inlined, the original frames it stands for. */
  private static String sourceLine(int line, Mapping.MethodLines lines) {
    if (line < 0) {
      return "no line numbers in this version";
    }
    List<InlineFrames.Frame> frames = lines == null ? null : lines.inlined().get(line);
    if (frames == null || frames.isEmpty()) {
      return "line " + line;
    }
    List<String> parts = new ArrayList<>();
    for (InlineFrames.Frame f : frames) {
      String owner = Ids.owner(f.methodId());
      parts.add(owner.substring(owner.lastIndexOf('/') + 1).replace('$', '.') + "."
          + Ids.memberName(f.methodId()) + " line " + f.line());
    }
    return "line " + line + ": inlined by Ristretto, " + String.join(" ← ", parts);
  }

  private static ComparisonRow asmRow(String metric, String hint, MachineCode.Compiled b,
      MachineCode.Compiled a, java.util.function.ToIntFunction<MachineCode.Compiled> f, boolean bytes) {
    String vb = b == null ? "—" : bytes ? Fmt.bytes(f.applyAsInt(b)) : String.valueOf(f.applyAsInt(b));
    String va = a == null ? "—" : bytes ? Fmt.bytes(f.applyAsInt(a)) : String.valueOf(f.applyAsInt(a));
    if (b == null || a == null) {
      return new ComparisonRow(metric, hint, vb, va, "", "neutral");
    }
    int x = f.applyAsInt(b);
    int y = f.applyAsInt(a);
    String change = x == y ? "same" : bytes ? Fmt.change(x, y) : (y > x ? "+" : "−") + Math.abs(y - x);
    return new ComparisonRow(metric, hint, vb, va, change,
        metric.startsWith("Methods inlined") ? "neutral" : Fmt.changeCss(x, y));
  }

  private static List<Views.AsmLineView> listing(MachineCode.Compiled c) {
    if (c == null) {
      return List.of();
    }
    List<Views.AsmLineView> out = new ArrayList<>(c.lines().size());
    for (MachineCode.Line l : c.lines()) {
      List<String> notes = l.notes().stream()
          .map(n -> n.startsWith(";") ? n.substring(1).strip() : n)
          .filter(n -> !n.startsWith("{other}") && !n.startsWith("{no_reloc}") && !n.startsWith("ImmutableOopMap"))
          .toList();
      out.add(new Views.AsmLineView(l.address(), l.code(), notes, l.kind().isEmpty() ? "" : "asm-" + l.kind(),
          l.bcis().stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(" "))));
    }
    return out;
  }

  private static String timingChart(RuntimeComparison rc) {
    List<Charts.StripRow> rows = new ArrayList<>();
    for (int side = 0; side < 2; side++) {
      SideSummary s = side == 0 ? rc.original() : rc.optimized();
      String name = side == 0 ? "Original" : "Optimized";
      List<Double> values = new ArrayList<>();
      List<String> tips = new ArrayList<>();
      for (int i = 0; i < s.timing().millis().size(); i++) {
        long ms = s.timing().millis().get(i);
        values.add((double) ms);
        tips.add(name + ", run " + (i + 1) + ": " + ms + " ms");
      }
      rows.add(new Charts.StripRow(name, side == 0 ? "total" : "accent", values, s.timing().median(),
          "median " + s.timing().median() + " ms", tips));
    }
    return Charts.legend(List.of(
            new Charts.LegendItem("viz-total", "dot", "original"),
            new Charts.LegendItem("viz-accent", "dot", "optimized"),
            new Charts.LegendItem("viz-median", "line", "median")))
        + Charts.strip(rows, "Wall-clock time of every run", v -> Math.round(v) + " ms");
  }

  private static final int TIMELINE_ROWS = 14;

  private static String timelineChart(RuntimeComparison rc) {
    List<String> methods = new ArrayList<>();
    java.util.Set<String> compiled = new java.util.HashSet<>();
    rc.originalTimeline().forEach(m -> compiled.add(m.method()));
    rc.optimizedTimeline().forEach(m -> compiled.add(m.method()));
    for (MethodComparison m : rc.methods()) {
      if (compiled.contains(m.method()) && methods.size() < TIMELINE_ROWS) {
        methods.add(m.method());
      }
    }
    if (methods.isEmpty()) {
      return "";
    }
    double maxX = 1;
    for (var list : List.of(rc.originalTimeline(), rc.optimizedTimeline())) {
      for (JitReport.CompileMark m : list) {
        if (methods.contains(m.method())) {
          maxX = Math.max(maxX, m.startMillis());
        }
      }
    }
    List<String> labels = methods.stream().map(RuntimeBuilder::shortName).toList();
    java.util.Map<Integer, String> notes = new java.util.HashMap<>();
    for (MethodComparison m : rc.methods()) {
      int row = methods.indexOf(m.method());
      if (row >= 0 && !m.note().isEmpty()) {
        notes.put(row, m.note());
      }
    }
    List<Charts.Panel> panels = List.of(
        new Charts.Panel("Original", marks(rc.originalTimeline(), methods), java.util.Map.of()),
        new Charts.Panel("Optimized", marks(rc.optimizedTimeline(), methods), notes));
    return Charts.legend(List.of(
            new Charts.LegendItem("viz-c1", "dot", "C1"),
            new Charts.LegendItem("viz-c2", "dot", "C2"),
            new Charts.LegendItem("viz-c2", "diamond", "on-stack replacement (OSR)"),
            new Charts.LegendItem("viz-fail", "cross", "failed")))
        + Charts.timeline(labels, panels, maxX * 1.04, "JIT compilations over time");
  }

  private static List<Charts.Mark> marks(List<JitReport.CompileMark> timeline, List<String> methods) {
    List<Charts.Mark> marks = new ArrayList<>();
    for (JitReport.CompileMark m : timeline) {
      int row = methods.indexOf(m.method());
      if (row < 0) {
        continue;
      }
      String kind = !m.succeeded() ? "fail" : m.level() == 4 ? "c2" : "c1";
      String tip = shortName(m.method()) + " · " + JitAnalysis.tierName(m.level()) + (m.osr() ? " OSR" : "")
          + " at " + m.startMillis() + " ms · "
          + (m.succeeded()
              ? String.format(Locale.ROOT, "%.1f ms to compile, %s of code", m.durationMillis(), Fmt.bytes(m.codeSize()))
              : "failed: " + m.failure());
      marks.add(new Charts.Mark(row, m.startMillis(), kind, m.osr(), tip));
    }
    return marks;
  }

  static String shortName(String methodId) {
    return io.github.rrafols.ristretto.journal.JavaNames.simpleName(Ids.owner(methodId)) + "."
        + Ids.memberName(methodId) + "()";
  }

  private static Link recording(String name, String path, int n) {
    String rel = "data/jit/runtime-" + n + "/" + name;
    boolean inReport = path != null && Path.of(path).normalize().endsWith(Path.of("data", "jit", "runtime-" + n, name));
    return new Link(inReport ? rel : path, inReport ? rel : null);
  }

  private List<KeyValue> environment(RuntimeComparison rc) {
    List<KeyValue> kv = new ArrayList<>();
    kv.add(new KeyValue("Runtime", rc.runtime().vendor() + " " + rc.runtime().version()));
    kv.add(new KeyValue("Launcher", rc.runtime().executable().toString()));
    Environment e = rc.environment();
    if (e == null) {
      return kv;
    }
    kv.add(new KeyValue("JVM", e.jvm() + (e.jvmVersion().isEmpty() ? "" : " (" + e.jvmVersion() + ")")));
    kv.add(new KeyValue("CPU", rc.runtime().arch() + (e.cpu().isEmpty() ? "" : ", " + e.cpu())
        + (e.hardwareThreads() > 0 ? ", " + e.hardwareThreads() + " hardware threads" : "")));
    kv.add(new KeyValue("OS", e.os().isEmpty() ? rc.runtime().os() : e.os()));
    kv.add(new KeyValue("JIT", (e.jvmciCompiler() ? "Graal (JVMCI)" : e.tieredCompilation() ? "C1 + C2 (tiered)" : "C2 only")
        + (e.compilerThreads() > 0 ? ", " + e.compilerThreads() + " compiler threads" : "")));
    kv.add(new KeyValue("GC", e.gc()));
    kv.add(new KeyValue("Compressed oops", e.compressedOops() ? "yes (" + e.compressedOopsMode() + ")" : "no"));
    kv.add(new KeyValue("Compact object headers",
        e.compactObjectHeaders() == null ? "not available (JDK 24+)" : e.compactObjectHeaders() ? "on" : "off"));
    // Leave out the options Ristretto added to record the run.
    String options = java.util.Arrays.stream(e.jvmArguments().split("\\s+"))
        .filter(o -> !o.isBlank() && !o.startsWith("-XX:StartFlightRecording") && !o.startsWith("-Xlog:jfr"))
        .collect(java.util.stream.Collectors.joining(" "));
    kv.add(new KeyValue("JVM options", options.isEmpty() ? "defaults" : options));
    return kv;
  }

  private JitMethodRow methodRow(MethodComparison m, String root) {
    MethodTier b = m.original();
    MethodTier a = m.optimized();
    long samples = b.totalSamples() + (a == null ? 0 : a.totalSamples());
    String sampleText = samples == 0 ? "" : b.totalSamples() + " → " + (a == null ? "—" : a.totalSamples());
    String after = a == null ? "—" : tier(a);
    int la = a == null ? -1 : a.level();
    String css = a == null ? "neutral" : la < b.level() ? "bad" : la > b.level() ? "good" : "neutral";
    List<String> notes = new ArrayList<>();
    if (!m.note().isEmpty()) {
      notes.add(m.note());
    }
    if (a != null) {
      a.failures().forEach(f -> notes.add("failed: " + f));
      if (a.deopts() > 0) {
        notes.add(a.deopts() + " deoptimization" + (a.deopts() == 1 ? "" : "s"));
      }
    }
    return new JitMethodRow(ctx.link(m.method(), root), sampleText, tier(b), after, css,
        b.firstC2Millis() < 0 ? "" : b.firstC2Millis() + " ms",
        a == null || a.firstC2Millis() < 0 ? "" : a.firstC2Millis() + " ms",
        b.c2CodeSize() == 0 ? "" : Fmt.bytes(b.c2CodeSize()),
        a == null || a.c2CodeSize() == 0 ? "" : Fmt.bytes(a.c2CodeSize()),
        String.join(" · ", notes));
  }

  private static String tier(MethodTier t) {
    if (t.level() == 0) {
      return t.failures().isEmpty() ? "interpreted" : "interpreted (compilation failed)";
    }
    return JitAnalysis.tierName(t.level()) + (t.osrOnly() ? " (OSR only)" : "");
  }

  // ---------------------------------------------------------------- formatting

  private static String verdict(RuntimeComparison rc) {
    if (!rc.outputsMatch()) {
      return "Different output";
    }
    if (rc.forcedCompilation()) {
      return "Timing not comparable";
    }
    if (rc.withinNoise()) {
      return "Same speed";
    }
    return rc.timingChange() > 0 ? "Slower" : "Faster";
  }

  private static String verdictCss(RuntimeComparison rc) {
    if (!rc.outputsMatch()) {
      return "bad";
    }
    if (rc.forcedCompilation()) {
      return "neutral";
    }
    if (!rc.withinNoise() && rc.timingChange() > 0) {
      return "bad";
    }
    return rc.withinNoise() ? "neutral" : "good";
  }

  private static String timingText(RuntimeComparison rc) {
    long b = rc.original().timing().median();
    long a = rc.optimized().timing().median();
    String change = rc.forcedCompilation()
        ? "every method compiled on its first call (-Xcomp), so this measures compiling"
        : rc.withinNoise()
        ? "within the variation between runs"
        : String.format(Locale.ROOT, "%+.0f%%", rc.timingChange() * 100);
    return b + " ms → " + a + " ms, median of " + rc.original().timing().millis().size() + " runs (" + change + ")";
  }

  private static String timing(SideSummary s) {
    return s.timing().median() + " ms (" + s.timing().min() + "–" + s.timing().max() + ")";
  }

  private static ComparisonRow count(String metric, String hint, long b, long a, String detailB, String detailA) {
    return new ComparisonRow(metric, hint,
        Fmt.count(b) + (detailB == null ? "" : " (" + detailB + ")"),
        Fmt.count(a) + (detailA == null ? "" : " (" + detailA + ")"),
        Fmt.change(b, a), Fmt.changeCss(b, a));
  }

  private static String millis(double ms) {
    return String.format(Locale.ROOT, "%.1f ms", ms);
  }

  static String verdictLabel(String v) {
    return switch (v) {
      case "refused" -> "C2 refused it";
      case "partly" -> "C2 inlined it in part";
      case "already" -> "C2 already inlined it";
      case "c1-only" -> "only C1 saw it";
      default -> "cold";
    };
  }

  static String verdictCss(String v) {
    return switch (v) {
      case "refused", "partly" -> "good";
      case "already" -> "neutral";
      default -> "muted";
    };
  }
}
