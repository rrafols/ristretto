package io.github.rrafols.ristretto.model;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JDK classes read from the {@code jrt:/} file system, either of the running JDK or of another
 * installation given by its home directory.
 */
public final class JrtLibrary implements LibraryProvider {
  private final FileSystem fs;
  private final boolean ownsFileSystem;
  private final Map<String, List<String>> packageToModules = new HashMap<>();

  public JrtLibrary(Path jdkHome) throws IOException {
    if (jdkHome == null) {
      fs = FileSystems.getFileSystem(URI.create("jrt:/"));
      ownsFileSystem = false;
    } else {
      fs = FileSystems.newFileSystem(URI.create("jrt:/"), Map.of("java.home", jdkHome.toString()));
      ownsFileSystem = true;
    }
    try (DirectoryStream<Path> packages = Files.newDirectoryStream(fs.getPath("/packages"))) {
      for (Path pkg : packages) {
        List<String> modules = new ArrayList<>();
        try (DirectoryStream<Path> mods = Files.newDirectoryStream(pkg)) {
          for (Path mod : mods) {
            modules.add(stripSlash(mod.getFileName().toString()));
          }
        }
        packageToModules.put(stripSlash(pkg.getFileName().toString()).replace('.', '/'), modules);
      }
    }
  }

  private static String stripSlash(String s) {
    return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
  }

  @Override
  public Found find(String internalName) {
    int slash = internalName.lastIndexOf('/');
    String pkg = slash < 0 ? "" : internalName.substring(0, slash);
    List<String> modules = packageToModules.get(pkg);
    if (modules == null) {
      return null;
    }
    for (String module : modules) {
      Path file = fs.getPath("/modules", module, internalName + ".class");
      if (Files.exists(file)) {
        try {
          return new Found(Files.readAllBytes(file), "jdk:" + module);
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
    }
    return null;
  }

  @Override
  public void close() throws IOException {
    if (ownsFileSystem) {
      fs.close();
    }
  }
}
