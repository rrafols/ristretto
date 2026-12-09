package io.github.rrafols.ristretto.report;

import java.util.List;

/** View models rendered by the jte templates. Plain data, already formatted for display. */
public final class Views {
  private Views() {}

  /** A link; {@code href} is {@code null} for items without a page (e.g. library classes). */
  public record Link(String text, String href) {}

  public record KeyValue(String key, String value) {}

  public record NavItem(String id, String label, String href) {}

  public static final List<NavItem> NAV =
      List.of(
          new NavItem("overview", "Overview", "index.html"),
          new NavItem("changes", "Changes", "changes.html"),
          new NavItem("advice", "Advice", "advice.html"),
          new NavItem("critical", "Critical methods", "critical.html"),
          new NavItem("runtime", "Runtime", "runtime.html"),
          new NavItem("passes", "Passes", "passes.html"),
          new NavItem("explorer", "Explorer", "explorer.html"),
          new NavItem("removed", "Removed", "removed.html"),
          new NavItem("keep", "Keep rules", "keep.html"),
          new NavItem("mapping", "Mapping", "mapping.html"),
          new NavItem("diagnostics", "Diagnostics", "diagnostics.html"));

  // ------------------------------------------------------------------ overview

  public record Metric(String label, String before, String after, String change, String changeCss, int barPct) {}

  public record BreakdownRow(
      String part, String hint, String before, String after, String change, int beforePct, int afterPct) {}

  public record PassSummary(
      String id, String title, String runs, int events, String bytes, String time, String counts) {}

  public record OriginRow(
      String origin,
      int classesBefore,
      int classesAfter,
      String bytesBefore,
      String bytesAfter,
      int removedPct) {}

  public record PhaseRow(String phase, String time, int pct) {}

  public record KindCount(String kind, String css, int count) {}

  /** One cause of the size reduction, measured from the class files. */
  public record SavingRow(String cause, String hint, String bytes, String share, int barPct) {}

  /** One plain-language consequence of the run, e.g. "7 fewer classes to load". */
  public record ImpactPoint(String value, String text, String href) {}

  public record OverviewPage(
      String version,
      String generated,
      List<String> inputs,
      String output,
      List<Metric> headline,
      List<SavingRow> savings,
      String savedTotal,
      String savingsChart,
      String breakdownChart,
      List<ImpactPoint> impact,
      List<ChangeGroup> changeGroups,
      List<RuntimeLine> runtime,
      List<BreakdownRow> breakdown,
      String breakdownTotalBefore,
      String breakdownTotalAfter,
      List<PassSummary> passes,
      List<OriginRow> origins,
      List<AdviceView> topAdvice,
      int adviceCount,
      List<KeyValue> settings,
      List<PhaseRow> phases,
      String totalTime,
      int warnings,
      List<KindCount> kinds) {}

  // ------------------------------------------------------------------- changes

  /** One change: what it was applied to, what happened, and the specifics. */
  /** One change; {@code evidence} lists the facts that made it allowed. */
  public record ChangeItem(
      Link target, String summary, List<String> details, List<String> evidence, String bytes,
      List<RewriteView> rewrites, String impact) {}

  /** Code before and after at one or more places ({@code count}). */
  public record RewriteView(String before, String after, String count) {}

  /** All changes of one type, with the explanation shared by all of them. */
  public record ChangeGroup(
      String id,
      String title,
      String css,
      String count,
      String bytes,
      String what,
      String whySafe,
      String effect,
      String tradeOff,
      List<ChangeItem> items,
      int moreItems) {}

  /** Estimated size of one instance before and after, on 64-bit HotSpot. */
  public record InstanceSizeView(
      Link cls,
      String fields,
      String classic,
      String classicChange,
      String compact,
      String compactChange,
      String note) {}

  public record ChangesPage(
      List<ChangeGroup> groups,
      List<InstanceSizeView> instances,
      int blocked,
      List<BlockedGroup> blockedGroups) {}

