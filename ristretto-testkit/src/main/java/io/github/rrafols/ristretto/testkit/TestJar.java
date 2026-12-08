package io.github.rrafols.ristretto.testkit;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/** Builds jars for tests. */
public final class TestJar {
  private final Map<String, byte[]> entries = new TreeMap<>();
  private String mainClass;

  public static TestJar create() {
    return new TestJar();
  }

  public TestJar classes(Map<String, byte[]> classes) {
    classes.forEach((name, bytes) -> entries.put(name + ".class", bytes));
    return this;
  }

  public TestJar resource(String path, String text) {
    entries.put(path, text.getBytes(StandardCharsets.UTF_8));
    return this;
  }

  /** Main class, as a Java (dotted) name. */
  public TestJar mainClass(String mainClass) {
    this.mainClass = mainClass;
    return this;
  }

  public Path write(Path path) throws IOException {
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    if (mainClass != null) {
      manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
    }
    Files.createDirectories(path.toAbsolutePath().getParent());
    try (OutputStream out = Files.newOutputStream(path);
        JarOutputStream jar = new JarOutputStream(out, manifest)) {
      for (Map.Entry<String, byte[]> e : entries.entrySet()) {
        jar.putNextEntry(new JarEntry(e.getKey()));
        jar.write(e.getValue());
        jar.closeEntry();
      }
    }
    return path;
  }
}
