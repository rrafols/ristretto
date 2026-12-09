package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.model.InsnText;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

/**
 * Inlines whole method bodies at their call sites. A method is inlined when it is <em>small</em>
 * (a few instructions: cheaper to copy than to call) or when it has a <em>single call site</em>
 * and can be removed afterwards (the copy replaces the original). Only calls with a single possible
 * target are inlined (static, private, final or monomorphic), and only when every class and
 * member the body uses is accessible from the caller, class initialization order cannot change and
 * the result stays below the size the JIT compiles comfortably.
 *
 * <p>Callees with monitors or a non-empty stack at a return are not inlined. Callees with exception
 * handlers are: their exception table entries go before the caller's, and the values of an
 * enclosing expression are moved to locals first (a handler starts with an empty stack).
 * Line numbers of the inlined code are dropped (stack traces point at the call site).
 */
public final class InlineMethodsPass implements Pass {

  /** HotSpot's HugeMethodLimit: methods with more bytecode are never compiled. */
  static final int HUGE_METHOD_LIMIT = 8000;

  /** HotSpot's FreqInlineSize: C2 does not inline larger methods, even at hot call sites. */
  static final int FREQ_INLINE_SIZE = 325;

  /**
   * Limits per optimization level. {@code loops}: whether callees with a loop are inlined. Their
   * call costs nothing next to the loop, and inlined, the loop can only be compiled as part of the
   * caller (on-stack replacement), together with the caller's colder code: measured with
   * {@code --jit}, that brings deoptimizations and slower code. Only worth it for size.
   */
  record Limits(int small, int singleSite, int callerMax, boolean loops) {
    static Limits of(OptimizationLevel level) {
      return switch (level) {
        case SIZE -> new Limits(6, 400, 3000, true);
        case BALANCED -> new Limits(8, 200, 2000, false);
        case SPEED -> new Limits(14, 120, 1500, false);
      };
    }
  }

  private record Candidate(MethodRef ref, int size, boolean singleSite) {}

  /** A field that must be widened for the inlined body to be legal in the caller. */
  private record Widening(ClassInfo refOwner, FieldRef field) {}

