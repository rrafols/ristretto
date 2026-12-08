package io.github.rrafols.ristretto.model;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

/** Serializes program classes, recomputing stack map frames only where code changed. */
public final class ClassBytes {
  private ClassBytes() {}

  public static byte[] write(ClassInfo info, ClassPool pool) {
    int flags = info.isCodeModified() ? ClassWriter.COMPUTE_FRAMES : 0;
    ClassWriter writer = new PoolClassWriter(flags, pool);
    info.node().accept(writer);
    byte[] bytes = writer.toByteArray();
    if (!info.isCodeModified()) {
      return bytes;
    }
    // Second step: declare dead locals TOP in the frames ASM computed, and write them compressed.
    ClassNode expanded = new ClassNode();
    new ClassReader(bytes).accept(expanded, ClassReader.EXPAND_FRAMES);
    FrameTrimmer.trim(expanded);
    ClassWriter trimmed = new ClassWriter(0);
    expanded.accept(trimmed);
    byte[] smaller = trimmed.toByteArray();
    return smaller.length <= bytes.length ? smaller : bytes;
  }

  /** A ClassWriter that answers hierarchy questions from the pool instead of loading classes. */
  private static final class PoolClassWriter extends ClassWriter {
    private final ClassPool pool;

    PoolClassWriter(int flags, ClassPool pool) {
      super(flags);
      this.pool = pool;
    }

    @Override
    protected String getCommonSuperClass(String type1, String type2) {
      return pool.hierarchy().commonSuperClass(type1, type2);
    }
  }
}
