package io.github.rrafols.ristretto.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AttributePolicyTest {

  @Test
  void requiredAttributesAreNeverStripped() {
    AttributePolicy p = AttributePolicy.of(ProGuardConfigParser.parse("-keepattributes SourceFile"), OptimizationLevel.SIZE);
    for (String required : AttributePolicy.REQUIRED) {
      assertThat(p.keeps(required)).as(required).isTrue();
    }
  }

  @Test
  void explicitListWinsOverLevel() {
    AttributePolicy p =
        AttributePolicy.of(ProGuardConfigParser.parse("-keepattributes LineNumberTable,*Annotations"), OptimizationLevel.SIZE);
    assertThat(p.keeps("LineNumberTable")).isTrue();
    assertThat(p.keeps("RuntimeVisibleAnnotations")).isTrue();
    assertThat(p.keeps("SourceFile")).isFalse();
    assertThat(p.keeps("Signature")).isFalse();
    assertThat(p.isExplicit()).isTrue();
  }

  @Test
  void defaultsDependOnLevel() {
    Configuration none = new Configuration();
    AttributePolicy balanced = AttributePolicy.of(none, OptimizationLevel.BALANCED);
    AttributePolicy size = AttributePolicy.of(none, OptimizationLevel.SIZE);
    assertThat(balanced.keeps("LineNumberTable")).isTrue();
    assertThat(size.keeps("LineNumberTable")).isFalse();
    assertThat(balanced.keeps("LocalVariableTable")).isFalse();
    assertThat(balanced.keeps("RuntimeVisibleAnnotations")).isTrue();
    assertThat(balanced.keeps("Signature")).isTrue();
  }
}
