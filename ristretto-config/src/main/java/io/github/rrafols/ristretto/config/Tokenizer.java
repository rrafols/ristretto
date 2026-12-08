package io.github.rrafols.ristretto.config;

import java.util.ArrayList;
import java.util.List;

/** Splits ProGuard-style configuration text into tokens. */
final class Tokenizer {
  private static final String PUNCTUATION = "{};(),@";

  record Token(String text, int line, boolean quoted) {
    boolean is(String s) {
      return !quoted && text.equals(s);
    }

    boolean isDirective() {
      return !quoted && text.startsWith("-") && text.length() > 1;
    }
  }

  private Tokenizer() {}

  static List<Token> tokenize(String src) {
    List<Token> tokens = new ArrayList<>();
    int line = 1;
    int i = 0;
    int n = src.length();
    while (i < n) {
      char c = src.charAt(i);
      if (c == '\n') {
        line++;
        i++;
      } else if (Character.isWhitespace(c)) {
        i++;
      } else if (c == '#') {
        while (i < n && src.charAt(i) != '\n') {
          i++;
        }
      } else if (c == '\'' || c == '"') {
        int end = src.indexOf(c, i + 1);
        if (end < 0) {
          throw new ConfigException("Unterminated quote at line " + line);
        }
        tokens.add(new Token(src.substring(i + 1, end), line, true));
        i = end + 1;
      } else if (PUNCTUATION.indexOf(c) >= 0) {
        tokens.add(new Token(String.valueOf(c), line, false));
        i++;
      } else {
        int start = i;
        while (i < n) {
          char d = src.charAt(i);
          if (Character.isWhitespace(d) || PUNCTUATION.indexOf(d) >= 0 || d == '#') {
            break;
          }
          i++;
        }
        tokens.add(new Token(src.substring(start, i), line, false));
      }
    }
    return tokens;
  }
}
