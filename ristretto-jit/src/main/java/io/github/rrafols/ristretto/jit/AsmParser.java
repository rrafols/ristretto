package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.jit.MachineCode.Compiled;
import io.github.rrafols.ristretto.jit.MachineCode.Line;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads HotSpot's {@code PrintAssembly} output (with or without hsdis). Tolerant: lines it does not
 * recognize, including the program's own output, are skipped.
 */
final class AsmParser {
  /** "Compiled method (c2) 39   27 %   4   com.example.Text::vowels @ 4 (34 bytes)". */
  private static final Pattern HEADER = Pattern.compile(
      "^Compiled method \\((c1|c2|jvmci)\\)\\s+\\d+\\s+(\\d+)\\s+([%sbn!]*)\\s*(\\d)?\\s+(\\S+)::(\\S+?)"
          + "(?: @ (\\d+))? \\((\\d+) bytes\\)");
  /** "# {method} {0x...} 'vowels' '(Ljava/lang/String;)I' in 'com/example/hot/Text'". */
  private static final Pattern METHOD = Pattern.compile("# \\{method\\} \\{0x[0-9a-fA-F]+\\} '([^']+)' '([^']+)' in '([^']+)'");
  private static final Pattern MAIN_CODE = Pattern.compile("^\\s*main code\\s+\\[.*\\] = (\\d+)");
  private static final Pattern ADDRESS = Pattern.compile("^\\s*0x([0-9a-fA-F]+):\\s?(.*)$");
  private static final Pattern SCOPE = Pattern.compile("^; - (?:\\(reexecute\\) )?(\\S+)::(\\S+)@(\\d+)(?: \\(line (\\d+)\\))?");
  private static final Pattern BYTECODE = Pattern.compile("^;\\*(\\S+)(?: (\\S+))?(?: \\{.*)?$");

  /** A compiled method as printed, with the names the JVM used. */
  record Parsed(String observedClass, String observedMethod, String descriptor, Compiled code) {
    /** Method id in the names the JVM used, or null without a descriptor. */
    String observedId() {
      return descriptor == null ? null : observedClass + "#" + observedMethod + descriptor;
    }
  }

  private AsmParser() {}

  static boolean usedHsdis(String text) {
    return !text.contains("Loading hsdis library failed") && !text.contains("Could not load hsdis");
  }

  static List<Parsed> parse(String text) {
    return parse(text, MethodNames.identity(java.util.Set.of()));
  }

  /** {@code names} turns the names in the output back into original ones for display. */
  static List<Parsed> parse(String text, MethodNames names) {
    List<Parsed> out = new ArrayList<>();
    Builder b = null;
    boolean inCode = false;
    for (String raw : text.split("\\R")) {
      Matcher h = HEADER.matcher(raw);
      if (h.find()) {
        if (b != null) {
          out.add(b.build());
        }
        b = new Builder(names, h.group(1), Integer.parseInt(h.group(2)),
            h.group(4) == null ? 0 : Integer.parseInt(h.group(4)), h.group(5).replace('.', '/'),
            h.group(6), h.group(7) == null ? -1 : Integer.parseInt(h.group(7)),
            Integer.parseInt(h.group(8)));
        inCode = false;
        continue;
      }
      if (b == null) {
        continue;
      }
      if (raw.startsWith("=====") || raw.startsWith("-----")) {
        continue;
      }
      Matcher mc = MAIN_CODE.matcher(raw);
      if (mc.find()) {
        b.codeSize = Integer.parseInt(mc.group(1));
        continue;
      }
      String t = raw.strip();
      Matcher md = METHOD.matcher(t);
      if (md.find() && b.descriptor == null) {
        b.descriptor = md.group(2);
        continue;
      }
      if (t.startsWith("[")) {
        // [MachCode], [Entry Point], [Verified Entry Point] hold the method's code; [Stub Code],
        // [Exception Handler], [Deopt Handler Code] and [Constant Pool] do not.
        inCode = t.startsWith("[MachCode") || t.startsWith("[Entry Point") || t.startsWith("[Verified Entry");
        if (t.startsWith("[/MachCode")) {
          inCode = false;
        }
        continue;
      }
      if (!inCode) {
        continue;
      }
      Matcher a = ADDRESS.matcher(raw);
      if (a.find()) {
        String rest = a.group(2).strip();
        if (rest.startsWith(";")) {
          b.noteBefore(rest); // abstract disassembly: notes come before the code they describe
        } else if (!rest.isEmpty()) {
          int semi = rest.indexOf(';');
          String comment = null;
          if (semi > 0) {
            // hsdis: the comment after an instruction describes that instruction.
            comment = rest.substring(semi).strip();
            rest = rest.substring(0, semi).strip();
          }
          b.line("0x" + a.group(1), rest, comment);
        }
      } else if (t.startsWith(";")) {
        b.continuation(t);
      }
    }
    if (b != null) {
      out.add(b.build());
    }
    return out;
  }

