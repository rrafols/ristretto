package io.github.rrafols.ristretto.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Type hierarchy queries and JVM-style member resolution over a {@link ClassPool}. Results are
 * cached; the pool drops this object whenever its program classes change.
 */
public final class Hierarchy {
  private static final String OBJECT = "java/lang/Object";

  private final ClassPool pool;
  private final Map<String, Set<String>> supertypes = new HashMap<>();
  private final Map<String, Set<String>> subtypes = new HashMap<>();
  private Map<String, List<String>> directSubtypes;

  Hierarchy(ClassPool pool) {
    this.pool = pool;
  }

  /** All supertypes (classes and interfaces, transitive, excluding {@code type} itself). */
  public Set<String> supertypes(String type) {
    Set<String> cached = supertypes.get(type);
    if (cached != null) {
      return cached;
    }
    Set<String> result = new LinkedHashSet<>();
    Deque<String> work = new ArrayDeque<>();
    ClassInfo start = pool.get(type);
    if (start != null) {
      push(start, work);
    }
    while (!work.isEmpty()) {
      String name = work.pop();
      if (!result.add(name)) {
        continue;
      }
      ClassInfo c = pool.get(name);
      if (c == null) {
        pool.reportMissing(name, type);
        continue;
      }
      push(c, work);
    }
    Set<String> frozen = Collections.unmodifiableSet(result);
    supertypes.put(type, frozen);
    return frozen;
  }

  private static void push(ClassInfo c, Deque<String> work) {
    if (c.superName() != null) {
      work.add(c.superName());
    }
    if (c.interfaces() != null) {
      work.addAll(c.interfaces());
    }
  }

  /** Reflexive subtype test for class types. */
  public boolean isSubtype(String type, String supertype) {
    if (type.equals(supertype) || supertype.equals(OBJECT)) {
      return true;
    }
    return supertypes(type).contains(supertype);
  }

  /** Direct program subtypes (classes extending, or classes/interfaces implementing). */
  public List<String> directSubtypes(String type) {
    if (directSubtypes == null) {
      directSubtypes = new HashMap<>();
      for (ClassInfo c : pool.programClasses()) {
        if (c.superName() != null) {
          directSubtypes.computeIfAbsent(c.superName(), k -> new ArrayList<>()).add(c.name());
        }
        if (c.interfaces() != null) {
          for (String i : c.interfaces()) {
            directSubtypes.computeIfAbsent(i, k -> new ArrayList<>()).add(c.name());
          }
        }
      }
    }
    return directSubtypes.getOrDefault(type, List.of());
  }

  /** All program subtypes, transitively, excluding {@code type} itself. */
  public Set<String> subtypes(String type) {
    Set<String> cached = subtypes.get(type);
    if (cached != null) {
      return cached;
    }
    Set<String> result = new LinkedHashSet<>();
    Deque<String> work = new ArrayDeque<>(directSubtypes(type));
    while (!work.isEmpty()) {
      String name = work.pop();
      if (result.add(name)) {
        work.addAll(directSubtypes(name));
      }
    }
    Set<String> frozen = Collections.unmodifiableSet(result);
    subtypes.put(type, frozen);
    return frozen;
  }

  /**
   * Method resolution (JVMS 5.4.3.3/5.4.3.4): finds the method a symbolic reference points to.
   * Returns {@code null} if it cannot be found.
   */
  public MethodRef resolveMethod(String owner, String name, String desc) {
    ClassInfo start = pool.get(owner);
    if (start == null) {
      return null;
    }
    if (start.isInterface()) {
      MethodNode m = start.method(name, desc);
      if (m != null) {
        return new MethodRef(start, m);
      }
      ClassInfo object = pool.get(OBJECT);
      if (object != null) {
        MethodNode om = object.method(name, desc);
        if (om != null && (om.access & Opcodes.ACC_PUBLIC) != 0) {
          return new MethodRef(object, om);
        }
      }
      return findInInterfaces(List.of(start), name, desc);
    }
    List<ClassInfo> chain = new ArrayList<>();
    for (ClassInfo c = start; c != null; c = c.superName() == null ? null : pool.get(c.superName())) {
      MethodNode m = c.method(name, desc);
      if (m != null) {
        return new MethodRef(c, m);
      }
      chain.add(c);
    }
    return findInInterfaces(chain, name, desc);
  }

