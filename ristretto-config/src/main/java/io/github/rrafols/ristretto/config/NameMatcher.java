package io.github.rrafols.ristretto.config;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * ProGuard-style name filter: a comma separated list of patterns, each optionally negated with
 * {@code !}. The first matching pattern decides; if none matches the name is rejected, unless every
 * pattern is negated (then it is accepted).
 *
 * <p>Class name wildcards: {@code ?} one character except '.', {@code *} any part without '.',
 * {@code **} anything.
 */
public final class NameMatcher {
  public static final NameMatcher ANY = classNames("**");

  private record Entry(boolean negated, Pattern pattern) {}

  private final List<Entry> entries;
  private final String source;
  private final boolean allNegated;

  private NameMatcher(List<Entry> entries, String source) {
    this.entries = entries;
    this.source = source;
    this.allNegated = !entries.isEmpty() && entries.stream().allMatch(Entry::negated);
  }

  /** Filter over dotted class names. */
  public static NameMatcher classNames(String filter) {
    return parse(filter, true);
  }

  /** Filter over member or attribute names, where {@code *} matches anything. */
  public static NameMatcher simpleNames(String filter) {
    return parse(filter, false);
  }

  private static NameMatcher parse(String filter, boolean classNames) {
    List<Entry> entries = new ArrayList<>();
    for (String raw : filter.split(",")) {
      String p = raw.trim();
      if (p.isEmpty()) {
        continue;
      }
      boolean negated = p.startsWith("!");
      if (negated) {
        p = p.substring(1);
      }
      entries.add(new Entry(negated, Pattern.compile(toRegex(p, classNames))));
    }
    return new NameMatcher(entries, filter);
  }

  static String toRegex(String pattern, boolean classNames) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < pattern.length(); i++) {
      char c = pattern.charAt(i);
      if (c == '*') {
        if (!classNames) {
          sb.append(".*");
        } else if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '*') {
          sb.append(".*");
          i++;
          while (i + 1 < pattern.length() && pattern.charAt(i + 1) == '*') {
            i++;
          }
        } else {
          sb.append("[^.]*");
        }
      } else if (c == '?') {
        sb.append(classNames ? "[^.]" : ".");
      } else {
        sb.append(Pattern.quote(String.valueOf(c)));
      }
    }
    return sb.toString();
  }

  public boolean matches(String name) {
    for (Entry e : entries) {
      if (e.pattern.matcher(name).matches()) {
        return !e.negated;
      }
    }
    return allNegated;
  }

  public String source() {
    return source;
  }

  @Override
  public String toString() {
    return source;
  }
}
