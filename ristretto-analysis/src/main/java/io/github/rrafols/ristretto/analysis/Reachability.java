package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.config.AttributePolicy;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.FieldRef;
import io.github.rrafols.ristretto.model.Hierarchy;
import io.github.rrafols.ristretto.model.MethodRef;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.RecordComponentNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.ConstantDynamic;

/**
 * Whole-program reachability, in the style of Rapid Type Analysis: starting from the roots, it
 * follows calls, field accesses and type references; virtual calls only dispatch to classes that
 * are actually instantiated. Every live item records the first {@link Reason} it became live, which
 * gives the "why is this kept" chains in the report.
 */
public final class Reachability {

  /** Inputs that do not change between rounds. */
  public record Options(
      AttributePolicy attributes,
      Configuration config,
      Journal journal,
      String pass,
      boolean emitEvents) {}

  private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";
  private static final Set<String> SERIALIZATION_METHODS =
      Set.of(
          "writeObject(Ljava/io/ObjectOutputStream;)V",
          "readObject(Ljava/io/ObjectInputStream;)V",
          "readObjectNoData()V",
          "writeReplace()Ljava/lang/Object;",
          "readResolve()Ljava/lang/Object;");

  private final ClassPool pool;
  private final Hierarchy h;
  private final KeepInfo keep;
  private final Options opts;

  private final Set<String> liveClasses = new HashSet<>();
  private final Set<String> liveMethods = new HashSet<>();
  private final Set<String> liveFields = new HashSet<>();
  private final Set<String> instantiated = new LinkedHashSet<>();
  private final Map<String, Reason> reasons = new HashMap<>();
  private final ArrayDeque<ClassInfo> classQueue = new ArrayDeque<>();
  private final ArrayDeque<MethodRef> methodQueue = new ArrayDeque<>();
  private final Map<String, Set<String>> callSitesBySig = new HashMap<>();
  private final Map<String, String> callSiteCaller = new HashMap<>();
  private final Map<String, Set<String>> librarySigCache = new HashMap<>();
  private final Map<String, List<String>> services;
  private final Set<String> servicesRooted = new HashSet<>();
  private final Map<String, Set<String>> unresolvedMembers = new TreeMap<>();
  private final List<ReflectionSite> reflectionSites = new ArrayList<>();
  /** Methods that read class names at runtime (method id → API used). */
  private final Map<String, String> classNameReaders = new TreeMap<>();

  private static final Set<String> CLASS_NAME_GETTERS =
      Set.of("getName", "getSimpleName", "getCanonicalName", "getTypeName", "getPackageName");
  private final ReflectionScanner reflection;

  private Reachability(ClassPool pool, KeepInfo keep, Options opts) {
    this.pool = pool;
    this.h = pool.hierarchy();
    this.keep = keep;
    this.opts = opts;
    this.services = Services.parse(pool);
    this.reflection = new ReflectionScanner(this, pool);
  }

  public static ReachabilityResult compute(ClassPool pool, KeepInfo keep, Options opts) {
    return new Reachability(pool, keep, opts).run();
  }

  private ReachabilityResult run() {
    for (String id : keep.roots()) {
      List<Reason> rs = keep.reasons(id);
      Reason reason = rs.isEmpty() ? Reason.root(ReasonKind.KEEP_RULE, "keep") : rs.get(0);
      root(id, reason);
    }
    for (Map.Entry<String, List<String>> e : services.entrySet()) {
      if (!pool.isProgram(e.getKey())) {
        rootServices(e.getKey());
      }
    }
    drain();
    if (opts.emitEvents()) {
      reportProblems();
    }
    return new ReachabilityResult(
        liveClasses, liveMethods, liveFields, instantiated, reasons, reflectionSites);
  }

  private void drain() {
    while (!classQueue.isEmpty() || !methodQueue.isEmpty()) {
      if (!classQueue.isEmpty()) {
        processClass(classQueue.poll());
      } else {
        processMethod(methodQueue.poll());
      }
    }
  }

  // ---------------------------------------------------------------- marking

