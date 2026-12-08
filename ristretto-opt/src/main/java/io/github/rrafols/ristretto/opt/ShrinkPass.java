package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.analysis.Reachability;
import io.github.rrafols.ristretto.analysis.ReachabilityResult;
import io.github.rrafols.ristretto.analysis.Services;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.CodeSize;
import io.github.rrafols.ristretto.model.Resource;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.Type;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.Opcodes;

/**
 * Removes every class, method and field that the reachability analysis did not reach, then cleans
 * up references to removed classes left in metadata (inner class tables, nest members,
 * annotations, generic signatures, services files).
 */
public final class ShrinkPass implements Pass {

  @Override
  public String id() {
    return "shrink";
  }

  @Override
  public String title() {
    return "Remove unreachable classes and members";
  }

  @Override
  public boolean run(PassContext ctx) {
    ClassPool pool = ctx.pool();
    Reachability.Options options =
        new Reachability.Options(ctx.attributes(), ctx.config(), ctx.journal(), id(), ctx.round() == 0);
    ReachabilityResult r = Reachability.compute(pool, ctx.keep(), options);
    ctx.setReachability(r);
    if (!ctx.config().shrink()) {
      return false;
    }
    boolean first = ctx.round() == 0;
    String why =
        first
            ? "Not reachable from any entry point or keep rule."
            : "Became unreachable after the optimizations of round " + ctx.round() + ".";
    String reason = first ? "shrink.unreachable" : "shrink.unreachable-after-optimization";
    boolean changed = false;

    for (ClassInfo c : pool.programClassList()) {
      if (r.liveClasses().contains(c.name())) {
        continue;
      }
      int bytes =
          c.originalBytes() != null && !c.isCodeModified() ? c.originalBytes().length : estimate(c);
      ctx.journal()
          .event(EventKind.REMOVED, id(), Target.ofClass(c.originalName()))
          .summary("Removed class")
          .detail(
              why + " It had " + c.node().methods.size() + " method(s) and "
                  + c.node().fields.size() + " field(s).")
          .reason(reason)
          .bytes(bytes)
          .log();
      pool.removeProgramClass(c.name());
      ctx.removedClasses().add(c.name());
      changed = true;
    }

    for (ClassInfo c : pool.programClasses()) {
      for (Iterator<MethodNode> it = c.node().methods.iterator(); it.hasNext(); ) {
        MethodNode m = it.next();
        if (r.liveMethods().contains(c.methodId(m))) {
          continue;
        }
        String kind = m.name.equals("<init>") ? "constructor" : "method";
        ctx.journal()
            .event(EventKind.REMOVED, id(), Target.ofId(c.originalId(m)))
            .summary("Removed unused " + kind)
            .detail(why)
            .reason(reason)
            .bytes(CodeSize.method(m))
            .log();
        it.remove();
        changed = true;
      }
      for (Iterator<FieldNode> it = c.node().fields.iterator(); it.hasNext(); ) {
        FieldNode f = it.next();
        if (r.liveFields().contains(c.fieldId(f))) {
          continue;
        }
        ctx.journal()
            .event(EventKind.REMOVED, id(), Target.ofId(c.originalId(f)))
            .summary("Removed unused field")
            .detail(why + " No code reads or writes it.")
            .reason(reason)
            .bytes(CodeSize.field())
            .log();
        it.remove();
        changed = true;
      }
    }
    if (changed) {
      Set<String> removed = ctx.removedClasses();
      for (ClassInfo c : pool.programClasses()) {
        cleanup(c, removed, r);
      }
      pruneServices(pool, removed);
    }
    return changed;
  }

  private static int estimate(ClassInfo c) {
    int size = 64;
    for (MethodNode m : c.node().methods) {
      size += CodeSize.method(m);
    }
    return size + CodeSize.field() * c.node().fields.size();
  }

