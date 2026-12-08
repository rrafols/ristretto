package io.github.rrafols.ristretto.mangle;

import io.github.rrafols.ristretto.journal.Ids;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.model.FieldRef;
import io.github.rrafols.ristretto.model.Hierarchy;
import io.github.rrafols.ristretto.model.MethodRef;
import java.util.HashMap;
import java.util.Map;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;

/**
 * Maps names using the pre-renaming hierarchy: member references are resolved the way the JVM
 * would, so a call through a subclass or interface gets the name of the declaration it reaches.
 */
final class ManglingRemapper extends Remapper {
  private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";

  private final Map<String, String> classes;
  private final Map<String, String> methods;
  private final Map<String, String> fields;
  private final Hierarchy hierarchy;
  private final boolean adaptClassStrings;
  private final Map<String, String> cache = new HashMap<>();

  ManglingRemapper(
      Map<String, String> classes,
      Map<String, String> methods,
      Map<String, String> fields,
      Hierarchy hierarchy,
      boolean adaptClassStrings) {
    super(Opcodes.ASM9);
    this.classes = classes;
    this.methods = methods;
    this.fields = fields;
    this.hierarchy = hierarchy;
    this.adaptClassStrings = adaptClassStrings;
  }

  @Override
  public String map(String internalName) {
    return classes.getOrDefault(internalName, internalName);
  }

  @Override
  public String mapMethodName(String owner, String name, String descriptor) {
    if (name.startsWith("<") || owner.startsWith("[")) {
      return name;
    }
    String key = Ids.method(owner, name, descriptor);
    String direct = methods.get(key);
    if (direct != null) {
      return direct;
    }
    return cache.computeIfAbsent(
        key,
        k -> {
          MethodRef r = hierarchy.resolveMethod(owner, name, descriptor);
          return r != null && r.isProgram() ? methods.getOrDefault(r.id(), name) : name;
        });
  }

  @Override
  public String mapFieldName(String owner, String name, String descriptor) {
    String key = Ids.field(owner, name, descriptor);
    String direct = fields.get(key);
    if (direct != null) {
      return direct;
    }
    return cache.computeIfAbsent(
        key,
        k -> {
          FieldRef r = hierarchy.resolveField(owner, name, descriptor);
          return r != null && r.isProgram() ? fields.getOrDefault(r.id(), name) : name;
        });
  }

  @Override
  public String mapRecordComponentName(String owner, String name, String descriptor) {
    return mapFieldName(owner, name, descriptor);
  }

  @Override
  public String mapInvokeDynamicMethodName(
      String name, String descriptor, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
    if (bootstrapMethodHandle.getOwner().equals(LAMBDA_METAFACTORY)
        && bootstrapMethodArguments.length > 0
        && bootstrapMethodArguments[0] instanceof Type sam) {
      String iface = Type.getReturnType(descriptor).getInternalName();
      return mapMethodName(iface, name, sam.getDescriptor());
    }
    return name;
  }

  @Override
  public String mapInnerClassName(String name, String ownerName, String innerName) {
    if (innerName == null) {
      return null;
    }
    String mapped = map(name);
    if (mapped.equals(name)) {
      return innerName;
    }
    String simple = JavaNames.simpleName(mapped);
    int dollar = simple.lastIndexOf('$');
    return dollar >= 0 ? simple.substring(dollar + 1) : simple;
  }

  @Override
  public Object mapValue(Object value) {
    if (adaptClassStrings && value instanceof String s && !s.isEmpty() && s.indexOf('/') < 0) {
      String mapped = classes.get(JavaNames.internalName(s));
      if (mapped != null) {
        return JavaNames.className(mapped);
      }
    }
    return super.mapValue(value);
  }
}
