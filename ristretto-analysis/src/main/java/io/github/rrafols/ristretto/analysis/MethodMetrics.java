package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.CodeSize;
import io.github.rrafols.ristretto.model.MethodRef;
import java.util.HashMap;
import java.util.Map;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;

/**
 * Static facts about methods, used to rank "critical" methods when no profile is available.
 *
 * @param instructions real instruction count
 * @param codeBytes estimated bytecode size
 * @param loops number of backward branches (a proxy for loops)
 * @param callSites outgoing calls
 * @param fanIn number of call sites in the program that resolve to this method
 * @param tryCatch number of exception handlers
 */
public record MethodMetrics(
    int instructions, int codeBytes, int loops, int callSites, int fanIn, int tryCatch) {

  /** Computes metrics for every program method, keyed by original method id. */
  public static Map<String, MethodMetrics> compute(ClassPool pool) {
    Map<String, int[]> raw = new HashMap<>();
    Map<String, Integer> fanIn = new HashMap<>();
    for (ClassInfo c : pool.programClasses()) {
      for (MethodNode m : c.node().methods) {
        int[] r = new int[5];
        r[0] = countReal(m.instructions);
        r[1] = CodeSize.instructions(m);
        r[2] = backwardBranches(m.instructions);
        r[4] = m.tryCatchBlocks.size();
        for (AbstractInsnNode insn : m.instructions) {
          if (insn instanceof MethodInsnNode mi) {
            r[3]++;
            if (mi.owner.startsWith("[")) {
              continue;
            }
            MethodRef target = pool.hierarchy().resolveMethod(mi.owner, mi.name, mi.desc);
            if (target != null && target.isProgram()) {
              fanIn.merge(target.owner().originalId(target.method()), 1, Integer::sum);
            }
          }
        }
        raw.put(c.originalId(m), r);
      }
    }
    Map<String, MethodMetrics> result = new HashMap<>();
    raw.forEach(
        (id, r) ->
            result.put(id, new MethodMetrics(r[0], r[1], r[2], r[3], fanIn.getOrDefault(id, 0), r[4])));
    return result;
  }

  private static int countReal(InsnList insns) {
    int n = 0;
    for (AbstractInsnNode i : insns) {
      if (i.getOpcode() >= 0) {
        n++;
      }
    }
    return n;
  }

  private static int backwardBranches(InsnList insns) {
    int count = 0;
    for (AbstractInsnNode i : insns) {
      if (i instanceof JumpInsnNode j && i.getOpcode() != Opcodes.JSR) {
        if (insns.indexOf(j.label) < insns.indexOf(j)) {
          count++;
        }
      } else if (i instanceof TableSwitchInsnNode t) {
        count += backward(insns, i, t.dflt) + t.labels.stream().mapToInt(l -> backward(insns, i, l)).sum();
      } else if (i instanceof LookupSwitchInsnNode l) {
        count += backward(insns, i, l.dflt) + l.labels.stream().mapToInt(x -> backward(insns, i, x)).sum();
      }
    }
    return count;
  }

  private static int backward(InsnList insns, AbstractInsnNode from, LabelNode to) {
    return insns.indexOf(to) < insns.indexOf(from) ? 1 : 0;
  }

  /** Heuristic importance when no profile is available. */
  public double heuristicScore() {
    return 3.0 * loops
        + 2.0 * (Math.log(1 + fanIn) / Math.log(2))
        + (Math.log(1 + instructions) / Math.log(2));
  }
}
