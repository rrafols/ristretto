package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.Insns;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Local rewrites on straight-line code: folds int arithmetic on constants and identities ({@code x *
 * 1}), folds branches on constants (e.g. after a {@code isDebug()} call was inlined to {@code
 * false}), removes values pushed only to be popped, single-use locals stored and immediately
 * reloaded, jumps to the next instruction and jump chains, then deletes code that became
 * unreachable.
 */
public final class PeepholePass implements Pass {

  @Override
  public String id() {
    return "peephole";
  }

  @Override
  public String title() {
    return "Fold constant branches, drop useless instructions and dead code";
  }

  @Override
  public boolean run(PassContext ctx) {
    boolean changed = false;
    for (ClassInfo c : ctx.pool().programClasses()) {
      for (MethodNode m : c.node().methods) {
        if (m.instructions.size() == 0) {
          continue;
        }
        // folded branches, push/pop pairs, jumps, dead insns, arithmetic, store/load pairs
        int[] counts = new int[6];
        boolean again = true;
        int guard = 0;
        while (again && guard++ < 20) {
          again = foldArithmetic(m.instructions, counts)
              | foldBranches(m.instructions, counts)
              | removePushPop(m.instructions, counts)
              | simplifyJumps(m.instructions, counts)
              | removeStoreLoad(m, counts);
          int dead = DeadCode.removeUnreachable(m);
          counts[3] += dead;
          again |= dead > 0;
        }
        int total = counts[0] + counts[1] + counts[2] + counts[3] + counts[4] + counts[5];
        if (total == 0) {
          continue;
        }
        c.markCodeModified();
        changed = true;
        List<String> parts = new ArrayList<>();
        if (counts[0] > 0) {
          parts.add(counts[0] + " constant branch" + (counts[0] == 1 ? "" : "es") + " folded");
        }
        if (counts[3] > 0) {
          parts.add(counts[3] + " unreachable instruction" + (counts[3] == 1 ? "" : "s") + " removed");
        }
        if (counts[1] > 0) {
          parts.add(counts[1] + " push/pop pair" + (counts[1] == 1 ? "" : "s") + " removed");
        }
        if (counts[2] > 0) {
          parts.add(counts[2] + " jump" + (counts[2] == 1 ? "" : "s") + " simplified");
        }
        if (counts[4] > 0) {
          parts.add(counts[4] + " arithmetic operation" + (counts[4] == 1 ? "" : "s") + " folded");
        }
        if (counts[5] > 0) {
          parts.add(counts[5] + " local variable" + (counts[5] == 1 ? "" : "s") + " eliminated");
        }
        ctx.journal()
            .event(EventKind.SIMPLIFIED, id(), Target.ofId(c.originalId(m)))
            .summary(String.join(", ", parts))
            .detail(
                counts[3] > 0
                    ? "Code guarded by a condition that is always false (or after an unconditional"
                        + " jump) can never run and was deleted."
                    : "")
            .reason(counts[0] + counts[3] > 0 ? "peephole.dead-code" : "peephole.simplified")
            .bytes(counts[0] * 3 + counts[1] * 2 + counts[2] * 3 + counts[3] + counts[4] * 2 + counts[5] * 2)
            .log();
      }
    }
    return changed;
  }

  /**
   * Folds int arithmetic on constants ({@code 2 * 3 → 6}) and removes identities ({@code x + 0},
   * {@code x * 1}, {@code x | 0}, {@code x << 0}, {@code x & -1}...).
   */
  private static boolean foldArithmetic(InsnList insns, int[] counts) {
    boolean changed = false;
    for (AbstractInsnNode insn : insns.toArray()) {
      int op = insn.getOpcode();
      if (insn.getType() != AbstractInsnNode.INSN || insns.indexOf(insn) < 0) {
        continue;
      }
      if (op == Opcodes.INEG) {
        AbstractInsnNode p = Insns.prevStraight(insn);
        Integer v = Insns.intConstant(p);
        if (v != null) {
          insns.set(p, pushInt(-v));
          insns.remove(insn);
          counts[4]++;
          changed = true;
        }
        continue;
      }
      if (!isIntBinary(op)) {
        continue;
      }
      AbstractInsnNode p1 = Insns.prevStraight(insn);
      Integer b = Insns.intConstant(p1);
      if (b == null) {
        continue;
      }
      AbstractInsnNode p2 = Insns.prevStraight(p1);
      Integer a = Insns.intConstant(p2);
      if (a != null) {
        Integer r = evaluate(op, a, b);
        if (r == null) {
          continue;
        }
        insns.remove(p2);
        insns.remove(p1);
        insns.set(insn, pushInt(r));
        counts[4]++;
        changed = true;
      } else if (isIdentity(op, b)) {
        insns.remove(p1);
        insns.remove(insn);
        counts[4]++;
        changed = true;
      }
    }
    return changed;
  }

