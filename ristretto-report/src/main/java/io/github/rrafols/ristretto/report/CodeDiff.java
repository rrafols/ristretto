package io.github.rrafols.ristretto.report;

import java.util.List;

/** Bytecode of a method before and after optimization (before renaming, for readability). */
public record CodeDiff(List<String> before, List<String> after) {}
