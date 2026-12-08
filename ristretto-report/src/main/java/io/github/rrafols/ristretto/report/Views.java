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
          new NavItem("advice", "Advice", "advice.html"),
          new NavItem("critical", "Critical methods", "critical.html"),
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

  public record OverviewPage(
      String version,
      String generated,
      List<String> inputs,
      String output,
      List<Metric> headline,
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

  public record CriticalPage(String basis, boolean hasProfile, List<CriticalRow> rows) {}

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

  public record PassRunRow(String round, String time, int events, boolean changed) {}

  public record PassSection(
      String id,
      String title,
      String description,
      List<PassRunRow> runs,
      List<KindCount> kinds,
      String bytes,
      List<EventRow> events,
      int totalEvents) {}

  public record PassesPage(List<PassSection> sections) {}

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
      Link superClass,
      List<Link> interfaces,
      List<Link> subclasses,
      List<ChainStep> whyKept,
      String nameReason,
      List<MemberRow> members,
      List<EventRow> events,
      List<MethodDiffView> diffs) {}
}
