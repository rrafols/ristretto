package io.github.rrafols.ristretto.testkit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Compiles Java sources in memory; used to build test fixtures from source code. */
public final class TestCompiler {
  private TestCompiler() {}

  /**
   * Compiles the given sources.
   *
   * @param sources file path (e.g. {@code com/example/Main.java}) to source text
   * @return internal class name to class file bytes
   */
  public static Map<String, byte[]> compile(Map<String, String> sources) {
    return compile(sources, List.of("--release", "21", "-g", "-parameters"));
  }

  public static Map<String, byte[]> compile(Map<String, String> sources, List<String> options) {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    if (compiler == null) {
      throw new IllegalStateException("No system Java compiler: run the tests on a JDK");
    }
    List<JavaFileObject> units = new ArrayList<>();
    sources.forEach((path, text) -> units.add(new Source(path, text)));
    Map<String, ByteArrayOutputStream> outputs = new TreeMap<>();
    StringWriter diagnostics = new StringWriter();
    try (StandardJavaFileManager std = compiler.getStandardFileManager(null, null, null)) {
      JavaFileManager fm =
          new ForwardingJavaFileManager<>(std) {
            @Override
            public JavaFileObject getJavaFileForOutput(
                Location location, String className, JavaFileObject.Kind kind, FileObject sibling) {
              String internal = className.replace('.', '/');
              return new SimpleJavaFileObject(
                  URI.create("mem:///" + internal + kind.extension), kind) {
                @Override
                public OutputStream openOutputStream() {
                  ByteArrayOutputStream out = new ByteArrayOutputStream();
                  outputs.put(internal, out);
                  return out;
                }
              };
            }
          };
      boolean ok = compiler.getTask(diagnostics, fm, null, options, null, units).call();
      if (!ok) {
        throw new IllegalArgumentException("Compilation failed:\n" + diagnostics);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    Map<String, byte[]> result = new TreeMap<>();
    outputs.forEach((name, out) -> result.put(name, out.toByteArray()));
    return result;
  }

  /** Compiles every {@code .java} file under a directory. */
  public static Map<String, byte[]> compileDirectory(Path dir) {
    Map<String, String> sources = new TreeMap<>();
    try (Stream<Path> files = Files.walk(dir)) {
      for (Path p : files.filter(f -> f.toString().endsWith(".java")).toList()) {
        sources.put(dir.relativize(p).toString().replace('\\', '/'), Files.readString(p));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return compile(sources);
  }

  private static final class Source extends SimpleJavaFileObject {
    private final String text;

    Source(String path, String text) {
      super(URI.create("string:///" + path), Kind.SOURCE);
      this.text = text;
    }

    @Override
    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
      return text;
    }
  }
}
