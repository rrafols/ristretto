package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.model.InsnText;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.FieldRef;
import io.github.rrafols.ristretto.model.Hierarchy;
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
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Inlines trivial methods at their call sites: getters, setters, methods returning a constant and
 * empty methods. Only monomorphic calls are inlined, and only when the inlined code is legal in the
 * caller (field access rules) and does not change class initialization order. Every call site that
 * could not be inlined records why, which feeds the advice in the report.
 */
public final class InlineTrivialPass implements Pass {

  enum Shape {
    GETTER("getter"),
    STATIC_GETTER("static field getter"),
    SETTER("setter"),
    CONSTANT("returns a constant"),
    EMPTY("empty method");

    final String label;

    Shape(String label) {
      this.label = label;
    }
  }

  record Trivial(Shape shape, MethodRef ref, AbstractInsnNode payload) {}

  /** Why a call site was not inlined. */
  record Blocked(String code, String explanation) {}

  private static final class CalleeStats {
    final TreeSet<String> callers = new TreeSet<>();
    final java.util.Set<String> evidence = new java.util.LinkedHashSet<>();
    int inlined;
    final Map<String, int[]> blockedCounts = new LinkedHashMap<>();
    final Map<String, String> blockedDetail = new HashMap<>();
    final Map<String, TreeSet<String>> blockedCallers = new HashMap<>();
  }

  @Override
  public String id() {
    return "inline-trivial";
  }

  @Override
  public String title() {
    return "Inline getters, setters, constant and empty methods";
  }

  @Override
  public boolean run(PassContext ctx) {
    ClassPool pool = ctx.pool();
    Hierarchy h = pool.hierarchy();
    Map<String, Trivial> trivials = classify(ctx);
    if (trivials.isEmpty()) {
      return false;
    }
    Map<String, CalleeStats> stats = new TreeMap<>();
    boolean changed = false;
    for (ClassInfo caller : pool.programClasses()) {
      for (MethodNode m : caller.node().methods) {
        if (m.instructions.size() == 0) {
          continue;
        }
        Map<String, Integer> inlinedHere = new TreeMap<>();
        List<String[]> rewrites = new ArrayList<>();
        for (AbstractInsnNode insn : m.instructions.toArray()) {
          if (!(insn instanceof MethodInsnNode call) || call.owner.startsWith("[")) {
            continue;
          }
          MethodRef declared = h.resolveMethod(call.owner, call.name, call.desc);
          if (declared == null || !declared.isProgram()) {
            continue;
          }
          MethodRef target = selectTarget(pool, call, declared);
          Trivial t = target == null ? null : trivials.get(target.id());
          if (t == null) {
            Trivial declaredTrivial = trivials.get(declared.id());
            if (declaredTrivial != null) {
              String why =
                  call.getOpcode() == Opcodes.INVOKEINTERFACE
                      ? "Called through an interface; the implementation is only known at runtime."
                      : "The method is overridden in subclasses, so the call is polymorphic.";
              String code =
                  call.getOpcode() == Opcodes.INVOKEINTERFACE
                      ? "inline.interface-call"
                      : "inline.polymorphic";
              block(stats, declaredTrivial, caller.originalId(m), new Blocked(code, why));
            }
            continue;
          }
          Blocked blocked = check(ctx, caller, m, call, t);
          if (blocked != null) {
            block(stats, t, caller.originalId(m), blocked);
            continue;
          }
          if (t.payload() instanceof FieldInsnNode f) {
            FieldRef field = pool.hierarchy().resolveField(f.owner, f.name, f.desc);
            AccessWidener.widen(ctx, id(), caller, pool.get(f.owner), field);
          }
          InsnList replacement = build(caller, m, call, t);
          rewrites.add(new String[] {InsnText.of(call), InsnText.of(replacement)});
          m.instructions.insert(call, replacement);
          m.instructions.remove(call);
          caller.markCodeModified();
          changed = true;
          CalleeStats s = stats.computeIfAbsent(t.ref().owner().originalId(t.ref().method()), k -> new CalleeStats());
          s.evidence.add(howTargetIsKnown(pool, call, t.ref()));
          if (t.payload() instanceof FieldInsnNode f && !caller.name().equals(t.ref().owner().name())) {
            s.evidence.add("The field " + JavaNames.className(pool.hierarchy().resolveField(f.owner, f.name, f.desc)
                .owner().originalName()) + "." + f.name + " is accessible from the callers"
                + " (widened if needed, see Access widened).");
          }
          if (call.getOpcode() != Opcodes.INVOKESTATIC) {
            s.evidence.add("A null check on the receiver keeps the NullPointerException the call"
                + " would have thrown.");
          }
          s.inlined++;
          s.callers.add(caller.originalId(m));
          inlinedHere.merge(
              JavaNames.pretty(t.ref().owner().originalId(t.ref().method())), 1, Integer::sum);
        }
        if (!inlinedHere.isEmpty()) {
          int total = inlinedHere.values().stream().mapToInt(Integer::intValue).sum();
          var event = ctx.journal()
              .event(EventKind.INLINED, id(), Target.ofId(caller.originalId(m)));
          rewrites.forEach(r -> event.rewrite(r[0], r[1]));
          event
              .summary("Inlined " + total + " trivial call" + (total == 1 ? "" : "s"))
              .detail(
                  inlinedHere.entrySet().stream()
                      .map(e -> e.getKey() + (e.getValue() > 1 ? " ×" + e.getValue() : ""))
                      .collect(Collectors.joining("\n")))
              .reason("inline.caller")
              .bytes(total * 2)
              .log();
        }
      }
    }
    report(ctx, trivials, stats);
    return changed;
  }

