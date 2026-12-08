package io.github.rrafols.ristretto.config;

import java.util.List;

/**
 * One member line inside a class specification, e.g. {@code public static void
 * main(java.lang.String[]);}, {@code <init>(...);}, {@code <fields>;} or {@code *;}.
 */
public record MemberSpec(
    Kind kind,
    NameMatcher annotation,
    int requiredAccess,
    int forbiddenAccess,
    NameMatcher name,
    TypeMatcher type,
    ArgsMatcher args,
    String text) {

  /** Member kinds. */
  public enum Kind {
    FIELD,
    METHOD,
    CONSTRUCTOR,
    ALL_FIELDS,
    ALL_METHODS,
    ALL_MEMBERS
  }

  /**
   * @param argTypes argument types as Java names ({@code int}, {@code java.lang.String[]})
   * @param returnType return type as a Java name
   */
  public boolean matchesMethod(
      int access,
      String methodName,
      List<String> argTypes,
      String returnType,
      List<String> annotationTypes) {
    if (methodName.equals("<clinit>")) {
      return false;
    }
    if (!accessMatches(access) || !annotationMatches(annotationTypes)) {
      return false;
    }
    return switch (kind) {
      case ALL_MEMBERS, ALL_METHODS -> true;
      case CONSTRUCTOR -> methodName.equals("<init>") && args.matches(argTypes);
      case METHOD ->
          !methodName.equals("<init>")
              && name.matches(methodName)
              && type.matches(returnType)
              && args.matches(argTypes);
      default -> false;
    };
  }

  public boolean matchesField(
      int access, String fieldName, String fieldType, List<String> annotationTypes) {
    if (!accessMatches(access) || !annotationMatches(annotationTypes)) {
      return false;
    }
    return switch (kind) {
      case ALL_MEMBERS, ALL_FIELDS -> true;
      case FIELD -> name.matches(fieldName) && type.matches(fieldType);
      default -> false;
    };
  }

  private boolean accessMatches(int access) {
    return (access & requiredAccess) == requiredAccess && (access & forbiddenAccess) == 0;
  }

  private boolean annotationMatches(List<String> annotationTypes) {
    return annotation == null || annotationTypes.stream().anyMatch(annotation::matches);
  }

  /** True if this spec names exactly one method or field (no wildcards). */
  public boolean isSpecific() {
    return (kind == Kind.METHOD || kind == Kind.FIELD)
        && !name.source().contains("*")
        && !name.source().contains("?");
  }
}
