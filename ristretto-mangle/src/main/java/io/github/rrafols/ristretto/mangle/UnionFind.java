package io.github.rrafols.ristretto.mangle;

import java.util.HashMap;
import java.util.Map;

/** Disjoint sets over strings; the representative is the smallest member (deterministic). */
final class UnionFind {
  private final Map<String, String> parent = new HashMap<>();

  String find(String x) {
    String p = parent.get(x);
    if (p == null) {
      parent.put(x, x);
      return x;
    }
    if (p.equals(x)) {
      return x;
    }
    String root = find(p);
    parent.put(x, root);
    return root;
  }

  void union(String a, String b) {
    String ra = find(a);
    String rb = find(b);
    if (ra.equals(rb)) {
      return;
    }
    if (ra.compareTo(rb) < 0) {
      parent.put(rb, ra);
    } else {
      parent.put(ra, rb);
    }
  }
}