  void root(String id, Reason reason) {
    String owner = Ids.owner(id);
    ClassInfo c = pool.programClass(owner);
    if (c == null) {
      return;
    }
    if (Ids.isMethod(id)) {
      MethodNode m = c.method(Ids.memberName(id), Ids.memberDesc(id));
      if (m != null) {
        markMethod(c, m, reason);
        if (m.name.equals("<init>") && !c.isAbstract() && !c.isInterface()) {
          instantiate(c, reason);
        }
      }
    } else if (Ids.isField(id)) {
      FieldNode f = c.field(Ids.memberName(id), Ids.memberDesc(id));
      if (f != null) {
        markField(c, f, reason);
      }
    } else {
      markClass(owner, reason);
    }
  }

  void markClass(String name, Reason reason) {
    if (name == null) {
      return;
    }
    if (name.startsWith("[")) {
      markType(Type.getType(name), reason);
      return;
    }
    if (liveClasses.contains(name)) {
      return;
    }
    ClassInfo c = pool.get(name);
    if (c == null) {
      pool.reportMissing(name, reason.from());
      return;
    }
    if (c.isLibrary()) {
      return;
    }
    liveClasses.add(name);
    reasons.putIfAbsent(name, reason);
    classQueue.add(c);
  }

  void markMethod(ClassInfo c, MethodNode m, Reason reason) {
    if (c.isLibrary()) {
      return;
    }
    String id = c.methodId(m);
    if (!liveMethods.add(id)) {
      return;
    }
    reasons.putIfAbsent(id, reason);
    markClass(c.name(), Reason.of(ReasonKind.MEMBER_OWNER, id));
    methodQueue.add(new MethodRef(c, m));
  }

  void markField(ClassInfo c, FieldNode f, Reason reason) {
    if (c.isLibrary()) {
      return;
    }
    String id = c.fieldId(f);
    if (!liveFields.add(id)) {
      return;
    }
    reasons.putIfAbsent(id, reason);
    markClass(c.name(), Reason.of(ReasonKind.MEMBER_OWNER, id));
    markType(Type.getType(f.desc), Reason.of(ReasonKind.DESCRIPTOR, id));
    if (keepsAnnotations()) {
      markAnnotations(f.visibleAnnotations, id);
      markAnnotations(f.invisibleAnnotations, id);
    }
  }

  void markType(Type t, Reason reason) {
    switch (t.getSort()) {
      case Type.OBJECT -> markClass(t.getInternalName(), reason);
      case Type.ARRAY -> markType(t.getElementType(), reason);
      case Type.METHOD -> {
        for (Type a : t.getArgumentTypes()) {
          markType(a, reason);
        }
        markType(t.getReturnType(), reason);
      }
      default -> {}
    }
  }

  void instantiate(ClassInfo c, Reason reason) {
    if (c.isLibrary() || !instantiated.add(c.name())) {
      return;
    }
    markClass(c.name(), reason);
    Set<String> librarySigs = libraryVirtualSignatures(c);
    for (ClassInfo t : programTypesOf(c)) {
      for (MethodNode m : t.node().methods) {
        if ((m.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) != 0 || m.name.startsWith("<")) {
          continue;
        }
        String sig = m.name + m.desc;
        Set<String> owners = callSitesBySig.get(sig);
        if (owners != null) {
          for (String owner : List.copyOf(owners)) {
            if (h.isSubtype(c.name(), owner)) {
              dispatch(c.name(), m.name, m.desc, callSiteCaller.get(owner + "." + sig), owner);
            }
          }
        }
        if (librarySigs.contains(sig)) {
          MethodRef target = h.resolveVirtual(c.name(), m.name, m.desc);
          if (target != null && target.isProgram()) {
            markMethod(
                target.owner(),
                target.method(),
                new Reason(ReasonKind.LIBRARY_OVERRIDE, c.name(), null));
          }
        }
      }
    }
  }

  /** The class itself plus its program superclasses and superinterfaces. */
  private List<ClassInfo> programTypesOf(ClassInfo c) {
    List<ClassInfo> result = new ArrayList<>();
    result.add(c);
    for (String s : h.supertypes(c.name())) {
      ClassInfo sc = pool.programClass(s);
      if (sc != null) {
        result.add(sc);
      }
    }
    return result;
  }

