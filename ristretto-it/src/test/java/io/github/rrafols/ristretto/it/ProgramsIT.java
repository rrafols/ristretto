package io.github.rrafols.ristretto.it;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.cli.RistrettoCli;
import io.github.rrafols.ristretto.testkit.JavaProcess;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Compiles real programs, optimizes them with every combination of settings that matters, runs
 * the original and the optimized jar in separate JVMs and requires identical output.
 */
class ProgramsIT {

  /** A program under test: sources, resources, main class and Ristretto configuration. */
  record Program(String name, Path sources, Path resources, String mainClass, Path config) {
    @Override
    public String toString() {
      return name;
    }
  }

  static final Path ROOT = Path.of(System.getProperty("ristretto.root", "..")).toAbsolutePath().normalize();

  static final Program KITCHEN_SINK = new Program(
      "kitchen-sink",
      ROOT.resolve("examples/kitchen-sink/src/main/java"),
      ROOT.resolve("examples/kitchen-sink/src/main/resources"),
      "com.example.shop.Main",
      ROOT.resolve("examples/kitchen-sink/ristretto.pro"));

  static final Program STRESS = new Program(
      "stress",
      ROOT.resolve("ristretto-it/src/test/resources/programs/stress/src"),
      null,
      "stress.Main",
      ROOT.resolve("ristretto-it/src/test/resources/programs/stress/rules.pro"));

  private static final Map<String, Path> JARS = new ConcurrentHashMap<>();
  private static final Map<String, String> EXPECTED = new ConcurrentHashMap<>();

  static Stream<Arguments> runs() {
    List<String[]> settings = List.of(
        new String[] {},
        new String[] {"--level", "size"},
        new String[] {"--level", "speed"},
        new String[] {"--allow-access-modification", "--passes", "6"},
        new String[] {"--no-obfuscate"},
        new String[] {"--no-optimize"},
        new String[] {"--no-shrink"});
    List<Arguments> args = new ArrayList<>();
    for (Program p : List.of(KITCHEN_SINK, STRESS)) {
      for (String[] s : settings) {
        args.add(Arguments.of(p, String.join(" ", s), s));
      }
    }
    return args.stream();
  }

  @ParameterizedTest(name = "{0} [{1}]")
  @MethodSource("runs")
  void optimizedProgramBehavesTheSame(Program program, String label, String[] settings, @TempDir Path dir)
      throws Exception {
    Path in = jar(program);
    String expected = expected(program, in);

    List<String> args = new ArrayList<>(List.of(
        "-q", "--in", in.toString(), "--out", dir.resolve("out.jar").toString(),
        "--config", program.config().toString(),
        "--report", dir.resolve("report").toString(),
        "--mapping", dir.resolve("mapping.txt").toString()));
    args.addAll(Arrays.asList(settings));
    StringWriter err = new StringWriter();
    int code = RistrettoCli.execute(new PrintWriter(new StringWriter()), new PrintWriter(err, true), args.toArray(String[]::new));
    assertThat(code).as("ristretto failed: %s", err).isZero();

    JavaProcess.Result result = JavaProcess.runJar(dir.resolve("out.jar"));
    assertThat(result.stderr()).as("stderr of the optimized program").isEmpty();
    assertThat(result.stdout()).isEqualTo(expected);
    assertThat(Files.size(dir.resolve("out.jar"))).isLessThanOrEqualTo(Files.size(in));
    assertThat(dir.resolve("report/index.html")).exists();
  }

  static Path jar(Program p) {
    return JARS.computeIfAbsent(p.name(), name -> {
      try {
        TestJar jar = TestJar.create().classes(TestCompiler.compileDirectory(p.sources())).mainClass(p.mainClass());
        if (p.resources() != null) {
          try (Stream<Path> files = Files.walk(p.resources())) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
              jar.resource(p.resources().relativize(f).toString().replace('\\', '/'), Files.readString(f));
            }
          }
        }
        return jar.write(Files.createTempDirectory("ristretto-it").resolve(name + ".jar"));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    });
  }

  static String expected(Program p, Path jar) throws Exception {
    String cached = EXPECTED.get(p.name());
    if (cached == null) {
      JavaProcess.Result r = JavaProcess.runJar(jar);
      assertThat(r.ok()).as("original program failed: %s", r.stderr()).isTrue();
      cached = r.stdout();
      EXPECTED.put(p.name(), cached);
    }
    return cached;
  }
}
