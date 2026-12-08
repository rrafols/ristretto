package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.journal.Ids;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The outcome of a reachability analysis. */
public final class ReachabilityResult {

  /** One step of a "why is this kept" chain. */
  public record ChainLink(String id, Reason reason) {}

  private final Set<String> liveClasses;
  private final Set<String> liveMethods;
  private final Set<String> liveFields;
  private final Set<String> instantiated;
  private final Map<String, Reason> reasons;
  private final List<ReflectionSite> reflectionSites;

  ReachabilityResult(
      Set<String> liveClasses,
      Set<String> liveMethods,
      Set<String> liveFields,
      Set<String> instantiated,
      Map<String, Reason> reasons,
      List<ReflectionSite> reflectionSites) {
    this.liveClasses = Collections.unmodifiableSet(liveClasses);
    this.liveMethods = Collections.unmodifiableSet(liveMethods);
    this.liveFields = Collections.unmodifiableSet(liveFields);
    this.instantiated = Collections.unmodifiableSet(instantiated);
    this.reasons = Collections.unmodifiableMap(reasons);
    this.reflectionSites = List.copyOf(reflectionSites);
  }

  public Set<String> liveClasses() {
    return liveClasses;
  }

  public Set<String> liveMethods() {
    return liveMethods;
  }

  public Set<String> liveFields() {
    return liveFields;
  }

  public Set<String> instantiated() {
    return instantiated;
  }

  public Map<String, Reason> reasons() {
    return reasons;
  }

  public List<ReflectionSite> reflectionSites() {
    return reflectionSites;
  }

  public boolean isLive(String id) {
    if (Ids.isMethod(id)) {
      return liveMethods.contains(id);
    }
    if (Ids.isField(id)) {
      return liveFields.contains(id);
    }
    return liveClasses.contains(id);
  }

  /** The chain of reasons from {@code id} back to a root (keep rule, entry point...). */
  public List<ChainLink> whyChain(String id) {
    List<ChainLink> chain = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    String current = id;
    while (current != null && seen.add(current) && chain.size() < 64) {
      Reason r = reasons.get(current);
      chain.add(new ChainLink(current, r));
      if (r == null) {
        break;
      }
      current = r.from();
    }
    return chain;
  }
}
