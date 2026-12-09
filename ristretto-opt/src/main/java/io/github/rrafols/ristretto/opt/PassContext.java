package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.analysis.ReachabilityResult;
import io.github.rrafols.ristretto.config.AttributePolicy;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.config.OptimizationLevel;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.model.ClassPool;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Shared state handed to every pass. */
public final class PassContext {
  private final ClassPool pool;
  private final Configuration config;
  private final KeepInfo keep;
  private final Journal journal;
  private final OptimizationLevel level;
  private final AttributePolicy attributes;
  private final Set<String> removedClasses = new HashSet<>();
  private final Set<String> onceKeys = new HashSet<>();
  private final Map<String, Consumer<Journal>> deferred = new LinkedHashMap<>();
  private ReachabilityResult reachability;
  private int round;
  private final InlineFrames inlineFrames = new InlineFrames();

  public PassContext(
      ClassPool pool,
      Configuration config,
      KeepInfo keep,
      Journal journal,
      OptimizationLevel level,
      AttributePolicy attributes) {
    this.pool = pool;
    this.config = config;
    this.keep = keep;
    this.journal = journal;
    this.level = level;
    this.attributes = attributes;
  }

  /** Where inlined code came from (line numbers of inlined bodies). */
  public InlineFrames inlineFrames() {
    return inlineFrames;
  }

  public ClassPool pool() {
    return pool;
  }

  public Configuration config() {
    return config;
  }

  public KeepInfo keep() {
    return keep;
  }

  public Journal journal() {
    return journal;
  }

  public OptimizationLevel level() {
    return level;
  }

  public AttributePolicy attributes() {
    return attributes;
  }

  /** Program classes removed so far (current names). */
  public Set<String> removedClasses() {
    return removedClasses;
  }

  /** The most recent reachability result. */
  public ReachabilityResult reachability() {
    return reachability;
  }

  public void setReachability(ReachabilityResult reachability) {
    this.reachability = reachability;
  }

  public int round() {
    return round;
  }

  public void setRound(int round) {
    this.round = round;
    journal.setRound(round);
  }

  /** True if the item may be optimized (no keep rule forbids it). */
  public boolean isOptimizable(String id) {
    return !keep.has(id, KeepInfo.Flag.NO_OPTIMIZE);
  }

  /** Returns true the first time it is called with a given key; used to avoid repeated events. */
  public boolean once(String key) {
    return onceKeys.add(key);
  }

  /**
   * Records a finding to journal once optimization has converged, replacing any earlier one with
   * the same key. Used for "could not optimize" findings that a later round may resolve.
   */
  public void defer(String key, Consumer<Journal> emit) {
    deferred.put(key, emit);
  }

  /** Drops deferred findings whose key starts with the prefix. */
  public void clearDeferred(String keyPrefix) {
    deferred.keySet().removeIf(k -> k.startsWith(keyPrefix));
  }

  /** Journals the deferred findings; returns true if there were any. */
  public boolean flushDeferred() {
    boolean any = !deferred.isEmpty();
    deferred.values().forEach(e -> e.accept(journal));
    deferred.clear();
    return any;
  }
}
