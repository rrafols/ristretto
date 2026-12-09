package io.github.rrafols.ristretto.mangle;

import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import io.github.rrafols.ristretto.opt.InlineFrames;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.Type;

/**
 * Writes the mapping in ProGuard/R8 format, so existing tools (retrace, crash reporters) can
 * de-obfuscate stack traces.
 */
public final class MappingWriter {
  private MappingWriter() {}

  public static void write(Mapping mapping, Path file) throws IOException {
    if (file.toAbsolutePath().getParent() != null) {
      Files.createDirectories(file.toAbsolutePath().getParent());
    }
    try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
      write(mapping, w);
    }
  }

  public static void write(Mapping mapping, Writer w) throws IOException {
    Map<String, java.util.SortedSet<String>> membersByOwner = new TreeMap<>();
    for (String id : mapping.members().keySet()) {
      membersByOwner.computeIfAbsent(Ids.owner(id), k -> new java.util.TreeSet<>()).add(id);
    }
    for (String id : mapping.lines().keySet()) {
      membersByOwner.computeIfAbsent(Ids.owner(id), k -> new java.util.TreeSet<>()).add(id);
    }
    w.write("# compiler: Ristretto\n# pg_map_id: ristretto\n");
    for (Map.Entry<String, String> c : mapping.classes().entrySet()) {
      w.write(JavaNames.className(c.getKey()) + " -> " + JavaNames.className(c.getValue()) + ":\n");
      String source = mapping.sourceFiles().get(c.getKey());
      if (source != null && !source.equals(defaultSourceFile(c.getKey()))) {
        // R8's metadata line, so retrace names the file right (Kotlin, several classes per file).
        w.write("# {\"id\":\"sourceFile\",\"fileName\":\"" + source.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}\n");
      }
      Collection<String> members = membersByOwner.getOrDefault(c.getKey(), java.util.Collections.emptySortedSet());
      for (String id : members) {
        if (Ids.isField(id)) {
          w.write("    " + JavaNames.typeName(Ids.memberDesc(id)) + " " + Ids.memberName(id)
              + " -> " + mapping.newMemberName(id) + "\n");
        }
      }
      for (String id : members) {
        if (!Ids.isMethod(id)) {
          continue;
        }
        String newName = mapping.newMemberName(id) != null ? mapping.newMemberName(id) : Ids.memberName(id);
        Mapping.MethodLines lines = mapping.lines().get(id);
        if (lines == null) {
          if (!Ids.memberName(id).equals("<clinit>")) {
            w.write("    " + signature(id, null) + " -> " + newName + "\n");
          }
          continue;
        }
        // Inline frames as ProGuard and R8 write them: one entry per frame for the same output
        // line, innermost first, the method itself last with the call site's line.
        if (lines.firstLine() >= 0) {
          w.write("    " + lines.firstLine() + ":" + lines.lastLine() + ":" + signature(id, null)
              + ":" + lines.firstLine() + ":" + lines.lastLine() + " -> " + newName + "\n");
        }
        for (Map.Entry<Integer, List<InlineFrames.Frame>> e : lines.inlined().entrySet()) {
          int out = e.getKey();
          List<InlineFrames.Frame> frames = e.getValue();
          for (int k = 0; k < frames.size(); k++) {
            InlineFrames.Frame f = frames.get(k);
            String original = k == 0 ? f.line() + ":" + f.line() : String.valueOf(f.line());
            w.write("    " + out + ":" + out + ":" + signature(f.methodId(), c.getKey()) + ":" + original
                + " -> " + newName + "\n");
          }
        }
      }
    }
  }

  /** The file name javac gives a class by default: the outermost class's simple name plus .java. */
  static String defaultSourceFile(String internalName) {
    String simple = internalName.substring(internalName.lastIndexOf('/') + 1);
    int inner = simple.indexOf('$');
    return (inner > 0 ? simple.substring(0, inner) : simple) + ".java";
  }

  /** {@code int name(java.lang.String)}, with the class in front when it is not {@code owner}. */
  private static String signature(String methodId, String owner) {
    String desc = Ids.memberDesc(methodId);
    StringBuilder args = new StringBuilder();
    for (Type t : Type.getArgumentTypes(desc)) {
      if (!args.isEmpty()) {
        args.append(',');
      }
      args.append(t.getClassName());
    }
    String name = owner == null || Ids.owner(methodId).equals(owner)
        ? Ids.memberName(methodId)
        : JavaNames.className(Ids.owner(methodId)) + "." + Ids.memberName(methodId);
    return Type.getReturnType(desc).getClassName() + " " + name + "(" + args + ")";
  }
}
