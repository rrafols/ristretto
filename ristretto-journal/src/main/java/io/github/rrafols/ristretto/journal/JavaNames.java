package io.github.rrafols.ristretto.journal;

import org.objectweb.asm.Type;

/** Converts JVM internal names and descriptors into Java-looking names for humans. */
public final class JavaNames {
  private JavaNames() {}

  public static String className(String internalName) {
    return internalName.replace('/', '.');
  }

  public static String internalName(String className) {
    return className.replace('.', '/');
  }

  public static String simpleName(String internalName) {
    int slash = internalName.lastIndexOf('/');
    return slash < 0 ? internalName : internalName.substring(slash + 1);
  }

  public static String packageName(String internalName) {
    int slash = internalName.lastIndexOf('/');
    return slash < 0 ? "" : internalName.substring(0, slash);
  }

  /** {@code [Ljava/lang/String;} becomes {@code java.lang.String[]}. */
  public static String typeName(String descriptor) {
    try {
      return Type.getType(descriptor).getClassName();
    } catch (RuntimeException e) {
      return descriptor;
    }
  }

  /** Formats a method's argument list, e.g. {@code (int, java.lang.String)}. */
  public static String arguments(String methodDesc) {
    StringBuilder sb = new StringBuilder("(");
    Type[] args = Type.getArgumentTypes(methodDesc);
    for (int i = 0; i < args.length; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(shortType(args[i].getClassName()));
    }
    return sb.append(')').toString();
  }

  /** Drops {@code java.lang.} for readability. */
  public static String shortType(String className) {
    if (className.startsWith("java.lang.") && className.indexOf('.', 10) < 0) {
      return className.substring(10);
    }
    return className;
  }

  /** {@code int compute(int, String)}; constructors are shown as {@code Foo(int)}. */
  public static String methodSignature(String owner, String name, String desc) {
    String args = arguments(desc);
    if (name.equals("<init>")) {
      return simpleName(owner).replaceAll(".*\\$", "") + args;
    }
    if (name.equals("<clinit>")) {
      return "static {}";
    }
    return shortType(Type.getReturnType(desc).getClassName()) + " " + name + args;
  }

  /** {@code int count}. */
  public static String fieldSignature(String name, String desc) {
    return shortType(typeName(desc)) + " " + name;
  }

  /** Human readable rendering of any class/method/field id. */
  public static String pretty(String id) {
    if (!Ids.isMember(id)) {
      return className(id);
    }
    String owner = Ids.owner(id);
    String name = Ids.memberName(id);
    String desc = Ids.memberDesc(id);
    if (Ids.isMethod(id)) {
      String shown = name.equals("<init>") ? simpleName(owner).replaceAll(".*\\$", "") : name;
      if (name.equals("<clinit>")) {
        return className(owner) + ".<clinit>";
      }
      return className(owner) + "." + shown + arguments(desc);
    }
    return className(owner) + "." + name;
  }

  /** Short member rendering without the owner. */
  public static String prettyMember(String id) {
    String owner = Ids.owner(id);
    String name = Ids.memberName(id);
    String desc = Ids.memberDesc(id);
    return Ids.isMethod(id) ? methodSignature(owner, name, desc) : fieldSignature(name, desc);
  }
}
