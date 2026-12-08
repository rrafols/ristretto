package io.github.rrafols.ristretto.opt;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.journal.EventKind;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

class WriteOnlyAndShrinkTest {

  @Test
  void writeOnlyFieldIsRemovedButSideEffectsOfTheValueStay() throws Throwable {
    Fixture f = Fixture.of("-keep class p.Main { public *; }", "p/Main.java", """
        package p;
        public class Main {
          static int calls;
          private String lastName;
          static String compute() { calls++; return "x" + calls; }
          void update() { lastName = compute(); }
          public static int run() { Main m = new Main(); m.update(); m.update(); return calls; }
        }""");
    f.run(new WriteOnlyFieldsPass(), new PeepholePass());
    assertThat(f.pool.programClass("p/Main").node().fields).noneMatch(fl -> fl.name.equals("lastName"));
    assertThat(f.events(EventKind.REMOVED, "field.write-only")).hasSize(1);
    assertThat(f.call("p.Main", "run")).isEqualTo(2);
  }

  @Test
  void unusedMembersAndClassesAreRemoved() {
    Fixture f = Fixture.of("-keep class p.Main { public static void main(java.lang.String[]); }",
        "p/Main.java", "package p; public class Main { public static void main(String[] a) { new Used().go(); } }",
        "p/Used.java", "package p; class Used { void go() {} void notCalled() {} }",
        "p/Unused.java", "package p; class Unused { }");
    f.run(new ShrinkPass());
    assertThat(f.pool.programClass("p/Unused")).isNull();
    assertThat(f.method("p/Used", "notCalled")).isNull();
    assertThat(f.method("p/Used", "go")).isNotNull();
    assertThat(f.events(EventKind.REMOVED, "")).isNotEmpty();
  }

  @Test
  void assumeNoSideEffectsRemovesCalls() throws Throwable {
    Fixture f = Fixture.of("""
        -keep class p.Main { public *; }
        -assumenosideeffects class p.Log { static void d(java.lang.String); }
        """,
        "p/Log.java", "package p; class Log { static int count; static void d(String s) { count++; } }",
        "p/Main.java", "package p; public class Main { public static int run() { Log.d(\"hi\"); return Log.count; } }");
    f.run(new AssumeNoSideEffectsPass(), new PeepholePass());
    assertThat(f.method("p/Main", "run").instructions.toArray())
        .noneMatch(i -> i instanceof org.objectweb.asm.tree.MethodInsnNode m && m.name.equals("d"));
    assertThat(f.call("p.Main", "run")).isEqualTo(0);
  }

  @Test
  void leafClassesBecomeFinalButKeptOnesDoNot() {
    Fixture f = Fixture.of("-keep class p.Api",
        "p/Api.java", "package p; public class Api { }",
        "p/Base.java", "package p; class Base { }",
        "p/Leaf.java", "package p; class Leaf extends Base { }");
    f.run(new MakeFinalPass());
    assertThat(f.pool.programClass("p/Leaf").node().access & Opcodes.ACC_FINAL).isNotZero();
    assertThat(f.pool.programClass("p/Base").node().access & Opcodes.ACC_FINAL).isZero();
    assertThat(f.pool.programClass("p/Api").node().access & Opcodes.ACC_FINAL).isZero();
  }
}
