package io.github.rrafols.ristretto.core;

import io.github.rrafols.ristretto.config.OptimizationLevel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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
}
