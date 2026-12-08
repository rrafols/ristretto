package io.github.rrafols.ristretto.journal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JavaNamesTest {

  @Test
  void convertsBetweenInternalAndJavaNames() {
    assertThat(JavaNames.className("com/example/Main$Inner")).isEqualTo("com.example.Main$Inner");
    assertThat(JavaNames.internalName("com.example.Main")).isEqualTo("com/example/Main");
    assertThat(JavaNames.simpleName("com/example/Main")).isEqualTo("Main");
    assertThat(JavaNames.packageName("com/example/Main")).isEqualTo("com/example");
    assertThat(JavaNames.packageName("Main")).isEmpty();
  }

  @Test
  void rendersTypesFromDescriptors() {
    assertThat(JavaNames.typeName("I")).isEqualTo("int");
    assertThat(JavaNames.typeName("[[Ljava/lang/String;")).isEqualTo("java.lang.String[][]");
  }

  @Test
  void rendersMembersReadably() {
    assertThat(JavaNames.pretty("com/example/Main")).isEqualTo("com.example.Main");
    assertThat(JavaNames.pretty("com/example/Main#main([Ljava/lang/String;)V"))
        .isEqualTo("com.example.Main.main(String[])");
    assertThat(JavaNames.pretty("com/example/Main#<init>(I)V")).isEqualTo("com.example.Main.Main(int)");
    assertThat(JavaNames.pretty("com/example/Main#count:I")).isEqualTo("com.example.Main.count");
  }
}
