package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.config.AttributePolicy;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.RecordComponentNode;

/** Removes optional attributes (debug info, invisible annotations...) per the attribute policy. */
public final class StripAttributesPass implements Pass {

  @Override
  public String id() {
    return "strip-attributes";
  }

  @Override
  public String title() {
    return "Strip debug information and unused metadata";
  }

  @Override
  public boolean run(PassContext ctx) {
    AttributePolicy policy = ctx.attributes();
    String rename = ctx.config().obfuscate() ? ctx.config().renameSourceFileAttribute() : null;
    boolean changed = false;
    for (ClassInfo c : ctx.pool().programClasses()) {
      Map<String, int[]> stripped = new TreeMap<>(); // attribute -> {count, bytes}
      strip(c.node(), policy, stripped, name -> ctx.keep().has(name, KeepInfo.Flag.NO_OBFUSCATE));
      if (rename != null && c.node().sourceFile != null) {
        c.node().sourceFile = rename;
      }
      if (stripped.isEmpty()) {
        continue;
      }
      changed = true;
      int bytes = stripped.values().stream().mapToInt(v -> v[1]).sum();
      ctx.journal()
          .event(EventKind.STRIPPED, id(), Target.ofClass(c.originalName()))
          .summary("Stripped " + String.join(", ", stripped.keySet()))
          .detail(
              stripped.entrySet().stream()
                  .map(e -> e.getKey() + ": " + e.getValue()[0] + " entr" + (e.getValue()[0] == 1 ? "y" : "ies") + ", ≈" + e.getValue()[1] + " bytes")
                  .collect(Collectors.joining("\n"))
                  + "\nPolicy: " + policy.describe())
          .reason("strip.attributes")
          .bytes(bytes)
          .log();
    }
    return changed;
  }

  private static void count(Map<String, int[]> stripped, String attr, int entries, int bytes) {
    int[] v = stripped.computeIfAbsent(attr, k -> new int[2]);
    v[0] += entries;
    v[1] += bytes;
  }

  /**
   * Strips one class.
   *
   * @param namePinned whether a class keeps its name; {@code InnerClasses} entries between two such
   *     classes survive even when the attribute is stripped, so {@code getSimpleName()} (used by
   *     record {@code toString()}, logging and serialization frameworks) keeps working
   */
  static void strip(ClassNode n, AttributePolicy p, Map<String, int[]> out, Predicate<String> namePinned) {
    if (n.sourceFile != null && !p.keeps("SourceFile")) {
      count(out, "SourceFile", 1, 8);
      n.sourceFile = null;
    }
    if (n.sourceDebug != null && !p.keeps("SourceDebugExtension")) {
      count(out, "SourceDebugExtension", 1, 6 + n.sourceDebug.length());
      n.sourceDebug = null;
    }
    if (n.signature != null && !p.keeps("Signature")) {
      count(out, "Signature", 1, 8);
      n.signature = null;
    }
    if (n.innerClasses != null && !n.innerClasses.isEmpty() && !p.keeps("InnerClasses")) {
      int before = n.innerClasses.size();
      n.innerClasses.removeIf(
          ic -> ic.outerName == null || !namePinned.test(ic.name) || !namePinned.test(ic.outerName));
      int removed = before - n.innerClasses.size();
      if (removed > 0) {
        count(out, "InnerClasses", removed, (n.innerClasses.isEmpty() ? 6 : 0) + 8 * removed);
      }
    }
    if (n.outerClass != null && !p.keeps("EnclosingMethod")) {
      count(out, "EnclosingMethod", 1, 10);
      n.outerClass = null;
      n.outerMethod = null;
      n.outerMethodDesc = null;
    }
    if ((n.access & Opcodes.ACC_DEPRECATED) != 0 && !p.keeps("Deprecated")) {
      count(out, "Deprecated", 1, 6);
      n.access &= ~Opcodes.ACC_DEPRECATED;
    }
    n.visibleAnnotations = annotations(n.visibleAnnotations, "RuntimeVisibleAnnotations", p, out);
    n.invisibleAnnotations = annotations(n.invisibleAnnotations, "RuntimeInvisibleAnnotations", p, out);
    n.visibleTypeAnnotations = annotations(n.visibleTypeAnnotations, "RuntimeVisibleTypeAnnotations", p, out);
    n.invisibleTypeAnnotations = annotations(n.invisibleTypeAnnotations, "RuntimeInvisibleTypeAnnotations", p, out);
    if (n.attrs != null) {
      n.attrs.removeIf(a -> !p.keeps(a.type) && countTrue(out, a.type));
    }
    if (n.recordComponents != null) {
      for (RecordComponentNode rc : n.recordComponents) {
        if (rc.signature != null && !p.keeps("Signature")) {
          rc.signature = null;
        }
        rc.visibleAnnotations = annotations(rc.visibleAnnotations, "RuntimeVisibleAnnotations", p, out);
        rc.invisibleAnnotations = annotations(rc.invisibleAnnotations, "RuntimeInvisibleAnnotations", p, out);
        rc.visibleTypeAnnotations = annotations(rc.visibleTypeAnnotations, "RuntimeVisibleTypeAnnotations", p, out);
        rc.invisibleTypeAnnotations = annotations(rc.invisibleTypeAnnotations, "RuntimeInvisibleTypeAnnotations", p, out);
      }
    }
    for (FieldNode f : n.fields) {
      if (f.signature != null && !p.keeps("Signature")) {
        count(out, "Signature", 1, 8);
        f.signature = null;
      }
      if ((f.access & Opcodes.ACC_DEPRECATED) != 0 && !p.keeps("Deprecated")) {
        f.access &= ~Opcodes.ACC_DEPRECATED;
      }
      f.visibleAnnotations = annotations(f.visibleAnnotations, "RuntimeVisibleAnnotations", p, out);
      f.invisibleAnnotations = annotations(f.invisibleAnnotations, "RuntimeInvisibleAnnotations", p, out);
      f.visibleTypeAnnotations = annotations(f.visibleTypeAnnotations, "RuntimeVisibleTypeAnnotations", p, out);
      f.invisibleTypeAnnotations = annotations(f.invisibleTypeAnnotations, "RuntimeInvisibleTypeAnnotations", p, out);
      if (f.attrs != null) {
        f.attrs.removeIf(a -> !p.keeps(a.type) && countTrue(out, a.type));
      }
    }
    for (MethodNode m : n.methods) {
      stripMethod(m, p, out);
    }
  }

