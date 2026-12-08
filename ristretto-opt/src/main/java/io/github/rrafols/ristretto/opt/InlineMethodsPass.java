package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.FieldRef;
import io.github.rrafols.ristretto.model.Insns;
import io.github.rrafols.ristretto.model.MethodRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

/**
 * Inlines whole method bodies at their call sites. A method is inlined when it is <em>small</em>
 * (a few instructions: cheaper to copy than to call) or when it has a <em>single call site</em>
 * and can be removed afterwards (the copy replaces the original). Only calls with a single possible
 * target are inlined (static, private, final or monomorphic), and only when every class and
 * member the body uses is accessible from the caller, class initialization order cannot change and
 * the result stays below the size the JIT compiles comfortably.
 *
 * <p>Callees with exception handlers, monitors or a non-empty stack at a return are not inlined.
 * Line numbers of the inlined code are dropped (stack traces point at the call site).
 */
public final class InlineMethodsPass implements Pass {

  /** Limits per optimization level. */
  record Limits(int small, int singleSite, int callerMax) {
    static Limits of(OptimizationLevel level) {
      return switch (level) {
        case SIZE -> new Limits(6, 400, 3000);
        case BALANCED -> new Limits(8, 200, 2000);
        case SPEED -> new Limits(14, 120, 1500);
      };
    }
  }

  private record Candidate(MethodRef ref, int size, boolean singleSite) {}

  /** A field that must be widened for the inlined body to be legal in the caller. */
  private record Widening(ClassInfo refOwner, FieldRef field) {}

  private static final class Stats {
    int inlined;
    final TreeSet<String> callers = new TreeSet<>();
    String why;
    final Map<String, String> blocked = new LinkedHashMap<>();
    final Map<String, TreeSet<String>> blockedCallers = new HashMap<>();
  }

  @Override
  public String id() {
    return "inline-methods";
  }

  @Override
  public String title() {
    return "Inline small methods and methods with a single call site";
  }

  @Override
  public boolean run(PassContext ctx) {
    ClassPool pool = ctx.pool();
    Limits limits = Limits.of(ctx.level());
    Map<String, Integer> uses = countUses(pool);
    Map<String, Stats> stats = new TreeMap<>();
    boolean changed = false;
    for (ClassInfo caller : pool.programClassList()) {
      for (MethodNode m : caller.node().methods) {
        if (m.instructions.size() == 0) {
          continue;
        }
        Map<String, Integer> inlinedHere = new TreeMap<>();
        for (AbstractInsnNode insn : m.instructions.toArray()) {
          if (!(insn instanceof MethodInsnNode call) || call.owner.startsWith("[")
              || call.name.startsWith("<")) {
            continue;
          }
          MethodRef declared = pool.hierarchy().resolveMethod(call.owner, call.name, call.desc);
          if (declared == null || !declared.isProgram()) {
            continue;
          }
          MethodRef target = InlineTrivialPass.selectTarget(pool, call, declared);
          if (target == null || target.method() == m) {
            continue;
          }
          Candidate cand = candidate(ctx, target, uses, limits);
          if (cand == null) {
            continue;
          }
          String calleeId = target.owner().originalId(target.method());
          List<Widening> toWiden = new ArrayList<>();
          String blocked = check(ctx, caller, m, call, target, limits, toWiden);
          if (blocked != null) {
            Stats s = stats.computeIfAbsent(calleeId, k -> new Stats());
            String code = blocked.substring(0, blocked.indexOf('|'));
            s.blocked.putIfAbsent(code, blocked.substring(blocked.indexOf('|') + 1));
            s.blockedCallers.computeIfAbsent(code, k -> new TreeSet<>()).add(caller.originalId(m));
            continue;
          }
          for (Widening w : toWiden) {
            AccessWidener.widen(ctx, id(), caller, w.refOwner(), w.field());
          }
          inline(caller, m, call, target);
          caller.markCodeModified();
          changed = true;
          Stats s = stats.computeIfAbsent(calleeId, k -> new Stats());
          s.inlined++;
          s.callers.add(caller.originalId(m));
          s.why = cand.singleSite() && cand.size() > limits.small() ? "only call site" : "small method";
          inlinedHere.merge(JavaNames.pretty(calleeId), 1, Integer::sum);
        }
        if (!inlinedHere.isEmpty()) {
          int total = inlinedHere.values().stream().mapToInt(Integer::intValue).sum();
          ctx.journal()
              .event(EventKind.INLINED, id(), Target.ofId(caller.originalId(m)))
              .summary("Inlined " + total + " method call" + (total == 1 ? "" : "s"))
              .detail(
                  inlinedHere.entrySet().stream()
                      .map(e -> e.getKey() + (e.getValue() > 1 ? " ×" + e.getValue() : ""))
                      .collect(Collectors.joining("\n")))
              .reason("inline.method")
              .log();
        }
      }
    }
    report(ctx, stats);
    return changed;
  }

