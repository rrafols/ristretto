package com.example.textkit.internal;

import java.util.Locale;

/** Internal: lower-cases text and strips accents. */
public final class Normalizer {
  private Normalizer() {}

  public static String lowerAscii(String text) {
    String decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD);
    return decomposed.replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
  }
}
