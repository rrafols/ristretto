package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

/**
 * Detects reflective access whose arguments are constants ({@code Class.forName("a.B")}, {@code
 * Foo.class.getDeclaredField("x")}, field updaters, method handle lookups) and keeps the targets
 * automatically. Calls with computed arguments are reported so the user can add rules.
 */
final class ReflectionScanner {

  /** What a reflective API needs: which argument holds the class and which holds the name. */
  private record Api(String display, int classArg, int nameArg, Kind kind) {}

  private enum Kind {
    CLASS_BY_NAME,
    METHOD,
    FIELD,
    CONSTRUCTOR,
    MEMBER
  }

  /** Receiver index used for instance methods called on a Class constant. */
  private static final int RECEIVER = -1;

  private static final Map<String, Api> APIS =
      Map.ofEntries(
          Map.entry("java/lang/Class.forName", new Api("Class.forName", -2, 0, Kind.CLASS_BY_NAME)),
          Map.entry(
              "java/lang/ClassLoader.loadClass",
              new Api("ClassLoader.loadClass", -2, 0, Kind.CLASS_BY_NAME)),
          Map.entry("java/lang/Class.getMethod", new Api("Class.getMethod", RECEIVER, 0, Kind.METHOD)),
          Map.entry(
              "java/lang/Class.getDeclaredMethod",
              new Api("Class.getDeclaredMethod", RECEIVER, 0, Kind.METHOD)),
          Map.entry("java/lang/Class.getField", new Api("Class.getField", RECEIVER, 0, Kind.FIELD)),
          Map.entry(
              "java/lang/Class.getDeclaredField",
              new Api("Class.getDeclaredField", RECEIVER, 0, Kind.FIELD)),
          Map.entry(
              "java/lang/Class.getConstructor",
              new Api("Class.getConstructor", RECEIVER, -2, Kind.CONSTRUCTOR)),
          Map.entry(
              "java/lang/Class.getDeclaredConstructor",
              new Api("Class.getDeclaredConstructor", RECEIVER, -2, Kind.CONSTRUCTOR)),
          Map.entry(
              "java/util/concurrent/atomic/AtomicIntegerFieldUpdater.newUpdater",
              new Api("AtomicIntegerFieldUpdater.newUpdater", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/util/concurrent/atomic/AtomicLongFieldUpdater.newUpdater",
              new Api("AtomicLongFieldUpdater.newUpdater", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/util/concurrent/atomic/AtomicReferenceFieldUpdater.newUpdater",
              new Api("AtomicReferenceFieldUpdater.newUpdater", 0, 2, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findVirtual",
              new Api("Lookup.findVirtual", 0, 1, Kind.METHOD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findStatic",
              new Api("Lookup.findStatic", 0, 1, Kind.METHOD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findSpecial",
              new Api("Lookup.findSpecial", 0, 1, Kind.METHOD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findGetter",
              new Api("Lookup.findGetter", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findSetter",
              new Api("Lookup.findSetter", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findStaticGetter",
              new Api("Lookup.findStaticGetter", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findStaticSetter",
              new Api("Lookup.findStaticSetter", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findVarHandle",
              new Api("Lookup.findVarHandle", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findStaticVarHandle",
              new Api("Lookup.findStaticVarHandle", 0, 1, Kind.FIELD)),
          Map.entry(
              "java/lang/invoke/MethodHandles$Lookup.findConstructor",
              new Api("Lookup.findConstructor", 0, -2, Kind.CONSTRUCTOR)));

  private static final Set<String> OWNERS =
      Set.of(
          "java/lang/Class",
          "java/lang/ClassLoader",
          "java/util/concurrent/atomic/AtomicIntegerFieldUpdater",
          "java/util/concurrent/atomic/AtomicLongFieldUpdater",
          "java/util/concurrent/atomic/AtomicReferenceFieldUpdater",
          "java/lang/invoke/MethodHandles$Lookup");

  private final Reachability reachability;
  private final ClassPool pool;
  private Frame<SourceValue>[] frames;
  private MethodNode method;

  ReflectionScanner(Reachability reachability, ClassPool pool) {
    this.reachability = reachability;
    this.pool = pool;
  }

  static boolean isReflectionCall(MethodInsnNode mi) {
    return OWNERS.contains(mi.owner) && APIS.containsKey(mi.owner + "." + mi.name);
  }

  void scan(ClassInfo owner, MethodNode m, String methodId) {
    Frame<SourceValue>[] frames;
    try {
      frames = new Analyzer<>(new SourceInterpreter()).analyze(owner.name(), m);
    } catch (AnalyzerException | RuntimeException e) {
      return;
    }
    AbstractInsnNode[] insns = m.instructions.toArray();
    this.frames = frames;
    this.method = m;
    for (int i = 0; i < insns.length; i++) {
      if (!(insns[i] instanceof MethodInsnNode mi) || !isReflectionCall(mi)) {
        continue;
      }
      Frame<SourceValue> frame = frames[i];
      if (frame == null) {
        continue;
      }
      Api api = APIS.get(mi.owner + "." + mi.name);
      int args = Type.getArgumentTypes(mi.desc).length;
      int top = frame.getStackSize();
      boolean isStatic = mi.getOpcode() == Opcodes.INVOKESTATIC;
      Object classValue = argument(frame, top, args, api.classArg(), isStatic);
      Object nameValue = argument(frame, top, args, api.nameArg(), isStatic);
      handle(api, classValue, nameValue, methodId);
    }
  }

  private Object argument(Frame<SourceValue> frame, int top, int args, int index, boolean isStatic) {
    if (index == -2) {
      return null;
    }
    int slot = index == RECEIVER ? (isStatic ? -1 : top - args - 1) : top - args + index;
    if (slot < 0 || slot >= top) {
      return null;
    }
    return constant(frame.getStack(slot), 0);
  }

  /**
   * The constant a value certainly holds: an {@code ldc}, possibly stored in a local variable, or a
   * class loaded with {@code Class.forName} from a constant name. Null when unknown.
   */
  private Object constant(SourceValue v, int depth) {
    if (depth > 8 || v.insns.size() != 1) {
      return null;
    }
    AbstractInsnNode src = v.insns.iterator().next();
    if (src instanceof LdcInsnNode ldc) {
      return ldc.cst;
    }
    Frame<SourceValue> at = frames[method.instructions.indexOf(src)];
    if (at == null) {
      return null;
    }
    if (src instanceof VarInsnNode load && load.getOpcode() == Opcodes.ALOAD) {
      SourceValue stored = at.getLocal(load.var);
      if (stored.insns.size() != 1
          || !(stored.insns.iterator().next() instanceof VarInsnNode store)
          || store.getOpcode() != Opcodes.ASTORE) {
        return null;
      }
      Frame<SourceValue> before = frames[method.instructions.indexOf(store)];
      return before == null ? null : constant(before.getStack(before.getStackSize() - 1), depth + 1);
    }
    if (src instanceof MethodInsnNode call
        && call.owner.equals("java/lang/Class")
        && call.name.equals("forName")) {
      int args = Type.getArgumentTypes(call.desc).length;
      Object name = constant(at.getStack(at.getStackSize() - args), depth + 1);
      return name instanceof String s ? Type.getObjectType(JavaNames.internalName(s)) : null;
    }
    return null;
  }

  private void handle(Api api, Object classValue, Object nameValue, String methodId) {
    switch (api.kind()) {
      case CLASS_BY_NAME -> {
        if (!(nameValue instanceof String className)) {
          reachability.addReflectionSite(new ReflectionSite(methodId, api.display(), null, null));
          return;
        }
        ClassInfo c = pool.programClass(JavaNames.internalName(className));
        if (c != null) {
          reachability.reflectiveClass(c, methodId, api.display());
        }
        reachability.addReflectionSite(
            new ReflectionSite(methodId, api.display(), className, c == null ? null : c.name()));
      }
      case CONSTRUCTOR -> {
        if (!(classValue instanceof Type t) || t.getSort() != Type.OBJECT) {
          reachability.addReflectionSite(new ReflectionSite(methodId, api.display(), null, null));
          return;
        }
        ClassInfo c = pool.programClass(t.getInternalName());
        if (c != null) {
          for (MethodNode m : c.node().methods) {
            if (m.name.equals("<init>")) {
              reachability.reflectiveMethod(c, m, methodId, api.display());
            }
          }
        }
        reachability.addReflectionSite(
            new ReflectionSite(
                methodId, api.display(), t.getClassName(), c == null ? null : c.name()));
      }
      default -> {
        if (!(classValue instanceof Type t)
            || t.getSort() != Type.OBJECT
            || !(nameValue instanceof String memberName)) {
          reachability.addReflectionSite(new ReflectionSite(methodId, api.display(), null, null));
          return;
        }
        ClassInfo c = pool.programClass(t.getInternalName());
        String targetId = null;
        if (c != null) {
          targetId = keepMembers(c, memberName, api, methodId);
        }
        reachability.addReflectionSite(
            new ReflectionSite(
                methodId, api.display(), t.getClassName() + "." + memberName, targetId));
      }
    }
  }

  /** Keeps every member with that name in the class and its program superclasses. */
  private String keepMembers(ClassInfo start, String name, Api api, String methodId) {
    String first = null;
    for (ClassInfo c = start; c != null; c = c.superName() == null ? null : pool.programClass(c.superName())) {
      if (api.kind() == Kind.METHOD || api.kind() == Kind.MEMBER) {
        for (MethodNode m : c.node().methods) {
          if (m.name.equals(name)) {
            reachability.reflectiveMethod(c, m, methodId, api.display());
            first = first == null ? c.methodId(m) : first;
          }
        }
      }
      if (api.kind() == Kind.FIELD || api.kind() == Kind.MEMBER) {
        for (FieldNode f : c.node().fields) {
          if (f.name.equals(name)) {
            reachability.reflectiveField(c, f, methodId, api.display());
            first = first == null ? c.fieldId(f) : first;
          }
        }
      }
    }
    return first;
  }
}
