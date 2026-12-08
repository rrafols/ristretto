package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.journal.Ids;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedMethod;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;

/**
 * CPU samples per method, from a JFR recording ({@code .jfr}) or from collapsed stacks (async
 * profiler / FlameGraph format: {@code frame;frame;frame count}).
 */
public final class Profile {

  /** Samples where the method was on top of the stack (self) or anywhere in it (total). */
  public record Samples(long self, long total) {}

  private final Map<String, long[]> byMethod = new HashMap<>();
  private final Map<String, long[]> byName = new HashMap<>();
  private long totalSamples;
  private final String source;

  private Profile(String source) {
    this.source = source;
  }

  public static Profile load(Path path) throws IOException {
    Profile p = new Profile(path.getFileName().toString());
    if (path.toString().endsWith(".jfr")) {
      p.loadJfr(path);
    } else {
      p.loadCollapsed(path);
    }
    return p;
  }

  private void loadJfr(Path path) throws IOException {
    List<RecordedEvent> events = RecordingFile.readAllEvents(path);
    for (RecordedEvent e : events) {
      if (!e.getEventType().getName().equals("jdk.ExecutionSample")) {
        continue;
      }
      RecordedStackTrace stack = e.getStackTrace();
      if (stack == null || stack.getFrames().isEmpty()) {
        continue;
      }
      totalSamples++;
      Set<String> seen = new HashSet<>();
      boolean top = true;
      for (RecordedFrame f : stack.getFrames()) {
        RecordedMethod m = f.getMethod();
        if (m == null || m.getType() == null) {
          continue;
        }
        String owner = m.getType().getName().replace('.', '/');
        String id = Ids.method(owner, m.getName(), m.getDescriptor());
        if (seen.add(id)) {
          add(byMethod, id, top);
          add(byName, owner + "#" + m.getName(), top);
        }
        top = false;
      }
    }
  }

  private void loadCollapsed(Path path) throws IOException {
    for (String line : Files.readAllLines(path)) {
      int space = line.lastIndexOf(' ');
      if (space < 0) {
        continue;
      }
      long count;
      try {
        count = Long.parseLong(line.substring(space + 1).trim());
      } catch (NumberFormatException e) {
        continue;
      }
      String[] frames = line.substring(0, space).split(";");
      totalSamples += count;
      Set<String> seen = new HashSet<>();
      for (int i = frames.length - 1; i >= 0; i--) {
        String key = frameKey(frames[i]);
        if (key != null && seen.add(key)) {
          long[] s = byName.computeIfAbsent(key, k -> new long[2]);
          s[1] += count;
          if (i == frames.length - 1) {
            s[0] += count;
          }
        }
      }
    }
  }

  /** {@code com/foo/Bar.baz_[j]} or {@code com.foo.Bar.baz} to {@code com/foo/Bar#baz}. */
  private static String frameKey(String frame) {
    String f = frame.replaceAll("_\\[.\\]$", "").trim();
    int paren = f.indexOf('(');
    if (paren >= 0) {
      f = f.substring(0, paren);
    }
    int dot = f.lastIndexOf('.');
    if (dot <= 0) {
      return null;
    }
    return f.substring(0, dot).replace('.', '/') + "#" + f.substring(dot + 1);
  }

  private static void add(Map<String, long[]> map, String key, boolean top) {
    long[] s = map.computeIfAbsent(key, k -> new long[2]);
    s[1]++;
    if (top) {
      s[0]++;
    }
  }

  /** Samples for a method id; falls back to matching by class and name only. */
  public Samples lookup(String methodId) {
    long[] s = byMethod.get(methodId);
    if (s == null) {
      s = byName.get(Ids.owner(methodId) + "#" + Ids.memberName(methodId));
    }
    return s == null ? new Samples(0, 0) : new Samples(s[0], s[1]);
  }

  public long totalSamples() {
    return totalSamples;
  }

  public String source() {
    return source;
  }
}
