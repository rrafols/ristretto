package io.github.rrafols.ristretto.model;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodNode;

/** A resolved method together with the class that declares it. */
public record MethodRef(ClassInfo owner, MethodNode method) {

  public String id() {
    return owner.methodId(method);
  }

  public boolean isProgram() {
    return owner.isProgram();
  }

  public boolean isStatic() {
    return (method.access & Opcodes.ACC_STATIC) != 0;
  }

  public boolean isAbstract() {
    return (method.access & Opcodes.ACC_ABSTRACT) != 0;
  }
}
