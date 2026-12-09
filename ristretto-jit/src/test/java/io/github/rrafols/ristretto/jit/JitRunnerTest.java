package io.github.rrafols.ristretto.jit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JitRunnerTest {
  @Test
  void splitsArgumentsHonoringQuotes() {
    assertThat(JitRunner.splitArgs(null)).isEmpty();
    assertThat(JitRunner.splitArgs("   ")).isEmpty();
    assertThat(JitRunner.splitArgs("a  b\tc")).containsExactly("a", "b", "c");
    assertThat(JitRunner.splitArgs("in.txt \"two words\" 3")).containsExactly("in.txt", "two words", "3");
    assertThat(JitRunner.splitArgs("\"\" x")).containsExactly("", "x");
  }

  @Test
  void readsShowSettingsProperties() {
    String text = """
        Property settings:
            java.vendor = Acme
            java.version = 21.0.5
            os.arch = aarch64
            line.separator = \\n
        openjdk version "21.0.5"
        """;
    var props = JavaRuntime.properties(text);
    assertThat(props).containsEntry("java.vendor", "Acme").containsEntry("java.version", "21.0.5")
        .containsEntry("os.arch", "aarch64");
  }
}
