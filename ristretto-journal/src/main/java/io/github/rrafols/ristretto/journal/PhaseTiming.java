package io.github.rrafols.ristretto.journal;

/** Wall time of a top level phase (load, analyze, optimize, write, report...). */
public record PhaseTiming(String phase, long millis) {}
