package com.example.textkit.internal;

import java.util.ArrayList;
import java.util.List;

/** Internal: renamed and optimized freely, because it is not part of the public API. */
public final class Tokenizer {
  private Tokenizer() {}

  public static List<String> words(String text) {
    List<String> out = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (isWordChar(c)) {
        current.append(c);
      } else {
        flush(current, out);
      }
    }
    flush(current, out);
    return out;
  }

  private static boolean isWordChar(char c) {
    return Character.isLetterOrDigit(c);
  }

  private static void flush(StringBuilder current, List<String> out) {
    if (current.length() > 0) {
      out.add(current.toString());
      current.setLength(0);
    }
  }

  /** Not used by the API: removed from the shrunk library. */
  public static List<String> sentences(String text) {
    return List.of(text.split("[.!?]\\s*"));
  }
}
