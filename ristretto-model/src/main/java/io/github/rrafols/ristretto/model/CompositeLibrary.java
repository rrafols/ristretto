package io.github.rrafols.ristretto.model;

import java.io.IOException;
import java.util.List;

/** Looks classes up in several providers, in order. */
public final class CompositeLibrary implements LibraryProvider {
  private final List<LibraryProvider> providers;

  public CompositeLibrary(List<LibraryProvider> providers) {
    this.providers = List.copyOf(providers);
  }

  @Override
  public Found find(String internalName) {
    for (LibraryProvider p : providers) {
      Found found = p.find(internalName);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  @Override
  public void close() throws IOException {
    IOException failure = null;
    for (LibraryProvider p : providers) {
      try {
        p.close();
      } catch (IOException e) {
        failure = e;
      }
    }
    if (failure != null) {
      throw failure;
    }
  }
}
