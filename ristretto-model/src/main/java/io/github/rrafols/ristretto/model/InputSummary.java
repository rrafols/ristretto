package io.github.rrafols.ristretto.model;

import java.nio.file.Path;

/** What was read from one input jar or directory. */
public record InputSummary(
    Path path, String origin, long fileSize, int classes, int resources, int duplicates) {}
