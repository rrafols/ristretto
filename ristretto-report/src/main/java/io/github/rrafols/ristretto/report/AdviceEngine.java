package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.config.KeepRule;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.TargetKind;
import io.github.rrafols.ristretto.model.InputSummary;
import io.github.rrafols.ristretto.report.Views.AdviceView;
import io.github.rrafols.ristretto.report.Views.Link;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Turns what happened during the run into actionable advice: what was found, why it matters, and
 * how to avoid it in the source code or configuration.
 */
final class AdviceEngine {
  private static final int MAX_TARGETS = 12;
  private static final List<String> SEVERITIES = List.of("high", "medium", "low", "info");

  private final ReportContext ctx;
  private final String root;
  private final List<AdviceView> out = new ArrayList<>();

  private AdviceEngine(ReportContext ctx, String root) {
    this.ctx = ctx;
    this.root = root;
  }

  static List<AdviceView> advise(ReportContext ctx) {
    AdviceEngine engine = new AdviceEngine(ctx, "");
    engine.verification();
    engine.missingClasses();
    engine.dynamicReflection();
    engine.classNames();
    engine.unusedInputs();
    engine.mostlyUnusedPackages();
    engine.deadCode();
    engine.writeOnlyFields();
    engine.keepRules();
    engine.inliningBlocked();
    engine.jitLimits();
    engine.becameUnused();
    engine.debugInfo();
    engine.keptPackages();
    engine.inputWarnings();
    engine.out.sort(Comparator.comparingInt(a -> SEVERITIES.indexOf(a.severity())));
    return engine.out;
  }

  private void add(
      String severity, String category, String title, String what, String why, String how, List<String> ids) {
    List<Link> targets = new ArrayList<>();
    for (String id : ids.stream().limit(MAX_TARGETS).toList()) {
      targets.add(ctx.link(id, root));
    }
    out.add(new AdviceView(severity, category, title, what, why, how, targets, Math.max(0, ids.size() - MAX_TARGETS)));
  }

  private List<Event> events(EventKind kind, Predicate<Event> filter) {
    return ctx.events.stream().filter(e -> e.kind() == kind && filter.test(e)).toList();
  }

  private static List<String> ids(List<Event> events) {
    return events.stream().map(e -> e.target().id()).distinct().toList();
  }

  // -------------------------------------------------------------------- rules

  private void verification() {
    if (!ctx.in.verifyErrors().isEmpty()) {
      add("high", "Correctness", "The output failed bytecode verification",
          ctx.in.verifyErrors().size() + " method(s) did not pass the verifier (see Diagnostics).",
          "The JVM would reject these classes with a VerifyError when loading them.",
          "Run again with --no-optimize to see if an optimization caused it, and please report the"
              + " problem with a minimal input so it can be fixed.",
          List.of());
    }
  }

  private void missingClasses() {
    List<Event> missing = events(EventKind.WARNING, e -> e.reasonCode().equals("missing.class"));
    if (!missing.isEmpty()) {
      add("high", "Configuration", missing.size() + " referenced class(es) are missing",
          "Code in the input refers to classes that are neither in the input nor in the libraries.",
          "Ristretto cannot see what those classes do, so it may remove or rename things they"
              + " use. If the code runs, it will fail with NoClassDefFoundError.",
          "Pass the jars that contain them with --lib (libraries are read but never changed). If"
              + " the code path is never used (optional integrations), silence it with -dontwarn.",
          ids(missing));
    }
  }

  private void dynamicReflection() {
    List<Event> dynamic = events(EventKind.WARNING, e -> e.reasonCode().equals("reflection.dynamic"));
    if (!dynamic.isEmpty()) {
      add("high", "Reflection", dynamic.size() + " method(s) use reflection with computed names",
          "Class or member names are computed at runtime (not string constants).",
          "Anything accessed this way is invisible to the analysis: it may be removed or renamed,"
              + " which breaks at runtime with ClassNotFoundException or NoSuchMethodException.",
          "Add -keep rules for what is accessed, or avoid reflection: use direct references,"
              + " ServiceLoader (META-INF/services is handled automatically) or constant names"
              + " (Class.forName(\"x.Y\") is detected and kept automatically).",
          ids(dynamic));
    }
  }

