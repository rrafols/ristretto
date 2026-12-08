package io.github.rrafols.ristretto.model;

import java.io.Closeable;
import java.io.IOException;

/** Source of read-only library classes (JDK, dependencies that are not processed). */
public interface LibraryProvider extends Closeable {

  /** Returns the class file for an internal name, or {@code null} if this provider lacks it. */
  Found find(String internalName);

  /** A located class file and a short description of where it came from. */
  record Found(byte[] bytes, String origin) {}

  static LibraryProvider none() {
    return new LibraryProvider() {
      @Override
      public Found find(String internalName) {
        return null;
      }

      @Override
      public void close() {}
    };
  }

  @Override
  default void close() throws IOException {}
}
