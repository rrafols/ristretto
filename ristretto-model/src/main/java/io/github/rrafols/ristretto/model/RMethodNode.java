package io.github.rrafols.ristretto.model;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodNode;

/** A method that knows its original id (see {@code Ids}). */
public final class RMethodNode extends MethodNode {
  /** Original id, assigned when the class is loaded. */
  public String originalId;

  public RMethodNode(
      int access, String name, String descriptor, String signature, String[] exceptions) {
    super(Opcodes.ASM9, access, name, descriptor, signature, exceptions);
  }
}
