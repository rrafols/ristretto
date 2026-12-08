package io.github.rrafols.ristretto.mangle;

import io.github.rrafols.ristretto.opt.InlineFrames;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Result of renaming, keyed by <em>original</em> names: class internal name to new internal name,
 * and member id to new member name. Also records why some names were kept.
 */
public final class Mapping {
  private final Map<String, String> classes = new TreeMap<>();
  private final Map<String, String> members = new TreeMap<>();
  private final Map<String, String> keptReasons = new TreeMap<>();
  private final Map<String, MethodLines> lines = new TreeMap<>();
  private final Map<String, String> sourceFiles = new TreeMap<>();

  /**
   * Line numbers of a method that contains inlined code.
   *
   * @param firstLine first of the method's own lines, or -1 if it has none left
   * @param lastLine last of the method's own lines, or -1
   * @param inlined lines that stand for inlined code, with their frames (innermost first, the
   *     method itself last)
   */
  public record MethodLines(int firstLine, int lastLine, SortedMap<Integer, List<InlineFrames.Frame>> inlined) {}

  void putClass(String original, String renamed) {
    classes.put(original, renamed);
  }

  void putMember(String originalId, String newName) {
    members.put(originalId, newName);
  }

  void keptBecause(String originalId, String reason) {
    keptReasons.putIfAbsent(originalId, reason);
  }

  void putLines(String originalId, MethodLines l) {
    lines.put(originalId, l);
  }

  /** Methods (original ids) with inlined code and line numbers. */
  public Map<String, MethodLines> lines() {
    return Collections.unmodifiableMap(lines);
  }

  void putSourceFile(String originalClass, String sourceFile) {
    sourceFiles.put(originalClass, sourceFile);
  }

  /** Source file names (e.g. {@code Main.java}) by original class name, where the class has one. */
  public Map<String, String> sourceFiles() {
    return Collections.unmodifiableMap(sourceFiles);
  }

  public Map<String, String> classes() {
    return Collections.unmodifiableMap(classes);
  }

  public Map<String, String> members() {
    return Collections.unmodifiableMap(members);
  }

  /** Why a class/member/package kept its name (only for items that were eligible otherwise). */
  public Map<String, String> keptReasons() {
    return Collections.unmodifiableMap(keptReasons);
  }

  public String newClassName(String original) {
    return classes.getOrDefault(original, original);
  }

  public String newMemberName(String originalId) {
    return members.get(originalId);
  }

  public int renamedClassCount() {
    return (int) classes.entrySet().stream().filter(e -> !e.getKey().equals(e.getValue())).count();
  }

  public int renamedMemberCount() {
    return (int)
        members.entrySet().stream()
            .filter(e -> !io.github.rrafols.ristretto.journal.Ids.memberName(e.getKey()).equals(e.getValue()))
            .count();
  }
}
