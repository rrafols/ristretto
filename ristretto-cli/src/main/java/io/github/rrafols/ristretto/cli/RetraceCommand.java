package io.github.rrafols.ristretto.cli;

import io.github.rrafols.ristretto.mangle.Retrace;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** {@code ristretto retrace}: stack traces back to original names and lines. */
@Command(
    name = "retrace",
    mixinStandardHelpOptions = true,
    description = {
      "Translates a stack trace of the optimized program back to original class names, methods and"
          + " lines. Frames in inlined code expand into one frame per inlined method.",
      ""
    },
    footer = {"", "Example:", "  ristretto retrace map.txt crash.txt", "  java -jar app-min.jar 2>&1 | ristretto retrace map.txt"})
final class RetraceCommand implements Callable<Integer> {
  @Spec CommandLine.Model.CommandSpec spec;

  @Parameters(index = "0", paramLabel = "<mapping>", description = "Mapping file written with --mapping.")
  Path mapping;

  @Parameters(index = "1", arity = "0..1", paramLabel = "<trace>", description = "Stack trace file (default: standard input).")
  Path trace;

  @Override
  public Integer call() {
    try {
      Retrace retrace = Retrace.read(mapping);
      String text;
      if (trace != null) {
        text = Files.readString(trace, StandardCharsets.UTF_8);
      } else {
        InputStream in = System.in;
        text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      }
      spec.commandLine().getOut().print(retrace.retrace(text));
      spec.commandLine().getOut().flush();
      return 0;
    } catch (NoSuchFileException e) {
      spec.commandLine().getErr().println("error: no such file: " + e.getFile());
      return 2;
    } catch (IOException e) {
      spec.commandLine().getErr().println("error: " + e.getMessage());
      return 2;
    }
  }
}
