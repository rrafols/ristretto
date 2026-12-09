package io.github.rrafols.ristretto.jit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.jit.MachineCode.Compiled;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AsmParserTest {

  /** Abstract disassembly (no hsdis) from JDK 21 on aarch64: Text.vowels, C2, OSR at bci 4. */
  @Test
  void readsAbstractDisassembly() throws Exception {
    String text;
    try (InputStream in = getClass().getResourceAsStream("print-assembly-aarch64-jdk21.txt")) {
      text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    assertThat(AsmParser.usedHsdis(text)).isFalse();
    List<AsmParser.Parsed> parsed = AsmParser.parse(text);
    assertThat(parsed).hasSize(2); // OSR first, then the normal entry
    assertThat(parsed.get(1).code().osrBci()).isEqualTo(-1);
    AsmParser.Parsed p = parsed.get(0);
    assertThat(p.observedId()).isEqualTo("com/example/hot/Text#vowels(Ljava/lang/String;)I");
    Compiled c = p.code();
    assertThat(c.compiler()).isEqualTo("c2");
    assertThat(c.osrBci()).isEqualTo(4);
    assertThat(c.bytecodeSize()).isEqualTo(34);
    assertThat(c.codeSize()).isEqualTo(616);
    assertThat(c.uncommonTraps()).isEqualTo(5);
    assertThat(c.polls()).isEqualTo(2);
    assertThat(c.implicitChecks()).isEqualTo(1);
    assertThat(c.inlined()).contains("StringLatin1.charAt", "String.charAt", "String.checkIndex")
        .doesNotContain("Text.vowels");
    assertThat(c.lines()).anyMatch(l -> l.kind().equals("trap"));
  }

  /**
   * The same from JDK 27 (whose headers list more sections: mutable and immutable data): Text.vowels
   * by C1, then C2 with OSR at bci 4, then C2.
   */
  @Test
  void readsAbstractDisassemblyFromJdk27() throws Exception {
    String text;
    try (InputStream in = getClass().getResourceAsStream("print-assembly-aarch64-jdk27.txt")) {
      text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    assertThat(AsmParser.usedHsdis(text)).isFalse();
    List<AsmParser.Parsed> parsed = AsmParser.parse(text);
    assertThat(parsed).extracting(p -> p.code().compiler()).containsExactly("c1", "c2", "c2");
    assertThat(parsed).extracting(p -> p.code().osrBci()).containsExactly(-1, 4, -1);
    assertThat(parsed).extracting(AsmParser.Parsed::observedId)
        .containsOnly("com/example/hot/Text#vowels(Ljava/lang/String;)I");
    Compiled c = parsed.get(1).code();
    assertThat(c.level()).isEqualTo(4);
    assertThat(c.bytecodeSize()).isEqualTo(34);
    assertThat(c.codeSize()).isEqualTo(616);
    assertThat(c.uncommonTraps()).isEqualTo(5);
    assertThat(c.polls()).isEqualTo(2);
    assertThat(c.implicitChecks()).isEqualTo(1);
    assertThat(c.inlined()).contains("StringLatin1.charAt", "String.charAt", "String.checkIndex")
        .doesNotContain("Text.vowels");
    assertThat(c.lines()).anyMatch(l -> l.kind().equals("trap"));
    // Bytecode indexes in vowels itself: code inlined from String.charAt counts as its call site (14).
    assertThat(c.lines().stream().flatMap(l -> l.bcis().stream()).distinct())
        .contains(4, 14, 29)
        .allMatch(b -> b < 34);
  }

  @Test
  void bytecodeIndexesAreTheCompiledMethodsOwn() {
    assertThat(AsmParser.Builder.bcis(List.of(
        ";*invokestatic checkIndex {reexecute=0 rethrow=0 return_oop=0}",
        "; - java.lang.String::checkIndex@5 (line 5279)",
        "; - java.lang.String::charAt@12 (line 1843)",
        "; - com.example.hot.Text::vowels@14 (line 17)",
        "; ImmutableOopMap {rfp=Oop }",
        ";*iload_2 {reexecute=0 rethrow=0 return_oop=0}",
        "; - (reexecute) com.example.hot.Text::vowels@29 (line 16)")))
        .containsExactly(14, 29);
  }

  /** hsdis output: comments follow the instruction they describe. */
  @Test
  void readsHsdisOutput() {
    String text = """
        ============================= C2-compiled nmethod ==============================
        Compiled method (c2)     101   12             p.A::f (10 bytes)
         main code      [0x0000000110000100,0x0000000110000180] = 128
        [Verified Entry Point]
          # {method} {0x0000000800c0a000} 'f' '(I)I' in 'p/A'
          0x0000000110000100:   mov    %eax,-0x14000(%rsp)
          0x0000000110000107:   push   %rbp
          0x0000000110000108:   call   0x0000000110001000           ; ImmutableOopMap {}
                                                                    ;*invokestatic g {reexecute=0 rethrow=0 return_oop=0}
                                                                    ; - p.B::h@3 (line 9)
                                                                    ; - p.A::f@2 (line 3)
                                                                    ;   {static_call}
          0x000000011000010d:   test   %eax,0x0(%r10)               ;   {poll_return}
          0x0000000110000110:   ret
        [Exception Handler]
          0x0000000110000120:   jmp    0x0000000110002000           ;   {runtime_call ExceptionBlob}
        """;
    List<AsmParser.Parsed> parsed = AsmParser.parse(text);
    assertThat(parsed).hasSize(1);
    Compiled c = parsed.get(0).code();
    assertThat(c.level()).isZero();
    assertThat(c.lines()).hasSize(5);
    assertThat(c.lines().get(2).code()).startsWith("call");
    assertThat(c.lines().get(2).kind()).isEqualTo("call");
    assertThat(c.lines().get(3).kind()).isEqualTo("poll");
    assertThat(c.javaCalls()).containsExactly("g (static) at B.h@3 (line 9)");
    assertThat(c.inlined()).containsExactly("B.h");
    assertThat(c.runtimeCalls()).as("stubs are not the method's code").isEmpty();
  }

  @Test
  void renamedOverloadsAreNamedByTheirCandidates() {
    MethodNames names = MethodNames.renamed(Map.of("a", "p/Matrix"),
        Map.of("a#a(II)J", "p/Matrix#multiplyTrace(II)J", "a#a(I)[[D", "p/Matrix#fill(I)[[D"));
    assertThat(names.displayName("a", "a")).isEqualTo("Matrix.fill or Matrix.multiplyTrace");
    assertThat(names.observedMethod("p/Matrix#fill(I)[[D")).isEqualTo("a#a(I)[[D");
  }

  @Test
  void comparesTheSameKindOfCompilation() {
    Compiled c2 = compiled("c2", -1);
    Compiled c2osr = compiled("c2", 17);
    Compiled c1 = compiled("c1", -1);
    assertThat(JitRunner.pair(List.of(c1, c2), List.of(c2osr, c2))).containsExactly(c2, c2);
    assertThat(JitRunner.pair(List.of(c2), List.of(c2osr))).containsExactly(c2, c2osr);
    assertThat(JitRunner.pair(List.of(c1, c2osr), List.of(c2osr))).containsExactly(c2osr, c2osr);
    assertThat(JitRunner.pair(List.of(c2), List.of())).containsExactly(c2, null);
  }

  private static Compiled compiled(String compiler, int osr) {
    return new Compiled(compiler, 0, 1, osr, 10, 100, List.of(), List.of(), List.of(), 0, 0, 0, List.of());
  }
}
