package io.github.rrafols.ristretto.mangle;

import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
    Map<String, List<String>> membersByOwner = new TreeMap<>();
    for (String id : mapping.members().keySet()) {
      membersByOwner.computeIfAbsent(Ids.owner(id), k -> new ArrayList<>()).add(id);
    }
    w.write("# compiler: Ristretto\n# pg_map_id: ristretto\n");
    for (Map.Entry<String, String> c : mapping.classes().entrySet()) {
      w.write(JavaNames.className(c.getKey()) + " -> " + JavaNames.className(c.getValue()) + ":\n");
      List<String> members = membersByOwner.getOrDefault(c.getKey(), List.of());
      for (String id : members) {
        if (Ids.isField(id)) {
          w.write("    " + JavaNames.typeName(Ids.memberDesc(id)) + " " + Ids.memberName(id)
              + " -> " + mapping.newMemberName(id) + "\n");
        }
      }
      for (String id : members) {
        if (Ids.isMethod(id) && !Ids.memberName(id).equals("<clinit>")) {
          String desc = Ids.memberDesc(id);
          StringBuilder args = new StringBuilder();
          for (Type t : Type.getArgumentTypes(desc)) {
            if (!args.isEmpty()) {
              args.append(',');
            }
            args.append(t.getClassName());
          }
          w.write("    " + Type.getReturnType(desc).getClassName() + " " + Ids.memberName(id)
              + "(" + args + ") -> " + mapping.newMemberName(id) + "\n");
        }
      }
    }
  }
}
