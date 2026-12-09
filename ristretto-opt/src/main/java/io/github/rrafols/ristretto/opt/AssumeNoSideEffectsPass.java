package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.model.InsnText;
import io.github.rrafols.ristretto.analysis.KeepRuleMatcher;
import io.github.rrafols.ristretto.config.ClassSpec;
import io.github.rrafols.ristretto.config.MemberSpec;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.Insns;
import io.github.rrafols.ristretto.model.MethodRef;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Removes calls declared side-effect free with {@code -assumenosideeffects} (typically logging)
 * when their result is unused. The arguments are still evaluated; later passes may remove them.
 */
public final class AssumeNoSideEffectsPass implements Pass {

  @Override
  public String id() {
    return "assume-no-side-effects";
  }

  @Override
  public String title() {
    return "Remove calls declared side-effect free (-assumenosideeffects)";
  }

  @Override
  public boolean run(PassContext ctx) {
    List<ClassSpec> specs = ctx.config().assumeNoSideEffects();
    if (specs.isEmpty()) {
      return false;
    }
    ClassPool pool = ctx.pool();
    KeepRuleMatcher matcher = new KeepRuleMatcher(pool);
    boolean changed = false;
    for (ClassInfo c : pool.programClasses()) {
      for (MethodNode m : c.node().methods) {
        Map<String, Integer> removed = new TreeMap<>();
        List<String[]> rewrites = new ArrayList<>();
        for (AbstractInsnNode insn : m.instructions.toArray()) {
          if (!(insn instanceof MethodInsnNode call) || call.owner.startsWith("[")) {
            continue;
          }
          MethodRef target = pool.hierarchy().resolveMethod(call.owner, call.name, call.desc);
          if (target == null || !matches(matcher, specs, pool.get(call.owner), target)) {
            continue;
          }
          Type ret = Type.getReturnType(call.desc);
          AbstractInsnNode next = Insns.nextReal(call);
          boolean resultUnused =
              ret.getSort() == Type.VOID
                  || (next != null
                      && next.getOpcode() == (ret.getSize() == 2 ? Opcodes.POP2 : Opcodes.POP));
          if (!resultUnused) {
            continue;
          }
          InsnList pops = new InsnList();
          Type[] args = Type.getArgumentTypes(call.desc);
          for (int i = args.length - 1; i >= 0; i--) {
            pops.add(Insns.pop(args[i]));
          }
          if (call.getOpcode() != Opcodes.INVOKESTATIC) {
            pops.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
          }
          rewrites.add(new String[] {
              InsnText.of(call) + (ret.getSort() != Type.VOID ? "; " + InsnText.of(next) : ""),
              InsnText.of(pops) + (pops.size() == 0 ? "" : " (the arguments, still computed, are dropped)")});
          if (ret.getSort() != Type.VOID) {
            m.instructions.remove(next);
          }
          m.instructions.insert(call, pops);
          m.instructions.remove(call);
          c.markCodeModified();
          changed = true;
          removed.merge(JavaNames.pretty(target.id()), 1, Integer::sum);
        }
        if (!removed.isEmpty()) {
          int total = removed.values().stream().mapToInt(Integer::intValue).sum();
          var event = ctx.journal().event(EventKind.SIMPLIFIED, id(), Target.ofId(c.originalId(m)));
          rewrites.forEach(r -> event.rewrite(r[0], r[1]));
          event
              .summary("Removed " + total + " call" + (total == 1 ? "" : "s") + " assumed free of side effects")
              .detail(
                  removed.entrySet().stream()
                      .map(e -> e.getKey() + (e.getValue() > 1 ? " ×" + e.getValue() : ""))
                      .collect(Collectors.joining("\n")))
              .reason("assume.no-side-effects")
              .bytes(total * 3)
              .log();
        }
      }
    }
    return changed;
  }

  private static boolean matches(
      KeepRuleMatcher matcher, List<ClassSpec> specs, ClassInfo callOwner, MethodRef target) {
    for (ClassSpec spec : specs) {
      boolean classMatches =
          (callOwner != null && matcher.matchesClass(spec, callOwner))
              || matcher.matchesClass(spec, target.owner());
      if (!classMatches) {
        continue;
      }
      for (MemberSpec member : spec.members()) {
        if (KeepRuleMatcher.matchesMethod(member, target.method())) {
          return true;
        }
      }
    }
    return false;
  }
}
