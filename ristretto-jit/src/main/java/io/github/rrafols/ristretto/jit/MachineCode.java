package io.github.rrafols.ristretto.jit;

import java.util.List;

/**
 * Machine code of the busiest program methods, original against optimized, from HotSpot's
 * {@code PrintAssembly} output. Without the hsdis disassembler HotSpot prints raw instruction
 * bytes ("abstract disassembly"), still annotated with calls, safepoint polls, traps and the
 * inlining scope of each call site, which is what the comparison uses.
 *
 * @param disassembler what decoded the instructions, e.g. "hsdis" or "none (raw bytes)"
 * @param note why some or all methods are missing, or empty
 */
public record MachineCode(String disassembler, List<Method> methods, String note) {

  /**
   * One method in both versions.
   *
   * @param method original id
   * @param original the last compilation in the original program, or {@code null}
   * @param optimized the last compilation in the optimized program, or {@code null}
   * @param note e.g. "inlined by Ristretto: no machine code of its own"
   */
  public record Method(String method, Compiled original, Compiled optimized, String note,
      List<Insn> bytecodeOriginal, List<Insn> bytecodeOptimized) {

    public Method(String method, Compiled original, Compiled optimized, String note) {
      this(method, original, optimized, note, List.of(), List.of());
    }
  }

  /**
   * One bytecode instruction of the method as the JVM ran it.
   *
   * @param bci its index in the method's bytecode
   * @param line source line, or -1
   * @param text instruction and operands, jump targets as bytecode indexes
   */
  public record Insn(int bci, int line, String text) {}

  /**
   * One compiled version of a method.
   *
   * @param compiler {@code c1}, {@code c2} or {@code jvmci}
   * @param level tier, 1–4 (0 when not printed)
   * @param osrBci bytecode index of the loop entry for on-stack replacement, or -1
   * @param bytecodeSize size of the method's bytecode
   * @param codeSize size of the main machine code
   * @param javaCalls Java calls left in the machine code, e.g. "invokestatic fill at multiplyTrace@2"
   * @param runtimeCalls calls into the VM runtime (allocation, exceptions…), by name
   * @param polls safepoint polls (loop back-edges and returns)
   * @param uncommonTraps exits to the interpreter for cases the compiler assumed would not happen
   * @param implicitChecks null and range checks done by the hardware (a fault) instead of a test
   * @param inlined methods inlined into this code, as {@code Class.method}
   */
  public record Compiled(
      String compiler,
      int level,
      int compileId,
      int osrBci,
      int bytecodeSize,
      int codeSize,
      List<Line> lines,
      List<String> javaCalls,
      List<String> runtimeCalls,
      int polls,
      int uncommonTraps,
      int implicitChecks,
      List<String> inlined) {

    public String label() {
      return compiler.toUpperCase(java.util.Locale.ROOT) + (level > 0 ? " (tier " + level + ")" : "")
          + (osrBci >= 0 ? ", OSR at bci " + osrBci : "");
    }
  }

  /**
   * One line of the listing: an instruction (with hsdis) or a group of raw instruction words.
   *
   * @param notes HotSpot's annotations for this address: relocations, scopes, oop maps
   * @param kind {@code call}, {@code trap}, {@code poll}, {@code check} or empty
   * @param bcis bytecode indexes in the compiled method this line comes from (code inlined by the
   *     JIT counts as its call site's); empty where HotSpot recorded none
   */
  public record Line(String address, String code, List<String> notes, String kind, List<Integer> bcis) {}
}
