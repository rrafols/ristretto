package io.github.rrafols.ristretto.mangle;

import io.github.rrafols.ristretto.analysis.KeepInfo;
import io.github.rrafols.ristretto.analysis.Reason;
import io.github.rrafols.ristretto.analysis.Services;
import io.github.rrafols.ristretto.journal.EventKind;
import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.journal.Target;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.Hierarchy;
import io.github.rrafols.ristretto.model.MethodRef;
import io.github.rrafols.ristretto.model.RClassNode;
import io.github.rrafols.ristretto.model.RFieldNode;
import io.github.rrafols.ristretto.model.RMethodNode;
import io.github.rrafols.ristretto.model.Resource;
import io.github.rrafols.ristretto.opt.InlineFrames;
import io.github.rrafols.ristretto.opt.Pass;
import io.github.rrafols.ristretto.opt.PassContext;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Renames packages, classes, methods and fields to short names.
 *
 * <ul>
 *   <li>Packages are renamed as a unit, so package-private access keeps working. A package keeps
 *       its name if it contains a class whose name is kept, or resource files.
 *   <li>Methods that override each other (including across interfaces and library types) form a
 *       group that gets one name; groups overriding library methods keep their name.
 *   <li>Within a connected part of the hierarchy, every group gets a name unique for its
 *       descriptor, so renaming can never create an accidental override, hiding or clash.
 * </ul>
 */
public final class ManglePass implements Pass {
  private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";

  private Mapping mapping = new Mapping();

  @Override
  public String id() {
    return "mangle";
  }

  @Override
  public String title() {
    return "Rename packages, classes, methods and fields to short names";
  }

  public Mapping mapping() {
    return mapping;
  }

  @Override
  public boolean run(PassContext ctx) {
    mapping = new Mapping();
    ClassPool pool = ctx.pool();
    List<ClassInfo> classes = pool.programClassList();
    collectLines(ctx.inlineFrames(), classes, mapping);
    for (ClassInfo c : classes) {
      if (c.node().sourceFile != null) {
        mapping.putSourceFile(c.originalName(), c.node().sourceFile);
      }
    }
    if (!ctx.config().obfuscate()) {
      for (ClassInfo c : classes) {
        mapping.putClass(c.originalName(), c.name());
      }
      return false;
    }
    Hierarchy h = pool.hierarchy();
    KeepInfo keep = ctx.keep();

    Map<String, String> classMap = renameClasses(ctx, classes);
    Map<String, String> methodNames = new HashMap<>();
    Map<String, String> fieldNames = new HashMap<>();
    renameMembers(ctx, classes, h, keep, methodNames, fieldNames);

    ManglingRemapper remapper =
        new ManglingRemapper(classMap, methodNames, fieldNames, h, ctx.config().adaptClassStrings());

    // Remember original ids under the new names, then rewrite every class.
    Map<String, String> originalIds = new HashMap<>();
    for (ClassInfo c : classes) {
      String newOwner = classMap.get(c.name());
      for (MethodNode m : c.node().methods) {
        String newName = m.name.startsWith("<") ? m.name : methodNames.getOrDefault(c.methodId(m), m.name);
        originalIds.put(Ids.method(newOwner, newName, remapper.mapMethodDesc(m.desc)), c.originalId(m));
      }
      for (FieldNode f : c.node().fields) {
        String newName = fieldNames.getOrDefault(c.fieldId(f), f.name);
        originalIds.put(Ids.field(newOwner, newName, remapper.mapDesc(f.desc)), c.originalId(f));
      }
    }
    for (ClassInfo c : classes) {
      String newOwner = classMap.get(c.name());
      mapping.putClass(c.originalName(), newOwner);
      for (MethodNode m : c.node().methods) {
        if (!m.name.equals("<clinit>")) {
          mapping.putMember(
              c.originalId(m),
              m.name.startsWith("<") ? m.name : methodNames.getOrDefault(c.methodId(m), m.name));
        }
      }
      for (FieldNode f : c.node().fields) {
        mapping.putMember(c.originalId(f), fieldNames.getOrDefault(c.fieldId(f), f.name));
      }
    }
    List<ClassInfo> renamed = new ArrayList<>();
    for (ClassInfo c : classes) {
      RClassNode out = new RClassNode();
      c.node().accept(new ClassRemapper(out, remapper));
      for (MethodNode m : out.methods) {
        ((RMethodNode) m).originalId = originalIds.get(Ids.method(out.name, m.name, m.desc));
      }
      for (FieldNode f : out.fields) {
        ((RFieldNode) f).originalId = originalIds.get(Ids.field(out.name, f.name, f.desc));
      }
      ClassInfo info = new ClassInfo(out, false, c.originalName(), c.origin(), c.originalBytes());
      if (c.isCodeModified()) {
        info.markCodeModified();
      }
      renamed.add(info);
    }
    adaptResources(pool, classMap);
    pool.replaceProgramClasses(renamed);
    journal(ctx, classes, classMap, methodNames, fieldNames);
    return true;
  }

