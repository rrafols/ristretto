package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;

/**
 * Static calls and static field accesses trigger class initialization. Removing them is only safe
 * if the class is certainly initialized already, or has no initializer at all.
 */
final class InitSafety {
  private InitSafety() {}

  /** Library superclasses the JVM initializes while booting: initializing them again is a no-op. */
  private static final java.util.Set<String> INITIALIZED_AT_STARTUP =
      java.util.Set.of(
          "java/lang/Object",
          "java/lang/Record",
          "java/lang/Enum",
          "java/lang/Number",
          "java/lang/Throwable",
          "java/lang/Exception",
          "java/lang/RuntimeException",
          "java/lang/Error");

  static boolean removalIsSafe(ClassPool pool, ClassInfo caller, String owner) {
    if (caller.name().equals(owner)) {
      return true;
    }
    ClassInfo o = pool.get(owner);
    if (o == null) {
      return false;
    }
    if (!o.isInterface() && pool.hierarchy().isSubtype(caller.name(), owner)) {
      // Superclasses are initialized before any code of the caller can run.
      return true;
    }
    return hasNoStaticInitializer(pool, o);
  }

  static boolean hasNoStaticInitializer(ClassPool pool, ClassInfo start) {
    if (start.isInterface()) {
      return start.isProgram() && start.method("<clinit>", "()V") == null;
    }
    for (ClassInfo c = start; c != null; c = c.superName() == null ? null : pool.get(c.superName())) {
      if (c.isLibrary()) {
        return INITIALIZED_AT_STARTUP.contains(c.name());
      }
      if (c.method("<clinit>", "()V") != null) {
        return false;
      }
    }
    return true;
  }
}
