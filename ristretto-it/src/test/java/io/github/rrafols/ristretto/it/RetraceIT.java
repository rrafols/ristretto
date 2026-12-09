package io.github.rrafols.ristretto.it;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.core.Ristretto;
import io.github.rrafols.ristretto.core.RistrettoOptions;
import io.github.rrafols.ristretto.core.RunResult;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.mangle.Retrace;
import io.github.rrafols.ristretto.testkit.JavaProcess;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;

/**
 * A stack trace thrown from inlined code, retraced with the mapping, is the original program's
 * stack trace: inlined code keeps line numbers of its own.
 */
class RetraceIT {
  private static final Map<String, String> SOURCES = Map.of(
      "p/Main.java", """
          package p;

          public class Main {
            public static void main(String[] args) {
              int n = args.length;
              try {
                System.out.println(new Main().deep(n + 3));
              } catch (IllegalArgumentException e) {
                e.printStackTrace(System.out);
              }
              System.out.println("done");
            }

            int deep(int n) {
              int checked = Util.check(n - 5);
              return Util.twice(checked);
            }
          }
          """,
      "p/Util.java", """
          package p;

          class Util {
            static int check(int v) {
              int r = Checks.positive(v);
              return r + 1;
            }

            static int twice(int v) {
              return v * 2;
            }
          }
          """,
      "p/Checks.java", """
          package p;

          class Checks {
            static int positive(int v) {
              if (v < 0) {
                throw new IllegalArgumentException("negative: " + v);
              }
              return v;
            }
          }
          """);

  @ParameterizedTest
  @CsvSource({"true", "false"})
  void inlinedFramesRetraceToTheOriginalTrace(boolean obfuscate, @TempDir Path dir) throws Exception {
    Path in = TestJar.create().classes(TestCompiler.compile(SOURCES)).mainClass("p.Main").write(dir.resolve("in.jar"));
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(in)
        .rule("-keep class p.Main { public static void main(java.lang.String[]); }")
        .output(dir.resolve("out.jar"))
        .mapping(dir.resolve("mapping.txt"))
        .level(OptimizationLevel.BALANCED)
        .obfuscate(obfuscate));
    assertThat(r.reportInput().journal().events())
        .filteredOn(e -> e.kind() == EventKind.INLINED)
        .extracting(e -> e.target().id())
        .contains("p/Checks#positive(I)I", "p/Util#check(I)I", "p/Main#deep(I)I");

    String original = JavaProcess.runJar(in).stdout();
    String optimized = JavaProcess.runJar(r.output()).stdout();
    assertThat(original).contains("at p.Checks.positive(Checks.java:6)", "at p.Util.check(Util.java:5)",
        "at p.Main.deep(Main.java:15)", "at p.Main.main(Main.java:7)");
    assertThat(optimized).as("everything was inlined into main").doesNotContain("positive", "deep");

    String retraced = Retrace.read(r.mappingFile()).retrace(optimized);
    assertThat(retraced).isEqualTo(original);
  }

  private static final Map<String, String> TRIVIAL = Map.of(
      "p/Main.java", """
          package p;

          public class Main {
            public static void main(String[] args) {
              Item item = args.length > 5 ? new Item() : null;
              try {
                System.out.println(item.getStock());
              } catch (NullPointerException e) {
                print(e);
              }
              try {
                item.setStock(3);
              } catch (NullPointerException e) {
                print(e);
              }
              try {
                System.out.println(item.limit());
              } catch (NullPointerException e) {
                print(e);
              }
              try {
                item.touch();
              } catch (NullPointerException e) {
                print(e);
              }
            }

            static void print(Throwable e) {
              for (StackTraceElement f : e.getStackTrace()) {
                System.out.println("\\tat " + f);
              }
            }
          }
          """,
      "p/Item.java", """
          package p;

          final class Item {
            int stock;

            int getStock() {
              return stock;
            }

            void setStock(int s) {
              stock = s;
            }

            int limit() {
              return 10;
            }

            void touch() {
            }
          }
          """);

  /**
   * Getters, setters, constant and empty methods are replaced without new lines: what they can
   * throw is a NullPointerException for a null receiver, which the JVM throws in the caller, at
   * the call's line, before and after.
   */
  @ParameterizedTest
  @CsvSource({"true", "false"})
  void trivialCallsOnNullThrowAtTheSameFrames(boolean obfuscate, @TempDir Path dir) throws Exception {
    Path in = TestJar.create().classes(TestCompiler.compile(TRIVIAL)).mainClass("p.Main").write(dir.resolve("in.jar"));
    RunResult r = Ristretto.run(RistrettoOptions.create()
        .input(in)
        .rule("-keep class p.Main { public static void main(java.lang.String[]); }")
        .output(dir.resolve("out.jar"))
        .mapping(dir.resolve("mapping.txt"))
        .level(OptimizationLevel.BALANCED)
        .obfuscate(obfuscate));
    assertThat(r.reportInput().journal().events())
        .filteredOn(e -> e.kind() == EventKind.INLINED && e.pass().equals("inline-trivial"))
        .extracting(e -> e.summary())
        .contains("Inlined 4 trivial calls");

    String original = JavaProcess.runJar(in).stdout();
    String optimized = JavaProcess.runJar(r.output()).stdout();
    assertThat(original).contains("at p.Main.main(Main.java:7)", "at p.Main.main(Main.java:12)",
        "at p.Main.main(Main.java:17)", "at p.Main.main(Main.java:22)");
    assertThat(Retrace.read(r.mappingFile()).retrace(optimized)).isEqualTo(original);
  }
}
