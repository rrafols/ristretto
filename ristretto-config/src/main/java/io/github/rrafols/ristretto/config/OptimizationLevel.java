package io.github.rrafols.ristretto.config;

/** What the optimizer favours. */
public enum OptimizationLevel {
  /** Smallest output: also strips line numbers and source file names. */
  SIZE,
  /** Default: optimize, but keep stack traces readable (line numbers + mapping file). */
  BALANCED,
  /** Favour runtime speed over size (more aggressive inlining in future passes). */
  SPEED
}
