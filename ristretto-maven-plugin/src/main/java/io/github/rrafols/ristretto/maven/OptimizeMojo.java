package io.github.rrafols.ristretto.maven;

import io.github.rrafols.ristretto.config.ConfigException;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.core.Ristretto;
import io.github.rrafols.ristretto.core.RistrettoException;
import io.github.rrafols.ristretto.core.RistrettoOptions;
import io.github.rrafols.ristretto.core.RunResult;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.apache.maven.project.MavenProjectHelper;

/**
 * Shrinks, optimizes and obfuscates the project's jar, and writes the report.
 *
 * <p>The project's dependencies are library jars: Ristretto reads them to resolve the hierarchy but
 * neither changes nor copies them.
 */
@Mojo(
    name = "optimize",
    defaultPhase = LifecyclePhase.PACKAGE,
    requiresDependencyResolution = ResolutionScope.COMPILE_PLUS_RUNTIME,
    threadSafe = true)
public final class OptimizeMojo extends AbstractMojo {

  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  private MavenProject project;

  @Component private MavenProjectHelper projectHelper;

  /** Skips the goal. */
  @Parameter(property = "ristretto.skip", defaultValue = "false")
  private boolean skip;

  /** The jar to optimize. */
  @Parameter(
      property = "ristretto.inputJar",
      defaultValue = "${project.build.directory}/${project.build.finalName}.jar")
  private File inputJar;

  /** More jars to optimize together with the input, e.g. dependencies to merge into the output. */
  @Parameter private List<File> extraInputs = new ArrayList<>();

  /** Where to write the optimized jar. */
  @Parameter(
      property = "ristretto.outputJar",
      defaultValue = "${project.build.directory}/${project.build.finalName}-min.jar")
  private File outputJar;

  /** Configuration files in ProGuard syntax. Default: {@code ristretto.pro} in the project folder, if present. */
  @Parameter private List<File> configFiles = new ArrayList<>();

  /** Rules in ProGuard syntax, e.g. {@code -keep class com.example.Main { *; }}. */
  @Parameter private List<String> rules = new ArrayList<>();

  /** What to favour: {@code size}, {@code balanced} or {@code speed}. */
  @Parameter(property = "ristretto.level", defaultValue = "balanced")
  private String level;

  /** Turns shrinking on or off (default: from the configuration). */
  @Parameter(property = "ristretto.shrink")
  private Boolean shrink;

  /** Turns optimization on or off (default: from the configuration). */
  @Parameter(property = "ristretto.optimize")
  private Boolean optimize;

  /** Turns name mangling on or off (default: from the configuration). */
  @Parameter(property = "ristretto.obfuscate")
  private Boolean obfuscate;

  /** Number of optimization rounds (default: from the configuration or the level). */
  @Parameter(property = "ristretto.optimizationPasses")
  private Integer optimizationPasses;

  /** Optimizations may widen member access (same as {@code -allowaccessmodification}). */
  @Parameter(property = "ristretto.allowAccessModification", defaultValue = "false")
  private boolean allowAccessModification;

  /** Verifies the output's bytecode. */
  @Parameter(property = "ristretto.verify", defaultValue = "true")
  private boolean verify;

  /** Where to write the HTML report; empty for none. */
  @Parameter(property = "ristretto.reportDirectory", defaultValue = "${project.build.directory}/ristretto-report")
  private File reportDirectory;

  /** Where to write the name mapping (for retracing stack traces). */
  @Parameter(property = "ristretto.mappingFile", defaultValue = "${project.build.directory}/ristretto-mapping.txt")
  private File mappingFile;

  /** A JFR recording of the program, so the report and the inliner know which code is hot. */
  @Parameter(property = "ristretto.profile")
  private File profile;

  /** JDK whose class library the input is compiled against (default: the one running Maven). */
  @Parameter(property = "ristretto.jdkHome")
  private File jdkHome;

  /** Runs the original and the optimized program and compares what the JIT does with them. */
  @Parameter(property = "ristretto.jit", defaultValue = "false")
  private boolean jit;

  /** Main class of the workload (default: the manifest's Main-Class). */
  @Parameter(property = "ristretto.mainClass")
  private String mainClass;

  /** Program arguments for the workload. */
  @Parameter private List<String> jitArgs = new ArrayList<>();

  /** JVM options for both versions of the workload, e.g. {@code -Xmx1g}. */
  @Parameter private List<String> jitJvmArgs = new ArrayList<>();

  /** Java runtimes (JDK homes or java launchers) to run the workload on (default: the current one). */
  @Parameter private List<File> runtimes = new ArrayList<>();

  /** Timed runs of each version per runtime. */
  @Parameter(property = "ristretto.jitRuns", defaultValue = "5")
  private int jitRuns;

  /** How many of the busiest methods to print the machine code of (0: none). */
  @Parameter(property = "ristretto.jitAsm", defaultValue = "3")
  private int jitAsm;

  /** Attaches the optimized jar to the project, with {@link #classifier}, so it is installed and deployed. */
  @Parameter(property = "ristretto.attach", defaultValue = "false")
  private boolean attach;

  /** Classifier of the attached jar. */
  @Parameter(property = "ristretto.classifier", defaultValue = "min")
  private String classifier;

  /** Fails the build when the output does not pass verification. */
  @Parameter(property = "ristretto.failOnVerifyErrors", defaultValue = "true")
  private boolean failOnVerifyErrors;

