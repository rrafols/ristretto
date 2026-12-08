package io.github.rrafols.ristretto.analysis;

/**
 * Why an item is live.
 *
 * @param kind the kind of reason
 * @param from id of the item that caused this one to be live, or {@code null} for roots
 * @param detail free text (e.g. the keep rule)
 */
public record Reason(ReasonKind kind, String from, String detail) {
  public static Reason root(ReasonKind kind, String detail) {
    return new Reason(kind, null, detail);
  }

  public static Reason of(ReasonKind kind, String from) {
    return new Reason(kind, from, null);
  }
}
