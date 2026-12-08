package io.github.rrafols.ristretto.core;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.report.ReportInput;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JitLimitsTest {
  private static byte[] compile(String body) {
    return TestCompiler.compile(Map.of("p/A.java", "package p; public class A { " + body + " }")).get("p/A");
  }

  @Test
  void readsBytecodeLengths() {
    Map<String, Integer> sizes = JitLimits.codeLengths(compile("static int f(int a) { return a + 1; }"));
    assertThat(sizes).containsEntry("f(I)I", 4); // iload_0, iconst_1, iadd, ireturn
    assertThat(sizes).containsKey("<init>()V");
  }

  @Test
  void journalsCrossingsBothWays() {
    StringBuilder big = new StringBuilder();
    for (int i = 0; i < 12; i++) {
      big.append("a = a * 31 + ").append(i).append(";");
    }
    byte[] before = compile("static int f(int a) { return a; } static int g(int a) { " + big + " return a; }");
    byte[] after = compile("static int f(int a) { " + big + " return a; } static int g(int a) { return a; }");
    Journal journal = new Journal();
    JitLimits.journal(journal, Map.of("p/A", new ReportInput.OriginalClass("test", before)),
        Map.of("p/A", after), null);
    assertThat(journal.events()).extracting(Event::reasonCode)
        .containsExactlyInAnyOrder("jit.inline-limit.up", "jit.inline-limit.down");
    assertThat(journal.events()).anyMatch(e -> e.target().id().equals("p/A#f(I)I")
        && e.summary().startsWith("Grew past 35 bytes"));
  }
}
