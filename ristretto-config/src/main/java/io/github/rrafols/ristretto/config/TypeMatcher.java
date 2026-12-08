package io.github.rrafols.ristretto.config;

import java.util.regex.Pattern;

/**
 * Matches Java type names as written in keep rules: {@code int}, {@code java.lang.String[]},
 * {@code %} (any primitive), {@code ***} (any type), {@code **} (any class), {@code *} (class
 * without package).
 */
public final class TypeMatcher {
  private static final String PRIMITIVE = "(?:boolean|byte|char|short|int|long|float|double)";

  private final String source;
  private final Pattern pattern;

  public TypeMatcher(String source) {
    this.source = source;
    this.pattern = Pattern.compile(toRegex(source));
  }

  private static String toRegex(String p) {
    if (p.equals("***")) {
      return ".*";
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < p.length(); i++) {
      char c = p.charAt(i);
      if (c == '%') {
        sb.append(PRIMITIVE);
      } else if (c == '*') {
        if (p.startsWith("***", i)) {
          sb.append(".*");
          i += 2;
        } else if (p.startsWith("**", i)) {
          sb.append("[^\\[\\]]*");
          i++;
        } else {
          sb.append("[^.\\[\\]]*");
        }
      } else if (c == '?') {
        sb.append("[^.\\[\\]]");
      } else {
        sb.append(Pattern.quote(String.valueOf(c)));
      }
    }
    return sb.toString();
  }

  public boolean matches(String javaTypeName) {
    return pattern.matcher(javaTypeName).matches();
  }

  @Override
  public String toString() {
    return source;
  }
}
