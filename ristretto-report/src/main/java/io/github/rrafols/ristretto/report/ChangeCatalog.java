package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain-language explanation of every kind of change Ristretto makes: what it does, why it was
 * safe, what it changes at runtime and what it costs. Events are grouped by their reason code.
 */
final class ChangeCatalog {
  private ChangeCatalog() {}

  /** A type of change, with the reason codes that belong to it. */
  enum Group {
    REMOVED(
        "removed",
        "Unused code removed",
        "removed",
        List.of("shrink.unreachable", "shrink.unreachable-after-optimization"),
        "Classes, methods and fields that nothing reachable uses were deleted.",
        "Ristretto followed every call, field access and type reference from the entry points"
            + " (keep rules, the main class, service providers and reflection with constant"
            + " arguments). None of those paths uses these items, so no execution can reach them."
            + " Items marked \"after optimization\" became unused once their callers were inlined"
            + " or simplified.",
        "A smaller jar. Fewer classes for the JVM to load, verify and keep in metaspace, which"
            + " helps startup. Running code is not affected: removed code never ran.",
        "Code reached only through reflection with computed names, or called from outside the"
            + " program, is invisible to the analysis. Keep rules protect such code; the"
            + " Diagnostics page lists the reflection Ristretto could not resolve."),
    INLINED(
        "inlined",
        "Calls inlined",
        "inlined",
        List.of("inline.caller", "inline.callee", "inline.method"),
        "A method call was replaced by a copy of the called method's body.",
        "Each call had exactly one possible target: a static, private or final method, or the"
            + " only implementation among the classes the program instantiates. The copied code"
            + " is legal in the caller (every member it touches is accessible there, it uses no"
            + " monitors), its exception handlers come before the caller's so they still catch"
            + " first, class initialization happens in the same order,"
            + " and a null receiver still throws NullPointerException at the same point.",
        "One method invocation fewer every time that code runs: no frame to set up, no argument"
            + " passing. This matters most in the interpreter and before the JIT compiles the"
            + " caller. Methods used only through inlining disappear. Callers grow, and HotSpot's"
            + " JIT inlines a callee only below its own limits (35 bytes of bytecode, 325 bytes"
            + " for hot call sites), so smaller methods also help the JIT.",
        "Inlined code gets new line numbers in the caller, above the caller's own lines, so a"
            + " stack trace shows one frame where there were several. The mapping file records"
            + " which frames each of those lines stands for: the \"ristretto retrace\" command (or any"
            + " ProGuard/R8 retrace tool) restores the original trace. With --level size line"
            + " numbers are removed and inlined code is reported at the caller."),
    SIMPLIFIED(
        "simplified",
        "Code simplified",
        "simplified",
        List.of("peephole.simplified", "peephole.dead-code"),
        "Method bodies were rewritten locally: branches on constants folded, arithmetic on"
            + " constants computed ahead of time, values stored in a local variable only to be"
            + " read once used directly, unreachable instructions deleted.",
        "Each rewrite replaces a sequence of instructions with one that computes the same values"
            + " with the same side effects and exceptions. Integer arithmetic follows Java's"
            + " overflow rules, and a division by a constant zero is never folded, so it still"
            + " throws ArithmeticException.",
        "Fewer bytecodes to interpret and to compile. Smaller methods fit more easily under the"
            + " JIT's inlining limits.",
        "Eliminated local variables no longer appear in a debugger."),
    SIDE_EFFECTS(
        "side-effects",
        "Calls without side effects removed",
        "simplified",
        List.of("assume.no-side-effects"),
        "Calls to methods declared free of side effects (usually logging) were removed where"
            + " their result was not used.",
        "This relies on your -assumenosideeffects rules: Ristretto does not check that the"
            + " methods really have no effects.",
        "The calls no longer run, and methods used only by them become unused and are removed.",
        "If one of these methods does have an effect you rely on, such as a log line, it is"
            + " gone. Review the -assumenosideeffects rules if output is missing."),
    WRITE_ONLY(
        "write-only",
        "Write-only fields removed",
        "removed",
        List.of("field.write-only"),
        "Fields that are assigned but never read were deleted. Each store became a pop.",
        "No code in the program reads the field, and no reflection that Ristretto can see"
            + " refers to it. The assigned values are still computed, so any side effects of"
            + " computing them remain. Fields of Serializable classes and record components are"
            + " never removed this way.",
        "The stores no longer run. For instance fields every object of the class gets smaller:"
            + " the class pages estimate by how much.",
        "Debuggers and reflection no longer see the field. Keep it with a keep rule if code"
            + " outside the program reads it reflectively."),
    ACCESS(
        "access",
        "Access widened",
        "modified",
        List.of("access.widened"),
        "Private or package-private members were made public so that inlined code can use them"
            + " from another class.",
        "Only done because -allowaccessmodification is set, and only after every other check"
            + " for the inlining had passed. Widening access never turns a valid program into an"
            + " invalid one.",
        "It enables inlining that would otherwise be blocked. Nothing else changes at runtime.",
        "Encapsulation is weaker in the output: other code on the class path can now reach these"
            + " members. Avoid it for libraries that other code builds against."),
    FINAL(
        "final",
        "Made final",
        "modified",
        List.of("final.class", "final.methods"),
        "Classes that no class extends, and methods that no subclass overrides, were marked"
            + " final.",
        "In the program as given (a closed world) there is no subclass or override. Kept"
            + " classes and members are not touched, so code outside the program can still"
            + " extend what the keep rules expose.",
        "It documents the class hierarchy. HotSpot already derives this with class hierarchy"
            + " analysis, so the runtime gain on HotSpot is small; it helps other tools and"
            + " ahead-of-time compilers.",
        "Code outside the program can no longer extend these classes or override these"
            + " methods."),
    STRIPPED(
        "stripped",
        "Metadata stripped",
        "stripped",
        List.of("strip.attributes"),
        "Optional class file attributes were removed, as the attribute policy (-keepattributes)"
            + " allows.",
        "The JVM does not need these attributes to run the code. Local variable tables, generic"
            + " signatures, inner-class tables and annotations are for compilers, debuggers and"
            + " reflection. Everything listed in -keepattributes stays.",
        "Smaller class files and faster class loading. Execution is unchanged.",
        "Debuggers show fewer variable names. Reflection that reads generic types, inner-class"
            + " relations or annotations (some serialization and dependency injection libraries"
            + " do) sees less: keep those attributes with -keepattributes if you need them."),
    RENAMED(
        "renamed",
        "Names shortened",
        "renamed",
        List.of("mangle.class"),
        "Packages, classes, methods and fields got short names.",
        "Names that the JVM, libraries, reflection, serialization or keep rules depend on keep"
            + " their names (the Mapping page lists them with the reason). Methods that override"
            + " each other are renamed together.",
        "Smaller constant pools in every class that refers to a renamed item, which means"
            + " smaller files and a little less work when classes are loaded.",
        "Stack traces and logs show the short names. Keep the mapping file to translate them"
            + " back (retrace).");

