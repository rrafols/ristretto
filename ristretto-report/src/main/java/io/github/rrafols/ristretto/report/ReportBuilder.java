package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.analysis.MethodMetrics;
import io.github.rrafols.ristretto.analysis.Profile;
import io.github.rrafols.ristretto.analysis.Reason;
import io.github.rrafols.ristretto.analysis.ReachabilityResult;
import io.github.rrafols.ristretto.analysis.ReflectionSite;
import io.github.rrafols.ristretto.config.KeepRule;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.PassRun;
import io.github.rrafols.ristretto.journal.PhaseTiming;
import io.github.rrafols.ristretto.journal.TargetKind;
import io.github.rrafols.ristretto.model.InputSummary;
import io.github.rrafols.ristretto.report.Views.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.util.Printer;

/** Builds the view model of every page. */
final class ReportBuilder {
  private static final int MAX_EVENTS_PER_PASS = 400;
  private static final Set<String> OPCODES = new HashSet<>(Arrays.asList(Printer.OPCODES));

  private final ReportContext ctx;
  private final ChangesBuilder changes;
  private final RuntimeBuilder runtime;
  private final StepsBuilder steps;

  ReportBuilder(ReportContext ctx) {
    this.ctx = ctx;
    this.changes = new ChangesBuilder(ctx);
    this.runtime = new RuntimeBuilder(ctx);
    this.steps = new StepsBuilder(ctx, this::roundLabel);
  }

  RuntimePage runtime() {
    return runtime.page();
  }

  ChangesPage changes() {
    return changes.page();
  }

  static String kindCss(EventKind k) {
    return k.label();
  }

  EventRow row(Event e, String root) {
    return new EventRow(
        e.kind().label(),
        kindCss(e.kind()),
        e.pass(),
        roundLabel(e.round()),
        e.target().kind() == TargetKind.PROGRAM || e.target().kind() == TargetKind.RESOURCE
            ? new Link(e.target().display(), null)
            : ctx.link(e.target().id(), root),
        e.summary(),
        e.detail(),
        e.bytesSaved() > 0 ? "≈" + Fmt.bytes(e.bytesSaved()) : "",
        e.reasonCode());
  }

  private String roundLabel(int round) {
    if (round == 0) {
      return "initial";
    }
    int optimizationRounds = 0;
    for (PassRun r : ctx.in.journal().passRuns()) {
      if (r.pass().equals("inline-trivial")) {
        optimizationRounds = Math.max(optimizationRounds, r.round());
      }
    }
    return round > optimizationRounds ? "final" : "round " + round;
  }

  private static List<KindCount> kinds(List<Event> events) {
    Map<EventKind, Integer> counts = new EnumMap<>(EventKind.class);
    events.forEach(e -> counts.merge(e.kind(), 1, Integer::sum));
    List<KindCount> result = new ArrayList<>();
    counts.forEach((k, n) -> result.add(new KindCount(k.label(), kindCss(k), n)));
    return result;
  }

  // ------------------------------------------------------------------ overview

