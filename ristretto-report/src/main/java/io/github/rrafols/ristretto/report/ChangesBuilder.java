package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.analysis.Profile;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.TargetKind;
import io.github.rrafols.ristretto.report.ChangeCatalog.Group;
import io.github.rrafols.ristretto.report.Views.BlockedGroup;
import io.github.rrafols.ristretto.report.Views.BlockedItem;
import io.github.rrafols.ristretto.report.Views.ChangeGroup;
import io.github.rrafols.ristretto.report.Views.ChangeItem;
import io.github.rrafols.ristretto.report.Views.ChangesPage;
import io.github.rrafols.ristretto.report.Views.ImpactPoint;
import io.github.rrafols.ristretto.report.Views.InstanceSizeView;
import io.github.rrafols.ristretto.report.Views.Link;
import io.github.rrafols.ristretto.report.Views.SavingRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Builds the explanation of what changed, why, and what it was worth: the Changes page, the
 * impact section of the overview and the summaries on the class pages. Sizes are measured from
 * the original and final class files; per-event byte counts are the passes' estimates.
 */
final class ChangesBuilder {
  private static final int MAX_ITEMS = 300;
  private static final int MAX_DETAIL_LINES = 12;

  private final ReportContext ctx;
  private List<InstanceLayout.Change> instanceChanges;

  ChangesBuilder(ReportContext ctx) {
    this.ctx = ctx;
  }

  private Function<String, byte[]> originalBytes() {
    return c -> {
      ReportInput.OriginalClass oc = ctx.in.originals().get(c);
      return oc == null ? null : oc.bytes();
    };
  }

  List<InstanceLayout.Change> instanceChanges() {
    if (instanceChanges == null) {
      instanceChanges = InstanceLayout.changes(originalBytes(), ctx.in.finalClasses());
    }
    return instanceChanges;
  }

  InstanceLayout.Change instanceChange(String cls) {
    for (InstanceLayout.Change c : instanceChanges()) {
      if (c.cls().equals(cls)) {
        return c;
      }
    }
    return null;
  }

  // ------------------------------------------------------------------- changes

  ChangesPage page() {
    List<ChangeGroup> groups = groups(ctx.events, "", false, MAX_ITEMS);
    List<InstanceSizeView> instances = instanceChanges().stream().map(c -> instanceView(c, "")).toList();
    List<BlockedGroup> blocked = blockedGroups(ctx.events, "", MAX_ITEMS);
    int blockedTotal = blocked.stream().mapToInt(BlockedGroup::count).sum();
    return new ChangesPage(groups, instances, blockedTotal, blocked);
  }

  /** Blocked optimizations grouped by reason, the most frequent first. */
  List<BlockedGroup> blockedGroups(List<Event> events, String root, int maxItems) {
    Map<String, List<Event>> byReason = new LinkedHashMap<>();
    for (Event e : events) {
      if (e.kind() == EventKind.BLOCKED) {
        byReason.computeIfAbsent(e.reasonCode(), k -> new ArrayList<>()).add(e);
      }
    }
    List<BlockedGroup> out = new ArrayList<>();
    byReason.entrySet().stream()
        .sorted(Comparator.comparingInt((Map.Entry<String, List<Event>> e) -> -e.getValue().size())
            .thenComparing(Map.Entry::getKey))
        .forEach(e -> {
          BlockedCatalog.Entry c = BlockedCatalog.of(e.getKey());
          List<BlockedItem> items = e.getValue().stream().limit(maxItems)
              .map(ev -> new BlockedItem(ctx.link(ev.target().id(), root), ev.summary(),
                  ev.detail().lines().map(String::strip).filter(l -> !l.isEmpty()).toList()))
              .toList();
          out.add(new BlockedGroup("blocked-" + e.getKey().replace('.', '-'), e.getKey(), c.label(),
              e.getValue().size(), c.effect(), c.unblock(), items,
              Math.max(0, e.getValue().size() - maxItems)));
        });
    return out;
  }

