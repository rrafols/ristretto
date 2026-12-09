package io.github.rrafols.ristretto.jit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.jit.JitReport.Finding;
import io.github.rrafols.ristretto.jit.JitReport.RuntimeComparison;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Runs real JVMs: the original program, and a hand-made "optimized" version whose loop runs while
 * a value waits on the operand stack. HotSpot cannot compile that loop on the stack (OSR), which is
 * exactly the kind of regression the runtime comparison must catch.
 */
class JitRunnerIT {
  private static final int N = 60_000_000;

  @TempDir Path dir;

  @Test
  void detectsALoopThatHotSpotCannotCompile() throws Exception {
    Map<String, byte[]> original = TestCompiler.compile(Map.of("p/Main.java", """
        package p;
        public class Main {
          static int loop() {
            int x = 0;
            for (int i = 0; i < %d; i++) { x = x * 31 + i; }
            return x;
          }
          public static void main(String[] args) {
            long sum = 7;
            sum += loop();
            System.out.println(sum);
          }
        }""".formatted(N)));
    Path before = TestJar.create().classes(original).write(dir.resolve("app.jar"));
    Path after = TestJar.create().classes(Map.of("p/Main", inlinedIntoExpression()))
        .write(dir.resolve("app-min.jar"));

    MethodNames names = MethodNames.identity(Set.of("p/Main"));
    JitReport report = JitRunner.run(
        List.of(JavaRuntime.current()),
        new Workload(List.of(), List.of(), 1, Duration.ofMinutes(2)),
        "p.Main",
        new JitRunner.Side(List.of(before), "p.Main", names),
        new JitRunner.Side(List.of(after), "p.Main", names),
        new JitAnalysis.StaticFacts(Set.of("p/Main#loop()I"), id -> id.equals("p/Main#loop()I")),
        dir.resolve("jit"),
        m -> {});

    RuntimeComparison rc = report.runtimes().get(0);
    assertThat(rc.problem()).isNull();
    assertThat(rc.outputsMatch()).as("same output").isTrue();
    assertThat(rc.environment().jvm()).isNotBlank();
    assertThat(rc.original().compilations()).isPositive();
    assertThat(rc.findings()).extracting(Finding::code).contains("jit.compile-failed");
    Finding failed = rc.findings().stream().filter(f -> f.code().equals("jit.compile-failed")).findFirst().orElseThrow();
    assertThat(failed.method()).isEqualTo("p/Main#main([Ljava/lang/String;)V");
    assertThat(failed.detail()).containsIgnoringCase("stack");
    assertThat(rc.methods()).anyMatch(m -> m.method().equals("p/Main#loop()I")
        && m.note().equals("inlined by Ristretto"));
    assertThat(dir.resolve("jit/runtime-1/original.jfr")).exists();
  }

  /** main() with loop() inlined while {@code sum} is still on the operand stack. */
  private static byte[] inlinedIntoExpression() {
    ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
    cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "p/Main", null, "java/lang/Object", null);
    MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
    init.visitCode();
    init.visitVarInsn(Opcodes.ALOAD, 0);
    init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
    init.visitInsn(Opcodes.RETURN);
    init.visitMaxs(0, 0);
    init.visitEnd();

    MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "main",
        "([Ljava/lang/String;)V", null, null);
    mv.visitCode();
    mv.visitLdcInsn(7L);
    mv.visitVarInsn(Opcodes.LSTORE, 1);
    mv.visitVarInsn(Opcodes.LLOAD, 1); // sum stays on the stack during the loop
    mv.visitInsn(Opcodes.ICONST_0);
    mv.visitVarInsn(Opcodes.ISTORE, 3); // x
    mv.visitInsn(Opcodes.ICONST_0);
    mv.visitVarInsn(Opcodes.ISTORE, 4); // i
    Label loop = new Label();
    Label end = new Label();
    mv.visitLabel(loop);
    mv.visitVarInsn(Opcodes.ILOAD, 4);
    mv.visitLdcInsn(N);
    mv.visitJumpInsn(Opcodes.IF_ICMPGE, end);
    mv.visitVarInsn(Opcodes.ILOAD, 3);
    mv.visitIntInsn(Opcodes.BIPUSH, 31);
    mv.visitInsn(Opcodes.IMUL);
    mv.visitVarInsn(Opcodes.ILOAD, 4);
    mv.visitInsn(Opcodes.IADD);
    mv.visitVarInsn(Opcodes.ISTORE, 3);
    mv.visitIincInsn(4, 1);
    mv.visitJumpInsn(Opcodes.GOTO, loop);
    mv.visitLabel(end);
    mv.visitVarInsn(Opcodes.ILOAD, 3);
    mv.visitInsn(Opcodes.I2L);
    mv.visitInsn(Opcodes.LADD);
    mv.visitVarInsn(Opcodes.LSTORE, 1);
    mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
    mv.visitVarInsn(Opcodes.LLOAD, 1);
    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(J)V", false);
    mv.visitInsn(Opcodes.RETURN);
    mv.visitMaxs(0, 0);
    mv.visitEnd();
    cw.visitEnd();
    return cw.toByteArray();
  }
}
