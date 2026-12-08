package io.github.rrafols.ristretto.opt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rrafols.ristretto.journal.EventKind;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

class InlineMethodsPassTest {

  private static final String KEEP = "-keep class p.Main { public *; }";

  @Test
  void smallAndSingleUseMethodsAreInlinedAndThenRemoved() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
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
  }

  @Test
  void loopsAreNotInlinedIntoTheMiddleOfAnExpression() throws Throwable {
    // Inlined here, the loop would run with 'total' waiting on the operand stack, and HotSpot
    // cannot compile such a loop on the stack (OSR fails with "non-empty stack").
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          private static int count(int n) { int c = 0; for (int i = 0; i < n; i++) { c += i % 3; } return c; }
          private static int twice(int n) { int c = 0; for (int i = 0; i < n; i++) { c += i; } return c; }
          public static long run(int n) {
            long total = 5;
            total += count(n);
            int t = twice(n);
            return total + t;
          }
        }""");
    Object before = f.call("p.Main", "run", 100);
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.method("p/Main", "run").instructions.toArray())
        .anyMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m && m.name.equals("count"))
        .noneMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m && m.name.equals("twice"));
    assertThat(f.events(EventKind.BLOCKED, "inline.loop-in-expression")).hasSize(1);
    assertThat(f.call("p.Main", "run", 100)).isEqualTo(before);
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
  void methodsWithHandlersAreNotInlined() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/Main.java", """
        package p;
        public class Main {
          private static int safe(int a) { try { return 10 / a; } catch (ArithmeticException e) { return -1; } }
          public static int run(int a) { return safe(a); }
        }""");
    f.run(new InlineMethodsPass());
    f.flush();
    assertThat(f.opcodes("p/Main", "run")).contains(Opcodes.INVOKESTATIC);
    assertThat(f.events(EventKind.BLOCKED, "inline.has-handlers")).hasSize(1);
    assertThat(f.call("p.Main", "run", 0)).isEqualTo(-1);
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
