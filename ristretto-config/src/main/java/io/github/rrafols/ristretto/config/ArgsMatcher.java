package io.github.rrafols.ristretto.config;

import java.util.List;

/** Matches method argument lists; {@code ...} matches any number of arguments of any type. */
public final class ArgsMatcher {
  public static final ArgsMatcher ANY = new ArgsMatcher(List.of("..."));

  private final List<String> source;
  private final List<TypeMatcher> matchers;

  public ArgsMatcher(List<String> args) {
    this.source = List.copyOf(args);
    this.matchers = args.stream().map(a -> a.equals("...") ? null : new TypeMatcher(a)).toList();
  }

  public boolean matches(List<String> javaTypeNames) {
    return match(0, javaTypeNames, 0);
  }

  private boolean match(int mi, List<String> args, int ai) {
    if (mi == matchers.size()) {
      return ai == args.size();
    }
    TypeMatcher m = matchers.get(mi);
    if (m == null) {
      for (int skip = ai; skip <= args.size(); skip++) {
        if (match(mi + 1, args, skip)) {
          return true;
        }
      }
      return false;
    }
    return ai < args.size() && m.matches(args.get(ai)) && match(mi + 1, args, ai + 1);
  }

  @Override
  public String toString() {
    return String.join(",", source);
  }
}
