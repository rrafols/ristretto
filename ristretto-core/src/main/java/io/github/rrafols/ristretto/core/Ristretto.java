package io.github.rrafols.ristretto.core;

import io.github.rrafols.ristretto.analysis.ImplicitKeeps;
import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.analysis.KeepRuleMatcher;
import io.github.rrafols.ristretto.analysis.MethodMetrics;
import io.github.rrafols.ristretto.analysis.Profile;
import io.github.rrafols.ristretto.config.AttributePolicy;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.config.ProGuardConfigParser;
import io.github.rrafols.ristretto.jit.JavaRuntime;
import io.github.rrafols.ristretto.jit.JitAnalysis;
import io.github.rrafols.ristretto.jit.JitException;
import io.github.rrafols.ristretto.jit.JitReport;
import io.github.rrafols.ristretto.jit.JitRunner;
import io.github.rrafols.ristretto.jit.MethodNames;
import io.github.rrafols.ristretto.jit.Workload;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.mangle.ManglePass;
import io.github.rrafols.ristretto.mangle.Mapping;
import io.github.rrafols.ristretto.mangle.MappingWriter;
import io.github.rrafols.ristretto.model.ClassBytes;
import io.github.rrafols.ristretto.report.ClassFileStats;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.CompositeLibrary;
import io.github.rrafols.ristretto.model.InputLoader;
import io.github.rrafols.ristretto.model.InputSummary;
import io.github.rrafols.ristretto.model.JarLibrary;
import io.github.rrafols.ristretto.model.JarOutput;
import io.github.rrafols.ristretto.model.JrtLibrary;
import io.github.rrafols.ristretto.model.LibraryProvider;
import io.github.rrafols.ristretto.opt.AssumeNoSideEffectsPass;
import io.github.rrafols.ristretto.opt.InlineMethodsPass;
import io.github.rrafols.ristretto.opt.InlineTrivialPass;
import io.github.rrafols.ristretto.opt.MakeFinalPass;
import io.github.rrafols.ristretto.opt.PassContext;
import io.github.rrafols.ristretto.opt.PassManager;
import io.github.rrafols.ristretto.opt.PeepholePass;
import io.github.rrafols.ristretto.opt.ReportBlockedPass;
import io.github.rrafols.ristretto.opt.ShrinkPass;
import io.github.rrafols.ristretto.opt.StripAttributesPass;
import io.github.rrafols.ristretto.opt.WriteOnlyFieldsPass;
import io.github.rrafols.ristretto.report.CodeDiff;
import io.github.rrafols.ristretto.report.HtmlReport;
import io.github.rrafols.ristretto.report.MethodText;
import io.github.rrafols.ristretto.report.ReportInput;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * The engine: load → keep rules → shrink → optimize (rounds) → strip → mangle → write → verify →
 * report.
 */
public final class Ristretto {
  private final RistrettoOptions o;
  private final Journal journal = new Journal();
  private long phaseStart;

  private Ristretto(RistrettoOptions options) {
    this.o = options;
  }

  public static RunResult run(RistrettoOptions options) throws IOException {
    return new Ristretto(options).execute();
  }

  /** Every program class as it would be written now, by original name. */
  private static Map<String, ClassFileStats> measure(ClassPool pool) {
    Map<String, ClassFileStats> sizes = new HashMap<>();
    for (ClassInfo c : pool.programClasses()) {
      try {
        sizes.put(c.originalName(), ClassFileStats.parse(ClassBytes.write(c, pool)));
      } catch (RuntimeException e) {
        // Not writable at this point (the final write reports it); leave it unmeasured.
      }
    }
    return sizes;
  }

  private void phase(String name) {
    long now = System.currentTimeMillis();
    journal.addPhase(name, now - phaseStart);
    phaseStart = now;
  }

