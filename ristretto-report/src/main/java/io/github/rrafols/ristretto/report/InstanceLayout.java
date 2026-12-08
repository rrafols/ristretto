package io.github.rrafols.ristretto.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

/**
 * Estimates the size of one instance of a class on a 64-bit HotSpot JVM (JDK 15 or newer field
 * layout), so the report can say what removing a field saves per object.
 *
 * <p>Assumptions: compressed references (4 bytes, the default for heaps under 32 GB), 8-byte
 * object alignment, and either the classic 12-byte header with compressed class pointers or the
 * 8-byte compact header (JDK 25, {@code -XX:+UseCompactObjectHeaders}). Small fields fill the gap
 * that 8-byte fields leave after a 12-byte header.
 */
final class InstanceLayout {
  private InstanceLayout() {}

  /** Fields that fill an instance, including inherited ones. */
  record Fields(int count, int bytes, int wide, boolean complete, String librarySuper) {
    int classic() {
      int pad = wide > 0 && bytes - 8 * wide < 4 ? 4 - (bytes - 8 * wide) : 0;
      return align(12 + bytes + pad);
    }

    int compact() {
      return align(8 + bytes);
    }
  }

  /** Superclasses known to declare no instance fields. */
  private static final List<String> EMPTY_SUPERS = List.of("java/lang/Object", "java/lang/Record");

  /**
   * The class and its superclasses, from the original class files, up to the first class that is
   * not part of the program.
   */
  static List<String> chain(String cls, Function<String, byte[]> originals) {
    List<String> chain = new ArrayList<>();
    String current = cls;
    while (current != null) {
      chain.add(current);
      byte[] b = originals.apply(current);
      current = b == null ? null : new ClassReader(b).getSuperName();
    }
    return chain;
  }

  /**
   * Adds up the instance fields declared along {@code chain}, reading each class from {@code
   * classes} (original names to class file bytes).
   */
  static Fields fields(List<String> chain, Function<String, byte[]> classes) {
    int count = 0;
    int bytes = 0;
    int wide = 0;
    for (String c : chain) {
      if (EMPTY_SUPERS.contains(c)) {
        return new Fields(count, bytes, wide, true, null);
      }
      byte[] b = classes.apply(c);
      if (b == null) {
        return new Fields(count, bytes, wide, false, c);
      }
      ClassNode node = new ClassNode();
      new ClassReader(b).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
      for (FieldNode f : node.fields) {
        if ((f.access & Opcodes.ACC_STATIC) != 0) {
          continue;
        }
        int size = size(f.desc);
        count++;
        bytes += size;
        if (size == 8) {
          wide++;
        }
      }
    }
    return new Fields(count, bytes, wide, true, null);
  }

  /** Whether instances of the class can exist (not an interface or abstract class). */
  static boolean instantiable(byte[] b) {
    int access = new ClassReader(b).getAccess();
    return (access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT)) == 0;
  }

  static int size(String desc) {
    return switch (desc.charAt(0)) {
      case 'J', 'D' -> 8;
      case 'I', 'F', 'L', '[' -> 4;
      case 'S', 'C' -> 2;
      default -> 1; // B, Z
    };
  }

  private static int align(int n) {
    return (n + 7) & ~7;
  }

  /** Before and after for one class, or {@code null} if no instance field was removed. */
  record Change(String cls, Fields before, Fields after) {
    int classicSaved() {
      return before.classic() - after.classic();
    }

    int compactSaved() {
      return before.compact() - after.compact();
    }
  }

  /** Classes whose instances lost fields, largest saving first. */
  static List<Change> changes(Function<String, byte[]> originals, Map<String, byte[]> finals) {
    List<Change> result = new ArrayList<>();
    for (String cls : finals.keySet()) {
      Change c = change(cls, originals, finals);
      if (c != null) {
        result.add(c);
      }
    }
    result.sort((a, b) -> b.before.bytes() - b.after.bytes() - (a.before.bytes() - a.after.bytes()));
    return result;
  }

  static Change change(String cls, Function<String, byte[]> originals, Map<String, byte[]> finals) {
    byte[] fin = finals.get(cls);
    if (fin == null || !instantiable(fin)) {
      return null;
    }
    List<String> chain = chain(cls, originals);
    Fields before = fields(chain, originals);
    Fields after = fields(chain, finals::get);
    if (before.count() == after.count()) {
      return null;
    }
    return new Change(cls, before, after);
  }
}
