package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.journal.Ids;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

/**
 * A method's bytecode as the JVM ran it, with the bytecode index of every instruction, so the
 * machine code (whose debug information names bytecode indexes) can point back at it.
 *
 * <p>ASM's tree API does not keep offsets, so they come from walking the method's {@code Code}
 * attribute in the class file; its instructions are in the same order as ASM's.
 */
final class BytecodeListing {
  private BytecodeListing() {}

  /** The listing of a method (id in the names the JVM saw), or empty if it cannot be read. */
  static List<MachineCode.Insn> of(List<Path> classpath, String observedId) {
    try {
      byte[] bytes = classBytes(classpath, Ids.owner(observedId) + ".class");
      return bytes == null ? List.of() : of(bytes, Ids.memberSignature(observedId));
    } catch (IOException | RuntimeException e) {
      return List.of();
    }
  }

  static List<MachineCode.Insn> of(byte[] classFile, String nameAndDesc) {
    int[] offsets = offsets(classFile).get(nameAndDesc);
    ClassNode cn = new ClassNode();
    new ClassReader(classFile).accept(cn, ClassReader.SKIP_FRAMES);
    MethodNode m = cn.methods.stream().filter(x -> (x.name + x.desc).equals(nameAndDesc)).findFirst().orElse(null);
    if (m == null || offsets == null) {
      return List.of();
    }
    List<AbstractInsnNode> real = new ArrayList<>();
    for (AbstractInsnNode i : m.instructions) {
      if (i.getOpcode() >= 0) {
        real.add(i);
      }
    }
    if (real.size() != offsets.length) {
      return List.of();
    }
    Map<AbstractInsnNode, Integer> bci = new HashMap<>();
    for (int k = 0; k < real.size(); k++) {
      bci.put(real.get(k), offsets[k]);
    }
    List<MachineCode.Insn> out = new ArrayList<>(real.size());
    int line = -1;
    for (AbstractInsnNode i : m.instructions) {
      if (i instanceof LineNumberNode ln) {
        line = ln.line;
      } else if (i.getOpcode() >= 0) {
        out.add(new MachineCode.Insn(bci.get(i), line, text(i, bci)));
      }
    }
    return List.copyOf(out);
  }

  private static String text(AbstractInsnNode i, Map<AbstractInsnNode, Integer> bci) {
    if (i instanceof JumpInsnNode j) {
      return Textifier.OPCODES[i.getOpcode()] + " " + target(j.label, bci);
    }
    if (i instanceof TableSwitchInsnNode t) {
      StringBuilder sb = new StringBuilder("TABLESWITCH");
      for (int k = 0; k < t.labels.size(); k++) {
        sb.append(' ').append(t.min + k).append(": ").append(target(t.labels.get(k), bci));
      }
      return sb.append(" default: ").append(target(t.dflt, bci)).toString();
    }
    if (i instanceof LookupSwitchInsnNode t) {
      StringBuilder sb = new StringBuilder("LOOKUPSWITCH");
      for (int k = 0; k < t.labels.size(); k++) {
        sb.append(' ').append(t.keys.get(k)).append(": ").append(target(t.labels.get(k), bci));
      }
      return sb.append(" default: ").append(target(t.dflt, bci)).toString();
    }
    Textifier textifier = new Textifier();
    i.accept(new TraceMethodVisitor(textifier));
    StringWriter sw = new StringWriter();
    try (PrintWriter pw = new PrintWriter(sw)) {
      textifier.print(pw);
    }
    return sw.toString().strip();
  }

  /** The bytecode index a label stands for: that of the next instruction. */
  private static String target(LabelNode label, Map<AbstractInsnNode, Integer> bci) {
    for (AbstractInsnNode n = label; n != null; n = n.getNext()) {
      Integer b = bci.get(n);
      if (b != null) {
        return String.valueOf(b);
      }
    }
    return "?";
  }

  private static byte[] classBytes(List<Path> classpath, String entry) throws IOException {
    for (Path p : classpath) {
      if (Files.isDirectory(p)) {
        Path f = p.resolve(entry);
        if (Files.isRegularFile(f)) {
          return Files.readAllBytes(f);
        }
      } else if (Files.isRegularFile(p)) {
        try (ZipFile zip = new ZipFile(p.toFile())) {
          var e = zip.getEntry(entry);
          if (e != null) {
            try (InputStream in = zip.getInputStream(e)) {
              return in.readAllBytes();
            }
          }
        }
      }
    }
    return null;
  }

