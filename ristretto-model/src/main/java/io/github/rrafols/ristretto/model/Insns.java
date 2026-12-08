package io.github.rrafols.ristretto.model;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** Small helpers for navigating and building instruction lists. */
public final class Insns {
  private Insns() {}

  /** True for real instructions (not labels, line numbers or frames). */
  public static boolean isReal(AbstractInsnNode insn) {
    return insn != null && insn.getOpcode() >= 0;
  }

  public static AbstractInsnNode nextReal(AbstractInsnNode insn) {
    AbstractInsnNode n = insn == null ? null : insn.getNext();
    while (n != null && n.getOpcode() < 0) {
      n = n.getNext();
    }
    return n;
  }

  public static AbstractInsnNode prevReal(AbstractInsnNode insn) {
    AbstractInsnNode p = insn == null ? null : insn.getPrevious();
    while (p != null && p.getOpcode() < 0) {
      p = p.getPrevious();
    }
    return p;
  }

  /**
   * Previous real instruction, but only if no label lies in between (a label could be a jump
   * target, which would make the instructions not strictly sequential).
   */
  public static AbstractInsnNode prevStraight(AbstractInsnNode insn) {
    AbstractInsnNode p = insn == null ? null : insn.getPrevious();
    while (p != null && p.getOpcode() < 0) {
      if (p.getType() == AbstractInsnNode.LABEL) {
        return null;
      }
      p = p.getPrevious();
    }
    return p;
  }

  /** The int value pushed by a constant instruction, or {@code null}. */
  public static Integer intConstant(AbstractInsnNode insn) {
    if (insn == null) {
      return null;
    }
    int op = insn.getOpcode();
    if (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) {
      return op - Opcodes.ICONST_0;
    }
    if (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH) {
      return ((IntInsnNode) insn).operand;
    }
    if (op == Opcodes.LDC && ((LdcInsnNode) insn).cst instanceof Integer i) {
      return i;
    }
    return null;
  }

  /** True if the instruction only pushes a constant (no side effects, cannot throw). */
  public static boolean isPureConstant(AbstractInsnNode insn) {
    int op = insn.getOpcode();
    if (op >= Opcodes.ACONST_NULL && op <= Opcodes.SIPUSH) {
      return true;
    }
    if (op == Opcodes.LDC) {
      Object cst = ((LdcInsnNode) insn).cst;
      return cst instanceof Number || cst instanceof String;
    }
    return false;
  }

  /** Stack size (1 or 2) of the value a pure constant pushes. */
  public static int constantSize(AbstractInsnNode insn) {
    int op = insn.getOpcode();
    if (op == Opcodes.LCONST_0 || op == Opcodes.LCONST_1 || op == Opcodes.DCONST_0
        || op == Opcodes.DCONST_1) {
      return 2;
    }
    if (op == Opcodes.LDC) {
      Object cst = ((LdcInsnNode) insn).cst;
      return (cst instanceof Long || cst instanceof Double) ? 2 : 1;
    }
    return 1;
  }

  /** Pops a value of the given type. */
  public static AbstractInsnNode pop(Type type) {
    return new InsnNode(type.getSize() == 2 ? Opcodes.POP2 : Opcodes.POP);
  }

  /** {@code receiver.getClass(); pop}: the canonical implicit null check. */
  public static AbstractInsnNode[] nullCheck() {
    return new AbstractInsnNode[] {
      new MethodInsnNode(
          Opcodes.INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false),
      new InsnNode(Opcodes.POP)
    };
  }

  /** The return opcode matching a type. */
  public static int returnOpcode(Type type) {
    return type.getOpcode(Opcodes.IRETURN);
  }

  /** The load opcode matching a type. */
  public static int loadOpcode(Type type) {
    return type.getOpcode(Opcodes.ILOAD);
  }
}
