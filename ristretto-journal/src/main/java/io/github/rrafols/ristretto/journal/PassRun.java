package io.github.rrafols.ristretto.journal;

/**
 * One execution of a pass. Events with {@code firstEvent <= index < endEvent} were recorded by it.
 */
public record PassRun(
    String pass,
    String title,
    int round,
    long nanos,
    int firstEvent,
    int endEvent,
    boolean changed) {

  public int eventCount() {
    return endEvent - firstEvent;
  }
}
