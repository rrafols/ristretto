package io.github.rrafols.ristretto.model;

import io.github.rrafols.ristretto.journal.Ids;
import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * A class in the {@link ClassPool}: either a <em>program</em> class (which Ristretto may change) or
 * a <em>library</em> class (read-only, loaded without code, used to resolve the hierarchy).
 */
public final class ClassInfo {
  private final ClassNode node;
  private final boolean library;
  private final String originalName;
  private final String origin;
  private final byte[] originalBytes;
  private boolean codeModified;

  public ClassInfo(
      ClassNode node, boolean library, String originalName, String origin, byte[] originalBytes) {
    this.node = node;
    this.library = library;
    this.originalName = originalName;
    this.origin = origin;
    this.originalBytes = originalBytes;
    if (!library) {
      assignOriginalIds();
    }
  }

  private void assignOriginalIds() {
    for (MethodNode m : node.methods) {
      if (m instanceof RMethodNode r && r.originalId == null) {
        r.originalId = Ids.method(originalName, m.name, m.desc);
      }
    }
    for (FieldNode f : node.fields) {
      if (f instanceof RFieldNode r && r.originalId == null) {
        r.originalId = Ids.field(originalName, f.name, f.desc);
      }
    }
  }

  public ClassNode node() {
    return node;
  }

  public String name() {
    return node.name;
  }

  public String superName() {
    return node.superName;
  }

  public List<String> interfaces() {
    return node.interfaces;
  }

  public int access() {
    return node.access;
  }

  public boolean isLibrary() {
    return library;
  }

  public boolean isProgram() {
    return !library;
  }

  public boolean isInterface() {
    return (node.access & Opcodes.ACC_INTERFACE) != 0;
  }

  public boolean isAbstract() {
    return (node.access & Opcodes.ACC_ABSTRACT) != 0;
  }

  public boolean isEnum() {
    return (node.access & Opcodes.ACC_ENUM) != 0;
  }

  public boolean isAnnotation() {
    return (node.access & Opcodes.ACC_ANNOTATION) != 0;
  }

  public boolean isFinal() {
    return (node.access & Opcodes.ACC_FINAL) != 0;
  }

  public boolean isPublic() {
    return (node.access & Opcodes.ACC_PUBLIC) != 0;
  }

  public boolean isRecord() {
    return node.recordComponents != null && !node.recordComponents.isEmpty();
  }

  /** The class name the user wrote, before any renaming. */
  public String originalName() {
    return originalName;
  }

  /** Where the class came from: input jar file name, library jar, or {@code jdk:<module>}. */
  public String origin() {
    return origin;
  }

  /** The class file as it was read, or {@code null} for library classes. */
  public byte[] originalBytes() {
    return originalBytes;
  }

  public String packageName() {
    int slash = name().lastIndexOf('/');
    return slash < 0 ? "" : name().substring(0, slash);
  }

  public MethodNode method(String name, String desc) {
    for (MethodNode m : node.methods) {
      if (m.name.equals(name) && m.desc.equals(desc)) {
        return m;
      }
    }
    return null;
  }

  public FieldNode field(String name, String desc) {
    for (FieldNode f : node.fields) {
      if (f.name.equals(name) && f.desc.equals(desc)) {
        return f;
      }
    }
    return null;
  }

  public String methodId(MethodNode m) {
    return Ids.method(name(), m.name, m.desc);
  }

  public String fieldId(FieldNode f) {
    return Ids.field(name(), f.name, f.desc);
  }

  /** Original id of a member of this class, in original names. */
  public String originalId(MethodNode m) {
    if (m instanceof RMethodNode r && r.originalId != null) {
      return r.originalId;
    }
    return Ids.method(originalName, m.name, m.desc);
  }

  public String originalId(FieldNode f) {
    if (f instanceof RFieldNode r && r.originalId != null) {
      return r.originalId;
    }
    return Ids.field(originalName, f.name, f.desc);
  }

  /** Marks that method code changed, so stack map frames must be recomputed when writing. */
  public void markCodeModified() {
    codeModified = true;
  }

  public boolean isCodeModified() {
    return codeModified;
  }

  @Override
  public String toString() {
    return (library ? "library " : "") + name();
  }
}
