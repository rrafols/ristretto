package io.github.rrafols.ristretto.report;

import java.nio.charset.StandardCharsets;

/**
 * Exact breakdown of a class file into its parts, parsed directly from the bytes (JVMS 4), so the
 * report can show where the bytes go before and after optimization.
 */
public record ClassFileStats(
    int size,
    int constantPool,
    int code,
    int stackMaps,
    int debug,
    int annotations,
    int otherAttributes,
    int methods,
    int fields) {

  /** Bytes not attributed to any other part: headers and member tables. */
  public int structure() {
    return size - constantPool - code - stackMaps - debug - annotations - otherAttributes;
  }

  public static ClassFileStats parse(byte[] b) {
    Parser p = new Parser(b);
    return p.run();
  }

  public ClassFileStats plus(ClassFileStats o) {
    return new ClassFileStats(
        size + o.size,
        constantPool + o.constantPool,
        code + o.code,
        stackMaps + o.stackMaps,
        debug + o.debug,
        annotations + o.annotations,
        otherAttributes + o.otherAttributes,
        methods + o.methods,
        fields + o.fields);
  }

  public static final ClassFileStats EMPTY = new ClassFileStats(0, 0, 0, 0, 0, 0, 0, 0, 0);

  private static final class Parser {
    private final byte[] b;
    private int pos;
    private String[] utf8;
    private int code;
    private int stackMaps;
    private int debug;
    private int annotations;
    private int other;

    Parser(byte[] b) {
      this.b = b;
    }

    private int u1() {
      return b[pos++] & 0xFF;
    }

    private int u2() {
      int v = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
      pos += 2;
      return v;
    }

    private int u4() {
      int v = ((b[pos] & 0xFF) << 24) | ((b[pos + 1] & 0xFF) << 16) | ((b[pos + 2] & 0xFF) << 8) | (b[pos + 3] & 0xFF);
      pos += 4;
      return v;
    }

    ClassFileStats run() {
      pos = 8;
      int cpCount = u2();
      utf8 = new String[cpCount];
      for (int i = 1; i < cpCount; i++) {
        int tag = u1();
        switch (tag) {
          case 1 -> {
            int len = u2();
            utf8[i] = new String(b, pos, len, StandardCharsets.ISO_8859_1);
            pos += len;
          }
          case 3, 4 -> pos += 4;
          case 5, 6 -> {
            pos += 8;
            i++;
          }
          case 7, 8, 16, 19, 20 -> pos += 2;
          case 9, 10, 11, 12, 17, 18 -> pos += 4;
          case 15 -> pos += 3;
          default -> throw new IllegalArgumentException("Bad constant pool tag " + tag);
        }
      }
      int constantPool = pos - 10;
      pos += 6;
      int interfaces = u2();
      pos += 2 * interfaces;
      int fields = u2();
      for (int i = 0; i < fields; i++) {
        pos += 6;
        attributes(false);
      }
      int methods = u2();
      for (int i = 0; i < methods; i++) {
        pos += 6;
        attributes(false);
      }
      attributes(false);
      return new ClassFileStats(b.length, constantPool, code, stackMaps, debug, annotations, other, methods, fields);
    }

    private void attributes(boolean insideCode) {
      int count = u2();
      for (int i = 0; i < count; i++) {
        String name = utf8[u2()];
        int len = u4();
        int start = pos;
        int total = 6 + len;
        if ("Code".equals(name)) {
          pos += 4;
          int codeLength = u4();
          pos += codeLength;
          int handlers = u2();
          pos += 8 * handlers;
          int before = debug + stackMaps + annotations + other;
          attributes(true);
          int nested = debug + stackMaps + annotations + other - before;
          code += total - nested;
        } else if (name.equals("StackMapTable")) {
          stackMaps += total;
        } else if (name.equals("LineNumberTable") || name.equals("LocalVariableTable")
            || name.equals("LocalVariableTypeTable") || name.equals("SourceFile")
            || name.equals("SourceDebugExtension")) {
          debug += total;
        } else if (name.contains("Annotations") || name.equals("AnnotationDefault")) {
          annotations += total;
        } else {
          other += total;
        }
        pos = start + len;
      }
    }
  }
}