  OverviewPage overview(List<AdviceView> advice) {
    ReportInput in = ctx.in;
    ClassFileStats before = ClassFileStats.EMPTY;
    for (String c : in.originals().keySet()) {
      before = before.plus(ctx.statsBefore(c));
    }
    ClassFileStats after = ClassFileStats.EMPTY;
    for (String c : in.finalClasses().keySet()) {
      after = after.plus(ctx.statsAfter(c));
    }
    List<Metric> headline = List.of(
        metric("Output size", in.inputBytes(), in.outputBytes(), true),
        metric("Classes", in.originals().size(), in.finalClasses().size(), false),
        metric("Methods", before.methods(), after.methods(), false),
        metric("Fields", before.fields(), after.fields(), false),
        metric("Bytecode", before.code(), after.code(), true));

    long total = Math.max(1, before.size());
    List<BreakdownRow> breakdown = List.of(
        breakdown("Constant pool", "names, strings and references", before.constantPool(), after.constantPool(), total),
        breakdown("Code", "method bodies (Code attributes)", before.code(), after.code(), total),
        breakdown("Stack maps", "verification frames", before.stackMaps(), after.stackMaps(), total),
        breakdown("Debug info", "line numbers, local variables, source files", before.debug(), after.debug(), total),
        breakdown("Annotations", "runtime and compile-time annotations", before.annotations(), after.annotations(), total),
        breakdown("Other metadata", "signatures, inner classes, bootstrap methods...", before.otherAttributes(), after.otherAttributes(), total),
        breakdown("Structure", "headers, field and method tables", before.structure(), after.structure(), total));

    List<PassSummary> passes = new ArrayList<>();
    Map<String, List<PassRun>> runs = new LinkedHashMap<>();
    for (PassRun r : in.journal().passRuns()) {
      runs.computeIfAbsent(r.pass(), k -> new ArrayList<>()).add(r);
    }
    runs.forEach((id, list) -> {
      List<Event> events = new ArrayList<>();
      long nanos = 0;
      for (PassRun r : list) {
        events.addAll(ctx.events.subList(r.firstEvent(), r.endEvent()));
        nanos += r.nanos();
      }
      long bytes = events.stream().mapToLong(Event::bytesSaved).sum();
      String counts = String.join(" · ", kinds(events).stream().map(k -> k.count() + " " + k.kind()).toList());
      passes.add(new PassSummary(id, list.get(0).title(), list.size() == 1 ? "1" : list.size() + "×",
          events.size(), bytes > 0 ? "≈" + Fmt.bytes(bytes) : "", Fmt.millis(nanos / 1_000_000), counts));
    });

    List<OriginRow> origins = new ArrayList<>();
    for (InputSummary s : in.inputSummaries()) {
      int classesAfter = 0;
      long bytesBefore = 0;
      long bytesAfter = 0;
      for (Map.Entry<String, ReportInput.OriginalClass> e : in.originals().entrySet()) {
        if (!e.getValue().origin().equals(s.origin())) {
          continue;
        }
        bytesBefore += e.getValue().bytes().length;
        byte[] fin = in.finalClasses().get(e.getKey());
        if (fin != null) {
          classesAfter++;
          bytesAfter += fin.length;
        }
      }
      origins.add(new OriginRow(s.origin(), s.classes(), classesAfter, Fmt.bytes(bytesBefore),
          Fmt.bytes(bytesAfter), Fmt.pct(s.classes() - classesAfter, s.classes())));
    }

    long phaseTotal = in.journal().phases().stream().mapToLong(PhaseTiming::millis).sum();
    List<PhaseRow> phases = in.journal().phases().stream()
        .map(p -> new PhaseRow(p.phase(), Fmt.millis(p.millis()), Fmt.pct(p.millis(), Math.max(1, phaseTotal))))
        .toList();
    List<KeyValue> settings = new ArrayList<>();
    in.settings().forEach((k, v) -> settings.add(new KeyValue(k, v)));
    int warnings = (int) ctx.events.stream().filter(e -> e.kind() == EventKind.WARNING).count();
    return new OverviewPage(in.toolVersion(), in.generatedAt(), in.inputs(), in.output(), headline,
        changes.savings(), changes.savedTotal(), changes.savingsChart(), breakdownChart(before, after),
        changes.impact(), changes.groups(ctx.events, "", false, 0),
        runtime.overview(), breakdown, Fmt.bytes(before.size()), Fmt.bytes(after.size()), passes, origins,
        advice.stream().limit(5).toList(), advice.size(), settings, phases, Fmt.millis(phaseTotal),
        warnings, kinds(ctx.events));
  }