  @Override
  public void execute() throws MojoExecutionException, MojoFailureException {
    if (skip) {
      getLog().info("Skipping Ristretto (ristretto.skip)");
      return;
    }
    if ("pom".equals(project.getPackaging())) {
      getLog().info("Skipping Ristretto: pom packaging");
      return;
    }
    if (inputJar == null || !inputJar.isFile()) {
      throw new MojoFailureException("No jar to optimize at " + inputJar
          + ". Run the goal after 'package', or set <inputJar>.");
    }
    RistrettoOptions options = options();
    RunResult r;
    try {
      r = Ristretto.run(options);
    } catch (RistrettoException | ConfigException e) {
      throw new MojoFailureException(e.getMessage(), e);
    } catch (IOException e) {
      throw new MojoExecutionException("Ristretto failed: " + e.getMessage(), e);
    }
    summary(r);
    if (!r.verifyErrors().isEmpty()) {
      r.verifyErrors().stream().limit(10).forEach(e -> getLog().error("  " + e));
      String message = "The output failed verification (" + r.verifyErrors().size() + " method(s))";
      if (failOnVerifyErrors) {
        throw new MojoFailureException(message);
      }
      getLog().warn(message);
    }
    if (attach) {
      projectHelper.attachArtifact(project, "jar", classifier, r.output().toFile());
    }
  }

  RistrettoOptions options() throws MojoFailureException {
    RistrettoOptions o = RistrettoOptions.create()
        .input(inputJar.toPath())
        .output(outputJar.toPath())
        .level(level(level))
        .verify(verify)
        .allowAccessModification(allowAccessModification)
        .progress(m -> getLog().info(m));
    extraInputs.forEach(f -> o.input(f.toPath()));
    for (Artifact a : project.getArtifacts()) {
      if (a.getFile() != null && a.getFile().getName().endsWith(".jar")) {
        o.library(a.getFile().toPath());
      }
    }
    List<File> configs = configFiles;
    File defaultConfig = new File(project.getBasedir(), "ristretto.pro");
    if (configs.isEmpty() && defaultConfig.isFile()) {
      configs = List.of(defaultConfig);
    }
    configs.forEach(f -> o.config(f.toPath()));
    rules.forEach(o::rule);
    if (reportDirectory != null && !reportDirectory.getPath().isBlank()) {
      o.report(reportDirectory.toPath());
    }
    if (mappingFile != null) {
      o.mapping(mappingFile.toPath());
    }
    if (profile != null) {
      o.profile(profile.toPath());
    }
    if (jdkHome != null) {
      o.jdkHome(jdkHome.toPath());
    }
    if (shrink != null) {
      o.shrink(shrink);
    }
    if (optimize != null) {
      o.optimize(optimize);
    }
    if (obfuscate != null) {
      o.obfuscate(obfuscate);
    }
    if (optimizationPasses != null) {
      o.optimizationPasses(optimizationPasses);
    }
    if (jit) {
      if (jitRuns < 1) {
        throw new MojoFailureException("jitRuns must be at least 1");
      }
      if (jitAsm < 0) {
        throw new MojoFailureException("jitAsm cannot be negative");
      }
      o.jit(true).jitRuns(jitRuns).jitAsm(jitAsm).jitArgs(jitArgs);
      jitJvmArgs.forEach(o::jitJvmArg);
      runtimes.forEach(f -> o.runtime(f.toPath()));
      if (mainClass != null) {
        o.mainClass(mainClass);
      }
    }
    return o;
  }

  static OptimizationLevel level(String name) throws MojoFailureException {
    try {
      return OptimizationLevel.valueOf(name.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new MojoFailureException("Unknown level '" + name + "': use size, balanced or speed");
    }
  }

  private void summary(RunResult r) {
    getLog().info(String.format(Locale.ROOT, "Classes %,d → %,d, methods %,d → %,d, fields %,d → %,d",
        r.classesBefore(), r.classesAfter(), r.methodsBefore(), r.methodsAfter(),
        r.fieldsBefore(), r.fieldsAfter()));
    getLog().info(String.format(Locale.ROOT, "Size %,d B → %,d B (%s)", r.bytesBefore(), r.bytesAfter(),
        r.bytesBefore() == 0 ? "n/a"
            : String.format(Locale.ROOT, "%+.1f%%", (r.bytesAfter() - r.bytesBefore()) * 100.0 / r.bytesBefore())));
    getLog().info("Output  " + r.output());
    if (r.reportIndex() != null) {
      getLog().info("Report  " + r.reportIndex().toAbsolutePath().toUri());
    }
    if (r.reportInput() != null && r.reportInput().runtime() != null) {
      for (var rc : r.reportInput().runtime().runtimes()) {
        if (rc.problem() != null) {
          getLog().warn("Runtime " + rc.runtime().version() + ": "
              + rc.problem().lines().findFirst().orElse(""));
        } else {
          getLog().info(String.format(Locale.ROOT, "Runtime %s: %d ms → %d ms%s", rc.runtime().version(),
              rc.original().timing().median(), rc.optimized().timing().median(),
              rc.forcedCompilation() ? ", -Xcomp: measures compiling" : rc.withinNoise() ? ", within noise"
                  : String.format(Locale.ROOT, ", %+.0f%%", rc.timingChange() * 100)));
        }
      }
    }
    if (r.warnings() > 0) {
      getLog().warn(r.warnings() + " warning(s), see the report's Diagnostics page");
    }
  }
}
