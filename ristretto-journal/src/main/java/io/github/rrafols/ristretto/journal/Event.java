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
    java.util.List<String> evidence) {

  public Event {
    evidence = evidence == null ? java.util.List.of() : java.util.List.copyOf(evidence);
  }

  public Event(long seq, EventKind kind, String pass, int round, Target target, String summary,
      String detail, String reasonCode, int bytesSaved) {
    this(seq, kind, pass, round, target, summary, detail, reasonCode, bytesSaved, java.util.List.of());
  }
}
