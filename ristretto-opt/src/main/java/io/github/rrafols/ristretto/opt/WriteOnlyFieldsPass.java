package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.model.InsnText;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.CodeSize;
import io.github.rrafols.ristretto.model.FieldRef;
import io.github.rrafols.ristretto.model.Insns;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

/**
 * Removes fields that are written but never read. The stores become pops, so the computed values
 * (and their side effects) are preserved; only the field and the store disappear.
 */
public final class WriteOnlyFieldsPass implements Pass {

  private record Store(ClassInfo owner, MethodNode method, FieldInsnNode insn) {}

  @Override
  public String id() {
    return "write-only-fields";
  }

  @Override
  public String title() {
    return "Remove fields that are written but never read";
  }

  @Override
  public boolean run(PassContext ctx) {
    ClassPool pool = ctx.pool();
    Set<String> read = new HashSet<>();
    Map<String, List<Store>> stores = new LinkedHashMap<>();
    for (ClassInfo c : pool.programClasses()) {
      for (MethodNode m : c.node().methods) {
        for (AbstractInsnNode insn : m.instructions) {
          if (insn instanceof FieldInsnNode f) {
            FieldRef ref = pool.hierarchy().resolveField(f.owner, f.name, f.desc);
            if (ref == null || !ref.isProgram()) {
              continue;
            }
            int op = f.getOpcode();
            if (op == Opcodes.GETFIELD || op == Opcodes.GETSTATIC) {
              read.add(ref.id());
            } else {
              stores.computeIfAbsent(ref.id(), k -> new ArrayList<>()).add(new Store(c, m, f));
            }
          } else if (insn instanceof LdcInsnNode ldc) {
            markHandles(pool, ldc.cst, read);
          } else if (insn instanceof InvokeDynamicInsnNode indy) {
            markHandles(pool, indy.bsm, read);
            for (Object arg : indy.bsmArgs) {
              markHandles(pool, arg, read);
            }
          }
        }
      }
    }
    boolean changed = false;
    for (ClassInfo c : pool.programClasses()) {
      List<FieldNode> toRemove = new ArrayList<>();
      for (FieldNode f : c.node().fields) {
        String id = c.fieldId(f);
        if (read.contains(id) || ctx.keep().isKept(id)) {
          continue;
        }
        List<Store> sites = stores.getOrDefault(id, List.of());
        if (sites.isEmpty()) {
          continue; // never accessed at all: the shrinker removes it
        }
        String blocked = blockedReason(ctx, c, f, sites);
        if (blocked != null) {
          if (ctx.once(id + "|write-only")) {
            ctx.journal()
                .event(EventKind.BLOCKED, id(), Target.ofId(c.originalId(f)))
                .summary("Field is never read, but could not be removed")
                .detail(blocked)
                .reason("field.write-only-blocked")
                .log();
          }
          continue;
        }
        var event = ctx.journal().event(EventKind.REMOVED, id(), Target.ofId(c.originalId(f)));
        for (Store s : sites) {
          String before = InsnText.of(s.insn());
          event.rewrite(before, InsnText.of(replaceStore(s)) + " (the value is still computed)");
        }
        toRemove.add(f);
        event
            .summary("Removed write-only field (" + sites.size() + " store"
                + (sites.size() == 1 ? "" : "s") + " eliminated)")
            .detail(
                "The field is assigned but its value is never read anywhere in the program. The"
                    + " assigned expressions are still evaluated.")
            .reason("field.write-only")
            .bytes(CodeSize.field() + sites.size() * 2)
            .log();
        changed = true;
      }
      c.node().fields.removeAll(toRemove);
    }
    return changed;
  }

  private static String blockedReason(PassContext ctx, ClassInfo c, FieldNode f, List<Store> sites) {
    boolean isStatic = (f.access & Opcodes.ACC_STATIC) != 0;
    if ((f.access & Opcodes.ACC_VOLATILE) != 0) {
      return "The field is volatile: its writes act as memory barriers for other threads.";
    }
    if (!isStatic && ctx.pool().hierarchy().isSubtype(c.name(), "java/io/Serializable")) {
      return "The class is Serializable, so the field is part of its serialized form.";
    }
    if (c.isRecord()) {
      return "Record components are read reflectively.";
    }
    if (isStatic) {
      for (Store s : sites) {
        if (!InitSafety.removalIsSafe(ctx.pool(), s.owner(), c.name())) {
          return "Writing it from another class triggers the static initializer of its class.";
        }
      }
    }
    return null;
  }

  private static InsnList replaceStore(Store s) {
    FieldInsnNode f = s.insn();
    InsnList list = new InsnList();
    list.add(Insns.pop(Type.getType(f.desc)));
    if (f.getOpcode() == Opcodes.PUTFIELD) {
      if (receiverIsThis(s)) {
        list.add(new InsnNode(Opcodes.POP));
      } else {
        for (AbstractInsnNode n : Insns.nullCheck()) {
          list.add(n);
        }
      }
    }
    InsnList copy = new InsnList();
    for (AbstractInsnNode n : list) {
      copy.add(n.clone(null));
    }
    s.method().instructions.insert(f, list);
    s.method().instructions.remove(f);
    s.owner().markCodeModified();
    return copy;
  }

  /** Uses a source analysis to check the receiver is the unmodified {@code this}. */
  private static boolean receiverIsThis(Store s) {
    MethodNode m = s.method();
    if ((m.access & Opcodes.ACC_STATIC) != 0) {
      return false;
    }
    for (AbstractInsnNode i : m.instructions) {
      if (i instanceof VarInsnNode v && v.getOpcode() == Opcodes.ASTORE && v.var == 0) {
        return false;
      }
    }
    try {
      Frame<SourceValue>[] frames =
          new Analyzer<>(new SourceInterpreter()).analyze(s.owner().name(), m);
      Frame<SourceValue> frame = frames[m.instructions.indexOf(s.insn())];
      if (frame == null) {
        return false;
      }
      SourceValue receiver = frame.getStack(frame.getStackSize() - 2);
      return receiver.insns.size() == 1
          && receiver.insns.iterator().next() instanceof VarInsnNode v
          && v.getOpcode() == Opcodes.ALOAD
          && v.var == 0;
    } catch (AnalyzerException | RuntimeException e) {
      return false;
    }
  }

  private static void markHandles(ClassPool pool, Object cst, Set<String> read) {
    if (cst instanceof Handle h && h.getTag() <= Opcodes.H_PUTSTATIC) {
      FieldRef ref = pool.hierarchy().resolveField(h.getOwner(), h.getName(), h.getDesc());
      if (ref != null) {
        read.add(ref.id());
      }
    } else if (cst instanceof ConstantDynamic condy) {
      markHandles(pool, condy.getBootstrapMethod(), read);
      for (int i = 0; i < condy.getBootstrapMethodArgumentCount(); i++) {
        markHandles(pool, condy.getBootstrapMethodArgument(i), read);
      }
    }
  }
}
