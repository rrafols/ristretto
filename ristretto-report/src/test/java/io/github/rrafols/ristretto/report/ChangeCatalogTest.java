package io.github.rrafols.ristretto.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.report.ChangeCatalog.Group;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChangeCatalogTest {

  private static Event event(EventKind kind, String code, String summary) {
    return new Event(0, kind, "test", 1, Target.ofClass("p/A"), summary, "", code, 0);
  }

  @Test
  void everyGroupExplainsItselfAndOwnsItsCodes() {
    Set<String> codes = new HashSet<>();
    for (Group g : Group.values()) {
      assertThat(g.what).isNotBlank();
      assertThat(g.whySafe).isNotBlank();
      assertThat(g.effect).isNotBlank();
      assertThat(g.tradeOff).isNotBlank();
      for (String code : g.codes) {
        assertThat(codes.add(code)).as("%s is in one group only", code).isTrue();
      }
    }
  }

  @Test
  void groupsChangesButNotFindings() {
    assertThat(ChangeCatalog.groupOf(event(EventKind.REMOVED, "field.write-only", "")))
        .isEqualTo(Group.WRITE_ONLY);
    assertThat(ChangeCatalog.groupOf(event(EventKind.INLINED, "inline.method", "")))
        .isEqualTo(Group.INLINED);
    assertThat(ChangeCatalog.groupOf(event(EventKind.BLOCKED, "inline.method", ""))).isNull();
    assertThat(ChangeCatalog.groupOf(event(EventKind.KEPT, "mangle.name-kept", ""))).isNull();
  }

  @Test
  void tellsCallersFromCalleesAndCountsCallSites() {
    Event callee = event(EventKind.INLINED, "inline.method", "Inlined at 3 call sites (getter)");
    Event caller = event(EventKind.INLINED, "inline.method", "Inlined 12 method calls");
    assertThat(ChangeCatalog.isCalleeSide(callee)).isTrue();
    assertThat(ChangeCatalog.isCalleeSide(caller)).isFalse();
    assertThat(ChangeCatalog.isCalleeSide(event(EventKind.INLINED, "inline.callee", "x"))).isTrue();
    assertThat(ChangeCatalog.callSites(callee)).isEqualTo(3);
    assertThat(ChangeCatalog.callSites(caller)).isEqualTo(12);
    assertThat(ChangeCatalog.callSites(event(EventKind.MODIFIED, "final.class", "Made class final")))
        .isEqualTo(1);
  }
}
