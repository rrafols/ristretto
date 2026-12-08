package io.github.rrafols.ristretto.mangle;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates stack traces of an optimized program back to the original names and lines, with a
 * mapping file in ProGuard/R8 format (the one {@link MappingWriter} writes, or ProGuard's own).
 *
 * <p>Frames in inlined code expand into one frame per inlined method, innermost first. Lines it
 * cannot place stay as they are.
 */
public final class Retrace {
  private static final Pattern CLASS_LINE = Pattern.compile("^(\\S+) -> (\\S+):\\s*$");
  // [a:b:]type name(args)[:c[:d]] -> newName
  private static final Pattern METHOD_LINE = Pattern.compile(
      "^\\s+(?:(\\d+):(\\d+):)?(\\S+) (\\S+)\\(([^)]*)\\)(?::(\\d+)(?::(\\d+))?)? -> (\\S+)\\s*$");
  private static final Pattern FRAME = Pattern.compile(
      "^(\\s*at\\s+)(?:[^\\s/(]*/)*([\\w$.]+)\\.([\\w$<>]+)\\(([^:)]*)(?::(\\d+))?\\)(.*)$");
  private static final Pattern SOURCE_FILE = Pattern.compile(
      "^\\s*#\\s*\\{.*\"id\"\\s*:\\s*\"sourceFile\".*\"fileName\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\".*}\\s*$");
  // The exception's class on its own line: "Exception in thread "main" a.b: message", "Caused by: a.b".
  private static final Pattern EXCEPTION = Pattern.compile(
      "^(\\s*(?:Exception in thread \"[^\"]*\" |Caused by: |Suppressed: )?)([\\w$.]+)(:.*|\\s*)$");

  /** One method line of the mapping. */
  private record Entry(
      int outStart, int outEnd, String owner, String name, int origStart, int origEnd) {
    boolean hasRange() {
      return outStart >= 0;
    }

    boolean covers(int line) {
      return hasRange() && line >= outStart && line <= outEnd;
    }
  }

  /** Frames that stand for one output position: innermost first. */
  private record Group(List<Entry> frames) {}

  private record ClassMapping(String original, Map<String, List<Group>> methods) {}

  private final Map<String, ClassMapping> byNewName = new HashMap<>();
  private final Map<String, String> sourceFiles = new HashMap<>();

  private Retrace() {}

  public static Retrace read(Path mapping) throws IOException {
    try (Reader r = Files.newBufferedReader(mapping, StandardCharsets.UTF_8)) {
      return read(r);
    }
  }

  public static Retrace read(Reader mapping) throws IOException {
    Retrace rt = new Retrace();
    BufferedReader in = new BufferedReader(mapping);
    ClassMapping current = null;
    Group last = null;
    String line;
    while ((line = in.readLine()) != null) {
      if (line.isBlank()) {
        continue;
      }
      if (line.stripLeading().startsWith("#")) {
        Matcher sf = SOURCE_FILE.matcher(line);
        if (current != null && sf.matches()) {
          rt.sourceFiles.put(current.original(), sf.group(1).replaceAll("\\\\(.)", "$1"));
        }
        continue;
      }
      Matcher c = CLASS_LINE.matcher(line);
      if (!Character.isWhitespace(line.charAt(0)) && c.matches()) {
        current = new ClassMapping(c.group(1), new HashMap<>());
        rt.byNewName.put(c.group(2), current);
        last = null;
        continue;
      }
      Matcher m = METHOD_LINE.matcher(line);
      if (current == null || !m.matches()) {
        continue; // fields and anything unknown
      }
      int outStart = m.group(1) == null ? -1 : Integer.parseInt(m.group(1));
      int outEnd = m.group(2) == null ? -1 : Integer.parseInt(m.group(2));
      String qualified = m.group(4);
      int dot = qualified.lastIndexOf('.');
      String owner = dot < 0 ? current.original() : qualified.substring(0, dot);
      String name = dot < 0 ? qualified : qualified.substring(dot + 1);
      int origStart = m.group(6) == null ? -1 : Integer.parseInt(m.group(6));
      int origEnd = m.group(7) == null ? -1 : Integer.parseInt(m.group(7));
      Entry e = new Entry(outStart, outEnd, owner, name, origStart, origEnd);
      String newName = m.group(8);
      // An outer frame of an inlined position: same output range and name as the line before,
      // with a single original line.
      if (last != null && e.hasRange() && origEnd < 0 && last == lastOf(current, newName)
          && last.frames().get(0).outStart() == outStart && last.frames().get(0).outEnd() == outEnd) {
        last.frames().add(e);
        continue;
      }
      Group g = new Group(new ArrayList<>(List.of(e)));
      current.methods().computeIfAbsent(newName, k -> new ArrayList<>()).add(g);
      last = g;
    }
    return rt;
  }

  private static Group lastOf(ClassMapping c, String newName) {
    List<Group> groups = c.methods().get(newName);
    return groups == null || groups.isEmpty() ? null : groups.get(groups.size() - 1);
  }

  /** The original name of a class (dotted), or the name itself if the mapping does not know it. */
  public String originalClass(String className) {
    ClassMapping c = byNewName.get(className);
    return c == null ? className : c.original();
  }

  /** Retraces a whole stack trace (any text: lines that are not frames only get class names translated). */
  public String retrace(String trace) {
    StringBuilder out = new StringBuilder();
    for (String line : trace.split("\n", -1)) {
      if (!out.isEmpty()) {
        out.append('\n');
      }
      out.append(retraceLine(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line));
    }
    return out.toString();
  }

  /** Retraces one line; a frame in inlined code becomes several lines. */
  public String retraceLine(String line) {
    Matcher f = FRAME.matcher(line);
    if (!f.matches()) {
      return translateClassNames(line);
    }
    String prefix = f.group(1);
    String cls = f.group(2);
    String method = f.group(3);
    String file = f.group(4);
    int lineNo = f.group(5) == null ? -1 : Integer.parseInt(f.group(5));
    String suffix = f.group(6);
    ClassMapping c = byNewName.get(cls);
    if (c == null) {
      return line;
    }
    List<Group> groups = c.methods().getOrDefault(method, List.of());
    List<String> frames = new ArrayList<>();
    if (lineNo >= 0) {
      for (Group g : groups) {
        if (g.frames().get(0).covers(lineNo)) {
          for (int k = 0; k < g.frames().size(); k++) {
            Entry e = g.frames().get(k);
            int original = e.origStart() < 0 ? lineNo
                : k == 0 && e.origEnd() >= 0 ? e.origStart() + (lineNo - e.outStart())
                : e.origStart();
            frames.add(prefix + frame(e.owner(), e.name(), c.original(), file, original) + suffix);
          }
          return String.join("\n", frames);
        }
      }
    }
    // No range matched: the method by name, with all candidates when renamed overloads share it.
    Set<String> names = new LinkedHashSet<>();
    for (Group g : groups) {
      Entry outer = g.frames().get(g.frames().size() - 1);
      names.add(outer.name());
    }
    String name = names.isEmpty() ? method : String.join("|", names);
    return prefix + frame(c.original(), name, c.original(), file, lineNo) + suffix;
  }

  private String frame(String owner, String method, String frameClass, String file, int line) {
    String source = file;
    if (sourceFiles.containsKey(owner)) {
      source = sourceFiles.get(owner);
    } else if (!owner.equals(frameClass) || file.isEmpty() || file.equals("SourceFile")) {
      String simple = owner.substring(owner.lastIndexOf('.') + 1);
      int inner = simple.indexOf('$');
      source = (inner > 0 ? simple.substring(0, inner) : simple) + ".java";
    }
    if (file.equals("Unknown Source") || file.equals("Native Method")) {
      source = file;
    }
    return owner + "." + method + "(" + source + (line >= 0 && !source.equals("Native Method")
        && !source.equals("Unknown Source") ? ":" + line : "") + ")";
  }

  private String translateClassNames(String line) {
    Matcher m = EXCEPTION.matcher(line);
    if (!m.matches()) {
      return line;
    }
    ClassMapping c = byNewName.get(m.group(2));
    return c == null ? line : m.group(1) + c.original() + m.group(3);
  }
}
