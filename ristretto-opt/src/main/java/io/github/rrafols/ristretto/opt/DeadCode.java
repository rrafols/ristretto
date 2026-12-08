package io.github.rrafols.ristretto.opt;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

/** Removes instructions that can never execute, and exception handlers that protect nothing. */
public final class DeadCode {
  private DeadCode() {}

  /** Returns the number of real instructions removed. */
  public static int removeUnreachable(MethodNode m) {
    InsnList insns = m.instructions;
    int n = insns.size();
    if (n == 0) {
      return 0;
    }
    AbstractInsnNode[] arr = insns.toArray();
    for (AbstractInsnNode i : arr) {
      if (i.getOpcode() == Opcodes.JSR || i.getOpcode() == Opcodes.RET) {
        return 0; // old-style subroutines: leave alone
      }
    }
    boolean[] reachable = new boolean[n];
    Deque<Integer> work = new ArrayDeque<>();
    work.push(0);
    boolean progress = true;
    boolean[] handlerQueued = new boolean[m.tryCatchBlocks.size()];
    while (progress) {
      while (!work.isEmpty()) {
        int i = work.pop();
        while (i < n && !reachable[i]) {
          reachable[i] = true;
          AbstractInsnNode insn = arr[i];
          int op = insn.getOpcode();
          if (insn instanceof JumpInsnNode j) {
            work.push(insns.indexOf(j.label));
            if (op == Opcodes.GOTO) {
              break;
            }
          } else if (insn instanceof TableSwitchInsnNode t) {
            work.push(insns.indexOf(t.dflt));
            t.labels.forEach(l -> work.push(insns.indexOf(l)));
            break;
          } else if (insn instanceof LookupSwitchInsnNode l) {
            work.push(insns.indexOf(l.dflt));
            l.labels.forEach(x -> work.push(insns.indexOf(x)));
            break;
          } else if ((op >= Opcodes.IRETURN && op <= Opcodes.RETURN) || op == Opcodes.ATHROW) {
            break;
          }
          i++;
        }
      }
      progress = false;
      for (int t = 0; t < m.tryCatchBlocks.size(); t++) {
        if (handlerQueued[t]) {
          continue;
        }
        TryCatchBlockNode tcb = m.tryCatchBlocks.get(t);
        if (anyReachable(arr, reachable, insns.indexOf(tcb.start), insns.indexOf(tcb.end))) {
          handlerQueued[t] = true;
          work.push(insns.indexOf(tcb.handler));
          progress = true;
        }
      }
    }
    int removed = 0;
    for (int i = 0; i < n; i++) {
      AbstractInsnNode insn = arr[i];
      if (reachable[i] || insn instanceof LabelNode) {
        continue;
      }
      if (insn.getOpcode() >= 0) {
        removed++;
      }
      insns.remove(insn);
    }
    if (removed > 0) {
      for (Iterator<TryCatchBlockNode> it = m.tryCatchBlocks.iterator(); it.hasNext(); ) {
        TryCatchBlockNode tcb = it.next();
        if (!hasRealInsn(tcb.start, tcb.end)) {
          it.remove();
        }
      }
    }
    return removed;
  }

  private static boolean anyReachable(AbstractInsnNode[] arr, boolean[] reachable, int from, int to) {
    for (int i = from; i < to; i++) {
      if (reachable[i] && arr[i].getOpcode() >= 0) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasRealInsn(LabelNode start, LabelNode end) {
    for (AbstractInsnNode i = start; i != null && i != end; i = i.getNext()) {
      if (i.getOpcode() >= 0) {
        return true;
      }
    }
    return false;
  }
}