  // ------------------------------------------------------------ selection

  /**
   * Static call sites and method handle references per method (current ids). A method referenced
   * by a handle (method reference, lambda) cannot be removed, so it is never a single-site
   * candidate.
   */
  private static Map<String, Integer> countUses(ClassPool pool) {
    Map<String, Integer> uses = new HashMap<>();
    for (ClassInfo c : pool.programClasses()) {
      for (MethodNode m : c.node().methods) {
        for (AbstractInsnNode insn : m.instructions) {
          if (insn instanceof MethodInsnNode call && !call.owner.startsWith("[")) {
            MethodRef r = pool.hierarchy().resolveMethod(call.owner, call.name, call.desc);
            if (r != null && r.isProgram()) {
              uses.merge(r.id(), 1, Integer::sum);
            }
          } else if (insn instanceof InvokeDynamicInsnNode indy) {
            for (Object arg : indy.bsmArgs) {
              if (arg instanceof Handle h) {
                uses.merge(h.getOwner() + "#" + h.getName() + h.getDesc(), 1000, Integer::sum);
              }
            }
          } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Handle h) {
            uses.merge(h.getOwner() + "#" + h.getName() + h.getDesc(), 1000, Integer::sum);
          }
        }
      }
    }
    return uses;
  }

  private static Candidate candidate(
      PassContext ctx, MethodRef ref, Map<String, Integer> uses, Limits limits) {
    MethodNode m = ref.method();
    if ((m.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_SYNCHRONIZED)) != 0
        || m.instructions.size() == 0
        || !ctx.isOptimizable(ref.id())) {
      return null;
    }
    int size = realSize(m);
    if (size <= limits.small()) {
      return new Candidate(ref, size, false);
    }
    boolean single =
        uses.getOrDefault(ref.id(), 0) == 1
            && size <= limits.singleSite()
            && !ctx.keep().has(ref.id(), io.github.rrafols.ristretto.analysis.KeepInfo.Flag.NO_SHRINK)
            && !overridesSomething(ctx.pool(), ref);
    return single ? new Candidate(ref, size, true) : null;
  }

  /** True if the method overrides or implements a supertype method (it may be called by dispatch). */
  private static boolean overridesSomething(ClassPool pool, MethodRef ref) {
    MethodNode m = ref.method();
    if ((m.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) != 0) {
      return false;
    }
    for (String s : pool.hierarchy().supertypes(ref.owner().name())) {
      ClassInfo sc = pool.get(s);
      if (sc == null) {
        return true; // unknown supertype: assume it declares the method
      }
      MethodNode sm = sc.method(m.name, m.desc);
      if (sm != null && (sm.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0) {
        return true;
      }
    }
    return false;
  }

  private static int realSize(MethodNode m) {
    int n = 0;
    for (AbstractInsnNode i : m.instructions) {
      if (i.getOpcode() >= 0) {
        n++;
      }
    }
    return n;
  }

  // ------------------------------------------------------------ legality

  /** Returns {@code "code|explanation"} if the call cannot be inlined, else null. */
  private static String check(
      PassContext ctx, ClassInfo caller, MethodNode m, MethodInsnNode call, MethodRef target,
      Limits limits, List<Widening> toWiden) {
    ClassPool pool = ctx.pool();
    MethodNode callee = target.method();
    ClassInfo owner = target.owner();
    if (!callee.tryCatchBlocks.isEmpty()) {
      return "inline.has-handlers|It has try/catch blocks; Ristretto does not inline those yet.";
    }
    if ((caller.node().version & 0xFFFF) < (owner.node().version & 0xFFFF)) {
      return "inline.version|The caller's class file version is older than the callee's.";
    }
    boolean staticCall = call.getOpcode() == Opcodes.INVOKESTATIC;
    if (!staticCall && !pool.hierarchy().isSubtype(call.owner, owner.name())) {
      return "inline.needs-cast|The only implementation is in a subclass of the type used at the"
          + " call site.";
    }
    if (staticCall && !InitSafety.removalIsSafe(pool, caller, owner.name())) {
      return "inline.class-init|Calling it may run the static initializer of "
          + JavaNames.className(owner.originalName())
          + "; inlining could change when that code runs.";
    }
    if (realSize(m) + realSize(callee) > limits.callerMax()) {
      return "inline.caller-too-large|The caller would grow beyond "
          + limits.callerMax()
          + " instructions, which hurts JIT compilation.";
    }
    for (AbstractInsnNode i : callee.instructions) {
      String why = accessProblem(ctx, caller, owner, i, toWiden);
      if (why != null) {
        return "inline.inaccessible|" + why;
      }
      int op = i.getOpcode();
      if (op == Opcodes.MONITORENTER || op == Opcodes.MONITOREXIT || op == Opcodes.JSR
          || op == Opcodes.RET) {
        return "inline.monitor|It uses monitors or subroutines.";
      }
      if (i instanceof MethodInsnNode mi && mi.owner.equals(owner.name())
          && mi.name.equals(callee.name) && mi.desc.equals(callee.desc)) {
        return "inline.recursive|The method calls itself.";
      }
    }
    if (!returnsWithCleanStack(owner, callee)) {
      return "inline.dirty-stack|It returns with extra values on the operand stack.";
    }
    if (hasLoop(callee) && valuesBelowArguments(caller, m, call) != 0) {
      return "inline.loop-in-expression|It contains a loop, and the call is part of a larger"
          + " expression, so other values wait on the operand stack while it runs. HotSpot cannot"
          + " compile a loop on the stack (OSR) while values wait there, so once inlined the"
          + " loop would stay interpreted until the whole method is compiled.";
    }
    return null;
  }

  /** True if the method has a backward jump: a loop. */
  static boolean hasLoop(MethodNode m) {
    Map<LabelNode, Integer> position = new HashMap<>();
    int index = 0;
    for (AbstractInsnNode i : m.instructions) {
      if (i instanceof LabelNode l) {
        position.put(l, index);
      }
      index++;
    }
    index = 0;
    for (AbstractInsnNode i : m.instructions) {
      List<LabelNode> targets = new ArrayList<>();
      if (i instanceof JumpInsnNode j) {
        targets.add(j.label);
      } else if (i instanceof TableSwitchInsnNode t) {
        targets.add(t.dflt);
        targets.addAll(t.labels);
      } else if (i instanceof LookupSwitchInsnNode l) {
        targets.add(l.dflt);
        targets.addAll(l.labels);
      }
      for (LabelNode target : targets) {
        Integer p = position.get(target);
        if (p != null && p <= index) {
          return true;
        }
      }
      index++;
    }
    return false;
  }

  /**
   * Number of operand stack values below the call's arguments, or -1 if the caller cannot be
   * analyzed. javac only leaves values there when the call is part of a larger expression.
   */
  static int valuesBelowArguments(ClassInfo caller, MethodNode m, MethodInsnNode call) {
    Frame<BasicValue>[] frames;
    try {
      frames = new Analyzer<>(new BasicInterpreter()).analyze(caller.name(), m);
    } catch (AnalyzerException | RuntimeException e) {
      return -1;
    }
    Frame<BasicValue> f = frames[m.instructions.indexOf(call)];
    if (f == null) {
      return 0; // unreachable call
    }
    int args = Type.getArgumentTypes(call.desc).length + (call.getOpcode() == Opcodes.INVOKESTATIC ? 0 : 1);
    return f.getStackSize() - args;
  }

  private static boolean returnsWithCleanStack(ClassInfo owner, MethodNode callee) {
    Frame<BasicValue>[] frames;
    try {
      frames = new Analyzer<>(new BasicInterpreter()).analyze(owner.name(), callee);
    } catch (AnalyzerException | RuntimeException e) {
      return false;
    }
    AbstractInsnNode[] insns = callee.instructions.toArray();
    for (int i = 0; i < insns.length; i++) {
      int op = insns[i].getOpcode();
      if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN && frames[i] != null) {
        int expected = op == Opcodes.RETURN ? 0 : 1;
        if (frames[i].getStackSize() != expected) {
          return false;
        }
      }
    }
    return true;
  }

  /** Why an instruction of the callee would be illegal in the caller, or null. */
  private static String accessProblem(
      PassContext ctx, ClassInfo caller, ClassInfo owner, AbstractInsnNode i, List<Widening> toWiden) {
    ClassPool pool = ctx.pool();
    if (caller.name().equals(owner.name())) {
      return null; // same class: everything stays legal
    }
    if (i instanceof FieldInsnNode f) {
      FieldRef field = pool.hierarchy().resolveField(f.owner, f.name, f.desc);
      if (field != null
          && !Access.memberAccessible(caller, pool.get(f.owner), field.owner(), field.field().access)
          && AccessWidener.canWiden(ctx, caller, pool.get(f.owner), field)) {
        toWiden.add(new Widening(pool.get(f.owner), field));
        return null;
      }
      if (field == null
          || !Access.memberAccessible(caller, pool.get(f.owner), field.owner(), field.field().access)) {
        return "It accesses field " + JavaNames.className(f.owner) + "." + f.name
            + ", which " + JavaNames.className(caller.originalName()) + " cannot access.";
      }
    } else if (i instanceof MethodInsnNode mi) {
      if (mi.getOpcode() == Opcodes.INVOKESPECIAL && !mi.name.equals("<init>")) {
        return "It makes a super or private call (invokespecial) that only works in its own class.";
      }
      if (mi.owner.startsWith("[")) {
        return null;
      }
      MethodRef r = pool.hierarchy().resolveMethod(mi.owner, mi.name, mi.desc);
      if (r == null
          || !Access.memberAccessible(caller, pool.get(mi.owner), r.owner(), r.method().access)) {
        return "It calls " + JavaNames.className(mi.owner) + "." + mi.name
            + ", which " + JavaNames.className(caller.originalName()) + " cannot access.";
      }
    } else if (i instanceof TypeInsnNode t) {
      return typeProblem(pool, caller, Type.getObjectType(t.desc));
    } else if (i instanceof MultiANewArrayInsnNode ma) {
      return typeProblem(pool, caller, Type.getType(ma.desc));
    } else if (i instanceof LdcInsnNode ldc) {
      if (ldc.cst instanceof Type t) {
        return typeProblem(pool, caller, t);
      }
      if (ldc.cst instanceof Handle || ldc.cst instanceof ConstantDynamic) {
        return "It loads a method handle or dynamic constant bound to its own class.";
      }
    } else if (i instanceof InvokeDynamicInsnNode indy) {
      for (Object arg : indy.bsmArgs) {
        if (arg instanceof Handle h && !h.getOwner().equals(caller.name())) {
          ClassInfo ho = pool.get(h.getOwner());
          boolean isPublic = ho != null && ho.isPublic() && memberIsPublic(pool, h);
          if (!isPublic) {
            return "It creates a lambda or method reference bound to "
                + JavaNames.className(h.getOwner()) + "." + h.getName() + ".";
          }
        } else if (arg instanceof ConstantDynamic) {
          return "It uses a dynamic constant bound to its own class.";
        }
      }
    }
    return null;
  }

  private static boolean memberIsPublic(ClassPool pool, Handle h) {
    if (h.getTag() <= Opcodes.H_PUTSTATIC) {
      FieldRef f = pool.hierarchy().resolveField(h.getOwner(), h.getName(), h.getDesc());
      return f != null && (f.field().access & Opcodes.ACC_PUBLIC) != 0;
    }
    MethodRef r = pool.hierarchy().resolveMethod(h.getOwner(), h.getName(), h.getDesc());
    return r != null && (r.method().access & Opcodes.ACC_PUBLIC) != 0;
  }

  private static String typeProblem(ClassPool pool, ClassInfo caller, Type t) {
    while (t.getSort() == Type.ARRAY) {
      t = t.getElementType();
    }
    if (t.getSort() != Type.OBJECT) {
      return null;
    }
    ClassInfo c = pool.get(t.getInternalName());
    if (c == null || !Access.classAccessible(caller, c)) {
      return "It uses class " + JavaNames.className(t.getInternalName()) + ", which "
          + JavaNames.className(caller.originalName()) + " cannot access.";
    }
    return null;
  }

  // ------------------------------------------------------------ transformation

  private static void inline(ClassInfo caller, MethodNode m, MethodInsnNode call, MethodRef target) {
    MethodNode callee = target.method();
    boolean isStatic = (callee.access & Opcodes.ACC_STATIC) != 0;
    int base = m.maxLocals;
    InsnList out = new InsnList();

    // Arguments are on the stack (last on top): store them into fresh locals.
    Type[] args = Type.getArgumentTypes(callee.desc);
    int[] slots = new int[args.length];
    int slot = isStatic ? 0 : 1;
    for (int a = 0; a < args.length; a++) {
      slots[a] = slot;
      slot += args[a].getSize();
    }
    for (int a = args.length - 1; a >= 0; a--) {
      out.add(new VarInsnNode(args[a].getOpcode(Opcodes.ISTORE), base + slots[a]));
    }
    if (!isStatic) {
      out.add(new InsnNode(Opcodes.DUP));
      for (AbstractInsnNode n : Insns.nullCheck()) {
        out.add(n);
      }
      out.add(new VarInsnNode(Opcodes.ASTORE, base));
    }

    // Copy the body with locals shifted, returns turned into jumps to the end.
    // Only labels something jumps to are copied; the others carried debug info we drop.
    Map<LabelNode, LabelNode> labels = new HashMap<>();
    for (AbstractInsnNode i : callee.instructions) {
      if (i instanceof JumpInsnNode j) {
        labels.putIfAbsent(j.label, new LabelNode());
      } else if (i instanceof TableSwitchInsnNode t) {
        labels.putIfAbsent(t.dflt, new LabelNode());
        t.labels.forEach(l -> labels.putIfAbsent(l, new LabelNode()));
      } else if (i instanceof LookupSwitchInsnNode l) {
        labels.putIfAbsent(l.dflt, new LabelNode());
        l.labels.forEach(x -> labels.putIfAbsent(x, new LabelNode()));
      }
    }
    LabelNode end = new LabelNode();
    AbstractInsnNode lastReal = callee.instructions.getLast();
    while (lastReal != null && lastReal.getOpcode() < 0) {
      lastReal = lastReal.getPrevious();
    }
    for (AbstractInsnNode i : callee.instructions) {
      if (i instanceof LineNumberNode || i instanceof FrameNode
          || (i instanceof LabelNode l && !labels.containsKey(l))) {
        continue;
      }
      int op = i.getOpcode();
      if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) {
        if (i != lastReal) {
          out.add(new JumpInsnNode(Opcodes.GOTO, end));
        }
        continue;
      }
      AbstractInsnNode copy = i.clone(labels);
      if (copy instanceof VarInsnNode v) {
        v.var += base;
      } else if (copy instanceof IincInsnNode inc) {
        inc.var += base;
      }
      out.add(copy);
    }
    out.add(end);
    m.instructions.insert(call, out);
    m.instructions.remove(call);
    m.maxLocals = base + callee.maxLocals;
    m.maxStack = m.maxStack + callee.maxStack + 1;
  }

  // ------------------------------------------------------------ journal

  private void report(PassContext ctx, Map<String, Stats> stats) {
    ctx.clearDeferred(id() + "|");
    stats.forEach(
        (calleeId, s) -> {
          if (s.inlined > 0) {
            ctx.journal()
                .event(EventKind.INLINED, id(), Target.ofId(calleeId))
                .summary(
                    "Inlined at " + s.inlined + " call site" + (s.inlined == 1 ? "" : "s")
                        + " (" + s.why + ")")
                .detail(
                    "Callers:\n"
                        + s.callers.stream().map(JavaNames::pretty).collect(Collectors.joining("\n")))
                .reason("inline.method")
                .log();
          }
          s.blocked.forEach(
              (code, explanation) -> {
                List<String> callers = new ArrayList<>(s.blockedCallers.get(code));
                ctx.defer(id() + "|" + calleeId + "|" + code, j -> j
                    .event(EventKind.BLOCKED, id(), Target.ofId(calleeId))
                    .summary(
                        "Not inlined at " + callers.size() + " call site"
                            + (callers.size() == 1 ? "" : "s"))
                    .detail(
                        explanation + "\nCallers: "
                            + callers.stream().map(JavaNames::pretty).collect(Collectors.joining(", ")))
                    .reason(code)
                    .log());
              });
        });
  }
}
