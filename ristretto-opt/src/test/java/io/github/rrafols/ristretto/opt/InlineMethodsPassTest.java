package io.github.rrafols.ristretto.opt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.journal.EventKind;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

class InlineMethodsPassTest {

  private static final String KEEP = "-keep class p.Main { public *; }";

  @Test
  void smallAndSingleUseMethodsAreInlinedAndThenRemoved() throws Throwable {
    Fixture f = Fixture.of(KEEP, OptimizationLevel.SIZE, "p/Main.java", """
        package p;
        public class Main {
          private static int square(int v) { return v * v; }
          private static int once(int a, long b, String s) {
            int n = s.length();
            for (int i = 0; i < n; i++) {
              a += (int) (b % 7) + i;
            }
            return a;
          }
          public static int run(int x) {
            int o = once(x, 100L, "abc");
            return square(x) + square(x + 1) + o;
          }
        }""");
    Object before = f.call("p.Main", "run", 3);
    f.run(new InlineMethodsPass(), new PeepholePass(), new ShrinkPass());
    assertThat(f.opcodes("p/Main", "run")).doesNotContain(Opcodes.INVOKESTATIC);
    assertThat(f.method("p/Main", "square")).as("removed after inlining").isNull();
    assertThat(f.method("p/Main", "once")).isNull();
    assertThat(f.call("p.Main", "run", 3)).isEqualTo(before);
    assertThat(f.events(EventKind.INLINED, "inline.method")).isNotEmpty();
    var once = f.events(EventKind.INLINED, "inline.method").stream()
        .filter(e -> e.target().id().equals("p/Main#once(IJLjava/lang/String;)I")).findFirst().orElseThrow();
    assertThat(once.evidence()).anyMatch(v -> v.startsWith("Static method"))
        .anyMatch(v -> v.startsWith("Called from one place only"));
  }

