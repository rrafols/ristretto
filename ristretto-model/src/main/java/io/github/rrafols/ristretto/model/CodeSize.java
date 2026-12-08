package io.github.rrafols.ristretto.model;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Cheap estimates of class file bytes, used to attribute savings to individual events. */
public final class CodeSize {
  private CodeSize() {}

  /** Approximate bytes a method occupies in a class file (header + Code attribute). */
  public static int method(MethodNode m) {
    int size = 8;
    if (m.instructions.size() > 0) {
      size += 18 + instructions(m) + 8 * m.tryCatchBlocks.size();
    }
    return size;
  }

  public static int field() {
    return 8;
  }

  public static int instructions(MethodNode m) {
    int size = 0;
    for (AbstractInsnNode insn : m.instructions) {
      size += instruction(insn);
    }
    return size;
  }

  public static int instruction(AbstractInsnNode insn) {
    if (insn.getOpcode() < 0) {
      return 0;
    }
    return switch (insn.getType()) {
      case AbstractInsnNode.INSN -> 1;
      case AbstractInsnNode.INT_INSN ->
          ((IntInsnNode) insn).getOpcode() == Opcodes.SIPUSH ? 3 : 2;
      case AbstractInsnNode.VAR_INSN -> ((VarInsnNode) insn).var < 4 ? 1 : 2;
      case AbstractInsnNode.TYPE_INSN, AbstractInsnNode.FIELD_INSN, AbstractInsnNode.JUMP_INSN,
          AbstractInsnNode.IINC_INSN ->
          3;
      case AbstractInsnNode.METHOD_INSN -> insn.getOpcode() == Opcodes.INVOKEINTERFACE ? 5 : 3;
      case AbstractInsnNode.INVOKE_DYNAMIC_INSN -> 5;
      case AbstractInsnNode.LDC_INSN -> {
        Object cst = ((LdcInsnNode) insn).cst;
        yield (cst instanceof Long || cst instanceof Double) ? 3 : 2;
      }
      case AbstractInsnNode.TABLESWITCH_INSN -> 16 + 4 * ((TableSwitchInsnNode) insn).labels.size();
      case AbstractInsnNode.LOOKUPSWITCH_INSN ->
          12 + 8 * ((LookupSwitchInsnNode) insn).labels.size();
      case AbstractInsnNode.MULTIANEWARRAY_INSN -> 4;
      default -> 0;
    };
  }
}