  private static final class Stats {
    int inlined;
    final java.util.Set<String> evidence = new java.util.LinkedHashSet<>();
    final List<String[]> rewrites = new ArrayList<>();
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
        List<String[]> rewrites = new ArrayList<>();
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
          List<Type> spill = new ArrayList<>();
          String blocked = check(ctx, caller, m, call, target, limits, toWiden, spill);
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
          // Fresh locals for every body. Sharing them between bodies would mean fewer locals, but
          // the peephole pass then cannot tell single-use locals apart and the code grows; the
          // frames do not care (FrameTrimmer marks dead locals TOP).
          Lines lines = ctx.attributes().keeps("LineNumberTable")
              ? Lines.of(ctx.inlineFrames(), caller.originalId(m), calleeId, m, call, target.method())
              : null;
          String[] rewrite = {InsnText.of(call), "its body, " + cand.size() + " instructions"
              + (call.getOpcode() != Opcodes.INVOKESTATIC ? " after a null check on the receiver" : "")
              + (lines != null ? ", with line numbers of its own" : "")};
          inline(m, call, target, spill, m.maxLocals, lines);
          caller.markCodeModified();
          changed = true;
          Stats s = stats.computeIfAbsent(calleeId, k -> new Stats());
          s.rewrites.add(rewrite);
          rewrites.add(rewrite);
          s.inlined++;
          s.callers.add(caller.originalId(m));
          s.why = cand.singleSite() && cand.size() > limits.small() ? "only call site" : "small method";
          s.evidence.add(InlineTrivialPass.howTargetIsKnown(pool, call, target));
          s.evidence.add(cand.singleSite() && cand.size() > limits.small()
              ? "Called from one place only, and " + cand.size() + " instructions (limit for a"
                  + " single call site: " + limits.singleSite() + "), so the method itself goes away."
              : cand.size() + " instructions, within the small-method limit of " + limits.small() + ".");
          s.evidence.add("The caller stays within " + limits.callerMax() + " instructions, so the JIT"
              + " can still compile it well.");
          if (call.getOpcode() != Opcodes.INVOKESTATIC) {
            s.evidence.add("A null check on the receiver keeps the NullPointerException the call"
                + " would have thrown.");
          } else if (!caller.name().equals(target.owner().name())) {
            s.evidence.add("Calling it could not trigger a static initializer that the caller"
                + " would not run anyway.");
          }
          for (Widening w : toWiden) {
            s.evidence.add("It reads " + JavaNames.className(w.field().owner().originalName()) + "."
                + w.field().field().name + ", made accessible to the caller (see Access widened).");
          }
          if (!spill.isEmpty()) {
            s.evidence.add("It was inlined into the middle of an expression: the " + spill.size()
                + " value" + (spill.size() == 1 ? "" : "s") + " waiting on the operand stack were"
                + " moved to locals, " + (target.method().tryCatchBlocks.isEmpty()
                    ? "so the JIT can still compile its loop on its own."
                    : "because its exception handlers start with an empty stack."));
          }
          if (!target.method().tryCatchBlocks.isEmpty()) {
            s.evidence.add("Its " + target.method().tryCatchBlocks.size() + " exception handler"
                + (target.method().tryCatchBlocks.size() == 1 ? "" : "s") + " now come first in the"
                + " caller's exception table, so they still catch before any handler of the caller.");
          }
          inlinedHere.merge(JavaNames.pretty(calleeId), 1, Integer::sum);
        }
        if (!inlinedHere.isEmpty()) {
          int total = inlinedHere.values().stream().mapToInt(Integer::intValue).sum();
          var event = ctx.journal().event(EventKind.INLINED, id(), Target.ofId(caller.originalId(m)));
          rewrites.forEach(r -> event.rewrite(r[0], r[1]));
          event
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
      Limits limits, List<Widening> toWiden, List<Type> spill) {
    ClassPool pool = ctx.pool();
    MethodNode callee = target.method();
    ClassInfo owner = target.owner();
    for (TryCatchBlockNode tc : callee.tryCatchBlocks) {
      String problem = tc.type == null ? null : typeProblem(pool, caller, Type.getObjectType(tc.type));
      if (problem != null) {
        return "inline.inaccessible|" + problem;
      }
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
    // HotSpot's limits are in bytes of bytecode: never make a method too big to compile, and at
    // --level speed do not push a method that C2 could inline at hot call sites past that size.
    int callerBytes = io.github.rrafols.ristretto.model.CodeSize.instructions(m);
    int grown = callerBytes + io.github.rrafols.ristretto.model.CodeSize.instructions(callee) + 16;
    if (grown > HUGE_METHOD_LIMIT) {
      return "inline.huge-caller|The caller would grow past 8000 bytes of bytecode, and HotSpot"
          + " never compiles methods that large (HugeMethodLimit).";
    }
    if (ctx.level() == io.github.rrafols.ristretto.config.OptimizationLevel.SPEED
        && callerBytes <= FREQ_INLINE_SIZE && grown > FREQ_INLINE_SIZE) {
      return "inline.hot-inline-limit|The caller would grow past 325 bytes of bytecode"
          + " (FreqInlineSize), and C2 would stop inlining it into its own callers at hot call"
          + " sites (--level speed keeps it below).";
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
    if (hasLoop(callee) && !limits.loops()) {
      return "inline.has-loop|It contains a loop, so the call costs little next to the work it"
          + " does. Inlined, the loop could only be compiled by the JIT as part of the caller"
          + " (on-stack replacement), together with the caller's colder code, which tends to"
          + " bring deoptimizations and slower code. Only --level size inlines such methods.";
    }
    boolean handlers = !callee.tryCatchBlocks.isEmpty();
    if (handlers || hasLoop(callee)) {
      // HotSpot cannot compile a loop on the stack (OSR) while values wait on the operand stack,
      // and an exception handler starts with an empty stack, losing them. When the call is part
      // of a larger expression, those values are moved to locals around the inlined body; values
      // that cannot live in a local (objects not yet constructed) block.
      List<Type> below = valuesBelowArguments(caller, m, call);
      if (below == null && handlers) {
        return "inline.has-handlers|It has try/catch blocks, and the call is part of an expression"
            + " that is still constructing an object (or could not be analyzed). An exception"
            + " handler starts with an empty operand stack, so the values of that expression would"
            + " be lost, and an object whose constructor has not run cannot be moved to a local.";
      }
      if (below == null) {
        return "inline.loop-in-expression|It contains a loop, and the call is part of a larger"
            + " expression that is still constructing an object (or could not be analyzed), so"
            + " values would wait on the operand stack while the loop runs. HotSpot cannot"
            + " compile a loop on the stack (OSR) while values wait there, so once inlined the"
            + " loop would stay interpreted until the whole method is compiled.";
      }
      spill.addAll(below);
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
   * The types of the operand stack values below the call's arguments, bottom first; empty when
   * the call is a statement or the start of an expression. {@code null} when they cannot be moved
   * to locals: the caller cannot be analyzed, or one of them may be an object whose constructor
   * has not run yet ({@code new X(...)} around the call), which the verifier never lets into a
   * local.
   */
  static List<Type> valuesBelowArguments(ClassInfo caller, MethodNode m, MethodInsnNode call) {
    Frame<BasicValue>[] types;
    Frame<SourceValue>[] sources;
    try {
      types = new Analyzer<>(new BasicInterpreter()).analyze(caller.name(), m);
      sources = new Analyzer<>(new SourceInterpreter()).analyze(caller.name(), m);
    } catch (AnalyzerException | RuntimeException e) {
      return null;
    }
    int index = m.instructions.indexOf(call);
    Frame<BasicValue> f = types[index];
    if (f == null) {
      return List.of(); // unreachable call
    }
    int args = Type.getArgumentTypes(call.desc).length + (call.getOpcode() == Opcodes.INVOKESTATIC ? 0 : 1);
    List<Type> below = new ArrayList<>();
    for (int i = 0; i < f.getStackSize() - args; i++) {
      BasicValue v = f.getStack(i);
      if (v.getType() == null
          || mayBeUninitialized(sources[index].getStack(i), call, new HashSet<>(), sources, m)) {
        return null;
      }
      below.add(v.isReference() ? Type.getObjectType("java/lang/Object") : v.getType());
    }
    return below;
  }

  /**
   * True if the value may be an object whose constructor has not run yet at {@code call}: a
   * {@code NEW} not yet matched by its {@code <init>} call, or {@code this} in a constructor before
   * {@code super(...)}. javac nests {@code NEW}/{@code <init>} pairs like parentheses, so a linear
   * scan finds the match; anything unusual counts as uninitialized.
   */
  private static boolean mayBeUninitialized(SourceValue v, MethodInsnNode call, Set<AbstractInsnNode> seen,
      Frame<SourceValue>[] sources, MethodNode m) {
    int callIndex = m.instructions.indexOf(call);
    for (AbstractInsnNode src : v.insns) {
      if (!seen.add(src)) {
        continue;
      }
      int op = src.getOpcode();
      if (op == Opcodes.NEW && !initializedBefore(m, m.instructions.indexOf(src), callIndex)) {
        return true;
      }
      if (op == Opcodes.ALOAD && ((VarInsnNode) src).var == 0 && m.name.equals("<init>")
          && !initializedBefore(m, -1, callIndex)) {
        return true;
      }
      if (op >= Opcodes.DUP && op <= Opcodes.SWAP) {
        // A copy: check what it may have copied.
        Frame<SourceValue> before = sources[m.instructions.indexOf(src)];
        if (before == null) {
          return true;
        }
        for (int i = 0; i < before.getStackSize(); i++) {
          if (mayBeUninitialized(before.getStack(i), call, seen, sources, m)) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /** Whether the object created at {@code from} ({@code -1}: {@code this}) is initialized before {@code to}. */
  private static boolean initializedBefore(MethodNode m, int from, int to) {
    if (from > to) {
      return false;
    }
    int depth = 1;
    for (int i = from + 1; i < to; i++) {
      AbstractInsnNode insn = m.instructions.get(i);
      if (insn.getOpcode() == Opcodes.NEW) {
        depth++;
      } else if (insn instanceof MethodInsnNode mi && mi.getOpcode() == Opcodes.INVOKESPECIAL
          && mi.name.equals("<init>") && --depth == 0) {
        return true;
      }
    }
    return false;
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

  /**
   * New line numbers for an inlined body: each callee line gets a fresh number above every line
   * already in the caller, recorded in {@link InlineFrames} with the call site's line as the outer
   * frame. {@code null} (lines dropped, the body shows the call site's line) when the callee has no
   * lines, the call site has none, or the numbers would not fit.
   */
  static final class Lines {
    private final InlineFrames frames;
    private final String callerId;
    private final String calleeId;
    private final int callSiteLine;
    private final Map<Integer, Integer> renumbered = new HashMap<>();
    private int next;

    private Lines(InlineFrames frames, String callerId, String calleeId, int callSiteLine, int next) {
      this.frames = frames;
      this.callerId = callerId;
      this.calleeId = calleeId;
      this.callSiteLine = callSiteLine;
      this.next = next;
    }

    static Lines of(InlineFrames frames, String callerId, String calleeId, MethodNode m,
        MethodInsnNode call, MethodNode callee) {
      int callSite = -1;
      for (AbstractInsnNode p = call.getPrevious(); p != null; p = p.getPrevious()) {
        if (p instanceof LineNumberNode ln) {
          callSite = ln.line;
          break;
        }
      }
      java.util.Set<Integer> calleeLines = new java.util.HashSet<>();
      for (AbstractInsnNode i : callee.instructions) {
        if (i instanceof LineNumberNode ln) {
          calleeLines.add(ln.line);
        }
      }
      if (callSite < 0 || calleeLines.isEmpty()) {
        return null;
      }
      int max = 0;
      for (AbstractInsnNode i : m.instructions) {
        if (i instanceof LineNumberNode ln) {
          max = Math.max(max, ln.line);
        }
      }
      if (max + calleeLines.size() > 0xFFFF) {
        return null;
      }
      return new Lines(frames, callerId, calleeId, callSite, max + 1);
    }

    /** The caller's line number for a line of the callee. */
    int line(int calleeLine) {
      return renumbered.computeIfAbsent(calleeLine, l -> {
        List<InlineFrames.Frame> chain = new ArrayList<>(frames.frames(calleeId, l));
        chain.addAll(frames.frames(callerId, callSiteLine));
        int n = next++;
        frames.put(callerId, n, chain);
        return n;
      });
    }
  }

  private static void inline(
      MethodNode m, MethodInsnNode call, MethodRef target, List<Type> spill, int base, Lines lines) {
    MethodNode callee = target.method();
    boolean isStatic = (callee.access & Opcodes.ACC_STATIC) != 0;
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

    // Values of the enclosing expression, still on the stack: park them in locals so the
    // inlined loop runs on an empty stack (see check()).
    int spillBase = base + callee.maxLocals;
    int[] spillSlots = new int[spill.size()];
    int next = spillBase;
    for (int v = 0; v < spill.size(); v++) {
      spillSlots[v] = next;
      next += spill.get(v).getSize();
    }
    for (int v = spill.size() - 1; v >= 0; v--) {
      out.add(new VarInsnNode(spill.get(v).getOpcode(Opcodes.ISTORE), spillSlots[v]));
    }

    // Copy the body with locals shifted, returns turned into jumps to the end.
    // Only labels something jumps to are copied; the others carried debug info we drop.
    Map<LabelNode, LabelNode> labels = new HashMap<>();
    for (TryCatchBlockNode tc : callee.tryCatchBlocks) {
      labels.putIfAbsent(tc.start, new LabelNode());
      labels.putIfAbsent(tc.end, new LabelNode());
      labels.putIfAbsent(tc.handler, new LabelNode());
    }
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
    boolean hasLines = false;
    for (AbstractInsnNode i : callee.instructions) {
      if (i instanceof LineNumberNode ln && lines != null) {
        LabelNode start = new LabelNode();
        out.add(start);
        out.add(new LineNumberNode(lines.line(ln.line), start));
        hasLines = true;
        continue;
      }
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
    if (hasLines) {
      // Back to the call site's line for the rest of the caller.
      out.add(new LineNumberNode(lines.callSiteLine, end));
    }
    if (!spill.isEmpty()) {
      Type result = Type.getReturnType(callee.desc);
      int resultSlot = next;
      if (result.getSort() != Type.VOID) {
        out.add(new VarInsnNode(result.getOpcode(Opcodes.ISTORE), resultSlot));
        next += result.getSize();
      }
      for (int v = 0; v < spill.size(); v++) {
        out.add(new VarInsnNode(spill.get(v).getOpcode(Opcodes.ILOAD), spillSlots[v]));
      }
      if (result.getSort() != Type.VOID) {
        out.add(new VarInsnNode(result.getOpcode(Opcodes.ILOAD), resultSlot));
      }
    }
    m.instructions.insert(call, out);
    m.instructions.remove(call);
    // The callee's handlers go first: they are nested inside any handler of the caller that
    // covers the call, and the JVM picks the first matching entry.
    List<TryCatchBlockNode> handlers = new ArrayList<>();
    for (TryCatchBlockNode tc : callee.tryCatchBlocks) {
      handlers.add(new TryCatchBlockNode(
          labels.get(tc.start), labels.get(tc.end), labels.get(tc.handler), tc.type));
    }
    m.tryCatchBlocks.addAll(0, handlers);
    m.maxLocals = Math.max(m.maxLocals, Math.max(base + callee.maxLocals, next));
    m.maxStack = m.maxStack + callee.maxStack + 1;
  }

  // ------------------------------------------------------------ journal

  private void report(PassContext ctx, Map<String, Stats> stats) {
    ctx.clearDeferred(id() + "|");
    stats.forEach(
        (calleeId, s) -> {
          if (s.inlined > 0) {
            var event = ctx.journal().event(EventKind.INLINED, id(), Target.ofId(calleeId));
            s.rewrites.forEach(r -> event.rewrite(r[0], r[1]));
            event
                .summary(
                    "Inlined at " + s.inlined + " call site" + (s.inlined == 1 ? "" : "s")
                        + " (" + s.why + ")")
                .detail(
                    "Callers:\n"
                        + s.callers.stream().map(JavaNames::pretty).collect(Collectors.joining("\n")))
                .reason("inline.method")
                .evidence(s.evidence)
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
