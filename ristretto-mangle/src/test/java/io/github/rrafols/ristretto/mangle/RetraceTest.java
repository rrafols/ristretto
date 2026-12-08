package io.github.rrafols.ristretto.mangle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import org.junit.jupiter.api.Test;

class RetraceTest {
  private static final String MAPPING = """
      # compiler: Ristretto
      com.example.Main -> com.example.Main:
          void main(java.lang.String[]) -> main
          1:20:void run():1:20 -> a
          21:21:int com.example.util.Parser.parse(java.lang.String):42:42 -> a
          21:21:void run():7 -> a
      com.example.util.Parser -> a.b:
          int count -> a
          int parse(java.lang.String) -> a
          long parse(long) -> a
      com.example.Failure -> a.c:
      com.example.ToolsKt -> a.d:
      # {"id":"sourceFile","fileName":"Tools.kt"}
          1:9:int sum(int[]):1:9 -> a
          10:10:int com.example.ToolsKt.one():3:3 -> a
          10:10:int sum(int[]):5 -> a
      """;

  private static Retrace retrace() throws Exception {
    return Retrace.read(new StringReader(MAPPING));
  }

  @Test
  void inlinedFrameExpands() throws Exception {
    assertThat(retrace().retraceLine("\tat com.example.Main.a(Main.java:21)")).isEqualTo(
        "\tat com.example.util.Parser.parse(Parser.java:42)\n\tat com.example.Main.run(Main.java:7)");
  }

  @Test
  void ownLinesMapToThemselves() throws Exception {
    assertThat(retrace().retraceLine("\tat com.example.Main.a(Main.java:12)"))
        .isEqualTo("\tat com.example.Main.run(Main.java:12)");
  }

  @Test
  void renamedClassesAndOverloadsWithoutLines() throws Exception {
    assertThat(retrace().retraceLine("    at a.b.a(SourceFile:3)"))
        .isEqualTo("    at com.example.util.Parser.parse(Parser.java:3)");
    assertThat(retrace().retraceLine("    at app//a.b.a(Unknown Source)"))
        .isEqualTo("    at com.example.util.Parser.parse(Unknown Source)");
  }

  @Test
  void exceptionLinesAndUnknownFrames() throws Exception {
    Retrace r = retrace();
    assertThat(r.retraceLine("Exception in thread \"main\" a.c: boom a.b"))
        .isEqualTo("Exception in thread \"main\" com.example.Failure: boom a.b");
    assertThat(r.retraceLine("Caused by: a.c")).isEqualTo("Caused by: com.example.Failure");
    assertThat(r.retraceLine("\tat java.base/java.util.List.of(List.java:1)"))
        .isEqualTo("\tat java.base/java.util.List.of(List.java:1)");
    assertThat(r.retraceLine("\t... 3 more")).isEqualTo("\t... 3 more");
  }

  @Test
  void sourceFileMetadataNamesTheFile() throws Exception {
    assertThat(retrace().retraceLine("\tat a.d.a(SourceFile:10)"))
        .isEqualTo("\tat com.example.ToolsKt.one(Tools.kt:3)\n\tat com.example.ToolsKt.sum(Tools.kt:5)");
  }

  @Test
  void writerAddsSourceFileOnlyWhenItIsNotTheDefault() throws Exception {
    Mapping m = new Mapping();
    m.putClass("com/example/ToolsKt", "a/d");
    m.putSourceFile("com/example/ToolsKt", "Tools.kt");
    m.putClass("com/example/Main", "com/example/Main");
    m.putSourceFile("com/example/Main", "Main.java");
    java.io.StringWriter w = new java.io.StringWriter();
    MappingWriter.write(m, w);
    assertThat(w.toString())
        .contains("com.example.ToolsKt -> a.d:\n# {\"id\":\"sourceFile\",\"fileName\":\"Tools.kt\"}\n")
        .doesNotContain("Main.java");
  }
}
