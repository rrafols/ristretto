package io.github.rrafols.ristretto.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.testkit.TestCompiler;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClassFileStatsTest {

  private static final Map<String, String> SOURCE = Map.of("p/A.java", """
      package p;
      @Deprecated
      public class A {
        private int count;
        public int add(int a, int b) {
          int sum = a + b;
          for (int i = 0; i < sum; i++) { count += i; }
          return count;
        }
      }""");

  @Test
  void partsAddUpToTheFileSize() {
    byte[] bytes = TestCompiler.compile(SOURCE).get("p/A");
    ClassFileStats s = ClassFileStats.parse(bytes);
    assertThat(s.size()).isEqualTo(bytes.length);
    assertThat(s.constantPool()).isPositive();
    assertThat(s.code()).isPositive();
    assertThat(s.stackMaps()).as("the loop needs a frame").isPositive();
    assertThat(s.debug()).as("compiled with -g").isPositive();
    assertThat(s.annotations()).isPositive();
    assertThat(s.structure()).isPositive();
    assertThat(s.methods()).isEqualTo(2);
    assertThat(s.fields()).isEqualTo(1);
    assertThat(s.constantPool() + s.code() + s.stackMaps() + s.debug() + s.annotations()
            + s.otherAttributes() + s.structure())
        .isEqualTo(bytes.length);
  }

  @Test
  void noDebugInfoWhenCompiledWithout() {
    byte[] bytes =
        TestCompiler.compile(SOURCE, List.of("--release", "21", "-g:none")).get("p/A");
    assertThat(ClassFileStats.parse(bytes).debug()).isZero();
  }

  @Test
  void statsAreAdditive() {
    ClassFileStats s = ClassFileStats.parse(TestCompiler.compile(SOURCE).get("p/A"));
    ClassFileStats twice = s.plus(s);
    assertThat(twice.size()).isEqualTo(2 * s.size());
    assertThat(ClassFileStats.EMPTY.plus(s)).isEqualTo(s);
  }
}
