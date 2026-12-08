package io.github.rrafols.ristretto.core;

import io.github.rrafols.ristretto.config.OptimizationLevel;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Options for one run. Values left {@code null} fall back to the configuration files. */
public final class RistrettoOptions {
  final List<Path> inputs = new ArrayList<>();
  final List<Path> libraries = new ArrayList<>();
  final List<Path> configFiles = new ArrayList<>();
  final List<String> inlineRules = new ArrayList<>();
  Path output;
  Path reportDir;
  Path mappingFile;
  Path profile;
  Path jdkHome;
  OptimizationLevel level = OptimizationLevel.BALANCED;
  Boolean shrink;
  Boolean optimize;
  Boolean obfuscate;
  Integer optimizationPasses;
  boolean verify = true;
  boolean allowAccessModification;
  boolean jit;
  String mainClass;
  final List<String> jitArgs = new ArrayList<>();
  final List<String> jitJvmArgs = new ArrayList<>();
  final List<Path> runtimes = new ArrayList<>();
  int jitRuns = 5;
  int jitAsm = 3;
  Duration jitTimeout = Duration.ofMinutes(2);
  Consumer<String> progress = s -> {};

  public static RistrettoOptions create() {
    return new RistrettoOptions();
  }

  public RistrettoOptions input(Path p) {
    inputs.add(p);
    return this;
  }

  public RistrettoOptions library(Path p) {
    libraries.add(p);
    return this;
  }

  public RistrettoOptions config(Path p) {
    configFiles.add(p);
    return this;
  }

  /** A rule in ProGuard syntax, e.g. {@code -keep class com.example.Main { *; }}. */
  public RistrettoOptions rule(String rule) {
    inlineRules.add(rule);
    return this;
  }

  public RistrettoOptions output(Path p) {
    output = p;
    return this;
  }

  public RistrettoOptions report(Path dir) {
    reportDir = dir;
    return this;
  }

  public RistrettoOptions mapping(Path p) {
    mappingFile = p;
    return this;
  }

  public RistrettoOptions profile(Path p) {
    profile = p;
    return this;
  }

  public RistrettoOptions jdkHome(Path p) {
    jdkHome = p;
    return this;
  }

  public RistrettoOptions level(OptimizationLevel l) {
    level = l;
    return this;
  }

  public RistrettoOptions shrink(boolean b) {
    shrink = b;
    return this;
  }

  public RistrettoOptions optimize(boolean b) {
    optimize = b;
    return this;
  }

  public RistrettoOptions obfuscate(boolean b) {
    obfuscate = b;
    return this;
  }

  public RistrettoOptions optimizationPasses(int n) {
    optimizationPasses = n;
    return this;
  }

  public RistrettoOptions verify(boolean b) {
    verify = b;
    return this;
  }

  /** Same as {@code -allowaccessmodification}: optimizations may widen member access. */
  public RistrettoOptions allowAccessModification(boolean b) {
    allowAccessModification = b;
    return this;
  }

  /**
   * Runs the original and the optimized program and compares what the JIT does with them
   * (wall-clock time, compilations, inlining, deoptimizations). Needs a main class.
   */
  public RistrettoOptions jit(boolean b) {
    jit = b;
    return this;
  }

  /** Main class of the workload, e.g. {@code com.example.Main} (default: the manifest's Main-Class). */
  public RistrettoOptions mainClass(String className) {
    mainClass = className;
    return this;
  }

  /** Program arguments for the workload. */
  public RistrettoOptions jitArgs(List<String> args) {
    jitArgs.addAll(args);
    return this;
  }

  /** JVM options for both versions, e.g. {@code -Xmx1g}. */
  public RistrettoOptions jitJvmArg(String arg) {
    jitJvmArgs.add(arg);
    return this;
  }

  /** A Java runtime (JDK home or java launcher) to run the workload on (repeatable). */
  public RistrettoOptions runtime(Path p) {
    runtimes.add(p);
    return this;
  }

  /** Timed runs of each version per runtime (default 5). */
  public RistrettoOptions jitRuns(int n) {
    jitRuns = n;
    return this;
  }

  /** How many of the busiest methods to print the machine code of under {@code --jit} (default 3; 0: none). */
  public RistrettoOptions jitAsm(int n) {
    jitAsm = n;
    return this;
  }

  public RistrettoOptions jitTimeout(Duration d) {
    jitTimeout = d;
    return this;
  }

  /** Receives progress messages for long steps (the runtime comparison). */
  public RistrettoOptions progress(Consumer<String> c) {
    progress = c;
    return this;
  }
}