  private void classNames() {
    List<Event> readers = events(EventKind.WARNING, e -> e.reasonCode().equals("reflection.class-name"));
    if (!readers.isEmpty()) {
      add("medium", "Obfuscation", readers.size() + " method(s) read class names at runtime",
          "They call Class.getName(), getSimpleName() or similar. After renaming, these return"
              + " the new, short names.",
          "Output that shows, logs or stores class names changes (e.g. \"circle\" becomes \"b\"),"
              + " and names persisted by an older version no longer match.",
          "If the names matter, keep them: -keepnames class com.example.model.** (classes are"
              + " still shrunk and optimized, only their names are kept). Otherwise use an explicit"
              + " label (a method or an enum) instead of the class name.",
          ids(readers));
    }
  }

  private void unusedInputs() {
    if (ctx.in.inputSummaries().size() < 2) {
      return;
    }
    for (InputSummary s : ctx.in.inputSummaries()) {
      List<String> classes = ctx.in.originals().entrySet().stream()
          .filter(e -> e.getValue().origin().equals(s.origin()))
          .map(Map.Entry::getKey)
          .toList();
      long removed = classes.stream().filter(c -> !ctx.in.finalClasses().containsKey(c)).count();
      if (classes.size() >= 5 && removed * 100 >= classes.size() * 50L) {
        int pct = Fmt.pct(removed, classes.size());
        add(pct >= 80 ? "medium" : "low", "Dependencies",
            pct + "% of " + s.origin() + " is unused",
            removed + " of " + classes.size() + " classes from " + s.origin() + " are never used.",
            "Unused dependency code still costs download size, class loading, security patching"
                + " and license review.",
            "If only a small part of this dependency is used, look for a smaller library, a more"
                + " specific artifact, or copy the few functions you need. If it is entirely"
                + " unused, remove the dependency.",
            classes.stream().filter(c -> !ctx.in.finalClasses().containsKey(c)).toList());
      }
    }
  }

  private void mostlyUnusedPackages() {
    Map<String, int[]> packages = new TreeMap<>();
    for (String cls : ctx.in.originals().keySet()) {
      int[] c = packages.computeIfAbsent(JavaNames.packageName(cls), k -> new int[2]);
      c[0]++;
      if (!ctx.in.finalClasses().containsKey(cls)) {
        c[1]++;
      }
    }
    List<String> mostlyUnused = new ArrayList<>();
    packages.forEach((pkg, c) -> {
      if (c[0] >= 8 && c[1] * 100 >= c[0] * 75L && c[1] < c[0]) {
        mostlyUnused.add(pkg);
      }
    });
    if (!mostlyUnused.isEmpty()) {
      List<String> ids = new ArrayList<>();
      for (String pkg : mostlyUnused) {
        ctx.in.originals().keySet().stream()
            .filter(c -> JavaNames.packageName(c).equals(pkg) && ctx.in.finalClasses().containsKey(c))
            .findFirst()
            .ifPresent(ids::add);
      }
      add("low", "Dependencies", mostlyUnused.size() + " package(s) are mostly unused",
          "In " + String.join(", ", mostlyUnused.stream().map(JavaNames::className).toList())
              + " at least 75% of the classes were removed.",
          "A package that is mostly dead code is often a sign of a feature or a dependency that"
              + " is no longer needed.",
          "Check whether the remaining classes (listed below) could move elsewhere, so the rest"
              + " can be deleted from the sources.",
          ids);
    }
  }

  private void deadCode() {
    List<Event> removed = events(EventKind.REMOVED,
        e -> e.round() == 0 && e.target().kind() == TargetKind.METHOD
            && ctx.in.finalClasses().containsKey(e.target().ownerClass())
            && !ctx.isCompilerGenerated(e.target().id()));
    if (removed.isEmpty()) {
      return;
    }
    List<Event> sorted = new ArrayList<>(removed);
    sorted.sort(Comparator.comparingInt(Event::bytesSaved).reversed());
    int bytes = removed.stream().mapToInt(Event::bytesSaved).sum();
    add(removed.size() >= 20 ? "medium" : "low", "Dead code",
        removed.size() + " unused method(s) in classes that are otherwise used",
        "These methods are never called from any entry point (≈" + Fmt.bytes(bytes) + ").",
        "Dead code is removed from the output, but it still costs compile time, review effort and"
            + " maintenance, and it can hide bugs.",
        "Delete them from the sources (largest first below). If some are called by frameworks"
            + " through reflection, add -keep rules instead, otherwise they will be missing at"
            + " runtime.",
        ids(sorted));
  }