  /** Searches the superinterfaces of the given classes, preferring non-abstract methods. */
  private MethodRef findInInterfaces(List<ClassInfo> classes, String name, String desc) {
    MethodRef abstractCandidate = null;
    Set<String> seen = new LinkedHashSet<>();
    Deque<String> work = new ArrayDeque<>();
    for (ClassInfo c : classes) {
      if (c.interfaces() != null) {
        work.addAll(c.interfaces());
      }
    }
    while (!work.isEmpty()) {
      String name0 = work.pop();
      if (!seen.add(name0)) {
        continue;
      }
      ClassInfo i = pool.get(name0);
      if (i == null) {
        continue;
      }
      MethodNode m = i.method(name, desc);
      if (m != null && (m.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0) {
        if ((m.access & Opcodes.ACC_ABSTRACT) == 0) {
          return new MethodRef(i, m);
        }
        if (abstractCandidate == null) {
          abstractCandidate = new MethodRef(i, m);
        }
      }
      if (i.interfaces() != null) {
        work.addAll(i.interfaces());
      }
    }
    return abstractCandidate;
  }

  /**
   * Method selection for a virtual call on a receiver whose runtime class is {@code receiver}:
   * returns the implementation that would run, or {@code null}.
   */
  public MethodRef resolveVirtual(String receiver, String name, String desc) {
    ClassInfo start = pool.get(receiver);
    if (start == null) {
      return null;
    }
    List<ClassInfo> chain = new ArrayList<>();
    for (ClassInfo c = start; c != null; c = c.superName() == null ? null : pool.get(c.superName())) {
      MethodNode m = c.method(name, desc);
      if (m != null && (m.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0) {
        return new MethodRef(c, m);
      }
      chain.add(c);
    }
    MethodRef fromInterface = findInInterfaces(chain, name, desc);
    return fromInterface;
  }

  /** Field resolution (JVMS 5.4.3.2). */
  public FieldRef resolveField(String owner, String name, String desc) {
    ClassInfo c = pool.get(owner);
    while (c != null) {
      FieldNode f = c.field(name, desc);
      if (f != null) {
        return new FieldRef(c, f);
      }
      FieldRef fromInterfaces = fieldInInterfaces(c, name, desc, new LinkedHashSet<>());
      if (fromInterfaces != null) {
        return fromInterfaces;
      }
      c = c.superName() == null ? null : pool.get(c.superName());
    }
    return null;
  }

  private FieldRef fieldInInterfaces(ClassInfo c, String name, String desc, Set<String> seen) {
    if (c.interfaces() == null) {
      return null;
    }
    for (String i : c.interfaces()) {
      if (!seen.add(i)) {
        continue;
      }
      ClassInfo ic = pool.get(i);
      if (ic == null) {
        continue;
      }
      FieldNode f = ic.field(name, desc);
      if (f != null) {
        return new FieldRef(ic, f);
      }
      FieldRef deeper = fieldInInterfaces(ic, name, desc, seen);
      if (deeper != null) {
        return deeper;
      }
    }
    return null;
  }

  /** Common superclass used for stack map frame computation. */
  public String commonSuperClass(String a, String b) {
    if (a.equals(b)) {
      return a;
    }
    ClassInfo ca = pool.get(a);
    ClassInfo cb = pool.get(b);
    if (ca == null || cb == null) {
      if (ca == null) {
        pool.reportMissing(a, "<frames>");
      }
      if (cb == null) {
        pool.reportMissing(b, "<frames>");
      }
      return OBJECT;
    }
    if (isSubtype(b, a) && !ca.isInterface()) {
      return a;
    }
    if (isSubtype(a, b) && !cb.isInterface()) {
      return b;
    }
    if (ca.isInterface() || cb.isInterface()) {
      return OBJECT;
    }
    for (ClassInfo c = ca; c != null; c = c.superName() == null ? null : pool.get(c.superName())) {
      if (isSubtype(b, c.name())) {
        return c.name();
      }
    }
    return OBJECT;
  }
}