  private static String breakdownChart(ClassFileStats b, ClassFileStats a) {
    String[] names = {"Constant pool", "Code", "Stack maps", "Debug info", "Annotations", "Other metadata", "Structure"};
    long[][] v = {
      {b.constantPool(), a.constantPool()}, {b.code(), a.code()}, {b.stackMaps(), a.stackMaps()},
      {b.debug(), a.debug()}, {b.annotations(), a.annotations()},
      {b.otherAttributes(), a.otherAttributes()}, {b.structure(), a.structure()}
    };
    List<Charts.Pair> rows = new ArrayList<>();
    boolean grew = false;
    for (int i = 0; i < names.length; i++) {
      if (v[i][0] == 0 && v[i][1] == 0) {
        continue;
      }
      grew |= v[i][1] > v[i][0];
      rows.add(new Charts.Pair(names[i], v[i][0], v[i][1], names[i] + ": " + Fmt.bytes(v[i][0]) + " → "
          + Fmt.bytes(v[i][1]) + " (" + Fmt.change(v[i][0], v[i][1]) + ")"));
    }
    List<Charts.LegendItem> legend = new ArrayList<>(List.of(
        new Charts.LegendItem("viz-total", "dot", "before"),
        new Charts.LegendItem("viz-accent", "dot", "after")));
    if (grew) {
      legend.add(new Charts.LegendItem("viz-grow", "dot", "after, grew"));
    }
    return Charts.legend(legend)
        + Charts.dumbbell(rows, "Class file parts before and after", x -> Fmt.bytes(Math.round(x)));
  }

  private static Metric metric(String label, long before, long after, boolean bytes) {
    return new Metric(label, bytes ? Fmt.bytes(before) : Fmt.count(before),
        bytes ? Fmt.bytes(after) : Fmt.count(after), Fmt.change(before, after),
        Fmt.changeCss(before, after), before == 0 ? 0 : (int) Math.min(100, Math.round(after * 100.0 / before)));
  }

  private static BreakdownRow breakdown(String part, String hint, long before, long after, long total) {
    return new BreakdownRow(part, hint, Fmt.bytes(before), Fmt.bytes(after), Fmt.change(before, after),
        Fmt.pct(before, total), Fmt.pct(after, total));
  }

  // -------------------------------------------------------------------- advice

