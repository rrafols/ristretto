package io.github.rrafols.ristretto.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

class InsnTextTest {

  @Test
  void callsAndFieldsUseSimpleNames() {
    assertThat(InsnText.of(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "p/Order", "status",
        "(Lp/Status;Ljava/lang/String;I)V", false)))
        .isEqualTo("invokevirtual Order.status(p.Status, String, int)");
    assertThat(InsnText.of(new FieldInsnNode(Opcodes.GETFIELD, "p/Order", "id", "J")))
        .isEqualTo("getfield Order.id");
    assertThat(InsnText.of(new IntInsnNode(Opcodes.BIPUSH, 10))).isEqualTo("bipush 10");
    assertThat(InsnText.of(new LdcInsnNode("hi"))).isEqualTo("ldc \"hi\"");
  }

  @Test
  void nullChecksAreNamed() {
    InsnList list = new InsnList();
    list.add(new InsnNode(Opcodes.POP));
    for (var n : Insns.nullCheck()) {
      list.add(n);
    }
    assertThat(InsnText.of(list)).isEqualTo("pop; null check (invokevirtual Object.getClass(); pop)");
    assertThat(InsnText.of(new InsnList())).isEqualTo("nothing");
  }
}
