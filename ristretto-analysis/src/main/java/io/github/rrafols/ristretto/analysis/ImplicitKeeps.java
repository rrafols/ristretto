package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.Resource;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.EnumSet;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import org.objectweb.asm.tree.MethodNode;

/** Entry points that need no rule: the manifest's Main-Class and Java agent classes. */
public final class ImplicitKeeps {
  private ImplicitKeeps() {}

  /** Returns the main class (internal name) if the manifest declares one. */
  public static String apply(ClassPool pool, KeepInfo keep) {
    Manifest manifest = manifest(pool);
    if (manifest == null) {
      return null;
    }
    Attributes attrs = manifest.getMainAttributes();
    String main = attrs.getValue(Attributes.Name.MAIN_CLASS);
    String mainInternal = null;
    if (main != null) {
      mainInternal = JavaNames.internalName(main.trim());
      keepEntry(pool, keep, mainInternal, "main", "([Ljava/lang/String;)V", "Main-Class");
    }
    for (String agent : new String[] {"Premain-Class", "Agent-Class", "Launcher-Agent-Class"}) {
      String value = attrs.getValue(agent);
      if (value != null) {
        String internal = JavaNames.internalName(value.trim());
        String method = agent.equals("Premain-Class") ? "premain" : "agentmain";
        keepEntry(pool, keep, internal, method, null, agent);
      }
    }
    return mainInternal;
  }

  private static void keepEntry(
      ClassPool pool, KeepInfo keep, String cls, String method, String desc, String attribute) {
    ClassInfo c = pool.programClass(cls);
    if (c == null) {
      return;
    }
    Reason reason = Reason.root(ReasonKind.ENTRY_POINT, attribute + " in META-INF/MANIFEST.MF");
    keep.add(c.name(), EnumSet.of(KeepInfo.Flag.NO_SHRINK, KeepInfo.Flag.NO_OBFUSCATE), reason);
    for (MethodNode m : c.node().methods) {
      if (m.name.equals(method) && (desc == null || m.desc.equals(desc))) {
        keep.add(Ids.method(c.name(), m.name, m.desc), EnumSet.allOf(KeepInfo.Flag.class), reason);
      }
    }
  }

  public static Manifest manifest(ClassPool pool) {
    for (Resource r : pool.resources()) {
      if (r.path().equals("META-INF/MANIFEST.MF")) {
        try {
          return new Manifest(new ByteArrayInputStream(r.data()));
        } catch (IOException e) {
          return null;
        }
      }
    }
    return null;
  }
}
