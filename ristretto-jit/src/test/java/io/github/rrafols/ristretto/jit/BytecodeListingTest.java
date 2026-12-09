package io.github.rrafols.ristretto.jit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.testkit.TestCompiler;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BytecodeListingTest {
  private static final String SOURCE = """
      package p;

      public class Code {
        static long work(int n, String s) {
          int a0 = 0, a1 = 1, a2 = 2, a3 = 3, a4 = 4, a5 = 5, a6 = 6, a7 = 7;
          long total = 123456789012L;
          for (int i = 0; i < n; i++) {
            switch (i % 4) {
              case 0 -> total += a0;
              case 1 -> total -= a1;
              case 2 -> total *= a2;
              default -> total ^= a3;
            }
            switch (s.length() * 1000) {
              case 1000 -> total += 7;
              case 500000 -> total += 9;
              default -> total += a4 + a5 + a6 + a7;
            }
            n += 300;
            for (int j = 0; j < 3; j++) {
              total += j;
            }
          }
          return total;
        }
      }
      """;

  /** The bytecode indexes are javap's, switches with padding included. */
  @Test
  void offsetsMatchJavap(@TempDir Path dir) throws Exception {
    byte[] bytes = TestCompiler.compile(Map.of("p/Code.java", SOURCE)).get("p/Code");
    List<MachineCode.Insn> listing = BytecodeListing.of(bytes, "work(ILjava/lang/String;)J");
    assertThat(listing).isNotEmpty();

    Path file = dir.resolve("Code.class");
    Files.write(file, bytes);
    StringWriter out = new StringWriter();
    ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow();
    javap.run(new PrintWriter(out), new PrintWriter(new StringWriter()), "-c", file.toString());
    List<Integer> expected = new ArrayList<>();
    Matcher m = Pattern.compile("(?m)^\\s+(\\d+): [a-z]").matcher(out.toString());
    while (m.find()) {
      expected.add(Integer.parseInt(m.group(1)));
    }
    // javap lists every method; work is the only one with more than a few instructions.
    expected = expected.subList(expected.size() - listing.size(), expected.size());
    assertThat(listing).extracting(MachineCode.Insn::bci).containsExactlyElementsOf(expected);

    assertThat(listing).extracting(MachineCode.Insn::text)
        .anyMatch(t -> t.startsWith("TABLESWITCH 0: "))
        .anyMatch(t -> t.startsWith("LOOKUPSWITCH 1000: "))
        .anyMatch(t -> t.equals("IINC 0 300"));
    assertThat(listing).allMatch(i -> i.line() > 0);
  }

  @Test
  void unknownMethodIsEmpty() {
    byte[] bytes = TestCompiler.compile(Map.of("p/Code.java", SOURCE)).get("p/Code");
    assertThat(BytecodeListing.of(bytes, "missing()V")).isEmpty();
  }
}
