package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.journal.Ids;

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
    RuntimeComparison rc = JitAnalysis.compare(runtime, before, after, sb, sa, outputsMatch, facts);
    if (w.asmMethods() > 0) {
      progress.accept("  printing the machine code of the busiest methods");
      rc = rc.withMachineCode(machineCode(runtime, w, original, optimized, rc, dir));
    }
    return rc;
  }

  /**
   * One more run of each version with {@code CompileCommand=print} for the busiest program
   * methods (by CPU samples), parsed into their last compiled versions.
   */
  static MachineCode machineCode(JavaRuntime runtime, Workload w, Side original, Side optimized,
      RuntimeComparison rc, Path dir) {
    List<JitReport.MethodComparison> busiest = rc.methods().stream()
        .filter(m -> m.original().level() > 0 || (m.optimized() != null && m.optimized().level() > 0))
        .filter(m -> !m.method().contains("#<"))
        .limit(w.asmMethods())
        .toList();
    if (busiest.isEmpty()) {
      return new MachineCode("", List.of(), "None of the program's own methods was compiled (only JDK code was),"
          + " so there is no machine code to compare: see the findings above.");
    }
    List<String> ids = busiest.stream().map(JitReport.MethodComparison::method).toList();
    String textBefore = printRun(runtime, w, original, ids, dir, "original-asm");
    String textAfter = printRun(runtime, w, optimized, ids, dir, "optimized-asm");
    List<AsmParser.Parsed> before = AsmParser.parse(textBefore, original.names());
    List<AsmParser.Parsed> after = AsmParser.parse(textAfter, optimized.names());
    List<MachineCode.Method> methods = new ArrayList<>();
    for (JitReport.MethodComparison m : busiest) {
      String id = m.method();
      MachineCode.Compiled[] chosen = pair(compilations(before, original.names().observedMethod(id)),
          m.optimized() == null ? List.of() : compilations(after, optimized.names().observedMethod(id)));
      MachineCode.Compiled a = chosen[0];
      MachineCode.Compiled b = chosen[1];
      String note = m.optimized() == null ? (m.note().isEmpty() ? "not in the optimized program" : m.note() + ": no machine code of its own")
          : a == null && b == null ? "not compiled in the printing runs (compilation depends on timing)"
          : "";
      methods.add(new MachineCode.Method(id, a, b, note,
          a == null ? List.of() : BytecodeListing.of(original.classpath(), original.names().observedMethod(id)),
          b == null ? List.of() : BytecodeListing.of(optimized.classpath(), optimized.names().observedMethod(id))));
    }
    boolean hsdis = AsmParser.usedHsdis(textBefore);
    return new MachineCode(hsdis ? "hsdis" : "none: raw instruction bytes (install hsdis for mnemonics)",
        methods, before.isEmpty() && after.isEmpty()
            ? "This runtime printed no machine code (PrintAssembly needs a HotSpot JVM)." : "");
  }

  private static String printRun(JavaRuntime runtime, Workload w, Side side, List<String> originalIds,
      Path dir, String name) {
    List<String> cmd = new ArrayList<>(command(runtime, w, side, null, null));
    int at = 1 + w.jvmArgs().size();
    List<String> flags = new ArrayList<>();
    flags.add("-XX:+UnlockDiagnosticVMOptions");
    flags.add("-XX:CompileCommand=quiet");
    for (String id : originalIds) {
      String observed = side.names().observedMethod(id);
      flags.add("-XX:CompileCommand=print," + Ids.owner(observed) + "." + Ids.memberName(observed));
    }
    cmd.addAll(at, flags);
    Processes.Result r = Processes.run(cmd, w.timeout(), dir, name);
    return r.stdoutText();
  }

  /** Every compilation printed for a method (in the names the JVM used). */
  private static List<MachineCode.Compiled> compilations(List<AsmParser.Parsed> parsed, String observedId) {
    String cls = Ids.owner(observedId);
    String name = Ids.memberName(observedId);
    List<MachineCode.Compiled> out = new ArrayList<>();
    for (AsmParser.Parsed p : parsed) {
      // Renamed overloads share a name: match the descriptor when the output has it.
      boolean same = p.observedId() != null ? p.observedId().equals(observedId)
          : p.observedClass().equals(cls) && p.observedMethod().equals(name);
      if (same) {
        out.add(p.code());
      }
    }
    return out;
  }

  /** Normal C2 entry first, then C2 on-stack replacement, then C1 (normal, then OSR). */
  private static int rank(MachineCode.Compiled c) {
    return (c.compiler().equals("c1") ? 0 : 2) + (c.osrBci() < 0 ? 1 : 0);
  }

  /**
   * The two compilations to compare: the best kind both versions have (so a normal compilation is
   * never compared with an on-stack replacement), else each side's best.
   */
  static MachineCode.Compiled[] pair(List<MachineCode.Compiled> a, List<MachineCode.Compiled> b) {
    for (int r = 3; r >= 0; r--) {
      MachineCode.Compiled x = lastOfRank(a, r);
      MachineCode.Compiled y = lastOfRank(b, r);
      if (x != null && y != null) {
        return new MachineCode.Compiled[] {x, y};
      }
    }
    return new MachineCode.Compiled[] {best(a), best(b)};
  }

  private static MachineCode.Compiled lastOfRank(List<MachineCode.Compiled> list, int rank) {
    MachineCode.Compiled found = null;
    for (MachineCode.Compiled c : list) {
      if (rank(c) == rank) {
        found = c;
      }
    }
    return found;
  }

  private static MachineCode.Compiled best(List<MachineCode.Compiled> list) {
    MachineCode.Compiled best = null;
    for (MachineCode.Compiled c : list) {
      if (best == null || rank(c) >= rank(best)) {
        best = c;
      }
    }
    return best;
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
