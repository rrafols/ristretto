package io.github.rrafols.ristretto.report;

import io.github.rrafols.ristretto.report.Views.DiffLine;
import java.util.ArrayList;
import java.util.List;

/** Line-based diff (longest common subsequence). */
public final class LineDiff {
  private static final long MAX_CELLS = 4_000_000L;

  private LineDiff() {}

  public static List<DiffLine> diff(List<String> a, List<String> b) {
    int n = a.size();
    int m = b.size();
    List<DiffLine> out = new ArrayList<>();
    if ((long) n * m > MAX_CELLS) {
      a.forEach(l -> out.add(new DiffLine("del", "−", l)));
      b.forEach(l -> out.add(new DiffLine("add", "+", l)));
      return out;
    }
    int[][] lcs = new int[n + 1][m + 1];
    for (int i = n - 1; i >= 0; i--) {
      for (int j = m - 1; j >= 0; j--) {
        lcs[i][j] = a.get(i).equals(b.get(j)) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
      }
    }
    int i = 0;
    int j = 0;
    while (i < n && j < m) {
      if (a.get(i).equals(b.get(j))) {
        out.add(new DiffLine("same", " ", a.get(i)));
        i++;
        j++;
      } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
        out.add(new DiffLine("del", "−", a.get(i++)));
      } else {
        out.add(new DiffLine("add", "+", b.get(j++)));
      }
    }
    while (i < n) {
      out.add(new DiffLine("del", "−", a.get(i++)));
    }
    while (j < m) {
      out.add(new DiffLine("add", "+", b.get(j++)));
    }
    return out;
  }
}
