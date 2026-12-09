package io.github.rrafols.ristretto.model;

import io.github.rrafols.ristretto.journal.JavaNames;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.util.Printer;

/**
 * Short, javap-like text of instructions for the report, with simple class names: {@code
 * invokevirtual Order.id()}, {@code getfield Order.id}, {@code bipush 10}.
 */
public final class InsnText {
  /** What {@link Insns#nullCheck()} looks like. */
  private static final String NULL_CHECK = "invokevirtual Object.getClass(); pop";

  private InsnText() {}

  public static String of(AbstractInsnNode i) {
    int op = i.getOpcode();
    if (op < 0) {
      return "";
    }
    String name = Printer.OPCODES[op].toLowerCase(Locale.ROOT);
    if (i instanceof MethodInsnNode m) {
      String args = JavaNames.arguments(m.desc);
      return name + " " + JavaNames.simpleName(m.owner) + "." + m.name + args;
    }
    if (i instanceof FieldInsnNode f) {
      return name + " " + JavaNames.simpleName(f.owner) + "." + f.name;
    }
    if (i instanceof LdcInsnNode l) {
      Object c = l.cst;
      String v = c instanceof String s ? "\"" + s + "\""
          : c instanceof Type t ? JavaNames.simpleName(t.getInternalName()) + ".class"
          : String.valueOf(c);
      return name + " " + v;
    }
    if (i instanceof IntInsnNode n) {
      return name + " " + (op == org.objectweb.asm.Opcodes.NEWARRAY
          ? Printer.TYPES[n.operand].substring(2).toLowerCase(Locale.ROOT) : n.operand);
    }
    if (i instanceof VarInsnNode v) {
      return name + " " + v.var;
    }
    if (i instanceof IincInsnNode v) {
      return name + " " + v.var + " " + v.incr;
    }
    if (i instanceof TypeInsnNode t) {
      return name + " " + JavaNames.simpleName(t.desc);
    }
    return name;
  }

  /** The instructions of a sequence, joined with "; " (labels and line numbers left out). */
  public static String of(InsnList list) {
    List<String> parts = new ArrayList<>();
    for (AbstractInsnNode i : list) {
      String t = of(i);
      if (!t.isEmpty()) {
        parts.add(t);
      }
    }
    return parts.isEmpty() ? "nothing"
        : String.join("; ", parts).replace(NULL_CHECK, "null check (" + NULL_CHECK + ")");
  }
}