  private void report(PassContext ctx, Map<String, Trivial> trivials, Map<String, CalleeStats> stats) {
    ctx.clearDeferred(id() + "|");
    Map<String, Trivial> byOriginal = new HashMap<>();
    trivials.values().forEach(t -> byOriginal.put(t.ref().owner().originalId(t.ref().method()), t));
    for (Map.Entry<String, CalleeStats> e : stats.entrySet()) {
      String callee = e.getKey();
      CalleeStats s = e.getValue();
      Trivial t = byOriginal.get(callee);
      String shape = t == null ? "trivial method" : t.shape().label;
      if (s.inlined > 0) {
        ctx.journal()
            .event(EventKind.INLINED, id(), Target.ofId(callee))
            .summary("Inlined at " + s.inlined + " call site" + (s.inlined == 1 ? "" : "s") + " (" + shape + ")")
            .detail("Callers:\n" + s.callers.stream().limit(20).map(JavaNames::pretty).collect(Collectors.joining("\n")))
            .reason("inline.callee")
            .evidence(s.evidence)
            .log();
      }
      for (Map.Entry<String, int[]> b : s.blockedCounts.entrySet()) {
        int count = b.getValue()[0];
        String detail =
            s.blockedDetail.get(b.getKey())
                + "\nCallers: "
                + s.blockedCallers.get(b.getKey()).stream()
                    .limit(5)
                    .map(JavaNames::pretty)
                    .collect(Collectors.joining(", "));
        ctx.defer(
            id() + "|" + callee + "|" + b.getKey(),
            j -> j.event(EventKind.BLOCKED, id(), Target.ofId(callee))
                .summary("Not inlined at " + count + " call site" + (count == 1 ? "" : "s") + " (" + shape + ")")
                .detail(detail)
                .reason(b.getKey())
                .log());
      }
    }
  }

  private static void block(Map<String, CalleeStats> stats, Trivial t, String callerId, Blocked b) {
    String callee = t.ref().owner().originalId(t.ref().method());
    CalleeStats s = stats.computeIfAbsent(callee, k -> new CalleeStats());
    s.blockedCounts.computeIfAbsent(b.code(), k -> new int[1])[0]++;
    s.blockedDetail.putIfAbsent(b.code(), b.explanation());
    s.blockedCallers.computeIfAbsent(b.code(), k -> new TreeSet<>()).add(callerId);
  }

  // ------------------------------------------------------------ classification