  private void writeOnlyFields() {
    List<Event> fields = events(EventKind.REMOVED, e -> e.reasonCode().equals("field.write-only"));
    if (!fields.isEmpty()) {
      add("medium", "Dead code", fields.size() + " field(s) are assigned but never read",
          "Their values are computed and stored, but nothing ever reads them.",
          "This is usually a leftover from a refactoring, or a bug (a value meant to be used).",
          "Remove the fields and, if possible, the code that computes their values. If they are"
              + " read through reflection (JSON mappers, ORMs), keep them with a -keepclassmembers"
              + " rule.",
          ids(fields));
    }
    List<Event> blocked = events(EventKind.BLOCKED, e -> e.reasonCode().equals("field.write-only-blocked"));
    if (!blocked.isEmpty()) {
      add("info", "Dead code", blocked.size() + " never-read field(s) could not be removed",
          "These fields are never read, but removing them could change behaviour (volatile,"
              + " serialized, record components, or class initialization order).",
          "They still take space in every instance of their class.",
          "Check whether they are really needed; each event explains the specific reason.",
          ids(blocked));
    }
  }

  private void keepRules() {
    List<String> unused = new ArrayList<>();
    for (Map.Entry<KeepRule, Set<String>> e : ctx.in.keep().ruleMatches().entrySet()) {
      KeepRule rule = e.getKey();
      int matches = e.getValue().size();
      if (matches == 0) {
        unused.add(rule.text() + "  (" + rule.origin() + ")");
      } else if (matches > 50 && (rule.text().contains("**") || rule.text().contains("*;"))) {
        add("medium", "Configuration", "A broad keep rule pins " + matches + " items",
            rule.text() + "  (" + rule.origin() + ")",
            "Everything this rule matches can no longer be removed, optimized or renamed, even if"
                + " it is never used.",
            "Narrow the rule to the classes and members that are really accessed by reflection or"
                + " from outside; use allowshrinking/allowobfuscation modifiers where names do not"
                + " matter.",
            new ArrayList<>(e.getValue()));
      }
    }
    if (!unused.isEmpty()) {
      add("medium", "Configuration", unused.size() + " keep rule(s) match nothing",
          String.join("\n", unused),
          "A rule that matches nothing is usually a typo or refers to code that no longer exists;"
              + " what it was meant to protect may be removed.",
          "Fix the class names (rules use dots, inner classes use $) or delete the rule.",
          List.of());
    }
  }

  /** Methods that grew past one of HotSpot's size limits (journaled by the core). */
  private void jitLimits() {
    List<Event> huge = ctx.events.stream().filter(e -> e.reasonCode().equals("jit.huge-method.up")).toList();
    if (!huge.isEmpty()) {
      add("high", "JIT", huge.size() + " method(s) grew too large for the JIT to compile",
          "Inlining made these methods larger than 8000 bytes of bytecode (HugeMethodLimit). HotSpot"
              + " never compiles such methods: they run in the interpreter.",
          "If any of them is hot, the program can become many times slower.",
          "Exclude their callees from inlining (-keep,allowshrinking, or a lower --level), or split"
              + " the method. Run with --jit to measure the effect.",
          ids(huge));
    }
    List<Event> hot = ctx.events.stream().filter(e -> e.reasonCode().equals("jit.hot-inline-limit.up")).toList();
    if (!hot.isEmpty()) {
      add("medium", "JIT", hot.size() + " method(s) grew past C2's inlining limit",
          "Inlining made these methods larger than 325 bytes of bytecode (FreqInlineSize). C2 does"
              + " not inline methods that size into their callers, even at hot call sites.",
          "Where one of them was inlined by C2 before, its callers now pay for a call. Often"
              + " harmless (the method does enough work), sometimes a measurable slowdown.",
          "Check the Runtime page (--jit) for \"C2 no longer inlines\" findings. --level speed"
              + " keeps callers smaller.",
          ids(hot));
    }
    List<Event> small = ctx.events.stream().filter(e -> e.reasonCode().equals("jit.inline-limit.up")).toList();
    if (!small.isEmpty()) {
      add("info", "JIT", small.size() + " method(s) grew past 35 bytes",
          "These methods are now over 35 bytes of bytecode (MaxInlineSize), so the JIT inlines them"
              + " only at call sites it sees as hot.",
          "Cold call sites keep a call. Rarely matters.",
          "Nothing to do in most cases.",
          ids(small));
    }
  }