  /**
   * Groups change events by type. On the program-wide page, inlining is listed once, at the
   * methods the code was copied into; class pages also show the methods that were copied.
   */
  List<ChangeGroup> groups(List<Event> events, String root, boolean forClass, int maxItems) {
    Map<Group, List<Event>> byGroup = new EnumMap<>(Group.class);
    for (Event e : events) {
      Group g = ChangeCatalog.groupOf(e);
      if (g == null || (g == Group.INLINED && !forClass && ChangeCatalog.isCalleeSide(e))) {
        continue;
      }
      byGroup.computeIfAbsent(g, k -> new ArrayList<>()).add(e);
    }
    List<ChangeGroup> result = new ArrayList<>();
    byGroup.forEach((g, list) -> {
      if (g == Group.REMOVED) {
        list.sort(Comparator.comparingInt(Event::bytesSaved).reversed());
      }
      long bytes = list.stream().mapToLong(Event::bytesSaved).sum();
      List<ChangeItem> items = list.stream().limit(maxItems).map(e -> item(e, root)).toList();
      result.add(new ChangeGroup(g.id, g.title, g.css, count(g, list, forClass),
          bytes > 0 ? "≈" + Fmt.bytes(bytes) + " saved (estimate)" : "", g.what, g.whySafe,
          g.effect, g.tradeOff, items, Math.max(0, list.size() - maxItems)));
    });
    return result;
  }

  private static final int MAX_REWRITES = 8;
  private static final java.util.regex.Pattern METHOD_LINE =
      java.util.regex.Pattern.compile("[\\w.$<>]+\\(.*\\)( ×\\d+)?");

  private ChangeItem item(Event e, String root) {
    Link target = e.target().kind() == TargetKind.PROGRAM || e.target().kind() == TargetKind.RESOURCE
        ? new Link(e.target().display(), null)
        : ctx.link(e.target().id(), root);
    List<String> lines = e.detail().lines().map(String::strip).filter(l -> !l.isEmpty())
        // The rewrites already name each method a call went to.
        .filter(l -> e.rewrites().isEmpty() || e.detail().strip().lines().findFirst().orElse("").endsWith(":")
            || !METHOD_LINE.matcher(l).matches())
        .toList();
    String summary = e.summary();
    if (!lines.isEmpty() && lines.get(0).endsWith(":")) {
      // A heading such as "Callers:" reads better after the summary than as a list item.
      summary = summary + ". " + lines.get(0);
      lines = lines.subList(1, lines.size());
    }
    if (lines.size() > MAX_DETAIL_LINES) {
      List<String> cut = new ArrayList<>(lines.subList(0, MAX_DETAIL_LINES));
      cut.add("… and " + (lines.size() - MAX_DETAIL_LINES) + " more");
      lines = cut;
    }
    List<Views.RewriteView> rewrites = new ArrayList<>();
    for (Event.Rewrite r : e.rewrites()) {
      if (rewrites.size() == MAX_REWRITES) {
        int rest = e.rewrites().subList(MAX_REWRITES, e.rewrites().size()).stream().mapToInt(Event.Rewrite::count).sum();
        rewrites.add(new Views.RewriteView("… and " + rest + " more", "", ""));
        break;
      }
      rewrites.add(new Views.RewriteView(r.before(), r.after(), r.count() > 1 ? "×" + r.count() : ""));
    }
    return new ChangeItem(target, summary, lines, e.evidence(),
        e.bytesSaved() > 0 ? "≈" + Fmt.bytes(e.bytesSaved()) : "", rewrites, impact(e));
  }

  /** With a profile: how hot the code the change touched was. */
  private String impact(Event e) {
    Profile profile = ctx.in.profile();
    if (profile == null || profile.totalSamples() == 0 || e.target().kind() != TargetKind.METHOD) {
      return "";
    }
    Profile.Samples s = profile.lookup(e.target().id());
    if (s.total() == 0) {
      return "Cold: not in any CPU sample of the profile, so the change only matters for size and startup.";
    }
    return String.format(java.util.Locale.ROOT,
        "Hot: on the stack in %s of %s CPU samples (%.1f%%), %s with the method itself running.",
        Fmt.count(s.total()), Fmt.count(profile.totalSamples()), 100.0 * s.total() / profile.totalSamples(),
        Fmt.count(s.self()));
  }