  AdvicePage advice(List<AdviceView> advice) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String s : List.of("high", "medium", "low", "info")) {
      counts.put(s, 0);
    }
    advice.forEach(a -> counts.merge(a.severity(), 1, Integer::sum));
    List<KindCount> bySeverity = new ArrayList<>();
    counts.forEach((k, v) -> bySeverity.add(new KindCount(k, k, v)));
    return new AdvicePage(advice, bySeverity);
  }

  // ------------------------------------------------------------------ critical

  CriticalPage critical() {
    ReportInput in = ctx.in;
    Profile profile = in.profile();
    boolean hasProfile = profile != null && profile.totalSamples() > 0;
    List<Map.Entry<String, MethodMetrics>> candidates = new ArrayList<>();
    Map<String, Double> score = new HashMap<>();
    Map<String, Profile.Samples> samples = new HashMap<>();
    for (Map.Entry<String, MethodMetrics> e : in.metrics().entrySet()) {
      String id = e.getKey();
      if (hasProfile) {
        Profile.Samples s = profile.lookup(id);
        if (s.total() == 0) {
          continue;
        }
        samples.put(id, s);
        score.put(id, s.self() * 1000.0 + s.total());
      } else {
        if (ctx.isRemoved(id) || e.getValue().instructions() < 4) {
          continue;
        }
        score.put(id, e.getValue().heuristicScore());
      }
      candidates.add(e);
    }
    candidates.sort(Comparator.comparingDouble((Map.Entry<String, MethodMetrics> e) -> -score.get(e.getKey()))
        .thenComparing(Map.Entry::getKey));
    List<CriticalRow> rows = new ArrayList<>();
    int rank = 0;
    for (Map.Entry<String, MethodMetrics> e : candidates.subList(0, Math.min(100, candidates.size()))) {
      String id = e.getKey();
      MethodMetrics m = e.getValue();
      String sampleText = "";
      if (hasProfile) {
        Profile.Samples s = samples.get(id);
        sampleText = Fmt.count(s.self()) + " self / " + Fmt.count(s.total()) + " total ("
            + Fmt.pct(s.total(), profile.totalSamples()) + "%)";
      }
      List<String> changes = new ArrayList<>();
      List<String> blocked = new ArrayList<>();
      for (Event ev : ctx.eventsFor(id)) {
        switch (ev.kind()) {
          case INLINED, SIMPLIFIED, MODIFIED, REMOVED -> changes.add(ev.summary());
          case BLOCKED -> blocked.add(ev.summary() + ": " + ev.detail().lines().findFirst().orElse(""));
          default -> {}
        }
      }
      String fate = ctx.memberFate(id);
      rows.add(new CriticalRow(++rank, ctx.link(id, ""), sampleText,
          String.format(Locale.ROOT, "%.1f", score.get(id) / (hasProfile ? 1000.0 : 1.0)),
          String.valueOf(m.instructions()), instructionsAfter(id, m), m.fanIn(), m.loops(), fate,
          ReportContext.fateCss(fate), changes, blocked));
    }
    String basis = hasProfile
        ? "Ranked by CPU samples from " + profile.source() + " (" + Fmt.count(profile.totalSamples()) + " samples)."
        : "No profile given, so methods are ranked by a static heuristic: loops (backward branches),"
            + " number of call sites that reach them, and size. Pass --profile recording.jfr for a"
            + " ranking based on real execution.";
    List<Charts.Bar> bars = new ArrayList<>();
    for (CriticalRow row : rows.stream().limit(15).toList()) {
      String id = candidates.get(row.rank() - 1).getKey();
      double value = hasProfile ? samples.get(id).self() : score.get(id);
      String text = hasProfile ? Fmt.count((long) value) : String.format(Locale.ROOT, "%.1f", value);
      String label = JavaNames.simpleName(Ids.owner(id)) + "." + Ids.memberName(id) + "()";
      bars.add(new Charts.Bar(label, 0, value, "accent", text, row.method().text() + ": " + text
          + (hasProfile ? " samples on top of the stack (" + row.samples() + ")" : " (heuristic score)")));
    }
    String chart = bars.isEmpty() ? "" : Charts.bars(bars,
        hasProfile ? "CPU samples with the method itself running (self), top 15"
            : "Heuristic score per method, top 15",
        v -> hasProfile ? Fmt.count(Math.round(v)) : String.format(Locale.ROOT, "%.0f", v));
    return new CriticalPage(basis, hasProfile, rows, chart);
  }

  private String instructionsAfter(String id, MethodMetrics m) {
    if (ctx.isRemoved(id)) {
      return "—";
    }
    CodeDiff diff = ctx.in.codeDiffs().get(id);
    if (diff == null) {
      return String.valueOf(m.instructions());
    }
    return String.valueOf(diff.after().stream()
        .map(l -> l.trim().split(" ", 2)[0])
        .filter(OPCODES::contains)
        .count());
  }

  // -------------------------------------------------------------------- passes

  PassesPage passes() {
    Map<String, List<PassRun>> runs = new LinkedHashMap<>();
    for (PassRun r : ctx.in.journal().passRuns()) {
      runs.computeIfAbsent(r.pass(), k -> new ArrayList<>()).add(r);
    }
    List<PassSection> sections = new ArrayList<>();
    Map<Integer, Long> deltas = steps.runDeltas();
    List<PassRun> all = ctx.in.journal().passRuns();
    runs.forEach((id, list) -> {
      List<Event> events = new ArrayList<>();
      List<PassRunRow> rows = new ArrayList<>();
      for (PassRun r : list) {
        events.addAll(ctx.events.subList(r.firstEvent(), r.endEvent()));
        Long delta = deltas.get(all.indexOf(r));
        rows.add(new PassRunRow(roundLabel(r.round()), Fmt.millis(r.nanos() / 1_000_000), r.eventCount(), r.changed(),
            delta == null ? "" : delta == 0 ? "0" : StepsBuilder.signed(delta),
            delta == null ? "neutral" : Fmt.changeCss(0, delta)));
      }
      long bytes = events.stream().mapToLong(Event::bytesSaved).sum();
      String measured = steps.passTotal(id);
      sections.add(new PassSection(id, list.get(0).title(), PassDescriptions.TEXT.getOrDefault(id, ""),
          rows, kinds(events),
          !measured.isEmpty() ? "Measured: " + measured : bytes > 0 ? "Estimated savings: ≈" + Fmt.bytes(bytes) : "",
          events.stream().limit(MAX_EVENTS_PER_PASS).map(e -> row(e, "")).toList(), events.size()));
    });
    return new PassesPage(sections, steps.chart(), steps.rows());
  }

  // ------------------------------------------------------------------ explorer

  ExplorerPage explorer() {
    Map<String, List<String>> byPackage = new TreeMap<>();
    for (String cls : ctx.in.originals().keySet()) {
      byPackage.computeIfAbsent(JavaNames.packageName(cls), k -> new ArrayList<>()).add(cls);
    }
    List<PackageView> packages = new ArrayList<>();
    int kept = 0;
    int removed = 0;
    for (Map.Entry<String, List<String>> e : byPackage.entrySet()) {
      List<ClassRow> rows = new ArrayList<>();
      int pkgKept = 0;
      String newPackage = null;
      for (String cls : e.getValue()) {
        rows.add(classRow(cls));
        if (ctx.in.finalClasses().containsKey(cls)) {
          pkgKept++;
          if (newPackage == null) {
            newPackage = JavaNames.packageName(ctx.newClassName(cls));
          }
        }
      }
      kept += pkgKept;
      removed += e.getValue().size() - pkgKept;
      String reason = ctx.in.mapping() == null ? null : ctx.in.mapping().keptReasons().get("package:" + e.getKey());
      String pkgName = e.getKey().isEmpty() ? "(default package)" : JavaNames.className(e.getKey());
      String newName = newPackage == null || newPackage.equals(e.getKey())
          ? "" : (newPackage.isEmpty() ? "(default package)" : JavaNames.className(newPackage));
      packages.add(new PackageView(pkgName, newName, e.getValue().size(), pkgKept,
          e.getValue().size() - pkgKept, reason, rows));
    }
    return new ExplorerPage(ctx.in.originals().size(), kept, removed, packages);
  }

  private ClassRow classRow(String cls) {
    String fate = ctx.classFate(cls);
    ClassFileStats before = ctx.statsBefore(cls);
    ClassFileStats after = ctx.statsAfter(cls);
    int changes = (int) ctx.eventsOfClass(cls).stream()
        .filter(e -> e.kind() != EventKind.KEPT && e.kind() != EventKind.NOTE && e.kind() != EventKind.RENAMED)
        .count();
    return new ClassRow(new Link(JavaNames.className(cls), ctx.href(cls, "")),
        JavaNames.simpleName(cls), fate, fate, fate.equals("renamed") ? JavaNames.className(ctx.newClassName(cls)) : "",
        Fmt.bytes(before.size()), after == null ? "—" : Fmt.bytes(after.size()),
        after == null ? "−100%" : Fmt.change(before.size(), after.size()), changes);
  }

  // ------------------------------------------------------------------- removed

  RemovedPage removed() {
    List<RemovedRow> classes = new ArrayList<>();
    List<RemovedRow> members = new ArrayList<>();
    long bytes = 0;
    for (Event e : ctx.events) {
      if (e.kind() != EventKind.REMOVED) {
        continue;
      }
      bytes += e.bytesSaved();
      String cls = e.target().ownerClass();
      ReportInput.OriginalClass oc = cls == null ? null : ctx.in.originals().get(cls);
      RemovedRow row = new RemovedRow(ctx.link(e.target().id(), ""),
          e.target().kind().name().toLowerCase(Locale.ROOT), oc == null ? "" : oc.origin(),
          e.summary() + (e.detail().isEmpty() ? "" : " — " + e.detail()), roundLabel(e.round()),
          Fmt.bytes(e.bytesSaved()), e.bytesSaved());
      if (e.target().kind() == TargetKind.CLASS) {
        classes.add(row);
      } else {
        members.add(row);
      }
    }
    return new RemovedPage(classes.size(), members.size(), Fmt.bytes(bytes), classes, members);
  }

  // ---------------------------------------------------------------------- keep

  KeepPage keep() {
    List<RuleRow> rules = new ArrayList<>();
    for (Map.Entry<KeepRule, Set<String>> e : ctx.in.keep().ruleMatches().entrySet()) {
      int n = e.getValue().size();
      String note = n == 0 ? "matches nothing" : (n > 50 ? "broad rule" : "");
      rules.add(new RuleRow(e.getKey().text(), e.getKey().origin(), n,
          e.getValue().stream().limit(8).map(id -> ctx.link(id, "")).toList(), note));
    }
    List<EventRow> entries = new ArrayList<>();
    ReachabilityResult r = ctx.in.reachability();
    for (String id : ctx.in.keep().roots()) {
      List<Reason> reasons = ctx.in.keep().reasons(id);
      Reason reason = reasons.isEmpty() ? null : reasons.get(0);
      entries.add(new EventRow("kept", "kept", "", "", ctx.link(id, ""),
          reason == null ? "" : reason.kind().phrase(), reason == null || reason.detail() == null ? "" : reason.detail(), "", ""));
      if (entries.size() >= 500) {
        break;
      }
    }
    List<ReflectionRow> reflection = new ArrayList<>();
    if (r != null) {
      Set<String> seen = new HashSet<>();
      for (ReflectionSite s : r.reflectionSites()) {
        if (seen.add(s.methodId() + s.api() + s.argument())) {
          reflection.add(new ReflectionRow(ctx.link(s.methodId(), ""), s.api(),
              s.argument() == null ? "computed at runtime" : s.argument(),
              s.targetId() == null ? null : ctx.link(s.targetId(), ""), s.isDynamic()));
        }
      }
    }
    return new KeepPage(rules, entries, reflection);
  }

  // ------------------------------------------------------------------- mapping

  MappingPage mapping() {
    if (ctx.in.mapping() == null || !ctx.in.config().obfuscate()) {
      return new MappingPage(false, 0, 0, List.of(), List.of());
    }
    List<MappingRow> rows = new ArrayList<>();
    ctx.in.mapping().classes().forEach((orig, renamed) -> rows.add(new MappingRow(
        new Link(JavaNames.className(orig), ctx.href(orig, "")), JavaNames.className(renamed),
        !orig.equals(renamed), ctx.in.originals().get(orig) == null ? "" : ctx.in.originals().get(orig).origin())));
    List<KeyValue> kept = new ArrayList<>();
    ctx.in.mapping().keptReasons().forEach((k, v) -> {
      if (k.startsWith("package:")) {
        kept.add(new KeyValue(JavaNames.className(k.substring(8)), v));
      }
    });
    return new MappingPage(true, ctx.in.mapping().renamedClassCount(), ctx.in.mapping().renamedMemberCount(), rows, kept);
  }

  // --------------------------------------------------------------- diagnostics

  DiagnosticsPage diagnostics() {
    List<EventRow> warnings = ctx.events.stream().filter(e -> e.kind() == EventKind.WARNING).map(e -> row(e, "")).toList();
    List<EventRow> notes = ctx.events.stream().filter(e -> e.kind() == EventKind.NOTE).map(e -> row(e, "")).toList();
    return new DiagnosticsPage(warnings, notes, ctx.in.verifyErrors());
  }

  // --------------------------------------------------------------------- class

  ClassPage classPage(String cls) {
    String root = "../";
    ClassNode node = ctx.originalNode(cls);
    String fate = ctx.classFate(cls);
    ClassFileStats before = ctx.statsBefore(cls);
    ClassFileStats after = ctx.statsAfter(cls);

    List<ChainStep> why = new ArrayList<>();
    ReachabilityResult r = ctx.in.reachability();
    if (r != null && !fate.equals("removed")) {
      for (ReachabilityResult.ChainLink l : r.whyChain(cls)) {
        Reason reason = l.reason();
        why.add(new ChainStep(ctx.link(l.id(), root),
            reason == null ? "" : reason.kind().phrase(),
            reason == null || reason.detail() == null ? "" : reason.detail()));
      }
    }
    String nameReason = ctx.in.mapping() == null ? null : ctx.in.mapping().keptReasons().get(cls);

    List<MemberRow> members = new ArrayList<>();
    for (FieldNode f : node.fields) {
      members.add(memberRow(Ids.field(cls, f.name, f.desc), "field", JavaNames.fieldSignature(f.name, f.desc), f.access));
    }
    for (MethodNode m : node.methods) {
      String kind = m.name.equals("<init>") ? "constructor" : m.name.equals("<clinit>") ? "initializer" : "method";
      members.add(memberRow(Ids.method(cls, m.name, m.desc), kind, JavaNames.methodSignature(cls, m.name, m.desc), m.access));
    }

    List<EventRow> events = ctx.eventsOfClass(cls).stream().map(e -> row(e, root)).toList();
    List<MethodDiffView> diffs = new ArrayList<>();
    for (MethodNode m : node.methods) {
      String id = Ids.method(cls, m.name, m.desc);
      CodeDiff diff = ctx.in.codeDiffs().get(id);
      if (diff == null) {
        continue;
      }
      List<DiffLine> lines = LineDiff.diff(diff.before(), diff.after());
      int added = (int) lines.stream().filter(l -> l.css().equals("add")).count();
      int removedLines = (int) lines.stream().filter(l -> l.css().equals("del")).count();
      List<String> changes = ctx.eventsFor(id).stream()
          .filter(e -> e.kind() == EventKind.INLINED || e.kind() == EventKind.SIMPLIFIED)
          .map(e -> e.summary() + (e.detail().isEmpty() ? "" : ": " + e.detail().replace("\n", ", ")))
          .toList();
      diffs.add(new MethodDiffView("diff-" + ReportContext.anchor(id),
          JavaNames.methodSignature(cls, m.name, m.desc), added, removedLines, changes, lines));
    }

    InstanceLayout.Change instance = changes.instanceChange(cls);
    List<Link> interfaces = node.interfaces.stream().map(i -> classLink(i, root)).toList();
    List<Link> subclasses = subclasses().getOrDefault(cls, List.of()).stream()
        .map(c -> classLink(c, root)).toList();
    String kind = (node.access & Opcodes.ACC_ANNOTATION) != 0 ? "annotation"
        : (node.access & Opcodes.ACC_INTERFACE) != 0 ? "interface"
        : (node.access & Opcodes.ACC_ENUM) != 0 ? "enum"
        : "java/lang/Record".equals(node.superName) ? "record"
        : (node.access & Opcodes.ACC_ABSTRACT) != 0 ? "abstract class" : "class";
    return new ClassPage(JavaNames.className(cls), JavaNames.simpleName(cls),
        JavaNames.className(JavaNames.packageName(cls)), kind, fate, fate,
        fate.equals("renamed") ? JavaNames.className(ctx.newClassName(cls)) : "",
        ctx.in.originals().get(cls).origin(), Fmt.bytes(before.size()),
        after == null ? "—" : Fmt.bytes(after.size()),
        after == null ? "−100%" : Fmt.change(before.size(), after.size()),
        changes.classSummary(cls), changes.groups(ctx.eventsOfClass(cls), root, true, 200),
        instance == null ? null : changes.instanceView(instance, root),
        ctx.eventsOfClass(cls).stream().filter(e -> e.kind() == EventKind.BLOCKED).map(e -> row(e, root)).toList(),
        runtime.classMethods(cls, root),
        steps.classSteps(cls),
        node.superName == null ? null : classLink(node.superName, root), interfaces, subclasses,
        why, nameReason, members, events, diffs);
  }

  private Map<String, List<String>> subclasses;

  /** Direct subtypes within the original program. */
  private Map<String, List<String>> subclasses() {
    if (subclasses == null) {
      subclasses = new HashMap<>();
      for (Map.Entry<String, ReportInput.OriginalClass> e : ctx.in.originals().entrySet()) {
        ClassNode n = new ClassNode();
        new org.objectweb.asm.ClassReader(e.getValue().bytes())
            .accept(n, org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG
                | org.objectweb.asm.ClassReader.SKIP_FRAMES);
        if (n.superName != null) {
          subclasses.computeIfAbsent(n.superName, k -> new ArrayList<>()).add(e.getKey());
        }
        for (String i : n.interfaces) {
          subclasses.computeIfAbsent(i, k -> new ArrayList<>()).add(e.getKey());
        }
      }
    }
    return subclasses;
  }

  private Link classLink(String cls, String root) {
    return new Link(JavaNames.className(cls), ctx.href(cls, root));
  }

  private MemberRow memberRow(String id, String kind, String signature, int access) {
    String fate = ctx.memberFate(id);
    String newName = ctx.newMemberName(id);
    // Everything that happened to the member, in order; the removal (if any) comes last.
    java.util.LinkedHashSet<String> notes = new java.util.LinkedHashSet<>();
    Event removal = ctx.removal(id);
    for (Event e : ctx.eventsFor(id)) {
      if (e != removal
          && (e.kind() == EventKind.INLINED
              || e.kind() == EventKind.BLOCKED
              || e.kind() == EventKind.SIMPLIFIED
              || e.kind() == EventKind.MODIFIED)) {
        notes.add(e.summary());
      }
    }
    if (removal != null) {
      notes.add(notes.isEmpty() ? removal.summary() : "then: " + removal.summary().toLowerCase(java.util.Locale.ROOT));
    }
    if (notes.isEmpty() && ctx.in.reachability() != null) {
      Reason r = ctx.in.reachability().reasons().get(id);
      if (r != null) {
        notes.add(r.kind().phrase() + (r.from() == null ? (r.detail() == null ? "" : " " + r.detail())
            : " " + JavaNames.pretty(r.from())));
      }
    }
    String note = String.join(" · ", notes);
    return new MemberRow(ReportContext.anchor(id), kind, modifiers(access) + signature, fate,
        ReportContext.fateCss(fate),
        newName == null || newName.equals(Ids.memberName(id)) ? "" : newName, note, "",
        ctx.in.codeDiffs().containsKey(id));
  }

  private static String modifiers(int access) {
    StringBuilder sb = new StringBuilder();
    if ((access & Opcodes.ACC_PUBLIC) != 0) {
      sb.append("public ");
    } else if ((access & Opcodes.ACC_PROTECTED) != 0) {
      sb.append("protected ");
    } else if ((access & Opcodes.ACC_PRIVATE) != 0) {
      sb.append("private ");
    }
    if ((access & Opcodes.ACC_STATIC) != 0) {
      sb.append("static ");
    }
    if ((access & Opcodes.ACC_ABSTRACT) != 0) {
      sb.append("abstract ");
    }
    if ((access & Opcodes.ACC_FINAL) != 0) {
      sb.append("final ");
    }
    return sb.toString();
  }
}
