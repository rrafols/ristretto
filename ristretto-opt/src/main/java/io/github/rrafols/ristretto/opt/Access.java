package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.model.ClassInfo;
import org.objectweb.asm.Opcodes;

/** JVM access checks, used before moving a member access into another class. */
final class Access {
  private Access() {}

  static boolean samePackage(ClassInfo a, ClassInfo b) {
    return a.packageName().equals(b.packageName());
  }

  static boolean classAccessible(ClassInfo from, ClassInfo target) {
    return target.isPublic() || samePackage(from, target);
  }

  /**
   * Can code in {@code from} access a member with {@code access} flags, declared in {@code
   * declaring} and referenced through {@code refOwner}?
   */
  static boolean memberAccessible(
      ClassInfo from, ClassInfo refOwner, ClassInfo declaring, int access) {
    if (refOwner == null || declaring == null || !classAccessible(from, refOwner)) {
      return false;
    }
    if ((access & Opcodes.ACC_PUBLIC) != 0) {
      return true;
    }
    if ((access & Opcodes.ACC_PRIVATE) != 0) {
      return from.name().equals(declaring.name()) || nestmates(from, declaring);
    }
    // Protected access from another package has receiver constraints: be conservative.
    return samePackage(from, declaring);
  }

  /** Short explanation of why a member is not accessible. */
  static String describe(int access) {
    if ((access & Opcodes.ACC_PRIVATE) != 0) {
      return "private";
    }
    if ((access & Opcodes.ACC_PROTECTED) != 0) {
      return "protected";
    }
    if ((access & Opcodes.ACC_PUBLIC) != 0) {
      return "public, but its class is not accessible";
    }
    return "package-private";
  }

  static boolean nestmates(ClassInfo a, ClassInfo b) {
    if ((a.node().version & 0xFFFF) < Opcodes.V11 || (b.node().version & 0xFFFF) < Opcodes.V11) {
      return false;
    }
    return nestHost(a).equals(nestHost(b));
  }

  private static String nestHost(ClassInfo c) {
    return c.node().nestHostClass != null ? c.node().nestHostClass : c.name();
  }
}
