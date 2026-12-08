package io.github.rrafols.ristretto.model;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;

/**
 * Makes recomputed stack map frames smaller by declaring dead local variables as {@code TOP}.
 *
 * <p>ASM computes frames from the types stored in each local, without liveness: once a local is
 * written it stays in every later frame until something overwrites it. After inlining, the
 * callee's locals (its arguments and temporaries) are dead as soon as the inlined body ends, but
 * they still appear in every following frame, which makes the {@code StackMapTable} grow faster
 * than the code. A frame may declare any local as {@code TOP} when no path from that point reads
 * it before writing it, so this is always safe for the verifier; it also lets ASM encode many more
 * frames in the short forms (same, chop, append).
 *
 * <p>Locals that hold an object whose constructor has not run yet are left alone, and so are
 * methods the analyzer cannot follow.
 */
public final class FrameTrimmer {
  private FrameTrimmer() {}

  /** Trims every method of a class read with {@link ClassReader#EXPAND_FRAMES}. */
  public static void trim(ClassNode node) {
    for (MethodNode m : node.methods) {
      if (m.instructions.size() > 0) {
        trim(node.name, m);
      }
    }
  }

  static void trim(String owner, MethodNode m) {
    BitSet[] liveIn = liveness(owner, m);
    if (liveIn == null) {
      return;
    }
    for (int i = 0; i < m.instructions.size(); i++) {
      if (m.instructions.get(i) instanceof FrameNode f && f.type == Opcodes.F_NEW && f.local != null) {
        f.local = trimLocals(f.local, liveIn[i]);
      }
    }
  }

  private static List<Object> trimLocals(List<Object> locals, BitSet live) {
    List<Object> out = new ArrayList<>(locals.size());
    int slot = 0;
    for (Object t : locals) {
      boolean wide = t == Opcodes.LONG || t == Opcodes.DOUBLE;
      boolean uninitialized = t == Opcodes.UNINITIALIZED_THIS || t instanceof LabelNode;
      boolean dead = !live.get(slot) && !(wide && live.get(slot + 1));
      if (dead && !uninitialized && t != Opcodes.TOP) {
        out.add(Opcodes.TOP);
        if (wide) {
          out.add(Opcodes.TOP);
        }
      } else {
        out.add(t);
      }
      slot += wide ? 2 : 1;
    }
    while (!out.isEmpty() && out.get(out.size() - 1) == Opcodes.TOP) {
      out.remove(out.size() - 1);
    }
    return out;
  }

  /** Locals live at the start of each instruction, or null if the method cannot be analyzed. */
  static BitSet[] liveness(String owner, MethodNode m) {
    int n = m.instructions.size();
    List<List<Integer>> next = new ArrayList<>(n);
    List<List<Integer>> handlers = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      next.add(new ArrayList<>(2));
      handlers.add(new ArrayList<>(1));
    }
    Analyzer<BasicValue> analyzer = new Analyzer<>(new BasicInterpreter()) {
      @Override
      protected void newControlFlowEdge(int insn, int successor) {
        next.get(insn).add(successor);
      }

      @Override
      protected boolean newControlFlowExceptionEdge(int insn, int successor) {
        handlers.get(insn).add(successor);
        return true;
      }
    };
    try {
      analyzer.analyze(owner, m);
    } catch (AnalyzerException | RuntimeException e) {
      return null;
    }
    BitSet[] use = new BitSet[n];
    BitSet[] def = new BitSet[n];
    for (int i = 0; i < n; i++) {
      use[i] = new BitSet();
      def[i] = new BitSet();
      AbstractInsnNode insn = m.instructions.get(i);
      int op = insn.getOpcode();
      if (insn instanceof VarInsnNode v) {
        int width = op == Opcodes.LLOAD || op == Opcodes.DLOAD || op == Opcodes.LSTORE
            || op == Opcodes.DSTORE ? 2 : 1;
        BitSet target = op >= Opcodes.ISTORE && op <= Opcodes.ASTORE ? def[i] : use[i];
        target.set(v.var, v.var + width);
      } else if (insn instanceof IincInsnNode inc) {
        use[i].set(inc.var);
      } else if (op == Opcodes.JSR) {
        return null; // subroutines: not worth the trouble (and absent from frame-carrying classes)
      }
    }
    BitSet[] liveIn = new BitSet[n];
    for (int i = 0; i < n; i++) {
      liveIn[i] = new BitSet();
    }
    boolean changed = true;
    while (changed) {
      changed = false;
      for (int i = n - 1; i >= 0; i--) {
        BitSet out = new BitSet();
        for (int s : next.get(i)) {
          out.or(liveIn[s]);
        }
        out.andNot(def[i]);
        out.or(use[i]);
        // An exception may leave before the instruction writes anything.
        for (int h : handlers.get(i)) {
          out.or(liveIn[h]);
        }
        if (!out.equals(liveIn[i])) {
          liveIn[i] = out;
          changed = true;
        }
      }
    }
    return liveIn;
  }
}
