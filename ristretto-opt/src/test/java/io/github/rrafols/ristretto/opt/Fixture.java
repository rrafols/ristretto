package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.analysis.ImplicitKeeps;
import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.analysis.KeepRuleMatcher;
import io.github.rrafols.ristretto.config.AttributePolicy;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.config.ProGuardConfigParser;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.model.ClassBytes;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.InputLoader;
import io.github.rrafols.ristretto.model.JrtLibrary;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Compiles a test program, loads it, applies keep rules and runs passes on it. The current state
 * of the pool can be loaded into a fresh class loader to check that behavior is preserved.
 */
public final class Fixture {
  public final ClassPool pool;
  public final Journal journal = new Journal();
  public final KeepInfo keep = new KeepInfo();
  public final PassContext ctx;
  private final PassManager passes;

  private Fixture(ClassPool pool, Configuration config, OptimizationLevel level) {
    this.pool = pool;
    this.ctx = new PassContext(pool, config, keep, journal, level, AttributePolicy.of(config, level));
    this.passes = new PassManager(ctx);
  }

  /**
   * @param rules ProGuard rules (a keep rule is needed unless everything should be removed)
   * @param pathsAndSources alternating file paths and sources
   */
  public static Fixture of(String rules, String... pathsAndSources) {
    return of(rules, OptimizationLevel.BALANCED, pathsAndSources);
  }

  public static Fixture of(String rules, OptimizationLevel level, String... pathsAndSources) {
    Map<String, String> sources = new LinkedHashMap<>();
    for (int i = 0; i < pathsAndSources.length; i += 2) {
      sources.put(pathsAndSources[i], pathsAndSources[i + 1]);
    }
    try {
      Path dir = Files.createTempDirectory("ristretto-opt");
      Path jar = TestJar.create().classes(TestCompiler.compile(sources)).write(dir.resolve("in.jar"));
      ClassPool pool = new ClassPool(new JrtLibrary(null));
      Fixture f = new Fixture(pool, ProGuardConfigParser.parse(rules), level);
      new InputLoader(pool, f.journal).load(jar);
      new KeepRuleMatcher(pool).apply(f.ctx.config(), f.keep);
      ImplicitKeeps.apply(pool, f.keep);
      f.ctx.setRound(1);
      return f;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Runs the passes in order; returns true if any changed something. */
  public boolean run(Pass... toRun) {
    boolean changed = false;
    for (Pass p : toRun) {
      changed |= passes.run(p);
    }
    return changed;
  }

  /** Journals deferred findings (blocked optimizations), as the pipeline does at the end. */
  public void flush() {
    passes.run(new ReportBlockedPass());
  }

  public MethodNode method(String cls, String name) {
    ClassInfo c = pool.programClass(cls);
    if (c == null) {
      return null;
    }
    return c.node().methods.stream().filter(m -> m.name.equals(name)).findFirst().orElse(null);
  }

  /** Opcodes of a method's real instructions. */
  public List<Integer> opcodes(String cls, String name) {
    return Arrays.stream(method(cls, name).instructions.toArray())
        .map(AbstractInsnNode::getOpcode)
        .filter(op -> op >= 0)
        .toList();
  }

  public List<Event> events(EventKind kind, String reasonPrefix) {
    return journal.events().stream()
        .filter(e -> e.kind() == kind && e.reasonCode().startsWith(reasonPrefix))
        .toList();
  }

  /** Loads the current program into a fresh class loader. */
  public ClassLoader load() {
    Map<String, byte[]> bytes = new HashMap<>();
    for (ClassInfo c : pool.programClasses()) {
      bytes.put(c.name().replace('/', '.'), ClassBytes.write(c, pool));
    }
    return new ClassLoader(ClassLoader.getPlatformClassLoader()) {
      @Override
      protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] b = bytes.get(name);
        if (b == null) {
          throw new ClassNotFoundException(name);
        }
        return defineClass(name, b, 0, b.length);
      }
    };
  }

  /** Calls a static method of the current program (dotted class name), unwrapping exceptions. */
  public Object call(String cls, String method, Object... args) throws Throwable {
    Class<?> c = Class.forName(cls, true, load());
    for (Method m : c.getDeclaredMethods()) {
      if (m.getName().equals(method) && m.getParameterCount() == args.length) {
        m.setAccessible(true);
        try {
          return m.invoke(null, args);
        } catch (InvocationTargetException e) {
          throw e.getCause();
        }
      }
    }
    throw new NoSuchMethodException(cls + "." + method);
  }
}
