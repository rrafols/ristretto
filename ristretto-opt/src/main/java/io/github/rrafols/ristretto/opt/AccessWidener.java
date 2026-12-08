package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.FieldRef;
import org.objectweb.asm.Opcodes;

/**
 * With {@code -allowaccessmodification}, widens fields just enough for code moved into another
 * class (by inlining) to access them: package-private within the package, public otherwise. Kept
 * fields are left alone, and so are fields whose class the caller cannot see. Methods are never
 * widened: a private method made non-private could start overriding or being overridden.
 */
final class AccessWidener {
  private AccessWidener() {}

  static boolean canWiden(PassContext ctx, ClassInfo caller, ClassInfo refOwner, FieldRef field) {
    return ctx.config().allowAccessModification()
        && refOwner != null
        && field.isProgram()
        && Access.classAccessible(caller, refOwner)
        && Access.classAccessible(caller, field.owner())
        && !ctx.keep().has(field.owner().fieldId(field.field()), KeepInfo.Flag.NO_OPTIMIZE);
  }

  /** Widens the field (if needed) and journals it; call only after {@link #canWiden}. */
  static void widen(
      PassContext ctx, String pass, ClassInfo caller, ClassInfo refOwner, FieldRef field) {
    if (Access.memberAccessible(caller, refOwner, field.owner(), field.field().access)) {
      return; // an earlier widening already covers this caller
    }
    int access = field.field().access;
    boolean packageEnough =
        Access.samePackage(caller, field.owner())
            && Access.samePackage(caller, refOwner)
            && ctx.config().repackageClasses() == null;
    int cleared = access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED);
    int widened = packageEnough ? cleared : cleared | Opcodes.ACC_PUBLIC;
    field.field().access = widened;
    ctx.journal()
        .event(EventKind.MODIFIED, pass, Target.ofId(field.owner().originalId(field.field())))
        .summary(
            "Access widened from "
                + Access.describe(access)
                + " to "
                + (packageEnough ? "package-private" : "public"))
        .detail(
            "So that "
                + JavaNames.className(caller.originalName())
                + " can access the field directly once code is inlined into it"
                + " (-allowaccessmodification).")
        .reason("access.widened")
        .log();
  }
}
