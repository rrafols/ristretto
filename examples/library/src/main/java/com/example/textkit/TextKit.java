package com.example.textkit;

import com.example.textkit.internal.Normalizer;
import com.example.textkit.internal.Tokenizer;
import java.util.List;

/** Public API of a small text library. Everything outside this class is an implementation detail. */
public final class TextKit {
  private TextKit() {}

  /** "Hello, World!" → "hello-world". */
  public static String slugify(String text) {
    return String.join("-", Tokenizer.words(Normalizer.lowerAscii(text)));
  }

  /** Number of words. */
  public static int wordCount(String text) {
    return Tokenizer.words(text).size();
  }

  /** Words in order of appearance. */
  public static List<String> words(String text) {
    return Tokenizer.words(text);
  }
}
