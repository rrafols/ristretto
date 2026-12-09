package io.github.rrafols.ristretto.opt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rrafols.ristretto.journal.EventKind;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

class InlineTrivialPassTest {

  private static final String[] PROGRAM = {
    "p/Point.java", """
        package p;
        public class Point {
          private final int x;
          public Point(int x) { this.x = x; }
          public int getX() { return x; }
        }""",
    "q/Use.java", """
        package q;
        public class Use {
          public static int read(p.Point p) { return p.getX() + 1; }
          public static int demo() { return read(new p.Point(41)); }
        }"""
  };

  @Test
  void getterOfPrivateFieldInAnotherClassIsBlockedByDefault() {
    Fixture f = Fixture.of("-keep class q.Use { *; }", PROGRAM);
    f.run(new InlineTrivialPass());
    f.flush();
    assertThat(f.opcodes("q/Use", "read")).contains(Opcodes.INVOKEVIRTUAL);
    assertThat(f.events(EventKind.BLOCKED, "inline.field-not-accessible")).hasSize(1);
  }

  @Test
  void accessModificationLetsTheGetterBeInlined() throws Throwable {
    Fixture f = Fixture.of("-keep class q.Use { *; }\n-allowaccessmodification", PROGRAM);
    f.run(new InlineTrivialPass());
    f.flush();
    assertThat(f.opcodes("q/Use", "read")).contains(Opcodes.GETFIELD).doesNotContain(Opcodes.INVOKEVIRTUAL);
    assertThat(f.events(EventKind.MODIFIED, "access.widened")).hasSize(1);
    assertThat(f.events(EventKind.BLOCKED, "inline")).isEmpty();
    int access = f.pool.programClass("p/Point").node().fields.get(0).access;
    assertThat(access & Opcodes.ACC_PUBLIC).as("other package: public").isNotZero();
    assertThat(f.call("q.Use", "demo")).isEqualTo(42);
    assertThat(f.events(EventKind.INLINED, "inline.caller"))
        .flatExtracting(e -> e.rewrites())
        .extracting(r -> r.before() + " -> " + r.after())
        .containsExactly("invokevirtual Point.getX() -> getfield Point.x");
  }

  @Test
  void inlinedGetterStillThrowsOnNull() throws Throwable {
    Fixture f = Fixture.of("-keep class q.Use { *; }\n-allowaccessmodification", PROGRAM);
    f.run(new InlineTrivialPass());
    assertThatThrownBy(() -> f.call("q.Use", "read", (Object) null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void keptMethodsAreNotInlined() {
    Fixture f = Fixture.of("-keep class p.Main { *; }", "p/Main.java", """
        package p;
        public class Main {
          static int answer() { return 42; }
          public static int run() { return answer(); }
        }""");
    f.run(new InlineTrivialPass());
    assertThat(f.opcodes("p/Main", "run")).contains(Opcodes.INVOKESTATIC);
  }

  @Test
  void overriddenMethodsAreNotInlined() throws Throwable {
    Fixture f = Fixture.of("-keep class p.Main { *; }",
        "p/Base.java", "package p; public class Base { public int v() { return 1; } }",
        "p/Sub.java", "package p; public class Sub extends Base { @Override public int v() { return 2; } }",
        "p/Main.java", """
            package p;
            public class Main {
              public static int sum() { Base a = new Base(); Base b = new Sub(); return a.v() * 10 + b.v(); }
            }""");
    f.run(new InlineTrivialPass());
    f.flush();
    assertThat(f.opcodes("p/Main", "sum")).contains(Opcodes.INVOKEVIRTUAL);
    assertThat(f.events(EventKind.BLOCKED, "inline.polymorphic")).isNotEmpty();
    assertThat(f.call("p.Main", "sum")).isEqualTo(12);
  }

  @Test
  void constantAndEmptyMethodsAreInlined() throws Throwable {
    Fixture f = Fixture.of("-keep class p.Main { public static int run(); }", "p/Main.java", """
        package p;
        public class Main {
          static int answer() { return 42; }
          static void nothing(int x) {}
          public static int run() { nothing(answer()); return answer(); }
        }""");
    f.run(new InlineTrivialPass(), new PeepholePass());
    assertThat(f.opcodes("p/Main", "run")).doesNotContain(Opcodes.INVOKESTATIC);
    assertThat(f.call("p.Main", "run")).isEqualTo(42);
  }
}
