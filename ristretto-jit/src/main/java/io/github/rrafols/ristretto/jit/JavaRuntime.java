package io.github.rrafols.ristretto.jit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A Java runtime that can run the workload, described by its own system properties.
 *
 * @param home the runtime's home directory
 * @param executable its {@code java} launcher
 */
public record JavaRuntime(
    Path home,
    Path executable,
    String vendor,
    String version,
    String vmName,
    String vmVersion,
    String os,
    String arch) {

  /** Short description, e.g. {@code Eclipse Adoptium 21.0.5 · OpenJDK 64-Bit Server VM · aarch64}. */
  public String label() {
    return vendor + " " + version + " · " + vmName + " · " + os + "/" + arch;
  }

  /** The runtime running Ristretto. */
  public static JavaRuntime current() {
    return detect(Path.of(System.getProperty("java.home")));
  }

  /** Describes the runtime at {@code path}: a JDK or JRE home, or its {@code java} launcher. */
  public static JavaRuntime detect(Path path) {
    Path exe;
    Path home;
    if (Files.isRegularFile(path)) {
      exe = path;
      home = path.toAbsolutePath().getParent().getParent();
    } else {
      home = path;
      exe = path.resolve("bin").resolve(Processes.windows() ? "java.exe" : "java");
    }
    if (!Files.isExecutable(exe)) {
      throw new JitException("No java launcher found in " + path + " (looked for " + exe + ")");
    }
    Path dir;
    try {
      dir = Files.createTempDirectory("ristretto-runtime");
    } catch (IOException e) {
      throw new JitException("Could not create a temporary directory", e);
    }
    Processes.Result r = Processes.run(
        List.of(exe.toString(), "-XshowSettings:properties", "-version"),
        Duration.ofSeconds(60), dir, "settings");
    String text = r.stdoutText() + "\n" + r.stderrTail();
    if (r.exitCode() != 0) {
      throw new JitException("Could not start " + exe + ": " + text.strip());
    }
    Map<String, String> props = properties(text);
    return new JavaRuntime(home, exe,
        props.getOrDefault("java.vendor", "unknown vendor"),
        props.getOrDefault("java.version", "unknown version"),
        props.getOrDefault("java.vm.name", "unknown VM"),
        props.getOrDefault("java.vm.version", ""),
        props.getOrDefault("os.name", "unknown OS"),
        props.getOrDefault("os.arch", "unknown arch"));
  }

  /** Parses the {@code key = value} lines of {@code -XshowSettings:properties}. */
  static Map<String, String> properties(String text) {
    Map<String, String> props = new HashMap<>();
    for (String line : text.split("\\R")) {
      int eq = line.indexOf(" = ");
      if (line.startsWith("    ") && eq > 0) {
        props.putIfAbsent(line.substring(0, eq).strip(), line.substring(eq + 3).strip());
      }
    }
    return props;
  }
}
