package io.github.rrafols.ristretto.journal;

/** The kind of change (or non-change) an {@link Event} records. */
public enum EventKind {
  /** Something was removed from the program. */
  REMOVED("removed"),
  /** A call was replaced by the body of the callee. */
  INLINED("inlined"),
  /** Code was rewritten into something smaller or faster. */
  SIMPLIFIED("simplified"),
  /** Metadata (debug info, attributes) was stripped. */
  STRIPPED("stripped"),
  /** A class or member got a new name. */
  RENAMED("renamed"),
  /** A flag or modifier was changed (e.g. made final). */
  MODIFIED("modified"),
  /** An optimization was possible in principle but something prevented it. */
  BLOCKED("blocked"),
  /** Something was kept, and the reason is worth showing. */
  KEPT("kept"),
  /** A potential problem the user should look at. */
  WARNING("warning"),
  /** Informational. */
  NOTE("note");

  private final String label;

  EventKind(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
