package io.github.rrafols.ristretto.opt;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.journal.EventKind;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

class PeepholePassTest {

  private static final String KEEP = "-keep class p.T { *; }";

  @Test
  void foldsArithmeticIdentitiesAndKeepsTheResult() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/T.java", """
        package p;
        public class T {
          static int f(int x) {
            int y = x * 1;
            int z = y + 0;
            int w = z | 0;
            return w << 0;
          }
        }""");
    assertThat(f.call("p.T", "f", 5)).isEqualTo(5);
    assertThat(f.run(new PeepholePass())).isTrue();
    assertThat(f.opcodes("p/T", "f"))
        .doesNotContain(Opcodes.IMUL, Opcodes.IADD, Opcodes.IOR, Opcodes.ISHL)
        .as("single-use locals stay on the stack")
        .doesNotContain(Opcodes.ISTORE);
    assertThat(f.call("p.T", "f", 5)).isEqualTo(5);
    assertThat(f.call("p.T", "f", -123)).isEqualTo(-123);
    assertThat(f.events(EventKind.SIMPLIFIED, "peephole")).isNotEmpty();
  }

  @Test
  void divisionByZeroIsNeverFolded() {
    assertThat(PeepholePass.evaluate(Opcodes.IDIV, 1, 0)).isNull();
    assertThat(PeepholePass.evaluate(Opcodes.IREM, 1, 0)).isNull();
    assertThat(PeepholePass.evaluate(Opcodes.IDIV, Integer.MIN_VALUE, -1)).isEqualTo(Integer.MIN_VALUE);
    assertThat(PeepholePass.evaluate(Opcodes.ISHL, 1, 33)).isEqualTo(2);
  }

  @Test
  void constantBranchesAreFoldedAfterInliningAndDeadCodeIsRemoved() throws Throwable {
    Fixture f = Fixture.of("-keep class p.T { static int g(); }", "p/T.java", """
        package p;
        public class T {
          static boolean debug() { return false; }
          static int g() {
            if (debug()) {
              System.out.println("debugging");
              return 1;
            }
            return 2;
          }
        }""");
    f.run(new InlineTrivialPass(), new PeepholePass());
    assertThat(f.opcodes("p/T", "g")).doesNotContain(Opcodes.IFEQ, Opcodes.IFNE, Opcodes.GETSTATIC);
    assertThat(f.call("p.T", "g")).isEqualTo(2);
  }

  @Test
  void localsReadTwiceAreKept() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/T.java", """
        package p;
        public class T {
          static int h(int a) {
            int t = a + 1;
            return t * t;
          }
        }""");
    f.run(new PeepholePass());
    assertThat(f.opcodes("p/T", "h")).contains(Opcodes.ISTORE);
    assertThat(f.call("p.T", "h", 3)).isEqualTo(16);
  }

  @Test
  void loopsSurviveStoreLoadElimination() throws Throwable {
    Fixture f = Fixture.of(KEEP, "p/T.java", """
        package p;
        public class T {
          static int sum(int n) {
            int s = 0;
            for (int i = 0; i < n; i++) {
              int sq = i * i;
              s += sq;
            }
            return s;
          }
        }""");
    f.run(new PeepholePass());
    assertThat(f.call("p.T", "sum", 10)).isEqualTo(285);
  }
}