  /**
   * Optimizations blocked for one reason: what staying blocked costs and what would unblock them,
   * with every item and its own explanation.
   */
  public record BlockedGroup(
      String id, String code, String label, int count, String effect, String unblock,
      List<BlockedItem> items, int moreItems) {}

  /** One blocked optimization: the item, what was not done, and why (one line per fact). */
  public record BlockedItem(Link target, String summary, List<String> why) {}

  // ------------------------------------------------------------------- runtime

  public record ComparisonRow(
      String metric, String hint, String original, String optimized, String change, String changeCss) {}

  public record FindingView(String severity, String code, String title, String detail, Link method) {}

  public record InlineVerdictView(Link callee, String verdict, String css, String text, List<String> evidence) {}

  public record JitMethodRow(
      Link method,
      String samples,
      String tierBefore,
      String tierAfter,
      String tierCss,
      String c2Before,
      String c2After,
      String codeBefore,
      String codeAfter,
      String note) {}

  public record RuntimeSection(
      String id,
      String label,
      String problem,
      String verdict,
      String verdictCss,
      String verdictDetail,
      List<KeyValue> environment,
      List<ComparisonRow> comparison,
      List<FindingView> findings,
      List<InlineVerdictView> inlining,
      List<KindCount> inliningCounts,
      List<JitMethodRow> methods,
      List<Link> recordings,
      String timingChart,
      String timelineChart,
      MachineCodeView machineCode,
      String warmupChart,
      String warmupText) {}

  /** Machine code of the busiest methods; {@code null} when not captured. */
  public record MachineCodeView(String disassembler, String note, List<AsmMethodView> methods) {}

  /** One method, original against optimized. */
  public record AsmMethodView(
      String anchor, Link method, String note, String labelBefore, String labelAfter,
      List<ComparisonRow> rows, List<String> callsBefore, List<String> callsAfter,
      List<String> inlinedBefore, List<String> inlinedAfter,
      List<AsmLineView> listingBefore, List<AsmLineView> listingAfter, String codeHref) {}

  /** A listing line: address, instruction(s), HotSpot's notes, and a highlight class. */
  public record AsmLineView(String address, String code, List<String> notes, String css, String bcis) {}

  /**
   * A method's bytecode next to its machine code, linked through the bytecode indexes HotSpot
   * records in the machine code's debug information.
   *
   * @param file path under the report folder, e.g. {@code code/runtime-1-asm-1a2b.html}
   */
  public record CodePage(String file, String title, Link method, String runtime, String disassembler,
      String runtimeHref, List<CodeSide> sides) {}

  /**
   * One version of the method.
   *
   * @param coverage e.g. "12 of 34 bytecode instructions have machine code that points back at them"
   */
  public record CodeSide(String id, String label, String compiled, List<BcLineView> bytecode,
      List<AsmLineView> machine, String coverage) {}

  /**
   * A bytecode instruction.
   *
   * @param source the source line header shown before it when the line changes, or empty
   * @param marks kinds of machine code that point back at it: call, trap, poll, check
   * @param points how many machine-code lines point back at it
   */
  public record BcLineView(int bci, String source, String text, List<String> marks, int points) {}

  public record RuntimePage(boolean enabled, String workload, List<RuntimeSection> runtimes,
      List<CodePage> codePages) {}

  /** Runtime summary on the overview: one line per runtime. */
  public record RuntimeLine(String label, String verdict, String css, String detail, int findings) {}

  // -------------------------------------------------------------------- advice

  public record AdviceView(
      String severity,
      String category,
      String title,
      String what,
      String why,
      String how,
      List<Link> targets,
      int moreTargets) {}

  public record AdvicePage(List<AdviceView> items, List<KindCount> bySeverity) {}

  // ------------------------------------------------------------------ critical