  private static boolean countTrue(Map<String, int[]> out, String attr) {
    count(out, attr, 1, 6);
    return true;
  }

  private static void stripMethod(MethodNode m, AttributePolicy p, Map<String, int[]> out) {
    if (!p.keeps("LineNumberTable")) {
      int lines = 0;
      for (Iterator<AbstractInsnNode> it = m.instructions.iterator(); it.hasNext(); ) {
        if (it.next() instanceof LineNumberNode) {
          it.remove();
          lines++;
        }
      }
      if (lines > 0) {
        count(out, "LineNumberTable", lines, 8 + 4 * lines);
      }
    }
    if (m.localVariables != null && !m.localVariables.isEmpty()) {
      if (!p.keeps("LocalVariableTable")) {
        count(out, "LocalVariableTable", m.localVariables.size(), 8 + 10 * m.localVariables.size());
        m.localVariables = null;
      } else if (!p.keeps("LocalVariableTypeTable")) {
        for (LocalVariableNode lv : m.localVariables) {
          if (lv.signature != null) {
            count(out, "LocalVariableTypeTable", 1, 10);
            lv.signature = null;
          }
        }
      }
    }
    if (m.signature != null && !p.keeps("Signature")) {
      count(out, "Signature", 1, 8);
      m.signature = null;
    }
    if (m.exceptions != null && !m.exceptions.isEmpty() && !p.keeps("Exceptions")) {
      count(out, "Exceptions", 1, 8 + 2 * m.exceptions.size());
      m.exceptions.clear();
    }
    if (m.parameters != null && !p.keeps("MethodParameters")) {
      count(out, "MethodParameters", 1, 7 + 4 * m.parameters.size());
      m.parameters = null;
    }
    if (m.annotationDefault != null && !p.keeps("AnnotationDefault")) {
      count(out, "AnnotationDefault", 1, 8);
      m.annotationDefault = null;
    }
    if ((m.access & Opcodes.ACC_DEPRECATED) != 0 && !p.keeps("Deprecated")) {
      m.access &= ~Opcodes.ACC_DEPRECATED;
    }
    m.visibleAnnotations = annotations(m.visibleAnnotations, "RuntimeVisibleAnnotations", p, out);
    m.invisibleAnnotations = annotations(m.invisibleAnnotations, "RuntimeInvisibleAnnotations", p, out);
    m.visibleTypeAnnotations = annotations(m.visibleTypeAnnotations, "RuntimeVisibleTypeAnnotations", p, out);
    m.invisibleTypeAnnotations = annotations(m.invisibleTypeAnnotations, "RuntimeInvisibleTypeAnnotations", p, out);
    m.visibleLocalVariableAnnotations = annotations(m.visibleLocalVariableAnnotations, "RuntimeVisibleTypeAnnotations", p, out);
    m.invisibleLocalVariableAnnotations = annotations(m.invisibleLocalVariableAnnotations, "RuntimeInvisibleTypeAnnotations", p, out);
    if (m.visibleParameterAnnotations != null && !p.keeps("RuntimeVisibleParameterAnnotations")) {
      count(out, "RuntimeVisibleParameterAnnotations", 1, 8);
      m.visibleParameterAnnotations = null;
      m.visibleAnnotableParameterCount = 0;
    }
    if (m.invisibleParameterAnnotations != null && !p.keeps("RuntimeInvisibleParameterAnnotations")) {
      count(out, "RuntimeInvisibleParameterAnnotations", 1, 8);
      m.invisibleParameterAnnotations = null;
      m.invisibleAnnotableParameterCount = 0;
    }
    if (!p.keeps("RuntimeVisibleTypeAnnotations") || !p.keeps("RuntimeInvisibleTypeAnnotations")) {
      for (AbstractInsnNode i : m.instructions) {
        if (!p.keeps("RuntimeVisibleTypeAnnotations")) {
          i.visibleTypeAnnotations = null;
        }
        if (!p.keeps("RuntimeInvisibleTypeAnnotations")) {
          i.invisibleTypeAnnotations = null;
        }
      }
      for (var tcb : m.tryCatchBlocks) {
        if (!p.keeps("RuntimeVisibleTypeAnnotations")) {
          tcb.visibleTypeAnnotations = null;
        }
        if (!p.keeps("RuntimeInvisibleTypeAnnotations")) {
          tcb.invisibleTypeAnnotations = null;
        }
      }
    }
    if (m.attrs != null) {
      m.attrs.removeIf(a -> !p.keeps(a.type) && countTrue(out, a.type));
    }
  }

  private static <T> java.util.List<T> annotations(
      java.util.List<T> list, String attr, AttributePolicy p, Map<String, int[]> out) {
    if (list == null || list.isEmpty() || p.keeps(attr)) {
      return list;
    }
    count(out, attr, list.size(), 6 + 4 * list.size());
    return null;
  }
}