  // ------------------------------------------------------------------ classes


  /** Records the inline frames of every line of inlined code still in the program. */
  static void collectLines(InlineFrames frames, List<ClassInfo> classes, Mapping mapping) {
    if (frames.isEmpty()) {
      return;
    }
    for (ClassInfo c : classes) {
      for (MethodNode m : c.node().methods) {
        String id = c.originalId(m);
        Map<Integer, List<InlineFrames.Frame>> inlined = frames.of(id);
        if (inlined.isEmpty()) {
          continue;
        }
        int first = Integer.MAX_VALUE;
        int last = -1;
        TreeMap<Integer, List<InlineFrames.Frame>> present = new TreeMap<>();
        for (AbstractInsnNode i : m.instructions) {
          if (i instanceof LineNumberNode ln) {
            List<InlineFrames.Frame> f = inlined.get(ln.line);
            if (f != null) {
              present.put(ln.line, f);
            } else {
              first = Math.min(first, ln.line);
              last = Math.max(last, ln.line);
            }
          }
        }
        if (!present.isEmpty()) {
          mapping.putLines(id, new Mapping.MethodLines(last < 0 ? -1 : first, last, present));
        }
      }
    }
  }

  private Map<String, String> renameClasses(PassContext ctx, List<ClassInfo> classes) {
    ClassPool pool = ctx.pool();
    KeepInfo keep = ctx.keep();
    Map<String, List<ClassInfo>> byPackage = new TreeMap<>();
    for (ClassInfo c : classes) {
      byPackage.computeIfAbsent(c.packageName(), k -> new ArrayList<>()).add(c);
    }
    Set<String> resourceDirs = new HashSet<>();
    for (Resource r : pool.resources()) {
      if (!r.path().startsWith("META-INF/") && !r.path().endsWith(".class")) {
        int slash = r.path().lastIndexOf('/');
        resourceDirs.add(slash < 0 ? "" : r.path().substring(0, slash));
      }
    }
    Set<String> fixedPackages = new HashSet<>();
    for (Map.Entry<String, List<ClassInfo>> e : byPackage.entrySet()) {
      String pkg = e.getKey();
      String reason = null;
      for (ClassInfo c : e.getValue()) {
        if (keep.has(c.name(), KeepInfo.Flag.NO_OBFUSCATE)) {
          reason = "it contains " + JavaNames.className(c.name()) + ", whose name is kept";
          break;
        }
      }
      if (reason == null && !pkg.isEmpty() && resourceDirs.contains(pkg)) {
        reason = "it contains resource files, which are usually loaded relative to its classes";
      }
      if (reason != null || pkg.isEmpty()) {
        fixedPackages.add(pkg);
        if (reason != null) {
          mapping.keptBecause("package:" + pkg, reason);
        }
      }
    }
    String repackage = ctx.config().repackageClasses();
    String target = repackage == null ? null : JavaNames.internalName(repackage);
    NameGenerator packageNames =
        new NameGenerator(n -> fixedPackages.contains(n) || n.equals(target) || pool.get(n) != null);
    Map<String, String> packageMap = new HashMap<>();
    for (String pkg : byPackage.keySet()) {
      if (fixedPackages.contains(pkg)) {
        packageMap.put(pkg, pkg);
      } else {
        packageMap.put(pkg, target != null ? target : packageNames.next());
      }
    }
    Map<String, Set<String>> taken = new HashMap<>();
    for (ClassInfo c : classes) {
      if (keep.has(c.name(), KeepInfo.Flag.NO_OBFUSCATE)) {
        taken.computeIfAbsent(c.packageName(), k -> new HashSet<>()).add(JavaNames.simpleName(c.name()));
      }
    }
    Map<String, NameGenerator> generators = new HashMap<>();
    Map<String, String> classMap = new HashMap<>();
    for (ClassInfo c : classes) {
      if (keep.has(c.name(), KeepInfo.Flag.NO_OBFUSCATE)) {
        classMap.put(c.name(), c.name());
        mapping.keptBecause(c.originalName(), describe(keep.reasons(c.name())));
        continue;
      }
      String pkg = packageMap.get(c.packageName());
      Set<String> reserved = taken.computeIfAbsent(pkg, k -> new HashSet<>());
      NameGenerator gen =
          generators.computeIfAbsent(
              pkg, p -> new NameGenerator(n -> reserved.contains(n) || pool.get(prefix(p) + n) != null && !pool.isProgram(prefix(p) + n)));
      classMap.put(c.name(), prefix(pkg) + gen.next());
    }
    return classMap;
  }

