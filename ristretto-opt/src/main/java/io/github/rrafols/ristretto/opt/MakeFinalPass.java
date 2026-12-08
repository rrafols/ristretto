package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodNode;

/**
 * Marks classes without subclasses, and methods without overrides, as {@code final}. This documents
 * the closed-world facts the optimizer relies on and lets the JIT skip class-hierarchy checks.
 * Classes or members kept by rules are never changed, since code outside the program may extend
 * them.
 */
public final class MakeFinalPass implements Pass {

  @Override
  public String id() {
    return "make-final";
  }

  @Override
  public String title() {
    return "Make classes and methods final when nothing extends or overrides them";
  }

  @Override
  public boolean run(PassContext ctx) {
    ClassPool pool = ctx.pool();
    boolean changed = false;
    for (ClassInfo c : pool.programClasses()) {
      if (c.isInterface() || ctx.keep().isKept(c.name())) {
        continue;
      }
      boolean hasSubclasses = !pool.hierarchy().directSubtypes(c.name()).isEmpty();
      if (!hasSubclasses && !c.isAbstract() && !c.isFinal()) {
        c.node().access |= Opcodes.ACC_FINAL;
        ctx.journal()
            .event(EventKind.MODIFIED, id(), Target.ofClass(c.originalName()))
            .summary("Made class final")
            .detail("No class in the program extends it.")
            .reason("final.class")
            .evidence("Ristretto sees the whole program, and no class in it extends this one.")
            .evidence(ctx.keep().isKept(c.name()) ? "" : "No keep rule asks for the class to stay extensible.")
            .log();
        changed = true;
        continue;
      }
      if (!hasSubclasses) {
        continue;
      }
      int count = 0;
      Set<String> subtypes = pool.hierarchy().subtypes(c.name());
      for (MethodNode m : c.node().methods) {
        if ((m.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL
                | Opcodes.ACC_ABSTRACT)) != 0
            || m.name.startsWith("<")
            || ctx.keep().isKept(c.methodId(m))
            || overridden(pool, subtypes, m)) {
          continue;
        }
        m.access |= Opcodes.ACC_FINAL;
        count++;
      }
      if (count > 0) {
        ctx.journal()
            .event(EventKind.MODIFIED, id(), Target.ofClass(c.originalName()))
            .summary("Made " + count + " method" + (count == 1 ? "" : "s") + " final")
            .detail("These methods are not overridden by any subclass in the program.")
            .reason("final.methods")
            .log();
        changed = true;
      }
    }
    return changed;
  }

  private static boolean overridden(ClassPool pool, Set<String> subtypes, MethodNode m) {
    for (String s : subtypes) {
      ClassInfo sc = pool.programClass(s);
      if (sc != null && sc.method(m.name, m.desc) != null) {
        return true;
      }
    }
    return false;
  }
}
