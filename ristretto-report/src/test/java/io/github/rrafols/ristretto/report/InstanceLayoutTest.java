package io.github.rrafols.ristretto.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.testkit.TestCompiler;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InstanceLayoutTest {

  private static final Map<String, byte[]> BEFORE = TestCompiler.compile(Map.of(
      "p/Item.java", """
          package p;
          public class Item {
            String name; Object price; int stock; String lastAuditor;
            static int instances;
          }""",
      "p/Special.java", """
          package p;
          public class Special extends Item { boolean flag; }""",
      "p/Counter.java", """
          package p;
          public class Counter { long value; }""",
      "p/Shape.java", """
          package p;
          public abstract class Shape { int sides; }""",
      "p/Names.java", """
          package p;
          public class Names extends java.util.ArrayList<String> { int extra; int gone; }"""));

  private static final Map<String, byte[]> AFTER = TestCompiler.compile(Map.of(
      "p/Item.java", """
          package p;
          public class Item { String name; Object price; int stock; }""",
      "p/Special.java", """
          package p;
          public class Special extends Item { boolean flag; }""",
      "p/Counter.java", """
          package p;
          public class Counter { long value; }""",
      "p/Shape.java", """
          package p;
          public abstract class Shape { }""",
      "p/Names.java", """
          package p;
          public class Names extends java.util.ArrayList<String> { int extra; }"""));

  @Test
  void removingAReferenceCrossesTheAlignmentBoundaryOnlyWithClassicHeaders() {
    InstanceLayout.Change c = InstanceLayout.change("p/Item", BEFORE::get, AFTER);
    assertThat(c).isNotNull();
    assertThat(c.before().count()).isEqualTo(4);
    assertThat(c.after().count()).as("static fields do not count").isEqualTo(3);
    // 12-byte header + 16 bytes of fields = 28, padded to 32; after: 12 + 12 = 24.
    assertThat(c.before().classic()).isEqualTo(32);
    assertThat(c.after().classic()).isEqualTo(24);
    // 8-byte header: 8 + 16 = 24 and 8 + 12 = 20, padded to 24: no saving.
    assertThat(c.before().compact()).isEqualTo(24);
    assertThat(c.after().compact()).isEqualTo(24);
    assertThat(c.classicSaved()).isEqualTo(8);
    assertThat(c.compactSaved()).isZero();
  }

  @Test
  void subclassesInheritTheSaving() {
    InstanceLayout.Change c = InstanceLayout.change("p/Special", BEFORE::get, AFTER);
    assertThat(c).isNotNull();
    assertThat(c.before().bytes()).isEqualTo(17);
    assertThat(c.after().bytes()).isEqualTo(13);
    assertThat(c.before().complete()).isTrue();
  }

  @Test
  void longFieldsLeaveAGapAfterTheClassicHeader() {
    InstanceLayout.Fields f =
        InstanceLayout.fields(InstanceLayout.chain("p/Counter", BEFORE::get), BEFORE::get);
    assertThat(f.classic()).as("12 + 4 padding + 8").isEqualTo(24);
    assertThat(f.compact()).isEqualTo(16);
    assertThat(InstanceLayout.change("p/Counter", BEFORE::get, AFTER)).as("unchanged").isNull();
  }

  @Test
  void abstractClassesAndLibrarySuperclasses() {
    assertThat(InstanceLayout.change("p/Shape", BEFORE::get, AFTER)).as("never instantiated").isNull();
    InstanceLayout.Change c = InstanceLayout.change("p/Names", BEFORE::get, AFTER);
    assertThat(c).isNotNull();
    assertThat(c.before().complete()).isFalse();
    assertThat(c.before().librarySuper()).isEqualTo("java/util/ArrayList");
  }

  @Test
  void changesAreSortedByFieldBytesRemoved() {
    List<InstanceLayout.Change> all = InstanceLayout.changes(BEFORE::get, AFTER);
    assertThat(all).extracting(InstanceLayout.Change::cls)
        .containsExactlyInAnyOrder("p/Item", "p/Special", "p/Names");
    assertThat(all).isSortedAccordingTo((a, b) -> Integer.compare(
        b.before().bytes() - b.after().bytes(), a.before().bytes() - a.after().bytes()));
  }
}