  private void inliningBlocked() {
    Map<String, List<Event>> byReason = new LinkedHashMap<>();
    for (Event e : events(EventKind.BLOCKED, e -> e.reasonCode().startsWith("inline."))) {
      byReason.computeIfAbsent(e.reasonCode(), k -> new ArrayList<>()).add(e);
    }
    byReason.forEach((reason, list) -> {
      switch (reason) {
        case "inline.field-not-accessible" -> add("low", "Inlining",
            list.size() + " accessor(s) could not be inlined: field not accessible",
            "Getters/setters whose field is private (or package-private) cannot be replaced by a"
                + " direct field access in callers from other classes.",
            "Each call keeps the cost of a method invocation in the interpreter and the bytes of"
                + " the accessor method.",
            "Add -allowaccessmodification (or --allow-access-modification) so Ristretto may widen"
                + " the field's access and inline the accessor: it only matters to code that"
                + " inspects modifiers by reflection. Without it, nested classes compiled for Java"
                + " 11+ are nestmates and can still be inlined, and package-private fields can be"
                + " inlined within their package.",
            ids(list));
        case "inline.class-init" -> add("low", "Inlining",
            list.size() + " method(s) not inlined because of static initializers",
            "Calling these static methods may trigger class initialization, so the call cannot be"
                + " removed without changing when that code runs.",
            "Static initializers also slow down startup and make code order-dependent.",
            "Prefer compile-time constants (static final primitives or Strings, which javac"
                + " inlines), or move state that needs initialization into a separate holder"
                + " class.",
            ids(list));
        case "inline.polymorphic", "inline.interface-call" -> add("info", "Inlining",
            list.size() + " trivial method(s) are called polymorphically",
            "They are only reached through overridable or interface calls, so the target is not"
                + " known statically.",
            "The JIT usually handles this at runtime, but the interpreter and startup pay for the"
                + " indirection, and the methods cannot be removed.",
            "If an interface has a single implementation, consider whether the abstraction is"
                + " needed; make classes and methods final where they are not meant to be"
                + " extended.",
            ids(list));
        case "inline.inaccessible" -> add("low", "Inlining",
            list.size() + " method(s) not inlined: their body uses members the caller cannot access",
            "Small or single-use methods are copied into their callers, but these use private"
                + " fields, private methods or lambdas of their own class.",
            "Each call keeps its invocation cost, and the method cannot be removed.",
            "Add -allowaccessmodification so private fields can be widened when needed. Private"
                + " methods and lambdas are never widened: moving the logic into the class that"
                + " uses it, or making the helper static and package-private, helps.",
            ids(list));
        case "inline.has-handlers" -> add("info", "Inlining",
            list.size() + " method(s) with try/catch not inlined into a constructor call",
            "These methods have exception handlers and are called while an object is being"
                + " constructed, e.g. new Result(parse(s)). A handler starts with an empty operand"
                + " stack, so Ristretto moves the waiting values to locals first; an object whose"
                + " constructor has not run cannot be moved, so these calls stay.",
            "Each call keeps its invocation cost.",
            "Compute the argument into a local variable first if you want them inlined; the JIT"
                + " inlines hot methods at runtime regardless.",
            ids(list));
        case "inline.caller-too-large" -> add("medium", "Inlining",
            list.size() + " inlining(s) skipped to keep callers compilable",
            "Inlining would have made the caller larger than the JIT compiles comfortably"
                + " (HotSpot does not compile methods over 8000 bytes of bytecode).",
            "Very large methods run interpreted or are optimized poorly.",
            "Split the large callers listed below into smaller methods.",
            ids(list));
        case "inline.huge-caller" -> add("info", "Inlining",
            list.size() + " call(s) not inlined to keep the caller compilable",
            "Inlining them would have made the caller larger than 8000 bytes of bytecode, the size"
                + " above which HotSpot never compiles a method (HugeMethodLimit).",
            "None: the calls stay as they are.",
            "Very large methods are worth splitting anyway; the JIT optimizes smaller methods better.",
            ids(list));
        case "inline.hot-inline-limit" -> add("info", "Inlining",
            list.size() + " call(s) not inlined to keep the caller under C2's inlining limit",
            "With --level speed, Ristretto does not grow a method past 325 bytes of bytecode"
                + " (FreqInlineSize) if it was below: C2 would stop inlining it into its callers.",
            "None: the calls stay, and C2 can still inline them itself at hot call sites.",
            "Nothing to do. --level balanced inlines them.",
            ids(list));
        case "inline.has-loop" -> add("info", "Inlining",
            list.size() + " method(s) with loops left as calls",
            "These methods contain a loop, so calling them costs little next to the work they do."
                + " Inlined, the loop could only be compiled by the JIT as part of the caller"
                + " (on-stack replacement), together with the caller's colder code; on the"
                + " hot-path example that caused deoptimizations and made the program 8% slower.",
            "None at runtime. The methods stay in the output, so it is a little larger.",
            "Nothing to do. --level size inlines them anyway when size matters more.",
            ids(list));
        case "inline.loop-in-expression" -> add("low", "Inlining",
            list.size() + " method(s) with loops not inlined into a constructor call",
            "These methods contain a loop and are called while an object is being constructed,"
                + " e.g. new Result(countPrimes(n)). Ristretto normally moves the values waiting on"
                + " the operand stack to local variables so the inlined loop runs on an empty stack"
                + " (HotSpot cannot compile a loop on the stack, OSR, otherwise). An object whose"
                + " constructor has not run yet cannot be moved to a local, so these calls stay.",
            "Each call keeps its invocation cost, which is small next to the loop it runs.",
            "If you want them inlined, compute the argument into a local variable first"
                + " (int primes = countPrimes(n); new Result(primes)). Otherwise nothing to do.",
            ids(list));
        default -> add("info", "Inlining", list.size() + " inlining opportunities were blocked",
            "Reason: " + reason, "See each event for details.", "See each event for details.",
            ids(list));
      }
    });
  }