  private static boolean isIntBinary(int op) {
    return switch (op) {
      case Opcodes.IADD, Opcodes.ISUB, Opcodes.IMUL, Opcodes.IDIV, Opcodes.IREM, Opcodes.IAND,
          Opcodes.IOR, Opcodes.IXOR, Opcodes.ISHL, Opcodes.ISHR, Opcodes.IUSHR -> true;
      default -> false;
    };
  }

  static Integer evaluate(int op, int a, int b) {
    return switch (op) {
      case Opcodes.IADD -> a + b;
      case Opcodes.ISUB -> a - b;
      case Opcodes.IMUL -> a * b;
      case Opcodes.IDIV -> b == 0 ? null : a / b;
      case Opcodes.IREM -> b == 0 ? null : a % b;
      case Opcodes.IAND -> a & b;
      case Opcodes.IOR -> a | b;
      case Opcodes.IXOR -> a ^ b;
      case Opcodes.ISHL -> a << b;
      case Opcodes.ISHR -> a >> b;
      case Opcodes.IUSHR -> a >>> b;
      default -> null;
    };
  }

  private static boolean isIdentity(int op, int b) {
    return switch (op) {
      case Opcodes.IADD, Opcodes.ISUB, Opcodes.IOR, Opcodes.IXOR -> b == 0;
      case Opcodes.ISHL, Opcodes.ISHR, Opcodes.IUSHR -> (b & 31) == 0;
      case Opcodes.IMUL, Opcodes.IDIV -> b == 1;
      case Opcodes.IAND -> b == -1;
      default -> false;
    };
  }

