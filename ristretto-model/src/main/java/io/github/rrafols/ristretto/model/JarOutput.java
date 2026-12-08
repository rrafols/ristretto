package io.github.rrafols.ristretto.model;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes the output jar (or directory). Output is byte-for-byte reproducible: entries are sorted,
 * the manifest comes first and timestamps are fixed.
 */
public final class JarOutput {
  private static final LocalDateTime FIXED_TIME = LocalDateTime.of(2000, 1, 1, 0, 0);
  private static final String MANIFEST = "META-INF/MANIFEST.MF";

  private JarOutput() {}

  /**
   * @param classes internal name to class bytes
   * @param resources non-class entries
   */
  public static void write(Path out, Map<String, byte[]> classes, Iterable<Resource> resources)
      throws IOException {
    Map<String, byte[]> entries = new TreeMap<>();
    for (Map.Entry<String, byte[]> e : classes.entrySet()) {
      entries.put(e.getKey() + ".class", e.getValue());
    }
    byte[] manifest = null;
    for (Resource r : resources) {
      if (r.path().equals(MANIFEST)) {
        manifest = cleanManifest(r.data());
      } else {
        entries.putIfAbsent(r.path(), r.data());
      }
    }
    if (out.getParent() != null) {
      Files.createDirectories(out.getParent());
    }
    if (isDirectoryTarget(out)) {
      writeDirectory(out, manifest, entries);
      return;
    }
    try (OutputStream file = Files.newOutputStream(out);
        ZipOutputStream zip = new ZipOutputStream(file)) {
      if (manifest != null) {
        zip.putNextEntry(entry("META-INF/"));
        zip.closeEntry();
        put(zip, MANIFEST, manifest);
      }
      for (Map.Entry<String, byte[]> e : entries.entrySet()) {
        put(zip, e.getKey(), e.getValue());
      }
    }
  }

  private static boolean isDirectoryTarget(Path out) {
    if (Files.isDirectory(out)) {
      return true;
    }
    String name = out.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
    return !(name.endsWith(".jar") || name.endsWith(".zip") || name.endsWith(".war"));
  }

  private static void writeDirectory(Path dir, byte[] manifest, Map<String, byte[]> entries)
      throws IOException {
    Files.createDirectories(dir);
    if (manifest != null) {
      Path m = dir.resolve(MANIFEST);
      Files.createDirectories(m.getParent());
      Files.write(m, manifest);
    }
    for (Map.Entry<String, byte[]> e : entries.entrySet()) {
      Path p = dir.resolve(e.getKey());
      Files.createDirectories(p.getParent());
      Files.write(p, e.getValue());
    }
  }

  private static ZipEntry entry(String name) {
    ZipEntry ze = new ZipEntry(name);
    ze.setTimeLocal(FIXED_TIME);
    return ze;
  }

  private static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
    zip.putNextEntry(entry(name));
    zip.write(data);
    zip.closeEntry();
  }

  /** Drops per-entry sections (digests of the original classes would be wrong now). */
  private static byte[] cleanManifest(byte[] data) throws IOException {
    Manifest manifest = new Manifest(new ByteArrayInputStream(data));
    manifest.getEntries().clear();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    manifest.write(out);
    return out.toByteArray();
  }
}
