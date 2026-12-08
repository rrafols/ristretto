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

  /** The id the JVM uses for an original method (its new name in a renamed program). */
  default String observedMethod(String originalId) {
    return originalId;
  }

  /**
   * "Class.method" in original names, for a class (internal form) and method name as the JVM
   * prints them without a descriptor.
   */
  default String displayName(String observedClass, String observedMethod) {
    return simpleName(observedClass) + "." + observedMethod;
  }

  static String simpleName(String internalClass) {
    String s = internalClass.substring(internalClass.lastIndexOf('/') + 1);
    return s.substring(s.lastIndexOf('.') + 1);
  }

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

      private Map<String, String> inverse;

      @Override
      public String originalMethod(String observedId) {
        String id = methods.get(observedId);
        if (id != null) {
          return id;
        }
        String owner = classes.get(Ids.owner(observedId));
        return owner == null ? observedId : owner + observedId.substring(Ids.owner(observedId).length());
      }

      @Override
      public synchronized String observedMethod(String originalId) {
        if (inverse == null) {
          inverse = new java.util.HashMap<>();
          methods.forEach((observed, original) -> inverse.put(original, observed));
        }
        return inverse.getOrDefault(originalId, originalId);
      }

      @Override
      public String displayName(String observedClass, String observedMethod) {
        // Renamed overloads can share a name: name every original candidate.
        String prefix = observedClass + "#" + observedMethod + "(";
        java.util.Set<String> found = new java.util.TreeSet<>();
        for (Map.Entry<String, String> e : methods.entrySet()) {
          if (e.getKey().startsWith(prefix)) {
            String original = e.getValue();
            found.add(MethodNames.simpleName(Ids.owner(original)) + "." + Ids.memberName(original));
          }
        }
        if (!found.isEmpty()) {
          return String.join(" or ", found);
        }
        String cls = classes.getOrDefault(observedClass, observedClass);
        return MethodNames.simpleName(cls) + "." + observedMethod;
      }
    };
  }
}