  /** Removes references to removed classes from metadata. */
  static void cleanup(ClassInfo c, Set<String> removed, ReachabilityResult r) {
    ClassNode n = c.node();
    if (n.innerClasses != null) {
      n.innerClasses.removeIf(ic -> removed.contains(ic.name));
      for (InnerClassNode ic : n.innerClasses) {
        if (ic.outerName != null && removed.contains(ic.outerName)) {
          ic.outerName = null;
        }
      }
    }
    if (n.nestMembers != null) {
      n.nestMembers.removeIf(removed::contains);
      if (n.nestMembers.isEmpty()) {
        n.nestMembers = null;
      }
    }
    if (n.nestHostClass != null && removed.contains(n.nestHostClass)) {
      n.nestHostClass = null;
    }
    if (n.permittedSubclasses != null) {
      n.permittedSubclasses.removeIf(removed::contains);
    }
    if (n.outerClass != null) {
      if (removed.contains(n.outerClass)) {
        n.outerClass = null;
        n.outerMethod = null;
        n.outerMethodDesc = null;
      } else if (n.outerMethod != null
          && r != null
          && !r.liveMethods()
              .contains(io.github.rrafols.ristretto.journal.Ids.method(
                  n.outerClass, n.outerMethod, n.outerMethodDesc))) {
        n.outerMethod = null;
        n.outerMethodDesc = null;
      }
    }
    n.visibleAnnotations = prune(n.visibleAnnotations, removed);
    n.invisibleAnnotations = prune(n.invisibleAnnotations, removed);
    if (n.signature != null && references(n.signature, removed)) {
      n.signature = null;
    }
    for (MethodNode m : n.methods) {
      m.visibleAnnotations = prune(m.visibleAnnotations, removed);
      m.invisibleAnnotations = prune(m.invisibleAnnotations, removed);
      if (m.exceptions != null) {
        m.exceptions.removeIf(removed::contains);
      }
      if (m.signature != null && references(m.signature, removed)) {
        m.signature = null;
      }
      if (m.localVariables != null) {
        m.localVariables.removeIf(lv -> referencesType(lv.desc, removed));
        for (var lv : m.localVariables) {
          if (lv.signature != null && references(lv.signature, removed)) {
            lv.signature = null;
          }
        }
      }
      if (m.visibleParameterAnnotations != null) {
        for (int i = 0; i < m.visibleParameterAnnotations.length; i++) {
          m.visibleParameterAnnotations[i] = prune(m.visibleParameterAnnotations[i], removed);
        }
      }
      if (m.invisibleParameterAnnotations != null) {
        for (int i = 0; i < m.invisibleParameterAnnotations.length; i++) {
          m.invisibleParameterAnnotations[i] = prune(m.invisibleParameterAnnotations[i], removed);
        }
      }
    }
    for (FieldNode f : n.fields) {
      f.visibleAnnotations = prune(f.visibleAnnotations, removed);
      f.invisibleAnnotations = prune(f.invisibleAnnotations, removed);
      if (f.signature != null && references(f.signature, removed)) {
        f.signature = null;
      }
    }
  }

  private static List<AnnotationNode> prune(List<AnnotationNode> list, Set<String> removed) {
    if (list == null) {
      return null;
    }
    list.removeIf(a -> referencesType(a.desc, removed));
    return list.isEmpty() ? null : list;
  }

  private static boolean referencesType(String desc, Set<String> removed) {
    try {
      Type t = Type.getType(desc);
      if (t.getSort() == Type.ARRAY) {
        t = t.getElementType();
      }
      return t.getSort() == Type.OBJECT && removed.contains(t.getInternalName());
    } catch (RuntimeException e) {
      return false;
    }
  }

  private static boolean references(String signature, Set<String> removed) {
    boolean[] found = new boolean[1];
    try {
      new SignatureReader(signature)
          .accept(
              new SignatureVisitor(Opcodes.ASM9) {
                @Override
                public void visitClassType(String name) {
                  if (removed.contains(name)) {
                    found[0] = true;
                  }
                }
              });
    } catch (RuntimeException e) {
      return true;
    }
    return found[0];
  }

  private static void pruneServices(ClassPool pool, Set<String> removed) {
    List<Resource> updated = new ArrayList<>();
    for (Resource res : pool.resources()) {
      if (!res.path().startsWith(Services.PREFIX)) {
        updated.add(res);
        continue;
      }
      String iface = JavaNames.internalName(res.path().substring(Services.PREFIX.length()));
      if (removed.contains(iface)) {
        continue;
      }
      StringBuilder sb = new StringBuilder();
      for (String line : new String(res.data(), StandardCharsets.UTF_8).split("\n")) {
        String provider = Services.providerName(line);
        if (provider == null || !removed.contains(provider)) {
          sb.append(line).append('\n');
        }
      }
      updated.add(new Resource(res.path(), sb.toString().getBytes(StandardCharsets.UTF_8), res.origin()));
    }
    pool.setResources(updated);
  }
}