  private static String prefix(String pkg) {
    return pkg.isEmpty() ? "" : pkg + "/";
  }

  private static String describe(List<Reason> reasons) {
    if (reasons.isEmpty()) {
      return "kept by a rule";
    }
    Reason r = reasons.get(0);
    return r.kind().phrase() + (r.detail() == null ? "" : ": " + r.detail());
  }

  // ------------------------------------------------------------------ members

  private void renameMembers(
      PassContext ctx,
      List<ClassInfo> classes,
      Hierarchy h,
      KeepInfo keep,
      Map<String, String> methodNames,
      Map<String, String> fieldNames) {
    ClassPool pool = ctx.pool();
    UnionFind groups = new UnionFind();
    Map<String, String> fixed = new HashMap<>(); // method key -> reason

    for (ClassInfo c : classes) {
      Map<String, List<String>> bySig = new HashMap<>();
      Set<String> librarySigs = new HashSet<>();
      collectVirtuals(c, bySig, librarySigs);
      for (String s : h.supertypes(c.name())) {
        ClassInfo sc = pool.get(s);
        if (sc != null) {
          collectVirtuals(sc, bySig, librarySigs);
        }
      }
      for (Map.Entry<String, List<String>> e : bySig.entrySet()) {
        List<String> keys = e.getValue();
        for (int i = 1; i < keys.size(); i++) {
          groups.union(keys.get(0), keys.get(i));
        }
        if (librarySigs.contains(e.getKey())) {
          for (String k : keys) {
            fixed.putIfAbsent(k, "overrides or implements a library method");
          }
        }
      }
      for (MethodNode m : c.node().methods) {
        String key = c.methodId(m);
        groups.find(key);
        if (keep.has(key, KeepInfo.Flag.NO_OBFUSCATE)) {
          fixed.putIfAbsent(key, describe(keep.reasons(key)));
        }
      }
    }
    pinLambdaBridges(pool, classes, h, fixed);

    // Connected components of the program hierarchy.
    UnionFind components = new UnionFind();
    for (ClassInfo c : classes) {
      components.find(c.name());
      if (c.superName() != null && pool.isProgram(c.superName())) {
        components.union(c.name(), c.superName());
      }
      if (c.interfaces() != null) {
        for (String i : c.interfaces()) {
          if (pool.isProgram(i)) {
            components.union(c.name(), i);
          }
        }
      }
    }
    // Names that must not be generated within a component.
    Map<String, Set<String>> reserved = new HashMap<>();
    for (ClassInfo c : classes) {
      Set<String> set = reserved.computeIfAbsent(components.find(c.name()), k -> new HashSet<>());
      for (String s : h.supertypes(c.name())) {
        ClassInfo sc = pool.get(s);
        if (sc != null && sc.isLibrary()) {
          sc.node().methods.forEach(m -> set.add("M" + m.name + m.desc));
          sc.node().fields.forEach(f -> set.add("F" + f.name + ":" + f.desc));
        }
      }
    }
    Map<String, List<String>> members = new TreeMap<>();
    Set<String> fixedRoots = new HashSet<>();
    Map<String, String> rootReason = new HashMap<>();
    for (ClassInfo c : classes) {
      for (MethodNode m : c.node().methods) {
        if (m.name.startsWith("<")) {
          continue;
        }
        String key = c.methodId(m);
        String root = groups.find(key);
        members.computeIfAbsent(root, k -> new ArrayList<>()).add(key);
        String reason = fixed.get(key);
        if (reason != null) {
          fixedRoots.add(root);
          rootReason.putIfAbsent(root, reason);
        }
      }
    }
    for (Map.Entry<String, List<String>> e : members.entrySet()) {
      if (fixedRoots.contains(e.getKey())) {
        for (String k : e.getValue()) {
          String comp = components.find(Ids.owner(k));
          reserved.computeIfAbsent(comp, x -> new HashSet<>())
              .add("M" + Ids.memberName(k) + Ids.memberDesc(k));
        }
      }
    }
    for (ClassInfo c : classes) {
      for (FieldNode f : c.node().fields) {
        String key = c.fieldId(f);
        if (keep.has(key, KeepInfo.Flag.NO_OBFUSCATE)) {
          reserved.computeIfAbsent(components.find(c.name()), x -> new HashSet<>())
              .add("F" + f.name + ":" + f.desc);
        }
      }
    }

    Map<String, NameGenerator> generators = new HashMap<>();
    for (Map.Entry<String, List<String>> e : members.entrySet()) {
      String root = e.getKey();
      List<String> keys = e.getValue();
      if (fixedRoots.contains(root)) {
        for (String k : keys) {
          mapping.keptBecause(originalId(pool, k), rootReason.get(root));
        }
        continue;
      }
      String comp = components.find(Ids.owner(root));
      String desc = Ids.memberDesc(root);
      Set<String> res = reserved.computeIfAbsent(comp, x -> new HashSet<>());
      NameGenerator gen =
          generators.computeIfAbsent(comp + "|M" + desc, x -> new NameGenerator(n -> res.contains("M" + n + desc)));
      String name = gen.next();
      for (String k : keys) {
        methodNames.put(k, name);
      }
    }
    for (ClassInfo c : classes) {
      String comp = components.find(c.name());
      Set<String> res = reserved.computeIfAbsent(comp, x -> new HashSet<>());
      for (FieldNode f : c.node().fields) {
        String key = c.fieldId(f);
        if (keep.has(key, KeepInfo.Flag.NO_OBFUSCATE)) {
          mapping.keptBecause(c.originalId(f), describe(keep.reasons(key)));
          continue;
        }
        String desc = f.desc;
        NameGenerator gen =
            generators.computeIfAbsent(comp + "|F" + desc, x -> new NameGenerator(n -> res.contains("F" + n + ":" + desc)));
        fieldNames.put(key, gen.next());
      }
    }
  }

