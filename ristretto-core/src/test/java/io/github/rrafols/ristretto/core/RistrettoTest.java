package io.github.rrafols.ristretto.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.testkit.JavaProcess;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RistrettoTest {

  private static final Map<String, String> APP = Map.of(
      "app/Main.java", """
          package app;
          public class Main {
            public static void main(String[] args) {
              Calculator c = new Calculator();
              System.out.println(c.add(2, 3) + " " + c.getName() + " " + Util.square(4));
            }
          }""",
      "app/Calculator.java", """
          package app;
          class Calculator {
            private final String name = "calc";
            int add(int a, int b) { return a + b; }
            String getName() { return name; }
            int unused() { return 42; }
          }""",
      "app/Util.java", "package app; final class Util { static int square(int v) { return v * v; } }",
      "app/Legacy.java", "package app; class Legacy { void old() {} }");

  @TempDir Path dir;

  private Path appJar() throws IOException {
    return TestJar.create().classes(TestCompiler.compile(APP)).mainClass("app.Main").write(dir.resolve("app.jar"));
  }

  @Test
  void optimizedJarRunsAndProducesTheSameOutput() throws Exception {
    Path in = appJar();
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(in)
        .output(dir.resolve("out.jar"))
        .report(dir.resolve("report"))
        .mapping(dir.resolve("mapping.txt")));

    assertThat(JavaProcess.runJar(r.output()).stdout()).isEqualTo(JavaProcess.runJar(in).stdout());
    assertThat(JavaProcess.runJar(r.output()).stdout()).isEqualToIgnoringNewLines("5 calc 16");
    assertThat(r.classesAfter()).isLessThan(r.classesBefore());
    assertThat(r.methodsAfter()).isLessThan(r.methodsBefore());
    assertThat(r.bytesAfter()).isLessThan(r.bytesBefore());
    assertThat(r.verifyErrors()).isEmpty();
    try (JarFile jar = new JarFile(r.output().toFile())) {
      assertThat(jar.getEntry("app/Legacy.class")).isNull();
      assertThat(jar.getManifest().getMainAttributes().getValue("Main-Class")).isEqualTo("app.Main");
    }
    assertThat(Files.readString(r.mappingFile())).contains("app.Main -> app.Main:");
  }

  @Test
  void reportIsCompleteAndSelfContained() throws Exception {
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(appJar())
        .output(dir.resolve("out.jar"))
        .report(dir.resolve("report")));
    Path report = dir.resolve("report");
    assertThat(r.reportIndex()).exists();
    for (String page : List.of("changes.html", "advice.html", "critical.html", "runtime.html", "passes.html", "explorer.html",
        "removed.html", "keep.html", "mapping.html", "diagnostics.html", "data/search.js",
        "assets/style.css", "assets/app.js", "classes/app.Calculator.html")) {
      assertThat(report.resolve(page)).as(page).exists();
    }
    assertThat(brokenLinks(report)).isEmpty();

    JsonNode json = new ObjectMapper().readTree(report.resolve("report.json").toFile());
    assertThat(json.get("events").size()).isPositive();
    assertThat(json.get("summary")).isNotNull();
    // Exact sizes after every pass run: the last one is the output.
    JsonNode steps = json.get("sizeSteps");
    assertThat(steps.size()).isEqualTo(json.get("passRuns").size() + 1);
    long finalTotal = 0;
    for (byte[] b : outputClasses(dir.resolve("out.jar")).values()) {
      finalTotal += b.length;
    }
    assertThat(steps.get(steps.size() - 1).get("total").asLong()).isEqualTo(finalTotal);
    assertThat(Files.readString(report.resolve("passes.html"))).contains("Size, step by step");
    assertThat(Files.readString(report.resolve("removed.html"))).contains("app.Legacy");
    assertThat(Files.readString(report.resolve("classes/app.Calculator.html"))).contains("unused()");

    // What changed, why, and what it was worth.
    String overview = Files.readString(report.resolve("index.html"));
    assertThat(overview).contains("Where the savings come from", "Unused classes removed",
        "What it means", "fewer class");
    String changes = Files.readString(report.resolve("changes.html"));
    assertThat(changes).contains("Unused code removed", "Why it was safe", "Trade-off", "app.Legacy");
    assertThat(Files.readString(report.resolve("classes/app.Calculator.html")))
        .contains("class=\"summary\">Calculator:", "unused method", "What changed and why");
    assertThat(Files.readString(report.resolve("classes/app.Legacy.html")))
        .contains("Legacy was removed, saving");
  }

  @Test
  void journalExplainsWhatHappened() throws Exception {
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(appJar())
        .output(dir.resolve("out.jar"))
        .level(OptimizationLevel.SIZE));
    List<Event> events = r.reportInput().journal().events();
    assertThat(events).anyMatch(e -> e.target().id().equals("app/Legacy") && e.summary().startsWith("Removed"));
    assertThat(events).anyMatch(e -> e.target().id().equals("app/Calculator#unused()I"));
    assertThat(events).anyMatch(e -> e.pass().startsWith("inline"));
    assertThat(r.reportIndex()).isNull();
  }

  @Test
  void outputIsReproducible() throws Exception {
    Path in = appJar();
    Ristretto.run(RistrettoOptions.create().input(in).output(dir.resolve("a.jar")));
    Ristretto.run(RistrettoOptions.create().input(in).output(dir.resolve("b.jar")));
    assertThat(Files.readAllBytes(dir.resolve("a.jar"))).isEqualTo(Files.readAllBytes(dir.resolve("b.jar")));
  }

  @Test
  void disablingPassesIsHonored() throws Exception {
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(appJar())
        .output(dir.resolve("out.jar"))
        .shrink(false)
        .optimize(false)
        .obfuscate(false));
    assertThat(r.classesAfter()).isEqualTo(r.classesBefore());
    assertThat(r.methodsAfter()).isEqualTo(r.methodsBefore());
    try (JarFile jar = new JarFile(r.output().toFile())) {
      assertThat(jar.getEntry("app/Calculator.class")).isNotNull();
    }
  }

  @Test
  void refusesToRunWithoutEntryPoints() throws Exception {
    Path lib = TestJar.create().classes(TestCompiler.compile(APP)).write(dir.resolve("lib.jar"));
    assertThatThrownBy(() -> Ristretto.run(RistrettoOptions.create().input(lib).output(dir.resolve("o.jar"))))
        .isInstanceOf(RistrettoException.class)
        .hasMessageContaining("Nothing to keep")
        .hasMessageContaining("-keep");
  }

  @Test
  void rulesThatMatchNothingAreReported() throws Exception {
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(appJar())
        .output(dir.resolve("out.jar"))
        .rule("-keep class app.DoesNotExist"));
    assertThat(r.reportInput().journal().events())
        .anyMatch(e -> e.reasonCode().equals("rule.unused") && e.summary().contains("app.DoesNotExist"));
    assertThat(r.warnings()).isPositive();
  }

  /** Relative links and sources in the HTML pages that point to missing files. */
  static List<String> brokenLinks(Path root) throws IOException {
    Pattern link = Pattern.compile("(?:href|src)=\"([^\"#?]*)");
    List<String> broken = new ArrayList<>();
    try (Stream<Path> files = Files.walk(root)) {
      for (Path page : files.filter(p -> p.toString().endsWith(".html")).toList()) {
        Matcher m = link.matcher(Files.readString(page));
        while (m.find()) {
          String url = m.group(1).replace("&amp;", "&");
          if (url.isEmpty() || url.matches("^[a-z]+:.*")) {
            continue;
          }
          Path target = page.getParent().resolve(URLDecoder.decode(url, StandardCharsets.UTF_8)).normalize();
          if (!Files.exists(target)) {
            broken.add(root.relativize(page) + " -> " + url);
          }
        }
      }
    }
    return broken;
  }

  private static java.util.Map<String, byte[]> outputClasses(Path jar) throws Exception {
    java.util.Map<String, byte[]> out = new java.util.TreeMap<>();
    try (var z = new java.util.zip.ZipFile(jar.toFile())) {
      for (var e : java.util.Collections.list(z.entries())) {
        if (e.getName().endsWith(".class")) {
          out.put(e.getName(), z.getInputStream(e).readAllBytes());
        }
      }
    }
    return out;
  }
}
