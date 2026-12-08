package io.github.rrafols.ristretto.config;

/**
 * A {@code -keep*} directive.
 *
 * @param origin file and line where the rule was declared
 * @param text the rule as written, for the report
 */
public record KeepRule(
    Kind kind,
    boolean allowShrinking,
    boolean allowOptimization,
    boolean allowObfuscation,
    ClassSpec spec,
    String origin,
    String text) {

  /** Which part of the matched classes the rule keeps. */
  public enum Kind {
    /** {@code -keep}: the class and the listed members. */
    KEEP,
    /** {@code -keepclassmembers}: the listed members, if the class is kept anyway. */
    KEEP_CLASS_MEMBERS,
    /** {@code -keepclasseswithmembers}: class and members, if all listed members exist. */
    KEEP_CLASSES_WITH_MEMBERS
  }
}
