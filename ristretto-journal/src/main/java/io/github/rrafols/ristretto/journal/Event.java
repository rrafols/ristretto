package io.github.rrafols.ristretto.journal;

/**
 * One thing that happened (or could not happen) during a run.
 *
 * @param seq global sequence number, gives a stable order
 * @param kind what happened
 * @param pass id of the pass that recorded it
 * @param round optimization round (0 = initial shrink, 1.. = optimization rounds)
 * @param target what it happened to, in original names
 * @param summary one line for humans
 * @param detail optional longer explanation (may be empty)
 * @param reasonCode machine readable code used to group events and derive advice, e.g. {@code
 *     inline.field-not-accessible}
 * @param bytesSaved estimated bytes saved (0 when unknown or not applicable)
 * @param evidence the facts that made the change allowed, one per line (may be empty), e.g.
 *     "the only implementation among the 2 classes that can receive the call"
 */
public record Event(
    long seq,
    EventKind kind,
    String pass,
    int round,
    Target target,
    String summary,
    String detail,
    String reasonCode,
    int bytesSaved,
    java.util.List<String> evidence,
    java.util.List<Rewrite> rewrites) {

  /**
   * Code before and after a change at one place, e.g. {@code invokevirtual Order.id()} →
   * {@code getfield Order.id}.
   *
   * @param count how many places had this same rewrite
   */
  public record Rewrite(String before, String after, int count) {}

  public Event {
    evidence = evidence == null ? java.util.List.of() : java.util.List.copyOf(evidence);
    rewrites = rewrites == null ? java.util.List.of() : java.util.List.copyOf(rewrites);
  }

  public Event(long seq, EventKind kind, String pass, int round, Target target, String summary,
      String detail, String reasonCode, int bytesSaved, java.util.List<String> evidence) {
    this(seq, kind, pass, round, target, summary, detail, reasonCode, bytesSaved, evidence, java.util.List.of());
  }

  public Event(long seq, EventKind kind, String pass, int round, Target target, String summary,
      String detail, String reasonCode, int bytesSaved) {
    this(seq, kind, pass, round, target, summary, detail, reasonCode, bytesSaved, java.util.List.of());
  }
}