  private static String originalId(ClassPool pool, String key) {
    ClassInfo c = pool.programClass(Ids.owner(key));
    if (c == null) {
      return key;
    }
    MethodNode m = c.method(Ids.memberName(key), Ids.memberDesc(key));
    return m == null ? key : c.originalId(m);
  }

  private static void collectVirtuals(
      ClassInfo c, Map<String, List<String>> bySig, Set<String> librarySigs) {
    for (MethodNode m : c.node().methods) {
      if ((m.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) != 0 || m.name.startsWith("<")) {
        continue;
      }
      String sig = m.name + m.desc;
      if (c.isLibrary()) {
        librarySigs.add(sig);
      } else {
        List<String> keys = bySig.computeIfAbsent(sig, k -> new ArrayList<>());
        String key = c.methodId(m);
        if (!keys.contains(key)) {
          keys.add(key);
        }
      }
    }
  }

  /**
   * Serializable lambdas and lambdas with bridges ({@code altMetafactory}) need the interface
   * method name to match across several descriptors; keep those names.
   */
  private static void pinLambdaBridges(
      ClassPool pool, List<ClassInfo> classes, Hierarchy h, Map<String, String> fixed) {
    for (ClassInfo c : classes) {
      for (MethodNode m : c.node().methods) {
        for (AbstractInsnNode insn : m.instructions) {
          if (!(insn instanceof InvokeDynamicInsnNode indy)
              || !indy.bsm.getOwner().equals(LAMBDA_METAFACTORY)
              || !indy.bsm.getName().equals("altMetafactory")
              || indy.bsmArgs.length < 4
              || !(indy.bsmArgs[3] instanceof Integer flags)
              || (flags & 5) == 0) {
            continue;
          }
          String iface = Type.getReturnType(indy.desc).getInternalName();
          List<String> types = new ArrayList<>();
          types.add(iface);
          types.addAll(h.supertypes(iface));
          for (String t : types) {
            ClassInfo tc = pool.programClass(t);
            if (tc == null) {
              continue;
            }
            for (MethodNode im : tc.node().methods) {
              if (im.name.equals(indy.name)) {
                fixed.putIfAbsent(tc.methodId(im), "implemented by a serializable or bridged lambda");
              }
            }
          }
          if ((flags & 1) != 0 && indy.bsmArgs[1] instanceof Handle impl) {
            MethodRef r = h.resolveMethod(impl.getOwner(), impl.getName(), impl.getDesc());
            if (r != null && r.isProgram()) {
              fixed.putIfAbsent(r.id(), "implementation of a serializable lambda");
            }
          }
        }
      }
    }
  }