  // ------------------------------------------------------------ class file

  /** For each method ({@code name + desc}), the bytecode index of every instruction. */
  static Map<String, int[]> offsets(byte[] b) {
    Reader r = new Reader(b);
    r.pos = 8;
    int count = r.u2();
    String[] utf8 = new String[count];
    for (int k = 1; k < count; k++) {
      int tag = r.u1();
      switch (tag) {
        case 1 -> {
          int len = r.u2();
          utf8[k] = utf8(b, r.pos - 2, len + 2);
          r.pos += len;
        }
        case 3, 4, 9, 10, 11, 12, 17, 18 -> r.pos += 4;
        case 5, 6 -> {
          r.pos += 8;
          k++;
        }
        case 7, 8, 16, 19, 20 -> r.pos += 2;
        case 15 -> r.pos += 3;
        default -> throw new IllegalArgumentException("constant pool tag " + tag);
      }
    }
    r.pos += 6;
    int interfaces = r.u2();
    r.pos += 2 * interfaces;
    for (int f = r.u2(); f > 0; f--) {
      r.pos += 6;
      skipAttributes(r);
    }
    Map<String, int[]> out = new HashMap<>();
    for (int mc = r.u2(); mc > 0; mc--) {
      r.pos += 2;
      String name = utf8[r.u2()];
      String desc = utf8[r.u2()];
      for (int a = r.u2(); a > 0; a--) {
        String attr = utf8[r.u2()];
        int len = r.u4();
        int next = r.pos + len;
        if ("Code".equals(attr)) {
          r.pos += 4;
          int codeLength = r.u4();
          out.put(name + desc, walk(b, r.pos, codeLength));
        }
        r.pos = next;
      }
    }
    return out;
  }

  private static String utf8(byte[] b, int offset, int length) {
    try {
      return new java.io.DataInputStream(new java.io.ByteArrayInputStream(b, offset, length)).readUTF();
    } catch (IOException e) {
      throw new IllegalArgumentException("bad constant pool string", e);
    }
  }

  private static void skipAttributes(Reader r) {
    for (int a = r.u2(); a > 0; a--) {
      r.pos += 2;
      int len = r.u4();
      r.pos += len;
    }
  }

  /** Instruction offsets of a code array. */
  static int[] walk(byte[] b, int start, int length) {
    List<Integer> offsets = new ArrayList<>();
    int pc = 0;
    while (pc < length) {
      offsets.add(pc);
      int op = b[start + pc] & 0xFF;
      pc += switch (op) {
        case 16, 18, 21, 22, 23, 24, 25, 54, 55, 56, 57, 58, 169, 188 -> 2;
        case 17, 19, 20, 132, 178, 179, 180, 181, 182, 183, 184, 187, 189, 192, 193, 198, 199 -> 3;
        case 185, 186, 200, 201 -> 5;
        case 197 -> 4;
        case 196 -> (b[start + pc + 1] & 0xFF) == 132 ? 6 : 4;
        case 170 -> {
          int p = pc + 1 + ((4 - (pc + 1) % 4) % 4);
          int low = s4(b, start + p + 4);
          int high = s4(b, start + p + 8);
          yield p + 12 + 4 * (high - low + 1) - pc;
        }
        case 171 -> {
          int p = pc + 1 + ((4 - (pc + 1) % 4) % 4);
          int pairs = s4(b, start + p + 4);
          yield p + 8 + 8 * pairs - pc;
        }
        default -> op >= 153 && op <= 168 ? 3 : 1;
      };
    }
    return offsets.stream().mapToInt(Integer::intValue).toArray();
  }

  private static int s4(byte[] b, int p) {
    return ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
  }

  private static final class Reader {
    final byte[] b;
    int pos;

    Reader(byte[] b) {
      this.b = b;
    }

    int u1() {
      return b[pos++] & 0xFF;
    }

    int u2() {
      int v = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
      pos += 2;
      return v;
    }

    int u4() {
      int v = s4(b, pos);
      pos += 4;
      return v;
    }
  }
}
