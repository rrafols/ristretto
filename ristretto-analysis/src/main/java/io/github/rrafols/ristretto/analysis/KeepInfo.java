package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.config.KeepRule;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Per-item constraints derived from keep rules, implicit rules (main class, services, JNI,
 * serialization...) and reflection detection.
 */
public final class KeepInfo {

  /** What a keep forbids. */
  public enum Flag {
    /** Must not be removed: a root of reachability. */
    NO_SHRINK,
    /** Must not be optimized (inlined, made final, signature changed...). */
    NO_OPTIMIZE,
    /** Must keep its name. */
    NO_OBFUSCATE
  }

  /** A member kept only if its class turns out to be live ({@code -keepclassmembers}). */
  public record Conditional(String memberId, Set<Flag> flags, Reason reason) {}

  private final Map<String, EnumSet<Flag>> flags = new HashMap<>();
  private final Map<String, List<Reason>> reasons = new HashMap<>();
  private final Map<String, List<Conditional>> conditional = new HashMap<>();
  private final Map<KeepRule, Set<String>> ruleMatches = new LinkedHashMap<>();

  public void add(String id, Set<Flag> newFlags, Reason reason) {
    if (newFlags.isEmpty()) {
      return;
    }
    flags.computeIfAbsent(id, k -> EnumSet.noneOf(Flag.class)).addAll(newFlags);
    List<Reason> list = reasons.computeIfAbsent(id, k -> new ArrayList<>());
    if (list.size() < 5 && !list.contains(reason)) {
      list.add(reason);
    }
  }

  public void pin(String id, Reason reason) {
    add(id, EnumSet.of(Flag.NO_OBFUSCATE, Flag.NO_OPTIMIZE), reason);
  }

  public void addConditional(String classId, Conditional c) {
    conditional.computeIfAbsent(classId, k -> new ArrayList<>()).add(c);
  }

  public List<Conditional> conditionalFor(String classId) {
    return conditional.getOrDefault(classId, List.of());
  }

  public boolean has(String id, Flag flag) {
    EnumSet<Flag> f = flags.get(id);
    return f != null && f.contains(flag);
  }

  /** True if any flag applies. */
  public boolean isKept(String id) {
    EnumSet<Flag> f = flags.get(id);
    return f != null && !f.isEmpty();
  }

  public Set<Flag> flags(String id) {
    EnumSet<Flag> f = flags.get(id);
    return f == null ? Set.of() : Set.copyOf(f);
  }

  public List<Reason> reasons(String id) {
    return reasons.getOrDefault(id, List.of());
  }

  /** Ids that must not be removed, sorted. */
  public Set<String> roots() {
    Set<String> roots = new TreeSet<>();
    flags.forEach(
        (id, f) -> {
          if (f.contains(Flag.NO_SHRINK)) {
            roots.add(id);
          }
        });
    return roots;
  }

  public void recordMatch(KeepRule rule, String id) {
    ruleMatches.computeIfAbsent(rule, k -> new TreeSet<>()).add(id);
  }

  public void recordRule(KeepRule rule) {
    ruleMatches.computeIfAbsent(rule, k -> new TreeSet<>());
  }

  /** Each rule and the ids it matched. */
  public Map<KeepRule, Set<String>> ruleMatches() {
    return ruleMatches;
  }
}