  private RunResult execute() throws IOException {
    long start = System.currentTimeMillis();
    phaseStart = start;
    Configuration config = configuration();
    List<Path> inputs = new ArrayList<>(o.inputs);
    if (inputs.isEmpty()) {
      inputs.addAll(config.injars());
    }
    if (inputs.isEmpty()) {
      throw new RistrettoException("No input given: use --in <jar> (or -injars in a config file).");
    }
    Path output = o.output != null ? o.output : config.outjars().stream().findFirst().orElse(null);
    if (output == null) {
      throw new RistrettoException("No output given: use --out <jar> (or -outjars in a config file).");
    }
    for (Path in : inputs) {
      if (!Files.exists(in)) {
        throw new RistrettoException("Input not found: " + in);
      }
      if (in.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())) {
        throw new RistrettoException("The output must not overwrite the input: " + in);
      }
    }
    List<Path> libraries = new ArrayList<>(o.libraries);
    libraries.addAll(config.libraryjars());
    for (String note : config.notes()) {
      journal.event(EventKind.NOTE, "config", Target.PROGRAM).summary(note).reason("config.note").log();
    }

    List<LibraryProvider> providers = new ArrayList<>();
    providers.add(new JrtLibrary(o.jdkHome));
    for (Path lib : libraries) {
      if (!Files.exists(lib)) {
        throw new RistrettoException("Library not found: " + lib);
      }
      providers.add(new JarLibrary(lib));
    }
    try (CompositeLibrary library = new CompositeLibrary(providers)) {
      return process(config, inputs, output, libraries, library, start);
    }
  }

  private Configuration configuration() {
    Configuration config = new Configuration();
    for (Path p : o.configFiles) {
      if (!Files.exists(p)) {
        throw new RistrettoException("Configuration file not found: " + p);
      }
      ProGuardConfigParser.parse(p, config);
    }
    for (String rule : o.inlineRules) {
      ProGuardConfigParser.parse(rule, "--keep", Path.of("."), config);
    }
    if (o.shrink != null) {
      config.setShrink(o.shrink);
    }
    if (o.optimize != null) {
      config.setOptimize(o.optimize);
    }
    if (o.obfuscate != null) {
      config.setObfuscate(o.obfuscate);
    }
    if (o.allowAccessModification) {
      config.setAllowAccessModification(true);
    }
    return config;
  }

  private RunResult process(
      Configuration config,
      List<Path> inputs,
      Path output,
      List<Path> libraries,
      LibraryProvider library,
      long start)
      throws IOException {
    ClassPool pool = new ClassPool(library);
    InputLoader loader = new InputLoader(pool, journal);
    List<InputSummary> summaries = new ArrayList<>();
    for (Path in : inputs) {
      summaries.add(loader.load(in));
    }
    if (pool.programClassCount() == 0) {
      throw new RistrettoException("The input contains no classes.");
    }
    Map<String, ReportInput.OriginalClass> originals = new TreeMap<>();
    int methodsBefore = 0;
    int fieldsBefore = 0;
    for (ClassInfo c : pool.programClasses()) {
      originals.put(c.originalName(), new ReportInput.OriginalClass(c.origin(), c.originalBytes()));
      methodsBefore += c.node().methods.size();
      fieldsBefore += c.node().fields.size();
    }
    int classesBefore = pool.programClassCount();
    long bytesBefore = summaries.stream().mapToLong(InputSummary::fileSize).sum();
    phase("load");

    Map<String, MethodMetrics> metrics = MethodMetrics.compute(pool);
    Profile profile = o.profile == null ? null : Profile.load(o.profile);
    KeepInfo keep = new KeepInfo();
    new KeepRuleMatcher(pool).apply(config, keep);
    String mainClass = ImplicitKeeps.apply(pool, keep);
    if (keep.roots().isEmpty()) {
      throw new RistrettoException(
          "Nothing to keep: no keep rule matched and the input has no Main-Class in its manifest,"
              + " so everything would be removed. Add a rule, for example:\n"
              + "  -keep class com.example.Main { public static void main(java.lang.String[]); }\n"
              + "or, for a library:\n  -keep public class * { public protected *; }");
    }
    for (var e : keep.ruleMatches().entrySet()) {
      if (e.getValue().isEmpty()) {
        journal
            .event(EventKind.WARNING, "keep-rules", Target.PROGRAM)
            .summary("Rule matched nothing: " + e.getKey().text())
            .detail("Declared at " + e.getKey().origin() + ". Check for typos in class names.")
            .reason("rule.unused")
            .log();
      }
    }
    phase("analyze");

    OptimizationLevel level = o.level;
    AttributePolicy attributes = AttributePolicy.of(config, level);
    PassContext ctx = new PassContext(pool, config, keep, journal, level, attributes);
    // With a report, every class is measured after every pass run, so each pass gets an exact
    // byte count per class (the events' own figures are estimates).
    List<ReportInput.SizeStep> sizeSteps = new ArrayList<>();
    java.util.function.IntConsumer measure = run -> {
      if (o.reportDir != null) {
        sizeSteps.add(new ReportInput.SizeStep(run, measure(pool)));
      }
    };
    measure.accept(-1);
    PassManager passes = new PassManager(ctx, measure);
    ctx.setRound(0);
    passes.run(new ShrinkPass());
    int rounds = 0;
    if (config.optimize()) {
      int maxRounds =
          o.optimizationPasses != null
              ? o.optimizationPasses
              : config.optimizationPasses() != null
                  ? config.optimizationPasses()
                  : (level == OptimizationLevel.SIZE ? 4 : 3);
      for (int round = 1; round <= maxRounds; round++) {
        ctx.setRound(round);
        rounds = round;
        boolean changed = false;
        if (round == 1) {
          changed |= passes.run(new AssumeNoSideEffectsPass());
        }
        changed |= passes.run(new InlineTrivialPass());
        changed |= passes.run(new InlineMethodsPass());
        changed |= passes.run(new PeepholePass());
        changed |= passes.run(new WriteOnlyFieldsPass());
        changed |= passes.run(new ShrinkPass());
        if (!changed) {
          break;
        }
      }
    }
    Map<String, CodeDiff> diffs = codeDiffs(pool, originals);
    ctx.setRound(rounds + 1);
    if (config.optimize()) {
      passes.run(new ReportBlockedPass());
      passes.run(new MakeFinalPass());
    }
    passes.run(new StripAttributesPass());
    phase("optimize");
    ManglePass mangle = new ManglePass();
    passes.run(mangle);
    phase("mangle");

    Map<String, byte[]> outClasses = new TreeMap<>();
    Map<String, byte[]> finalClasses = new TreeMap<>();
    int methodsAfter = 0;
    int fieldsAfter = 0;
    for (ClassInfo c : pool.programClasses()) {
      byte[] bytes;
      try {
        bytes = ClassBytes.write(c, pool);
      } catch (RuntimeException e) {
        throw new RistrettoException(
            "Could not write " + JavaNames.className(c.originalName()) + ": " + e);
      }
      outClasses.put(c.name(), bytes);
      finalClasses.put(c.originalName(), bytes);
      methodsAfter += c.node().methods.size();
      fieldsAfter += c.node().fields.size();
    }
    JarOutput.write(output, outClasses, pool.resources());
    JitLimits.journal(journal, originals, finalClasses, mangle.mapping());
    phase("write");

    List<String> verifyErrors = List.of();
    if (o.verify) {
      verifyErrors = Verifier.verify(outClasses, output, libraries);
      for (String error : verifyErrors) {
        journal
            .event(EventKind.WARNING, "verify", Target.PROGRAM)
            .summary("Verification error")
            .detail(error)
            .reason("verify.error")
            .log();
      }
      phase("verify");
    }
    Path mappingFile = o.mappingFile;
    if (mappingFile != null) {
      MappingWriter.write(mangle.mapping(), mappingFile);
    }
    long bytesAfter = size(output);

    JitReport runtime = null;
    if (o.jit) {
      runtime = runtimeComparison(inputs, output, libraries, mainClass, originals, finalClasses, mangle.mapping());
      phase("runtime");
    }

    Map<String, String> settings = new LinkedHashMap<>();
    settings.put("Level", level.name().toLowerCase(Locale.ROOT));
    settings.put("Shrink", String.valueOf(config.shrink()));
    settings.put("Optimize", config.optimize() ? "true (" + rounds + " round" + (rounds == 1 ? "" : "s") + ")" : "false");
    settings.put("Obfuscate", String.valueOf(config.obfuscate()));
    settings.put("Access modification", config.allowAccessModification() ? "allowed" : "not allowed");
    settings.put("Attributes", attributes.describe());
    settings.put("Keep rules", String.valueOf(config.keepRules().size()));
    if (mainClass != null) {
      settings.put("Main class", JavaNames.className(mainClass));
    }
    if (profile != null) {
      settings.put("Profile", profile.source() + " (" + profile.totalSamples() + " samples)");
    }
    settings.put("Libraries", libraries.isEmpty() ? "JDK only" : "JDK + " + libraries.size() + " jar(s)");
    if (runtime != null) {
      settings.put("Runtime check", runtime.runtimes().size() + " runtime(s), "
          + o.jitRuns + " timed run(s) of each version"
          + (o.jitArgs.isEmpty() ? "" : ", arguments: " + String.join(" ", o.jitArgs)));
    }

    ReportInput input =
        new ReportInput(
            Version.get(),
            ZonedDateTime.now(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
            inputs.stream().map(Path::toString).toList(),
            output.toString(),
            level.name().toLowerCase(Locale.ROOT),
            settings,
            summaries,
            bytesBefore,
            bytesAfter,
            originals,
            finalClasses,
            diffs,
            journal,
            ctx.reachability(),
            keep,
            config,
            mangle.mapping(),
            metrics,
            profile,
            verifyErrors,
            runtime,
            sizeSteps);
    Path reportIndex = null;
    if (o.reportDir != null) {
      reportIndex = HtmlReport.write(input, o.reportDir);
    }
    int warnings = (int) journal.events().stream().filter(e -> e.kind() == EventKind.WARNING).count();
    return new RunResult(
        output,
        reportIndex,
        mappingFile,
        classesBefore,
        pool.programClassCount(),
        methodsBefore,
        methodsAfter,
        fieldsBefore,
        fieldsAfter,
        bytesBefore,
        bytesAfter,
        warnings,
        verifyErrors,
        System.currentTimeMillis() - start,
        input);
  }

  /**
   * Runs the workload on the original and the optimized program and records what the JIT does,
   * then journals the findings so they show up in Diagnostics and Advice.
   */
  private JitReport runtimeComparison(
      List<Path> inputs, Path output, List<Path> libraries, String manifestMain,
      Map<String, ReportInput.OriginalClass> originals, Map<String, byte[]> finalClasses,
      Mapping mapping) throws IOException {
    String main = o.mainClass != null ? o.mainClass.replace('.', '/') : manifestMain;
    if (main == null) {
      throw new RistrettoException("--jit needs a main class to run: the input has no Main-Class in"
          + " its manifest, so give one with --main com.example.Main.");
    }
    if (!finalClasses.containsKey(main)) {
      throw new RistrettoException("The main class " + JavaNames.className(main) + " is not in the"
          + " output. Keep it, e.g. with --keep 'class " + JavaNames.className(main)
          + " { public static void main(java.lang.String[]); }'.");
    }
    // Names in the optimized program, translated back to the original ones.
    Map<String, String> classes = new HashMap<>();
    Map<String, String> renamedClasses = new HashMap<>();
    for (String c : finalClasses.keySet()) {
      String renamed = mapping.newClassName(c);
      classes.put(renamed, c);
      renamedClasses.put(c, renamed);
    }
    SimpleRemapper remapper = new SimpleRemapper(renamedClasses);
    Map<String, String> methods = new HashMap<>();
    for (String c : finalClasses.keySet()) {
      ClassNode node = new ClassNode();
      new ClassReader(originals.get(c).bytes()).accept(node, ClassReader.SKIP_CODE);
      for (MethodNode m : node.methods) {
        String id = Ids.method(c, m.name, m.desc);
        String name = mapping.newMemberName(id);
        methods.put(Ids.method(renamedClasses.get(c), name == null ? m.name : name,
            remapper.mapMethodDesc(m.desc)), id);
      }
    }
    Set<String> inlinedCallees = new HashSet<>();
    Set<String> removed = new HashSet<>();
    for (Event e : journal.events()) {
      if (e.kind() == EventKind.INLINED && (e.reasonCode().equals("inline.callee")
          || (e.reasonCode().equals("inline.method") && e.summary().startsWith("Inlined at")))) {
        inlinedCallees.add(e.target().id());
      } else if (e.kind() == EventKind.REMOVED) {
        removed.add(e.target().id());
      }
    }
    List<Path> before = new ArrayList<>(inputs);
    before.addAll(libraries);
    List<Path> after = new ArrayList<>();
    after.add(output);
    after.addAll(libraries);
    List<JavaRuntime> runtimes = new ArrayList<>();
    Path workDir = o.reportDir != null
        ? o.reportDir.resolve("data").resolve("jit")
        : Files.createTempDirectory("ristretto-jit");
    try {
      if (o.runtimes.isEmpty()) {
        runtimes.add(JavaRuntime.current());
      }
      for (Path p : o.runtimes) {
        runtimes.add(JavaRuntime.detect(p));
      }
      JitReport report = JitRunner.run(runtimes,
          new Workload(o.jitArgs, o.jitJvmArgs, o.jitRuns, o.jitTimeout, o.jitAsm),
          JavaNames.className(main),
          new JitRunner.Side(before, JavaNames.className(main), MethodNames.identity(originals.keySet())),
          new JitRunner.Side(after, JavaNames.className(mapping.newClassName(main)),
              MethodNames.renamed(classes, methods)),
          new JitAnalysis.StaticFacts(inlinedCallees,
              id -> removed.contains(id) || !finalClasses.containsKey(Ids.owner(id))),
          workDir, o.progress);
      for (JitReport.RuntimeComparison rc : report.runtimes()) {
        if (rc.problem() != null) {
          journal.event(EventKind.WARNING, "runtime", Target.PROGRAM)
              .summary("Runtime comparison incomplete on " + rc.runtime().label())
              .detail(rc.problem()).reason("jit.problem").log();
        }
        for (JitReport.Finding f : rc.findings()) {
          boolean serious = f.severity().equals("high") || f.severity().equals("medium");
          journal.event(serious ? EventKind.WARNING : EventKind.NOTE, "runtime",
                  f.method() == null ? Target.PROGRAM : Target.ofId(f.method()))
              .summary(f.title())
              .detail(f.detail() + (report.runtimes().size() > 1 ? "\nOn " + rc.runtime().label() : ""))
              .reason(f.code()).log();
        }
      }
      return report;
    } catch (JitException e) {
      throw new RistrettoException("Runtime comparison failed: " + e.getMessage());
    }
  }

  /** Bytecode before/after for every method whose code changed (names not yet mangled). */
  private static Map<String, CodeDiff> codeDiffs(
      ClassPool pool, Map<String, ReportInput.OriginalClass> originals) {
    Map<String, CodeDiff> diffs = new HashMap<>();
    for (ClassInfo c : pool.programClasses()) {
      if (!c.isCodeModified()) {
        continue;
      }
      ClassNode original = new ClassNode();
      new ClassReader(originals.get(c.originalName()).bytes()).accept(original, 0);
      Map<String, MethodNode> byId = new HashMap<>();
      for (MethodNode m : original.methods) {
        byId.put(Ids.method(c.originalName(), m.name, m.desc), m);
      }
      for (MethodNode m : c.node().methods) {
        String id = c.originalId(m);
        MethodNode before = byId.get(id);
        if (before == null) {
          continue;
        }
        List<String> b = MethodText.of(before);
        List<String> a = MethodText.of(m);
        if (!a.equals(b)) {
          diffs.put(id, new CodeDiff(b, a));
        }
      }
    }
    return diffs;
  }

  private static long size(Path p) throws IOException {
    if (!Files.isDirectory(p)) {
      return Files.size(p);
    }
    try (Stream<Path> files = Files.walk(p)) {
      return files.filter(Files::isRegularFile).mapToLong(f -> f.toFile().length()).sum();
    }
  }

}
