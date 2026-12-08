package io.github.rrafols.ristretto.config;

import java.util.List;
import org.objectweb.asm.Opcodes;

/**
 * The class part of a keep rule: {@code [@Annotation] [modifiers] class|interface|enum|@interface
 * name [extends|implements [@Annotation] name] [{ members }]}.
 */
public record ClassSpec(
    NameMatcher annotation,
    int requiredAccess,
    int forbiddenAccess,
    ClassType type,
    boolean typeNegated,
    NameMatcher name,
    NameMatcher extendsAnnotation,
    NameMatcher extendsName,
    List<MemberSpec> members,
    String text) {

  /** The keyword used in the rule. {@code class} matches any class or interface. */
  public enum ClassType {
    CLASS,
    INTERFACE,
    ENUM,
    ANNOTATION
  }

  /**
   * Matches everything except the {@code extends} clause (which needs the hierarchy).
   *
   * @param className dotted class name
   * @param annotationTypes dotted names of the annotations on the class
   */
  public boolean matchesHeader(int access, String className, List<String> annotationTypes) {
    if ((access & requiredAccess) != requiredAccess || (access & forbiddenAccess) != 0) {
      return false;
    }
    boolean typeOk =
        switch (type) {
          case CLASS -> true;
          case INTERFACE -> (access & Opcodes.ACC_INTERFACE) != 0;
          case ENUM -> (access & Opcodes.ACC_ENUM) != 0;
          case ANNOTATION -> (access & Opcodes.ACC_ANNOTATION) != 0;
        };
    if (typeOk == typeNegated) {
      return false;
    }
    if (annotation != null && annotationTypes.stream().noneMatch(annotation::matches)) {
      return false;
    }
    return name.matches(className);
  }
}
