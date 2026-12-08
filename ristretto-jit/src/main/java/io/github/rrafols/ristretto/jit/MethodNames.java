package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.journal.Ids;
import java.util.Map;
import java.util.Set;

/**
 * Translates the names the JVM reports back to the program's original names, so that both runs
 * can be compared method by method. For the original version this is the identity; for the
 * optimized one it undoes the renaming.
 */
public interface MethodNames {
  /** True if the class (as the JVM reports it, internal form) belongs to the program. */
  boolean isProgramClass(String observedClass);

  /** Original id of a method as the JVM reports it. */
  String originalMethod(String observedId);

  /** Names of the original program. */
  static MethodNames identity(Set<String> programClasses) {
    return new MethodNames() {
      @Override
      public boolean isProgramClass(String observedClass) {
        return programClasses.contains(observedClass);
      }

      @Override
      public String originalMethod(String observedId) {
        return observedId;
      }
    };
  }

  /**
   * Names of a renamed program.
   *
   * @param classes new class name to original class name
   * @param methods new method id to original method id
   */
  static MethodNames renamed(Map<String, String> classes, Map<String, String> methods) {
    return new MethodNames() {
      @Override
      public boolean isProgramClass(String observedClass) {
        return classes.containsKey(observedClass);
      }

      @Override
      public String originalMethod(String observedId) {
        String id = methods.get(observedId);
        if (id != null) {
          return id;
        }
        String owner = classes.get(Ids.owner(observedId));
        return owner == null ? observedId : owner + observedId.substring(Ids.owner(observedId).length());
      }
    };
  }
}
