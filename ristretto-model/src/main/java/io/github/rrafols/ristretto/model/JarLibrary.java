package io.github.rrafols.ristretto.model;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Library classes from a jar file or a directory of class files. */
public final class JarLibrary implements LibraryProvider {
  private final Path path;
  private final ZipFile zip;
  private final String origin;

  public JarLibrary(Path path) throws IOException {
    this.path = path;
    this.zip = Files.isDirectory(path) ? null : new ZipFile(path.toFile());
    this.origin = path.getFileName().toString();
  }

  @Override
  public Found find(String internalName) {
    String entry = internalName + ".class";
    try {
      if (zip == null) {
        Path file = path.resolve(entry);
        return Files.isRegularFile(file) ? new Found(Files.readAllBytes(file), origin) : null;
      }
      ZipEntry ze = zip.getEntry(entry);
      if (ze == null) {
        return null;
      }
      try (InputStream in = zip.getInputStream(ze)) {
        return new Found(in.readAllBytes(), origin);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void close() throws IOException {
    if (zip != null) {
      zip.close();
    }
  }
}
