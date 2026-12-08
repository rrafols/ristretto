package io.github.rrafols.ristretto.jit;

/** The workload could not be run or observed. */
public class JitException extends RuntimeException {
  public JitException(String message) {
    super(message);
  }

  public JitException(String message, Throwable cause) {
    super(message, cause);
  }
}