  static final class Builder {
    final String compiler;
    final int compileId;
    final int level;
    final String cls;
    final String method;
    final int osrBci;
    final int bytecodeSize;
    int codeSize;
    String descriptor;
    final List<Line> lines = new ArrayList<>();
    final List<String> pending = new ArrayList<>();
    final List<String> javaCalls = new ArrayList<>();
    final List<String> runtimeCalls = new ArrayList<>();
    final Set<String> inlined = new LinkedHashSet<>();
    int polls;
    int traps;
    int checks;

    final MethodNames names;

    Builder(MethodNames names, String compiler, int compileId, int level, String cls, String method, int osrBci, int bytecodeSize) {
      this.names = names;
      this.compiler = compiler;
      this.compileId = compileId;
      this.level = level;
      this.cls = cls;
      this.method = method;
      this.osrBci = osrBci;
      this.bytecodeSize = bytecodeSize;
    }

    /** A line of the listing, still open to notes. */
    private static final class Entry {
      final String address;
      final String code;
      final List<String> notes = new ArrayList<>();
      boolean open;

      Entry(String address, String code) {
        this.address = address;
        this.code = code;
      }
    }

    final List<Entry> entries = new ArrayList<>();

    void noteBefore(String n) {
      pending.add(n);
      if (!entries.isEmpty()) {
        entries.get(entries.size() - 1).open = false;
      }
    }

    /** A note line without an address: continues the instruction's comment (hsdis) or the pending block. */
    void continuation(String n) {
      Entry last = entries.isEmpty() ? null : entries.get(entries.size() - 1);
      if (pending.isEmpty() && last != null && last.open) {
        last.notes.add(n);
      } else {
        pending.add(n);
      }
    }

    void line(String address, String code, String comment) {
      Entry e = new Entry(address, code);
      e.notes.addAll(pending);
      pending.clear();
      if (comment != null) {
        e.notes.add(comment);
        e.open = true;
      }
      entries.add(e);
    }

    /**
     * Bytecode indexes in the compiled method this line belongs to: the last frame of each scope
     * run (runs go from the innermost inlined frame out to the compiled method).
     */
    static List<Integer> bcis(List<String> notes) {
      List<Integer> out = new ArrayList<>();
      int last = -1;
      for (String n : notes) {
        Matcher s = SCOPE.matcher(n);
        if (s.find()) {
          last = Integer.parseInt(s.group(3));
        } else if (last >= 0) {
          if (!out.contains(last)) {
            out.add(last);
          }
          last = -1;
        }
      }
      if (last >= 0 && !out.contains(last)) {
        out.add(last);
      }
      return List.copyOf(out);
    }

    /** Reads HotSpot's notes of one line: calls, traps, polls, checks and inlining scopes. */
    private Line analyze(Entry e) {
      String kind = "";
      List<String> chain = new ArrayList<>();
      String target = null;
      String where = null;
      for (String n : e.notes) {
        Matcher bc = BYTECODE.matcher(n);
        if (bc.find()) {
          target = bc.group(2);
        }
        Matcher s = SCOPE.matcher(n);
        if (s.find()) {
          String display = names.displayName(s.group(1).replace('.', '/'), s.group(2));
          if (where == null) {
            where = display + "@" + s.group(3) + (s.group(4) == null ? "" : " (line " + s.group(4) + ")");
          }
          chain.add(display);
        }
        if (n.contains("{static_call") || n.contains("virtual_call")) {
          String how = n.contains("{static_call") ? "static" : n.contains("optimized virtual_call") ? "direct" : "virtual";
          javaCalls.add((target == null ? "call" : target) + " (" + how + ")" + (where == null ? "" : " at " + where));
          kind = "call";
        } else if (n.contains("{runtime_call")) {
          String name = n.substring(n.indexOf("{runtime_call") + "{runtime_call".length()).replace("}", "").strip();
          if (name.contains("UncommonTrapBlob")) {
            traps++;
            kind = "trap";
          } else {
            runtimeCalls.add(name.isEmpty() ? "runtime" : name);
            if (kind.isEmpty()) {
              kind = "call";
            }
          }
        } else if (n.contains("{poll")) {
          polls++;
          if (kind.isEmpty()) {
            kind = "poll";
          }
        } else if (n.contains("implicit exception")) {
          checks++;
          if (kind.isEmpty()) {
            kind = "check";
          }
        }
      }
      // A scope chain runs from the innermost frame to the compiled method itself (the last one):
      // every frame before the last was inlined. (Names alone cannot tell, renamed overloads share
      // them.)
      for (int i = 0; i < chain.size() - 1; i++) {
        inlined.add(chain.get(i));
      }
      return new Line(e.address, e.code, List.copyOf(e.notes), kind, bcis(e.notes));
    }

    Parsed build() {
      for (Entry e : entries) {
        lines.add(analyze(e));
      }
      Compiled c = new Compiled(compiler, level, compileId, osrBci, bytecodeSize, codeSize,
          List.copyOf(lines), List.copyOf(javaCalls), List.copyOf(runtimeCalls), polls, traps, checks,
          List.copyOf(inlined));
      return new Parsed(cls, method, descriptor, c);
    }

  }
}
