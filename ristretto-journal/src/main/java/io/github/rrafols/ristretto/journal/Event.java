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
    int bytesSaved) {}
