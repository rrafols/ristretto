package io.github.rrafols.ristretto.model;

import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

/**
 * A {@link ClassNode} whose members remember their original identity, so that renaming, descriptor
 * changes or merging never lose track of where a member came from.
 */
public final class RClassNode extends ClassNode {

  public RClassNode() {
    super(Opcodes.ASM9);
  }

  @Override
  public MethodVisitor visitMethod(
      int access, String name, String descriptor, String signature, String[] exceptions) {
    RMethodNode method = new RMethodNode(access, name, descriptor, signature, exceptions);
    methods.add(method);
    return method;
  }

  @Override
  public FieldVisitor visitField(
      int access, String name, String descriptor, String signature, Object value) {
    RFieldNode field = new RFieldNode(access, name, descriptor, signature, value);
    fields.add(field);
    return field;
  }
}
