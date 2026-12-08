package io.github.rrafols.ristretto.model;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.FieldNode;

/** A field that knows its original id (see {@code Ids}). */
public final class RFieldNode extends FieldNode {
  /** Original id, assigned when the class is loaded. */
  public String originalId;

  public RFieldNode(int access, String name, String descriptor, String signature, Object value) {
    super(Opcodes.ASM9, access, name, descriptor, signature, value);
  }
}
