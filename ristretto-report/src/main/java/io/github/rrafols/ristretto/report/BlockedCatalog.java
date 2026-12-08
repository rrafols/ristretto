package io.github.rrafols.ristretto.report;

import java.util.Map;

/**
 * For every reason an optimization can be blocked: a short label, what it costs, and what would
 * unblock it. The Advice page and the "Not done" cards on the Changes and class pages share it.
 */
final class BlockedCatalog {
  private BlockedCatalog() {}

  /**
   * @param label short name of the reason, e.g. "Contains a loop"
   * @param effect what staying blocked costs
   * @param unblock what would let Ristretto do it, or why nothing needs doing
   */
  record Entry(String label, String effect, String unblock) {}

  private static final String CALL_STAYS = "Each call keeps its invocation cost, and the method stays in the output.";

  private static final Map<String, Entry> ENTRIES = Map.ofEntries(
      Map.entry("inline.field-not-accessible", new Entry(
          "Field not accessible",
          "Each call keeps the cost of a method invocation in the interpreter and the bytes of the"
              + " accessor method.",
          "Add -allowaccessmodification (or --allow-access-modification) so Ristretto may widen"
              + " the field's access and inline the accessor: it only matters to code that"
              + " inspects modifiers by reflection. Without it, nested classes compiled for Java"
              + " 11+ are nestmates and can still be inlined, and package-private fields can be"
              + " inlined within their package.")),
      Map.entry("inline.class-init", new Entry(
          "Static initializer",
          "The call stays, so the class is initialized at the same moment as before.",
          "Prefer compile-time constants (static final primitives or Strings, which javac"
              + " inlines), or move state that needs initialization into a separate holder"
              + " class.")),
      Map.entry("inline.polymorphic", new Entry(
          "Several possible targets",
          "The JIT usually handles this at runtime, but the interpreter and startup pay for the"
              + " indirection, and the methods cannot be removed.",
          "Make classes and methods final where they are not meant to be extended, so the target"
              + " is known.")),
      Map.entry("inline.interface-call", new Entry(
          "Interface call",
          "The JIT usually handles this at runtime, but the interpreter and startup pay for the"
              + " indirection, and the methods cannot be removed.",
          "If the interface has a single implementation, consider whether the abstraction is"
              + " needed.")),
      Map.entry("inline.inaccessible", new Entry(
          "Uses members the caller cannot access",
          CALL_STAYS,
          "Add -allowaccessmodification so private fields can be widened when needed. Private"
              + " methods and lambdas are never widened: moving the logic into the class that"
              + " uses it, or making the helper static and package-private, helps.")),
      Map.entry("inline.has-handlers", new Entry(
          "try/catch inside a constructor call",
          CALL_STAYS,
          "Compute the argument into a local variable first if you want them inlined; the JIT"
              + " inlines hot methods at runtime regardless.")),
      Map.entry("inline.caller-too-large", new Entry(
          "Caller would grow too large",
          "None: the call stays as it is.",
          "Split the large callers into smaller methods.")),
      Map.entry("inline.huge-caller", new Entry(
          "Caller would pass 8000 bytes",
          "None: the calls stay as they are.",
          "Very large methods are worth splitting anyway; the JIT optimizes smaller methods better.")),
      Map.entry("inline.hot-inline-limit", new Entry(
          "Caller would pass C2's 325-byte limit",
          "None: the calls stay, and C2 can still inline them itself at hot call sites.",
          "Nothing to do. --level balanced inlines them.")),
      Map.entry("inline.has-loop", new Entry(
          "Contains a loop",
          "None at runtime. The methods stay in the output, so it is a little larger.",
          "Nothing to do. --level size inlines them anyway when size matters more.")),
      Map.entry("inline.loop-in-expression", new Entry(
          "Loop inside a constructor call",
          "Each call keeps its invocation cost, which is small next to the loop it runs.",
          "If you want them inlined, compute the argument into a local variable first"
              + " (int primes = countPrimes(n); new Result(primes)). Otherwise nothing to do.")),
      Map.entry("inline.version", new Entry(
          "Older class file version",
          CALL_STAYS,
          "Compile the calling classes with the same --release as the callee: newer bytecode"
              + " cannot be copied into an older class file.")),
      Map.entry("inline.needs-cast", new Entry(
          "Target declared in a subclass",
          CALL_STAYS,
          "Declare the variable or parameter with the implementing class's type, or move the"
              + " method up to the type used at the call site.")),
      Map.entry("inline.monitor", new Entry(
          "synchronized code",
          CALL_STAYS,
          "Nothing to do: Ristretto never copies synchronized blocks, so locking stays exactly"
              + " as written.")),
      Map.entry("inline.recursive", new Entry(
          "Recursive",
          CALL_STAYS,
          "Nothing to do: a method that calls itself cannot be copied into itself.")),
      Map.entry("inline.dirty-stack", new Entry(
          "Unusual bytecode",
          CALL_STAYS,
          "Nothing to do: the method leaves extra values on the operand stack when it returns,"
              + " which javac never does (it comes from another compiler or a bytecode tool).")),
      Map.entry("inline.unresolved", new Entry(
          "Field not found",
          CALL_STAYS,
          "Add the library that declares the field with --lib, so Ristretto can see it.")),
      Map.entry("field.write-only-blocked", new Entry(
          "Never read, but kept",
          "The field still takes space in every instance of its class.",
          "Check whether it is really needed; the reason above says what made removal unsafe.")));

  static Entry of(String reasonCode) {
    Entry e = ENTRIES.get(reasonCode);
    return e != null ? e : new Entry(reasonCode, "The code stays as it was.", "See the reason above.");
  }

  static boolean known(String reasonCode) {
    return ENTRIES.containsKey(reasonCode);
  }
}