  /** Instance method signatures declared by library supertypes of {@code c}. */
  private Set<String> libraryVirtualSignatures(ClassInfo c) {
    Set<String> sigs = new HashSet<>();
    for (String s : h.supertypes(c.name())) {
      ClassInfo lib = pool.get(s);
      if (lib == null || lib.isProgram()) {
        continue;
      }
      sigs.addAll(
          librarySigCache.computeIfAbsent(
              s,
              k -> {
                Set<String> set = new HashSet<>();
                for (MethodNode m : lib.node().methods) {
                  if ((m.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0
                      && !m.name.startsWith("<")) {
                    set.add(m.name + m.desc);
                  }
                }
                return set;
              }));
    }
    return sigs;
  }

  private void registerCallSite(String owner, String name, String desc, String callerId) {
    String sig = name + desc;
    String key = owner + "." + sig;
    if (callSiteCaller.containsKey(key)) {
      return;
    }
    callSiteCaller.put(key, callerId);
    callSitesBySig.computeIfAbsent(sig, k -> new LinkedHashSet<>()).add(owner);
    if (instantiated.contains(owner)) {
      dispatch(owner, name, desc, callerId, owner);
    }
    for (String sub : h.subtypes(owner)) {
      if (instantiated.contains(sub)) {
        dispatch(sub, name, desc, callerId, owner);
      }
    }
  }

  private void dispatch(String receiver, String name, String desc, String callerId, String owner) {
    MethodRef target = h.resolveVirtual(receiver, name, desc);
    if (target != null && target.isProgram()) {
      markMethod(
          target.owner(),
          target.method(),
          new Reason(
              ReasonKind.VIRTUAL_DISPATCH,
              callerId,
              "call to " + JavaNames.className(owner) + "." + name + " on " + receiver));
    }
  }

  private void rootServices(String iface) {
    if (!servicesRooted.add(iface)) {
      return;
    }
    List<String> providers = services.getOrDefault(iface, List.of());
    for (String provider : providers) {
      ClassInfo p = pool.programClass(provider);
      if (p == null) {
        continue;
      }
      Reason reason =
          Reason.root(
              ReasonKind.SERVICE,
              "listed in " + Services.PREFIX + JavaNames.className(iface));
      markClass(provider, reason);
      MethodNode ctor = p.method("<init>", "()V");
      if (ctor != null) {
        markMethod(p, ctor, reason);
      }
      instantiate(p, reason);
    }
  }

  // ------------------------------------------------------------- processing

  private boolean keepsAnnotations() {
    return opts.attributes().keeps("RuntimeVisibleAnnotations");
  }

  private void processClass(ClassInfo c) {
    String name = c.name();
    Reason asSuper = Reason.of(ReasonKind.SUPERTYPE, name);
    markClass(c.superName(), asSuper);
    if (c.interfaces() != null) {
      for (String i : c.interfaces()) {
        markClass(i, asSuper);
      }
    }
    MethodNode clinit = c.method("<clinit>", "()V");
    if (clinit != null) {
      markMethod(c, clinit, Reason.of(ReasonKind.CLASS_INIT, name));
    }
    if (c.node().nestHostClass != null) {
      markClass(c.node().nestHostClass, Reason.of(ReasonKind.NEST, name));
    }
    if (keepsAnnotations()) {
      markAnnotations(c.node().visibleAnnotations, name);
      if (opts.attributes().keeps("RuntimeInvisibleAnnotations")) {
        markAnnotations(c.node().invisibleAnnotations, name);
      }
    }
    if (c.isEnum()) {
      keepEnumSupport(c);
    }
    if (c.isAnnotation()) {
      for (MethodNode m : c.node().methods) {
        markMethod(c, m, Reason.of(ReasonKind.ANNOTATION, name));
        keep.pin(c.methodId(m), Reason.root(ReasonKind.IMPLICIT, "annotation element"));
      }
    }
    if (c.isRecord()) {
      for (RecordComponentNode rc : c.node().recordComponents) {
        Reason r = Reason.root(ReasonKind.IMPLICIT, "record component (read by reflection)");
        keep.pin(Ids.field(name, rc.name, rc.descriptor), r);
        keep.pin(Ids.method(name, rc.name, "()" + rc.descriptor), r);
      }
      if (usesGeneratedToString(c)) {
        // The simple name of a nested record comes from InnerClasses, so the enclosing classes
        // keep their names too.
        Reason r = Reason.root(ReasonKind.IMPLICIT, "record toString() prints the class name");
        for (String n = name; n != null; n = declaringClass(n)) {
          keep.add(n, EnumSet.of(KeepInfo.Flag.NO_OBFUSCATE), r);
        }
      }
    }
    if (h.isSubtype(name, "java/io/Serializable") && !name.equals("java/io/Serializable")) {
      keepSerialization(c);
    }
    for (MethodNode m : c.node().methods) {
      if ((m.access & Opcodes.ACC_NATIVE) != 0) {
        Reason r = Reason.root(ReasonKind.IMPLICIT, "native method: JNI binds it by name");
        keep.pin(name, r);
        keep.pin(c.methodId(m), r);
      }
    }
    for (KeepInfo.Conditional cond : keep.conditionalFor(name)) {
      if (cond.flags().contains(KeepInfo.Flag.NO_SHRINK)) {
        root(cond.memberId(), cond.reason());
      }
    }
    if (services.containsKey(name)) {
      rootServices(name);
    }
  }

  private void keepEnumSupport(ClassInfo c) {
    String name = c.name();
    Reason reason = Reason.of(ReasonKind.ENUM, name);
    Reason pin = Reason.root(ReasonKind.IMPLICIT, "enum: values() is called reflectively");
    MethodNode values = c.method("values", "()[L" + name + ";");
    if (values != null) {
      markMethod(c, values, reason);
      keep.pin(c.methodId(values), pin);
    }
    MethodNode valueOf = c.method("valueOf", "(Ljava/lang/String;)L" + name + ";");
    if (valueOf != null) {
      markMethod(c, valueOf, reason);
      keep.pin(c.methodId(valueOf), pin);
    }
  }

  private void keepSerialization(ClassInfo c) {
    Reason reason = Reason.of(ReasonKind.SERIALIZATION, c.name());
    Reason pin = Reason.root(ReasonKind.IMPLICIT, "used by Java serialization");
    for (MethodNode m : c.node().methods) {
      if (SERIALIZATION_METHODS.contains(m.name + m.desc)) {
        markMethod(c, m, reason);
        keep.pin(c.methodId(m), pin);
      }
    }
    for (FieldNode f : c.node().fields) {
      if ((f.name.equals("serialVersionUID") && f.desc.equals("J"))
          || f.name.equals("serialPersistentFields")) {
        markField(c, f, reason);
        keep.pin(c.fieldId(f), pin);
      } else if ((f.access & (Opcodes.ACC_STATIC | Opcodes.ACC_TRANSIENT)) == 0) {
        // Part of the serialized form: written and matched by name.
        markField(c, f, reason);
        keep.add(
            c.fieldId(f),
            EnumSet.of(KeepInfo.Flag.NO_OBFUSCATE),
            Reason.root(ReasonKind.IMPLICIT, "serializable field: the serialized form uses its name"));
      }
    }
    if (c.isRecord() && c.node().recordComponents != null) {
      // Records are deserialized through their canonical constructor.
      StringBuilder desc = new StringBuilder("(");
      c.node().recordComponents.forEach(rc -> desc.append(rc.descriptor));
      MethodNode ctor = c.method("<init>", desc.append(")V").toString());
      if (ctor != null) {
        markMethod(c, ctor, reason);
        keep.pin(c.methodId(ctor), pin);
      }
    }
  }

  /** The class that declares {@code name} as a member class, per its InnerClasses entry. */
  private String declaringClass(String name) {
    ClassInfo c = pool.programClass(name);
    if (c == null || c.node().innerClasses == null) {
      return null;
    }
    for (var ic : c.node().innerClasses) {
      if (ic.name.equals(name)) {
        return ic.outerName;
      }
    }
    return null;
  }

  /** True if the record's toString() is the one generated by {@code ObjectMethods}. */
  private static boolean usesGeneratedToString(ClassInfo c) {
    MethodNode m = c.method("toString", "()Ljava/lang/String;");
    if (m == null || m.instructions == null) {
      return false;
    }
    for (var insn : m.instructions) {
      if (insn instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode indy
          && indy.bsm.getOwner().equals("java/lang/runtime/ObjectMethods")) {
        return true;
      }
    }
    return false;
  }

  private void markAnnotations(List<AnnotationNode> annotations, String from) {
    if (annotations == null) {
      return;
    }
    for (AnnotationNode a : annotations) {
      markType(Type.getType(a.desc), Reason.of(ReasonKind.ANNOTATION, from));
      if (a.values != null) {
        for (int i = 1; i < a.values.size(); i += 2) {
          markAnnotationValue(a.values.get(i), from);
        }
      }
    }
  }

  private void markAnnotationValue(Object value, String from) {
    Reason reason = Reason.of(ReasonKind.REFERENCED, from);
    if (value instanceof Type t) {
      markType(t, reason);
    } else if (value instanceof String[] enumValue) {
      markType(Type.getType(enumValue[0]), reason);
    } else if (value instanceof AnnotationNode nested) {
      markAnnotations(List.of(nested), from);
    } else if (value instanceof List<?> list) {
      for (Object o : list) {
        markAnnotationValue(o, from);
      }
    }
  }

  private void processMethod(MethodRef ref) {
    ClassInfo c = ref.owner();
    MethodNode m = ref.method();
    String id = ref.id();
    markType(Type.getMethodType(m.desc), Reason.of(ReasonKind.DESCRIPTOR, id));
    if (keepsAnnotations()) {
      markAnnotations(m.visibleAnnotations, id);
      if (m.visibleParameterAnnotations != null) {
        for (List<AnnotationNode> p : m.visibleParameterAnnotations) {
          markAnnotations(p, id);
        }
      }
      if (m.annotationDefault != null) {
        markAnnotationValue(m.annotationDefault, id);
      }
    }
    if (m.instructions.size() == 0) {
      return;
    }
    Reason referenced = Reason.of(ReasonKind.REFERENCED, id);
    boolean hasReflection = false;
    for (AbstractInsnNode insn : m.instructions) {
      switch (insn) {
        case TypeInsnNode t -> {
          if (t.getOpcode() == Opcodes.NEW) {
            ClassInfo k = pool.get(t.desc);
            if (k == null) {
              pool.reportMissing(t.desc, id);
            } else {
              instantiate(k, Reason.of(ReasonKind.INSTANTIATED, id));
            }
          } else {
            markClass(t.desc, referenced);
          }
        }
        case MultiANewArrayInsnNode t -> markType(Type.getType(t.desc), referenced);
        case FieldInsnNode f -> {
          markClass(f.owner, referenced);
          FieldRef target = h.resolveField(f.owner, f.name, f.desc);
          if (target == null) {
            unresolved(f.owner, Ids.field(f.owner, f.name, f.desc), id);
          } else {
            markField(target.owner(), target.field(), referenced);
          }
        }
        case MethodInsnNode mi -> {
          hasReflection |= ReflectionScanner.isReflectionCall(mi);
          if (mi.owner.equals("java/lang/Class") && CLASS_NAME_GETTERS.contains(mi.name)) {
            classNameReaders.putIfAbsent(id, "Class." + mi.name + "()");
          }
          handleCall(mi, id);
        }
        case InvokeDynamicInsnNode indy -> handleIndy(indy, id);
        case LdcInsnNode ldc -> markConstant(ldc.cst, id);
        case FrameNode frame -> {
          markFrameTypes(frame.local, referenced);
          markFrameTypes(frame.stack, referenced);
        }
        default -> {}
      }
    }
    for (TryCatchBlockNode tcb : m.tryCatchBlocks) {
      if (tcb.type != null) {
        markClass(tcb.type, referenced);
      }
    }
    if (hasReflection) {
      reflection.scan(c, m, id);
    }
  }

  private void markFrameTypes(List<Object> types, Reason reason) {
    if (types == null) {
      return;
    }
    for (Object o : types) {
      if (o instanceof String s) {
        markClass(s, reason);
      }
    }
  }

  private void handleCall(MethodInsnNode mi, String callerId) {
    Reason referenced = Reason.of(ReasonKind.REFERENCED, callerId);
    markClass(mi.owner, referenced);
    if (mi.owner.startsWith("[")) {
      return;
    }
    MethodRef target = h.resolveMethod(mi.owner, mi.name, mi.desc);
    if (target == null) {
      if (!isSignaturePolymorphic(mi.owner)) {
        unresolved(mi.owner, Ids.method(mi.owner, mi.name, mi.desc), callerId);
      }
      return;
    }
    markMethod(target.owner(), target.method(), Reason.of(ReasonKind.CALLED, callerId));
    int op = mi.getOpcode();
    if (op == Opcodes.INVOKEVIRTUAL || op == Opcodes.INVOKEINTERFACE) {
      registerCallSite(mi.owner, mi.name, mi.desc, callerId);
    }
  }

  private static boolean isSignaturePolymorphic(String owner) {
    return owner.equals("java/lang/invoke/MethodHandle")
        || owner.equals("java/lang/invoke/VarHandle");
  }

  private void handleIndy(InvokeDynamicInsnNode indy, String callerId) {
    markHandle(indy.bsm, callerId);
    for (Object arg : indy.bsmArgs) {
      markConstant(arg, callerId);
    }
    markType(Type.getMethodType(indy.desc), Reason.of(ReasonKind.REFERENCED, callerId));
    if (indy.bsm.getOwner().equals(LAMBDA_METAFACTORY) && indy.bsmArgs.length > 0
        && indy.bsmArgs[0] instanceof Type samType) {
      String iface = Type.getReturnType(indy.desc).getInternalName();
      ClassInfo ic = pool.programClass(iface);
      if (ic != null) {
        Reason reason = Reason.of(ReasonKind.LAMBDA, callerId);
        // The lambda object is an instance of a JDK-generated class implementing the interface.
        instantiate(ic, reason);
        MethodRef sam = h.resolveMethod(iface, indy.name, samType.getDescriptor());
        if (sam != null) {
          markMethod(sam.owner(), sam.method(), reason);
        }
      }
    }
  }

  private void markConstant(Object cst, String fromId) {
    Reason reason = Reason.of(ReasonKind.REFERENCED, fromId);
    switch (cst) {
      case Type t -> markType(t, reason);
      case Handle handle -> markHandle(handle, fromId);
      case ConstantDynamic condy -> {
        markHandle(condy.getBootstrapMethod(), fromId);
        markType(Type.getType(condy.getDescriptor()), reason);
        for (int i = 0; i < condy.getBootstrapMethodArgumentCount(); i++) {
          markConstant(condy.getBootstrapMethodArgument(i), fromId);
        }
      }
      default -> {}
    }
  }

  private void markHandle(Handle handle, String fromId) {
    Reason referenced = Reason.of(ReasonKind.REFERENCED, fromId);
    markClass(handle.getOwner(), referenced);
    int tag = handle.getTag();
    if (tag <= Opcodes.H_PUTSTATIC) {
      FieldRef f = h.resolveField(handle.getOwner(), handle.getName(), handle.getDesc());
      if (f != null) {
        markField(f.owner(), f.field(), referenced);
      }
      return;
    }
    MethodRef target = h.resolveMethod(handle.getOwner(), handle.getName(), handle.getDesc());
    if (target == null) {
      return;
    }
    markMethod(target.owner(), target.method(), Reason.of(ReasonKind.CALLED, fromId));
    if (tag == Opcodes.H_INVOKEVIRTUAL || tag == Opcodes.H_INVOKEINTERFACE) {
      registerCallSite(handle.getOwner(), handle.getName(), handle.getDesc(), fromId);
    } else if (tag == Opcodes.H_NEWINVOKESPECIAL) {
      instantiate(target.owner(), Reason.of(ReasonKind.INSTANTIATED, fromId));
    }
  }

  private void unresolved(String owner, String memberId, String fromId) {
    if (pool.get(owner) == null) {
      pool.reportMissing(owner, fromId);
      return;
    }
    unresolvedMembers.computeIfAbsent(memberId, k -> new TreeSet<>()).add(fromId);
  }

  // ---------------------------------------------------------- reflection API

  /** Called by the reflection scanner when a class is used by name. */
  void reflectiveClass(ClassInfo c, String fromId, String api) {
    Reason reason = new Reason(ReasonKind.REFLECTION, fromId, api);
    markClass(c.name(), reason);
    keep.pin(c.name(), reason);
    MethodNode ctor = c.method("<init>", "()V");
    if (ctor != null && !c.isAbstract() && !c.isInterface()) {
      markMethod(c, ctor, reason);
      keep.pin(c.methodId(ctor), reason);
      instantiate(c, reason);
    }
  }

  void reflectiveMethod(ClassInfo c, MethodNode m, String fromId, String api) {
    Reason reason = new Reason(ReasonKind.REFLECTION, fromId, api);
    markMethod(c, m, reason);
    keep.pin(c.methodId(m), reason);
    if (m.name.equals("<init>") && !c.isAbstract() && !c.isInterface()) {
      instantiate(c, reason);
    }
  }

  void reflectiveField(ClassInfo c, FieldNode f, String fromId, String api) {
    Reason reason = new Reason(ReasonKind.REFLECTION, fromId, api);
    markField(c, f, reason);
    keep.pin(c.fieldId(f), reason);
  }

  void addReflectionSite(ReflectionSite site) {
    reflectionSites.add(site);
  }

  // -------------------------------------------------------------- reporting

  private void reportProblems() {
    Journal journal = opts.journal();
    for (Map.Entry<String, Set<String>> e : pool.missing().entrySet()) {
      String cls = e.getKey();
      if (opts.config().isDontWarn(JavaNames.className(cls))) {
        continue;
      }
      Set<String> from = e.getValue();
      journal
          .event(EventKind.WARNING, opts.pass(), Target.ofClass(cls))
          .summary("Missing class " + JavaNames.className(cls))
          .detail(
              "Referenced from "
                  + from.size()
                  + " place(s), e.g. "
                  + from.stream().limit(3).map(JavaNames::pretty).toList()
                  + ". Add the jar that contains it with --lib, or silence with -dontwarn "
                  + JavaNames.className(cls))
          .reason("missing.class")
          .log();
    }
    for (Map.Entry<String, Set<String>> e : unresolvedMembers.entrySet()) {
      String member = e.getKey();
      if (opts.config().isDontWarn(JavaNames.className(Ids.owner(member)))) {
        continue;
      }
      journal
          .event(EventKind.WARNING, opts.pass(), Target.ofId(member))
          .summary("Unresolved reference to " + JavaNames.pretty(member))
          .detail(
              "The member does not exist in the class found on the classpath; referenced from "
                  + e.getValue().stream().limit(3).map(JavaNames::pretty).toList()
                  + ". This usually means a library version mismatch.")
          .reason("missing.member")
          .log();
    }
    if (opts.config().obfuscate()) {
      classNameReaders.forEach(
          (methodId, api) ->
              journal
                  .event(
                      EventKind.WARNING,
                      opts.pass(),
                      Target.ofMethod(
                          Ids.owner(methodId), Ids.memberName(methodId), Ids.memberDesc(methodId)))
                  .summary("Reads class names at runtime (" + api + ")")
                  .detail(
                      "Renamed classes report their new names here. If the name is shown to users,"
                          + " logged for humans or persisted, keep the names of the classes"
                          + " involved with -keepnames.")
                  .reason("reflection.class-name")
                  .log());
    }
    for (ReflectionSite site : reflectionSites) {
      Target target = Target.ofMethod(
          Ids.owner(site.methodId()),
          Ids.memberName(site.methodId()),
          Ids.memberDesc(site.methodId()));
      if (site.isDynamic()) {
        journal
            .event(EventKind.WARNING, opts.pass(), target)
            .summary(site.api() + " with a value computed at runtime")
            .detail(
                "Ristretto cannot know which classes or members are used here. Anything accessed"
                    + " this way must be kept with a -keep rule, or it may be removed or renamed.")
            .reason("reflection.dynamic")
            .log();
      } else {
        journal
            .event(EventKind.KEPT, opts.pass(), target)
            .summary(site.api() + "(\"" + site.argument() + "\") detected")
            .detail(
                site.targetId() == null
                    ? "Target not found in the program."
                    : "Kept " + JavaNames.pretty(site.targetId())
                        + " and its name automatically.")
            .reason("reflection.constant")
            .log();
      }
    }
  }

  /** Visible for {@link ReflectionScanner}. */
  ClassPool pool() {
    return pool;
  }
}
