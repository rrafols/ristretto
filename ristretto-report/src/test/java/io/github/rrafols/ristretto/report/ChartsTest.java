package io.github.rrafols.ristretto.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ChartsTest {
  @Test
  void ticksAreRoundAndCoverTheMaximum() {
    assertThat(Charts.ticks(0)).containsExactly(0, 1);
    assertThat(Charts.ticks(100)).containsExactly(0, 25, 50, 75, 100);
    assertThat(Charts.ticks(37)).containsExactly(0, 10, 20, 30, 40);
    double[] t = Charts.ticks(1234);
    assertThat(t[0]).isZero();
    assertThat(t[t.length - 1]).isGreaterThanOrEqualTo(1234);
    assertThat(t.length).isBetween(3, 7);
  }

  @Test
  void byteAxesUseRoundKilobytes() {
    assertThat(Charts.byteTicks(31_700)).containsExactly(0, 10_240, 20_480, 30_720, 40_960);
    assertThat(Charts.byteTicks(900)).containsExactly(0, 250, 500, 750, 1000);
  }

  @Test
  void escapesMarkup() {
    assertThat(Charts.esc("a<b>&\"c'")).isEqualTo("a&lt;b&gt;&amp;&quot;c&#39;");
    assertThat(Charts.esc(null)).isEmpty();
  }

  @Test
  void barsCarryTooltipsAndEscapedLabels() {
    String svg = Charts.bars(List.of(
        new Charts.Bar("List<String>", 0, 10, "accent", "10", "ten <samples>"),
        new Charts.Bar("b", 0, 5, "accent", "5", "five")), "Title & more", v -> (int) v + "");
    assertThat(svg).startsWith("<svg").endsWith("</svg>");
    assertThat(svg).contains("List&lt;String&gt;", "Title &amp; more", "data-tip=\"ten &lt;samples&gt;\"");
    assertThat(svg).doesNotContain("<samples>");
    assertThat(count(svg, "class=\"viz-mark\"")).isEqualTo(2);
  }

  @Test
  void timelineDrawsNotesOnEmptyRows() {
    String svg = Charts.timeline(List.of("A.run", "B.helper"), List.of(
        new Charts.Panel("Original", List.of(), java.util.Map.of()),
        new Charts.Panel("Optimized", List.of(), java.util.Map.of(1, "inlined by Ristretto"))),
        100, "Compilations");
    assertThat(svg).contains("inlined by Ristretto", "Original", "Optimized");
  }

  private static int count(String s, String part) {
    int n = 0;
    for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) {
      n++;
    }
    return n;
  }
}
