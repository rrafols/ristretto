package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.config.AttributePolicy;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.config.ProGuardConfigParser;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.InputLoader;
import io.github.rrafols.ristretto.model.JrtLibrary;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A compiled test program loaded into a pool, with keep rules applied. */
final class Program {
  final ClassPool pool;
  final Configuration config;
  final KeepInfo keep = new KeepInfo();
  final Journal journal = new Journal();

  private Program(ClassPool pool, Configuration config) {
    this.pool = pool;
    this.config = config;
  }

  static Builder sources() {
    return new Builder();
  }

  ReachabilityResult reachability() {
    return Reachability.compute(
        pool,
        keep,
        new Reachability.Options(
            AttributePolicy.of(config, OptimizationLevel.BALANCED), config, journal, "test", true));
  }

  List<Event> events(String reasonCode) {
    return journal.events().stream().filter(e -> e.reasonCode().equals(reasonCode)).toList();
  }

  static final class Builder {
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Map<String, String> resources = new LinkedHashMap<>();
    private String rules = "";
    private String mainClass;

    Builder add(String path, String source) {
      sources.put(path, source);
      return this;
    }

    Builder resource(String path, String text) {
      resources.put(path, text);
      return this;
    }

    Builder rules(String rules) {
      this.rules = rules;
      return this;
    }

    Builder mainClass(String mainClass) {
      this.mainClass = mainClass;
      return this;
    }

    Program load() {
      try {
        Path dir = Files.createTempDirectory("ristretto-analysis");
        TestJar jar = TestJar.create().classes(TestCompiler.compile(sources)).mainClass(mainClass);
        resources.forEach(jar::resource);
        Path file = jar.write(dir.resolve("in.jar"));
        ClassPool pool = new ClassPool(new JrtLibrary(null));
        Program p = new Program(pool, ProGuardConfigParser.parse(rules));
        new InputLoader(pool, p.journal).load(file);
        new KeepRuleMatcher(pool).apply(p.config, p.keep);
        ImplicitKeeps.apply(pool, p.keep);
        return p;
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}
