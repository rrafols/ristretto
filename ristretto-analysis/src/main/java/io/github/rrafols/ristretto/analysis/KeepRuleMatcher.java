package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.config.ClassSpec;
import io.github.rrafols.ristretto.config.Configuration;
import io.github.rrafols.ristretto.config.KeepRule;
import io.github.rrafols.ristretto.config.MemberSpec;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.model.ClassInfo;
import io.github.rrafols.ristretto.model.ClassPool;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/** Applies keep rules to the program classes and records the resulting {@link KeepInfo}. */
public final class KeepRuleMatcher {
  private final ClassPool pool;

  public KeepRuleMatcher(ClassPool pool) {
    this.pool = pool;
  }

  public void apply(Configuration config, KeepInfo keep) {
    for (KeepRule rule : config.keepRules()) {
      keep.recordRule(rule);
      EnumSet<KeepInfo.Flag> flags = EnumSet.noneOf(KeepInfo.Flag.class);
      if (!rule.allowShrinking()) {
        flags.add(KeepInfo.Flag.NO_SHRINK);
      }
      if (!rule.allowOptimization()) {
        flags.add(KeepInfo.Flag.NO_OPTIMIZE);
      }
      if (!rule.allowObfuscation()) {
        flags.add(KeepInfo.Flag.NO_OBFUSCATE);
      }
      Reason reason = Reason.root(ReasonKind.KEEP_RULE, rule.text() + "  (" + rule.origin() + ")");
      for (ClassInfo c : pool.programClasses()) {
        if (!matchesClass(rule.spec(), c)) {
          continue;
        }
        List<List<String>> perSpec = new ArrayList<>();
        for (MemberSpec m : rule.spec().members()) {
          perSpec.add(matchingMembers(c, m));
        }
        switch (rule.kind()) {
          case KEEP -> {
            keep.add(c.name(), flags, reason);
            keep.recordMatch(rule, c.name());
            perSpec.forEach(ids -> ids.forEach(id -> addMember(keep, rule, id, flags, reason)));
          }
          case KEEP_CLASSES_WITH_MEMBERS -> {
            if (perSpec.stream().allMatch(ids -> !ids.isEmpty())) {
              keep.add(c.name(), flags, reason);
              keep.recordMatch(rule, c.name());
              perSpec.forEach(ids -> ids.forEach(id -> addMember(keep, rule, id, flags, reason)));
            }
          }
          case KEEP_CLASS_MEMBERS -> {
            for (List<String> ids : perSpec) {
              for (String id : ids) {
                keep.recordMatch(rule, id);
                keep.addConditional(c.name(), new KeepInfo.Conditional(id, flags, reason));
                // Name/optimization constraints apply regardless; shrinking is conditional.
                EnumSet<KeepInfo.Flag> nonShrink = EnumSet.copyOf(flags);
                nonShrink.remove(KeepInfo.Flag.NO_SHRINK);
                keep.add(id, nonShrink, reason);
              }
            }
          }
        }
      }
    }
  }

  private static void addMember(
      KeepInfo keep, KeepRule rule, String id, EnumSet<KeepInfo.Flag> flags, Reason reason) {
    keep.add(id, flags, reason);
    keep.recordMatch(rule, id);
  }

  public boolean matchesClass(ClassSpec spec, ClassInfo c) {
    List<String> annotations =
        Annotations.typeNames(c.node().visibleAnnotations, c.node().invisibleAnnotations);
    if (!spec.matchesHeader(c.access(), JavaNames.className(c.name()), annotations)) {
      return false;
    }
    if (spec.extendsName() == null) {
      return true;
    }
    for (String sup : pool.hierarchy().supertypes(c.name())) {
      if (!spec.extendsName().matches(JavaNames.className(sup))) {
        continue;
      }
      if (spec.extendsAnnotation() == null) {
        return true;
      }
      ClassInfo s = pool.get(sup);
      if (s != null
          && Annotations.typeNames(s.node().visibleAnnotations, s.node().invisibleAnnotations)
              .stream()
              .anyMatch(spec.extendsAnnotation()::matches)) {
        return true;
      }
    }
    return false;
  }

  /** Ids of the members of {@code c} matching a member spec. */
  public static List<String> matchingMembers(ClassInfo c, MemberSpec spec) {
    List<String> ids = new ArrayList<>();
    for (MethodNode m : c.node().methods) {
      if (matchesMethod(spec, m)) {
        ids.add(c.methodId(m));
      }
    }
    for (FieldNode f : c.node().fields) {
      List<String> annotations = Annotations.typeNames(f.visibleAnnotations, f.invisibleAnnotations);
      if (spec.matchesField(f.access, f.name, JavaNames.typeName(f.desc), annotations)) {
        ids.add(c.fieldId(f));
      }
    }
    return ids;
  }

  public static boolean matchesMethod(MemberSpec spec, MethodNode m) {
    List<String> args =
        Arrays.stream(Type.getArgumentTypes(m.desc)).map(Type::getClassName).toList();
    String ret = Type.getReturnType(m.desc).getClassName();
    List<String> annotations = Annotations.typeNames(m.visibleAnnotations, m.invisibleAnnotations);
    return spec.matchesMethod(m.access, m.name, args, ret, annotations);
  }
}