  private String count(Group g, List<Event> list, boolean forClass) {
    switch (g) {
      case REMOVED -> {
        Map<String, Integer> kinds = new LinkedHashMap<>();
        for (Event e : list) {
          String k = switch (e.target().kind()) {
            case CLASS -> "class";
            case METHOD -> "method";
            case FIELD -> "field";
            default -> "item";
          };
          kinds.merge(k, 1, Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        kinds.forEach((k, n) -> parts.add(plural(n, k)));
        return String.join(", ", parts);
      }
      case INLINED -> {
        int callerSites = 0;
        Set<String> callers = new HashSet<>();
        int calleeSites = 0;
        Set<String> callees = new HashSet<>();
        for (Event e : list) {
          if (ChangeCatalog.isCalleeSide(e)) {
            calleeSites += ChangeCatalog.callSites(e);
            callees.add(e.target().id());
          } else {
            callerSites += ChangeCatalog.callSites(e);
            callers.add(e.target().id());
          }
        }
        List<String> parts = new ArrayList<>();
        if (callerSites > 0) {
          parts.add(plural(callerSites, "call") + " inlined into " + plural(callers.size(), "method"));
        }
        if (forClass && calleeSites > 0) {
          parts.add(plural(callees.size(), "method") + " of this class inlined at "
              + plural(calleeSites, "call site"));
        }
        return String.join("; ", parts);
      }
      case SIMPLIFIED -> {
        return plural(list.size(), "method");
      }
      case SIDE_EFFECTS -> {
        return plural(list.stream().mapToInt(ChangeCatalog::callSites).sum(), "call");
      }
      case WRITE_ONLY -> {
        return plural(list.size(), "field");
      }
      case ACCESS -> {
        return plural(list.size(), "member");
      }
      case FINAL -> {
        int classes = 0;
        int methods = 0;
        for (Event e : list) {
          if (e.reasonCode().equals("final.class")) {
            classes++;
          } else {
            methods += ChangeCatalog.callSites(e);
          }
        }
        List<String> parts = new ArrayList<>();
        if (classes > 0) {
          parts.add(plural(classes, "class"));
        }
        if (methods > 0) {
          parts.add(plural(methods, "method"));
        }
        return String.join(", ", parts);
      }
      case STRIPPED -> {
        return plural(list.size(), "class");
      }
      case RENAMED -> {
        String classes = plural(list.size(), "class");
        if (!forClass && ctx.in.mapping() != null) {
          return classes + " and " + plural(ctx.in.mapping().renamedMemberCount(), "member");
        }
        return classes;
      }
      default -> {
        return plural(list.size(), "change");
      }
    }
  }

  // ---------------------------------------------------------------- instances

  InstanceSizeView instanceView(InstanceLayout.Change c, String root) {
    InstanceLayout.Fields b = c.before();
    InstanceLayout.Fields a = c.after();
    String fields = b.count() + " → " + a.count() + " instance fields (" + b.bytes() + " → "
        + a.bytes() + " bytes of field data)";
    String note = b.complete()
        ? ""
        : "Not counted: the fields inherited from " + JavaNames.className(b.librarySuper())
            + ", which are the same before and after. With them the totals are higher and"
            + " alignment can change the saving.";
    return new InstanceSizeView(ctx.link(c.cls(), root), fields,
        b.classic() + " B → " + a.classic() + " B", saved(c.classicSaved()),
        b.compact() + " B → " + a.compact() + " B", saved(c.compactSaved()), note);
  }

  private static String saved(int bytes) {
    return bytes > 0 ? "−" + bytes + " B per object" : "no change: alignment padding absorbs it";
  }

  // ------------------------------------------------------------------ overview

  /** Where the size reduction comes from, measured from the class files. */
  List<SavingRow> savings() {
    long total = 0;
    int removedClasses = 0;
    for (String cls : ctx.in.originals().keySet()) {
      total += ctx.statsBefore(cls).size();
      if (ctx.statsAfter(cls) == null) {
        removedClasses++;
      }
    }
    long[] saved = causes();
    String[][] labels = {
      {"Unused classes removed", plural(removedClasses, "class") + ", counted at their original size"},
      {"Bytecode of the remaining classes",
          "unused methods removed, calls inlined, code simplified"},
      {"Stack maps of the remaining classes",
          "verification frames, recomputed for every changed method: inlined code adds jump"
              + " targets, and each one needs a frame"},
      {"Debug info and metadata",
          "attributes stripped by the attribute policy, and those of removed members"},
      {"Constant pools",
          "shorter names, no more references to removed code, and no more names used only by"
              + " stripped attributes"},
      {"Class structure", "fewer entries in the field and method tables"}
    };
    long max = 1;
    for (long s : saved) {
      max = Math.max(max, s);
    }
    List<SavingRow> rows = new ArrayList<>();
    for (int i = 0; i < saved.length; i++) {
      long s = saved[i];
      if (s == 0) {
        continue;
      }
      String bytes = s > 0 ? "−" + Fmt.bytes(s) : "+" + Fmt.bytes(-s) + " (grew)";
      rows.add(new SavingRow(labels[i][0], labels[i][1], bytes,
          Fmt.pct(Math.abs(s), Math.max(1, total)) + "% of the input",
          s > 0 ? Fmt.pct(s, max) : 0));
    }
    return rows;
  }

  /** Bytes saved per cause, measured; negative where the output grew. */
  private long[] causes() {
    ClassFileStats keptBefore = ClassFileStats.EMPTY;
    ClassFileStats keptAfter = ClassFileStats.EMPTY;
    long removedBytes = 0;
    for (String cls : ctx.in.originals().keySet()) {
      ClassFileStats before = ctx.statsBefore(cls);
      ClassFileStats after = ctx.statsAfter(cls);
      if (after == null) {
        removedBytes += before.size();
      } else {
        keptBefore = keptBefore.plus(before);
        keptAfter = keptAfter.plus(after);
      }
    }
    return new long[] {
      removedBytes,
      keptBefore.code() - keptAfter.code(),
      keptBefore.stackMaps() - keptAfter.stackMaps(),
      (keptBefore.debug() + keptBefore.annotations() + keptBefore.otherAttributes())
          - (keptAfter.debug() + keptAfter.annotations() + keptAfter.otherAttributes()),
      keptBefore.constantPool() - keptAfter.constantPool(),
      keptBefore.structure() - keptAfter.structure()
    };
  }

  private static final String[] SHORT_CAUSES = {
    "Unused classes", "Bytecode", "Stack maps", "Debug info, metadata", "Constant pools", "Class structure"
  };

  /** The savings as a waterfall: input size, each cause, output size. */
  String savingsChart() {
    long before = 0;
    long after = 0;
    for (String cls : ctx.in.originals().keySet()) {
      before += ctx.statsBefore(cls).size();
      ClassFileStats a = ctx.statsAfter(cls);
      after += a == null ? 0 : a.size();
    }
    long[] saved = causes();
    List<Charts.Bar> rows = new ArrayList<>();
    rows.add(new Charts.Bar("Input", 0, before, "total", Fmt.bytes(before),
        "Input: " + Fmt.bytes(before) + " of class files"));
    double running = before;
    for (int i = 0; i < saved.length; i++) {
      long s = saved[i];
      if (s == 0) {
        continue;
      }
      String value = s > 0 ? "−" + Fmt.bytes(s) : "+" + Fmt.bytes(-s);
      rows.add(new Charts.Bar(SHORT_CAUSES[i], running, running - s, s > 0 ? "save" : "grow", value,
          SHORT_CAUSES[i] + ": " + value + " (" + Fmt.pct(Math.abs(s), Math.max(1, before)) + "% of the input)"));
      running -= s;
    }
    rows.add(new Charts.Bar("Output", 0, after, "total", Fmt.bytes(after),
        "Output: " + Fmt.bytes(after) + " of class files (" + Fmt.change(before, after) + ")"));
    return Charts.legend(List.of(
            new Charts.LegendItem("viz-total", "bar", "total"),
            new Charts.LegendItem("viz-save", "bar", "reduction"),
            new Charts.LegendItem("viz-grow", "bar", "growth")))
        + Charts.waterfall(rows, "Class file size from input to output, by cause",
            Charts.BYTES);
  }

  String savedTotal() {
    long before = 0;
    long after = 0;
    for (String cls : ctx.in.originals().keySet()) {
      before += ctx.statsBefore(cls).size();
      ClassFileStats a = ctx.statsAfter(cls);
      after += a == null ? 0 : a.size();
    }
    return Fmt.bytes(before) + " → " + Fmt.bytes(after) + " of uncompressed class files ("
        + Fmt.change(before, after) + ")";
  }

  /** What the run means in plain terms. */
  List<ImpactPoint> impact() {
    List<ImpactPoint> points = new ArrayList<>();
    ClassFileStats before = ClassFileStats.EMPTY;
    for (String c : ctx.in.originals().keySet()) {
      before = before.plus(ctx.statsBefore(c));
    }
    ClassFileStats after = ClassFileStats.EMPTY;
    for (String c : ctx.in.finalClasses().keySet()) {
      after = after.plus(ctx.statsAfter(c));
    }
    int classesBefore = ctx.in.originals().size();
    int classesAfter = ctx.in.finalClasses().size();
    if (classesAfter < classesBefore) {
      points.add(new ImpactPoint(plural(classesBefore - classesAfter, "fewer class", "fewer classes"),
          "for the JVM to load, verify and keep in metaspace at startup (" + classesBefore + " → "
              + classesAfter + ").", "removed.html"));
    }
    if (after.methods() < before.methods()) {
      points.add(new ImpactPoint(plural(before.methods() - after.methods(), "fewer method", "fewer methods"),
          "(" + before.methods() + " → " + after.methods() + "): less metadata, and fewer methods"
              + " for the JIT to profile and compile.", groupHref(Group.REMOVED)));
    }
    int sites = 0;
    Set<String> callers = new HashSet<>();
    for (Event e : ctx.events) {
      if (ChangeCatalog.groupOf(e) == Group.INLINED && !ChangeCatalog.isCalleeSide(e)) {
        sites += ChangeCatalog.callSites(e);
        callers.add(e.target().id());
      }
    }
    if (sites > 0) {
      points.add(new ImpactPoint(plural(sites, "call", "calls") + " inlined",
          "in " + plural(callers.size(), "method") + ": each is a method invocation that no longer"
              + " happens when that code runs.", groupHref(Group.INLINED)));
    }
    if (after.code() != before.code()) {
      points.add(new ImpactPoint(Fmt.change(before.code(), after.code()) + " bytecode",
          "(" + Fmt.bytes(before.code()) + " → " + Fmt.bytes(after.code()) + " of method code) to"
              + " interpret and compile.", "changes.html"));
    }
    long nowInlinable = ctx.events.stream().filter(e -> e.reasonCode().equals("jit.inline-limit.down")).count();
    long nowHotInlinable = ctx.events.stream().filter(e -> e.reasonCode().equals("jit.hot-inline-limit.down")).count();
    long grewPast = ctx.events.stream().filter(e -> e.reasonCode().endsWith(".up") && e.pass().equals("jit-limits")).count();
    if (nowInlinable + nowHotInlinable > 0) {
      points.add(new ImpactPoint(plural((int) (nowInlinable + nowHotInlinable), "method") + " now inlinable by the JIT",
          (nowInlinable > 0 ? plural((int) nowInlinable, "method") + " shrank to 35 bytes or less (inlined at any call site)" : "")
              + (nowInlinable > 0 && nowHotInlinable > 0 ? ", " : "")
              + (nowHotInlinable > 0 ? plural((int) nowHotInlinable, "method") + " to 325 bytes or less (inlined at hot call sites)" : "")
              + (grewPast > 0 ? "; " + plural((int) grewPast, "method") + " grew past a limit (see Advice)" : "") + ".",
          "advice.html"));
    }
    InstanceLayout.Change best = null;
    for (InstanceLayout.Change c : instanceChanges()) {
      if (best == null || c.classicSaved() > best.classicSaved()) {
        best = c;
      }
    }
    if (best != null) {
      String name = JavaNames.simpleName(best.cls());
      if (best.classicSaved() > 0) {
        points.add(new ImpactPoint(best.classicSaved() + " B smaller per object",
            "for " + name + " (" + best.before().classic() + " → " + best.after().classic()
                + " B per instance, estimated for 64-bit HotSpot with compressed references).",
            "changes.html#instances"));
      } else {
        points.add(new ImpactPoint("Fields removed",
            "from " + name + ", but its objects keep the same size: the space becomes alignment"
                + " padding.", "changes.html#instances"));
      }
    }
    if (ctx.in.mapping() != null && ctx.in.config().obfuscate()) {
      int classes = ctx.in.mapping().renamedClassCount();
      int members = ctx.in.mapping().renamedMemberCount();
      if (classes + members > 0) {
        points.add(new ImpactPoint(plural(classes + members, "name", "names") + " shortened",
            "(" + plural(classes, "class") + ", " + plural(members, "member")
                + "): keep the mapping file to read stack traces.", "mapping.html"));
      }
    }
    long debug = before.debug() - after.debug();
    if (debug > 0) {
      points.add(new ImpactPoint(Fmt.bytes(debug) + " of debug info removed",
          "Execution is unchanged; see the trade-offs of stripping metadata.",
          groupHref(Group.STRIPPED)));
    }
    long blocked = ctx.events.stream().filter(e -> e.kind() == EventKind.BLOCKED).count();
    if (blocked > 0) {
      points.add(new ImpactPoint(plural((int) blocked, "optimization", "optimizations") + " not done",
          "The Advice page says what blocked each one and how to unblock it.", "advice.html"));
    }
    return points;
  }

  // --------------------------------------------------------------------- class

  /** One sentence that says what happened to a class and what it was worth. */
  String classSummary(String cls) {
    String simple = JavaNames.simpleName(cls);
    ClassFileStats before = ctx.statsBefore(cls);
    ClassFileStats after = ctx.statsAfter(cls);
    if (after == null) {
      Event removal = ctx.removal(cls);
      String why = removal == null || removal.detail().isEmpty()
          ? "nothing reachable uses it."
          : lowerFirst(removal.detail().lines().findFirst().orElse(""));
      return simple + " was removed, saving " + Fmt.bytes(before.size()) + ": " + why;
    }
    ClassNode node = ctx.originalNode(cls);
    int removedMethods = 0;
    int inlinedAway = 0;
    int removedFields = 0;
    int writeOnly = 0;
    int renamedMembers = 0;
    for (MethodNode m : node.methods) {
      String id = Ids.method(cls, m.name, m.desc);
      String fate = ctx.memberFate(id);
      if (fate.equals("removed")) {
        removedMethods++;
      } else if (fate.equals("inlined")) {
        inlinedAway++;
      } else if (renamed(id)) {
        renamedMembers++;
      }
    }
    boolean instanceFieldRemoved = false;
    for (FieldNode f : node.fields) {
      String id = Ids.field(cls, f.name, f.desc);
      String fate = ctx.memberFate(id);
      if (fate.startsWith("removed")) {
        instanceFieldRemoved |= (f.access & Opcodes.ACC_STATIC) == 0;
        if (fate.equals("removed")) {
          removedFields++;
        } else {
          writeOnly++;
        }
      } else if (renamed(id)) {
        renamedMembers++;
      }
    }
    int calleeSites = 0;
    Set<String> callees = new HashSet<>();
    int callerSites = 0;
    Set<String> callers = new HashSet<>();
    int simplified = 0;
    int sideEffectCalls = 0;
    int widened = 0;
    boolean madeFinal = false;
    int finalMethods = 0;
    long stripped = 0;
    for (Event e : ctx.eventsOfClass(cls)) {
      Group g = ChangeCatalog.groupOf(e);
      if (g == null) {
        continue;
      }
      switch (g) {
        case INLINED -> {
          if (ChangeCatalog.isCalleeSide(e)) {
            calleeSites += ChangeCatalog.callSites(e);
            callees.add(e.target().id());
          } else {
            callerSites += ChangeCatalog.callSites(e);
            callers.add(e.target().id());
          }
        }
        case SIMPLIFIED -> simplified++;
        case SIDE_EFFECTS -> sideEffectCalls += ChangeCatalog.callSites(e);
        case ACCESS -> widened++;
        case FINAL -> {
          if (e.reasonCode().equals("final.class")) {
            madeFinal = true;
          } else {
            finalMethods += ChangeCatalog.callSites(e);
          }
        }
        case STRIPPED -> stripped += e.bytesSaved();
        default -> {}
      }
    }
    InstanceLayout.Change inst = instanceChange(cls);
    String perObject = inst != null && inst.classicSaved() > 0
        ? " (each object ≈" + inst.classicSaved() + " B smaller)" : "";

    List<String> parts = new ArrayList<>();
    if (removedMethods > 0) {
      parts.add(plural(removedMethods, "unused method") + " removed");
    }
    if (!callees.isEmpty()) {
      parts.add(plural(callees.size(), "method") + " inlined at " + plural(calleeSites, "call site")
          + (inlinedAway > 0 ? " (" + inlinedAway + " then removed)" : ""));
    }
    if (callerSites > 0) {
      parts.add(plural(callerSites, "call") + " inlined into " + countOf(callers.size(), "its methods"));
    }
    if (simplified > 0) {
      parts.add("code simplified in " + plural(simplified, "method"));
    }
    if (sideEffectCalls > 0) {
      parts.add(plural(sideEffectCalls, "call") + " without side effects removed");
    }
    if (removedFields > 0) {
      parts.add(plural(removedFields, "unused field") + " removed" + (writeOnly == 0 ? perObject : ""));
    }
    if (writeOnly > 0) {
      parts.add(plural(writeOnly, "write-only field") + " removed" + perObject);
    }
    if (!instanceFieldRemoved && !perObject.isEmpty()) {
      parts.add("objects ≈" + inst.classicSaved() + " B smaller (fields removed from a superclass)");
    }
    if (widened > 0) {
      parts.add("access widened on " + plural(widened, "member"));
    }
    if (madeFinal) {
      parts.add("made final");
    }
    if (finalMethods > 0) {
      parts.add(plural(finalMethods, "method") + " made final");
    }
    if (ctx.classFate(cls).equals("renamed")) {
      parts.add("renamed to " + JavaNames.simpleName(ctx.newClassName(cls)));
    }
    if (renamedMembers > 0) {
      parts.add(plural(renamedMembers, "member name") + " shortened");
    }
    if (stripped > 0) {
      parts.add("≈" + Fmt.bytes(stripped) + " of metadata stripped");
    }
    String head = simple + ": " + Fmt.bytes(before.size()) + " → " + Fmt.bytes(after.size())
        + " (" + Fmt.change(before.size(), after.size()) + ")";
    if (parts.isEmpty()) {
      return head + ". Nothing in it was changed.";
    }
    String sentence = head + ": " + joinAnd(parts) + ".";
    if (after.size() > before.size() && callerSites > 0) {
      sentence += " It grew because the bodies of the inlined methods were copied into it; the"
          + " program as a whole still got smaller.";
    }
    return sentence;
  }

  private String groupHref(Group g) {
    for (Event e : ctx.events) {
      if (ChangeCatalog.groupOf(e) == g) {
        return "changes.html#" + g.id;
      }
    }
    return "changes.html";
  }

  private boolean renamed(String id) {
    String newName = ctx.newMemberName(id);
    return newName != null && !newName.equals(Ids.memberName(id));
  }

  // ---------------------------------------------------------------- formatting

  static String plural(int n, String word) {
    if (n == 1) {
      return "1 " + word;
    }
    String p = word.endsWith("s") ? word + "es" : word + "s";
    return n + " " + p;
  }

  static String plural(int n, String one, String many) {
    return n + " " + (n == 1 ? one : many);
  }

  private static String countOf(int n, String what) {
    return n == 1 ? "1 of " + what : n + " of " + what;
  }

  private static String joinAnd(List<String> parts) {
    if (parts.size() == 1) {
      return parts.get(0);
    }
    return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
  }

  private static String lowerFirst(String s) {
    if (s.isEmpty() || (s.length() > 1 && Character.isUpperCase(s.charAt(1)))) {
      return s;
    }
    return Character.toLowerCase(s.charAt(0)) + s.substring(1);
  }
}
