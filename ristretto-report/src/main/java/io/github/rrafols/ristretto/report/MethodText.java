package io.github.rrafols.ristretto.report;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

/** Renders a method's bytecode as text lines (javap-like, via ASM's Textifier). */
public final class MethodText {
  private MethodText() {}

  public static List<String> of(MethodNode m) {
    Textifier textifier = new Textifier();
    TraceMethodVisitor trace = new TraceMethodVisitor(textifier);
    m.accept(trace);
    StringWriter sw = new StringWriter();
    try (PrintWriter pw = new PrintWriter(sw)) {
      textifier.print(pw);
    }
    List<String> lines = new ArrayList<>();
    for (String line : sw.toString().split("\n")) {
      String trimmed = line.stripTrailing();
      if (!trimmed.isBlank()) {
        lines.add(trimmed.startsWith("    ") ? trimmed.substring(4) : trimmed);
      }
    }
    return lines;
  }
}
