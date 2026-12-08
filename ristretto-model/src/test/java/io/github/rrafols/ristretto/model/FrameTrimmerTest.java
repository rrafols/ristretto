package io.github.rrafols.ristretto.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.MethodNode;

class FrameTrimmerTest {

  /**
   * static int f(int a): a long temp and an int temp are written and read once, then a loop runs.
   * The loop header frame keeps them although they are dead there.
   */
  private static byte[] sample() {
    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
    cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "p/T", null, "java/lang/Object", null);
    MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "f", "(I)I", null, null);
    mv.visitCode();
    mv.visitLdcInsn(5L);
    mv.visitVarInsn(Opcodes.LSTORE, 1); // dead after the next load
    mv.visitVarInsn(Opcodes.LLOAD, 1);
    mv.visitInsn(Opcodes.L2I);
    mv.visitVarInsn(Opcodes.ISTORE, 3); // read in the loop: live
    mv.visitLdcInsn("x");
    mv.visitVarInsn(Opcodes.ASTORE, 4); // never read
    Label loop = new Label();
    Label end = new Label();
    mv.visitLabel(loop);
    mv.visitVarInsn(Opcodes.ILOAD, 0);
    mv.visitJumpInsn(Opcodes.IFLE, end);
    mv.visitIincInsn(0, -1);
    mv.visitIincInsn(3, 1);
    mv.visitJumpInsn(Opcodes.GOTO, loop);
    mv.visitLabel(end);
    mv.visitVarInsn(Opcodes.ILOAD, 3);
    mv.visitInsn(Opcodes.IRETURN);
    mv.visitMaxs(0, 0);
    mv.visitEnd();
    cw.visitEnd();
    return cw.toByteArray();
  }

  @Test
  void deadLocalsBecomeTop() {
    ClassNode node = new ClassNode();
    new ClassReader(sample()).accept(node, ClassReader.EXPAND_FRAMES);
    FrameTrimmer.trim(node);
    MethodNode f = node.methods.get(0);
    List<FrameNode> frames = new java.util.ArrayList<>();
    f.instructions.forEach(i -> {
      if (i instanceof FrameNode fn) {
        frames.add(fn);
      }
    });
    assertThat(frames).isNotEmpty();
    // At the loop header: a (0) and the int temp (3) are live; the long (1-2) and the string (4) are not.
    assertThat(frames.get(0).local).containsExactly(Opcodes.INTEGER, Opcodes.TOP, Opcodes.TOP, Opcodes.INTEGER);
    // At the end only the int temp is read.
    assertThat(frames.get(1).local).containsExactly(Opcodes.TOP, Opcodes.TOP, Opcodes.TOP, Opcodes.INTEGER);

    // Still valid: the trimmed class loads and runs.
    ClassWriter cw = new ClassWriter(0);
    node.accept(cw);
    byte[] trimmed = cw.toByteArray();
    assertThat(trimmed.length).isLessThan(sample().length);
    Class<?> c = new ClassLoader(null) {
      Class<?> define() {
        return defineClass("p.T", trimmed, 0, trimmed.length);
      }
    }.define();
    assertThat(run(c, 3)).isEqualTo(8);
  }

  private static Object run(Class<?> c, int a) {
    try {
      var m = c.getDeclaredMethod("f", int.class);
      m.setAccessible(true);
      return m.invoke(null, a);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }
}
