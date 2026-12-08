package io.github.rrafols.ristretto.config;

import java.util.List;
import java.util.Set;

/**
 * Decides which optional class file attributes survive. With an explicit {@code -keepattributes}
 * only matching attributes (plus those the JVM needs) are kept, as in ProGuard. Without it, the
 * optimization level decides.
 */
public final class AttributePolicy {

  /** Attributes required for correct execution; never stripped. */
  public static final Set<String> REQUIRED =
      Set.of(
          "Code",
          "StackMapTable",
          "ConstantValue",
          "BootstrapMethods",
          "NestHost",
          "NestMembers",
          "PermittedSubclasses",
          "Record",
          "Module",
          "ModulePackages",
          "ModuleMainClass");

  /** Stripped at every level unless explicitly kept: pure debug/compile-time information. */
  private static final Set<String> ALWAYS_STRIPPED_BY_DEFAULT =
      Set.of(
          "LocalVariableTable",
          "LocalVariableTypeTable",
          "SourceDebugExtension",
          "RuntimeInvisibleAnnotations",
          "RuntimeInvisibleParameterAnnotations",
          "RuntimeInvisibleTypeAnnotations",
          "Deprecated");

  /** Additionally stripped at {@link OptimizationLevel#SIZE}. */
  private static final Set<String> STRIPPED_FOR_SIZE =
      Set.of("LineNumberTable", "SourceFile", "MethodParameters");

  private final NameMatcher explicit;
  private final OptimizationLevel level;

  private AttributePolicy(NameMatcher explicit, OptimizationLevel level) {
    this.explicit = explicit;
    this.level = level;
  }

  public static AttributePolicy of(Configuration config, OptimizationLevel level) {
    List<String> patterns = config.keepAttributes();
    NameMatcher explicit =
        patterns == null
            ? null
            : NameMatcher.simpleNames(patterns.isEmpty() ? "*" : String.join(",", patterns));
    return new AttributePolicy(explicit, level);
  }

  public static AttributePolicy keepAll() {
    return new AttributePolicy(NameMatcher.simpleNames("*"), OptimizationLevel.BALANCED);
  }

  public boolean keeps(String attribute) {
    if (REQUIRED.contains(attribute)) {
      return true;
    }
    if (explicit != null) {
      return explicit.matches(attribute);
    }
    if (ALWAYS_STRIPPED_BY_DEFAULT.contains(attribute)) {
      return false;
    }
    return !(level == OptimizationLevel.SIZE && STRIPPED_FOR_SIZE.contains(attribute));
  }

  public boolean isExplicit() {
    return explicit != null;
  }

  public String describe() {
    return explicit != null
        ? "-keepattributes " + explicit.source()
        : "defaults for level " + level.name().toLowerCase(java.util.Locale.ROOT);
  }
}
