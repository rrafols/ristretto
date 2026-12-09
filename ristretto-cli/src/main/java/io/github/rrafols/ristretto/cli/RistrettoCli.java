package io.github.rrafols.ristretto.cli;

import io.github.rrafols.ristretto.config.ConfigException;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.core.Ristretto;
import io.github.rrafols.ristretto.core.RistrettoException;
import io.github.rrafols.ristretto.core.RistrettoOptions;
import io.github.rrafols.ristretto.core.RunResult;
import io.github.rrafols.ristretto.core.Version;
import io.github.rrafols.ristretto.jit.JitRunner;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** Command line entry point. */
@Command(
    name = "ristretto",
    mixinStandardHelpOptions = true,
    versionProvider = RistrettoCli.VersionProvider.class,
    subcommands = RetraceCommand.class,
    sortOptions = false,
    description = {
      "Shrinks, optimizes and obfuscates Java bytecode, and explains everything it did in an HTML"
          + " report.",
      ""
    },
    footer = {
      "",
      "Examples:",
      "  ristretto --in app.jar --out app-min.jar --report report/",
      "  ristretto --in app.jar --lib dep.jar --config rules.pro --out out.jar --mapping map.txt",
      "  ristretto --in lib.jar --out lib-min.jar --keep 'public class * { public protected *; }'",
      "  ristretto --in app.jar --out app-min.jar --report report/ --jit --jit-args \"400\"",
      "  ristretto retrace map.txt crash.txt"
    })
public final class RistrettoCli implements Callable<Integer> {

  @Spec CommandLine.Model.CommandSpec spec;

  @Option(names = {"-i", "--in"}, paramLabel = "<jar|dir>", description = "Program input to optimize (repeatable).")
  List<Path> inputs = new ArrayList<>();

  @Option(names = {"-o", "--out"}, paramLabel = "<jar|dir>", description = "Output jar (or directory).")
  Path output;

  @Option(names = {"-l", "--lib"}, paramLabel = "<jar>", description = "Library jar: used for analysis, not modified or included (repeatable).")
  List<Path> libraries = new ArrayList<>();

  @Option(names = {"-c", "--config"}, paramLabel = "<file>", description = "ProGuard-style configuration file (repeatable).")
  List<Path> configs = new ArrayList<>();

  @Option(names = {"-k", "--keep"}, paramLabel = "<spec>", description = "Inline keep rule, e.g. 'class com.example.Main { *; }' (repeatable).")
  List<String> keeps = new ArrayList<>();

  @Option(names = {"-r", "--report"}, paramLabel = "<dir>", description = "Write the HTML report to this directory.")
  Path report;

  @Option(names = {"-m", "--mapping"}, paramLabel = "<file>", description = "Write the name mapping (ProGuard format).")
  Path mapping;

  @Option(names = "--profile", paramLabel = "<file>", description = "CPU profile to rank critical methods: JFR recording (.jfr) or collapsed stacks.")
  Path profile;

  @Option(names = "--level", paramLabel = "<level>", defaultValue = "balanced", description = "size, balanced or speed (default: ${DEFAULT-VALUE}).")
  OptimizationLevel level;

  @Option(names = "--passes", paramLabel = "<n>", description = "Maximum optimization rounds.")
  Integer passes;

  @Option(names = "--no-shrink", description = "Do not remove unused code.")
  boolean noShrink;

  @Option(names = "--no-optimize", description = "Do not optimize code.")
  boolean noOptimize;

  @Option(names = "--no-obfuscate", description = "Do not rename anything.")
  boolean noObfuscate;

  @Option(names = "--allow-access-modification", description = "Let optimizations widen member access (like -allowaccessmodification).")
  boolean allowAccessModification;

  @Option(names = "--no-verify", description = "Skip bytecode verification of the output.")
  boolean noVerify;

  @Option(names = "--jdk-home", paramLabel = "<dir>", description = "JDK to resolve platform classes against (default: the running JDK).")
  Path jdkHome;

  @Option(names = "--jit", description = "Also run the original and the optimized program and compare what the JIT does with them (needs a main class).")
  boolean jit;

  @Option(names = "--main", paramLabel = "<class>", description = "Main class for --jit (default: the input's Main-Class).")
  String mainClass;

  @Option(names = "--jit-args", paramLabel = "<args>", description = "Program arguments for --jit, as one string, e.g. --jit-args \"input.txt 100\".")
  String jitArgs;

  @Option(names = "--jit-jvm-arg", paramLabel = "<option>", description = "JVM option for both versions under --jit, e.g. -Xmx1g (repeatable).")
  List<String> jitJvmArgs = new ArrayList<>();

  @Option(names = "--jit-runs", paramLabel = "<n>", defaultValue = "5", description = "Timed runs of each version under --jit (default: ${DEFAULT-VALUE}).")
  int jitRuns;

  @Option(names = "--jit-asm", paramLabel = "<n>", defaultValue = "3", description = "Print and compare the machine code of the <n> busiest methods under --jit; 0 turns it off (default: ${DEFAULT-VALUE}).")
  int jitAsm;

  @Option(names = "--runtime", paramLabel = "<jdk>", description = "Java runtime (JDK home or java launcher) to run --jit on (repeatable; default: the running one).")
  List<Path> runtimes = new ArrayList<>();

  @Option(names = {"-q", "--quiet"}, description = "Only print errors.")
  boolean quiet;

  public static void main(String[] args) {
    System.exit(execute(args));
  }