    final String id;
    final String title;
    final String css;
    final List<String> codes;
    final String what;
    final String whySafe;
    final String effect;
    final String tradeOff;

    Group(String id, String title, String css, List<String> codes, String what, String whySafe,
        String effect, String tradeOff) {
      this.id = id;
      this.title = title;
      this.css = css;
      this.codes = codes;
      this.what = what;
      this.whySafe = whySafe;
      this.effect = effect;
      this.tradeOff = tradeOff;
    }
  }

  /** The group of a change event, or {@code null} for events that are not changes. */
  static Group groupOf(Event e) {
    if (e.kind() == EventKind.BLOCKED || e.kind() == EventKind.KEPT || e.kind() == EventKind.NOTE
        || e.kind() == EventKind.WARNING) {
      return null;
    }
    for (Group g : Group.values()) {
      if (g.codes.contains(e.reasonCode())) {
        return g;
      }
    }
    return null;
  }

  /**
   * True for inlining events recorded on the method that was inlined; the others are recorded on
   * the method the code was copied into.
   */
  static boolean isCalleeSide(Event e) {
    return e.reasonCode().equals("inline.callee")
        || (e.reasonCode().equals("inline.method") && e.summary().startsWith("Inlined at"));
  }

  private static final Pattern FIRST_NUMBER = Pattern.compile("(\\d+)");

  /** Number of call sites an inlining event covers, read from its summary. */
  static int callSites(Event e) {
    Matcher m = FIRST_NUMBER.matcher(e.summary());
    return m.find() ? Integer.parseInt(m.group(1)) : 1;
  }
}