  static AbstractInsnNode pushInt(int v) {
    if (v >= -1 && v <= 5) {
      return new InsnNode(Opcodes.ICONST_0 + v);
    }
    if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) {
      return new IntInsnNode(Opcodes.BIPUSH, v);
    }
    if (v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) {
      return new IntInsnNode(Opcodes.SIPUSH, v);
    }
    return new LdcInsnNode(v);
  }

  /**
   * {@code xSTORE n; xLOAD n} where that load is the only read of local {@code n}: the value can
   * stay on the stack. Labels in between that nothing jumps to (debug info) do not matter.
   */
  private static boolean removeStoreLoad(MethodNode m, int[] counts) {
    Set<LabelNode> targets = jumpTargets(m);
    Map<Integer, Integer> loads = new HashMap<>();
    for (AbstractInsnNode i : m.instructions) {
      if (i instanceof VarInsnNode v && v.getOpcode() >= Opcodes.ILOAD && v.getOpcode() <= Opcodes.ALOAD) {
        loads.merge(v.var, 1, Integer::sum);
      } else if (i instanceof IincInsnNode inc) {
        loads.merge(inc.var, 2, Integer::sum);
      } else if (i.getOpcode() == Opcodes.RET) {
        return false;
      }
    }
    boolean changed = false;
    for (AbstractInsnNode i : m.instructions.toArray()) {
      if (!(i instanceof VarInsnNode store) || store.getOpcode() < Opcodes.ISTORE
          || store.getOpcode() > Opcodes.ASTORE || loads.getOrDefault(store.var, 0) != 1) {
        continue;
      }
      AbstractInsnNode next = store.getNext();
      while (next != null && next.getOpcode() < 0
          && !(next instanceof LabelNode l && targets.contains(l))) {
        next = next.getNext();
      }
      if (next instanceof VarInsnNode load
          && load.var == store.var
          && load.getOpcode() == store.getOpcode() - (Opcodes.ISTORE - Opcodes.ILOAD)) {
        m.instructions.remove(store);
        m.instructions.remove(load);
        loads.remove(store.var);
        counts[5]++;
        changed = true;
      }
    }
    return changed;
  }

  private static Set<LabelNode> jumpTargets(MethodNode m) {
    Set<LabelNode> targets = new HashSet<>();
    for (AbstractInsnNode i : m.instructions) {
      if (i instanceof JumpInsnNode j) {
        targets.add(j.label);
      } else if (i instanceof TableSwitchInsnNode t) {
        targets.add(t.dflt);
        targets.addAll(t.labels);
      } else if (i instanceof LookupSwitchInsnNode l) {
        targets.add(l.dflt);
        targets.addAll(l.labels);
      }
    }
    for (TryCatchBlockNode tc : m.tryCatchBlocks) {
      targets.add(tc.handler);
      targets.add(tc.start);
      targets.add(tc.end);
    }
    return targets;
  }

  private static boolean foldBranches(InsnList insns, int[] counts) {
    boolean changed = false;
    for (AbstractInsnNode insn : insns.toArray()) {
      if (!(insn instanceof JumpInsnNode j) || insn.getOpcode() == Opcodes.GOTO
          || insn.getOpcode() == Opcodes.JSR) {
        continue;
      }
      int op = j.getOpcode();
      AbstractInsnNode p1 = Insns.prevStraight(j);
      Boolean taken = null;
      List<AbstractInsnNode> consumed = new ArrayList<>();
      if (op >= Opcodes.IFEQ && op <= Opcodes.IFLE) {
        Integer v = Insns.intConstant(p1);
        if (v != null) {
          taken = compareZero(op, v);
          consumed.add(p1);
        }
      } else if (op >= Opcodes.IF_ICMPEQ && op <= Opcodes.IF_ICMPLE) {
        AbstractInsnNode p2 = Insns.prevStraight(p1);
        Integer b = Insns.intConstant(p1);
        Integer a = Insns.intConstant(p2);
        if (a != null && b != null) {
          taken = compareZero(op - Opcodes.IF_ICMPEQ + Opcodes.IFEQ, Integer.compare(a, b));
          consumed.add(p2);
          consumed.add(p1);
        }
      } else if (op == Opcodes.IFNULL || op == Opcodes.IFNONNULL) {
        if (p1 != null && p1.getOpcode() == Opcodes.ACONST_NULL) {
          taken = op == Opcodes.IFNULL;
          consumed.add(p1);
        } else if (p1 instanceof LdcInsnNode ldc && ldc.cst instanceof String) {
          taken = op == Opcodes.IFNONNULL;
          consumed.add(p1);
        }
      }
      if (taken == null) {
        continue;
      }
      for (AbstractInsnNode c : consumed) {
        insns.remove(c);
      }
      if (taken) {
        insns.set(j, new JumpInsnNode(Opcodes.GOTO, j.label));
      } else {
        insns.remove(j);
      }
      counts[0]++;
      changed = true;
    }
    return changed;
  }

  private static boolean compareZero(int ifOpcode, int v) {
    return switch (ifOpcode) {
      case Opcodes.IFEQ -> v == 0;
      case Opcodes.IFNE -> v != 0;
      case Opcodes.IFLT -> v < 0;
      case Opcodes.IFGE -> v >= 0;
      case Opcodes.IFGT -> v > 0;
      case Opcodes.IFLE -> v <= 0;
      default -> throw new IllegalArgumentException("not a comparison: " + ifOpcode);
    };
  }

  private static boolean removePushPop(InsnList insns, int[] counts) {
    boolean changed = false;
    for (AbstractInsnNode insn : insns.toArray()) {
      int op = insn.getOpcode();
      if (op != Opcodes.POP && op != Opcodes.POP2) {
        continue;
      }
      AbstractInsnNode prev = Insns.prevStraight(insn);
      if (prev == null) {
        continue;
      }
      int size = pushSize(prev);
      if ((op == Opcodes.POP && size == 1) || (op == Opcodes.POP2 && size == 2)) {
        insns.remove(prev);
        insns.remove(insn);
        counts[1]++;
        changed = true;
      }
    }
    return changed;
  }

  /** Stack size pushed by a side-effect free instruction, or 0 if it has side effects. */
  private static int pushSize(AbstractInsnNode insn) {
    int op = insn.getOpcode();
    if (insn instanceof VarInsnNode) {
      return switch (op) {
        case Opcodes.ILOAD, Opcodes.FLOAD, Opcodes.ALOAD -> 1;
        case Opcodes.LLOAD, Opcodes.DLOAD -> 2;
        default -> 0;
      };
    }
    if (op == Opcodes.DUP) {
      return 1;
    }
    if (Insns.isPureConstant(insn)) {
      return Insns.constantSize(insn);
    }
    return 0;
  }

  private static boolean simplifyJumps(InsnList insns, int[] counts) {
    boolean changed = false;
    for (AbstractInsnNode insn : insns.toArray()) {
      if (!(insn instanceof JumpInsnNode j) || j.getOpcode() == Opcodes.JSR) {
        continue;
      }
      // Thread jump chains: a jump to a GOTO jumps directly to its target.
      int hops = 0;
      AbstractInsnNode target = Insns.nextReal(j.label);
      while (target instanceof JumpInsnNode g && g.getOpcode() == Opcodes.GOTO
          && g.label != j.label && hops++ < 8) {
        j.label = g.label;
        target = Insns.nextReal(g.label);
        counts[2]++;
        changed = true;
      }
      if (j.getOpcode() == Opcodes.GOTO && jumpsToNext(j)) {
        insns.remove(j);
        counts[2]++;
        changed = true;
      }
    }
    return changed;
  }

  /** True if the jump target is the next real instruction (only labels/lines/frames between). */
  private static boolean jumpsToNext(JumpInsnNode j) {
    for (AbstractInsnNode n = j.getNext(); n != null; n = n.getNext()) {
      if (n == j.label) {
        return true;
      }
      if (n.getOpcode() >= 0) {
        return false;
      }
      if (!(n instanceof LabelNode) && n.getType() != AbstractInsnNode.LINE
          && n.getType() != AbstractInsnNode.FRAME) {
        return false;
      }
    }
    return false;
  }
}
