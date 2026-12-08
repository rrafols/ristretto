package io.github.rrafols.ristretto.core;

import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.mangle.Mapping;
import io.github.rrafols.ristretto.report.ReportInput;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.commons.SimpleRemapper;

/**
 * Methods whose bytecode size crossed one of HotSpot's size limits. Inlining makes callers
 * bigger and other changes make methods smaller, and the JIT decides by bytecode size:
 *
 * <ul>
 *   <li>{@code MaxInlineSize} (35 bytes): smaller methods are inlined at any call site;
 *   <li>{@code FreqInlineSize} (325 bytes): larger methods are not inlined even at hot call sites;
 *   <li>{@code HugeMethodLimit} (8000 bytes): larger methods are never compiled.
 * </ul>
 *
 * Crossings are journaled as events, so the report and the advice can show them.
 */
final class JitLimits {
  record Limit(int bytes, String flag, String up, String down, EventKind kind, String code) {}

  static final List<Limit> LIMITS = List.of(
      new Limit(8000, "HugeMethodLimit",
          "HotSpot does not compile methods over 8000 bytes of bytecode at all: it now runs"
              + " interpreted, which can be many times slower if it is hot.",
          "It is under 8000 bytes again, so HotSpot can compile it.",
          EventKind.WARNING, "jit.huge-method"),
      new Limit(325, "FreqInlineSize",
          "C2 does not inline methods over 325 bytes of bytecode, even at hot call sites: callers"
              + " now pay for a call where they may have had the code inlined.",
          "It is now under 325 bytes, so C2 can inline it at hot call sites.",
          EventKind.NOTE, "jit.hot-inline-limit"),
      new Limit(35, "MaxInlineSize",
          "Methods over 35 bytes of bytecode are inlined only at call sites the JIT sees as hot.",
          "It is now 35 bytes or less, so the JIT can inline it at any call site, hot or not.",
          EventKind.NOTE, "jit.inline-limit"));

  private JitLimits() {}

  static void journal(Journal journal, Map<String, ReportInput.OriginalClass> originals,
      Map<String, byte[]> finalClasses, Mapping mapping) {
    Map<String, String> renamed = new HashMap<>();
    for (String c : finalClasses.keySet()) {
      renamed.put(c, mapping == null ? c : mapping.newClassName(c));
    }
    SimpleRemapper remapper = new SimpleRemapper(renamed);
    for (Map.Entry<String, byte[]> e : finalClasses.entrySet()) {
      String cls = e.getKey();
      Map<String, Integer> before = codeLengths(originals.get(cls).bytes());
      Map<String, Integer> after = codeLengths(e.getValue());
      for (Map.Entry<String, Integer> m : before.entrySet()) {
        String nameDesc = m.getKey();
        int paren = nameDesc.indexOf('(');
        String name = nameDesc.substring(0, paren);
        String desc = nameDesc.substring(paren);
        String id = Ids.method(cls, name, desc);
        String newName = mapping == null ? null : mapping.newMemberName(id);
        Integer now = after.get((newName == null ? name : newName) + remapper.mapMethodDesc(desc));
        if (now == null) {
          continue; // removed or inlined
        }
        int was = m.getValue();
        for (Limit limit : LIMITS) {
          boolean up = was <= limit.bytes() && now > limit.bytes();
          boolean down = was > limit.bytes() && now <= limit.bytes();
          if (!up && !down) {
            continue;
          }
          journal.event(up ? limit.kind() : EventKind.NOTE, "jit-limits", Target.ofId(id))
              .summary((up ? "Grew past " : "Now within ") + limit.bytes() + " bytes of bytecode ("
                  + limit.flag() + "): " + was + " → " + now + " bytes")
              .detail(up ? limit.up() : limit.down())
              .reason(limit.code() + (up ? ".up" : ".down"))
              .log();
          break; // the biggest limit crossed says it all
        }
      }
    }
  }

  /** Bytecode length of every method with code, keyed by name + descriptor. */
  static Map<String, Integer> codeLengths(byte[] b) {
    Map<String, Integer> out = new HashMap<>();
    int[] pos = {8};
    int count = u2(b, pos);
    String[] utf8 = new String[count];
    for (int i = 1; i < count; i++) {
      int tag = b[pos[0]++] & 0xFF;
      switch (tag) {
        case 1 -> {
          int len = u2(b, pos);
          utf8[i] = new String(b, pos[0], len, StandardCharsets.UTF_8);
          pos[0] += len;
        }
        case 3, 4 -> pos[0] += 4;
        case 5, 6 -> {
          pos[0] += 8;
          i++;
        }
        case 7, 8, 16, 19, 20 -> pos[0] += 2;
        case 9, 10, 11, 12, 17, 18 -> pos[0] += 4;
        case 15 -> pos[0] += 3;
        default -> throw new IllegalArgumentException("Bad constant pool tag " + tag);
      }
    }
    pos[0] += 6;
    int interfaces = u2(b, pos);
    pos[0] += 2 * interfaces;
    int fields = u2(b, pos);
    for (int i = 0; i < fields; i++) {
      pos[0] += 6;
      skipAttributes(b, pos);
    }
    int methods = u2(b, pos);
    for (int i = 0; i < methods; i++) {
      pos[0] += 2;
      String name = utf8[u2(b, pos)];
      String desc = utf8[u2(b, pos)];
      int attrs = u2(b, pos);
      for (int a = 0; a < attrs; a++) {
        String attr = utf8[u2(b, pos)];
        int len = u4(b, pos);
        if ("Code".equals(attr)) {
          out.put(name + desc, u4(b, new int[] {pos[0] + 4}));
        }
        pos[0] += len;
      }
    }
    return out;
  }

  private static void skipAttributes(byte[] b, int[] pos) {
    int attrs = u2(b, pos);
    for (int a = 0; a < attrs; a++) {
      pos[0] += 2;
      int len = u4(b, pos);
      pos[0] += len;
    }
  }

  private static int u2(byte[] b, int[] pos) {
    int v = ((b[pos[0]] & 0xFF) << 8) | (b[pos[0] + 1] & 0xFF);
    pos[0] += 2;
    return v;
  }

  private static int u4(byte[] b, int[] pos) {
    int p = pos[0];
    int v = ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
    pos[0] += 4;
    return v;
  }
}
