package io.github.rrafols.ristretto.jit;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs a command with its output in files, so large outputs cannot block the process. */
final class Processes {
  private Processes() {}

  /** Outcome of one process; {@code millis} is the wall-clock time from start to exit. */
  record Result(int exitCode, boolean timedOut, long millis, Path stdout, Path stderr) {
    String stdoutText() {
      return read(stdout);
    }

    String stderrTail() {
      String s = read(stderr);
      return s.length() > 4000 ? "…" + s.substring(s.length() - 4000) : s;
    }

    private static String read(Path p) {
      try {
        return Files.readString(p, StandardCharsets.UTF_8);
      } catch (IOException e) {
        return "";
      }
    }
  }

  static Result run(List<String> command, Duration timeout, Path dir, String name) {
    try {
      Files.createDirectories(dir);
      Path out = dir.resolve(name + ".out");
      Path err = dir.resolve(name + ".err");
      ProcessBuilder pb = new ProcessBuilder(command)
          .redirectOutput(out.toFile())
          .redirectError(err.toFile());
      long start = System.nanoTime();
      Process p = pb.start();
      p.getOutputStream().close(); // no input
      boolean done = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
      long millis = (System.nanoTime() - start) / 1_000_000;
      if (!done) {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
        p.waitFor(10, TimeUnit.SECONDS);
        return new Result(-1, true, millis, out, err);
      }
      return new Result(p.exitValue(), false, millis, out, err);
    } catch (IOException e) {
      throw new JitException("Could not run " + command.get(0) + ": " + e.getMessage(), e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new JitException("Interrupted while running " + command.get(0), e);
    }
  }

  static boolean windows() {
    return File.separatorChar == '\\';
  }
}
