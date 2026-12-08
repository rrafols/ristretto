package io.github.rrafols.ristretto.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RistrettoCliTest {

  @TempDir Path dir;
  private final StringWriter out = new StringWriter();
  private final StringWriter err = new StringWriter();

  private int run(String... args) {
    return RistrettoCli.execute(new PrintWriter(out, true), new PrintWriter(err, true), args);
  }

  private Path jar(String mainClass) throws Exception {
    return TestJar.create()
        .classes(TestCompiler.compile(Map.of(
            "demo/App.java", "package demo; public class App { public static void main(String[] a) { System.out.println(new Greeter().hi()); } }",
            "demo/Greeter.java", "package demo; class Greeter { String hi() { return \"hi\"; } void unused() {} }")))
        .mainClass(mainClass)
        .write(dir.resolve("app.jar"));
  }

  @Test
  void helpListsTheOptions() {
    assertThat(run("--help")).isZero();
    assertThat(out.toString()).contains("--in", "--out", "--config", "--report", "--level", "--keep");
  }

  @Test
  void versionIsPrinted() {
    assertThat(run("--version")).isZero();
    assertThat(out.toString()).startsWith("ristretto ");
  }

  @Test
  void fullRunPrintsASummary() throws Exception {
    Path in = jar("demo.App");
    int code = run("--in", in.toString(), "--out", dir.resolve("out.jar").toString(),
        "--report", dir.resolve("report").toString(), "--mapping", dir.resolve("map.txt").toString(),
        "--level", "SIZE");
    assertThat(code).as(err.toString()).isZero();
    assertThat(out.toString()).contains("Classes", "Methods", "Size", "Report", "Mapping");
    assertThat(dir.resolve("out.jar")).exists();
    assertThat(dir.resolve("report/index.html")).exists();
    assertThat(Files.readString(dir.resolve("map.txt"))).contains("demo.App -> demo.App:");
  }

  @Test
  void inlineKeepRulesWork() throws Exception {
    Path in = jar(null);
    int code = run("-q", "--in", in.toString(), "--out", dir.resolve("out.jar").toString(),
        "--keep", "class demo.App { public static void main(java.lang.String[]); }");
    assertThat(code).as(err.toString()).isZero();
    assertThat(out.toString()).isEmpty();
  }

  @Test
  void errorsAreReportedWithoutAStackTrace() throws Exception {
    Path in = jar(null);
    int code = run("--in", in.toString(), "--out", dir.resolve("out.jar").toString());
    assertThat(code).isEqualTo(2);
    assertThat(err.toString()).startsWith("error: Nothing to keep").doesNotContain("at io.github");
  }

  @Test
  void missingInputIsAnError() {
    assertThat(run("--out", dir.resolve("out.jar").toString())).isEqualTo(2);
    assertThat(err.toString()).contains("No input");
  }

  @Test
  void badConfigurationIsAnError() throws Exception {
    Path in = jar("demo.App");
    Path cfg = Files.writeString(dir.resolve("bad.pro"), "-keep class demo.App {\n");
    assertThat(run("--in", in.toString(), "--out", dir.resolve("o.jar").toString(), "--config", cfg.toString()))
        .isEqualTo(2);
    assertThat(err.toString()).contains("bad.pro");
  }

  @Test
  void jitOptionsNeedJit() throws Exception {
    Path in = jar("demo.App");
    assertThat(run("--in", in.toString(), "--out", dir.resolve("o.jar").toString(), "--jit-args", "1"))
        .isEqualTo(2);
    assertThat(err.toString()).contains("only apply with --jit");
  }

  @Test
  void jitRunComparesBothVersions() throws Exception {
    Path in = jar("demo.App");
    int code = run("--in", in.toString(), "--out", dir.resolve("out.jar").toString(),
        "--report", dir.resolve("report").toString(), "--jit", "--jit-runs", "1");
    assertThat(code).as(err.toString()).isZero();
    assertThat(out.toString()).contains("Runtime");
    assertThat(Files.readString(dir.resolve("report/runtime.html"))).contains("Original", "Optimized");
    assertThat(dir.resolve("report/data/jit/runtime-1/optimized.jfr")).exists();
  }
}
