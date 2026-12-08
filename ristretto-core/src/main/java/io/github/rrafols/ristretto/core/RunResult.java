package io.github.rrafols.ristretto.core;

import io.github.rrafols.ristretto.report.ReportInput;
import java.nio.file.Path;
import java.util.List;

/**
 * Outcome of a run.
 *
 * @param reportIndex the report's index.html, or {@code null} if no report was written
 */
public record RunResult(
    Path output,
    Path reportIndex,
    Path mappingFile,
    int classesBefore,
    int classesAfter,
    int methodsBefore,
    int methodsAfter,
    int fieldsBefore,
    int fieldsAfter,
    long bytesBefore,
    long bytesAfter,
    int warnings,
    List<String> verifyErrors,
    long millis,
    ReportInput reportInput) {}
