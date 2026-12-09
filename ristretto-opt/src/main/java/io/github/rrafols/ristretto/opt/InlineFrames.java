package io.github.rrafols.ristretto.opt;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where inlined code came from, so stack traces can be retraced exactly.
 *
 * <p>Inlined code keeps line numbers of its own: each line of an inlined body gets a new line
 * number in the caller, above the caller's own lines, and this registry records the frames that line
 * stands for, innermost first: the callee's line, then the call site's line in the caller (with
 * further frames in between when the callee had inlined code itself). The mapping file writes them
 * as inline frames, as ProGuard and R8 do, so retrace tools expand one frame into several.
 *
 * <p>Methods are named by their original ids; no pass renames methods before mangling.
 */
public final class InlineFrames {
  /** A source position: a method (original id) and a line in its original source. */
  public record Frame(String methodId, int line) {}

  private final Map<String, Map<Integer, List<Frame>>> byMethod = new HashMap<>();

  /** The frames a line of a method stands for, innermost first (just the method itself for its own lines). */
  public List<Frame> frames(String methodId, int line) {
    List<Frame> f = byMethod.getOrDefault(methodId, Map.of()).get(line);
    return f != null ? f : List.of(new Frame(methodId, line));
  }

  /** Lines of a method that stand for inlined code, with their frames. */
  public Map<Integer, List<Frame>> of(String methodId) {
    return Collections.unmodifiableMap(byMethod.getOrDefault(methodId, Map.of()));
  }

  /** Whether a line of a method stands for inlined code. */
  public boolean isInlined(String methodId, int line) {
    return byMethod.getOrDefault(methodId, Map.of()).containsKey(line);
  }

  void put(String methodId, int line, List<Frame> frames) {
    byMethod.computeIfAbsent(methodId, k -> new TreeMap<>()).put(line, List.copyOf(frames));
  }

  public boolean isEmpty() {
    return byMethod.isEmpty();
  }
}
