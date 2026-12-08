package io.github.rrafols.ristretto.core;

/** A problem the user can fix (bad input, missing entry points...). */
public final class RistrettoException extends RuntimeException {
  public RistrettoException(String message) {
    super(message);
  }
}
