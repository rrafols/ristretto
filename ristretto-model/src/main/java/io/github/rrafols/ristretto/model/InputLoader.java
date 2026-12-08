package io.github.rrafols.ristretto.model;

import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.journal.Target;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;

/** Reads program inputs (jars, zips, directories) into a {@link ClassPool}. */
public final class InputLoader {
  private static final String PASS = "load";

  private final ClassPool pool;
  private final Journal journal;
  private final Map<String, Resource> resources = new LinkedHashMap<>();
  private boolean warnedSignature;
  private boolean warnedMultiRelease;

  public InputLoader(ClassPool pool, Journal journal) {
    this.pool = pool;
    this.journal = journal;
    for (Resource r : pool.resources()) {
      resources.put(r.path(), r);
    }
  }

  public InputSummary load(Path input) throws IOException {
    String origin = input.getFileName().toString();
    int[] counts = new int[3];
    if (Files.isDirectory(input)) {
      try (Stream<Path> files = Files.walk(input)) {
        List<Path> sorted =
            files.filter(Files::isRegularFile).sorted(Comparator.naturalOrder()).toList();
        for (Path file : sorted) {
          String entry = input.relativize(file).toString().replace('\\', '/');
          accept(entry, Files.readAllBytes(file), origin, counts);
        }
      }
    } else {
      try (ZipFile zip = new ZipFile(input.toFile())) {
        List<ZipEntry> entries = new ArrayList<>();
        for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
          entries.add(e.nextElement());
        }
        for (ZipEntry ze : entries) {
          if (ze.isDirectory()) {
            continue;
          }
          try (InputStream in = zip.getInputStream(ze)) {
            accept(ze.getName(), in.readAllBytes(), origin, counts);
          }
        }
      }
    }
    pool.setResources(new ArrayList<>(resources.values()));
    long size = Files.isDirectory(input) ? directorySize(input) : Files.size(input);
    return new InputSummary(input, origin, size, counts[0], counts[1], counts[2]);
  }

  private static long directorySize(Path dir) throws IOException {
    try (Stream<Path> files = Files.walk(dir)) {
      return files
          .filter(Files::isRegularFile)
          .mapToLong(
              p -> {
                try {
                  return Files.size(p);
                } catch (IOException e) {
                  return 0;
                }
              })
          .sum();
    }
  }

  private void accept(String entry, byte[] data, String origin, int[] counts) {
    String upper = entry.toUpperCase(Locale.ROOT);
    if (isSignatureFile(upper)) {
      if (!warnedSignature) {
        warnedSignature = true;
        journal
            .event(EventKind.WARNING, PASS, Target.ofResource(entry))
            .summary("Signed jar: signature files removed")
            .detail(
                "Input " + origin + " is signed. Optimized classes cannot keep the original"
                    + " signature, so signature files are dropped; re-sign the output if needed.")
            .reason("input.signed")
            .log();
      }
      return;
    }
    if (entry.endsWith(".class")
        && !entry.startsWith("META-INF/versions/")
        && !entry.endsWith("module-info.class")) {
      RClassNode node = new RClassNode();
      new ClassReader(data).accept(node, 0);
      ClassInfo info = new ClassInfo(node, false, node.name, origin, data);
      if (pool.addProgramClass(info)) {
        counts[0]++;
      } else {
        counts[2]++;
        journal
            .event(EventKind.WARNING, PASS, Target.ofClass(node.name))
            .summary("Duplicate class ignored")
            .detail("Class also found in " + origin + "; the first definition is used.")
            .reason("input.duplicate-class")
            .log();
      }
      return;
    }
    if (entry.startsWith("META-INF/versions/") && !warnedMultiRelease) {
      warnedMultiRelease = true;
      journal
          .event(EventKind.WARNING, PASS, Target.ofResource(entry))
          .summary("Multi-release classes copied without processing")
          .detail(
              "Input " + origin + " contains version-specific classes under META-INF/versions."
                  + " They are copied verbatim and may break if the classes they use are renamed"
                  + " or removed.")
          .reason("input.multi-release")
          .log();
    }
    Resource existing = resources.get(entry);
    if (existing == null) {
      resources.put(entry, new Resource(entry, data, origin));
      counts[1]++;
    } else if (entry.startsWith("META-INF/services/")) {
      String merged =
          new String(existing.data(), StandardCharsets.UTF_8).stripTrailing()
              + "\n"
              + new String(data, StandardCharsets.UTF_8);
      resources.put(
          entry, new Resource(entry, merged.getBytes(StandardCharsets.UTF_8), existing.origin()));
    }
  }

  private static boolean isSignatureFile(String upper) {
    if (!upper.startsWith("META-INF/") || upper.indexOf('/', 9) >= 0) {
      return false;
    }
    return upper.endsWith(".SF")
        || upper.endsWith(".RSA")
        || upper.endsWith(".DSA")
        || upper.endsWith(".EC")
        || upper.startsWith("META-INF/SIG-");
  }
}
