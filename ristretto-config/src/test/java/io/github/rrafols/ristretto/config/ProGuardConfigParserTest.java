package io.github.rrafols.ristretto.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.Opcodes;

class ProGuardConfigParserTest {

  @Test
  void parsesKeepRuleWithMembers() {
    Configuration c =
        ProGuardConfigParser.parse(
            """
            # entry point
            -keep public class com.example.Main {
                public static void main(java.lang.String[]);
            }
            """);
    assertThat(c.keepRules()).hasSize(1);
    KeepRule rule = c.keepRules().get(0);
    assertThat(rule.kind()).isEqualTo(KeepRule.Kind.KEEP);
    assertThat(rule.allowShrinking()).isFalse();
    assertThat(rule.allowObfuscation()).isFalse();
    ClassSpec spec = rule.spec();
    assertThat(spec.matchesHeader(Opcodes.ACC_PUBLIC, "com.example.Main", List.of())).isTrue();
    assertThat(spec.matchesHeader(0, "com.example.Main", List.of())).as("not public").isFalse();
    assertThat(spec.members()).hasSize(1);
    MemberSpec main = spec.members().get(0);
    assertThat(main.matchesMethod(
            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "main", List.of("java.lang.String[]"), "void", List.of()))
        .isTrue();
    assertThat(main.matchesMethod(Opcodes.ACC_PUBLIC, "main", List.of("java.lang.String[]"), "void", List.of()))
        .as("not static")
        .isFalse();
    assertThat(rule.origin()).contains(":2");
  }

  @Test
  void parsesModifiersAndRuleKinds() {
    Configuration c =
        ProGuardConfigParser.parse(
            """
            -keepnames class com.example.model.**
            -keepclassmembers,allowoptimization enum * { public static **[] values(); }
            -keepclasseswithmembers class * { native <methods>; }
            -keep,allowshrinking,allowobfuscation interface com.example.Api
            """);
    List<KeepRule> rules = c.keepRules();
    assertThat(rules).extracting(KeepRule::kind)
        .containsExactly(
            KeepRule.Kind.KEEP,
            KeepRule.Kind.KEEP_CLASS_MEMBERS,
            KeepRule.Kind.KEEP_CLASSES_WITH_MEMBERS,
            KeepRule.Kind.KEEP);
    assertThat(rules.get(0).allowShrinking()).as("-keepnames allows shrinking").isTrue();
    assertThat(rules.get(1).allowOptimization()).isTrue();
    assertThat(rules.get(3).allowShrinking()).isTrue();
    assertThat(rules.get(3).allowObfuscation()).isTrue();
    assertThat(rules.get(3).spec().type()).isEqualTo(ClassSpec.ClassType.INTERFACE);
    assertThat(rules.get(1).spec().type()).isEqualTo(ClassSpec.ClassType.ENUM);
  }

  @Test
  void parsesWildcardMembers() {
    Configuration c =
        ProGuardConfigParser.parse(
            "-keep class * extends java.lang.Exception { <init>(...); <fields>; *** get*(); }");
    ClassSpec spec = c.keepRules().get(0).spec();
    assertThat(spec.extendsName().matches("java.lang.Exception")).isTrue();
    assertThat(spec.members()).extracting(MemberSpec::kind)
        .containsExactly(MemberSpec.Kind.CONSTRUCTOR, MemberSpec.Kind.ALL_FIELDS, MemberSpec.Kind.METHOD);
    MemberSpec getters = spec.members().get(2);
    assertThat(getters.matchesMethod(Opcodes.ACC_PUBLIC, "getName", List.of(), "java.lang.String", List.of()))
        .isTrue();
    assertThat(getters.matchesMethod(Opcodes.ACC_PUBLIC, "getName", List.of("int"), "java.lang.String", List.of()))
        .as("() means no arguments")
        .isFalse();
    MemberSpec ctors = spec.members().get(0);
    assertThat(ctors.matchesMethod(0, "<init>", List.of("int", "java.lang.String"), "void", List.of())).isTrue();
  }

  @Test
  void parsesGlobalOptions() {
    Configuration c =
        ProGuardConfigParser.parse(
            """
            -dontobfuscate
            -keepattributes Signature,*Annotation*
            -assumenosideeffects class android.util.Log { public static int d(...); }
            -optimizationpasses 5
            -allowaccessmodification
            -dontwarn org.slf4j.**
            -repackageclasses ''
            -renamesourcefileattribute SourceFile
            """);
    assertThat(c.obfuscate()).isFalse();
    assertThat(c.shrink()).isTrue();
    assertThat(c.keepAttributes()).containsExactly("Signature", "*Annotation*");
    assertThat(c.assumeNoSideEffects()).hasSize(1);
    assertThat(c.optimizationPasses()).isEqualTo(5);
    assertThat(c.allowAccessModification()).isTrue();
    assertThat(c.isDontWarn("org.slf4j.Logger")).isTrue();
    assertThat(c.isDontWarn("org.other.Logger")).isFalse();
    assertThat(c.repackageClasses()).isEmpty();
    assertThat(c.renameSourceFileAttribute()).isEqualTo("SourceFile");
  }

  @Test
  void includesOtherFilesRelativeToTheIncludingFile(@TempDir Path dir) throws Exception {
    Files.writeString(dir.resolve("base.pro"), "-include extra.pro\n-dontoptimize\n");
    Files.writeString(dir.resolve("extra.pro"), "-keep class a.B\n");
    Configuration c = new Configuration();
    ProGuardConfigParser.parse(dir.resolve("base.pro"), c);
    assertThat(c.optimize()).isFalse();
    assertThat(c.keepRules()).hasSize(1);
    assertThat(c.keepRules().get(0).origin()).contains("extra.pro");
  }

  @Test
  void unknownDirectivesAreReportedNotFatal() {
    Configuration c = ProGuardConfigParser.parse("-verbose\n-someunknownoption foo\n-keep class a.B");
    assertThat(c.keepRules()).hasSize(1);
    assertThat(c.notes()).anyMatch(n -> n.contains("someunknownoption"));
  }

  @Test
  void syntaxErrorsNameTheLine() {
    assertThatThrownBy(() -> ProGuardConfigParser.parse("-keep class a.B {\n  int x;\n"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining(":");
  }
}
