package io.github.rrafols.ristretto.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NameMatcherTest {

  @ParameterizedTest(name = "{0} matches {1}: {2}")
  @CsvSource({
    "com.example.*, com.example.Main, true",
    "com.example.*, com.example.sub.Main, false",
    "com.example.**, com.example.sub.Main, true",
    "com.example.**, com.examples.Main, false",
    "**, anything.at.All, true",
    "com.example.?ain, com.example.Main, true",
    "com.example.?ain, com.example.Brain, false",
    "*, Main, true",
    "*, com.Main, false",
    "com.example.Main$*, com.example.Main$Inner, true",
  })
  void classNamePatterns(String pattern, String name, boolean expected) {
    assertThat(NameMatcher.classNames(pattern).matches(name)).isEqualTo(expected);
  }

  @Test
  void firstMatchingEntryWinsAndNegationExcludes() {
    NameMatcher m = NameMatcher.classNames("!com.example.internal.**,com.example.**");
    assertThat(m.matches("com.example.api.Client")).isTrue();
    assertThat(m.matches("com.example.internal.Impl")).isFalse();
    assertThat(m.matches("org.other.Thing")).isFalse();
  }

  @Test
  void onlyNegatedEntriesMatchEverythingElse() {
    NameMatcher m = NameMatcher.classNames("!com.example.**");
    assertThat(m.matches("org.other.Thing")).isTrue();
    assertThat(m.matches("com.example.Main")).isFalse();
  }

  @Test
  void simpleNamesTreatStarAsAnything() {
    NameMatcher m = NameMatcher.simpleNames("*Annotation*,Signature");
    assertThat(m.matches("RuntimeVisibleAnnotations")).isTrue();
    assertThat(m.matches("Signature")).isTrue();
    assertThat(m.matches("SourceFile")).isFalse();
  }

  @Test
  void specialCharactersAreLiteral() {
    assertThat(NameMatcher.classNames("a.b$c").matches("a.b$c")).isTrue();
    assertThat(NameMatcher.classNames("a.b$c").matches("aXb$c")).isFalse();
  }
}