  @Test
  void loopsInTheMiddleOfAnExpressionRunOnAnEmptyStack() throws Throwable {
    // Inlined as is, the loop would run with 'total' (and the builder) waiting on the operand
    // stack, and HotSpot cannot compile such a loop on the stack (OSR fails with "non-empty
    // stack"). The inliner parks those values in locals around the inlined body.
    Fixture f = Fixture.of(KEEP, OptimizationLevel.SIZE, "p/Main.java", """
        package p;
        public class Main {
          private static int count(int n) { int c = 0; for (int i = 0; i < n; i++) { c += i % 3; } return c; }
          private static int count2(int n) { int c = 0; for (int i = 0; i < n; i++) { c += i % 5; } return c; }
          private static long wide(int n) { long c = 0; for (int i = 0; i < n; i++) { c += i; } return c; }
          private static long wide2(int n) { long c = 0; for (int i = 0; i < n; i++) { c += 2 * i; } return c; }
          private static void spin(int n) { for (int i = 0; i < n; i++) { Thread.onSpinWait(); } }
          public static String run(int n) {
            long total = 5;
            total += count(n);
            double d = 1.5 * wide(n);
            int[] a = {1, 2};
            a[1] += count2(n + 1);
            StringBuilder sb = new StringBuilder();
            sb.append(total).append(':').append(wide2(n + 2)).append(':').append(d).append(':').append(a[1]);
            return sb.toString();
          }
          public static int stmt(int n) { spin(n); return n; }
        }""");
    Object before = f.call("p.Main", "run", 100);
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.method("p/Main", "run").instructions.toArray())
        .noneMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m
            && m.name.matches("count2?|wide2?"));
    assertThat(f.events(EventKind.BLOCKED, "inline.loop-in-expression")).isEmpty();
    assertThat(f.call("p.Main", "run", 100)).isEqualTo(before);
    assertThat(f.call("p.Main", "stmt", 3)).isEqualTo(3);
    assertThat(stackAtBackwardJumps(f.method("p/Main", "run"))).as("loops run on an empty stack")
        .containsOnly(0);
  }

  @Test
  void loopsInsideAConstructorCallAreNotInlined() throws Throwable {
    // new Box(count(n)): the Box is not constructed yet while count runs, and such a value
    // cannot be stored in a local.
    Fixture f = Fixture.of(KEEP, OptimizationLevel.SIZE, "p/Main.java", """
        package p;
        public class Main {
          static final class Box { final int v; Box(int v) { this.v = v; } }
          private static int count(int n) { int c = 0; for (int i = 0; i < n; i++) { c += i % 3; } return c; }
          public static int run(int n) { return new Box(count(n)).v + 1; }
        }""");
    Object before = f.call("p.Main", "run", 100);
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.events(EventKind.BLOCKED, "inline.loop-in-expression")).isNotEmpty();
    assertThat(f.call("p.Main", "run", 100)).isEqualTo(before);
  }

  @Test
  void loopsAreInlinedOnlyForSize() throws Throwable {
    String src = """
        package p;
        public class Main {
          private static int count(int n) { int c = 0; for (int i = 0; i < n; i++) { c += i % 3; } return c; }
          public static int run(int n) { int c = count(n); return c + 1; }
        }""";
    for (OptimizationLevel level : OptimizationLevel.values()) {
      Fixture f = Fixture.of(KEEP, level, "p/Main.java", src);
      f.run(new InlineMethodsPass());
      f.flush();
      boolean inlined = f.method("p/Main", "run").instructions.size() > 0
          && java.util.Arrays.stream(f.method("p/Main", "run").instructions.toArray())
              .noneMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m && m.name.equals("count"));
      assertThat(inlined).as(level.toString()).isEqualTo(level == OptimizationLevel.SIZE);
      assertThat(f.events(EventKind.BLOCKED, "inline.has-loop")).as(level.toString())
          .hasSize(level == OptimizationLevel.SIZE ? 0 : 1);
    }
  }

  @Test
  void methodsWithTryCatchAreInlined() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          private static int parse(String s) {
            try { return Integer.parseInt(s); } catch (NumberFormatException e) { return -1; }
          }
          private static int guarded(int[] a, int i) {
            try { return a[i]; } finally { a[0]++; }
          }
          private static int strict(String s) {
            try { return Integer.parseInt(s); } catch (IllegalStateException e) { return -2; }
          }
          public static String run(String s, int i) {
            int[] a = {10, 20};
            long total = 1;
            total += parse(s);
            String out = total + ":" + guarded(a, i) + ":" + a[0];
            try {
              out += ":" + strict(s);
            } catch (NumberFormatException e) {
              out += ":caller caught";
            }
            return out;
          }
        }""");
    Object[][] inputs = {{"41", 1}, {"x", 0}, {"7", 5}};
    java.util.List<Object> before = new java.util.ArrayList<>();
    for (Object[] in : inputs) {
      before.add(outcome(f, in));
    }
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.method("p/Main", "run").instructions.toArray())
        .noneMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m && m.owner.equals("p/Main"));
    assertThat(f.events(EventKind.BLOCKED, "inline.has-handlers")).isEmpty();
    for (int k = 0; k < inputs.length; k++) {
      assertThat(outcome(f, inputs[k])).as(java.util.Arrays.toString(inputs[k])).isEqualTo(before.get(k));
    }
  }

  @Test
  void tryCatchInsideAConstructorCallIsNotInlined() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          static final class Box { final int v; Box(int v) { this.v = v; } }
          private static int parse(String s) {
            try { return Integer.parseInt(s); } catch (NumberFormatException e) { return -1; }
          }
          public static int run(String s) { return new Box(parse(s)).v; }
        }""");
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.events(EventKind.BLOCKED, "inline.has-handlers")).hasSize(1);
    assertThat(f.call("p.Main", "run", "x")).isEqualTo(-1);
  }

  private static Object outcome(Fixture f, Object[] in) {
    try {
      return f.call("p.Main", "run", in);
    } catch (Throwable t) {
      return t.getClass().getName();
    }
  }

  @Test
  void speedKeepsSmallCallersUnderC2sInliningLimit() throws Throwable {
    // run: 30 statements of 10 bytes each, just under 325 bytes; work adds about 50.
    StringBuilder caller = new StringBuilder();
    for (int i = 0; i < 30; i++) {
      caller.append("a = a * 1000 + ").append(2000 + i).append(";");
    }
    StringBuilder callee = new StringBuilder();
    for (int i = 0; i < 5; i++) {
      callee.append("a = a * 1000 + ").append(3000 + i).append(";");
    }
    String src = """
        package p;
        public class Main {
          private static int work(int a) { %s return a; }
          public static int run(int a) { %s return work(a) + 1; }
        }""".formatted(callee, caller);
    Fixture speed = Fixture.of(KEEP, OptimizationLevel.SPEED, "p/Main.java", src);
    speed.run(new InlineMethodsPass());
    speed.flush();
    assertThat(speed.events(EventKind.BLOCKED, "inline.hot-inline-limit")).hasSize(1);
    Fixture balanced = Fixture.of(KEEP, OptimizationLevel.BALANCED, "p/Main.java", src);
    balanced.run(new InlineMethodsPass());
    assertThat(balanced.opcodes("p/Main", "run")).doesNotContain(Opcodes.INVOKESTATIC);
  }

  private static java.util.List<Integer> stackAtBackwardJumps(org.objectweb.asm.tree.MethodNode m)
      throws Exception {
    var frames = new org.objectweb.asm.tree.analysis.Analyzer<>(
        new org.objectweb.asm.tree.analysis.BasicInterpreter()).analyze("p/Main", m);
    java.util.List<Integer> sizes = new java.util.ArrayList<>();
    for (int i = 0; i < m.instructions.size(); i++) {
      if (m.instructions.get(i) instanceof org.objectweb.asm.tree.JumpInsnNode j
          && m.instructions.indexOf(j.label) < i && frames[i] != null) {
        sizes.add(frames[m.instructions.indexOf(j.label)].getStackSize());
      }
    }
    return sizes;
  }

  @Test
  void inlinedInstanceCallKeepsItsNullCheck() throws Throwable {
    Fixture f = Fixture.of(KEEP,
        "p/Calc.java", "package p; public class Calc { public int triple(int a) { return a * 3 + 1; } }",
        "p/Main.java", """
            package p;
            public class Main {
              public static int run(Calc c) { return c.triple(4); }
              public static int ok() { return run(new Calc()); }
            }""");
    f.run(new InlineMethodsPass());
    assertThat(f.method("p/Main", "run").instructions.toArray())
        .noneMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m && m.name.equals("triple"));
    assertThat(f.call("p.Main", "ok")).isEqualTo(13);
    assertThatThrownBy(() -> f.call("p.Main", "run", (Object) null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void methodsWithHandlersAreInlinedAndStillCatch() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          private static int safe(int a) { try { return 10 / a; } catch (ArithmeticException e) { return -1; } }
          public static int run(int a) { return safe(a); }
        }""");
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.opcodes("p/Main", "run")).doesNotContain(Opcodes.INVOKESTATIC);
    assertThat(f.method("p/Main", "run").tryCatchBlocks).hasSize(1);
    assertThat(f.call("p.Main", "run", 0)).isEqualTo(-1);
    assertThat(f.call("p.Main", "run", 5)).isEqualTo(2);
  }

  @Test
  void staticInitializationOrderIsPreserved() throws Throwable {
    Fixture f = Fixture.of(KEEP,
        "p/Config.java", """
            package p;
            public class Config {
              public static final StringBuilder LOG = new StringBuilder();
              static { Main.TRACE.append("init;"); }
              public static int value() { return 7; }
            }""",
        "p/Main.java", """
            package p;
            public class Main {
              public static final StringBuilder TRACE = new StringBuilder();
              public static String run() { TRACE.append("before;"); int v = Config.value(); return TRACE + "" + v; }
            }""");
    f.run(new InlineMethodsPass(), new InlineTrivialPass());
    f.flush();
    assertThat(f.events(EventKind.BLOCKED, "inline.class-init")).isNotEmpty();
    assertThat(f.call("p.Main", "run")).isEqualTo("before;init;7");
  }

  @Test
  void bodiesUsingPrivateMembersOfAnotherClassAreNotInlined() throws Throwable {
    Fixture f = Fixture.of(KEEP,
        "p/Secret.java", """
            package p;
            public class Secret {
              private static int hidden() { return 5; }
              public static int reveal() { return hidden() + 1; }
            }""",
        "p/Main.java", "package p; public class Main { public static int run() { return Secret.reveal(); } }");
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.opcodes("p/Main", "run")).contains(Opcodes.INVOKESTATIC);
    assertThat(f.events(EventKind.BLOCKED, "inline.inaccessible")).isNotEmpty();
    assertThat(f.call("p.Main", "run")).isEqualTo(6);
  }

  @Test
  void recursiveMethodsAreNotInlinedIntoThemselves() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          private static int fib(int n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); }
          public static int run() { return fib(15); }
        }""");
    f.run(new InlineMethodsPass(), new InlineMethodsPass(), new PeepholePass());
    assertThat(f.call("p.Main", "run")).isEqualTo(610);
  }

  @Test
  void multipleReturnsAndBranchesWork() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          private static String sign(int v) { if (v < 0) return "neg"; if (v == 0) return "zero"; return "pos"; }
          public static String run(int v) { return "[" + sign(v) + "]"; }
        }""");
    f.run(new InlineMethodsPass());
    assertThat(f.opcodes("p/Main", "run")).doesNotContain(Opcodes.INVOKESTATIC);
    assertThat(f.call("p.Main", "run", -4)).isEqualTo("[neg]");
    assertThat(f.call("p.Main", "run", 0)).isEqualTo("[zero]");
    assertThat(f.call("p.Main", "run", 9)).isEqualTo("[pos]");
  }
}
