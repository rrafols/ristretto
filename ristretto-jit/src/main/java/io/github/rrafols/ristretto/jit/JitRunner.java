package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.jit.JitReport.RuntimeComparison;
import io.github.rrafols.ristretto.jit.JitReport.SideSummary;
import io.github.rrafols.ristretto.jit.JitReport.Timing;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Runs the original and the optimized program on each runtime and compares them.
 *
 * <p>Timed runs are made without JFR, alternating the two versions so that a machine that gets
 * slower or faster over time affects both alike. Then each version runs once more with JFR to
 * record what the JIT does. The recordings are kept so they can be opened in JDK Mission Control.
 */
public final class JitRunner {

  /** One version of the program. */
  public record Side(List<Path> classpath, String mainClass, MethodNames names) {}

  private JitRunner() {}

  public static JitReport run(
      List<JavaRuntime> runtimes,
      Workload workload,
      String mainClass,
      Side original,
      Side optimized,
      JitAnalysis.StaticFacts facts,
      Path workDir,
      Consumer<String> progress) {
    Path settings = settings(workDir);
    List<RuntimeComparison> results = new ArrayList<>();
    int n = 0;
    for (JavaRuntime runtime : runtimes) {
      n++;
      Path dir = workDir.resolve("runtime-" + n);
      progress.accept("Running the workload on " + runtime.label());
      results.add(compare(runtime, workload, original, optimized, facts, dir, settings, progress));
    }
    return new JitReport(mainClass, workload, results);
  }

  private static RuntimeComparison compare(
      JavaRuntime runtime, Workload w, Side original, Side optimized,
      JitAnalysis.StaticFacts facts, Path dir, Path settings, Consumer<String> progress) {
    List<Long> timesBefore = new ArrayList<>();
    List<Long> timesAfter = new ArrayList<>();
    String outBefore = null;
    String outAfter = null;
    int exitBefore = 0;
    int exitAfter = 0;
    for (int i = 0; i < w.runs(); i++) {
      progress.accept("  timed run " + (i + 1) + " of " + w.runs());
      // Alternate which version goes first, so neither always runs on a warmer machine.
      boolean originalFirst = i % 2 == 0;
      for (int k = 0; k < 2; k++) {
        boolean isOriginal = originalFirst == (k == 0);
        Side side = isOriginal ? original : optimized;
        String name = (isOriginal ? "original" : "optimized") + "-run" + (i + 1);
        Processes.Result r = Processes.run(command(runtime, w, side, null, null), w.timeout(), dir, name);
        if (r.timedOut()) {
          return failed(runtime, "The " + (isOriginal ? "original" : "optimized") + " program did not"
              + " finish within " + w.timeout().toSeconds() + " s.");
        }
        if (isOriginal) {
          timesBefore.add(r.millis());
          exitBefore = r.exitCode();
          if (outBefore == null) {
            outBefore = r.stdoutText();
          }
          if (r.exitCode() != 0) {
            return failed(runtime, "The original program failed (exit code " + r.exitCode()
                + "), so there is nothing to compare:\n" + r.stderrTail());
          }
        } else {
          timesAfter.add(r.millis());
          if (r.exitCode() != 0) {
            exitAfter = r.exitCode(); // any failing run counts
          }
          if (outAfter == null) {
            outAfter = r.stdoutText();
          }
        }
        if (i > 0) {
          // Only the first run's output is kept.
          deleteQuietly(r.stdout());
          deleteQuietly(r.stderr());
        }
      }
    }
    boolean outputsMatch = exitBefore == exitAfter && outBefore.equals(outAfter);

    progress.accept("  recording the JIT with JFR");
    Path jfrBefore = dir.resolve("original.jfr");
    Path jfrAfter = dir.resolve("optimized.jfr");
    Processes.Result rb = Processes.run(command(runtime, w, original, jfrBefore, settings), w.timeout(), dir, "original-jfr");
    Processes.Result ra = Processes.run(command(runtime, w, optimized, jfrAfter, settings), w.timeout(), dir, "optimized-jfr");
    if (!Files.exists(jfrBefore) || !Files.exists(jfrAfter)) {
      return failed(runtime, "This runtime did not write a JFR recording, so the JIT cannot be"
          + " observed (does it support JFR?):\n" + rb.stderrTail() + ra.stderrTail());
    }
    JitRecording before;
    JitRecording after;
    try {
      before = JfrJitParser.parse(jfrBefore, original.names());
      after = JfrJitParser.parse(jfrAfter, optimized.names());
    } catch (IOException e) {
      return failed(runtime, "Could not read the JFR recording: " + e.getMessage());
    }
    SideSummary sb = JitAnalysis.summary(before, new Timing(timesBefore), exitBefore, jfrBefore.toString());
    SideSummary sa = JitAnalysis.summary(after, new Timing(timesAfter), exitAfter, jfrAfter.toString());
    return JitAnalysis.compare(runtime, before, after, sb, sa, outputsMatch, facts);
  }

  private static RuntimeComparison failed(JavaRuntime runtime, String problem) {
    return new RuntimeComparison(runtime, null, null, null, true, 0, true, List.of(), List.of(),
        List.of(), List.of(), List.of(), problem);
  }

  static List<String> command(JavaRuntime runtime, Workload w, Side side, Path jfr, Path settings) {
    List<String> cmd = new ArrayList<>();
    cmd.add(runtime.executable().toString());
    cmd.addAll(w.jvmArgs());
    if (jfr != null) {
      cmd.add("-XX:StartFlightRecording=filename=" + jfr + ",settings=" + settings);
      cmd.add("-Xlog:jfr+startup=warning"); // keep "Started recording" off the program's output
    }
    cmd.add("-cp");
    cmd.add(String.join(File.pathSeparator, side.classpath().stream().map(Path::toString).toList()));
    cmd.add(side.mainClass());
    cmd.addAll(w.args());
    return cmd;
  }

  private static Path settings(Path workDir) {
    try {
      Files.createDirectories(workDir);
      Path file = workDir.resolve("ristretto.jfc");
      try (InputStream in = JitRunner.class.getResourceAsStream("ristretto.jfc")) {
        if (in == null) {
          throw new JitException("Missing ristretto.jfc");
        }
        Files.write(file, in.readAllBytes());
      }
      return file;
    } catch (IOException e) {
      throw new JitException("Could not write the JFR settings to " + workDir, e);
    }
  }

  private static void deleteQuietly(Path p) {
    try {
      Files.deleteIfExists(p);
    } catch (IOException e) {
      // not important
    }
  }

  /** Splits program arguments given as one string, honoring double quotes. */
  public static List<String> splitArgs(String args) {
    List<String> out = new ArrayList<>();
    if (args == null || args.isBlank()) {
      return out;
    }
    StringBuilder cur = new StringBuilder();
    boolean quoted = false;
    boolean any = false;
    for (char c : args.toCharArray()) {
      if (c == '"') {
        quoted = !quoted;
        any = true;
      } else if (Character.isWhitespace(c) && !quoted) {
        if (any) {
          out.add(cur.toString());
          cur.setLength(0);
          any = false;
        }
      } else {
        cur.append(c);
        any = true;
      }
    }
    if (any) {
      out.add(cur.toString());
    }
    return out;
  }
}