  public record CriticalRow(
      int rank,
      Link method,
      String samples,
      String score,
      String sizeBefore,
      String sizeAfter,
      int fanIn,
      int loops,
      String fate,
      String fateCss,
      List<String> changes,
      List<String> blocked) {}

  public record CriticalPage(String basis, boolean hasProfile, List<CriticalRow> rows, String chart) {}

  // -------------------------------------------------------------------- events

  public record EventRow(
      String kind,
      String kindCss,
      String pass,
      String round,
      Link target,
      String summary,
      String detail,
      String bytes,
      String reason) {}

  public record PassRunRow(
      String round, String time, int events, boolean changed, String size, String sizeCss) {}

  /** One pass run, measured: program size after it and what changed. */
  public record StepRow(
      String pass, String round, String sizeAfter, String change, String changeCss, String parts,
      int classesChanged) {}

  /** One step in a class's size history. */
  public record ClassStepRow(
      String step, String round, String size, String change, String changeCss, String parts) {}

  public record PassSection(
      String id,
      String title,
      String description,
      List<PassRunRow> runs,
      List<KindCount> kinds,
      String bytes,
      List<EventRow> events,
      int totalEvents) {}

  public record PassesPage(List<PassSection> sections, String stepsChart, List<StepRow> steps) {}

  // ------------------------------------------------------------------ explorer

  public record ClassRow(
      Link link,
      String simpleName,
      String fate,
      String fateCss,
      String newName,
      String sizeBefore,
      String sizeAfter,
      String change,
      int changes) {}

  public record PackageView(
      String name, String newName, int total, int kept, int removed, String keptReason, List<ClassRow> classes) {}

  public record ExplorerPage(int total, int kept, int removed, List<PackageView> packages) {}

  // ------------------------------------------------------------------- removed

  public record RemovedRow(
      Link item, String kind, String origin, String why, String round, String bytes, long rawBytes) {}

  public record RemovedPage(
      int classCount, int memberCount, String bytes, List<RemovedRow> classes, List<RemovedRow> members) {}

  // ---------------------------------------------------------------------- keep

  public record RuleRow(String text, String origin, int matches, List<Link> sample, String note) {}

  public record ReflectionRow(Link method, String api, String argument, Link target, boolean dynamic) {}

  public record KeepPage(List<RuleRow> rules, List<EventRow> entryPoints, List<ReflectionRow> reflection) {}

  // ------------------------------------------------------------------- mapping

  public record MappingRow(Link original, String renamed, boolean changed, String origin) {}

  public record MappingPage(
      boolean enabled,
      int renamedClasses,
      int renamedMembers,
      List<MappingRow> rows,
      List<KeyValue> keptPackages) {}

  // --------------------------------------------------------------- diagnostics

  public record DiagnosticsPage(List<EventRow> warnings, List<EventRow> notes, List<String> verifyErrors) {}

  // --------------------------------------------------------------------- class

  public record ChainStep(Link item, String phrase, String detail) {}

  public record MemberRow(
      String anchor,
      String kind,
      String signature,
      String fate,
      String fateCss,
      String newName,
      String note,
      String size,
      boolean hasDiff) {}

  public record DiffLine(String css, String marker, String text) {}

  public record MethodDiffView(
      String anchor, String signature, int added, int removed, List<String> changes, List<DiffLine> lines) {}

  public record ClassPage(
      String name,
      String simpleName,
      String packageName,
      String kind,
      String fate,
      String fateCss,
      String newName,
      String origin,
      String sizeBefore,
      String sizeAfter,
      String sizeChange,
      String summary,
      List<ChangeGroup> changeGroups,
      InstanceSizeView instanceSize,
      List<BlockedGroup> blocked,
      List<JitMethodRow> runtimeMethods,
      List<ClassStepRow> sizeSteps,
      Link superClass,
      List<Link> interfaces,
      List<Link> subclasses,
      List<ChainStep> whyKept,
      String nameReason,
      List<MemberRow> members,
      List<EventRow> events,
      List<MethodDiffView> diffs) {}
}
