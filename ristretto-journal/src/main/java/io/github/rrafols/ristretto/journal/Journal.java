package io.github.rrafols.ristretto.journal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Central, append-only log of everything Ristretto does. Every pass writes here, and the report is
 * built exclusively from it plus the before/after program. This is what makes the tool explainable.
 */
public final class Journal {
  private final List<Event> events = new ArrayList<>();
  private final List<PassRun> passRuns = new ArrayList<>();
  private final List<PhaseTiming> phases = new ArrayList<>();
  private int round;

  /** Starts a fluent event; call {@link Builder#log()} to record it. */
  public Builder event(EventKind kind, String pass, Target target) {
    return new Builder(kind, pass, target);
  }

  public synchronized Event record(
      EventKind kind,
      String pass,
      Target target,
      String summary,
      String detail,
      String reasonCode,
      int bytesSaved) {
    return record(kind, pass, target, summary, detail, reasonCode, bytesSaved, List.of());
  }

  public synchronized Event record(
      EventKind kind,
      String pass,
      Target target,
      String summary,
      String detail,
      String reasonCode,
      int bytesSaved,
      List<String> evidence) {
    Event e =
        new Event(
            events.size(),
            Objects.requireNonNull(kind),
            Objects.requireNonNull(pass),
            round,
            Objects.requireNonNull(target),
            Objects.requireNonNull(summary),
            detail == null ? "" : detail,
            reasonCode == null ? "" : reasonCode,
            bytesSaved,
            evidence);
    events.add(e);
    return e;
  }

  public synchronized void setRound(int round) {
    this.round = round;
  }

  public synchronized int round() {
    return round;
  }

  public synchronized int size() {
    return events.size();
  }

  public synchronized List<Event> events() {
    return Collections.unmodifiableList(new ArrayList<>(events));
  }

  public synchronized List<Event> events(int from, int to) {
    return List.copyOf(events.subList(from, to));
  }

  public synchronized void addPassRun(PassRun run) {
    passRuns.add(run);
  }

  public synchronized List<PassRun> passRuns() {
    return List.copyOf(passRuns);
  }

  public synchronized void addPhase(String phase, long millis) {
    phases.add(new PhaseTiming(phase, millis));
  }

  public synchronized List<PhaseTiming> phases() {
    return List.copyOf(phases);
  }

  /** Fluent builder for events. */
  public final class Builder {
    private final EventKind kind;
    private final String pass;
    private final Target target;
    private String summary = "";
    private String detail = "";
    private String reason = "";
    private int bytes;
    private final List<String> evidence = new ArrayList<>();

    private Builder(EventKind kind, String pass, Target target) {
      this.kind = kind;
      this.pass = pass;
      this.target = target;
    }

    public Builder summary(String summary) {
      this.summary = summary;
      return this;
    }

    public Builder detail(String detail) {
      this.detail = detail;
      return this;
    }

    public Builder reason(String reasonCode) {
      this.reason = reasonCode;
      return this;
    }

    /** One fact that made the change allowed; blank lines are ignored. */
    public Builder evidence(String fact) {
      if (fact != null && !fact.isBlank()) {
        evidence.add(fact);
      }
      return this;
    }

    public Builder evidence(java.util.Collection<String> facts) {
      facts.forEach(this::evidence);
      return this;
    }

    public Builder bytes(int bytesSaved) {
      this.bytes = bytesSaved;
      return this;
    }

    public Event log() {
      return record(kind, pass, target, summary, detail, reason, bytes, evidence);
    }
  }
}