  // ---------------------------------------------------------------- resources

  private static void adaptResources(ClassPool pool, Map<String, String> classMap) {
    List<Resource> updated = new ArrayList<>();
    for (Resource r : pool.resources()) {
      if (r.path().startsWith(Services.PREFIX) && r.path().length() > Services.PREFIX.length()) {
        String iface = JavaNames.internalName(r.path().substring(Services.PREFIX.length()));
        String newPath = Services.PREFIX + JavaNames.className(classMap.getOrDefault(iface, iface));
        StringBuilder sb = new StringBuilder();
        for (String line : new String(r.data(), StandardCharsets.UTF_8).split("\n")) {
          String provider = Services.providerName(line);
          if (provider == null) {
            sb.append(line).append('\n');
          } else {
            sb.append(JavaNames.className(classMap.getOrDefault(provider, provider))).append('\n');
          }
        }
        updated.add(new Resource(newPath, sb.toString().getBytes(StandardCharsets.UTF_8), r.origin()));
      } else if (r.path().equals("META-INF/MANIFEST.MF")) {
        updated.add(new Resource(r.path(), adaptManifest(r.data(), classMap), r.origin()));
      } else {
        updated.add(r);
      }
    }
    pool.setResources(updated);
  }

  private static byte[] adaptManifest(byte[] data, Map<String, String> classMap) {
    try {
      Manifest manifest = new Manifest(new ByteArrayInputStream(data));
      Attributes attrs = manifest.getMainAttributes();
      for (String key : new String[] {"Main-Class", "Premain-Class", "Agent-Class", "Launcher-Agent-Class"}) {
        String value = attrs.getValue(key);
        if (value != null) {
          String internal = JavaNames.internalName(value.trim());
          attrs.putValue(key, JavaNames.className(classMap.getOrDefault(internal, internal)));
        }
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      manifest.write(out);
      return out.toByteArray();
    } catch (IOException e) {
      return data;
    }
  }

  // ------------------------------------------------------------------ journal

  private void journal(
      PassContext ctx,
      List<ClassInfo> classes,
      Map<String, String> classMap,
      Map<String, String> methodNames,
      Map<String, String> fieldNames) {
    for (ClassInfo c : classes) {
      String newName = classMap.get(c.name());
      int methods = 0;
      int renamedMethods = 0;
      for (MethodNode m : c.node().methods) {
        if (m.name.startsWith("<")) {
          continue;
        }
        methods++;
        String n = methodNames.get(c.methodId(m));
        if (n != null && !n.equals(m.name)) {
          renamedMethods++;
        }
      }
      int renamedFields = 0;
      for (FieldNode f : c.node().fields) {
        String n = fieldNames.get(c.fieldId(f));
        if (n != null && !n.equals(f.name)) {
          renamedFields++;
        }
      }
      String members =
          renamedMethods + " of " + methods + " methods and " + renamedFields + " of "
              + c.node().fields.size() + " fields renamed.";
      if (!newName.equals(c.name())) {
        ctx.journal()
            .event(EventKind.RENAMED, id(), Target.ofClass(c.originalName()))
            .summary("Renamed to " + JavaNames.className(newName))
            .detail(members)
            .reason("mangle.class")
            .bytes(Math.max(0, c.name().length() - newName.length()))
            .log();
      } else {
        String why = mapping.keptReasons().get(c.originalName());
        ctx.journal()
            .event(EventKind.KEPT, id(), Target.ofClass(c.originalName()))
            .summary("Class name kept")
            .detail((why == null ? "" : "Reason: " + why + ".\n") + members)
            .reason("mangle.name-kept")
            .log();
      }
    }
    mapping.keptReasons().forEach(
        (key, why) -> {
          if (key.startsWith("package:")) {
            String pkg = key.substring("package:".length());
            ctx.journal()
                .event(EventKind.NOTE, id(), Target.PROGRAM)
                .summary("Package " + JavaNames.className(pkg) + " not renamed")
                .detail("Because " + why + ".")
                .reason("mangle.package-kept")
                .log();
          }
        });
  }
}