  private void becameUnused() {
    List<Event> later = events(EventKind.REMOVED,
        e -> e.round() > 0 && e.reasonCode().equals("shrink.unreachable-after-optimization"));
    if (!later.isEmpty()) {
      add("info", "Optimization", later.size() + " item(s) became unused after optimizations",
          "Inlining and constant folding removed every use of these classes and members, so the"
              + " second shrinking round deleted them.",
          "This is the optimizer working as intended (e.g. accessors replaced by field accesses,"
              + " debug-only code behind constant flags).",
          "Nothing to do. If many of them are accessors of private nested classes, plain fields"
              + " would make the source simpler too.",
          ids(later));
    }
  }

  private void debugInfo() {
    long debug = 0;
    long total = 0;
    for (byte[] bytes : ctx.in.finalClasses().values()) {
      ClassFileStats s = ClassFileStats.parse(bytes);
      debug += s.debug();
      total += s.size();
    }
    if (total > 0 && debug * 100 >= total * 5) {
      add("info", "Size", "Debug information is " + Fmt.pct(debug, total) + "% of the output",
          "Line numbers and source file names (" + Fmt.bytes(debug) + ") were kept so stack traces"
              + " stay readable.",
          "They are not needed to run the program.",
          "Use --level size to strip them. Keep the mapping file to translate stack traces back"
              + " (obfuscated names and inlined frames) with \"ristretto retrace\" or any"
              + " ProGuard-compatible retrace tool.",
          List.of());
    }
  }

  private void keptPackages() {
    if (ctx.in.mapping() == null) {
      return;
    }
    List<String> packages = ctx.in.mapping().keptReasons().entrySet().stream()
        .filter(e -> e.getKey().startsWith("package:") && e.getValue().contains("resource"))
        .map(e -> JavaNames.className(e.getKey().substring(8)))
        .toList();
    if (!packages.isEmpty()) {
      add("info", "Renaming", packages.size() + " package(s) kept their names because of resources",
          String.join(", ", packages),
          "Resources next to classes are often loaded with relative paths"
              + " (getResource(\"x.properties\")), which would break if the package were renamed.",
          "Load resources with absolute paths (/com/example/x.properties) or move them to a"
              + " dedicated folder, then the classes in these packages can be renamed too.",
          List.of());
    }
  }

  private void inputWarnings() {
    for (Event e : events(EventKind.WARNING, e -> e.reasonCode().startsWith("input."))) {
      add("low", "Input", e.summary(), e.detail(), "", "", List.of());
    }
  }
}