  /** Runs the command line and returns the exit code (for tests and embedding). */
  public static int execute(String... args) {
    return commandLine().execute(args);
  }

  /** Same as {@link #execute(String...)}, writing to the given streams. */
  public static int execute(PrintWriter out, PrintWriter err, String... args) {
    return commandLine().setOut(out).setErr(err).execute(args);
  }

  private static CommandLine commandLine() {
    return new CommandLine(new RistrettoCli()).setCaseInsensitiveEnumValuesAllowed(true);
  }

  @Override
  public Integer call() throws Exception {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    RistrettoOptions options =
        RistrettoOptions.create()
            .level(level)
            .verify(!noVerify)
            .allowAccessModification(allowAccessModification);
    inputs.forEach(options::input);
    libraries.forEach(options::library);
    configs.forEach(options::config);
    for (String k : keeps) {
      options.rule(k.trim().startsWith("-") ? k : "-keep " + k);
    }
    if (output != null) {
      options.output(output);
    }
    if (report != null) {
      options.report(report);
    }
    if (mapping != null) {
      options.mapping(mapping);
    }
    if (profile != null) {
      options.profile(profile);
    }
    if (jdkHome != null) {
      options.jdkHome(jdkHome);
    }
    if (passes != null) {
      options.optimizationPasses(passes);
    }
    if (noShrink) {
      options.shrink(false);
    }
    if (noOptimize) {
      options.optimize(false);
    }
    if (noObfuscate) {
      options.obfuscate(false);
    }
    boolean jitOptions = mainClass != null || jitArgs != null || !runtimes.isEmpty() || !jitJvmArgs.isEmpty();
    if (jitOptions && !jit) {
      err.println("error: --main, --jit-args, --jit-jvm-arg and --runtime only apply with --jit.");
      return 2;
    }
    if (jit) {
      if (jitRuns < 1) {
        err.println("error: --jit-runs must be at least 1.");
        return 2;
      }
      if (jitAsm < 0) {
        err.println("error: --jit-asm cannot be negative.");
        return 2;
      }
      options.jit(true).jitRuns(jitRuns).jitAsm(jitAsm).jitArgs(JitRunner.splitArgs(jitArgs));
      jitJvmArgs.forEach(options::jitJvmArg);
      runtimes.forEach(options::runtime);
      if (mainClass != null) {
        options.mainClass(mainClass);
      }
      if (!quiet) {
        options.progress(m -> {
          out.println(m);
          out.flush();
        });
      }
    }
    RunResult r;
    try {
      r = Ristretto.run(options);
    } catch (RistrettoException | ConfigException e) {
      err.println("error: " + e.getMessage());
      return 2;
    }
    if (!quiet) {
      out.printf(Locale.ROOT, "Classes  %,7d → %,7d%n", r.classesBefore(), r.classesAfter());
      out.printf(Locale.ROOT, "Methods  %,7d → %,7d%n", r.methodsBefore(), r.methodsAfter());
      out.printf(Locale.ROOT, "Fields   %,7d → %,7d%n", r.fieldsBefore(), r.fieldsAfter());
      out.printf(Locale.ROOT, "Size     %s → %s (%s)%n", bytes(r.bytesBefore()), bytes(r.bytesAfter()),
          change(r.bytesBefore(), r.bytesAfter()));
      out.printf(Locale.ROOT, "Output   %s%n", r.output());
      if (r.mappingFile() != null) {
        out.printf(Locale.ROOT, "Mapping  %s%n", r.mappingFile());
      }
      if (r.reportIndex() != null) {
        out.printf(Locale.ROOT, "Report   %s%n", r.reportIndex().toAbsolutePath().toUri());
      }
      if (r.reportInput() != null && r.reportInput().runtime() != null) {
        for (var rc : r.reportInput().runtime().runtimes()) {
          if (rc.problem() != null) {
            out.printf(Locale.ROOT, "Runtime  %s: %s%n", rc.runtime().version(), rc.problem().lines().findFirst().orElse(""));
          } else {
            out.printf(Locale.ROOT, "Runtime  %s: %d ms → %d ms (median of %d)%s%n", rc.runtime().version(),
                rc.original().timing().median(), rc.optimized().timing().median(),
                rc.original().timing().millis().size(),
                rc.forcedCompilation() ? ", -Xcomp: measures compiling" : rc.withinNoise() ? ", within noise" : String.format(Locale.ROOT, ", %+.0f%%", rc.timingChange() * 100));
          }
        }
      }
      if (r.warnings() > 0) {
        out.printf(Locale.ROOT, "%d warning(s), see the report's Diagnostics page.%n", r.warnings());
      }
      out.printf(Locale.ROOT, "Done in %.2f s%n", r.millis() / 1000.0);
    }
    if (!r.verifyErrors().isEmpty()) {
      err.println("error: the output failed verification (" + r.verifyErrors().size() + " method(s)):");
      r.verifyErrors().stream().limit(10).forEach(e -> err.println("  " + e));
      return 3;
    }
    return 0;
  }

  private static String bytes(long b) {
    return b < 1024 ? b + " B" : String.format(Locale.ROOT, "%.1f KB", b / 1024.0);
  }

  private static String change(long before, long after) {
    return before == 0 ? "n/a" : String.format(Locale.ROOT, "%+.1f%%", (after - before) * 100.0 / before);
  }

  /** Version from the build. */
  static final class VersionProvider implements CommandLine.IVersionProvider {
    @Override
    public String[] getVersion() {
      return new String[] {"ristretto " + Version.get(), "Java " + System.getProperty("java.version")};
    }
  }
}
