package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.report.Views.Link;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

/** Indexes over the report input, shared by all page builders. */
final class ReportContext {
  final ReportInput in;
  final List<Event> events;
  private final Map<String, List<Event>> byTarget = new HashMap<>();
  private final Map<String, List<Event>> byClass = new HashMap<>();
  private final Map<String, String> pageFiles = new HashMap<>();
  private final Map<String, ClassFileStats> before = new HashMap<>();
  private final Map<String, ClassFileStats> after = new HashMap<>();

  ReportContext(ReportInput in) {
    this.in = in;
    this.events = in.journal().events();
    for (Event e : events) {
      byTarget.computeIfAbsent(e.target().id(), k -> new ArrayList<>()).add(e);
      String owner = e.target().ownerClass();
      if (owner != null) {
        byClass.computeIfAbsent(owner, k -> new ArrayList<>()).add(e);
      }
    }
    Set<String> used = new HashSet<>();
    for (String cls : in.originals().keySet()) {
      String base = JavaNames.className(cls).replaceAll("[^A-Za-z0-9._$-]", "_");
      String file = base;
      int n = 1;
      while (!used.add(file.toLowerCase(Locale.ROOT))) {
        file = base + "~" + n++;
      }
      pageFiles.put(cls, "classes/" + file + ".html");
    }
  }

  List<Event> eventsFor(String id) {
    return byTarget.getOrDefault(id, List.of());
  }

  List<Event> eventsOfClass(String cls) {
    return byClass.getOrDefault(cls, List.of());
  }

  String pageFile(String cls) {
    return pageFiles.get(cls);
  }

  /** Link to a class or member page, relative to a page at {@code root}. */
  Link link(String id, String root) {
    return new Link(JavaNames.pretty(id), href(id, root));
  }

  String href(String id, String root) {
    String file = pageFiles.get(Ids.owner(id));
    if (file == null) {
      return null;
    }
    return root + file + (Ids.isMember(id) ? "#" + anchor(id) : "");
  }

  static String anchor(String id) {
    if (!Ids.isMember(id)) {
      return "top";
    }
    String name = Ids.memberName(id).replaceAll("[^A-Za-z0-9_]", "_");
    return (Ids.isMethod(id) ? "m-" : "f-") + name + "-" + Integer.toHexString(Ids.memberDesc(id).hashCode());
  }

  boolean isRemoved(String id) {
    for (Event e : eventsFor(id)) {
      if (e.kind() == EventKind.REMOVED) {
        return true;
      }
    }
    return !Ids.isMember(id) && !in.finalClasses().containsKey(id);
  }

  Event removal(String id) {
    for (Event e : eventsFor(id)) {
      if (e.kind() == EventKind.REMOVED) {
        return e;
      }
    }
    return null;
  }

  ClassNode originalNode(String cls) {
    ClassNode node = new ClassNode();
    new ClassReader(in.originals().get(cls).bytes())
        .accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
    return node;
  }

  private final Map<String, ClassNode> withCode = new HashMap<>();

  /**
   * True for methods the compiler wrote, not the developer: synthetic and bridge methods, record
   * accessors, enum helpers and empty no-arg constructors. Advice to "delete them from the sources"
   * does not apply to these.
   */
  boolean isCompilerGenerated(String methodId) {
    String cls = Ids.owner(methodId);
    if (!in.originals().containsKey(cls)) {
      return false;
    }
    ClassNode node =
        withCode.computeIfAbsent(
            cls,
            c -> {
              ClassNode n = new ClassNode();
              new ClassReader(in.originals().get(c).bytes()).accept(n, ClassReader.SKIP_FRAMES);
              return n;
            });
    String name = Ids.memberName(methodId);
    String desc = Ids.memberDesc(methodId);
    for (org.objectweb.asm.tree.MethodNode m : node.methods) {
      if (!m.name.equals(name) || !m.desc.equals(desc)) {
        continue;
      }
      if ((m.access & (org.objectweb.asm.Opcodes.ACC_SYNTHETIC | org.objectweb.asm.Opcodes.ACC_BRIDGE)) != 0) {
        return true;
      }
      if (node.recordComponents != null && desc.startsWith("()")) {
        for (var rc : node.recordComponents) {
          if (rc.name.equals(name) && desc.equals("()" + rc.descriptor)) {
            return true;
          }
        }
      }
      if ((node.access & org.objectweb.asm.Opcodes.ACC_ENUM) != 0
          && (name.equals("values") || name.equals("valueOf"))) {
        return true;
      }
      if (name.equals("<init>") && desc.equals("()V")) {
        int real = 0;
        for (var i : m.instructions) {
          if (i.getOpcode() >= 0) {
            real++;
          }
        }
        return real == 3; // aload_0, invokespecial super.<init>, return
      }
      return false;
    }
    return false;
  }

  ClassFileStats statsBefore(String cls) {
    return before.computeIfAbsent(cls, c -> ClassFileStats.parse(in.originals().get(c).bytes()));
  }

  ClassFileStats statsAfter(String cls) {
    byte[] bytes = in.finalClasses().get(cls);
    return bytes == null ? null : after.computeIfAbsent(cls, c -> ClassFileStats.parse(bytes));
  }

  String newClassName(String cls) {
    return in.mapping() == null ? cls : in.mapping().newClassName(cls);
  }

  /** {@code removed}, {@code renamed} or {@code kept}. */
  String classFate(String cls) {
    if (!in.finalClasses().containsKey(cls)) {
      return "removed";
    }
    return newClassName(cls).equals(cls) ? "kept" : "renamed";
  }

  /** Primary fate of a member. */
  String memberFate(String id) {
    Event removal = removal(id);
    if (removal != null || !in.finalClasses().containsKey(Ids.owner(id))) {
      if (removal != null && removal.reasonCode().equals("field.write-only")) {
        return "removed: write-only";
      }
      for (Event e : eventsFor(id)) {
        if (e.kind() == EventKind.INLINED) {
          return "inlined";
        }
      }
      return "removed";
    }
    if (in.codeDiffs().containsKey(id)) {
      return "optimized";
    }
    String newName = newMemberName(id);
    if (newName != null && !newName.equals(Ids.memberName(id))) {
      return "renamed";
    }
    return "kept";
  }

  String newMemberName(String id) {
    return in.mapping() == null ? null : in.mapping().newMemberName(id);
  }

  static String fateCss(String fate) {
    if (fate.startsWith("removed") || fate.equals("inlined")) {
      return fate.equals("inlined") ? "inlined" : "removed";
    }
    return fate;
  }
}
