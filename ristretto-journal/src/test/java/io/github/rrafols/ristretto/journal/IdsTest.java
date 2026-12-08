package io.github.rrafols.ristretto.journal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IdsTest {

  @Test
  void methodIdsRoundTrip() {
    String id = Ids.method("com/example/Main", "run", "(I[Ljava/lang/String;)V");
    assertThat(id).isEqualTo("com/example/Main#run(I[Ljava/lang/String;)V");
    assertThat(Ids.isMember(id)).isTrue();
    assertThat(Ids.isMethod(id)).isTrue();
    assertThat(Ids.isField(id)).isFalse();
    assertThat(Ids.owner(id)).isEqualTo("com/example/Main");
    assertThat(Ids.memberName(id)).isEqualTo("run");
    assertThat(Ids.memberDesc(id)).isEqualTo("(I[Ljava/lang/String;)V");
    assertThat(Ids.memberSignature(id)).isEqualTo("run(I[Ljava/lang/String;)V");
  }

  @Test
  void fieldIdsRoundTrip() {
    String id = Ids.field("a/B", "items", "Ljava/util/List;");
    assertThat(Ids.isField(id)).isTrue();
    assertThat(Ids.isMethod(id)).isFalse();
    assertThat(Ids.memberName(id)).isEqualTo("items");
    assertThat(Ids.memberDesc(id)).isEqualTo("Ljava/util/List;");
  }

  @Test
  void classIdsAreTheirOwnOwner() {
    assertThat(Ids.isMember("a/B$C")).isFalse();
    assertThat(Ids.owner("a/B$C")).isEqualTo("a/B$C");
  }
}