  private Map<String, Trivial> classify(PassContext ctx) {
    Map<String, Trivial> result = new HashMap<>();
    for (ClassInfo c : ctx.pool().programClasses()) {
      for (MethodNode m : c.node().methods) {
        if ((m.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_SYNCHRONIZED)) != 0
            || m.name.startsWith("<")
            || m.instructions.size() == 0
            || !m.tryCatchBlocks.isEmpty()
            || !ctx.isOptimizable(c.methodId(m))) {
          continue;
        }
        Trivial t = shapeOf(c, m);
        if (t != null) {
          result.put(c.methodId(m), t);
        }
      }
    }
    return result;
  }

  static Trivial shapeOf(ClassInfo c, MethodNode m) {
    List<AbstractInsnNode> code = new ArrayList<>();
    for (AbstractInsnNode i : m.instructions) {
      if (i.getOpcode() >= 0) {
        code.add(i);
        if (code.size() > 4) {
          return null;
        }
      }
    }
    boolean isStatic = (m.access & Opcodes.ACC_STATIC) != 0;
    Type ret = Type.getReturnType(m.desc);
    Type[] args = Type.getArgumentTypes(m.desc);
    MethodRef ref = new MethodRef(c, m);
    int retOp = ret.getSort() == Type.VOID ? Opcodes.RETURN : ret.getOpcode(Opcodes.IRETURN);
    if (code.size() == 1 && code.get(0).getOpcode() == Opcodes.RETURN) {
      return new Trivial(Shape.EMPTY, ref, null);
    }
    if (code.size() == 2 && code.get(1).getOpcode() == retOp && ret.getSort() != Type.VOID) {
      AbstractInsnNode first = code.get(0);
      if (Insns.isPureConstant(first) && Insns.constantSize(first) == ret.getSize()) {
        return new Trivial(Shape.CONSTANT, ref, first);
      }
      if (first.getOpcode() == Opcodes.GETSTATIC) {
        return new Trivial(Shape.STATIC_GETTER, ref, first);
      }
    }
    if (!isStatic
        && args.length == 0
        && code.size() == 3
        && isLoadThis(code.get(0))
        && code.get(1).getOpcode() == Opcodes.GETFIELD
        && code.get(2).getOpcode() == retOp) {
      return new Trivial(Shape.GETTER, ref, code.get(1));
    }
    if (!isStatic
        && args.length == 1
        && ret.getSort() == Type.VOID
        && code.size() == 4
        && isLoadThis(code.get(0))
        && code.get(1) instanceof VarInsnNode v
        && v.var == 1
        && v.getOpcode() == args[0].getOpcode(Opcodes.ILOAD)
        && code.get(2).getOpcode() == Opcodes.PUTFIELD
        && code.get(3).getOpcode() == Opcodes.RETURN) {
      return new Trivial(Shape.SETTER, ref, code.get(2));
    }
    return null;
  }

  private static boolean isLoadThis(AbstractInsnNode i) {
    return i instanceof VarInsnNode v && v.getOpcode() == Opcodes.ALOAD && v.var == 0;
  }

  // ------------------------------------------------------------ call sites

  /** The single method a call can run, or {@code null} if it may dispatch to several. */
  /** Why the call can only reach {@code target}: the fact that makes inlining it correct. */
  static String howTargetIsKnown(ClassPool pool, MethodInsnNode call, MethodRef target) {
    int access = target.method().access;
    if (call.getOpcode() == Opcodes.INVOKESTATIC) {
      return "Static method: every call reaches this code, there is no dispatch.";
    }
    if ((access & Opcodes.ACC_PRIVATE) != 0) {
      return "Private method: nothing can override it.";
    }
    if ((access & Opcodes.ACC_FINAL) != 0) {
      return "Final method: no subclass can override it.";
    }
    if (target.owner().isFinal()) {
      return "Declared in a final class: nothing can override it.";
    }
    List<String> receivers = new ArrayList<>();
    List<String> candidates = new ArrayList<>();
    candidates.add(call.owner);
    candidates.addAll(pool.hierarchy().subtypes(call.owner));
    for (String r : candidates) {
      ClassInfo rc = pool.get(r);
      if (rc != null && !rc.isInterface() && !rc.isAbstract()) {
        receivers.add(JavaNames.simpleName(rc.originalName()));
      }
    }
    java.util.Collections.sort(receivers);
    String shown = receivers.size() <= 3 ? String.join(", ", receivers)
        : String.join(", ", receivers.subList(0, 3)) + " and " + (receivers.size() - 3) + " more";
    if (receivers.size() == 1) {
      return "Only one concrete class can receive the call (" + shown + "), and Ristretto sees the"
          + " whole program, so the call always reaches this method.";
    }
    return "The only implementation for the " + receivers.size() + " concrete classes that can"
        + " receive the call (" + shown + "): Ristretto sees the whole program, so no other"
        + " override exists.";
  }

  static MethodRef selectTarget(ClassPool pool, MethodInsnNode call, MethodRef declared) {
    switch (call.getOpcode()) {
      case Opcodes.INVOKESTATIC:
        return declared.isStatic() ? declared : null;
      case Opcodes.INVOKESPECIAL:
        return call.name.equals("<init>") ? null : declared;
      case Opcodes.INVOKEVIRTUAL:
        break;
      default:
        return null; // interface calls may reach lambdas and other runtime-generated classes
    }
    if (declared.isStatic()) {
      return null;
    }
    int access = declared.method().access;
    if ((access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL)) != 0 || declared.owner().isFinal()) {
      return declared.isAbstract() ? null : declared;
    }
    Hierarchy h = pool.hierarchy();
    MethodRef selected = null;
    List<String> receivers = new ArrayList<>();
    receivers.add(call.owner);
    receivers.addAll(h.subtypes(call.owner));
    for (String r : receivers) {
      ClassInfo rc = pool.get(r);
      if (rc == null || rc.isInterface() || rc.isAbstract()) {
        continue;
      }
      MethodRef impl = h.resolveVirtual(r, call.name, call.desc);
      if (impl == null) {
        continue;
      }
      if (selected == null) {
        selected = impl;
      } else if (selected.method() != impl.method()) {
        return null;
      }
    }
    return selected;
  }

  private static Blocked check(
      PassContext ctx, ClassInfo caller, MethodNode m, MethodInsnNode call, Trivial t) {
    ClassPool pool = ctx.pool();
    MethodRef callee = t.ref();
    if (callee.method() == m) {
      return new Blocked("inline.recursive", "The method calls itself.");
    }
    boolean staticCall = call.getOpcode() == Opcodes.INVOKESTATIC;
    if (!staticCall && !pool.hierarchy().isSubtype(call.owner, callee.owner().name())) {
      return new Blocked(
          "inline.needs-cast",
          "The only implementation is declared in a subclass of the type used at the call site.");
    }
    if (t.payload() instanceof FieldInsnNode f) {
      FieldRef field = pool.hierarchy().resolveField(f.owner, f.name, f.desc);
      if (field == null) {
        return new Blocked("inline.unresolved", "The field it accesses could not be resolved.");
      }
      if (!Access.memberAccessible(caller, pool.get(f.owner), field.owner(), field.field().access)
          && !AccessWidener.canWiden(ctx, caller, pool.get(f.owner), field)) {
        return new Blocked(
            "inline.field-not-accessible",
            "Field "
                + JavaNames.pretty(field.owner().originalId(field.field()))
                + " is "
                + Access.describe(field.field().access)
                + " and cannot be accessed directly from "
                + JavaNames.className(caller.originalName())
                + ".");
      }
      if (t.shape() == Shape.SETTER && (field.field().access & Opcodes.ACC_FINAL) != 0) {
        return new Blocked("inline.final-field", "The setter writes a final field.");
      }
    }
    if (staticCall && !InitSafety.removalIsSafe(pool, caller, callee.owner().name())) {
      return new Blocked(
          "inline.class-init",
          "Calling it may run the static initializer of "
              + JavaNames.className(callee.owner().originalName())
              + "; removing the call could change when (or whether) that code runs.");
    }
    return null;
  }

  private static InsnList build(ClassInfo caller, MethodNode m, MethodInsnNode call, Trivial t) {
    InsnList out = new InsnList();
    Type[] args = Type.getArgumentTypes(call.desc);
    boolean staticCall = call.getOpcode() == Opcodes.INVOKESTATIC;
    switch (t.shape()) {
      case GETTER, SETTER -> {
        FieldInsnNode f = (FieldInsnNode) t.payload();
        out.add(new FieldInsnNode(f.getOpcode(), f.owner, f.name, f.desc));
      }
      case STATIC_GETTER, CONSTANT, EMPTY -> {
        for (int i = args.length - 1; i >= 0; i--) {
          out.add(Insns.pop(args[i]));
        }
        if (!staticCall) {
          if (args.length == 0 && receiverIsThis(m, call)) {
            out.add(new InsnNode(Opcodes.POP));
          } else {
            for (AbstractInsnNode n : Insns.nullCheck()) {
              out.add(n);
            }
          }
        }
        if (t.shape() == Shape.STATIC_GETTER) {
          FieldInsnNode f = (FieldInsnNode) t.payload();
          out.add(new FieldInsnNode(Opcodes.GETSTATIC, f.owner, f.name, f.desc));
        } else if (t.shape() == Shape.CONSTANT) {
          out.add(t.payload().clone(null));
        }
      }
    }
    return out;
  }

  /** True if the receiver is certainly {@code this} (so no null check is needed). */
  private static boolean receiverIsThis(MethodNode m, MethodInsnNode call) {
    if ((m.access & Opcodes.ACC_STATIC) != 0) {
      return false;
    }
    AbstractInsnNode prev = Insns.prevStraight(call);
    if (!(prev instanceof VarInsnNode v) || v.getOpcode() != Opcodes.ALOAD || v.var != 0) {
      return false;
    }
    for (AbstractInsnNode i : m.instructions) {
      if (i instanceof VarInsnNode s && s.getOpcode() == Opcodes.ASTORE && s.var == 0) {
        return false;
      }
    }
    return true;
  }
}
