package io.github.rrafols.ristretto.model;

import org.objectweb.asm.tree.FieldNode;

/** A resolved field together with the class that declares it. */
public record FieldRef(ClassInfo owner, FieldNode field) {

  public String id() {
    return owner.fieldId(field);
  }

  public boolean isProgram() {
    return owner.isProgram();
  }
}
