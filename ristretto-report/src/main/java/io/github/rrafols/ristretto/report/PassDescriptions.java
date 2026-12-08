package io.github.rrafols.ristretto.report;

import java.util.Map;

/** Longer explanations of each pass, shown on the Passes page. */
final class PassDescriptions {
  private PassDescriptions() {}

  static final Map<String, String> TEXT = Map.of(
      "shrink",
      "Starts from the entry points (keep rules, Main-Class, service providers, constant"
          + " reflection) and follows every call, field access and type reference. Virtual calls"
          + " only reach classes that are actually instantiated (Rapid Type Analysis). Everything"
          + " not reached is removed. It runs again after every optimization round, because"
          + " optimizations make more code unreachable.",
      "assume-no-side-effects",
      "Removes calls to methods declared free of side effects with -assumenosideeffects (typically"
          + " logging) when their result is not used.",
      "inline-trivial",
      "Replaces calls to getters, setters, methods returning a constant and empty methods with"
          + " their body. Only calls with a single possible target are inlined, and only when the"
          + " result is legal in the caller and keeps class initialization order. Inlining a"
          + " method returning a constant enables branch folding in the peephole pass.",
      "inline-methods",
      "Inlines small methods, and methods called from a single place, into their callers. The"
          + " arguments are stored in fresh local variables, a null check keeps the"
          + " NullPointerException of an instance call, and every return becomes a jump to the"
          + " end. Calls are inlined only when the target is unique, the copied code is legal"
          + " in the caller, and class initialization order is preserved.",
      "peephole",
      "Local rewrites: branches on constants are folded, values pushed only to be popped are"
          + " removed, integer arithmetic on constants is computed ahead of time, a value stored"
          + " in a local variable and read only once is used directly, jump chains are"
          + " shortened, and code that can never run is deleted.",
      "write-only-fields",
      "Fields that are written but never read are removed; the stores become pops, so the"
          + " computed values and their side effects are preserved.",
      "make-final",
      "Classes with no subclasses and methods with no overrides are marked final: a closed-world"
          + " fact that documents the program and lets the JIT skip hierarchy checks.",
      "strip-attributes",
      "Removes optional class file attributes (local variable tables, invisible annotations, and"
          + " at level 'size' line numbers and source file names) according to the attribute"
          + " policy.",
      "mangle",
      "Renames packages, classes, methods and fields to short names. Methods that override each"
          + " other get the same name; names that the JVM, libraries, reflection or keep rules"
          + " depend on are kept. A ProGuard-compatible mapping file allows retracing.");
}
